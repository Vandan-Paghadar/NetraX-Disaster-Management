package com.disaster.alert.data

import android.content.Context
import android.content.SharedPreferences

class AppPreferences(context: Context) {

    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    var serverUrl: String
        get() = normalizeUrl(prefs.getString(KEY_SERVER_URL, DEFAULT_SERVER_URL) ?: DEFAULT_SERVER_URL)
        set(value) {
            prefs.edit().putString(KEY_SERVER_URL, normalizeUrl(value)).apply()
        }

    var minSeverityLevel: Int
        get() = prefs.getInt(KEY_MIN_SEVERITY_LEVEL, DEFAULT_MIN_SEVERITY)
        set(value) {
            val clamped = value.coerceIn(1, 3)
            prefs.edit().putInt(KEY_MIN_SEVERITY_LEVEL, clamped).apply()
        }

    var lastAckAlertId: Int
        get() = prefs.getInt(KEY_LAST_ACK_ALERT_ID, 0)
        set(value) {
            prefs.edit().putInt(KEY_LAST_ACK_ALERT_ID, value).apply()
        }

    var monitoringEnabled: Boolean
        get() = prefs.getBoolean(KEY_MONITORING_ENABLED, false)
        set(value) {
            prefs.edit().putBoolean(KEY_MONITORING_ENABLED, value).apply()
        }

    companion object {
        private const val PREFS_NAME = "disaster_alert_prefs"
        private const val KEY_SERVER_URL = "server_url"
        private const val KEY_MIN_SEVERITY_LEVEL = "min_severity_level"
        private const val KEY_LAST_ACK_ALERT_ID = "last_ack_alert_id"
        private const val KEY_MONITORING_ENABLED = "monitoring_enabled"

        const val DEFAULT_SERVER_URL = "http://192.168.1.100:5000"
        const val DEFAULT_MIN_SEVERITY = 2

        fun normalizeUrl(raw: String): String {
            var cleaned = raw.trim().trimEnd('/')
            if (cleaned.isEmpty()) {
                return DEFAULT_SERVER_URL
            }
            if (!cleaned.startsWith("http://", ignoreCase = true) &&
                !cleaned.startsWith("https://", ignoreCase = true)
            ) {
                cleaned = "http://$cleaned"
            }
            return cleaned
        }
    }
}
