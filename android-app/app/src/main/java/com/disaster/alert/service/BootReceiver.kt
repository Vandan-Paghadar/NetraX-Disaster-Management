package com.disaster.alert.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.disaster.alert.data.AppPreferences

class BootReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != Intent.ACTION_BOOT_COMPLETED) return

        val prefs = AppPreferences(context)
        if (!prefs.monitoringEnabled) return

        try {
            DisasterMonitorService.start(context)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to auto-start DisasterMonitorService on boot", e)
        }
    }

    companion object {
        private const val TAG = "BootReceiver"
    }
}
