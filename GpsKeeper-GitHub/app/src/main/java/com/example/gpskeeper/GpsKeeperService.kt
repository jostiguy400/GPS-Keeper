package com.example.gpskeeper

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.bluetooth.BluetoothA2dp
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothHeadset
import android.bluetooth.BluetoothProfile
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.location.GnssMeasurementsEvent
import android.location.GnssStatus
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.telephony.TelephonyCallback
import android.telephony.TelephonyManager
import androidx.car.app.connection.CarConnection
import androidx.core.app.NotificationCompat
import androidx.lifecycle.Observer

/**
 * Always-on foreground service.
 *  - While Android Auto is connected: forces 1 Hz GPS + partial wake lock.
 *  - While Android Auto is connected AND a call is active: routes call audio
 *    to the Bluetooth device the user chose in the app.
 */
class GpsKeeperService : Service() {

    private lateinit var lm: LocationManager
    private lateinit var audio: AudioManager
    private lateinit var tm: TelephonyManager
    private val handler = Handler(Looper.getMainLooper())
    private var wakeLock: PowerManager.WakeLock? = null
    private var active = false
    private var inCall = false

    private var closed = false
    private var carConnection: CarConnection? = null
    private var rePasses = 0
    private var lastPass = 0L

    private val repassNow = Runnable { maybeRepass() }
    private val repassLater = Runnable { maybeRepass() }

    // Fires when Android Auto / Telecom changes the call audio route.
    private val commListener = AudioManager.OnCommunicationDeviceChangedListener { device ->
        Monitor.routeEvents++
        val route = device?.let { "${it.productName} / type ${it.type} / ${it.address}" } ?: "No communication endpoint reported"
        Monitor.callRoute = route
        GpsLog.add(this, "Communication route changed: $route")
        if (inCall) {
            refreshHfpSnapshot("communication route changed")
            if (routeMatchesTarget(device)) {
                CallRouteState.disarm()
                GpsLog.add(this, "SUCCESS: Android reports the preferred call endpoint is now selected")
                notify("Call audio connected to preferred device")
            }
            handler.removeCallbacks(repassNow)
            handler.postDelayed(repassNow, 1_000L)
        }
    }
    private var everConnected = false
    private var headsetProxy: BluetoothHeadset? = null
    private var hfpProfileRequested = false
    private val hfpProfileListener = object : BluetoothProfile.ServiceListener {
        @SuppressLint("MissingPermission")
        override fun onServiceConnected(profile: Int, proxy: BluetoothProfile) {
            if (profile != BluetoothProfile.HEADSET) return
            headsetProxy = proxy as? BluetoothHeadset
            refreshHfpSnapshot("HFP profile connected")
        }
        override fun onServiceDisconnected(profile: Int) {
            if (profile == BluetoothProfile.HEADSET) {
                headsetProxy = null
                Monitor.hfpDevices = "Profile disconnected / unavailable"
                Monitor.hfpAudioState = "Unknown"
                GpsLog.add(this@GpsKeeperService, "HFP profile disconnected")
            }
        }
    }

