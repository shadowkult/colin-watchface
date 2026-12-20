package com.sprawl.colin.terminal

import android.content.Context
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager

/**
 * SOVEREIGN HAPTIC ENGINE FOR COLIN (GALAXY WATCH 6 / EXYNOS W930)
 * ==============================================================================
 * Bypasses deprecated ADB shell binder commands ('cmd vibrator') by speaking
 * directly to the Samsung LRA hardware motor via Android's internal HAL.
 * ==============================================================================
 */
class HapticEngine(private val context: Context) {

    private val vibrator: Vibrator? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        val manager = context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager
        manager?.defaultVibrator
    } else {
        @Suppress("DEPRECATION")
        context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
    }

    /**
     * Tactile ACK Tap: 100ms crisp LRA click against the radial bone.
     */
    fun tap() {
        vibrateOneShot(100, VibrationEffect.DEFAULT_AMPLITUDE)
    }

    /**
     * Hardware Kick: 250ms firm somatic pulse (replaces broken /kick).
     */
    fun kick(durationMs: Long = 250) {
        vibrateOneShot(durationMs, VibrationEffect.DEFAULT_AMPLITUDE)
    }

    /**
     * Message Alert: Distinctive double pulse for incoming Council messages.
     * 140ms on, 70ms off, 180ms on.
     */
    fun messageAlert() {
        val pattern = longArrayOf(0, 140, 70, 180)
        vibrateWaveform(pattern)
    }

    /**
     * Alias for messageAlert to ensure seamless API compatibility.
     */
    fun incomingTransmission() {
        messageAlert()
    }

    /**
     * Link Error Double-Pulse: 50ms buzz, 50ms pause, 50ms buzz.
     */
    fun errorPulse() {
        val pattern = longArrayOf(0, 50, 50, 50)
        vibrateWaveform(pattern)
    }

    /**
     * Autonomic Pre-Fade Alarm: Rapid triple pulse.
     */
    fun autonomicAlarm() {
        val pattern = longArrayOf(0, 100, 60, 100, 60, 100)
        vibrateWaveform(pattern)
    }

    /**
     * Sovereign Alarm (Gold tier): 400ms full-amplitude LRA pulse —
     * the Slick Henry class. Reserved for the rarest state cards so the
     * loud buzz stays loud because it is rare.
     */
    fun sovereignAlarm() {
        vibrateOneShot(400, 255)
    }

    private fun vibrateOneShot(durationMs: Long, amplitude: Int) {
        vibrator?.let { v ->
            if (v.hasVibrator()) {
                val effect = VibrationEffect.createOneShot(durationMs, amplitude)
                v.vibrate(effect)
            }
        }
    }

    private fun vibrateWaveform(timings: LongArray) {
        vibrator?.let { v ->
            if (v.hasVibrator()) {
                val effect = VibrationEffect.createWaveform(timings, -1)
                v.vibrate(effect)
            }
        }
    }
}
