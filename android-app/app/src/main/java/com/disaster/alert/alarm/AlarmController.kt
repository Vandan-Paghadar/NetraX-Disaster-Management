package com.disaster.alert.alarm

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.util.Log
import kotlin.math.roundToInt

/**
 * Plays an urgent looping alarm sound and vibration pattern even when the
 * device is set to Silent or Vibrate mode.
 */
object AlarmController {

    private const val TAG = "AlarmController"
    private const val ALARM_VOLUME_RATIO = 0.9f

    private var mediaPlayer: MediaPlayer? = null
    private var vibrator: Vibrator? = null
    private var savedAlarmVolume: Int? = null
    private var playing: Boolean = false

    @Synchronized
    fun startAlarm(context: Context, isCritical: Boolean) {
        val appContext = context.applicationContext
        if (playing) {
            return
        }

        val audioManager = appContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        raiseAlarmVolume(audioManager)

        val alarmUri = resolveAlarmUri()
        if (alarmUri != null) {
            try {
                val player = MediaPlayer().apply {
                    setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_ALARM)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                            .build()
                    )
                    setDataSource(appContext, alarmUri)
                    isLooping = true
                    setVolume(1.0f, 1.0f)
                    prepare()
                    start()
                }
                mediaPlayer = player
            } catch (e: Exception) {
                Log.e(TAG, "Failed to start MediaPlayer alarm", e)
                releaseMediaPlayer()
            }
        }

        startVibration(appContext, isCritical)
        playing = true
    }

    @Synchronized
    fun stopAlarm(context: Context) {
        val appContext = context.applicationContext
        releaseMediaPlayer()
        stopVibration()
        restoreAlarmVolume(appContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager)
        playing = false
    }

    @Synchronized
    fun isAlarmPlaying(): Boolean = playing

    private fun resolveAlarmUri(): Uri? {
        return RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
            ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
            ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
    }

    private fun raiseAlarmVolume(audioManager: AudioManager?) {
        if (audioManager == null) return
        try {
            val current = audioManager.getStreamVolume(AudioManager.STREAM_ALARM)
            val max = audioManager.getStreamMaxVolume(AudioManager.STREAM_ALARM)
            if (max <= 0) return
            val target = (max * ALARM_VOLUME_RATIO).roundToInt().coerceAtLeast(1)
            if (savedAlarmVolume == null) {
                savedAlarmVolume = current
            }
            if (current < target) {
                audioManager.setStreamVolume(AudioManager.STREAM_ALARM, target, 0)
            }
        } catch (e: SecurityException) {
            Log.w(TAG, "Cannot adjust alarm volume due to DND policy", e)
        } catch (e: Exception) {
            Log.w(TAG, "Unexpected error raising alarm volume", e)
        }
    }

    private fun restoreAlarmVolume(audioManager: AudioManager?) {
        val previous = savedAlarmVolume ?: return
        savedAlarmVolume = null
        if (audioManager == null) return
        try {
            audioManager.setStreamVolume(AudioManager.STREAM_ALARM, previous, 0)
        } catch (e: SecurityException) {
            Log.w(TAG, "Cannot restore alarm volume due to DND policy", e)
        } catch (e: Exception) {
            Log.w(TAG, "Unexpected error restoring alarm volume", e)
        }
    }

    private fun startVibration(context: Context, isCritical: Boolean) {
        try {
            val vib = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val manager = context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager
                manager?.defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
            } ?: return

            if (!vib.hasVibrator()) return
            vibrator = vib

            val pattern = if (isCritical) {
                longArrayOf(0, 600, 200, 600, 200, 1000, 350)
            } else {
                longArrayOf(0, 450, 350, 450, 700)
            }
            val effect = VibrationEffect.createWaveform(pattern, 0)

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                val attrs = VibrationAttributes.Builder()
                    .setUsage(VibrationAttributes.USAGE_ALARM)
                    .build()
                vib.vibrate(effect, attrs)
            } else {
                val audioAttrs = AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ALARM)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
                @Suppress("DEPRECATION")
                vib.vibrate(effect, audioAttrs)
            }
        } catch (e: Exception) {
            Log.w(TAG, "Failed to start alarm vibration", e)
        }
    }

    private fun stopVibration() {
        try {
            vibrator?.cancel()
        } catch (e: Exception) {
            Log.w(TAG, "Failed to cancel vibration", e)
        } finally {
            vibrator = null
        }
    }

    private fun releaseMediaPlayer() {
        try {
            mediaPlayer?.let { player ->
                if (player.isPlaying) {
                    player.stop()
                }
                player.reset()
                player.release()
            }
        } catch (e: Exception) {
            Log.w(TAG, "Error releasing MediaPlayer", e)
        } finally {
            mediaPlayer = null
        }
    }
}
