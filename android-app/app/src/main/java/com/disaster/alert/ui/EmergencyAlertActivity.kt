package com.disaster.alert.ui

import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.disaster.alert.R
import com.disaster.alert.alarm.AlarmController
import com.disaster.alert.data.AlertStatus
import com.disaster.alert.service.DisasterMonitorService

class EmergencyAlertActivity : AppCompatActivity() {

    private var wakeLock: PowerManager.WakeLock? = null
    private var alertId: Int = 0
    private var isTest: Boolean = false

    override fun onCreate(savedInstanceState: Bundle?) {
        configureLockscreenWake()
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_emergency_alert)

        acquireScreenWakeLock()

        // Keep user on alert until they explicitly acknowledge it.
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                // Intentionally ignore back press during active emergency alert.
            }
        })

        renderFromIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        renderFromIntent(intent)
    }

    override fun onDestroy() {
        releaseWakeLock()
        super.onDestroy()
    }

    private fun renderFromIntent(sourceIntent: Intent) {
        val level = sourceIntent.getIntExtra(EXTRA_LEVEL, 3)
        val statusText = sourceIntent.getStringExtra(EXTRA_STATUS).orEmpty().ifBlank {
            if (level >= 3) "CRITICAL" else "WARNING"
        }
        val hazard = sourceIntent.getStringExtra(EXTRA_HAZARD).orEmpty().ifBlank { "DISASTER ALERT" }
        val guidance = sourceIntent.getStringArrayListExtra(EXTRA_GUIDANCE) ?: arrayListOf()
        val details = sourceIntent.getStringExtra(EXTRA_DETAILS).orEmpty()
        val formattedTime = sourceIntent.getStringExtra(EXTRA_FORMATTED_TIME).orEmpty()
        alertId = sourceIntent.getIntExtra(EXTRA_ALERT_ID, 0)
        isTest = sourceIntent.getBooleanExtra(EXTRA_IS_TEST, false)

        val isCritical = level >= 3
        val bgColor = ContextCompat.getColor(
            this,
            if (isCritical) R.color.emergency_bg_critical else R.color.emergency_bg_warning
        )

        val root = findViewById<LinearLayout>(R.id.emergencyRoot)
        root.setBackgroundColor(bgColor)
        window.statusBarColor = bgColor
        window.navigationBarColor = bgColor

        val tvSeverityLabel = findViewById<TextView>(R.id.tvAlertSeverityLabel)
        tvSeverityLabel.text = getString(
            if (isCritical) R.string.alert_severity_critical else R.string.alert_severity_warning
        )

        val tvTestBadge = findViewById<TextView>(R.id.tvTestBadge)
        tvTestBadge.visibility = if (isTest) View.VISIBLE else View.GONE
        tvTestBadge.setTextColor(bgColor)

        findViewById<TextView>(R.id.tvAlertHazard).text = hazard
        findViewById<TextView>(R.id.tvAlertStatus).text = "Status: $statusText (Level $level)"

        val tvTimestamp = findViewById<TextView>(R.id.tvAlertTimestamp)
        if (formattedTime.isNotBlank()) {
            tvTimestamp.visibility = View.VISIBLE
            tvTimestamp.text = "Recorded at $formattedTime"
        } else {
            tvTimestamp.visibility = View.GONE
        }

        findViewById<TextView>(R.id.tvAlertDetails).text = details.ifBlank {
            "No sensor snapshot available."
        }

        val guidanceText = if (guidance.isNotEmpty()) {
            guidance.joinToString("\n\n") { "• $it" }
        } else {
            "• Stay calm and move to a safe location immediately.\n• Follow instructions from local emergency authorities."
        }
        findViewById<TextView>(R.id.tvAlertGuidance).text = guidanceText

        val btnAck = findViewById<Button>(R.id.btnAcknowledge)
        btnAck.setTextColor(bgColor)
        btnAck.setOnClickListener {
            AlarmController.stopAlarm(this)
            DisasterMonitorService.acknowledgeAlert(this, if (isTest) 0 else alertId)
            finish()
        }

        // Start alarm here if not already playing (covers test alerts & notification tap).
        if (!AlarmController.isAlarmPlaying()) {
            AlarmController.startAlarm(this, isCritical = isCritical)
        }
    }

    private fun configureLockscreenWake() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
            val keyguardManager = getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager
            keyguardManager?.requestDismissKeyguard(this, null)
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(
                WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                    WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON or
                    WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
            )
        }
    }

    @Suppress("DEPRECATION")
    private fun acquireScreenWakeLock() {
        try {
            val powerManager = getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return
            val wl = powerManager.newWakeLock(
                PowerManager.SCREEN_BRIGHT_WAKE_LOCK or PowerManager.ACQUIRE_CAUSES_WAKEUP,
                "DisasterAlert::EmergencyScreenWakeLock"
            )
            wl.setReferenceCounted(false)
            wl.acquire(WAKE_LOCK_TIMEOUT_MS)
            wakeLock = wl
        } catch (_: Exception) {
            // Best-effort wake lock; window flags and full-screen intent also handle wake.
        }
    }

    private fun releaseWakeLock() {
        try {
            wakeLock?.let {
                if (it.isHeld) {
                    it.release()
                }
            }
        } catch (_: Exception) {
            // Ignore release errors.
        } finally {
            wakeLock = null
        }
    }

    companion object {
        private const val WAKE_LOCK_TIMEOUT_MS = 60_000L

        const val EXTRA_LEVEL = "extra_alert_level"
        const val EXTRA_STATUS = "extra_alert_status"
        const val EXTRA_HAZARD = "extra_alert_hazard"
        const val EXTRA_GUIDANCE = "extra_alert_guidance"
        const val EXTRA_DETAILS = "extra_alert_details"
        const val EXTRA_ALERT_ID = "extra_alert_id"
        const val EXTRA_IS_TEST = "extra_alert_is_test"
        private const val EXTRA_FORMATTED_TIME = "extra_alert_formatted_time"

        fun createIntent(
            context: Context,
            status: AlertStatus,
            isTest: Boolean = false
        ): Intent {
            return Intent(context, EmergencyAlertActivity::class.java).apply {
                putExtra(EXTRA_LEVEL, status.overallLevel)
                putExtra(EXTRA_STATUS, status.overallStatus)
                putExtra(EXTRA_HAZARD, status.primaryHazard)
                putStringArrayListExtra(EXTRA_GUIDANCE, ArrayList(status.guidance))
                putExtra(EXTRA_DETAILS, status.formatSensorDetails())
                putExtra(EXTRA_ALERT_ID, status.latestAlertId)
                putExtra(EXTRA_IS_TEST, isTest)
                putExtra(EXTRA_FORMATTED_TIME, status.formattedTime)
            }
        }
    }
}
