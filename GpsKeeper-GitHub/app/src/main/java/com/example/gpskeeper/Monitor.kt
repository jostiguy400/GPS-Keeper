package com.example.gpskeeper

import android.content.Context
import android.location.Location
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.wifi.WifiInfo
import android.os.SystemClock

/** Counts events in a sliding 10-second window. */
class RateCounter {
    private val times = ArrayDeque<Long>()

    @Synchronized fun hit(now: Long) { times.addLast(now); trim(now) }
    @Synchronized fun per10s(now: Long): Int { trim(now); return times.size }
    @Synchronized fun clear() { times.clear() }

    private fun trim(now: Long) {
        while (times.isNotEmpty() && now - times.first() > 10_000L) times.removeFirst()
    }
}

/** Latest data and statistics for one location provider. */
class ProviderStats {
    private val rate = RateCounter()
    @Volatile var lastArrival = 0L
    @Volatile var worstGapMs = 0L
    @Volatile var total = 0L
    @Volatile var lat = 0.0
    @Volatile var lon = 0.0
    @Volatile var speedKmh = 0f
    @Volatile var accuracy = 0f
    @Volatile var bearing = 0f

    fun onFix(loc: Location, now: Long) {
        if (lastArrival > 0L) worstGapMs = maxOf(worstGapMs, now - lastArrival)
        lastArrival = now
        total++
        lat = loc.latitude
        lon = loc.longitude
        speedKmh = loc.speed * 3.6f
        accuracy = loc.accuracy
        bearing = loc.bearing
        rate.hit(now)
    }

    fun per10s(now: Long) = rate.per10s(now)

    fun reset() {
        lastArrival = 0L; worstGapMs = 0L; total = 0L
        rate.clear()
    }
}

/** Shared live state, written by the service and read by the main screen. */
object Monitor {
    val gps = ProviderStats()
    val fused = ProviderStats()
    val statusRate = RateCounter()
    val measRate = RateCounter()

    @Volatile var satsUsed = 0
    @Volatile var satsTotal = 0
    @Volatile var statusTotal = 0L
    @Volatile var measTotal = 0L
    @Volatile var carText = "not connected"
    @Volatile var gpsForced = false
    @Volatile var diagnostics = true
    @Volatile var engineEvent = "(none yet)"
    @Volatile var btEvent = "(none yet)"
    @Volatile var hfpDevices = "Not inspected yet"
    @Volatile var hfpAudioState = "Unknown"
    @Volatile var callRoute = "No active call"
    @Volatile var routeEvents = 0L

    fun reset() {
        gps.reset(); fused.reset()
        statusRate.clear(); measRate.clear()
        statusTotal = 0L; measTotal = 0L
    }

    // ---------- Wi-Fi ----------

    private fun band(mhz: Int) = when {
        mhz >= 5925 -> "6 GHz"
        mhz >= 4900 -> "5 GHz"
        mhz > 0 -> "2.4 GHz"
        else -> "?"
    }

    private fun standard(s: Int) = when (s) {
        4 -> "Wi-Fi 4"; 5 -> "Wi-Fi 5"; 6 -> "Wi-Fi 6"; 8 -> "Wi-Fi 7"; else -> "Wi-Fi"
    }

    @Suppress("DEPRECATION")
    private fun wifiInfos(ctx: Context): List<Pair<WifiInfo?, NetworkCapabilities>> {
        val cm = ctx.getSystemService(ConnectivityManager::class.java) ?: return emptyList()
        val out = ArrayList<Pair<WifiInfo?, NetworkCapabilities>>()
        for (net in cm.allNetworks) {
            val caps = cm.getNetworkCapabilities(net) ?: continue
            if (!caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) continue
            out.add(Pair(caps.transportInfo as? WifiInfo, caps))
        }
        return out
    }

