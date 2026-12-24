package com.disaster.alert.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.disaster.alert.R
import com.disaster.alert.alarm.AlarmController
import com.disaster.alert.data.AlertStatus
import com.disaster.alert.data.ApiClient
import com.disaster.alert.data.AppPreferences
import com.disaster.alert.ui.EmergencyAlertActivity
import com.disaster.alert.ui.MainActivity
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit

class DisasterMonitorService : Service() {

    private lateinit var prefs: AppPreferences
    private lateinit var notificationManager: NotificationManager

    private var executor: ScheduledExecutorService? = null
    private var isPolling = false

    @Volatile
    private var activeAlertLevel = 0

    @Volatile
    private var activeAlertId = 0

    override fun onCreate() {
        super.onCreate()
        prefs = AppPreferences(this)
        notificationManager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        createNotificationChannels()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                prefs.monitoringEnabled = false
                stopPolling()
                broadcastDisconnected("Monitoring stopped")
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                return START_NOT_STICKY
            }

            ACTION_ACK -> {
                val ackId = intent.getIntExtra(EXTRA_ACK_ALERT_ID, 0)
                handleAcknowledge(ackId)
                // If monitoring is not active, avoid leaving a dangling service running.
                if (!prefs.monitoringEnabled && !isPolling) {
                    stopSelf()
                    return START_NOT_STICKY
                }
                return START_STICKY
            }

            ACTION_START, null -> {
                prefs.monitoringEnabled = true
                startForegroundCompat(buildMonitorNotification("Connecting to ${prefs.serverUrl}..."))
                startPolling()
                return START_STICKY
            }

            else -> {
                return START_STICKY
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        stopPolling()
        super.onDestroy()
    }

