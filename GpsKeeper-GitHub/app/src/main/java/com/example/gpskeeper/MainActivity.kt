package com.example.gpskeeper

import android.Manifest
import android.annotation.SuppressLint
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.CheckBox
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.ComponentActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat

class MainActivity : ComponentActivity() {
    private val bg = Color.rgb(8, 15, 28)
    private val surface = Color.rgb(17, 29, 47)
    private val surface2 = Color.rgb(22, 38, 59)
    private val accent = Color.rgb(69, 220, 194)
    private val muted = Color.rgb(155, 174, 196)
    private val white = Color.rgb(240, 247, 255)
    private lateinit var status: TextView
    private lateinit var saved: TextView
    private lateinit var diag: TextView
    private lateinit var a11yStatus: TextView
    private lateinit var live: TextView
    private lateinit var spinner: Spinner
    private val ui = Handler(Looper.getMainLooper())
    private var devices: List<android.bluetooth.BluetoothDevice> = emptyList()

    private val liveTick = object : Runnable {
        override fun run() {
            if (::live.isInitialized) live.text = Monitor.snapshot(this@MainActivity)
            ui.postDelayed(this, 2500L)
        }
    }

    private val askPerms = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { results ->
        if (results.values.all { it }) step() else {
            val denied = results.filterValues { !it }.keys.joinToString { it.substringAfterLast('.') }
            setStatus("Permissions needed: $denied. Review app permissions and try again.", false)
        }
    }