    fun wifiText(ctx: Context): String {
        val list = wifiInfos(ctx)
        if (list.isEmpty()) return "  no Wi-Fi connection visible to this app"
        return list.joinToString("\n") { (wi, caps) ->
            val internet = if (caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)) "internet OK" else "no internet"
            if (wi == null) "  Wi-Fi network (details hidden), $internet"
            else "  ${standard(wi.wifiStandard)}, ${band(wi.frequency)} (${wi.frequency} MHz), " +
                "signal ${wi.rssi} dBm, link ${wi.txLinkSpeedMbps}/${wi.rxLinkSpeedMbps} Mbps (tx/rx), $internet"
        }
    }

    /** Coarse fingerprint used to log only meaningful Wi-Fi changes. */
    fun wifiKey(ctx: Context): String {
        val list = wifiInfos(ctx)
        if (list.isEmpty()) return "none"
        return list.joinToString(";") { (wi, _) ->
            if (wi == null) "hidden"
            else "${band(wi.frequency)}|${wi.rssi / 10}|${wi.txLinkSpeedMbps / 100}|${wi.rxLinkSpeedMbps / 100}"
        }
    }

    // ---------- Bluetooth ----------

    fun btText(ctx: Context): String {
        val am = ctx.getSystemService(AudioManager::class.java) ?: return "  unavailable"
        val names = am.getDevices(AudioManager.GET_DEVICES_OUTPUTS).mapNotNull {
            when (it.type) {
                AudioDeviceInfo.TYPE_BLUETOOTH_A2DP -> "${it.productName} (media/A2DP)"
                AudioDeviceInfo.TYPE_BLUETOOTH_SCO -> "${it.productName} (calls/hands-free)"
                AudioDeviceInfo.TYPE_BLE_HEADSET -> "${it.productName} (BLE audio)"
                else -> null
            }
        }
        val devices = if (names.isEmpty()) "  no Bluetooth audio device active" else names.joinToString("\n") { "  $it" }
        return "$devices\n  last event: $btEvent"
    }

    // ---------- Live screen text ----------

    private fun block(title: String, p: ProviderStats, now: Long): String {
        if (p.lastArrival == 0L) return "$title\n  no fixes yet\n\n"
        val age = (now - p.lastArrival) / 1000.0
        return "$title\n" +
            "  last fix ${"%.1f".format(age)} s ago, ${p.per10s(now)} fixes in last 10 s\n" +
            "  speed ${p.speedKmh.toInt()} km/h, accuracy ${p.accuracy.toInt()} m, heading ${p.bearing.toInt()}\u00B0\n" +
            "  ${"%.5f".format(p.lat)}, ${"%.5f".format(p.lon)}\n" +
            "  worst gap this session: ${p.worstGapMs / 1000} s\n\n"
    }

    fun snapshot(ctx: Context): String {
        val now = SystemClock.elapsedRealtime()
        val sb = StringBuilder()
        sb.append("Android Auto: $carText\n")
        sb.append("GPS held on by this app: ").append(if (gpsForced) "YES" else "no (waiting for Android Auto)").append("\n\n")
        sb.append(block("GPS PROVIDER (raw phone GPS)", gps, now))
        if (diagnostics) {
            sb.append(block("FUSED PROVIDER (closest to what Android Auto uses)", fused, now))
        } else {
            sb.append("FUSED PROVIDER\n  off (detailed diagnostics are switched off)\n\n")
        }
        if (diagnostics && gps.lastArrival > 0L && fused.lastArrival > 0L) {
            val r = FloatArray(1)
            Location.distanceBetween(gps.lat, gps.lon, fused.lat, fused.lon, r)
            sb.append("Distance between the two positions: ${r[0].toInt()} m\n\n")
        }
        sb.append("GNSS ENGINE\n")
        sb.append("  satellites used $satsUsed of $satsTotal\n")
        sb.append("  satellite updates, last 10 s: ${statusRate.per10s(now)}\n")
        sb.append(if (diagnostics) "  raw measurements, last 10 s: ${measRate.per10s(now)}\n"
                  else "  raw measurements: off\n")
        sb.append("  last engine event: $engineEvent\n\n")
        sb.append("WI-FI\n").append(wifiText(ctx)).append("\n\n")
        sb.append("BLUETOOTH\n").append(btText(ctx)).append("\n")
        sb.append("HFP HANDS-FREE\n  ").append(hfpDevices).append("\n  Audio: ").append(hfpAudioState).append("\n\n")
        sb.append("CALL ROUTING\n  ").append(callRoute).append("\n  route-change events: ").append(routeEvents)
        return sb.toString()
    }
}