    private fun startForegroundCompat(notification: Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(
                NOTIFICATION_MONITOR_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            )
        } else {
            startForeground(NOTIFICATION_MONITOR_ID, notification)
        }
    }

    private fun startPolling() {
        if (isPolling) return
        isPolling = true
        val scheduler = Executors.newSingleThreadScheduledExecutor { runnable ->
            Thread(runnable, "DisasterAlertPoller").apply { isDaemon = true }
        }
        executor = scheduler
        scheduler.scheduleWithFixedDelay(
            { pollOnce() },
            0L,
            POLL_INTERVAL_MS,
            TimeUnit.MILLISECONDS
        )
    }

    private fun stopPolling() {
        isPolling = false
        executor?.shutdownNow()
        executor = null
    }

    private fun pollOnce() {
        val baseUrl = prefs.serverUrl
        val result = ApiClient.fetchAlertStatus(baseUrl)

        result.onSuccess { status ->
            updateMonitorNotification(
                "${status.overallStatus} (Lvl ${status.overallLevel}) | EQ ${
                    String.format("%.2f", status.eqMagnitude)
                }g  W:${status.water}  G:${status.gas}"
            )
            broadcastStatus(status)
            evaluateEmergency(status)
        }.onFailure { error ->
            val msg = error.message ?: "Unable to reach server"
            Log.w(TAG, "Poll failed ($baseUrl): $msg")
            updateMonitorNotification("Disconnected: $msg")
            broadcastDisconnected(msg)
        }
    }

    private fun evaluateEmergency(status: AlertStatus) {
        val minLevel = prefs.minSeverityLevel
        val lastAckId = prefs.lastAckAlertId

        if (status.overallLevel >= minLevel) {
            val isNewAlert = status.latestAlertId > lastAckId
            val isEscalated = status.overallLevel > activeAlertLevel

            if (isNewAlert || isEscalated) {
                activeAlertLevel = status.overallLevel
                if (status.latestAlertId > activeAlertId) {
                    activeAlertId = status.latestAlertId
                }
                triggerEmergency(status)
            }
        } else if (status.overallLevel == 0 && activeAlertId <= lastAckId) {
            activeAlertLevel = 0
        }
    }

    private fun triggerEmergency(status: AlertStatus) {
        Log.w(
            TAG,
            "TRIGGER EMERGENCY: level=${status.overallLevel}, hazard=${status.primaryHazard}, id=${status.latestAlertId}"
        )

        // 1. Acquire a short partial WakeLock with ACQUIRE_CAUSES_WAKEUP to wake CPU/screen pipeline.
        acquireBriefWakeLock()

        // 2. Start loud alarm overriding Silent/Vibrate.
        try {
            AlarmController.startAlarm(this, isCritical = status.overallLevel >= 3)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to start AlarmController", e)
        }

        // 3. Build full-screen intent pointing to EmergencyAlertActivity and post high-priority notification.
        val alertIntent = EmergencyAlertActivity.createIntent(this, status, isTest = false).apply {
            addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP
            )
        }

        val fullScreenPendingIntent = PendingIntent.getActivity(
            this,
            REQUEST_EMERGENCY_ACTIVITY,
            alertIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val emergencyNotification = buildEmergencyNotification(status, fullScreenPendingIntent)
        try {
            notificationManager.notify(NOTIFICATION_EMERGENCY_ID, emergencyNotification)
        } catch (e: SecurityException) {
            Log.e(TAG, "POST_NOTIFICATIONS denied; cannot post emergency notification", e)
        }

        // 4. Attempt direct activity start (guarded for Android 10+ background launch restrictions).
        try {
            startActivity(alertIntent)
        } catch (e: Exception) {
            Log.w(TAG, "Direct startActivity blocked; relying on full-screen intent notification", e)
        }
    }

    @Suppress("DEPRECATION")
    private fun acquireBriefWakeLock() {
        try {
            val powerManager = getSystemService(Context.POWER_SERVICE) as PowerManager
            val wakeLock = powerManager.newWakeLock(
                PowerManager.PARTIAL_WAKE_LOCK or PowerManager.ACQUIRE_CAUSES_WAKEUP,
                "DisasterAlert::EmergencyTriggerWakeLock"
            )
            wakeLock.setReferenceCounted(false)
            wakeLock.acquire(WAKE_LOCK_TIMEOUT_MS)
        } catch (e: Exception) {
            Log.w(TAG, "Unable to acquire WakeLock", e)
        }
    }

    private fun handleAcknowledge(ackAlertId: Int) {
        try {
            AlarmController.stopAlarm(this)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to stop AlarmController", e)
        }

        val idToRecord = if (ackAlertId > 0) ackAlertId else activeAlertId
        if (idToRecord > prefs.lastAckAlertId) {
            prefs.lastAckAlertId = idToRecord
        }
        activeAlertLevel = 0

        notificationManager.cancel(NOTIFICATION_EMERGENCY_ID)
        updateMonitorNotification("Alert acknowledged. Monitoring active.")
    }

    private fun createNotificationChannels() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val monitorChannel = NotificationChannel(
                CHANNEL_MONITOR_ID,
                "Disaster Monitoring Status",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Ongoing background monitoring notification"
                setShowBadge(false)
                enableVibration(false)
                setSound(null, null)
            }

            val alarmAttributes = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ALARM)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()

            val defaultAlarmUri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
                ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
                ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)

            val emergencyChannel = NotificationChannel(
                CHANNEL_EMERGENCY_ID,
                "Emergency Disaster Alerts",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "Critical full-screen disaster alerts that bypass Do Not Disturb"
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
                enableVibration(true)
                vibrationPattern = longArrayOf(0, 600, 250, 600, 250, 600)
                setSound(defaultAlarmUri, alarmAttributes)
                setBypassDnd(true)
            }

            notificationManager.createNotificationChannel(monitorChannel)
            notificationManager.createNotificationChannel(emergencyChannel)
        }
    }

    private fun buildMonitorNotification(contentText: String): Notification {
        val openAppIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val contentPendingIntent = PendingIntent.getActivity(
            this,
            REQUEST_MAIN_ACTIVITY,
            openAppIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val stopIntent = Intent(this, DisasterMonitorService::class.java).apply {
            action = ACTION_STOP
        }
        val stopPendingIntent = PendingIntent.getService(
            this,
            REQUEST_STOP_SERVICE,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, CHANNEL_MONITOR_ID)
            .setSmallIcon(R.drawable.ic_notification_alert)
            .setContentTitle("Disaster Alert Monitor Active")
            .setContentText(contentText)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(contentPendingIntent)
            .addAction(0, "Stop", stopPendingIntent)
            .build()
    }

    private fun updateMonitorNotification(contentText: String) {
        try {
            notificationManager.notify(NOTIFICATION_MONITOR_ID, buildMonitorNotification(contentText))
        } catch (e: SecurityException) {
            Log.w(TAG, "Unable to update monitor notification: permission missing", e)
        }
    }

    private fun buildEmergencyNotification(
        status: AlertStatus,
        fullScreenPendingIntent: PendingIntent
    ): Notification {
        val ackIntent = Intent(this, DisasterMonitorService::class.java).apply {
            action = ACTION_ACK
            putExtra(EXTRA_ACK_ALERT_ID, status.latestAlertId)
        }
        val ackPendingIntent = PendingIntent.getService(
            this,
            REQUEST_ACK_SERVICE,
            ackIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val title = "${status.overallStatus}: ${status.primaryHazard}"
        val body = if (status.guidance.isNotEmpty()) {
            status.guidance.first()
        } else {
            status.formatSensorDetails()
        }

        return NotificationCompat.Builder(this, CHANNEL_EMERGENCY_ID)
            .setSmallIcon(R.drawable.ic_notification_alert)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText("$body\n${status.formatSensorDetails()}"))
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setOngoing(true)
            .setAutoCancel(false)
            .setContentIntent(fullScreenPendingIntent)
            .setFullScreenIntent(fullScreenPendingIntent, true)
            .addAction(0, "Acknowledge & Silence", ackPendingIntent)
            .build()
    }

    private fun broadcastStatus(status: AlertStatus) {
        val intent = Intent(ACTION_STATUS_BROADCAST).apply {
            setPackage(packageName)
            putExtra(EXTRA_MONITORING, isPolling)
            putExtra(EXTRA_CONNECTED, true)
            putExtra(EXTRA_ERROR, "")
            putExtra(EXTRA_LEVEL, status.overallLevel)
            putExtra(EXTRA_STATUS, status.overallStatus)
            putExtra(EXTRA_HAZARD, status.primaryHazard)
            putStringArrayListExtra(EXTRA_GUIDANCE, ArrayList(status.guidance))
            putExtra(EXTRA_ALERT_ID, status.latestAlertId)
            putExtra(EXTRA_CONNECTION_MODE, status.connectionMode)
            putExtra(EXTRA_WATER, status.water)
            putExtra(EXTRA_GAS, status.gas)
            putExtra(EXTRA_EQ_MAGNITUDE, status.eqMagnitude)
            putExtra(EXTRA_FORMATTED_TIME, status.formattedTime)
        }
        sendBroadcast(intent)
    }

    private fun broadcastDisconnected(errorMessage: String) {
        val intent = Intent(ACTION_STATUS_BROADCAST).apply {
            setPackage(packageName)
            putExtra(EXTRA_MONITORING, isPolling)
            putExtra(EXTRA_CONNECTED, false)
            putExtra(EXTRA_ERROR, errorMessage)
        }
        sendBroadcast(intent)
    }

    companion object {
        private const val TAG = "DisasterMonitorService"
        private const val POLL_INTERVAL_MS = 2000L
        private const val WAKE_LOCK_TIMEOUT_MS = 10_000L

        const val CHANNEL_MONITOR_ID = "disaster_monitor_channel"
        const val CHANNEL_EMERGENCY_ID = "disaster_emergency_channel"

        const val NOTIFICATION_MONITOR_ID = 1001
        const val NOTIFICATION_EMERGENCY_ID = 2001

        private const val REQUEST_MAIN_ACTIVITY = 100
        private const val REQUEST_STOP_SERVICE = 101
        private const val REQUEST_EMERGENCY_ACTIVITY = 200
        private const val REQUEST_ACK_SERVICE = 201

        const val ACTION_START = "com.disaster.alert.ACTION_START"
        const val ACTION_STOP = "com.disaster.alert.ACTION_STOP"
        const val ACTION_ACK = "com.disaster.alert.ACTION_ACK"
        const val EXTRA_ACK_ALERT_ID = "com.disaster.alert.EXTRA_ACK_ALERT_ID"
        const val ACTION_STATUS_BROADCAST = "com.disaster.alert.ACTION_STATUS_BROADCAST"

        const val EXTRA_MONITORING = "extra_monitoring"
        const val EXTRA_CONNECTED = "extra_connected"
        const val EXTRA_ERROR = "extra_error"
        const val EXTRA_LEVEL = "extra_level"
        const val EXTRA_STATUS = "extra_status"
        const val EXTRA_HAZARD = "extra_hazard"
        const val EXTRA_GUIDANCE = "extra_guidance"
        const val EXTRA_ALERT_ID = "extra_alert_id"
        const val EXTRA_CONNECTION_MODE = "extra_connection_mode"
        const val EXTRA_WATER = "extra_water"
        const val EXTRA_GAS = "extra_gas"
        const val EXTRA_EQ_MAGNITUDE = "extra_eq_magnitude"
        const val EXTRA_FORMATTED_TIME = "extra_formatted_time"

        fun start(context: Context) {
            val intent = Intent(context, DisasterMonitorService::class.java).apply {
                action = ACTION_START
            }
            ContextCompat.startForegroundService(context, intent)
        }

        fun stop(context: Context) {
            val intent = Intent(context, DisasterMonitorService::class.java).apply {
                action = ACTION_STOP
            }
            context.startService(intent)
        }

        fun acknowledgeAlert(context: Context, alertId: Int) {
            val intent = Intent(context, DisasterMonitorService::class.java).apply {
                action = ACTION_ACK
                putExtra(EXTRA_ACK_ALERT_ID, alertId)
            }
            context.startService(intent)
        }
    }
}
