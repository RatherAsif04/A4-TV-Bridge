package dev.a4tvbridge.independent

import android.animation.ValueAnimator
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.drawable.RippleDrawable
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.widget.LinearLayout
import android.widget.TextView

internal enum class LinkHealth { CONNECTING, HEALTHY, SLOW, STALE }

internal data class ConnectionPulseState(
    val health: LinkHealth = LinkHealth.HEALTHY,
    val latencyMs: Long? = null
) {
    fun pillLabel(compact: Boolean, ultraCompact: Boolean = false): String = when (health) {
        LinkHealth.CONNECTING -> if (ultraCompact) "Sync…" else "Syncing…"
        LinkHealth.HEALTHY -> when {
            ultraCompact && latencyMs != null -> "${latencyMs}ms"
            ultraCompact -> "Live"
            latencyMs == null -> "Connected"
            compact -> "Live · ${latencyMs}ms"
            else -> "Connected · ${latencyMs}ms"
        }
        LinkHealth.SLOW -> when {
            ultraCompact && latencyMs != null -> "${latencyMs}ms"
            ultraCompact -> "Slow"
            latencyMs == null -> "Slow link"
            else -> "Slow · ${latencyMs}ms"
        }
        LinkHealth.STALE -> if (compact || ultraCompact) "Offline" else "Reconnecting"
    }
}

internal fun classifyLinkHealth(latencyMs: Long?, reachable: Boolean): LinkHealth = when {
    !reachable -> LinkHealth.STALE
    latencyMs == null || latencyMs < 120L -> LinkHealth.HEALTHY
    else -> LinkHealth.SLOW
}

internal class ConnectionPulseDot(private val activity: BridgeActivity) : View(activity) {
    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private var pulsePhase = 0f
    private var animator: ValueAnimator? = null

    var pulseColor: Int = activity.greenStroke
        set(value) {
            if (field != value) {
                field = value
                invalidate()
            }
        }

    var pulseDurationMs: Long = 1600L
        set(value) {
            if (field != value) {
                field = value
                if (isAttachedToWindow) restartPulse()
            }
        }

    private fun restartPulse() {
        animator?.cancel()
        animator = null
        if (!ValueAnimator.areAnimatorsEnabled()) {
            pulsePhase = 0.35f
            invalidate()
            return
        }
        animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = pulseDurationMs
            repeatCount = ValueAnimator.INFINITE
            repeatMode = ValueAnimator.RESTART
            interpolator = DecelerateInterpolator()
            addUpdateListener {
                pulsePhase = it.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        restartPulse()
    }

    override fun onDetachedFromWindow() {
        animator?.cancel()
        animator = null
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val cx = width / 2f
        val cy = height / 2f
        val maxRadius = (minOf(width, height) / 2f).coerceAtLeast(2f)
        val coreRadius = (maxRadius * 0.44f).coerceAtLeast(activity.px(3).toFloat())

        // Soft expanding sonar ring
        val ringRadius = coreRadius + (maxRadius - coreRadius) * pulsePhase
        val ringAlpha = ((1f - pulsePhase) * 0.52f * 255f).toInt().coerceIn(0, 255)
        ringPaint.color = (pulseColor and 0x00FFFFFF) or (ringAlpha shl 24)
        canvas.drawCircle(cx, cy, ringRadius, ringPaint)

        // Solid crisp center dot
        dotPaint.color = pulseColor
        canvas.drawCircle(cx, cy, coreRadius, dotPaint)
    }
}

internal data class ConnectionPulseChipHolder(
    val root: LinearLayout,
    val update: (ConnectionPulseState) -> Unit
)

internal fun BridgeActivity.createConnectionPulseChip(
    narrowHeader: Boolean,
    initial: ConnectionPulseState,
    ultraCompact: Boolean = false,
    onClick: () -> Unit
): ConnectionPulseChipHolder {
    val dot = ConnectionPulseDot(this)
    val label = text(initial.pillLabel(narrowHeader, ultraCompact), if (ultraCompact) 10 else if (narrowHeader) 11 else 12, successInk, bold = true).apply {
        isSingleLine = true
        maxLines = 1
        ellipsize = android.text.TextUtils.TruncateAt.END
        maxWidth = px(if (ultraCompact) 66 else if (narrowHeader) 102 else 156)
    }
    val chip = row().apply {
        minimumHeight = px(36)
        val padH = px(if (ultraCompact) 6 else if (narrowHeader) 7 else 10)
        val dotSize = px(if (ultraCompact) 12 else if (narrowHeader) 13 else 16)
        setPadding(padH, px(5), padH + px(1), px(5))
        addView(dot, LinearLayout.LayoutParams(dotSize, dotSize).apply { marginEnd = px(if (narrowHeader || ultraCompact) 4 else 5) })
        addView(label)
        isClickable = true
        isFocusable = true
        contentDescription = "Connected TV pulse status and switcher"
        setOnClickListener { onClick() }
    }

    fun applyState(state: ConnectionPulseState) {
        val (bgFill, strokeColor, textColor, durationMs) = when (state.health) {
            LinkHealth.HEALTHY -> QuadStyle(greenBg, greenStroke, successInk, 1700L)
            LinkHealth.SLOW -> QuadStyle(warningBg, orange, orange, 1050L)
            LinkHealth.CONNECTING -> QuadStyle(tint, accentBright, accent, 1000L)
            LinkHealth.STALE -> QuadStyle(dangerBg, rose, dangerInk, 680L)
        }
        chip.background = RippleDrawable(
            ColorStateList.valueOf(ripple),
            card(bgFill, 20, outlined = false).apply { setStroke(px(1), strokeColor) },
            null
        )
        dot.pulseColor = strokeColor
        dot.pulseDurationMs = durationMs
        label.text = state.pillLabel(narrowHeader, ultraCompact)
        label.setTextColor(textColor)
    }

    applyState(initial)
    return ConnectionPulseChipHolder(chip, ::applyState)
}

private data class QuadStyle(val fill: Int, val stroke: Int, val ink: Int, val durationMs: Long)
