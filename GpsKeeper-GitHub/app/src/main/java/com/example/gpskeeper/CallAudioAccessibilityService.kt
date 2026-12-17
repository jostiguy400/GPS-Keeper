package com.example.gpskeeper

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.graphics.Rect
import android.os.SystemClock
import android.os.Handler
import android.os.Looper
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

/**
 * While a call is armed, looks for the audio-output button in the in-call screen,
 * opens it, and taps the Bluetooth device the user saved.
 */
class CallAudioAccessibilityService : AccessibilityService() {

    private var lastAction = 0L
    private var waitMs = 700L
    private var previousTarget: String? = null
    private var lastWindowSignature = ""
    private val pollHandler = Handler(Looper.getMainLooper())
    private val poll = object : Runnable {
        override fun run() {
            if (CallRouteState.isArmed()) processCurrentUi()
            pollHandler.postDelayed(this, if (CallRouteState.isArmed()) 850L else 2_500L)
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        pollHandler.removeCallbacks(poll)
        pollHandler.post(poll)
    }

    override fun onInterrupt() { pollHandler.removeCallbacks(poll) }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) { processCurrentUi() }

    private fun processCurrentUi() {
        if (!CallRouteState.isArmed()) {
            previousTarget = null
            lastWindowSignature = ""
            waitMs = 700L
            return
        }
        val now = SystemClock.elapsedRealtime()
        if (now - lastAction < waitMs) return
        val target = CallRouteState.target ?: return
        if (target != previousTarget) {
            previousTarget = target
            lastAction = 0L
            waitMs = 700L
        }

        // Search every window (the device list may be a separate sheet or dialog).
        val roots = ArrayList<AccessibilityNodeInfo>()
        windows.forEach { w -> w.root?.let { roots.add(it) } }
        rootInActiveWindow?.let { roots.add(it) }
        val phoneRoots = roots.distinctBy { root ->
            "${root.packageName}:${root.windowId}:${root.childCount}"
        }.filter {
            val p = it.packageName?.toString()?.lowercase() ?: ""
            p.contains("dialer") || p.contains("incallui") || p.contains("telecom") || p.contains("phone")
        }
        if (phoneRoots.isEmpty()) return
        val pkg = phoneRoots.first().packageName?.toString() ?: "?"
        val signature = phoneRoots.joinToString("|") { "${it.packageName}:${it.childCount}" }
        if (signature != lastWindowSignature) {
            lastWindowSignature = signature
            record("Call UI detected: $pkg; inspecting audio controls")
        }

        // Step 2: the device list is open, so tap the saved device.
        for (root in phoneRoots) {
            val item = find(root) { isDeviceItem(it, target) }
            if (item != null && tap(item)) {
                lastAction = now
                record("Selected the saved Bluetooth device in $pkg; awaiting independent route confirmation")
                CallRouteState.disarm()
                return
            }
        }

        // Step 1: open the audio output list.
        if (CallRouteState.attempts >= MAX_ATTEMPTS) {
            val controls = phoneRoots.joinToString("\n---\n") { dumpRouteControls(it, target) }
            record("Gave up. Could not find the preferred call-audio control for \"$target\" in $pkg.\nRoute-related controls only:\n$controls")
            CallRouteState.disarm()
            return
        }
        for (root in phoneRoots) {
            val button = find(root) { isAudioButton(it) }
            if (button != null && tap(button)) {
                CallRouteState.attempts++
                lastAction = now
                waitMs = 1200L // give the list time to appear
                return
            }
        }
    }

    private fun norm(s: String) = s.lowercase().filter { it.isLetterOrDigit() }

    private fun isAudioMenuLabel(l: String) =
        l.contains("audio output") || l.contains("audio route") || l.contains("switch audio")

    private fun isAudioButton(n: AccessibilityNodeInfo): Boolean {
        val l = label(n).lowercase().trim()
        if (l.isBlank()) return false
        // Prefer explicit route-selector labels; generic Bluetooth labels are a fallback
        // because some OEM dialers expose only an icon description.
        return isAudioMenuLabel(l) || l in setOf("audio", "speaker", "bluetooth", "bluetooth audio", "phone audio")
    }

    private fun isDeviceItem(n: AccessibilityNodeInfo, target: String): Boolean {
        val l = label(n)
        if (l.isBlank() || isAudioMenuLabel(l.lowercase())) return false
        val item = norm(l)
        val wanted = norm(target)
        return wanted.isNotEmpty() && (item == wanted || item.contains(wanted))
    }

    private fun label(n: AccessibilityNodeInfo): String {
        val text = n.text?.toString()?.trim().orEmpty()
        if (text.isNotEmpty()) return text
        return n.contentDescription?.toString()?.trim().orEmpty()
    }

    private fun find(
        node: AccessibilityNodeInfo, depth: Int = 0, match: (AccessibilityNodeInfo) -> Boolean
    ): AccessibilityNodeInfo? {
        if (depth > 40) return null
        if (match(node)) return node
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            find(child, depth + 1, match)?.let { return it }
        }
        return null
    }

    /** Tries a normal click on the node or its ancestors, then a simulated finger tap. */
    private fun tap(node: AccessibilityNodeInfo): Boolean {
        var n: AccessibilityNodeInfo? = node
        repeat(6) {
            val cur = n ?: return@repeat
            if (cur.isClickable && cur.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return true
            n = cur.parent
        }
        val r = Rect()
        node.getBoundsInScreen(r)
        if (r.isEmpty) return false
        val path = Path().apply { moveTo(r.exactCenterX(), r.exactCenterY()) }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, 80))
            .build()
        // dispatchGesture() only confirms that Android accepted the gesture,
        // not that the target control acted. The service verifies the resulting
        // communication-device route independently and retries if it did not.
        return dispatchGesture(gesture, null, null)
    }

    /** Logs only route-related labels; never dumps arbitrary call-screen/contact content. */
    private fun dumpRouteControls(root: AccessibilityNodeInfo, target: String): String {
        val sb = StringBuilder()
        val targetNorm = norm(target)
        fun walk(n: AccessibilityNodeInfo, depth: Int) {
            if (depth > 40 || sb.length > 1200) return
            val l = label(n)
            val low = l.lowercase()
            val routeRelated = isAudioMenuLabel(low) || low.contains("bluetooth") ||
                low.contains("speaker") || low.contains("audio") ||
                (targetNorm.isNotEmpty() && norm(l).contains(targetNorm))
            if (l.isNotBlank() && routeRelated) {
                sb.append(if (n.isClickable) "[interactive] " else "").append(l.take(100)).append('\n')
            }
            for (i in 0 until n.childCount) n.getChild(i)?.let { walk(it, depth + 1) }
        }
        walk(root, 0)
        return sb.toString().ifBlank { "(no route-related labels exposed by this dialer)" }
    }

    override fun onDestroy() {
        pollHandler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    private fun record(text: String) {
        getSharedPreferences(GpsKeeperService.PREFS, MODE_PRIVATE).edit()
            .putString(GpsKeeperService.KEY_DEBUG, text).apply()
    }

    companion object { private const val MAX_ATTEMPTS = 6 }
}
