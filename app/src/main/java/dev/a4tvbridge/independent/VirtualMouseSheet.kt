package dev.a4tvbridge.independent

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.widget.LinearLayout
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt

internal data class VirtualCursorState(
    val x: Int = 960,
    val y: Int = 540,
    val screenWidth: Int = 1920,
    val screenHeight: Int = 1080
)

internal fun moveVirtualCursor(
    state: VirtualCursorState,
    dxPx: Float,
    dyPx: Float,
    sensitivity: Float = 2.0f
): VirtualCursorState {
    val safeW = state.screenWidth.coerceAtLeast(320)
    val safeH = state.screenHeight.coerceAtLeast(240)
    val nextX = (state.x + (dxPx * sensitivity).roundToInt()).coerceIn(0, safeW - 1)
    val nextY = (state.y + (dyPx * sensitivity).roundToInt()).coerceIn(0, safeH - 1)
    return state.copy(x = nextX, y = nextY, screenWidth = safeW, screenHeight = safeH)
}

internal fun computeGyroAirMouseDelta(
    omegaPitchRadPerSec: Float,
    omegaYawRadPerSec: Float,
    dtSeconds: Float,
    screenWidth: Int = 1920,
    screenHeight: Int = 1080,
    deadZoneRadPerSec: Float = 0.022f
): Pair<Float, Float> {
    if (dtSeconds <= 0f || dtSeconds > 0.25f) return 0f to 0f
    val cleanYaw = if (abs(omegaYawRadPerSec) < deadZoneRadPerSec) 0f else omegaYawRadPerSec
    val cleanPitch = if (abs(omegaPitchRadPerSec) < deadZoneRadPerSec) 0f else omegaPitchRadPerSec
    if (cleanYaw == 0f && cleanPitch == 0f) return 0f to 0f
    // ~55 degrees (~0.96 rad) of wrist rotation spans the full TV screen width at 1.0x
    val baseGainX = screenWidth.coerceAtLeast(320) * 0.52f
    val baseGainY = screenHeight.coerceAtLeast(240) * 0.58f
    val dx = -cleanYaw * dtSeconds * baseGainX
    val dy = -cleanPitch * dtSeconds * baseGainY
    return dx to dy
}

internal fun buildTwoFingerScrollSwipe(
    state: VirtualCursorState,
    scrollDyPx: Float,
    scrollDxPx: Float = 0f
): Pair<Pair<Int, Int>, Pair<Int, Int>> {
    val safeW = state.screenWidth.coerceAtLeast(320)
    val safeH = state.screenHeight.coerceAtLeast(240)
    val cx = state.x.coerceIn(safeW / 6, safeW * 5 / 6)
    val cy = state.y.coerceIn(safeH / 6, safeH * 5 / 6)
    val scale = 2.4f
    val endX = (cx + (scrollDxPx * scale).roundToInt()).coerceIn(32, safeW - 32)
    val endY = (cy + (scrollDyPx * scale).roundToInt()).coerceIn(32, safeH - 32)
    return (cx to cy) to (endX to endY)
}

internal fun parseWmDisplayResolution(raw: String): Pair<Int, Int> {
    val overrideMatch = Regex("""Override size:\s*(\d+)x(\d+)""", RegexOption.IGNORE_CASE).find(raw)
    if (overrideMatch != null) {
        val w = overrideMatch.groupValues[1].toIntOrNull() ?: 1920
        val h = overrideMatch.groupValues[2].toIntOrNull() ?: 1080
        if (w >= 320 && h >= 240) return w to h
    }
    val physMatch = Regex("""Physical size:\s*(\d+)x(\d+)""", RegexOption.IGNORE_CASE).find(raw)
    if (physMatch != null) {
        val w = physMatch.groupValues[1].toIntOrNull() ?: 1920
        val h = physMatch.groupValues[2].toIntOrNull() ?: 1080
        if (w >= 320 && h >= 240) return w to h
    }
    return 1920 to 1080
}