    /** Removes the notification and stops the service entirely. */
    private val shutdown = Runnable {
        GpsLog.add(this, "Service stopping (Android Auto gone)")
        closed = true
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private var carConnected = false

    private val carObserver = Observer<Int> { type ->
        handler.removeCallbacks(shutdown)
        if (type == CarConnection.CONNECTION_TYPE_PROJECTION) {
            carConnected = true
            Monitor.carText = "connected (projection)"
            everConnected = true
            GpsLog.add(this, "Android Auto connected")
            startGps()
            notify(idleText())
        } else {
            carConnected = false
            Monitor.carText = "not connected (type $type)"
            GpsLog.add(this, "Android Auto reported not connected (type $type)")
            // Do NOT release GPS here: a brief dropout would let the GNSS chip go to
            // sleep and the car would show "Searching for GPS". GPS is only released
            // when the service shuts down, 20 s after a real disconnect (or 3 min at
            // startup if Android Auto never connects).
            handler.postDelayed(shutdown, if (everConnected) 20_000L else 180_000L)
            notify(idleText())
        }
    }

    private var lastFixAt = 0L
    private var gpsStartedAt = 0L
    private var firstGpsFixReceived = false
    private var acquisitionWarningLogged = false
    private var acquisitionNudged = false
    private var statusAtFix = 0L
    private var measAtFix = 0L
    private var fusedActive = false
    private var fusedSilent = false
    private var lastWifiKey = ""
    private var lastFixChipMs = 0L
    private var sessionStartAt = 0L
    private var gapCount = 0
    private var silentTotalMs = 0L
    private var silent = false
    private var nudged = false
    private var satsUsed = 0
    private var satsTotal = 0

    private val gnssCallback = object : GnssStatus.Callback() {
        override fun onSatelliteStatusChanged(status: GnssStatus) {
            var used = 0
            for (i in 0 until status.satelliteCount) if (status.usedInFix(i)) used++
            satsUsed = used
            satsTotal = status.satelliteCount
            Monitor.satsUsed = used
            Monitor.satsTotal = status.satelliteCount
            Monitor.statusTotal++
            Monitor.statusRate.hit(SystemClock.elapsedRealtime())
        }
        override fun onStarted() {
            Monitor.engineEvent = "STARTED"
            GpsLog.add(this@GpsKeeperService, "GNSS engine STARTED")
        }
        override fun onStopped() {
            Monitor.engineEvent = "STOPPED"
            GpsLog.add(this@GpsKeeperService, "GNSS engine STOPPED")
        }
        override fun onFirstFix(ttffMillis: Int) {
            GpsLog.add(this@GpsKeeperService, "GNSS first fix after $ttffMillis ms")
        }
    }

    private val measCallback = object : GnssMeasurementsEvent.Callback() {
        override fun onGnssMeasurementsReceived(eventArgs: GnssMeasurementsEvent) {
            Monitor.measTotal++
            Monitor.measRate.hit(SystemClock.elapsedRealtime())
        }
    }

    // What Android Auto most likely receives (Google's fused provider).
    private val fusedListener = LocationListener { location ->
        val now = SystemClock.elapsedRealtime()
        if (fusedSilent) {
            GpsLog.add(
                this@GpsKeeperService,
                "FUSED fix back after ${(now - Monitor.fused.lastArrival) / 1000}s " +
                    "(GPS provider last fix ${gpsAgeText(now)})"
            )
            fusedSilent = false
        }
        Monitor.fused.onFix(location, now)
    }

    private fun gpsAgeText(now: Long) =
        if (lastFixAt > 0L) "${(now - lastFixAt) / 1000}s ago" else "none yet"

    private var healthTicks = 0
    private var diagnosticsOn = true

    private fun btDevice(i: Intent): BluetoothDevice? {
        @Suppress("DEPRECATION")
        return if (Build.VERSION.SDK_INT >= 33)
            i.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
        else i.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)
    }

    private fun stateName(s: Int) = when (s) {
        0 -> "disconnected"; 1 -> "connecting"; 2 -> "connected"; 3 -> "disconnecting"; else -> "state $s"
    }

