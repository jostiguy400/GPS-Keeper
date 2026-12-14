package com.example.gpskeeper

import android.content.Context
import android.os.Handler
import android.os.Looper
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Small persistent event log (last 300 lines) shown in the app to diagnose GPS gaps.
 * Lines are kept in memory and written to storage in batches (at most every 3 s),
 * instead of rewriting the whole log on every single line.
 */
object GpsLog {
    private const val KEY = "gps_log"
    private const val MAX_LINES = 300
    private const val FLUSH_DELAY_MS = 3_000L
    private val lines = ArrayDeque<String>()
    private var loaded = false
    private var dirty = false
    private var appContext: Context? = null
    private val fmt = SimpleDateFormat("HH:mm:ss", Locale.US)
    private val handler = Handler(Looper.getMainLooper())
    private val flushRunnable = Runnable { writeNow() }

    private fun prefs(ctx: Context) =
        ctx.applicationContext.getSharedPreferences(GpsKeeperService.PREFS, Context.MODE_PRIVATE)

    @Synchronized
    private fun load(ctx: Context) {
        if (loaded) return
        loaded = true
        appContext = ctx.applicationContext
        prefs(ctx).getString(KEY, null)?.lines()?.filter { it.isNotBlank() }?.let { lines.addAll(it) }
    }

    @Synchronized
    private fun writeNow() {
        val ctx = appContext ?: return
        if (!dirty) return
        dirty = false
        prefs(ctx).edit().putString(KEY, lines.joinToString("\n")).apply()
    }

    @Synchronized
    fun add(ctx: Context, message: String) {
        load(ctx)
        lines.addLast("${fmt.format(Date())}  $message")
        while (lines.size > MAX_LINES) lines.removeFirst()
        if (!dirty) {
            dirty = true
            handler.postDelayed(flushRunnable, FLUSH_DELAY_MS)
        }
    }

    /** Write any pending lines immediately (called when the service stops). */
    @Synchronized
    fun flush(ctx: Context) {
        load(ctx)
        handler.removeCallbacks(flushRunnable)
        writeNow()
    }

    @Synchronized
    fun read(ctx: Context): String {
        load(ctx)
        return if (lines.isEmpty()) "(nothing logged yet)" else lines.joinToString("\n")
    }

    @Synchronized
    fun clear(ctx: Context) {
        load(ctx)
        lines.clear()
        dirty = false
        handler.removeCallbacks(flushRunnable)
        prefs(ctx).edit().remove(KEY).apply()
    }
}
