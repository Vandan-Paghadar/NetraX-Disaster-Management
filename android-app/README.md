# Disaster Alert Companion App (Android)

Android companion app that polls the local Flask **Disaster Management** server (`app.py`) every 2 seconds and triggers a loud, full-screen emergency alarm—bypassing **Silent**, **Vibrate**, and **Do Not Disturb** modes and waking the locked screen—whenever a hazard crosses your chosen severity threshold.

## 1. Prerequisites & Building in Android Studio

> **Note on JDK version:** This PC currently has Java 25 installed and no local Android SDK. Because Android Gradle Plugin `8.7.3` and Kotlin `2.0.21` require **JDK 17 or 21**, use Android Studio's bundled JetBrains Runtime (JBR 17/21) rather than Java 25.

1. Install **Android Studio** (Ladybug or newer) if not already installed.
2. Open Android Studio → **Open** → select this folder:
   `d:\Vandan\Class 11\Disaster Management\android-app`
3. Verify the Gradle JDK under **Settings → Build, Execution, Deployment → Build Tools → Gradle → Gradle JDK** is set to **jbr-17** or **jbr-21** (Android Studio's bundled JDK 17/21).
4. Let Gradle sync and download dependencies (compileSdk 35, minSdk 26 / Android 8.0+).
5. Connect your Android phone with **USB Debugging** enabled (or use an emulator).
6. Click **Run (`▶`)** or build an installable APK via **Build → Build Bundle(s) / APK(s) → Build APK(s)**, then install the generated APK on your phone.

## 2. Running the Flask Backend & Finding Your PC's IP

1. From `d:\Vandan\Class 11\Disaster Management`, start the server:
   ```powershell
   python app.py
   ```
   The Flask server listens on `0.0.0.0:5000` (reachable on your local Wi-Fi).
2. Find your PC's local LAN IP address in PowerShell or Command Prompt:
   ```powershell
   ipconfig
   ```
   Look for the **IPv4 Address** under your active Wi-Fi or Ethernet adapter (for example `192.168.1.42`).
3. Ensure your phone and PC are on the **same Wi-Fi network** and Windows Firewall allows inbound connections on TCP port `5000`.
4. Open the **Disaster Alert** app on your phone, enter:
   ```
   http://<YOUR_PC_IP>:5000
   ```
   (e.g. `http://192.168.1.42:5000`), tap **Save**, and tap **Start Monitoring**.

## 3. Granting the 4 Required Android Permissions

For alerts to break through Silent/DND and wake a locked screen reliably, tap each button in the app's **Permission Readiness** checklist until all 4 show **GRANTED**:

1. **Post Notifications** (Android 13+) — Allows the background monitoring notification and high-priority emergency alert notification.
2. **Do Not Disturb Access** — Lets the app temporarily raise `STREAM_ALARM` volume and bypass DND policies during an active hazard.
3. **Full-Screen Intent** (Android 14+) — Allows `EmergencyAlertActivity` to pop up over the lock screen when an alert triggers.
4. **Battery Optimization Exemption** — Prevents Android from killing or throttling the foreground polling service while the phone is idle.

## 4. Testing End-to-End

### A. Test Wake-Up & Silent Alarm Locally (No Server Needed)
1. Put your phone on **Silent** or **Do Not Disturb**.
2. In the app, tap **Test in 5s (Lock Screen)**.
3. Immediately press the phone's power button to **lock the screen**.
4. After 5 seconds, the screen should wake up displaying the red **CRITICAL** test alert screen with looping alarm audio and vibration.
5. Tap **ACKNOWLEDGE & SILENCE ALARM** to stop the alarm and restore the previous alarm volume.

### B. Test Live Alerts from the Flask Dashboard
1. With the app monitoring (`LIVE` badge visible), open the Flask web dashboard on your PC (`http://127.0.0.1:5000`).
2. Trigger a **Warning (Level 2)** or **Critical (Level 3)** scenario using the dashboard's simulation buttons.
3. Within ~2 seconds, the Android app will detect the updated `overall_level` and `latest_alert_id` from `GET /api/alert/status`, wake the phone, sound the alarm, and show the hazard details and safety guidance.
4. Tap **ACKNOWLEDGE & SILENCE ALARM** on the phone to silence it and record the acknowledged alert ID so it won't re-trigger for the same event.

## Architecture & API Endpoints

- `GET /api/health` — Quick server liveness check (`status`, `timestamp`, `mode`).
- `GET /api/alert/status` — Polled every 2 seconds by `DisasterMonitorService` (`overall_level`, `overall_status`, `primary_hazard`, `guidance`, `latest_alert_id`, `water`, `gas`, `eq_magnitude`, `formatted_time`, `connection_mode`).
- `AlarmController` — Uses `AudioAttributes.USAGE_ALARM`, saves/restores `STREAM_ALARM` volume, and uses `VibrationAttributes.USAGE_ALARM` (API 33+) / `AudioAttributes.USAGE_ALARM` fallback.
- `BootReceiver` — Automatically resumes monitoring after device reboot if monitoring was enabled.
