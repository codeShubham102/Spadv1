package com.example.core.engine

import android.content.Context
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import com.example.core.model.HapticConfig

class HapticFeedbackManager(context: Context) {

    private val vibrator: Vibrator? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        val vibratorManager = context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager
        vibratorManager?.defaultVibrator
    } else {
        @Suppress("DEPRECATION")
        context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
    }

    fun performClickHaptic(config: HapticConfig) {
        if (!config.isEnabled || vibrator == null || !vibrator.hasVibrator()) return

        val amplitude = (config.strengthPercent.coerceIn(0.1f, 1.0f) * 255).toInt().coerceIn(1, 255)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val effect = VibrationEffect.createOneShot(18L, amplitude)
            vibrator.vibrate(effect)
        } else {
            @Suppress("DEPRECATION")
            vibrator.vibrate(18L)
        }
    }

    /**
     * Triggers an ultra-crisp tactile snap for ConsoleS DualShock button presses.
     */
    fun performCrispConsoleSHaptic(config: HapticConfig) {
        if (!config.isEnabled || vibrator == null || !vibrator.hasVibrator()) return

        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val effect = if (config.strengthPercent >= 0.85f) {
                    VibrationEffect.createPredefined(VibrationEffect.EFFECT_HEAVY_CLICK)
                } else {
                    VibrationEffect.createPredefined(VibrationEffect.EFFECT_CLICK)
                }
                vibrator.vibrate(effect)
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val amplitude = (config.strengthPercent.coerceIn(0.25f, 1.0f) * 255).toInt().coerceIn(40, 255)
                vibrator.vibrate(VibrationEffect.createOneShot(14L, amplitude))
            } else {
                @Suppress("DEPRECATION")
                vibrator.vibrate(14L)
            }
        } catch (_: Exception) {}
    }

    fun performHeavyHaptic(config: HapticConfig) {
        if (!config.isEnabled || vibrator == null || !vibrator.hasVibrator()) return

        val amplitude = (config.strengthPercent.coerceIn(0.1f, 1.0f) * 255).toInt().coerceIn(1, 255)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val effect = VibrationEffect.createOneShot(35L, amplitude)
            vibrator.vibrate(effect)
        } else {
            @Suppress("DEPRECATION")
            vibrator.vibrate(35L)
        }
    }

    /**
     * Plays live controller rumble feedback forwarded from PC games (ViGEmBus Xbox 360 / DS4).
     */
    fun performRumble(leftMotor: Int, rightMotor: Int, config: HapticConfig) {
        if (!config.isEnabled || vibrator == null || !vibrator.hasVibrator()) return
        val peakMotor = maxOf(leftMotor, rightMotor).coerceIn(0, 255)
        if (peakMotor < 10) {
            try {
                vibrator.cancel()
            } catch (_: Exception) {}
            return
        }

        val scaledAmplitude = (peakMotor * config.strengthPercent.coerceIn(0.15f, 1.0f))
            .toInt()
            .coerceIn(1, 255)
        val durationMs = if (leftMotor > rightMotor) 120L else 70L

        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val effect = VibrationEffect.createOneShot(durationMs, scaledAmplitude)
                vibrator.vibrate(effect)
            } else {
                @Suppress("DEPRECATION")
                vibrator.vibrate(durationMs)
            }
        } catch (_: Exception) {}
    }
}