    private fun granted(p: String) = ContextCompat.checkSelfPermission(this, p) == PackageManager.PERMISSION_GRANTED

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = bg
        window.navigationBarColor = bg
        window.decorView.systemUiVisibility = 0

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(18), dp(20), dp(28))
            setBackgroundColor(bg)
        }
        val scroll = ScrollView(this).apply { clipToPadding = false; addView(root) }
        ViewCompat.setOnApplyWindowInsetsListener(scroll) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.setPadding(0, bars.top, 0, bars.bottom)
            insets
        }
        setContentView(scroll)

        val brand = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val mark = ImageView(this).apply {
            setImageResource(R.drawable.ic_gpskeeper_foreground)
            scaleType = ImageView.ScaleType.FIT_CENTER
            background = rounded(surface2, 18)
            setPadding(dp(4), dp(4), dp(4), dp(4))
            layoutParams = LinearLayout.LayoutParams(dp(58), dp(58))
            contentDescription = "GPS Keeper compass and location marker"
        }
        val brandText = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(14), 0, 0, 0) }
        brandText.addView(text("GPS KEEPER", 21f, white, true, letterSpacing = .08f))
        brandText.addView(text("DRIVE CONNECTED. STAY LOCKED.", 10f, muted, true, letterSpacing = .12f))
        brand.addView(mark); brand.addView(brandText)
        root.addView(brand)
        root.addView(space(22))

        root.addView(sectionLabel("OVERVIEW"))
        val hero = card(surface, 20)
        hero.addView(text("Your connection companion", 20f, white, true))
        hero.addView(text("Keeps GPS updates active during Android Auto sessions and helps route cellular calls to your selected Bluetooth device.", 13f, muted))
        hero.addView(space(14))
        status = text("Waiting for setup", 14f, accent, true)
        hero.addView(status)
        root.addView(hero)
        root.addView(space(14))

        val actions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val start = actionButton("START GPS KEEPER", accent, bg) { step() }
        val stop = actionButton("STOP", surface2, white) {
            getSharedPreferences(GpsKeeperService.PREFS, MODE_PRIVATE).edit().putBoolean(GpsKeeperService.KEY_ENABLED, false).apply()
            stopService(Intent(this, GpsKeeperService::class.java))
            setStatus("Stopped. GPS Keeper will not monitor the car until you start it again.", false)
            Monitor.gpsForced = false
        }
        actions.addView(start, LinearLayout.LayoutParams(0, dp(52), 1f))
        actions.addView(spaceWidth(10))
        actions.addView(stop, LinearLayout.LayoutParams(dp(92), dp(52)))
        root.addView(actions)
        root.addView(space(22))

        root.addView(sectionLabel("CALL AUDIO ROUTING"))
        val routeCard = card(surface, 18)
        routeCard.addView(text("Preferred hands-free device", 17f, white, true))
        routeCard.addView(text("Choose the factory Bluetooth system you want to use for phone calls. GPS Keeper will monitor HFP and the active Android communication route, then use the call interface when a correction is needed.", 12f, muted))
        root.addView(routeCard)
        spinner = Spinner(this).apply {
            background = rounded(surface2, 12)
            setPadding(dp(10), dp(5), dp(10), dp(5))
        }
        routeCard.addView(space(10)); routeCard.addView(spinner)
        val routeButtons = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val refresh = actionButton("REFRESH DEVICES", surface2, white) { refreshDevices() }
        val save = actionButton("SAVE DEVICE", accent, bg) { saveDevice() }
        routeButtons.addView(refresh, LinearLayout.LayoutParams(0, dp(46), 1f))
        routeButtons.addView(spaceWidth(8))
        routeButtons.addView(save, LinearLayout.LayoutParams(0, dp(46), 1f))
        routeCard.addView(space(10)); routeCard.addView(routeButtons)
        saved = text("No call device selected", 12f, muted)
        routeCard.addView(space(10)); routeCard.addView(saved)
        root.addView(space(12))

        val accessCard = card(surface, 18)
        accessCard.addView(text("Call-audio automation", 16f, white, true))
        accessCard.addView(text("Accessibility is used only to interact with the in-call audio selector. It does not read message content or type on your behalf. You remain in control and can disable the service at any time.", 12f, muted))
        a11yStatus = text("Accessibility status: checking…", 12f, accent, true)
        accessCard.addView(space(8)); accessCard.addView(a11yStatus)
        accessCard.addView(space(8))
        accessCard.addView(actionButton("REVIEW ACCESSIBILITY SETTINGS", surface2, white) { requestAccessibilityConsent() })
        root.addView(accessCard)
        root.addView(space(22))

        root.addView(sectionLabel("LIVE SYSTEM MONITOR"))
        val monitorCard = card(surface, 18)
        monitorCard.addView(text("Live telemetry", 16f, white, true))
        monitorCard.addView(text("Refreshes every 2.5 seconds while this screen is open.", 11f, muted))
        val diagBox = CheckBox(this).apply {
            text = "Detailed GPS diagnostics (fused provider, raw GNSS, Wi-Fi)"
            setTextColor(muted); textSize = 12f; buttonTintList = android.content.res.ColorStateList.valueOf(accent)
            isChecked = getSharedPreferences(GpsKeeperService.PREFS, MODE_PRIVATE).getBoolean(GpsKeeperService.KEY_DIAG, true)
            setOnCheckedChangeListener { _, on -> getSharedPreferences(GpsKeeperService.PREFS, MODE_PRIVATE).edit().putBoolean(GpsKeeperService.KEY_DIAG, on).apply() }
        }
        monitorCard.addView(space(8)); monitorCard.addView(diagBox)
        live = text("Waiting for telemetry…", 11f, Color.rgb(190, 211, 231), false).apply {
            typeface = Typeface.create("monospace", Typeface.NORMAL); setTextIsSelectable(true)
            setPadding(dp(12), dp(12), dp(12), dp(12)); background = rounded(bg, 12)
        }
        monitorCard.addView(space(8)); monitorCard.addView(live)
        root.addView(monitorCard)
        root.addView(space(12))

        val tools = card(surface, 18)
        tools.addView(text("Diagnostics & logs", 16f, white, true))
        diag = text("Select a diagnostic action to inspect the latest routing state or GPS history.", 11f, muted).apply { setTextIsSelectable(true) }
        tools.addView(space(8))
        tools.addView(actionButton("AUDIO ROUTING DIAGNOSTICS", surface2, white) { showDiagnostics() })
        tools.addView(space(7))
        tools.addView(actionButton("VIEW GPS EVENT LOG", surface2, white) { diag.text = GpsLog.read(this@MainActivity) })
        tools.addView(space(7))
        tools.addView(actionButton("CLEAR GPS EVENT LOG", surface2, white) { GpsLog.clear(this@MainActivity); diag.text = "Event log cleared." })
        tools.addView(space(7))
        tools.addView(actionButton("BATTERY OPTIMIZATION SETTINGS (OPTIONAL)", surface2, white) {
            startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
        })
        tools.addView(space(10)); tools.addView(diag)
        root.addView(tools)
        root.addView(space(16))
        root.addView(text("GPS Keeper 1.4.0 • Diagnostic build", 10f, muted, false).apply { gravity = Gravity.CENTER })

        setStatus("Ready when you are. Select your Audi Bluetooth device, then start GPS Keeper.", false)
        showSaved()
        refreshDevices()
    }

    override fun onPause() { super.onPause(); ui.removeCallbacks(liveTick) }
    override fun onResume() {
        super.onResume(); ui.removeCallbacks(liveTick); ui.post(liveTick)
        if (::a11yStatus.isInitialized) updateAccessibilityStatus()
        if (::spinner.isInitialized) refreshDevices()
    }

    private fun requestAccessibilityConsent() {
        val accepted = getSharedPreferences(GpsKeeperService.PREFS, MODE_PRIVATE).getBoolean(GpsKeeperService.KEY_A11Y_CONSENT, false)
        if (accepted) {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)); return
        }
        AlertDialog.Builder(this)
            .setTitle("Enable call-audio assistance?")
            .setMessage("GPS Keeper uses Android Accessibility to find and select your saved Bluetooth device in the active phone-call audio menu. This is necessary because Android does not provide ordinary apps with unrestricted control over another app's cellular-call audio route. It only inspects labels needed to find the audio selector and your chosen device; it does not store or transmit message or contact content. You can turn it off in Android Accessibility settings at any time.")
            .setNegativeButton("Not now", null)
            .setPositiveButton("I understand and agree") { _, _ ->
                getSharedPreferences(GpsKeeperService.PREFS, MODE_PRIVATE).edit().putBoolean(GpsKeeperService.KEY_A11Y_CONSENT, true).apply()
                startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            }.show()
    }

    private fun updateAccessibilityStatus() {
        val enabled = Settings.Secure.getString(contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
            ?.split(':')?.any { it.contains(packageName, ignoreCase = true) } == true
        a11yStatus.text = if (enabled) "● ENABLED — call selector automation is available" else "○ DISABLED — enable GPS Keeper under Installed apps in Accessibility settings"
    }

    @SuppressLint("MissingPermission")
    private fun refreshDevices() {
        if (!granted(Manifest.permission.BLUETOOTH_CONNECT)) {
            spinner.adapter = spinnerAdapter(listOf("Grant Bluetooth permission to list paired devices")); return
        }
        val adapter = getSystemService(android.bluetooth.BluetoothManager::class.java)?.adapter
        devices = try { adapter?.bondedDevices?.sortedBy { it.name ?: "" } ?: emptyList() } catch (_: SecurityException) { emptyList() }
        spinner.adapter = spinnerAdapter(devices.map { "${it.name ?: "Bluetooth device"}  •  ${it.address}" }.ifEmpty { listOf("No paired Bluetooth devices found") })
        val savedAddr = getSharedPreferences(GpsKeeperService.PREFS, MODE_PRIVATE).getString(GpsKeeperService.KEY_ADDR, null)
        val idx = devices.indexOfFirst { it.address == savedAddr }
        if (idx >= 0) spinner.setSelection(idx)
    }

    @SuppressLint("MissingPermission")
    private fun saveDevice() {
        val d = devices.getOrNull(spinner.selectedItemPosition)
        if (d == null) { setStatus("No paired Bluetooth device is available to save.", false); return }
        getSharedPreferences(GpsKeeperService.PREFS, MODE_PRIVATE).edit().putString(GpsKeeperService.KEY_ADDR, d.address).putString(GpsKeeperService.KEY_NAME, d.name).apply()
        showSaved(); setStatus("Saved ${d.name ?: "Bluetooth device"} as the preferred call-audio endpoint.", true)
    }

    private fun showDiagnostics() {
        val am = getSystemService(AudioManager::class.java)
        val available = am.availableCommunicationDevices.joinToString("\\n") { "type ${it.type} | ${it.productName} | ${it.address}" }.ifEmpty { "(none reported)" }
        val current = am.communicationDevice?.let { "${it.productName} | type ${it.type} | ${it.address}" } ?: "(none reported)"
        val last = getSharedPreferences(GpsKeeperService.PREFS, MODE_PRIVATE).getString(GpsKeeperService.KEY_DEBUG, "(no Accessibility action recorded yet)")
        diag.text = "CURRENT COMMUNICATION ROUTE\\n$current\\n\\nAVAILABLE ENDPOINTS\\n$available\\n\\nHFP STATUS\\n${Monitor.hfpDevices}\\nAudio: ${Monitor.hfpAudioState}\\n\\nLAST ACCESSIBILITY ACTION\\n$last\\n\\nRECENT EVENT LOG\\n${GpsLog.read(this).takeLast(5000)}"
    }

    private fun showSaved() {
        val name = getSharedPreferences(GpsKeeperService.PREFS, MODE_PRIVATE).getString(GpsKeeperService.KEY_NAME, null)
        saved.text = if (name == null) "No preferred device saved yet." else "✓ Preferred device: $name"
    }

    private fun step() {
        val needed = mutableListOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.READ_PHONE_STATE)
        if (Build.VERSION.SDK_INT >= 33) needed += Manifest.permission.POST_NOTIFICATIONS
        val missing = needed.filterNot { granted(it) }
        if (missing.isNotEmpty()) { askPerms.launch(missing.toTypedArray()); return }
        if (!granted(Manifest.permission.ACCESS_BACKGROUND_LOCATION)) {
            AlertDialog.Builder(this)
                .setTitle("Allow location while driving")
                .setMessage("GPS Keeper needs background location permission to keep requesting GPS updates while Android Auto is projected and the app is not on screen. Location is used locally for the GPS-continuity function; this app does not upload your location.")
                .setNegativeButton("Not now", null)
                .setPositiveButton("Continue") { _, _ -> askPerms.launch(arrayOf(Manifest.permission.ACCESS_BACKGROUND_LOCATION)) }
                .show()
            return
        }
        refreshDevices()
        val svc = Intent(this, GpsKeeperService::class.java)
        getSharedPreferences(GpsKeeperService.PREFS, MODE_PRIVATE).edit().putBoolean(GpsKeeperService.KEY_ENABLED, true).apply()
        stopService(svc)
        try {
            ContextCompat.startForegroundService(this, svc)
            setStatus("Running. GPS monitoring starts when Android Auto connects.", true)
        } catch (e: Exception) { setStatus("Could not start service: ${e.javaClass.simpleName}. Open the app and try again.", false) }
    }

    private fun setStatus(message: String, positive: Boolean) { status.text = message; status.setTextColor(if (positive) accent else white) }

    private fun spinnerAdapter(items: List<String>): ArrayAdapter<String> = object : ArrayAdapter<String>(this, android.R.layout.simple_spinner_item, items) {
        init { setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item) }
        override fun getView(position: Int, convertView: View?, parent: android.view.ViewGroup): View = super.getView(position, convertView, parent).also {
            (it as? TextView)?.setTextColor(white)
        }
        override fun getDropDownView(position: Int, convertView: View?, parent: android.view.ViewGroup): View = super.getDropDownView(position, convertView, parent).also {
            (it as? TextView)?.apply { setTextColor(white); setBackgroundColor(surface2); setPadding(dp(12), dp(12), dp(12), dp(12)) }
        }
    }

    private fun card(color: Int, radius: Int): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(16), dp(16), dp(16)); background = rounded(color, radius)
    }
    private fun text(value: String, size: Float, color: Int, bold: Boolean = false, letterSpacing: Float = 0f) = TextView(this).apply {
        text = value; textSize = size; setTextColor(color); if (bold) setTypeface(null, Typeface.BOLD); this.letterSpacing = letterSpacing; setLineSpacing(dp(2).toFloat(), 1f)
    }
    private fun sectionLabel(value: String) = text(value, 10f, accent, true, .16f).apply { setPadding(dp(2), 0, 0, dp(9)) }
    private fun actionButton(label: String, color: Int, foreground: Int, click: () -> Unit) = Button(this).apply {
        text = label; textSize = 10f; setTextColor(foreground); isAllCaps = false; setTypeface(null, Typeface.BOLD)
        background = rounded(color, 13); setPadding(dp(10), 0, dp(10), 0); minHeight = dp(44); setOnClickListener { click() }
    }
    private fun rounded(color: Int, radius: Int) = GradientDrawable().apply { setColor(color); cornerRadius = dp(radius).toFloat() }
    private fun space(h: Int) = View(this).apply { layoutParams = LinearLayout.LayoutParams(1, dp(h)) }
    private fun spaceWidth(w: Int) = View(this).apply { layoutParams = LinearLayout.LayoutParams(dp(w), 1) }
    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
}
