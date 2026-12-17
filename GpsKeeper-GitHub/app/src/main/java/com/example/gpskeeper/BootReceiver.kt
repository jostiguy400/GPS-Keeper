package com.example.gpskeeper

import android.bluetooth.BluetoothDevice
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat

/**
 * Starts the background service without the app being opened.
 * Triggers: phone boot, app update/reinstall, and any Bluetooth device connecting
 * (your car connecting is what starts Android Auto, so this catches it too).
 * Starting an already-running service is harmless.
 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val enabled = context.getSharedPreferences(GpsKeeperService.PREFS, Context.MODE_PRIVATE)
            .getBoolean(GpsKeeperService.KEY_ENABLED, false)
        if (!enabled) return
        when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_MY_PACKAGE_REPLACED,
            BluetoothDevice.ACTION_ACL_CONNECTED -> try {
                ContextCompat.startForegroundService(
                    context, Intent(context, GpsKeeperService::class.java)
                )
            } catch (e: Exception) {
                // The system refused; open the app once manually.
            }
        }
    }
}
