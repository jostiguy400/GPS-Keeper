package com.example.gpskeeper

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.Manifest
import android.content.Intent
import android.media.AudioManager
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.graphics.Typeface
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat

class MainActivity : AppCompatActivity() {

    private lateinit var status: TextView
    private lateinit var saved: TextView
    private lateinit var diag: TextView
    private lateinit var a11yStatus: TextView
    private lateinit var live: TextView
    private val ui = Handler(Looper.getMainLooper())
    private val liveTick = object : Runnable {
        override fun run() {
            live.text = Monitor.snapshot(this@MainActivity)
            ui.postDelayed(this, 2000L)
        }
    }
    private lateinit var spinner: Spinner
    private var devices: List<BluetoothDevice> = emptyList()

    private val askPerms =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { results ->
            if (results.values.all { it }) {
                step()
            } else {
                val denied = results.filterValues { !it }.keys.joinToString { it.substringAfterLast('.') }
                status.text = "Permission denied ($denied). Open Settings > Apps > GPS Keeper > " +
                    "Permissions, allow it, then tap the button again."
            }
        }

    private fun granted(p: String) =
        ContextCompat.checkSelfPermission(this, p) == PackageManager.PERMISSION_GRANTED

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        status = TextView(this).apply { textSize = 16f }
        val setup = Button(this).apply {
            text = "Set up and start"
            setOnClickListener { step() }
        }
        val label = TextView(this).apply {
            text = "\nBluetooth device for phone calls:"
            textSize = 16f
        }
        spinner = Spinner(this)
        val save = Button(this).apply {
            text = "Save selected device"
            setOnClickListener { saveDevice() }
        }
        saved = TextView(this).apply { textSize = 14f }
        val diagBtn = Button(this).apply {
            text = "Show audio diagnostics"
            setOnClickListener { showDiagnostics() }
        }
        diag = TextView(this).apply { textSize = 12f; setTextIsSelectable(true) }
        a11yStatus = TextView(this).apply { textSize = 14f }
        val liveTitle = TextView(this).apply {
            text = "\nLIVE MONITOR (updates every 2 seconds)"
            textSize = 16f
            setTypeface(null, Typeface.BOLD)
        }
        live = TextView(this).apply {
            textSize = 11f
            typeface = Typeface.MONOSPACE
        }
        val diagBox = CheckBox(this).apply {
            text = "Detailed GPS diagnostics (fused location, raw measurements, Wi-Fi). " +
                "Uses a little more battery. Takes effect from the next Android Auto session."
            isChecked = getSharedPreferences(GpsKeeperService.PREFS, MODE_PRIVATE)
                .getBoolean(GpsKeeperService.KEY_DIAG, true)
            setOnCheckedChangeListener { _, on ->
                getSharedPreferences(GpsKeeperService.PREFS, MODE_PRIVATE).edit()
                    .putBoolean(GpsKeeperService.KEY_DIAG, on).apply()
            }
        }
        val gpsLogBtn = Button(this).apply {
            text = "Show GPS log"
            setOnClickListener { diag.text = GpsLog.read(this@MainActivity) }
        }
        val gpsClearBtn = Button(this).apply {
            text = "Clear GPS log"
            setOnClickListener { GpsLog.clear(this@MainActivity); diag.text = "(log cleared)" }
        }
        val a11yBtn = Button(this).apply {
            text = "Enable call-audio helper (Accessibility)"
            setOnClickListener { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
        }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(status); addView(setup)
            addView(liveTitle); addView(live); addView(diagBox)
            addView(label); addView(spinner); addView(save); addView(saved)
            addView(a11yBtn); addView(a11yStatus)
            addView(diagBtn); addView(gpsLogBtn); addView(gpsClearBtn); addView(diag)
        }
        val scroll = ScrollView(this).apply {
            clipToPadding = false
            addView(root)
        }
        ViewCompat.setOnApplyWindowInsetsListener(scroll) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.setPadding(48, bars.top + 48, 48, bars.bottom + 48)
            insets
        }
        setContentView(scroll)
        status.text = "Tap the button and approve each prompt."
        showSaved()
    }

    override fun onPause() {
        super.onPause()
        ui.removeCallbacks(liveTick)
    }

    override fun onResume() {
        super.onResume()
        ui.removeCallbacks(liveTick)
        ui.post(liveTick)
        refreshDevices()
        val enabled = Settings.Secure.getString(
            contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        )?.contains(packageName) == true
        a11yStatus.text = if (enabled) "Call-audio helper: ON" else
            "Call-audio helper: OFF. Turn on GPS Keeper in Accessibility > Installed apps. " +
            "If it is greyed out: Settings > Apps > GPS Keeper > menu > Allow restricted settings."
    }

    @SuppressLint("MissingPermission")
    private fun refreshDevices() {
        if (!granted(Manifest.permission.BLUETOOTH_CONNECT)) return
        val adapter = getSystemService(BluetoothManager::class.java)?.adapter
        devices = adapter?.bondedDevices?.sortedBy { it.name ?: "" } ?: emptyList()
        spinner.adapter = ArrayAdapter(
            this, android.R.layout.simple_spinner_dropdown_item,
            devices.map { "${it.name} (${it.address})" }
        )
        val savedAddr = getSharedPreferences(GpsKeeperService.PREFS, MODE_PRIVATE)
            .getString(GpsKeeperService.KEY_ADDR, null)
        val idx = devices.indexOfFirst { it.address == savedAddr }
        if (idx >= 0) spinner.setSelection(idx)
    }

    @SuppressLint("MissingPermission")
    private fun saveDevice() {
        val d = devices.getOrNull(spinner.selectedItemPosition) ?: return
        getSharedPreferences(GpsKeeperService.PREFS, MODE_PRIVATE).edit()
            .putString(GpsKeeperService.KEY_ADDR, d.address)
            .putString(GpsKeeperService.KEY_NAME, d.name)
            .apply()
        showSaved()
    }

    private fun showDiagnostics() {
        val am = getSystemService(AudioManager::class.java)
        val now = am.availableCommunicationDevices.joinToString("\n") {
            "type ${it.type} | ${it.productName} | ${it.address}"
        }.ifEmpty { "(none)" }
        val last = getSharedPreferences(GpsKeeperService.PREFS, MODE_PRIVATE)
            .getString(GpsKeeperService.KEY_DEBUG, "(no call recorded yet)")
        diag.text = "Offered right now:\n$now\n\nLast call:\n$last"
    }

    private fun showSaved() {
        val name = getSharedPreferences(GpsKeeperService.PREFS, MODE_PRIVATE)
            .getString(GpsKeeperService.KEY_NAME, null)
        saved.text = if (name == null) "No device saved yet." else "Saved: $name"
    }

    /** Walks through the required permissions one at a time, then (re)starts the service. */
    private fun step() {
        val needed = mutableListOf(
            Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.ACCESS_COARSE_LOCATION,
            Manifest.permission.BLUETOOTH_CONNECT,
            Manifest.permission.READ_PHONE_STATE
        )
        if (Build.VERSION.SDK_INT >= 33) needed += Manifest.permission.POST_NOTIFICATIONS
        val missing = needed.filter { !granted(it) }
        if (missing.isNotEmpty()) {
            askPerms.launch(missing.toTypedArray()); return
        }
        if (!granted(Manifest.permission.ACCESS_BACKGROUND_LOCATION)) {
            status.text = "Choose \"Allow all the time\" for location."
            askPerms.launch(arrayOf(Manifest.permission.ACCESS_BACKGROUND_LOCATION)); return
        }
        val pm = getSystemService(PowerManager::class.java)
        if (!pm.isIgnoringBatteryOptimizations(packageName)) {
            status.text = "Allow the app to ignore battery optimization, then tap the button again."
            startActivity(
                Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS)
                    .setData(Uri.parse("package:$packageName"))
            )
            return
        }
        refreshDevices()
        val svc = Intent(this, GpsKeeperService::class.java)
        stopService(svc) // restart so newly granted permissions take effect
        ContextCompat.startForegroundService(this, svc)
        status.text = "Ready. The service starts when you connect to your car, forces GPS on " +
            "and routes calls to your saved device, and shuts itself down after Android Auto disconnects."
    }
}
