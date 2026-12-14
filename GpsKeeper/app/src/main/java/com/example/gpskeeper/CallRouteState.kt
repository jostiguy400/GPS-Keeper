package com.example.gpskeeper

import android.os.SystemClock

/** Shared flag: the main service arms it when a call starts, the accessibility service acts on it. */
object CallRouteState {
    @Volatile var target: String? = null
    @Volatile var attempts = 0
    @Volatile private var armedUntil = 0L

    fun arm(name: String) {
        target = name
        attempts = 0
        armedUntil = SystemClock.elapsedRealtime() + 40_000L
    }

    fun disarm() { armedUntil = 0L }

    fun isArmed() = SystemClock.elapsedRealtime() < armedUntil
}