internal class VirtualTrackpadView(
    private val activity: BridgeActivity,
    private val onCursorMoved: (VirtualCursorState) -> Unit,
    private val onPrimaryTap: (VirtualCursorState) -> Unit,
    private val onLongPressTap: (VirtualCursorState) -> Unit,
    private val onTwoFingerScroll: (Pair<Int, Int>, Pair<Int, Int>) -> Unit
) : View(activity) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    var state = VirtualCursorState()
        set(value) {
            field = value
            invalidate()
        }
    var sensitivity = 2.0f
    var airMouseActive = false
        set(value) {
            field = value
            invalidate()
        }
    var airMouseClutched = false
        set(value) {
            field = value
            invalidate()
        }

    // Sub-pixel accumulators so high-frequency gyroscope ticks accumulate smoothly
    private var fracX = 0f
    private var fracY = 0f

    private var lastX = 0f
    private var lastY = 0f
    private var downX = 0f
    private var downY = 0f
    private var downTime = 0L
    private var maxPointers = 1
    private var twoFingerStartX = 0f
    private var twoFingerStartY = 0f
    private var twoFingerDispatched = false

    init {
        isClickable = true
        contentDescription = "Virtual mouse trackpad, air mouse laser surface, and two-finger scroll"
    }

    fun applySubpixelMove(dxPx: Float, dyPx: Float) {
        val scaledX = dxPx * sensitivity + fracX
        val scaledY = dyPx * sensitivity + fracY
        val stepX = scaledX.toInt()
        val stepY = scaledY.toInt()
        fracX = scaledX - stepX
        fracY = scaledY - stepY
        if (stepX != 0 || stepY != 0) {
            val safeW = state.screenWidth.coerceAtLeast(320)
            val safeH = state.screenHeight.coerceAtLeast(240)
            val nextX = (state.x + stepX).coerceIn(0, safeW - 1)
            val nextY = (state.y + stepY).coerceIn(0, safeH - 1)
            state = state.copy(x = nextX, y = nextY)
            onCursorMoved(state)
        }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val availW = MeasureSpec.getSize(widthMeasureSpec).coerceAtLeast(activity.px(220))
        val maxDp = if (activity.resources.configuration.screenHeightDp < 700) 168 else 184
        val targetH = (availW * 9f / 16f).roundToInt().coerceIn(activity.px(150), activity.px(maxDp))
        val resolvedW = resolveSize(availW, widthMeasureSpec)
        val resolvedH = if (MeasureSpec.getMode(heightMeasureSpec) == MeasureSpec.EXACTLY) {
            MeasureSpec.getSize(heightMeasureSpec)
        } else {
            resolveSize(targetH, heightMeasureSpec)
        }
        setMeasuredDimension(resolvedW, resolvedH)
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        // Outer trackpad frame
        paint.style = Paint.Style.FILL
        paint.color = if (activity.dark) 0xFF0A1320.toInt() else 0xFFF1F5F9.toInt()
        val r = activity.px(18).toFloat()
        canvas.drawRoundRect(0f, 0f, w, h, r, r, paint)

        val borderCol = if (airMouseActive) activity.purple else activity.accent
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = activity.px(if (airMouseActive) 2 else 1).toFloat()
        paint.color = borderCol
        canvas.drawRoundRect(1f, 1f, w - 1f, h - 1f, r, r, paint)

        // Subtle rule-of-thirds grid representing the 16:9 TV viewport
        paint.strokeWidth = activity.px(1).toFloat()
        paint.color = if (airMouseActive) {
            if (activity.dark) 0x26A855F7 else 0x227E22CE
        } else {
            if (activity.dark) 0x2238BDF8 else 0x220284C7
        }
        canvas.drawLine(w / 3f, 0f, w / 3f, h, paint)
        canvas.drawLine(w * 2f / 3f, 0f, w * 2f / 3f, h, paint)
        canvas.drawLine(0f, h / 3f, w, h / 3f, paint)
        canvas.drawLine(0f, h * 2f / 3f, w, h * 2f / 3f, paint)

        // Live mapped cursor position on the 16:9 canvas
        val normX = (state.x.toFloat() / state.screenWidth.coerceAtLeast(1)).coerceIn(0.03f, 0.97f)
        val normY = (state.y.toFloat() / state.screenHeight.coerceAtLeast(1)).coerceIn(0.05f, 0.95f)
        val cx = normX * w
        val cy = normY * h

        // Outer sonar halo around virtual cursor
        paint.style = Paint.Style.FILL
        paint.color = if (airMouseActive) 0x38A855F7 else (if (activity.dark) 0x3338BDF8 else 0x330284C7)
        canvas.drawCircle(cx, cy, activity.px(if (airMouseActive) 23 else 20).toFloat(), paint)

        // Crosshair lines
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = activity.px(2).toFloat()
        paint.color = if (airMouseActive) activity.purple else activity.accentBright
        val arm = activity.px(13).toFloat()
        canvas.drawLine(cx - arm, cy, cx + arm, cy, paint)
        canvas.drawLine(cx, cy - arm, cx, cy + arm, paint)
        canvas.drawCircle(cx, cy, activity.px(7).toFloat(), paint)

        // Center laser dot
        paint.style = Paint.Style.FILL
        paint.color = Color.WHITE
        canvas.drawCircle(cx, cy, activity.px(3).toFloat(), paint)

        // Centered, auto-fitted bottom hint caption so it never clips horizontally
        paint.color = activity.muted
        paint.typeface = Typeface.DEFAULT_BOLD
        paint.textAlign = Paint.Align.CENTER
        val hintText = if (airMouseActive) {
            "Move Phone: Aim · Tap: Click · 2-Finger: Scroll"
        } else {
            "Drag: Move Cursor · Tap: Click · 2-Finger: Scroll"
        }
        val maxHintWidth = (w - activity.px(24)).coerceAtLeast(activity.px(120).toFloat())
        var hintSize = activity.px(11).toFloat()
        val minHintSize = activity.px(8).toFloat()
        paint.textSize = hintSize
        while (paint.measureText(hintText) > maxHintWidth && hintSize > minHintSize) {
            hintSize -= 1f
            paint.textSize = hintSize
        }
        canvas.drawText(
            hintText,
            w / 2f,
            h - activity.px(9).toFloat(),
            paint
        )
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                downX = event.x
                downY = event.y
                lastX = event.x
                lastY = event.y
                downTime = event.eventTime
                maxPointers = 1
                twoFingerDispatched = false
                airMouseClutched = true
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                if (event.pointerCount >= 2) {
                    maxPointers = maxOf(maxPointers, event.pointerCount)
                    twoFingerStartX = (event.getX(0) + event.getX(1)) / 2f
                    twoFingerStartY = (event.getY(0) + event.getY(1)) / 2f
                }
            }
            MotionEvent.ACTION_MOVE -> {
                if (event.pointerCount >= 2) {
                    maxPointers = maxOf(maxPointers, event.pointerCount)
                    val midX = (event.getX(0) + event.getX(1)) / 2f
                    val midY = (event.getY(0) + event.getY(1)) / 2f
                    val dy = midY - twoFingerStartY
                    val dx = midX - twoFingerStartX
                    if (!twoFingerDispatched && (abs(dy) > activity.px(26) || abs(dx) > activity.px(26))) {
                        twoFingerDispatched = true
                        val (startPt, endPt) = buildTwoFingerScrollSwipe(state, dy, dx)
                        onTwoFingerScroll(startPt, endPt)
                        twoFingerStartX = midX
                        twoFingerStartY = midY
                    }
                } else if (maxPointers == 1) {
                    val dx = event.x - lastX
                    val dy = event.y - lastY
                    lastX = event.x
                    lastY = event.y
                    if (abs(dx) > 0.4f || abs(dy) > 0.4f) {
                        state = moveVirtualCursor(state, dx, dy, sensitivity)
                        onCursorMoved(state)
                    }
                }
            }
            MotionEvent.ACTION_UP -> {
                parent?.requestDisallowInterceptTouchEvent(false)
                airMouseClutched = false
                if (maxPointers == 1) {
                    val moved = hypot((event.x - downX).toDouble(), (event.y - downY).toDouble())
                    val elapsed = event.eventTime - downTime
                    if (moved < activity.px(12)) {
                        if (elapsed >= 520L) {
                            onLongPressTap(state)
                        } else {
                            performClick()
                            onPrimaryTap(state)
                        }
                    }
                }
            }
            MotionEvent.ACTION_CANCEL -> {
                parent?.requestDisallowInterceptTouchEvent(false)
                airMouseClutched = false
            }
        }
        return true
    }
}

