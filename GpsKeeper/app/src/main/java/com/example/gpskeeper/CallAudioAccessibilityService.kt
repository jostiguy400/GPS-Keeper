package com.example.gpskeeper

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.graphics.Rect
import android.os.SystemClock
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

    override fun onInterrupt() {}

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (!CallRouteState.isArmed()) {
            previousTarget = null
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
        val phoneRoots = roots.filter {
            val p = it.packageName?.toString() ?: ""
            p.contains("dialer") || p.contains("incallui") || p.contains("telecom") || p.contains("phone")
        }
        if (phoneRoots.isEmpty()) return
        val pkg = phoneRoots.first().packageName?.toString() ?: "?"

        // Step 2: the device list is open, so tap the saved device.
        for (root in phoneRoots) {
            val item = find(root) { isDeviceItem(it, target) }
            if (item != null && tap(item)) {
                lastAction = now
                record("Tapped \"${label(item)}\" in $pkg")
                CallRouteState.disarm()
                return
            }
        }

        // Step 1: open the audio output list.
        if (CallRouteState.attempts >= MAX_ATTEMPTS) {
            val all = phoneRoots.joinToString("\n---\n") { dump(it) }
            record("Gave up. Could not find \"$target\" in $pkg.\nVisible items:\n$all")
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
        val l = label(n).lowercase()
        return isAudioMenuLabel(l) || l.contains("bluetooth")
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

    private fun dump(root: AccessibilityNodeInfo): String {
        val sb = StringBuilder()
        fun walk(n: AccessibilityNodeInfo, depth: Int) {
            if (depth > 40 || sb.length > 3000) return
            val l = label(n)
            if (l.isNotBlank()) sb.append(if (n.isClickable) "[tap] " else "      ").append(l).append('\n')
            for (i in 0 until n.childCount) n.getChild(i)?.let { walk(it, depth + 1) }
        }
        walk(root, 0)
        return sb.toString().ifBlank { "(nothing readable)" }
    }

    private fun record(text: String) {
        getSharedPreferences(GpsKeeperService.PREFS, MODE_PRIVATE).edit()
            .putString(GpsKeeperService.KEY_DEBUG, text).apply()
    }

    companion object { private const val MAX_ATTEMPTS = 6 }
}