    @SuppressLint("MissingPermission")
    private val btReceiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            val dev = btDevice(i)
            val name = try { dev?.name } catch (e: SecurityException) { null } ?: dev?.address ?: "?"
            val what = when (i.action) {
                BluetoothDevice.ACTION_ACL_CONNECTED -> "link connected"
                BluetoothDevice.ACTION_ACL_DISCONNECTED -> "link DISCONNECTED"
                BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED ->
                    "media (A2DP) " + stateName(i.getIntExtra(BluetoothProfile.EXTRA_STATE, -1))
                BluetoothHeadset.ACTION_CONNECTION_STATE_CHANGED ->
                    "hands-free (HFP) " + stateName(i.getIntExtra(BluetoothProfile.EXTRA_STATE, -1))
                else -> return
            }
            Monitor.btEvent = "$name $what"
            GpsLog.add(this@GpsKeeperService, "Bluetooth: $name $what")
            refreshHfpSnapshot("Bluetooth broadcast")
        }
    }

    private val healthCheck = Runnable { checkGpsHealth() }
    private val WAKE_LOCK_TIMEOUT_MS = 12 * 60 * 60 * 1000L // failsafe only

    private val listener = object : LocationListener {
        override fun onLocationChanged(location: Location) {
            val now = SystemClock.elapsedRealtime()
            val chipNow = location.elapsedRealtimeNanos / 1_000_000L
            if (!firstGpsFixReceived) {
                firstGpsFixReceived = true
                val ttff = now - gpsStartedAt
                GpsLog.add(
                    this@GpsKeeperService,
                    "First GPS location fix received after ${ttff / 1000}s " +
                        "(accuracy ${location.accuracy.toInt()} m, satellites used $satsUsed of $satsTotal)"
                )
                acquisitionWarningLogged = false
                acquisitionNudged = false
            } else if (silent) {
                val gapMs = now - lastFixAt
                gapCount++
                silentTotalMs += gapMs
                // Chip timestamp spacing helps distinguish a GNSS outage from delayed app delivery.
                GpsLog.add(
                    this@GpsKeeperService,
                    "GPS fix back after ${gapMs / 1000}s (chip gap " +
                        "${if (lastFixChipMs > 0) (chipNow - lastFixChipMs) / 1000 else -1}s, " +
                        "delivery delay ${now - chipNow} ms, accuracy ${location.accuracy.toInt()} m, " +
                        "satellites used $satsUsed of $satsTotal, ${deviceState()}); " +
                        "during the gap: ${Monitor.statusTotal - statusAtFix} satellite updates, " +
                        "${Monitor.measTotal - measAtFix} raw measurements"
                )
                silent = false
            }
            Monitor.gps.onFix(location, now)
            lastFixAt = now
            lastFixChipMs = chipNow
            statusAtFix = Monitor.statusTotal
            measAtFix = Monitor.measTotal
        }
        override fun onProviderEnabled(provider: String) {}
        override fun onProviderDisabled(provider: String) {}
        @Deprecated("Deprecated in Java")
        override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
    }

    private val callCallback =
        object : TelephonyCallback(), TelephonyCallback.CallStateListener {
            override fun onCallStateChanged(state: Int) {
                when (state) {
                    // OFFHOOK = outgoing call dialing/connected, or incoming call answered
                    TelephonyManager.CALL_STATE_OFFHOOK -> onCallStarted()
                    TelephonyManager.CALL_STATE_IDLE -> onCallEnded()
                }
            }
        }

    override fun onCreate() {
        super.onCreate()
        lm = getSystemService(Context.LOCATION_SERVICE) as LocationManager
        audio = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        tm = getSystemService(Context.TELEPHONY_SERVICE) as TelephonyManager
        createChannel()
        try {
            startForeground(
                NOTIF_ID, buildNotification(idleText()),
                ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
            )
        } catch (e: Exception) {
            // Permission missing or Android refused a background start.
            closed = true
            stopSelf()
            return
        }
        try {
            tm.registerTelephonyCallback(mainExecutor, callCallback)
        } catch (e: SecurityException) {
            // READ_PHONE_STATE not granted yet; open the app and grant it.
        }
        try { audio.addOnCommunicationDeviceChangedListener(mainExecutor, commListener) } catch (e: Exception) {}
        try {
            val adapter = getSystemService(android.bluetooth.BluetoothManager::class.java)?.adapter
            if (adapter != null && !hfpProfileRequested) {
                hfpProfileRequested = adapter.getProfileProxy(this, hfpProfileListener, BluetoothProfile.HEADSET)
            }
        } catch (e: Exception) { GpsLog.add(this, "Could not inspect HFP profile: ${e.javaClass.simpleName}") }
        val btFilter = IntentFilter().apply {
            addAction(BluetoothDevice.ACTION_ACL_CONNECTED)
            addAction(BluetoothDevice.ACTION_ACL_DISCONNECTED)
            addAction(BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED)
            addAction(BluetoothHeadset.ACTION_CONNECTION_STATE_CHANGED)
        }
        try {
            if (Build.VERSION.SDK_INT >= 33) registerReceiver(btReceiver, btFilter, Context.RECEIVER_EXPORTED)
            else registerReceiver(btReceiver, btFilter)
        } catch (e: Exception) {}
        carConnection = CarConnection(this).also { it.type.observeForever(carObserver) }
    }

    // ---------- GPS ----------

    @SuppressLint("MissingPermission")
    private fun requestGps(): Boolean = try {
        lm.requestLocationUpdates(
            LocationManager.GPS_PROVIDER, 1000L, 0f, listener, Looper.getMainLooper()
        )
        true
    } catch (e: SecurityException) {
        false
    }

    @SuppressLint("MissingPermission", "WakelockTimeout")
    private fun startGps() {
        if (active || closed) return
        // Initialize all state before registering callbacks: providers may deliver
        // the first event immediately after registration.
        Monitor.reset()
        gpsStartedAt = SystemClock.elapsedRealtime()
        lastFixAt = 0L
        firstGpsFixReceived = false
        acquisitionWarningLogged = false
        acquisitionNudged = false
        lastFixChipMs = 0L
        sessionStartAt = gpsStartedAt
        gapCount = 0
        silentTotalMs = 0L
        silent = false
        nudged = false
        statusAtFix = 0L
        measAtFix = 0L
        fusedSilent = false
        lastWifiKey = ""
        if (!requestGps()) {
            GpsLog.add(this, "Could not start GPS: location permission missing")
            return
        }
        try { lm.registerGnssStatusCallback(mainExecutor, gnssCallback) } catch (e: Exception) {}
        diagnosticsOn = getSharedPreferences(PREFS, MODE_PRIVATE).getBoolean(KEY_DIAG, true)
        Monitor.diagnostics = diagnosticsOn
        healthTicks = 0
        if (diagnosticsOn) {
            try { lm.registerGnssMeasurementsCallback(mainExecutor, measCallback) } catch (e: Exception) {}
        }
        Monitor.gpsForced = true
        statusAtFix = 0L
        measAtFix = 0L
        fusedSilent = false
        lastWifiKey = ""
        if (diagnosticsOn) {
            try {
                lm.requestLocationUpdates(
                    LocationManager.FUSED_PROVIDER, 1000L, 0f, fusedListener, Looper.getMainLooper()
                )
                fusedActive = true
            } catch (e: Exception) {
                fusedActive = false
                GpsLog.add(this, "Fused provider unavailable: ${e.javaClass.simpleName}")
            }
        }
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        try {
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "gpskeeper:gps").apply {
                setReferenceCounted(false)
                acquire(WAKE_LOCK_TIMEOUT_MS)
            }
        } catch (e: Exception) {
            GpsLog.add(this, "Could not acquire GPS wake lock: ${e.javaClass.simpleName}")
            wakeLock = null
        }
        active = true
        handler.removeCallbacks(healthCheck)
        handler.postDelayed(healthCheck, 2_000L)
        GpsLog.add(
            this,
            if (wakeLock?.isHeld == true)
                "GPS updates requested (1 fix/second, partial wake lock held)"
            else
                "GPS updates requested (1 fix/second); WARNING: partial wake lock is not held"
        )
        notify(idleText())
    }

    private fun stopGps() {
        if (active) {
            lm.removeUpdates(listener)
            try { lm.unregisterGnssStatusCallback(gnssCallback) } catch (e: Exception) {}
            try { lm.unregisterGnssMeasurementsCallback(measCallback) } catch (e: Exception) {}
            try { lm.removeUpdates(fusedListener) } catch (e: Exception) {}
            fusedActive = false
            Monitor.gpsForced = false
            handler.removeCallbacks(healthCheck)
            wakeLock?.let { if (it.isHeld) it.release() }
            wakeLock = null
            active = false
            val totalMs = SystemClock.elapsedRealtime() - sessionStartAt
            val pct = if (totalMs > 0) silentTotalMs * 100 / totalMs else 0
            GpsLog.add(
                this,
                "GPS released. SESSION SUMMARY: ${totalMs / 60_000} min, $gapCount gaps, " +
                    "${silentTotalMs / 1000}s without fixes ($pct%)"
            )
        }
        if (inCall) onCallEnded()
        notify(idleText())
    }

    private fun deviceState(): String {
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        return "screen " + (if (pm.isInteractive) "ON" else "OFF") +
            (if (pm.isPowerSaveMode) ", battery saver" else "") +
            (if (pm.isDeviceIdleMode) ", doze" else "")
    }

    /** Runs every 2 s while GPS is forced on: logs silent periods and nudges the request once. */
    private fun checkGpsHealth() {
        if (!active || closed) return
        val nowElapsed = SystemClock.elapsedRealtime()
        if (!firstGpsFixReceived) {
            val acquisitionMs = nowElapsed - gpsStartedAt
            if (acquisitionMs > 30_000L && !acquisitionWarningLogged) {
                acquisitionWarningLogged = true
                GpsLog.add(this, "No initial GPS fix after ${acquisitionMs / 1000}s; GNSS acquisition is still pending")
            }
            if (acquisitionMs > 45_000L && !acquisitionNudged) {
                acquisitionNudged = true
                lm.removeUpdates(listener)
                requestGps()
                GpsLog.add(this, "Re-requested GPS updates after prolonged initial acquisition")
            }
        }
        val gap = if (lastFixAt > 0L) nowElapsed - lastFixAt else 0L
        if (firstGpsFixReceived && gap > 4_000L && !silent) {
            silent = true
            nudged = false
            GpsLog.add(this, "No GPS fix for ${gap / 1000}s (satellites used $satsUsed of $satsTotal, ${deviceState()})")
        }
        if (firstGpsFixReceived && silent && !nudged && gap > 10_000L) {
            nudged = true
            lm.removeUpdates(listener)
            requestGps()
            GpsLog.add(this, "Re-requested GPS updates after ${gap / 1000}s of silence")
        }
        // Fused provider (what Android Auto most likely uses): log its own silences.
        val nowMs = SystemClock.elapsedRealtime()
        if (fusedActive && Monitor.fused.lastArrival > 0L) {
            val fgap = nowMs - Monitor.fused.lastArrival
            if (fgap > 4_000L && !fusedSilent) {
                fusedSilent = true
                GpsLog.add(
                    this,
                    "FUSED (Android Auto's source) silent for ${fgap / 1000}s; " +
                        "GPS provider last fix ${gpsAgeText(nowMs)}"
                )
            }
        }
        // Wi-Fi: log only meaningful changes (band, signal bucket, link speed bucket, connect/disconnect).
        if (diagnosticsOn && healthTicks++ % 5 == 0) {
            val key = Monitor.wifiKey(this)
            if (key != lastWifiKey) {
                lastWifiKey = key
                GpsLog.add(this, "Wi-Fi changed:\n" + Monitor.wifiText(this))
            }
        }
        handler.postDelayed(healthCheck, 2_000L)
    }

    // ---------- Call audio routing ----------
    // The actual tapping is done by CallAudioAccessibilityService; we just arm it.

    @SuppressLint("MissingPermission")
    private fun refreshHfpSnapshot(reason: String) {
        val proxy = headsetProxy
        if (proxy == null) {
            Monitor.hfpDevices = "HFP profile not exposed by this phone yet"
            Monitor.hfpAudioState = "Unknown (profile unavailable)"
            return
        }
        try {
            val connected = proxy.connectedDevices
            val entries = connected.map { device ->
                val label = try { device.name } catch (_: SecurityException) { null } ?: "Unnamed device"
                val address = try { device.address } catch (_: SecurityException) { "unavailable" }
                val audio = try { proxy.isAudioConnected(device) } catch (_: Exception) { false }
                "$label [$address]${if (audio) " — HFP audio active" else " — HFP audio inactive"}"
            }
            Monitor.hfpDevices = entries.joinToString("\n").ifBlank { "No connected HFP devices reported" }
            Monitor.hfpAudioState = if (connected.any { try { proxy.isAudioConnected(it) } catch (_: Exception) { false } }) "Connected" else "Not connected"
            if (inCall) GpsLog.add(this, "HFP snapshot ($reason): ${Monitor.hfpDevices.replace("\n", "; ")}")
        } catch (e: SecurityException) {
            Monitor.hfpDevices = "Permission restricted"
            Monitor.hfpAudioState = "Unavailable"
        } catch (e: Exception) {
            Monitor.hfpDevices = "Inspection failed: ${e.javaClass.simpleName}"
            Monitor.hfpAudioState = "Unavailable"
        }
    }

    private fun onCallStarted() {
        if (!active || inCall) return
        inCall = true
        Monitor.routeEvents = 0L
        refreshHfpSnapshot("call started")
        Monitor.callRoute = audio.communicationDevice?.let { "${it.productName} / type ${it.type} / ${it.address}" } ?: "No communication endpoint reported"
        val name = getSharedPreferences(PREFS, MODE_PRIVATE).getString(KEY_NAME, null)
        if (name == null) {
            notify("Call: no Bluetooth device chosen in the app")
            return
        }
        getSharedPreferences(PREFS, MODE_PRIVATE).edit().remove(KEY_DEBUG).apply()
        rePasses = 0
        lastPass = SystemClock.elapsedRealtime()
        CallRouteState.arm(name)
        GpsLog.add(this, "Call started; target=$name; current route=${Monitor.callRoute}; HFP=${Monitor.hfpAudioState}")
        notify("Call: checking route to $name")
        // Outgoing calls: Android Auto often re-selects its own route when the call
        // connects, so check again later and redo the selection if needed.
        for (d in longArrayOf(8_000L, 20_000L, 40_000L)) handler.postDelayed(repassLater, d)
    }

    private fun routeMatchesTarget(d: AudioDeviceInfo?): Boolean {
        d ?: return false
        val prefs = getSharedPreferences(PREFS, MODE_PRIVATE)
        val addr = prefs.getString(KEY_ADDR, null) ?: return false
        val name = prefs.getString(KEY_NAME, null).orEmpty()
        val isBluetooth = d.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
            d.type == AudioDeviceInfo.TYPE_BLE_HEADSET
        if (!isBluetooth) return false
        if (d.address.isNotBlank() && d.address.equals(addr, ignoreCase = true)) return true
        val actualName = d.productName?.toString().orEmpty().trim().lowercase()
        val targetName = name.trim().lowercase()
        return actualName.isNotBlank() && targetName.isNotBlank() &&
            (actualName == targetName || actualName.contains(targetName) || targetName.contains(actualName))
    }

    @SuppressLint("MissingPermission")
    private fun targetHfpAvailable(): Boolean {
        val addr = getSharedPreferences(PREFS, MODE_PRIVATE).getString(KEY_ADDR, null) ?: return false
        return try { headsetProxy?.connectedDevices?.any { it.address.equals(addr, ignoreCase = true) } == true }
        catch (_: Exception) { false }
    }

    /** Only retries when a route mismatch is known, or the saved HFP endpoint is present but no route is reported. */
    private fun routeKnownWrong(): Boolean {
        val addr = getSharedPreferences(PREFS, MODE_PRIVATE).getString(KEY_ADDR, null) ?: return false
        val d: AudioDeviceInfo = audio.communicationDevice ?: return targetHfpAvailable()
        val targetSelected = routeMatchesTarget(d)
        Monitor.callRoute = "${d.productName} / type ${d.type} / ${d.address}" +
            if (targetSelected) " (TARGET)" else " (not target)"
        return !targetSelected
    }

    private fun maybeRepass() {
        if (!inCall || !active || closed) return
        refreshHfpSnapshot("route evaluation")
        if (rePasses >= 6 || !routeKnownWrong()) {
            if (inCall && !routeKnownWrong()) {
                GpsLog.add(this, "Route check: no confirmed mismatch; waiting for endpoint evidence")
            }
            return
        }
        if (CallRouteState.isArmed()) { // a pass is still running; look again shortly
            handler.removeCallbacks(repassNow)
            handler.postDelayed(repassNow, 1_500L)
            return
        }
        val now = SystemClock.elapsedRealtime()
        val wait = 4_000L - (now - lastPass)
        if (wait > 0) { // too soon after the last pass; retry when allowed
            handler.removeCallbacks(repassNow)
            handler.postDelayed(repassNow, wait + 50L)
            return
        }
        val name = getSharedPreferences(PREFS, MODE_PRIVATE).getString(KEY_NAME, null) ?: return
        lastPass = now
        rePasses++
        CallRouteState.arm(name)
        GpsLog.add(this, "Route mismatch confirmed; Accessibility retry $rePasses/6 for $name")
        notify("Call: correcting audio route ($rePasses/6)")
    }

    private fun onCallEnded() {
        handler.removeCallbacks(repassNow)
        handler.removeCallbacks(repassLater)
        if (inCall) {
            inCall = false
            CallRouteState.disarm()
            Monitor.callRoute = "Call ended"
            Monitor.hfpAudioState = "Idle"
            GpsLog.add(this, "Call ended; routing monitor disarmed")
        }
        notify(idleText())
    }

    // ---------- Service plumbing ----------

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            getSharedPreferences(PREFS, MODE_PRIVATE).edit().putBoolean(KEY_ENABLED, false).apply()
            GpsLog.add(this, "User requested service stop")
            closed = true
            stopGps()
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf(startId)
            return START_NOT_STICKY
        }
        // Started again (e.g. the phone just connected to the car) while idle:
        // give Android Auto a fresh 3 minutes to connect before shutting down.
        if (!active && !closed) {
            handler.removeCallbacks(shutdown)
            handler.postDelayed(shutdown, 180_000L)
        }
        return START_STICKY
    }

    override fun onDestroy() {
        closed = true
        try { audio.removeOnCommunicationDeviceChangedListener(commListener) } catch (e: Exception) {}
        try { tm.unregisterTelephonyCallback(callCallback) } catch (e: Exception) {}
        try { unregisterReceiver(btReceiver) } catch (e: Exception) {}
        try {
            headsetProxy?.let { getSystemService(android.bluetooth.BluetoothManager::class.java)?.adapter?.closeProfileProxy(BluetoothProfile.HEADSET, it) }
        } catch (_: Exception) {}
        headsetProxy = null
        carConnection?.type?.removeObserver(carObserver)
        carConnection = null
        stopGps()
        handler.removeCallbacksAndMessages(null)
        getSystemService(NotificationManager::class.java).cancel(NOTIF_ID)
        GpsLog.flush(this) // after the final "SESSION SUMMARY" line
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun idleText() = when {
        active && carConnected -> "Android Auto active: GPS forced on"
        active -> "Android Auto disconnected, stopping shortly"
        else -> "Waiting for Android Auto"
    }

    private fun createChannel() {
        val ch = NotificationChannel(CHANNEL, "GPS Keeper", NotificationManager.IMPORTANCE_LOW)
        getSystemService(NotificationManager::class.java).createNotificationChannel(ch)
    }

    private fun buildNotification(text: String, big: String? = null): Notification {
        val stopIntent = Intent(this, GpsKeeperService::class.java).setAction(ACTION_STOP)
        val stopPending = android.app.PendingIntent.getService(
            this, 71, stopIntent,
            android.app.PendingIntent.FLAG_UPDATE_CURRENT or android.app.PendingIntent.FLAG_IMMUTABLE
        )
        val openIntent = Intent(this, MainActivity::class.java)
        val openPending = android.app.PendingIntent.getActivity(
            this, 70, openIntent,
            android.app.PendingIntent.FLAG_UPDATE_CURRENT or android.app.PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL)
            .setContentIntent(openPending)
            .setContentTitle("GPS Keeper")
            .setContentText(text)
            .setSmallIcon(R.drawable.ic_gpskeeper_notification)
            .setOngoing(true)
            .addAction(android.R.drawable.ic_media_pause, "Stop", stopPending)
            .apply { if (big != null) setStyle(NotificationCompat.BigTextStyle().bigText(big)) }
            .build()
    }

    private fun notify(text: String, big: String? = null) {
        if (closed) return
        getSystemService(NotificationManager::class.java)
            .notify(NOTIF_ID, buildNotification(text, big))
    }

    companion object {
        const val CHANNEL = "gpskeeper"
        const val NOTIF_ID = 1
        const val PREFS = "gpskeeper"
        const val KEY_ADDR = "call_device_addr"
        const val KEY_NAME = "call_device_name"
        const val KEY_DEBUG = "last_debug"
        const val KEY_DIAG = "diagnostics"
        const val KEY_ENABLED = "service_enabled"
        const val KEY_A11Y_CONSENT = "accessibility_disclosure_accepted"
        const val ACTION_STOP = "com.example.gpskeeper.action.STOP"
    }
}