internal fun BridgeActivity.showAirMouseSheet() {
    showVirtualMouseSheet(initialAirMouse = true)
}

internal fun BridgeActivity.showVirtualMouseSheet(initialAirMouse: Boolean = false) {
    val tv = connection ?: return
    showSheet("Air Mouse & Virtual Touchpad", icon = Mark.REMOTE) { popup, frame ->
        val body = column()

        val sensorManager = getSystemService(Context.SENSOR_SERVICE) as? SensorManager
        val gyroSensor = sensorManager?.getDefaultSensor(Sensor.TYPE_GYROSCOPE)
        val accelSensor = sensorManager?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
        val hasHardwareMotion = gyroSensor != null || accelSensor != null

        var airMouseMode = initialAirMouse && hasHardwareMotion
        var holdToMoveOnly = false

        // 1. Mode Switcher Bar: Touchpad & Scroll | Air Mouse (Gyro)
        val modeSwitchRow = row().apply {
            setPadding(px(4), px(4), px(4), px(4))
            background = card(field, 14, outlined = true)
        }
        lateinit var touchpadTabBtn: android.widget.Button
        lateinit var airMouseTabBtn: android.widget.Button

        // Hardware Status Banner for Air Mouse
        val sensorStatusCard = row().apply {
            background = card(if (dark) 0xFF17112B.toInt() else 0xFFF3E8FF.toInt(), 14, outlined = false).apply {
                setStroke(px(1), purple)
            }
            setPadding(px(12), px(9), px(12), px(9))
            gravity = Gravity.CENTER_VERTICAL
        }
        val sensorDot = View(this).apply {
            background = rounded(if (hasHardwareMotion) green else orange, 8)
        }
        val sensorHardwareLabel = when {
            gyroSensor != null -> "Gyroscope IMU Active · Point phone in air to aim laser"
            accelSensor != null -> "Accelerometer Tilt Active · Tilt phone to aim cursor"
            else -> "No Gyroscope/Accelerometer found on this device"
        }
        val sensorStatusText = text(sensorHardwareLabel, 12, ink, bold = true)
        val clutchToggleBtn = text("Always On", 11, Color.WHITE, bold = true).apply {
            background = card(purple, 9, outlined = false)
            setPadding(px(9), px(5), px(9), px(5))
            isClickable = true
            isFocusable = true
            contentDescription = "Toggle Always-On vs Hold-Pad-to-Move Air Mouse clutch"
        }
        sensorStatusCard.addView(sensorDot, LinearLayout.LayoutParams(px(8), px(8)).apply { marginEnd = px(8) })
        sensorStatusCard.addView(sensorStatusText, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f).apply { marginEnd = px(8) })
        sensorStatusCard.addView(clutchToggleBtn)

        val coordBadge = text("TV Cursor: 960, 540 (1920×1080)", 12, accent, bold = true).apply {
            typeface = monoTypeface
            background = card(tint, 10, outlined = false)
            setPadding(px(10), px(5), px(10), px(5))
        }
        val recenterBtn = textButton("Recenter Laser") {
            // wired below
        }.apply {
            textSize = 12f
            minHeight = px(38)
            minimumHeight = px(38)
        }
        val topRow = row().apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(coordBadge, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f))
            addView(recenterBtn)
        }

        lateinit var trackpad: VirtualTrackpadView
        fun updateCoordLabel(st: VirtualCursorState) {
            val prefix = if (airMouseMode) "Laser" else "TV Cursor"
            coordBadge.text = "$prefix: ${st.x}, ${st.y} (${st.screenWidth}×${st.screenHeight})"
        }

        fun fireHapticTick() {
            runCatching {
                window.decorView.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            }
        }

        trackpad = VirtualTrackpadView(
            activity = this,
            onCursorMoved = { st -> updateCoordLabel(st) },
            onPrimaryTap = { st ->
                fireHapticTick()
                sendInput { gesture(st.x, st.y, st.x, st.y, 60L) }
                report("Clicked TV at (${st.x}, ${st.y})", NoticeTone.INFO)
            },
            onLongPressTap = { st ->
                fireHapticTick()
                sendInput { gesture(st.x, st.y, st.x, st.y, 650L) }
                report("Long-pressed TV at (${st.x}, ${st.y})", NoticeTone.INFO)
            },
            onTwoFingerScroll = { startPt, endPt ->
                sendInput { gesture(startPt.first, startPt.second, endPt.first, endPt.second, 240L) }
                report("Scrolled TV page", NoticeTone.INFO)
            }
        )

        // IMU Sensor Listener (Gyroscope primary, Accelerometer tilt fallback)
        var lastGyroTimestampNs = 0L
        var accelBaselineX: Float? = null
        var accelBaselineY: Float? = null
        var listenerRegistered = false

        val imuListener = object : SensorEventListener {
            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

            override fun onSensorChanged(event: SensorEvent) {
                if (!airMouseMode) return
                if (holdToMoveOnly && !trackpad.airMouseClutched) {
                    lastGyroTimestampNs = event.timestamp
                    return
                }
                when (event.sensor.type) {
                    Sensor.TYPE_GYROSCOPE -> {
                        val prevNs = lastGyroTimestampNs
                        lastGyroTimestampNs = event.timestamp
                        if (prevNs == 0L) return
                        val dtSec = (event.timestamp - prevNs) * 1e-9f
                        val pitchRate = event.values[0] // X-axis pitch (tilt phone up/down)
                        val yawRate = event.values[2]   // Z-axis yaw (turn phone left/right)
                        val rollRate = event.values[1]  // Y-axis roll assist when phone is held upright
                        val effectiveYaw = yawRate + rollRate * 0.35f
                        val (dx, dy) = computeGyroAirMouseDelta(
                            omegaPitchRadPerSec = pitchRate,
                            omegaYawRadPerSec = effectiveYaw,
                            dtSeconds = dtSec,
                            screenWidth = trackpad.state.screenWidth,
                            screenHeight = trackpad.state.screenHeight
                        )
                        if (dx != 0f || dy != 0f) {
                            trackpad.applySubpixelMove(dx, dy)
                        }
                    }
                    Sensor.TYPE_ACCELEROMETER -> {
                        if (gyroSensor != null) return
                        val ax = event.values[0]
                        val ay = event.values[1]
                        if (accelBaselineX == null || accelBaselineY == null) {
                            accelBaselineX = ax
                            accelBaselineY = ay
                            return
                        }
                        val relX = -(ax - (accelBaselineX ?: 0f))
                        val relY = (ay - (accelBaselineY ?: 0f))
                        val dx = if (abs(relX) < 0.45f) 0f else relX * 2.2f
                        val dy = if (abs(relY) < 0.45f) 0f else relY * 2.2f
                        if (dx != 0f || dy != 0f) {
                            trackpad.applySubpixelMove(dx, dy)
                        }
                    }
                }
            }
        }

        fun updateSensorRegistration() {
            if (sensorManager == null) return
            if (airMouseMode && !listenerRegistered) {
                lastGyroTimestampNs = 0L
                accelBaselineX = null
                accelBaselineY = null
                val targetSensor = gyroSensor ?: accelSensor
                if (targetSensor != null) {
                    sensorManager.registerListener(imuListener, targetSensor, SensorManager.SENSOR_DELAY_GAME)
                    listenerRegistered = true
                }
            } else if (!airMouseMode && listenerRegistered) {
                sensorManager.unregisterListener(imuListener)
                listenerRegistered = false
            }
        }

        fun syncModeUi() {
            trackpad.airMouseActive = airMouseMode
            touchpadTabBtn.background = if (!airMouseMode) card(accentPill, 10, outlined = false) else null
            touchpadTabBtn.setTextColor(if (!airMouseMode) Color.WHITE else dim)
            airMouseTabBtn.background = if (airMouseMode) card(purple, 10, outlined = false) else null
            airMouseTabBtn.setTextColor(if (airMouseMode) Color.WHITE else dim)
            sensorStatusCard.visibility = if (airMouseMode) View.VISIBLE else View.GONE
            clutchToggleBtn.text = if (holdToMoveOnly) "Hold Pad" else "Always On"
            clutchToggleBtn.background = card(if (holdToMoveOnly) accentStrong else purple, 9, outlined = false)
            sensorStatusText.text = when {
                !hasHardwareMotion -> "No Gyroscope/Accelerometer found on this phone"
                holdToMoveOnly -> "Hold finger on pad & move phone in air to aim laser"
                gyroSensor != null -> "Gyroscope Active · Move phone in air to aim laser"
                else -> "Accelerometer Active · Tilt phone in air to aim cursor"
            }
            updateCoordLabel(trackpad.state)
            updateSensorRegistration()
        }

        touchpadTabBtn = textButton("Touchpad & Scroll") {
            airMouseMode = false
            syncModeUi()
        }.apply {
            textSize = 13f
            minHeight = px(38)
            minimumHeight = px(38)
        }
        airMouseTabBtn = textButton("Air Mouse (Gyro)") {
            if (!hasHardwareMotion) {
                report("This device does not report a Gyroscope or Accelerometer sensor.", NoticeTone.ERROR)
                return@textButton
            }
            airMouseMode = true
            syncModeUi()
        }.apply {
            textSize = 13f
            minHeight = px(38)
            minimumHeight = px(38)
        }

        modeSwitchRow.addView(touchpadTabBtn, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f))
        modeSwitchRow.addView(airMouseTabBtn, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f))
        body.addView(modeSwitchRow, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
            bottomMargin = px(6)
        })
        body.addView(sensorStatusCard, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
            bottomMargin = px(6)
        })

        clutchToggleBtn.setOnClickListener {
            holdToMoveOnly = !holdToMoveOnly
            syncModeUi()
        }

        recenterBtn.setOnClickListener {
            val c = trackpad.state
            trackpad.state = c.copy(x = c.screenWidth / 2, y = c.screenHeight / 2)
            accelBaselineX = null
            accelBaselineY = null
            fireHapticTick()
            updateCoordLabel(trackpad.state)
        }

        body.addView(topRow, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
            bottomMargin = px(6)
        })

        // Sensitivity selector strip
        val sensRow = row().apply {
            setPadding(px(4), px(4), px(4), px(4))
            background = card(field, 14, outlined = true)
        }
        val presets = listOf("1.0× Fine" to 1.1f, "2.0× Normal" to 2.0f, "3.2× Fast" to 3.2f)
        val sensButtons = mutableListOf<android.widget.Button>()
        fun syncSens(activeIdx: Int) {
            sensButtons.forEachIndexed { i, btn ->
                val active = i == activeIdx
                btn.background = if (active) card(accentPill, 10, outlined = false) else null
                btn.setTextColor(if (active) Color.WHITE else dim)
            }
        }
        presets.forEachIndexed { idx, (label, mult) ->
            val btn = textButton(label) {
                trackpad.sensitivity = mult
                syncSens(idx)
            }.apply {
                textSize = 12f
                minHeight = px(34)
                minimumHeight = px(34)
            }
            sensButtons.add(btn)
            sensRow.addView(btn, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f))
        }
        syncSens(1)
        body.addView(sensRow, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
            bottomMargin = px(6)
        })

        // Interactive Trackpad & Air Mouse Laser Canvas
        body.addView(trackpad, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
            bottomMargin = px(6)
        })

        fun mouseActionButton(
            label: String,
            emphasis: Boolean = false,
            action: () -> Unit
        ): android.widget.Button = button(label, emphasis = emphasis, action = action).apply {
            textSize = 12.5f
            isSingleLine = true
            ellipsize = android.text.TextUtils.TruncateAt.END
            minHeight = px(44)
            minimumHeight = px(44)
            setPadding(px(6), px(6), px(6), px(6))
        }

        // Primary Mouse Click & Scroll Bar
        val clickHost = column()
        adaptiveGrid(
            parent = clickHost,
            views = listOf(
                mouseActionButton("Left Click", emphasis = true) {
                    val st = trackpad.state
                    fireHapticTick()
                    sendInput { gesture(st.x, st.y, st.x, st.y, 60L) }
                },
                mouseActionButton("Long Press") {
                    val st = trackpad.state
                    fireHapticTick()
                    sendInput { gesture(st.x, st.y, st.x, st.y, 650L) }
                },
                mouseActionButton("Right / Back") {
                    fireHapticTick()
                    sendInput { key(4) }
                }
            ),
            compactCols = 2,
            wideCols = 3,
            gapDp = 6,
            rowGapDp = 6,
            compactThresholdDp = 390
        )
        body.addView(clickHost, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
            bottomMargin = px(6)
        })

        // Dedicated Page Scroll Strip for Sideloaded Apps & Browsers
        val scrollHost = column()
        adaptiveGrid(
            parent = scrollHost,
            views = listOf(
                mouseActionButton("Scroll Up ▲") {
                    val st = trackpad.state
                    val (a, b) = buildTwoFingerScrollSwipe(st, scrollDyPx = 180f)
                    sendInput { gesture(a.first, a.second, b.first, b.second, 240L) }
                },
                mouseActionButton("Scroll Down ▼") {
                    val st = trackpad.state
                    val (a, b) = buildTwoFingerScrollSwipe(st, scrollDyPx = -180f)
                    sendInput { gesture(a.first, a.second, b.first, b.second, 240L) }
                },
                mouseActionButton("Browser Tab") {
                    sendInput { key(61) } // KEYCODE_TAB
                }
            ),
            compactCols = 2,
            wideCols = 3,
            gapDp = 6,
            rowGapDp = 6,
            compactThresholdDp = 390
        )
        body.addView(scrollHost, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
            bottomMargin = px(4)
        })

        trackpad.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) {
                updateSensorRegistration()
            }
            override fun onViewDetachedFromWindow(v: View) {
                if (listenerRegistered) {
                    sensorManager?.unregisterListener(imuListener)
                    listenerRegistered = false
                }
            }
        })

        syncModeUi()
        attachSheetBody(frame, body)
        frame.addView(button("Close") { popup.dismiss() }, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
            topMargin = px(6)
        })

        // Read actual TV resolution in background
        tvTask({
            val raw = command("wm size 2>/dev/null || true").text
            parseWmDisplayResolution(raw)
        }) { (w, h) ->
            trackpad.state = VirtualCursorState(x = w / 2, y = h / 2, screenWidth = w, screenHeight = h)
            updateCoordLabel(trackpad.state)
        }
    }
}

