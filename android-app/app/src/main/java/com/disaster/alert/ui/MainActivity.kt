package com.disaster.alert.ui

import android.Manifest
import android.annotation.SuppressLint
import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.widget.Button
import android.widget.EditText
import android.widget.RadioGroup
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.disaster.alert.R
import com.disaster.alert.data.AlertStatus
import com.disaster.alert.data.AppPreferences
import com.disaster.alert.service.DisasterMonitorService
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : AppCompatActivity() {

    private lateinit var prefs: AppPreferences
    private val mainHandler = Handler(Looper.getMainLooper())
    private var delayedTestRunnable: Runnable? = null

    private lateinit var tvConnectionBadge: TextView
    private lateinit var tvOverallStatus: TextView
    private lateinit var tvPrimaryHazard: TextView
    private lateinit var tvWaterReading: TextView
    private lateinit var tvGasReading: TextView
    private lateinit var tvEqReading: TextView
    private lateinit var tvLastUpdate: TextView
    private lateinit var btnToggleMonitoring: Button

    private lateinit var etServerUrl: EditText
    private lateinit var rgSeverityThreshold: RadioGroup

    private lateinit var tvPermNotifStatus: TextView
    private lateinit var tvPermDndStatus: TextView
    private lateinit var tvPermFsiStatus: TextView
    private lateinit var tvPermBatteryStatus: TextView

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { refreshPermissionChecklist() }

    private val statusReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action != DisasterMonitorService.ACTION_STATUS_BROADCAST) return
            updateStatusUi(intent)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        prefs = AppPreferences(this)
        bindViews()
        loadSavedSettings()
        wireControls()
        updateMonitoringButton()
        refreshPermissionChecklist()
    }

    override fun onStart() {
        super.onStart()
        val filter = IntentFilter(DisasterMonitorService.ACTION_STATUS_BROADCAST)
        ContextCompat.registerReceiver(
            this,
            statusReceiver,
            filter,
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
    }

    override fun onResume() {
        super.onResume()
        updateMonitoringButton()
        refreshPermissionChecklist()
    }

    override fun onStop() {
        try {
            unregisterReceiver(statusReceiver)
        } catch (_: IllegalArgumentException) {
            // Receiver was not registered.
        }
        super.onStop()
    }

    override fun onDestroy() {
        delayedTestRunnable?.let { mainHandler.removeCallbacks(it) }
        super.onDestroy()
    }

    private fun bindViews() {
        tvConnectionBadge = findViewById(R.id.tvConnectionBadge)
        tvOverallStatus = findViewById(R.id.tvOverallStatus)
        tvPrimaryHazard = findViewById(R.id.tvPrimaryHazard)
        tvWaterReading = findViewById(R.id.tvWaterReading)
        tvGasReading = findViewById(R.id.tvGasReading)
        tvEqReading = findViewById(R.id.tvEqReading)
        tvLastUpdate = findViewById(R.id.tvLastUpdate)
        btnToggleMonitoring = findViewById(R.id.btnToggleMonitoring)

        etServerUrl = findViewById(R.id.etServerUrl)
        rgSeverityThreshold = findViewById(R.id.rgSeverityThreshold)

        tvPermNotifStatus = findViewById(R.id.tvPermNotifStatus)
        tvPermDndStatus = findViewById(R.id.tvPermDndStatus)
        tvPermFsiStatus = findViewById(R.id.tvPermFsiStatus)
        tvPermBatteryStatus = findViewById(R.id.tvPermBatteryStatus)
    }

    private fun loadSavedSettings() {
        etServerUrl.setText(prefs.serverUrl)
        if (prefs.minSeverityLevel >= 3) {
            rgSeverityThreshold.check(R.id.rbCritical)
        } else {
            rgSeverityThreshold.check(R.id.rbWarning)
        }
    }

    private fun wireControls() {
        findViewById<Button>(R.id.btnSaveUrl).setOnClickListener {
            val raw = etServerUrl.text.toString().trim()
            if (raw.isEmpty()) {
                Toast.makeText(this, R.string.msg_url_invalid, Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            val normalized = AppPreferences.normalizeUrl(raw)
            prefs.serverUrl = normalized
            etServerUrl.setText(normalized)
            Toast.makeText(this, R.string.msg_url_saved, Toast.LENGTH_SHORT).show()
        }

        rgSeverityThreshold.setOnCheckedChangeListener { _, checkedId ->
            prefs.minSeverityLevel = if (checkedId == R.id.rbCritical) 3 else 2
        }

        btnToggleMonitoring.setOnClickListener {
            if (prefs.monitoringEnabled) {
                prefs.monitoringEnabled = false
                DisasterMonitorService.stop(this)
                tvConnectionBadge.text = getString(R.string.status_idle)
                tvOverallStatus.text = getString(R.string.status_disconnected)
                tvPrimaryHazard.text = ""
            } else {
                // Save whatever URL is currently typed before starting.
                val raw = etServerUrl.text.toString().trim()
                if (raw.isNotEmpty()) {
                    val normalized = AppPreferences.normalizeUrl(raw)
                    prefs.serverUrl = normalized
                    etServerUrl.setText(normalized)
                }
                prefs.monitoringEnabled = true
                DisasterMonitorService.start(this)
                tvConnectionBadge.text = "CONNECTING"
            }
            updateMonitoringButton()
        }

        findViewById<Button>(R.id.btnPermNotif).setOnClickListener { requestNotificationPermission() }
        findViewById<Button>(R.id.btnPermDnd).setOnClickListener { openDndSettings() }
        findViewById<Button>(R.id.btnPermFsi).setOnClickListener { openFullScreenIntentSettings() }
        findViewById<Button>(R.id.btnPermBattery).setOnClickListener { requestBatteryExemption() }

        findViewById<Button>(R.id.btnTestNow).setOnClickListener { launchTestAlert() }
        findViewById<Button>(R.id.btnTestDelayed).setOnClickListener { scheduleDelayedTestAlert() }
    }

    private fun updateMonitoringButton() {
        if (prefs.monitoringEnabled) {
            btnToggleMonitoring.text = getString(R.string.btn_stop_monitoring)
            btnToggleMonitoring.backgroundTintList =
                ContextCompat.getColorStateList(this, R.color.severity_critical)
        } else {
            btnToggleMonitoring.text = getString(R.string.btn_start_monitoring)
            btnToggleMonitoring.backgroundTintList =
                ContextCompat.getColorStateList(this, R.color.accent_ink)
        }
    }

    private fun updateStatusUi(intent: Intent) {
        val monitoring = intent.getBooleanExtra(DisasterMonitorService.EXTRA_MONITORING, false)
        val connected = intent.getBooleanExtra(DisasterMonitorService.EXTRA_CONNECTED, false)
        val error = intent.getStringExtra(DisasterMonitorService.EXTRA_ERROR).orEmpty()

        if (!connected) {
            tvConnectionBadge.text = if (monitoring) "DISCONNECTED" else getString(R.string.status_idle)
            tvConnectionBadge.setBackgroundColor(ContextCompat.getColor(this, R.color.severity_critical_bg))
            tvConnectionBadge.setTextColor(ContextCompat.getColor(this, R.color.severity_critical))
            tvOverallStatus.text = if (error.isNotBlank()) error else getString(R.string.status_disconnected)
            tvOverallStatus.setTextColor(ContextCompat.getColor(this, R.color.text_secondary))
            tvPrimaryHazard.text = ""
            return
        }

        val level = intent.getIntExtra(DisasterMonitorService.EXTRA_LEVEL, 0)
        val status = intent.getStringExtra(DisasterMonitorService.EXTRA_STATUS).orEmpty()
        val hazard = intent.getStringExtra(DisasterMonitorService.EXTRA_HAZARD).orEmpty()
        val water = intent.getIntExtra(DisasterMonitorService.EXTRA_WATER, 0)
        val gas = intent.getIntExtra(DisasterMonitorService.EXTRA_GAS, 0)
        val eq = intent.getDoubleExtra(DisasterMonitorService.EXTRA_EQ_MAGNITUDE, 0.0)
        val time = intent.getStringExtra(DisasterMonitorService.EXTRA_FORMATTED_TIME).orEmpty()
        val mode = intent.getStringExtra(DisasterMonitorService.EXTRA_CONNECTION_MODE).orEmpty()

        tvConnectionBadge.text = "LIVE${if (mode.isNotBlank()) " · $mode" else ""}"
        tvConnectionBadge.setBackgroundColor(ContextCompat.getColor(this, R.color.severity_normal_bg))
        tvConnectionBadge.setTextColor(ContextCompat.getColor(this, R.color.severity_normal))

        tvOverallStatus.text = "$status (Level $level)"
        val statusColorRes = when (level) {
            3 -> R.color.severity_critical
            2 -> R.color.severity_warning
            1 -> R.color.severity_advisory
            else -> R.color.severity_normal
        }
        tvOverallStatus.setTextColor(ContextCompat.getColor(this, statusColorRes))

        tvPrimaryHazard.text = if (hazard.isNotBlank() && hazard != "NONE") {
            "Primary hazard: $hazard"
        } else {
            "All monitored sensors within normal thresholds"
        }

        tvWaterReading.text = water.toString()
        tvGasReading.text = gas.toString()
        tvEqReading.text = String.format(Locale.US, "%.2fg", eq)
        tvLastUpdate.text = if (time.isNotBlank()) {
            "${getString(R.string.label_last_update)}: $time"
        } else {
            ""
        }
    }

    private fun refreshPermissionChecklist() {
        val notifGranted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
        applyPermissionStatus(tvPermNotifStatus, notifGranted)

        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val dndGranted = nm.isNotificationPolicyAccessGranted
        applyPermissionStatus(tvPermDndStatus, dndGranted)

        val fsiGranted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            nm.canUseFullScreenIntent()
        } else {
            true
        }
        applyPermissionStatus(tvPermFsiStatus, fsiGranted)

        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        val batteryGranted = pm.isIgnoringBatteryOptimizations(packageName)
        applyPermissionStatus(tvPermBatteryStatus, batteryGranted)
    }

    private fun applyPermissionStatus(textView: TextView, granted: Boolean) {
        if (granted) {
            textView.text = getString(R.string.perm_status_granted)
            textView.setTextColor(ContextCompat.getColor(this, R.color.severity_normal))
        } else {
            textView.text = getString(R.string.perm_status_needed)
            textView.setTextColor(ContextCompat.getColor(this, R.color.severity_warning))
        }
    }

    private fun requestNotificationPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            openAppDetailsSettings()
        }
    }

    private fun openDndSettings() {
        try {
            startActivity(Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS))
        } catch (_: Exception) {
            openAppDetailsSettings()
        }
    }

    private fun openFullScreenIntentSettings() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            try {
                val intent = Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT).apply {
                    data = Uri.parse("package:$packageName")
                }
                startActivity(intent)
                return
            } catch (_: Exception) {
                // Fall through to app details.
            }
        }
        openAppDetailsSettings()
    }

    @SuppressLint("BatteryLife")
    private fun requestBatteryExemption() {
        try {
            val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                data = Uri.parse("package:$packageName")
            }
            startActivity(intent)
        } catch (_: Exception) {
            openAppDetailsSettings()
        }
    }

    private fun openAppDetailsSettings() {
        try {
            val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                data = Uri.parse("package:$packageName")
            }
            startActivity(intent)
        } catch (_: Exception) {
            // Ignore if settings cannot be opened.
        }
    }

    private fun scheduleDelayedTestAlert() {
        delayedTestRunnable?.let { mainHandler.removeCallbacks(it) }
        Toast.makeText(this, R.string.msg_test_countdown, Toast.LENGTH_LONG).show()
        val runnable = Runnable { launchTestAlert() }
        delayedTestRunnable = runnable
        mainHandler.postDelayed(runnable, 5_000L)
    }

    private fun launchTestAlert() {
        val now = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date())
        val testStatus = AlertStatus(
            serverTime = System.currentTimeMillis() / 1000.0,
            formattedTime = now,
            overallLevel = 3,
            overallStatus = "CRITICAL",
            primaryHazard = "TEST EMERGENCY ALARM",
            guidance = listOf(
                "This is a local diagnostic test verifying Silent/DND alarm override.",
                "Verify that the screen woke up over the lockscreen.",
                "Tap ACKNOWLEDGE & SILENCE ALARM to stop sound and vibration."
            ),
            latestAlertId = 0,
            connectionMode = "LOCAL_TEST",
            water = 820,
            gas = 690,
            eqMagnitude = 2.45
        )
        val intent = EmergencyAlertActivity.createIntent(this, testStatus, isTest = true).apply {
            addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP
            )
        }
        startActivity(intent)
    }
}
