package dev.a4tvbridge.independent

import android.content.Context
import android.os.Build
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.provider.Settings
import android.view.HapticFeedbackConstants
import java.io.EOFException
import java.io.IOException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketException
import java.nio.channels.ClosedChannelException
import javax.net.ssl.SSLException

internal enum class ConnectionHapticEvent {
    ESTABLISHED,
    LOST
}

private val CONNECTION_LOST_PHRASES = listOf(
    "the tv connection ended",
    "broken pipe",
    "connection reset",
    "connection closed",
    "socket closed",
    "stream closed",
    "unexpected end of stream",
    "software caused connection abort",
    "network is unreachable",
    "host is unreachable",
    "adb connection"
)

internal fun isConnectionLostError(error: Throwable?): Boolean {
    var current = error
    var depth = 0
    while (current != null && depth < 8) {
        when (current) {
            is SocketException,
            is EOFException,
            is ConnectException,
            is NoRouteToHostException,
            is ClosedChannelException,
            is SSLException -> return true
            is IOException -> {
                val msg = current.message?.lowercase().orEmpty()
                if (CONNECTION_LOST_PHRASES.any { it in msg }) return true
            }
        }
        current = current.cause
        depth++
    }
    return false
}

internal object ConnectionHaptics {
    fun trigger(activity: BridgeActivity, event: ConnectionHapticEvent) {
        if (activity.isFinishing || activity.isDestroyed) return
        val played = playViaVibrator(activity, event)
        if (!played) {
            playViaViewFallback(activity, event)
        }
    }

    private fun playViaVibrator(context: Context, event: ConnectionHapticEvent): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU && !isSystemHapticsEnabled(context)) {
            return true
        }
        val vibrator = resolveVibrator(context) ?: return false
        if (!runCatching { vibrator.hasVibrator() }.getOrDefault(false)) return false
        val effect = buildEffect(vibrator, event)
        return runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                val attributes = VibrationAttributes.Builder()
                    .setUsage(VibrationAttributes.USAGE_TOUCH)
                    .build()
                vibrator.vibrate(effect, attributes)
            } else {
                vibrator.vibrate(effect)
            }
            true
        }.getOrDefault(false)
    }

    private fun buildEffect(vibrator: Vibrator, event: ConnectionHapticEvent): VibrationEffect {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val composed = buildCompositionOrNull(vibrator, event)
            if (composed != null) return composed
        }
        val amplitudeControl = runCatching { vibrator.hasAmplitudeControl() }.getOrDefault(false)
        return when (event) {
            ConnectionHapticEvent.ESTABLISHED -> {
                // Crisp ascending double-tap: light lead tick followed by a confident lock-in pulse.
                if (amplitudeControl) {
                    VibrationEffect.createWaveform(
                        longArrayOf(0L, 18L, 48L, 32L),
                        intArrayOf(0, 120, 0, 210),
                        -1
                    )
                } else {
                    VibrationEffect.createWaveform(longArrayOf(0L, 18L, 48L, 28L), -1)
                }
            }
            ConnectionHapticEvent.LOST -> {
                // Distinct descending drop cadence: firm alert tap fading into a heavier low pulse.
                if (amplitudeControl) {
                    VibrationEffect.createWaveform(
                        longArrayOf(0L, 42L, 65L, 68L),
                        intArrayOf(0, 210, 0, 140),
                        -1
                    )
                } else {
                    VibrationEffect.createWaveform(longArrayOf(0L, 40L, 70L, 65L), -1)
                }
            }
        }
    }

    private fun buildCompositionOrNull(vibrator: Vibrator, event: ConnectionHapticEvent): VibrationEffect? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
        return runCatching {
            when (event) {
                ConnectionHapticEvent.ESTABLISHED -> {
                    if (vibrator.areAllPrimitivesSupported(
                            VibrationEffect.Composition.PRIMITIVE_TICK,
                            VibrationEffect.Composition.PRIMITIVE_CLICK
                        )
                    ) {
                        VibrationEffect.startComposition()
                            .addPrimitive(VibrationEffect.Composition.PRIMITIVE_TICK, 0.55f)
                            .addPrimitive(VibrationEffect.Composition.PRIMITIVE_CLICK, 0.90f, 55)
                            .compose()
                    } else null
                }
                ConnectionHapticEvent.LOST -> {
                    if (vibrator.areAllPrimitivesSupported(
                            VibrationEffect.Composition.PRIMITIVE_CLICK,
                            VibrationEffect.Composition.PRIMITIVE_LOW_TICK
                        )
                    ) {
                        VibrationEffect.startComposition()
                            .addPrimitive(VibrationEffect.Composition.PRIMITIVE_CLICK, 0.85f)
                            .addPrimitive(VibrationEffect.Composition.PRIMITIVE_LOW_TICK, 0.65f, 75)
                            .addPrimitive(VibrationEffect.Composition.PRIMITIVE_LOW_TICK, 0.45f, 70)
                            .compose()
                    } else null
                }
            }
        }.getOrNull()
    }

    private fun playViaViewFallback(activity: BridgeActivity, event: ConnectionHapticEvent) {
        val view = activity.window?.decorView ?: return
        val constant = when (event) {
            ConnectionHapticEvent.ESTABLISHED -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    HapticFeedbackConstants.CONFIRM
                } else {
                    HapticFeedbackConstants.VIRTUAL_KEY
                }
            }
            ConnectionHapticEvent.LOST -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    HapticFeedbackConstants.REJECT
                } else {
                    HapticFeedbackConstants.LONG_PRESS
                }
            }
        }
        runCatching { view.performHapticFeedback(constant) }
    }

    private fun resolveVibrator(context: Context): Vibrator? = runCatching {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            context.getSystemService(VibratorManager::class.java)?.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            context.getSystemService(Vibrator::class.java)
        }
    }.getOrNull()

    private fun isSystemHapticsEnabled(context: Context): Boolean = runCatching {
        @Suppress("DEPRECATION")
        Settings.System.getInt(context.contentResolver, Settings.System.HAPTIC_FEEDBACK_ENABLED, 1) != 0
    }.getOrDefault(true)
}
