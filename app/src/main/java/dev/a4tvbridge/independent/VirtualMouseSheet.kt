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
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sqrt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal data class VirtualCursorState(
    val x: Int = 960,
    val y: Int = 540,
    val screenWidth: Int = 1920,
    val screenHeight: Int = 1080
)

internal enum class TvCursorTransportMode {
    CONNECTING,
    BT_HID_CURSOR,
    UHID_USB_CURSOR,
    SOFTWARE_FALLBACK
}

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

/**
 * Projects 3-axis gyroscope angular velocity (rad/s) onto the phone's world-up vector
 * derived from gravity so horizontal left/right aiming works accurately whether the phone
 * is held flat like a remote, tilted 45 degrees, or held vertically in portrait.
 */
internal fun computeGravityCompensatedYaw(
    wx: Float,
    wy: Float,
    wz: Float,
    gx: Float,
    gy: Float,
    gz: Float
): Float {
    val mag = sqrt((gx * gx + gy * gy + gz * gz).toDouble()).toFloat()
    if (mag < 1.0f) {
        // Fallback natural 35-degree remote grip if gravity is unavailable
        return wz * 0.835f + wy * 0.55f
    }
    val ux = gx / mag
    val uy = gy / mag
    val uz = gz / mag
    return wx * ux + wy * uy + wz * uz
}

internal fun computeGyroAirMouseDelta(
    omegaPitchRadPerSec: Float,
    omegaYawRadPerSec: Float,
    dtSeconds: Float,
    screenWidth: Int = 1920,
    screenHeight: Int = 1080,
    deadZoneRadPerSec: Float = 0.018f
): Pair<Float, Float> {
    if (dtSeconds <= 0f || dtSeconds > 0.25f) return 0f to 0f
    val cleanYaw = if (abs(omegaYawRadPerSec) < deadZoneRadPerSec) 0f else omegaYawRadPerSec
    val cleanPitch = if (abs(omegaPitchRadPerSec) < deadZoneRadPerSec) 0f else omegaPitchRadPerSec
    if (cleanYaw == 0f && cleanPitch == 0f) return 0f to 0f
    // ~50 degrees (~0.87 rad) of natural wrist rotation spans the full TV screen width at 1.0x
    val baseGainX = screenWidth.coerceAtLeast(320) * 0.55f
    val baseGainY = screenHeight.coerceAtLeast(240) * 0.60f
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
    private val onTwoFingerScroll: (Pair<Int, Int>, Pair<Int, Int>) -> Unit,
    private val onCursorDelta: (Int, Int) -> Unit = { _, _ -> },
    private val onWheelScroll: (Int) -> Unit = {},
    private val onSecondaryTap: () -> Unit = {}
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
    var hardwareCursorActive = false
        set(value) {
            field = value
            invalidate()
        }
    var btCursorActive = false
        set(value) {
            field = value
            invalidate()
        }

    // Sub-pixel accumulators so high-frequency gyroscope & touch ticks accumulate smoothly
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
            onCursorDelta(stepX, stepY)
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
            when {
                btCursorActive -> "Move Phone: Steer BT Cursor · Tap: Click · 2-Finger: Right/Wheel"
                hardwareCursorActive -> "Move Phone: Steer USB Cursor · Tap: Click · 2-Finger: Wheel"
                else -> "Move Phone: Aim · Tap: Click · 2-Finger: Scroll"
            }
        } else {
            when {
                btCursorActive -> "Drag: Move BT Cursor · Tap: Left · 2-Finger: Right/Scroll"
                hardwareCursorActive -> "Drag: Move USB Cursor · Tap: Click · 2-Finger: Wheel"
                else -> "Drag: Move Cursor · Tap: Click · 2-Finger: Scroll"
            }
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
                    if (hardwareCursorActive) {
                        val stepPx = activity.px(18).toFloat().coerceAtLeast(10f)
                        if (abs(dy) >= stepPx) {
                            val ticks = (dy / stepPx).toInt().coerceIn(-6, 6)
                            if (ticks != 0) {
                                onWheelScroll(ticks)
                                twoFingerStartY = midY
                                twoFingerDispatched = true
                            }
                        }
                    } else if (!twoFingerDispatched && (abs(dy) > activity.px(26) || abs(dx) > activity.px(26))) {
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
                        val prev = state
                        state = moveVirtualCursor(prev, dx, dy, sensitivity)
                        val relDx = (dx * sensitivity).roundToInt()
                        val relDy = (dy * sensitivity).roundToInt()
                        if (relDx != 0 || relDy != 0) {
                            onCursorDelta(relDx, relDy)
                        }
                        onCursorMoved(state)
                    }
                }
            }
            MotionEvent.ACTION_UP -> {
                parent?.requestDisallowInterceptTouchEvent(false)
                airMouseClutched = false
                val elapsed = event.eventTime - downTime
                if (maxPointers == 2 && !twoFingerDispatched && elapsed < 360L) {
                    onSecondaryTap()
                } else if (maxPointers == 1) {
                    val moved = hypot((event.x - downX).toDouble(), (event.y - downY).toDouble())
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

internal enum class RemoteStageMode {
    DPAD,
    TOUCHPAD,
    AIR_MOUSE
}

internal class InlineAirMouseStage(
    val view: LinearLayout,
    private val onSetActive: (Boolean) -> Unit,
    private val onTeardown: () -> Unit
) {
    var active: Boolean = false
        private set

    fun setActive(enabled: Boolean) {
        active = enabled
        view.visibility = if (enabled) View.VISIBLE else View.GONE
        onSetActive(enabled)
    }

    fun teardown() {
        active = false
        onTeardown()
    }
}

/**
 * Opens Air Mouse directly inline inside the Remote Control screen (like D-Pad & Touchpad),
 * rather than as a modal pop-up sheet.
 */
internal fun BridgeActivity.showAirMouseSheet() {
    if (connection == null && !BluetoothHidController.isReadyForFastInput(this)) return
    if (isOnPanel(Panel.REMOTE) && activeSwitchToAirMouse != null) {
        activeSwitchToAirMouse?.invoke()
    } else {
        pendingRemoteStartMode = RemoteStageMode.AIR_MOUSE
        show(Panel.REMOTE)
    }
}

/**
 * Builds the inline Air Mouse (Gyroscope + BT HID / UHID USB cursor) stage embedded directly
 * inside the Remote Control screen when the user selects the Air Mouse tab.
 */
internal fun BridgeActivity.createInlineAirMouseStage(tv: TvConnection?): InlineAirMouseStage {
    val root = column().apply {
        visibility = View.GONE
    }

    val sensorManager = getSystemService(Context.SENSOR_SERVICE) as? SensorManager
    val gyroSensor = sensorManager?.getDefaultSensor(Sensor.TYPE_GYROSCOPE)
        ?: sensorManager?.getDefaultSensor(Sensor.TYPE_GYROSCOPE_UNCALIBRATED)
    val gravitySensor = sensorManager?.getDefaultSensor(Sensor.TYPE_GRAVITY)
    val accelSensor = sensorManager?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
    val hasHardwareMotion = gyroSensor != null || accelSensor != null

    var holdToMoveOnly = false
    var resolutionLoaded = false

    val uhidSessionRef = AtomicReference<TvUhidMouseSession?>(null)
    val transportModeRef = AtomicReference(TvCursorTransportMode.CONNECTING)
    val pendingDx = AtomicInteger(0)
    val pendingDy = AtomicInteger(0)
    val pendingWheel = AtomicInteger(0)
    var dispatcherJob: Job? = null
    var connectJob: Job? = null
    val stageActive = AtomicBoolean(false)

    // 1. Live Sensor & Hardware Cursor Status Row (Status + Always On/Hold Pad + Recenter)
    val sensorStatusCard = row().apply {
        background = card(if (dark) 0xFF17112B.toInt() else 0xFFF3E8FF.toInt(), 14, outlined = false).apply {
            setStroke(px(1), purple)
        }
        setPadding(px(10), px(8), px(10), px(8))
        gravity = Gravity.CENTER_VERTICAL
    }
    val sensorDot = View(this).apply { background = rounded(orange, 8) }
    val sensorStatusText = text("Attaching TV Cursor…", 12, ink, bold = true).apply {
        isSingleLine = true
        ellipsize = android.text.TextUtils.TruncateAt.END
    }
    val clutchToggleBtn = text("Always On", 11, Color.WHITE, bold = true).apply {
        background = card(purple, 9, outlined = false)
        setPadding(px(8), px(5), px(8), px(5))
        isClickable = true
        isFocusable = true
        contentDescription = "Toggle Always-On vs Hold-Pad-to-Move Air Mouse clutch"
    }
    val recenterBtn = text("Recenter", 11, accent, bold = true).apply {
        background = interactiveBackground(card(surfaceElevated, 9, outlined = true), 9)
        setPadding(px(8), px(5), px(8), px(5))
        isClickable = true
        isFocusable = true
        contentDescription = "Recenter Air Mouse TV cursor"
    }
    sensorStatusCard.addView(sensorDot, LinearLayout.LayoutParams(px(8), px(8)).apply { marginEnd = px(7) })
    sensorStatusCard.addView(sensorStatusText, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f).apply { marginEnd = px(6) })
    sensorStatusCard.addView(clutchToggleBtn, LinearLayout.LayoutParams(BridgeActivity.WRAP, BridgeActivity.WRAP).apply { marginEnd = px(6) })
    sensorStatusCard.addView(recenterBtn, LinearLayout.LayoutParams(BridgeActivity.WRAP, BridgeActivity.WRAP))
    root.addView(sensorStatusCard, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
        bottomMargin = px(6)
    })

    // 2. Sensitivity Strip
    val sensRow = row().apply {
        setPadding(px(4), px(4), px(4), px(4))
        background = card(field, 14, outlined = true)
    }
    val presets = listOf("1.0× Fine" to 1.0f, "2.0× Normal" to 1.9f, "3.2× Fast" to 3.0f)
    val sensButtons = mutableListOf<android.widget.Button>()

    lateinit var trackpad: VirtualTrackpadView
    fun syncSens(activeIdx: Int) {
        sensButtons.forEachIndexed { i, btn ->
            val active = i == activeIdx
            btn.background = if (active) card(purple, 10, outlined = false) else null
            btn.setTextColor(if (active) Color.WHITE else dim)
        }
    }

    fun fireHapticTick() {
        runCatching {
            window.decorView.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        }
    }

    fun runMouseActionOnIo(
        btAction: (() -> Boolean)? = null,
        uhidAction: (TvUhidMouseSession) -> Unit,
        fallbackAction: () -> Unit
    ) {
        if (btAction != null &&
            transportModeRef.get() == TvCursorTransportMode.BT_HID_CURSOR &&
            BluetoothHidController.isReadyForFastInput(this)
        ) {
            scope.launch(Dispatchers.IO) {
                val ok = runCatching { btAction() }.getOrDefault(false)
                // Only downgrade away from BT HID if Bluetooth actually disconnected — never on a single busy packet
                if (!ok && !BluetoothHidController.isReadyForFastInput(this@createInlineAirMouseStage)) {
                    val activeSession = uhidSessionRef.get()
                    if (activeSession != null && !activeSession.isClosed) {
                        transportModeRef.set(TvCursorTransportMode.UHID_USB_CURSOR)
                        runCatching { uhidAction(activeSession) }
                    } else {
                        transportModeRef.set(TvCursorTransportMode.SOFTWARE_FALLBACK)
                        withContext(Dispatchers.Main) {
                            trackpad.hardwareCursorActive = false
                            trackpad.btCursorActive = false
                            fallbackAction()
                        }
                    }
                }
            }
            return
        }
        val activeSession = uhidSessionRef.get()
        if (activeSession != null && !activeSession.isClosed) {
            scope.launch(Dispatchers.IO) {
                val ok = runCatching { uhidAction(activeSession) }.isSuccess
                if (!ok) {
                    runCatching { activeSession.close() }
                    uhidSessionRef.compareAndSet(activeSession, null)
                    transportModeRef.set(TvCursorTransportMode.SOFTWARE_FALLBACK)
                    withContext(Dispatchers.Main) {
                        trackpad.hardwareCursorActive = false
                        trackpad.btCursorActive = false
                        fallbackAction()
                    }
                }
            }
        } else {
            fallbackAction()
        }
    }

    trackpad = VirtualTrackpadView(
        activity = this,
        onCursorMoved = { _ -> },
        onPrimaryTap = { st ->
            pendingDx.set(0)
            pendingDy.set(0)
            fireHapticTick()
            runMouseActionOnIo(
                btAction = { BluetoothHidController.sendMouseClick(1, 45L) },
                uhidAction = { it.clickLeft(45L) },
                fallbackAction = {
                    sendInput { gesture(st.x, st.y, st.x, st.y, 60L) }
                    report("Clicked at (${st.x}, ${st.y})", NoticeTone.INFO)
                }
            )
        },
        onLongPressTap = { st ->
            fireHapticTick()
            runMouseActionOnIo(
                btAction = { BluetoothHidController.sendMouseClick(1, 650L) },
                uhidAction = { it.clickLeft(650L) },
                fallbackAction = {
                    sendInput { gesture(st.x, st.y, st.x, st.y, 650L) }
                    report("Long-pressed at (${st.x}, ${st.y})", NoticeTone.INFO)
                }
            )
        },
        onTwoFingerScroll = { startPt, endPt ->
            sendInput { gesture(startPt.first, startPt.second, endPt.first, endPt.second, 240L) }
            report("Scrolled page", NoticeTone.INFO)
        },
        onCursorDelta = { dx, dy ->
            pendingDx.addAndGet(dx)
            pendingDy.addAndGet(dy)
        },
        onWheelScroll = { wheelTicks ->
            pendingWheel.addAndGet(wheelTicks)
        },
        onSecondaryTap = {
            pendingDx.set(0)
            pendingDy.set(0)
            fireHapticTick()
            runMouseActionOnIo(
                btAction = { BluetoothHidController.sendMouseClick(2, 45L) },
                uhidAction = { it.clickRight(45L) },
                fallbackAction = { sendKey(4) }
            )
        }
    ).apply {
        airMouseActive = true
        contentDescription = "Air Mouse laser surface — move phone in air to steer cursor on TV, PC, Mac or Phone, tap to click"
    }

    presets.forEachIndexed { idx, (label, mult) ->
        val btn = textButton(label) {
            trackpad.sensitivity = mult
            syncSens(idx)
        }.apply {
            textSize = 11.5f
            minHeight = px(32)
            minimumHeight = px(32)
        }
        sensButtons.add(btn)
        sensRow.addView(btn, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f))
    }
    syncSens(1)
    trackpad.sensitivity = presets[1].second
    root.addView(sensRow, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
        bottomMargin = px(6)
    })

    // 3. Air Mouse Laser Pad
    root.addView(trackpad, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
        bottomMargin = px(6)
    })

    fun mouseActionButton(
        label: String,
        emphasis: Boolean = false,
        action: () -> Unit
    ): android.widget.Button = button(label, emphasis = emphasis, action = action).apply {
        textSize = 12f
        isSingleLine = true
        ellipsize = android.text.TextUtils.TruncateAt.END
        minHeight = px(42)
        minimumHeight = px(42)
        setPadding(px(6), px(5), px(6), px(5))
    }

    // 4. Click, OK / Enter & Scroll Actions
    val clickHost = column()
    adaptiveGrid(
        parent = clickHost,
        views = listOf(
            mouseActionButton("Left Click", emphasis = true) {
                val st = trackpad.state
                pendingDx.set(0)
                pendingDy.set(0)
                fireHapticTick()
                runMouseActionOnIo(
                    btAction = { BluetoothHidController.sendMouseClick(1, 45L) },
                    uhidAction = { it.clickLeft(45L) },
                    fallbackAction = { sendInput { gesture(st.x, st.y, st.x, st.y, 60L) } }
                )
            },
            mouseActionButton("OK / Enter", emphasis = true) {
                fireHapticTick()
                sendKey(66) // KEYCODE_ENTER (submits searches & confirms selection via BT HID or Wi-Fi ADB)
            }.apply {
                contentDescription = "OK / Enter"
            },
            mouseActionButton("Right / Back") {
                pendingDx.set(0)
                pendingDy.set(0)
                fireHapticTick()
                runMouseActionOnIo(
                    btAction = { BluetoothHidController.sendMouseClick(2, 45L) },
                    uhidAction = { it.clickRight(45L) },
                    fallbackAction = { sendKey(4) }
                )
            }
        ),
        compactCols = 2,
        wideCols = 3,
        gapDp = 6,
        rowGapDp = 6,
        compactThresholdDp = 340
    )
    root.addView(clickHost, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
        bottomMargin = px(6)
    })

    val scrollHost = column()
    adaptiveGrid(
        parent = scrollHost,
        views = listOf(
            mouseActionButton("Up ▲") {
                val st = trackpad.state
                runMouseActionOnIo(
                    btAction = { BluetoothHidController.sendMouseWheel(4) },
                    uhidAction = { it.scroll(4) },
                    fallbackAction = {
                        val (a, b) = buildTwoFingerScrollSwipe(st, scrollDyPx = 180f)
                        sendInput { gesture(a.first, a.second, b.first, b.second, 240L) }
                    }
                )
            }.apply { contentDescription = "Scroll Up on TV" },
            mouseActionButton("Down ▼") {
                val st = trackpad.state
                runMouseActionOnIo(
                    btAction = { BluetoothHidController.sendMouseWheel(-4) },
                    uhidAction = { it.scroll(-4) },
                    fallbackAction = {
                        val (a, b) = buildTwoFingerScrollSwipe(st, scrollDyPx = -180f)
                        sendInput { gesture(a.first, a.second, b.first, b.second, 240L) }
                    }
                )
            }.apply { contentDescription = "Scroll Down on TV" },
            mouseActionButton("Hold") {
                val st = trackpad.state
                fireHapticTick()
                runMouseActionOnIo(
                    btAction = { BluetoothHidController.sendMouseClick(1, 650L) },
                    uhidAction = { it.clickLeft(650L) },
                    fallbackAction = { sendInput { gesture(st.x, st.y, st.x, st.y, 650L) } }
                )
            }.apply { contentDescription = "Long Press on TV" },
            mouseActionButton("Tab") {
                sendKey(61)
            }.apply { contentDescription = "Browser Tab on TV" }
        ),
        compactCols = 2,
        wideCols = 4,
        gapDp = 6,
        rowGapDp = 6,
        compactThresholdDp = 340
    )
    root.addView(scrollHost, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP))

    // IMU Sensor Listener (3D Gravity-Compensated Gyroscope primary, Accelerometer fallback)
    var lastGyroTimestampNs = 0L
    var gravX = 0f
    var gravY = 5.4f
    var gravZ = 8.2f
    var accelBaselineX: Float? = null
    var accelBaselineY: Float? = null
    var listenerRegistered = false

    val imuListener = object : SensorEventListener {
        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

        override fun onSensorChanged(event: SensorEvent) {
            if (!stageActive.get()) return
            when (event.sensor.type) {
                Sensor.TYPE_GRAVITY -> {
                    gravX = event.values[0]
                    gravY = event.values[1]
                    gravZ = event.values[2]
                    return
                }
                Sensor.TYPE_ACCELEROMETER -> {
                    if (gyroSensor != null) {
                        if (gravitySensor == null) {
                            val alpha = 0.85f
                            gravX = alpha * gravX + (1f - alpha) * event.values[0]
                            gravY = alpha * gravY + (1f - alpha) * event.values[1]
                            gravZ = alpha * gravZ + (1f - alpha) * event.values[2]
                        }
                        return
                    }
                    if (holdToMoveOnly && !trackpad.airMouseClutched) return
                    val ax = event.values[0]
                    val ay = event.values[1]
                    if (accelBaselineX == null || accelBaselineY == null) {
                        accelBaselineX = ax
                        accelBaselineY = ay
                        return
                    }
                    val relX = -(ax - (accelBaselineX ?: 0f))
                    val relY = (ay - (accelBaselineY ?: 0f))
                    val dx = if (abs(relX) < 0.42f) 0f else relX * 2.4f
                    val dy = if (abs(relY) < 0.42f) 0f else relY * 2.4f
                    if (dx != 0f || dy != 0f) {
                        trackpad.applySubpixelMove(dx, dy)
                    }
                }
                Sensor.TYPE_GYROSCOPE, Sensor.TYPE_GYROSCOPE_UNCALIBRATED -> {
                    if (holdToMoveOnly && !trackpad.airMouseClutched) {
                        lastGyroTimestampNs = event.timestamp
                        return
                    }
                    val prevNs = lastGyroTimestampNs
                    lastGyroTimestampNs = event.timestamp
                    if (prevNs == 0L) return
                    val dtSec = (event.timestamp - prevNs) * 1e-9f
                    val wx = event.values[0]
                    val wy = event.values[1]
                    val wz = event.values[2]
                    val worldYaw = computeGravityCompensatedYaw(wx, wy, wz, gravX, gravY, gravZ)
                    val (dx, dy) = computeGyroAirMouseDelta(
                        omegaPitchRadPerSec = wx,
                        omegaYawRadPerSec = worldYaw,
                        dtSeconds = dtSec,
                        screenWidth = trackpad.state.screenWidth,
                        screenHeight = trackpad.state.screenHeight
                    )
                    if (dx != 0f || dy != 0f) {
                        trackpad.applySubpixelMove(dx, dy)
                    }
                }
            }
        }
    }

    fun syncStatusUi() {
        val currentTransport = transportModeRef.get()
        val isBtCursor = currentTransport == TvCursorTransportMode.BT_HID_CURSOR
        val hardwareCursor = isBtCursor || currentTransport == TvCursorTransportMode.UHID_USB_CURSOR
        trackpad.airMouseActive = true
        trackpad.hardwareCursorActive = hardwareCursor
        trackpad.btCursorActive = isBtCursor
        sensorStatusCard.background = card(
            if (hardwareCursor) greenBg else (if (dark) 0xFF17112B.toInt() else 0xFFF3E8FF.toInt()),
            14,
            outlined = false
        ).apply {
            setStroke(px(1), if (hardwareCursor) green else purple)
        }
        sensorDot.background = rounded(
            when (currentTransport) {
                TvCursorTransportMode.BT_HID_CURSOR,
                TvCursorTransportMode.UHID_USB_CURSOR -> green
                TvCursorTransportMode.CONNECTING -> orange
                TvCursorTransportMode.SOFTWARE_FALLBACK -> if (hasHardwareMotion) orange else rose
            },
            8
        )
        clutchToggleBtn.text = if (holdToMoveOnly) "Hold Pad" else "Always On"
        clutchToggleBtn.background = card(if (holdToMoveOnly) accentStrong else purple, 9, outlined = false)
        val btHost = BluetoothHidController.currentStatus(this).hostName?.takeIf { it.isNotBlank() }
        sensorStatusText.text = when (currentTransport) {
            TvCursorTransportMode.CONNECTING -> "Attaching Cursor…"
            TvCursorTransportMode.BT_HID_CURSOR -> when {
                holdToMoveOnly -> "BT Cursor · Hold pad & move"
                btHost != null -> "BT Air Mouse · $btHost"
                gyroSensor != null -> "BT Cursor · Move phone to steer"
                else -> "BT Cursor · Tilt phone to steer"
            }
            TvCursorTransportMode.UHID_USB_CURSOR -> when {
                holdToMoveOnly -> "USB Cursor · Hold pad & move"
                gyroSensor != null -> "USB Cursor · Move phone to steer"
                else -> "USB Cursor · Tilt phone to steer"
            }
            TvCursorTransportMode.SOFTWARE_FALLBACK ->
                if (!hasHardwareMotion) "No Gyroscope found · Drag pad"
                else "Touch Fallback · Pair BT for cursor"
        }
    }

    val btStatusListener: (BtHidStatusSnapshot) -> Unit = {
        if (stageActive.get()) {
            val btReady = BluetoothHidController.isReadyForFastInput(this)
            if (btReady && transportModeRef.get() != TvCursorTransportMode.BT_HID_CURSOR) {
                transportModeRef.set(TvCursorTransportMode.BT_HID_CURSOR)
                scope.launch(Dispatchers.IO) { BluetoothHidController.nudgeMouseCursor() }
                runOnUiThread { if (stageActive.get()) syncStatusUi() }
            } else if (!btReady && transportModeRef.get() == TvCursorTransportMode.BT_HID_CURSOR) {
                val hasUhid = uhidSessionRef.get()?.isClosed == false
                transportModeRef.set(
                    if (hasUhid) TvCursorTransportMode.UHID_USB_CURSOR
                    else TvCursorTransportMode.SOFTWARE_FALLBACK
                )
                runOnUiThread { if (stageActive.get()) syncStatusUi() }
            }
        }
    }

    fun startStage() {
        if (!stageActive.compareAndSet(false, true)) return
        transportModeRef.set(TvCursorTransportMode.CONNECTING)
        syncStatusUi()

        if (sensorManager != null && !listenerRegistered) {
            lastGyroTimestampNs = 0L
            accelBaselineX = null
            accelBaselineY = null
            if (gyroSensor != null) {
                sensorManager.registerListener(imuListener, gyroSensor, SensorManager.SENSOR_DELAY_GAME)
                val orientHelper = gravitySensor ?: accelSensor
                if (orientHelper != null) {
                    sensorManager.registerListener(imuListener, orientHelper, SensorManager.SENSOR_DELAY_UI)
                }
                listenerRegistered = true
            } else if (accelSensor != null) {
                sensorManager.registerListener(imuListener, accelSensor, SensorManager.SENSOR_DELAY_GAME)
                listenerRegistered = true
            }
        }

        if (!resolutionLoaded) {
            resolutionLoaded = true
            if (tv != null) {
                scope.launch(Dispatchers.IO) {
                    val raw = runCatching { tv.command("wm size 2>/dev/null").text }.getOrDefault("")
                    val (w, h) = parseWmDisplayResolution(raw)
                    withContext(Dispatchers.Main) {
                        trackpad.state = VirtualCursorState(x = w / 2, y = h / 2, screenWidth = w, screenHeight = h)
                    }
                }
            }
        }

        BluetoothHidController.addListener(btStatusListener)
        connectJob?.cancel()
        connectJob = scope.launch(Dispatchers.IO) {
            if (BluetoothHidController.isReadyForFastInput(this@createInlineAirMouseStage)) {
                transportModeRef.set(TvCursorTransportMode.BT_HID_CURSOR)
                BluetoothHidController.nudgeMouseCursor()
                withContext(Dispatchers.Main) { if (stageActive.get()) syncStatusUi() }
                return@launch
            }
            val opened = tv?.openUhidMouseSession()
            if (!stageActive.get()) {
                runCatching { opened?.close() }
                return@launch
            }
            uhidSessionRef.set(opened)
            if (transportModeRef.get() != TvCursorTransportMode.BT_HID_CURSOR) {
                transportModeRef.set(
                    if (opened != null) TvCursorTransportMode.UHID_USB_CURSOR
                    else TvCursorTransportMode.SOFTWARE_FALLBACK
                )
            }
            withContext(Dispatchers.Main) { if (stageActive.get()) syncStatusUi() }
        }

        dispatcherJob?.cancel()
        dispatcherJob = scope.launch(Dispatchers.IO) {
            var lastFallbackSentMs = 0L
            var lastFallbackX = -1
            var lastFallbackY = -1
            while (isActive && stageActive.get()) {
                val dx = pendingDx.getAndSet(0)
                val dy = pendingDy.getAndSet(0)
                val wheel = pendingWheel.getAndSet(0)
                if (transportModeRef.get() == TvCursorTransportMode.BT_HID_CURSOR &&
                    BluetoothHidController.isReadyForFastInput(this@createInlineAirMouseStage)
                ) {
                    if (dx != 0 || dy != 0) BluetoothHidController.sendMouseMove(dx, dy)
                    if (wheel != 0) BluetoothHidController.sendMouseWheel(wheel)
                } else {
                    val session = uhidSessionRef.get()
                    if (session != null && !session.isClosed) {
                        if (dx != 0 || dy != 0) {
                            val ok = runCatching { session.move(dx, dy) }.isSuccess
                            if (!ok) {
                                runCatching { session.close() }
                                uhidSessionRef.compareAndSet(session, null)
                                transportModeRef.set(TvCursorTransportMode.SOFTWARE_FALLBACK)
                                withContext(Dispatchers.Main) { if (stageActive.get()) syncStatusUi() }
                            }
                        }
                        if (wheel != 0 && !session.isClosed) {
                            runCatching { session.scroll(wheel) }
                        }
                    } else if (transportModeRef.get() == TvCursorTransportMode.SOFTWARE_FALLBACK && (dx != 0 || dy != 0)) {
                        val now = System.currentTimeMillis()
                        val st = trackpad.state
                        if (now - lastFallbackSentMs >= 85L && (st.x != lastFallbackX || st.y != lastFallbackY)) {
                            lastFallbackSentMs = now
                            lastFallbackX = st.x
                            lastFallbackY = st.y
                            tv?.mouseMoveFallback(st.x, st.y)
                        }
                    }
                }
                delay(16L)
            }
        }
    }

    fun stopStage() {
        if (!stageActive.compareAndSet(true, false)) return
        BluetoothHidController.removeListener(btStatusListener)
        if (listenerRegistered) {
            sensorManager?.unregisterListener(imuListener)
            listenerRegistered = false
        }
        dispatcherJob?.cancel()
        dispatcherJob = null
        connectJob?.cancel()
        connectJob = null
        val toClose = uhidSessionRef.getAndSet(null)
        if (toClose != null) {
            scope.launch(Dispatchers.IO) { runCatching { toClose.close() } }
        }
    }

    clutchToggleBtn.setOnClickListener {
        holdToMoveOnly = !holdToMoveOnly
        syncStatusUi()
    }

    recenterBtn.setOnClickListener {
        val c = trackpad.state
        trackpad.state = c.copy(x = c.screenWidth / 2, y = c.screenHeight / 2)
        accelBaselineX = null
        accelBaselineY = null
        pendingDx.set(0)
        pendingDy.set(0)
        fireHapticTick()
        runMouseActionOnIo(
            btAction = { BluetoothHidController.recenterMouseCursor(c.screenWidth, c.screenHeight) },
            uhidAction = { it.recenter(c.screenWidth, c.screenHeight) },
            fallbackAction = { tv?.mouseMoveFallback(c.screenWidth / 2, c.screenHeight / 2) }
        )
    }

    root.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
        override fun onViewAttachedToWindow(v: View) = Unit
        override fun onViewDetachedFromWindow(v: View) {
            stopStage()
        }
    })

    return InlineAirMouseStage(
        view = root,
        onSetActive = { enabled ->
            if (enabled) startStage() else stopStage()
        },
        onTeardown = { stopStage() }
    )
}

/**
 * Builds an inline Bluetooth / USB Mouse Trackpad stage embedded inside the Touchpad tab
 * so Windows PCs, Macs, Linux, iPhones/iPads, Android Phones, and Smart TVs get a true
 * laptop-style trackpad (drag pointer, tap left-click, 2-finger right-click, 2-finger scroll).
 */
internal fun BridgeActivity.createInlineMouseTrackpadStage(tv: TvConnection?): InlineAirMouseStage {
    val root = column().apply {
        visibility = View.GONE
    }
    val uhidSessionRef = AtomicReference<TvUhidMouseSession?>(null)
    val transportModeRef = AtomicReference(TvCursorTransportMode.CONNECTING)
    val pendingDx = AtomicInteger(0)
    val pendingDy = AtomicInteger(0)
    val pendingWheel = AtomicInteger(0)
    var dispatcherJob: Job? = null
    var connectJob: Job? = null
    val stageActive = AtomicBoolean(false)

    fun fireHapticTick() {
        runCatching { window.decorView.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK) }
    }

    lateinit var trackpad: VirtualTrackpadView

    fun runMouseActionOnIo(
        btAction: (() -> Boolean)? = null,
        uhidAction: (TvUhidMouseSession) -> Unit,
        fallbackAction: () -> Unit
    ) {
        if (btAction != null &&
            transportModeRef.get() == TvCursorTransportMode.BT_HID_CURSOR &&
            BluetoothHidController.isReadyForFastInput(this)
        ) {
            scope.launch(Dispatchers.IO) {
                val ok = runCatching { btAction() }.getOrDefault(false)
                if (!ok && !BluetoothHidController.isReadyForFastInput(this@createInlineMouseTrackpadStage)) {
                    val activeSession = uhidSessionRef.get()
                    if (activeSession != null && !activeSession.isClosed) {
                        transportModeRef.set(TvCursorTransportMode.UHID_USB_CURSOR)
                        runCatching { uhidAction(activeSession) }
                    } else {
                        transportModeRef.set(TvCursorTransportMode.SOFTWARE_FALLBACK)
                        withContext(Dispatchers.Main) {
                            trackpad.hardwareCursorActive = false
                            trackpad.btCursorActive = false
                            fallbackAction()
                        }
                    }
                }
            }
            return
        }
        val activeSession = uhidSessionRef.get()
        if (activeSession != null && !activeSession.isClosed) {
            scope.launch(Dispatchers.IO) {
                val ok = runCatching { uhidAction(activeSession) }.isSuccess
                if (!ok) {
                    runCatching { activeSession.close() }
                    uhidSessionRef.compareAndSet(activeSession, null)
                    transportModeRef.set(TvCursorTransportMode.SOFTWARE_FALLBACK)
                    withContext(Dispatchers.Main) {
                        trackpad.hardwareCursorActive = false
                        trackpad.btCursorActive = false
                        fallbackAction()
                    }
                }
            }
        } else {
            fallbackAction()
        }
    }

    trackpad = VirtualTrackpadView(
        activity = this,
        onCursorMoved = { _ -> },
        onPrimaryTap = { st ->
            pendingDx.set(0)
            pendingDy.set(0)
            fireHapticTick()
            runMouseActionOnIo(
                btAction = { BluetoothHidController.sendMouseClick(1, 45L) },
                uhidAction = { it.clickLeft(45L) },
                fallbackAction = { sendInput { gesture(st.x, st.y, st.x, st.y, 60L) } }
            )
        },
        onLongPressTap = { st ->
            fireHapticTick()
            runMouseActionOnIo(
                btAction = { BluetoothHidController.sendMouseClick(1, 650L) },
                uhidAction = { it.clickLeft(650L) },
                fallbackAction = { sendInput { gesture(st.x, st.y, st.x, st.y, 650L) } }
            )
        },
        onTwoFingerScroll = { startPt, endPt ->
            sendInput { gesture(startPt.first, startPt.second, endPt.first, endPt.second, 240L) }
        },
        onCursorDelta = { dx, dy ->
            pendingDx.addAndGet(dx)
            pendingDy.addAndGet(dy)
        },
        onWheelScroll = { wheelTicks ->
            pendingWheel.addAndGet(wheelTicks)
        },
        onSecondaryTap = {
            pendingDx.set(0)
            pendingDy.set(0)
            fireHapticTick()
            runMouseActionOnIo(
                btAction = { BluetoothHidController.sendMouseClick(2, 45L) },
                uhidAction = { it.clickRight(45L) },
                fallbackAction = { sendKey(4) }
            )
        }
    ).apply {
        airMouseActive = false
        sensitivity = 1.9f
        contentDescription = "Bluetooth mouse trackpad — drag to move pointer, tap to left-click, 2-finger tap to right-click, 2-finger drag to scroll"
    }
    root.addView(trackpad, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
        bottomMargin = px(6)
    })

    fun padBtn(label: String, emphasis: Boolean = false, action: () -> Unit): android.widget.Button =
        button(label, emphasis = emphasis, action = action).apply {
            textSize = 12f
            isSingleLine = true
            ellipsize = android.text.TextUtils.TruncateAt.END
            minHeight = px(42)
            minimumHeight = px(42)
            setPadding(px(6), px(5), px(6), px(5))
        }

    val btnRow = row()
    btnRow.addView(
        padBtn("Left Click", emphasis = true) {
            val st = trackpad.state
            pendingDx.set(0)
            pendingDy.set(0)
            fireHapticTick()
            runMouseActionOnIo(
                btAction = { BluetoothHidController.sendMouseClick(1, 45L) },
                uhidAction = { it.clickLeft(45L) },
                fallbackAction = { sendInput { gesture(st.x, st.y, st.x, st.y, 60L) } }
            )
        },
        LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1.15f).apply { marginEnd = px(6) }
    )
    btnRow.addView(
        padBtn("Middle") {
            pendingDx.set(0)
            pendingDy.set(0)
            fireHapticTick()
            runMouseActionOnIo(
                btAction = { BluetoothHidController.sendMouseClick(4, 45L) },
                uhidAction = { it.clickLeft(45L) },
                fallbackAction = { sendKey(23) }
            )
        },
        LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 0.85f).apply { marginEnd = px(6) }
    )
    btnRow.addView(
        padBtn("Right Click") {
            pendingDx.set(0)
            pendingDy.set(0)
            fireHapticTick()
            runMouseActionOnIo(
                btAction = { BluetoothHidController.sendMouseClick(2, 45L) },
                uhidAction = { it.clickRight(45L) },
                fallbackAction = { sendKey(4) }
            )
        },
        LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1.15f)
    )
    root.addView(btnRow, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP))

    fun syncTransportVisuals() {
        val m = transportModeRef.get()
        trackpad.btCursorActive = m == TvCursorTransportMode.BT_HID_CURSOR
        trackpad.hardwareCursorActive = m == TvCursorTransportMode.BT_HID_CURSOR || m == TvCursorTransportMode.UHID_USB_CURSOR
    }

    val btListener: (BtHidStatusSnapshot) -> Unit = {
        if (stageActive.get()) {
            val btReady = BluetoothHidController.isReadyForFastInput(this)
            if (btReady && transportModeRef.get() != TvCursorTransportMode.BT_HID_CURSOR) {
                transportModeRef.set(TvCursorTransportMode.BT_HID_CURSOR)
                scope.launch(Dispatchers.IO) { BluetoothHidController.nudgeMouseCursor() }
                runOnUiThread { if (stageActive.get()) syncTransportVisuals() }
            } else if (!btReady && transportModeRef.get() == TvCursorTransportMode.BT_HID_CURSOR) {
                val hasUhid = uhidSessionRef.get()?.isClosed == false
                transportModeRef.set(if (hasUhid) TvCursorTransportMode.UHID_USB_CURSOR else TvCursorTransportMode.SOFTWARE_FALLBACK)
                runOnUiThread { if (stageActive.get()) syncTransportVisuals() }
            }
        }
    }

    fun startStage() {
        if (!stageActive.compareAndSet(false, true)) return
        transportModeRef.set(TvCursorTransportMode.CONNECTING)
        syncTransportVisuals()
        BluetoothHidController.addListener(btListener)
        connectJob?.cancel()
        connectJob = scope.launch(Dispatchers.IO) {
            if (BluetoothHidController.isReadyForFastInput(this@createInlineMouseTrackpadStage)) {
                transportModeRef.set(TvCursorTransportMode.BT_HID_CURSOR)
                BluetoothHidController.nudgeMouseCursor()
                withContext(Dispatchers.Main) { if (stageActive.get()) syncTransportVisuals() }
                return@launch
            }
            val opened = tv?.openUhidMouseSession()
            if (!stageActive.get()) {
                runCatching { opened?.close() }
                return@launch
            }
            uhidSessionRef.set(opened)
            if (transportModeRef.get() != TvCursorTransportMode.BT_HID_CURSOR) {
                transportModeRef.set(if (opened != null) TvCursorTransportMode.UHID_USB_CURSOR else TvCursorTransportMode.SOFTWARE_FALLBACK)
            }
            withContext(Dispatchers.Main) { if (stageActive.get()) syncTransportVisuals() }
        }
        dispatcherJob?.cancel()
        dispatcherJob = scope.launch(Dispatchers.IO) {
            while (isActive && stageActive.get()) {
                val dx = pendingDx.getAndSet(0)
                val dy = pendingDy.getAndSet(0)
                val wheel = pendingWheel.getAndSet(0)
                if (transportModeRef.get() == TvCursorTransportMode.BT_HID_CURSOR &&
                    BluetoothHidController.isReadyForFastInput(this@createInlineMouseTrackpadStage)
                ) {
                    if (dx != 0 || dy != 0) BluetoothHidController.sendMouseMove(dx, dy)
                    if (wheel != 0) BluetoothHidController.sendMouseWheel(wheel)
                } else {
                    val session = uhidSessionRef.get()
                    if (session != null && !session.isClosed) {
                        if (dx != 0 || dy != 0) runCatching { session.move(dx, dy) }
                        if (wheel != 0 && !session.isClosed) runCatching { session.scroll(wheel) }
                    }
                }
                delay(16L)
            }
        }
    }

    fun stopStage() {
        if (!stageActive.compareAndSet(true, false)) return
        BluetoothHidController.removeListener(btListener)
        dispatcherJob?.cancel()
        dispatcherJob = null
        connectJob?.cancel()
        connectJob = null
        val toClose = uhidSessionRef.getAndSet(null)
        if (toClose != null) {
            scope.launch(Dispatchers.IO) { runCatching { toClose.close() } }
        }
    }

    root.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
        override fun onViewAttachedToWindow(v: View) = Unit
        override fun onViewDetachedFromWindow(v: View) { stopStage() }
    })

    return InlineAirMouseStage(
        view = root,
        onSetActive = { enabled -> if (enabled) startStage() else stopStage() },
        onTeardown = { stopStage() }
    )
}

internal fun BridgeActivity.showVirtualMouseSheet(
    initialAirMouse: Boolean = false,
    airMouseOnly: Boolean = false
) {
    val tv = connection
    if (tv == null && !BluetoothHidController.isReadyForFastInput(this)) return

    showSheet(if (airMouseOnly) "Air Mouse" else "Air Mouse & Virtual Touchpad", icon = Mark.REMOTE) { popup, frame ->
        val body = column()

        val sensorManager = getSystemService(Context.SENSOR_SERVICE) as? SensorManager
        val gyroSensor = sensorManager?.getDefaultSensor(Sensor.TYPE_GYROSCOPE)
            ?: sensorManager?.getDefaultSensor(Sensor.TYPE_GYROSCOPE_UNCALIBRATED)
        val gravitySensor = sensorManager?.getDefaultSensor(Sensor.TYPE_GRAVITY)
        val accelSensor = sensorManager?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
        val hasHardwareMotion = gyroSensor != null || accelSensor != null

        var airMouseMode = if (airMouseOnly) true else (initialAirMouse && hasHardwareMotion)
        var holdToMoveOnly = false

        // Live kernel UHID USB mouse session (renders the real system USB mouse cursor on TV)
        val uhidSessionRef = AtomicReference<TvUhidMouseSession?>(null)
        val transportModeRef = AtomicReference(TvCursorTransportMode.CONNECTING)
        val pendingDx = AtomicInteger(0)
        val pendingDy = AtomicInteger(0)
        val pendingWheel = AtomicInteger(0)
        var dispatcherJob: Job? = null
        var connectJob: Job? = null
        val sheetClosed = AtomicBoolean(false)

        // 1. Optional Mode Switcher Bar (only shown in Virtual Touchpad mode, hidden for dedicated Air Mouse)
        var touchpadTabBtn: android.widget.Button? = null
        var airMouseTabBtn: android.widget.Button? = null

        // Live TV USB Cursor & Sensor Status Banner
        val sensorStatusCard = row().apply {
            background = card(if (dark) 0xFF17112B.toInt() else 0xFFF3E8FF.toInt(), 14, outlined = false).apply {
                setStroke(px(1), purple)
            }
            setPadding(px(12), px(9), px(12), px(9))
            gravity = Gravity.CENTER_VERTICAL
        }
        val sensorDot = View(this).apply {
            background = rounded(orange, 8)
        }
        val sensorStatusText = text("Connecting TV USB Mouse Cursor…", 12, ink, bold = true)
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
        val recenterBtn = textButton("Recenter") {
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
            val mode = transportModeRef.get()
            val prefix = when {
                mode == TvCursorTransportMode.BT_HID_CURSOR && airMouseMode -> "BT Air Mouse"
                mode == TvCursorTransportMode.BT_HID_CURSOR -> "BT Cursor"
                mode == TvCursorTransportMode.UHID_USB_CURSOR && airMouseMode -> "USB Air Mouse"
                mode == TvCursorTransportMode.UHID_USB_CURSOR -> "USB Cursor"
                airMouseMode -> "Laser"
                else -> "TV Cursor"
            }
            coordBadge.text = "$prefix: ${st.x}, ${st.y} (${st.screenWidth}×${st.screenHeight})"
        }

        fun fireHapticTick() {
            runCatching {
                window.decorView.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            }
        }

        fun runMouseActionOnIo(
            btAction: (() -> Boolean)? = null,
            uhidAction: (TvUhidMouseSession) -> Unit,
            fallbackAction: () -> Unit
        ) {
            if (btAction != null &&
                transportModeRef.get() == TvCursorTransportMode.BT_HID_CURSOR &&
                BluetoothHidController.isReadyForFastInput(this)
            ) {
                scope.launch(Dispatchers.IO) {
                    val ok = runCatching { btAction() }.getOrDefault(false)
                    if (!ok && !BluetoothHidController.isReadyForFastInput(this@showVirtualMouseSheet)) {
                        val activeSession = uhidSessionRef.get()
                        if (activeSession != null && !activeSession.isClosed) {
                            transportModeRef.set(TvCursorTransportMode.UHID_USB_CURSOR)
                            runCatching { uhidAction(activeSession) }
                        } else {
                            transportModeRef.set(TvCursorTransportMode.SOFTWARE_FALLBACK)
                            withContext(Dispatchers.Main) {
                                trackpad.hardwareCursorActive = false
                                trackpad.btCursorActive = false
                                fallbackAction()
                            }
                        }
                    }
                }
                return
            }
            val activeSession = uhidSessionRef.get()
            if (activeSession != null && !activeSession.isClosed) {
                scope.launch(Dispatchers.IO) {
                    val ok = runCatching { uhidAction(activeSession) }.isSuccess
                    if (!ok) {
                        runCatching { activeSession.close() }
                        uhidSessionRef.compareAndSet(activeSession, null)
                        transportModeRef.set(TvCursorTransportMode.SOFTWARE_FALLBACK)
                        withContext(Dispatchers.Main) {
                            trackpad.hardwareCursorActive = false
                            trackpad.btCursorActive = false
                            fallbackAction()
                        }
                    }
                }
            } else {
                fallbackAction()
            }
        }

        trackpad = VirtualTrackpadView(
            activity = this,
            onCursorMoved = { st -> updateCoordLabel(st) },
            onPrimaryTap = { st ->
                pendingDx.set(0)
                pendingDy.set(0)
                fireHapticTick()
                runMouseActionOnIo(
                    btAction = { BluetoothHidController.sendMouseClick(1, 45L) },
                    uhidAction = { it.clickLeft(45L) },
                    fallbackAction = {
                        sendInput { gesture(st.x, st.y, st.x, st.y, 60L) }
                        report("Clicked at (${st.x}, ${st.y})", NoticeTone.INFO)
                    }
                )
            },
            onLongPressTap = { st ->
                fireHapticTick()
                runMouseActionOnIo(
                    btAction = { BluetoothHidController.sendMouseClick(1, 650L) },
                    uhidAction = { it.clickLeft(650L) },
                    fallbackAction = {
                        sendInput { gesture(st.x, st.y, st.x, st.y, 650L) }
                        report("Long-pressed at (${st.x}, ${st.y})", NoticeTone.INFO)
                    }
                )
            },
            onTwoFingerScroll = { startPt, endPt ->
                sendInput { gesture(startPt.first, startPt.second, endPt.first, endPt.second, 240L) }
                report("Scrolled page", NoticeTone.INFO)
            },
            onCursorDelta = { dx, dy ->
                pendingDx.addAndGet(dx)
                pendingDy.addAndGet(dy)
            },
            onWheelScroll = { wheelTicks ->
                pendingWheel.addAndGet(wheelTicks)
            },
            onSecondaryTap = {
                pendingDx.set(0)
                pendingDy.set(0)
                fireHapticTick()
                runMouseActionOnIo(
                    btAction = { BluetoothHidController.sendMouseClick(2, 45L) },
                    uhidAction = { it.clickRight(45L) },
                    fallbackAction = { sendKey(4) }
                )
            }
        )

        // IMU Sensor Listener (3D Gravity-Compensated Gyroscope primary, Accelerometer tilt fallback)
        var lastGyroTimestampNs = 0L
        var gravX = 0f
        var gravY = 5.4f
        var gravZ = 8.2f
        var accelBaselineX: Float? = null
        var accelBaselineY: Float? = null
        var listenerRegistered = false

        val imuListener = object : SensorEventListener {
            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

            override fun onSensorChanged(event: SensorEvent) {
                when (event.sensor.type) {
                    Sensor.TYPE_GRAVITY -> {
                        gravX = event.values[0]
                        gravY = event.values[1]
                        gravZ = event.values[2]
                        return
                    }
                    Sensor.TYPE_ACCELEROMETER -> {
                        if (gyroSensor != null) {
                            // Low-pass filter gravity direction when gyro is active & TYPE_GRAVITY is absent
                            if (gravitySensor == null) {
                                val alpha = 0.85f
                                gravX = alpha * gravX + (1f - alpha) * event.values[0]
                                gravY = alpha * gravY + (1f - alpha) * event.values[1]
                                gravZ = alpha * gravZ + (1f - alpha) * event.values[2]
                            }
                            return
                        }
                        if (!airMouseMode) return
                        if (holdToMoveOnly && !trackpad.airMouseClutched) return
                        val ax = event.values[0]
                        val ay = event.values[1]
                        if (accelBaselineX == null || accelBaselineY == null) {
                            accelBaselineX = ax
                            accelBaselineY = ay
                            return
                        }
                        val relX = -(ax - (accelBaselineX ?: 0f))
                        val relY = (ay - (accelBaselineY ?: 0f))
                        val dx = if (abs(relX) < 0.42f) 0f else relX * 2.4f
                        val dy = if (abs(relY) < 0.42f) 0f else relY * 2.4f
                        if (dx != 0f || dy != 0f) {
                            trackpad.applySubpixelMove(dx, dy)
                        }
                    }
                    Sensor.TYPE_GYROSCOPE, Sensor.TYPE_GYROSCOPE_UNCALIBRATED -> {
                        if (!airMouseMode) return
                        if (holdToMoveOnly && !trackpad.airMouseClutched) {
                            lastGyroTimestampNs = event.timestamp
                            return
                        }
                        val prevNs = lastGyroTimestampNs
                        lastGyroTimestampNs = event.timestamp
                        if (prevNs == 0L) return
                        val dtSec = (event.timestamp - prevNs) * 1e-9f
                        val wx = event.values[0]
                        val wy = event.values[1]
                        val wz = event.values[2]
                        val worldYaw = computeGravityCompensatedYaw(wx, wy, wz, gravX, gravY, gravZ)
                        val (dx, dy) = computeGyroAirMouseDelta(
                            omegaPitchRadPerSec = wx,
                            omegaYawRadPerSec = worldYaw,
                            dtSeconds = dtSec,
                            screenWidth = trackpad.state.screenWidth,
                            screenHeight = trackpad.state.screenHeight
                        )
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
                if (gyroSensor != null) {
                    sensorManager.registerListener(imuListener, gyroSensor, SensorManager.SENSOR_DELAY_GAME)
                    val orientHelper = gravitySensor ?: accelSensor
                    if (orientHelper != null) {
                        sensorManager.registerListener(imuListener, orientHelper, SensorManager.SENSOR_DELAY_UI)
                    }
                    listenerRegistered = true
                } else if (accelSensor != null) {
                    sensorManager.registerListener(imuListener, accelSensor, SensorManager.SENSOR_DELAY_GAME)
                    listenerRegistered = true
                }
            } else if (!airMouseMode && listenerRegistered) {
                sensorManager.unregisterListener(imuListener)
                listenerRegistered = false
            }
        }

        fun syncModeUi() {
            val currentTransport = transportModeRef.get()
            val isBtCursor = currentTransport == TvCursorTransportMode.BT_HID_CURSOR
            val hardwareCursor = isBtCursor || currentTransport == TvCursorTransportMode.UHID_USB_CURSOR
            trackpad.airMouseActive = airMouseMode
            trackpad.hardwareCursorActive = hardwareCursor
            trackpad.btCursorActive = isBtCursor
            touchpadTabBtn?.background = if (!airMouseMode) card(accentPill, 10, outlined = false) else null
            touchpadTabBtn?.setTextColor(if (!airMouseMode) Color.WHITE else dim)
            airMouseTabBtn?.background = if (airMouseMode) card(purple, 10, outlined = false) else null
            airMouseTabBtn?.setTextColor(if (airMouseMode) Color.WHITE else dim)

            sensorStatusCard.visibility = View.VISIBLE
            val statusBorderColor = when {
                hardwareCursor -> green
                airMouseMode -> purple
                else -> accent
            }
            val statusBgColor = when {
                hardwareCursor -> greenBg
                airMouseMode -> if (dark) 0xFF17112B.toInt() else 0xFFF3E8FF.toInt()
                else -> tint
            }
            sensorStatusCard.background = card(statusBgColor, 14, outlined = false).apply {
                setStroke(px(1), statusBorderColor)
            }
            sensorDot.background = rounded(
                when (currentTransport) {
                    TvCursorTransportMode.BT_HID_CURSOR,
                    TvCursorTransportMode.UHID_USB_CURSOR -> green
                    TvCursorTransportMode.CONNECTING -> orange
                    TvCursorTransportMode.SOFTWARE_FALLBACK -> if (hasHardwareMotion || !airMouseMode) orange else rose
                },
                8
            )
            clutchToggleBtn.visibility = if (airMouseMode) View.VISIBLE else View.GONE
            clutchToggleBtn.text = if (holdToMoveOnly) "Hold Pad" else "Always On"
            clutchToggleBtn.background = card(if (holdToMoveOnly) accentStrong else purple, 9, outlined = false)
            sensorStatusText.text = when (currentTransport) {
                TvCursorTransportMode.CONNECTING ->
                    "Attaching Hardware Mouse Cursor on TV…"
                TvCursorTransportMode.BT_HID_CURSOR -> when {
                    !airMouseMode -> "BT HID Mouse Cursor Active · ~10ms · Drag pad to steer"
                    holdToMoveOnly -> "BT HID Cursor Active · Hold pad & move phone to steer"
                    gyroSensor != null -> "BT HID Cursor Active · Move phone in air to steer"
                    else -> "BT HID Cursor Active · Tilt phone to steer pointer"
                }
                TvCursorTransportMode.UHID_USB_CURSOR -> when {
                    !airMouseMode -> "TV USB Mouse Cursor Active · Drag pad to steer pointer"
                    holdToMoveOnly -> "TV USB Cursor Active · Hold pad & move phone to steer"
                    gyroSensor != null -> "TV USB Cursor Active · Move phone in air to steer"
                    else -> "TV USB Cursor Active · Tilt phone to steer pointer"
                }
                TvCursorTransportMode.SOFTWARE_FALLBACK -> when {
                    airMouseMode && !hasHardwareMotion -> "No Gyroscope/Accelerometer found on this phone"
                    airMouseMode -> "Touch Fallback · Pair BT Dual Mode for a native TV cursor"
                    else -> "Touchpad Fallback · Pair BT Dual Mode for a native TV cursor"
                }
            }
            updateCoordLabel(trackpad.state)
            updateSensorRegistration()
        }

        val btStatusListener: (BtHidStatusSnapshot) -> Unit = {
            if (!sheetClosed.get()) {
                val btReady = BluetoothHidController.isReadyForFastInput(this)
                if (btReady && transportModeRef.get() != TvCursorTransportMode.BT_HID_CURSOR) {
                    transportModeRef.set(TvCursorTransportMode.BT_HID_CURSOR)
                    scope.launch(Dispatchers.IO) { BluetoothHidController.nudgeMouseCursor() }
                    runOnUiThread { if (!sheetClosed.get()) syncModeUi() }
                } else if (!btReady && transportModeRef.get() == TvCursorTransportMode.BT_HID_CURSOR) {
                    val hasUhid = uhidSessionRef.get()?.isClosed == false
                    transportModeRef.set(
                        if (hasUhid) TvCursorTransportMode.UHID_USB_CURSOR
                        else TvCursorTransportMode.SOFTWARE_FALLBACK
                    )
                    runOnUiThread { if (!sheetClosed.get()) syncModeUi() }
                }
            }
        }

        fun startHardwareCursorAndLoop() {
            BluetoothHidController.addListener(btStatusListener)
            if (connectJob == null) {
                connectJob = scope.launch(Dispatchers.IO) {
                    if (BluetoothHidController.isReadyForFastInput(this@showVirtualMouseSheet)) {
                        transportModeRef.set(TvCursorTransportMode.BT_HID_CURSOR)
                        BluetoothHidController.nudgeMouseCursor()
                        withContext(Dispatchers.Main) {
                            if (!sheetClosed.get()) syncModeUi()
                        }
                        return@launch
                    }
                    val opened = tv?.openUhidMouseSession()
                    if (sheetClosed.get()) {
                        runCatching { opened?.close() }
                        return@launch
                    }
                    uhidSessionRef.set(opened)
                    if (transportModeRef.get() != TvCursorTransportMode.BT_HID_CURSOR) {
                        transportModeRef.set(
                            if (opened != null) TvCursorTransportMode.UHID_USB_CURSOR
                            else TvCursorTransportMode.SOFTWARE_FALLBACK
                        )
                    }
                    withContext(Dispatchers.Main) {
                        if (!sheetClosed.get()) syncModeUi()
                    }
                }
            }
            if (dispatcherJob == null) {
                dispatcherJob = scope.launch(Dispatchers.IO) {
                    var lastFallbackSentMs = 0L
                    var lastFallbackX = -1
                    var lastFallbackY = -1
                    while (isActive && !sheetClosed.get()) {
                        val dx = pendingDx.getAndSet(0)
                        val dy = pendingDy.getAndSet(0)
                        val wheel = pendingWheel.getAndSet(0)
                        if (transportModeRef.get() == TvCursorTransportMode.BT_HID_CURSOR &&
                            BluetoothHidController.isReadyForFastInput(this@showVirtualMouseSheet)
                        ) {
                            if (dx != 0 || dy != 0) {
                                BluetoothHidController.sendMouseMove(dx, dy)
                            }
                            if (wheel != 0) {
                                BluetoothHidController.sendMouseWheel(wheel)
                            }
                        } else {
                            val session = uhidSessionRef.get()
                            if (session != null && !session.isClosed) {
                                if (dx != 0 || dy != 0) {
                                    val ok = runCatching { session.move(dx, dy) }.isSuccess
                                    if (!ok) {
                                        runCatching { session.close() }
                                        uhidSessionRef.compareAndSet(session, null)
                                        transportModeRef.set(TvCursorTransportMode.SOFTWARE_FALLBACK)
                                        withContext(Dispatchers.Main) {
                                            if (!sheetClosed.get()) syncModeUi()
                                        }
                                    }
                                }
                                if (wheel != 0 && !session.isClosed) {
                                    runCatching { session.scroll(wheel) }
                                }
                            } else if (transportModeRef.get() == TvCursorTransportMode.SOFTWARE_FALLBACK && (dx != 0 || dy != 0)) {
                                val now = System.currentTimeMillis()
                                val st = trackpad.state
                                if (now - lastFallbackSentMs >= 85L && (st.x != lastFallbackX || st.y != lastFallbackY)) {
                                    lastFallbackSentMs = now
                                    lastFallbackX = st.x
                                    lastFallbackY = st.y
                                    tv?.mouseMoveFallback(st.x, st.y)
                                }
                            }
                        }
                        delay(16L) // ~60 Hz native HID cadence
                    }
                }
            }
        }

        fun tearDownHardwareCursor() {
            if (!sheetClosed.compareAndSet(false, true)) return
            BluetoothHidController.removeListener(btStatusListener)
            if (listenerRegistered) {
                sensorManager?.unregisterListener(imuListener)
                listenerRegistered = false
            }
            dispatcherJob?.cancel()
            dispatcherJob = null
            connectJob?.cancel()
            connectJob = null
            val toClose = uhidSessionRef.getAndSet(null)
            if (toClose != null) {
                scope.launch(Dispatchers.IO) {
                    runCatching { toClose.close() }
                }
            }
        }

        if (!airMouseOnly) {
            val modeSwitchRow = row().apply {
                setPadding(px(4), px(4), px(4), px(4))
                background = card(field, 14, outlined = true)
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
        }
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
            pendingDx.set(0)
            pendingDy.set(0)
            fireHapticTick()
            updateCoordLabel(trackpad.state)
            runMouseActionOnIo(
                btAction = { BluetoothHidController.recenterMouseCursor(c.screenWidth, c.screenHeight) },
                uhidAction = { it.recenter(c.screenWidth, c.screenHeight) },
                fallbackAction = { tv?.mouseMoveFallback(c.screenWidth / 2, c.screenHeight / 2) }
            )
        }

        body.addView(topRow, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
            bottomMargin = px(6)
        })

        // Sensitivity selector strip
        val sensRow = row().apply {
            setPadding(px(4), px(4), px(4), px(4))
            background = card(field, 14, outlined = true)
        }
        val presets = listOf("1.0× Fine" to 1.0f, "2.0× Normal" to 1.9f, "3.2× Fast" to 3.0f)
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
        trackpad.sensitivity = presets[1].second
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

        // Primary Mouse Click, OK / Enter & Back Bar
        val clickHost = column()
        adaptiveGrid(
            parent = clickHost,
            views = listOf(
                mouseActionButton("Left Click", emphasis = true) {
                    val st = trackpad.state
                    fireHapticTick()
                    runMouseActionOnIo(
                        btAction = { BluetoothHidController.sendMouseClick(1, 45L) },
                        uhidAction = { it.clickLeft(45L) },
                        fallbackAction = { sendInput { gesture(st.x, st.y, st.x, st.y, 60L) } }
                    )
                },
                mouseActionButton("OK / Enter", emphasis = true) {
                    fireHapticTick()
                    sendKey(66) // KEYCODE_ENTER (confirms searches & dialogs)
                }.apply {
                    contentDescription = "OK / Enter on TV"
                },
                mouseActionButton("Right / Back") {
                    fireHapticTick()
                    runMouseActionOnIo(
                        btAction = { BluetoothHidController.sendMouseClick(2, 45L) },
                        uhidAction = { it.clickRight(45L) },
                        fallbackAction = { sendKey(4) }
                    )
                }
            ),
            compactCols = 2,
            wideCols = 3,
            gapDp = 6,
            rowGapDp = 6,
            compactThresholdDp = 340
        )
        body.addView(clickHost, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
            bottomMargin = px(6)
        })

        // Dedicated Page Scroll, Long Press & Tab Strip for Sideloaded Apps & Browsers
        val scrollHost = column()
        adaptiveGrid(
            parent = scrollHost,
            views = listOf(
                mouseActionButton("Up ▲") {
                    val st = trackpad.state
                    runMouseActionOnIo(
                        btAction = { BluetoothHidController.sendMouseWheel(4) },
                        uhidAction = { it.scroll(4) },
                        fallbackAction = {
                            val (a, b) = buildTwoFingerScrollSwipe(st, scrollDyPx = 180f)
                            sendInput { gesture(a.first, a.second, b.first, b.second, 240L) }
                        }
                    )
                }.apply { contentDescription = "Scroll Up on TV" },
                mouseActionButton("Down ▼") {
                    val st = trackpad.state
                    runMouseActionOnIo(
                        btAction = { BluetoothHidController.sendMouseWheel(-4) },
                        uhidAction = { it.scroll(-4) },
                        fallbackAction = {
                            val (a, b) = buildTwoFingerScrollSwipe(st, scrollDyPx = -180f)
                            sendInput { gesture(a.first, a.second, b.first, b.second, 240L) }
                        }
                    )
                }.apply { contentDescription = "Scroll Down on TV" },
                mouseActionButton("Hold") {
                    val st = trackpad.state
                    fireHapticTick()
                    runMouseActionOnIo(
                        btAction = { BluetoothHidController.sendMouseClick(1, 650L) },
                        uhidAction = { it.clickLeft(650L) },
                        fallbackAction = { sendInput { gesture(st.x, st.y, st.x, st.y, 650L) } }
                    )
                }.apply { contentDescription = "Long Press on TV" },
                mouseActionButton("Tab") {
                    sendKey(61) // KEYCODE_TAB
                }.apply { contentDescription = "Browser Tab on TV" }
            ),
            compactCols = 2,
            wideCols = 4,
            gapDp = 6,
            rowGapDp = 6,
            compactThresholdDp = 340
        )
        body.addView(scrollHost, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
            bottomMargin = px(4)
        })

        trackpad.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) {
                updateSensorRegistration()
                startHardwareCursorAndLoop()
            }
            override fun onViewDetachedFromWindow(v: View) {
                tearDownHardwareCursor()
            }
        })
        popup.setOnDismissListener {
            tearDownHardwareCursor()
        }

        syncModeUi()
        attachSheetBody(frame, body)
        frame.addView(button("Close") { popup.dismiss() }, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
            topMargin = px(6)
        })

        // Read actual TV resolution in background when connected over Wi-Fi ADB
        if (tv != null) {
            tvTask({
                val raw = command("wm size 2>/dev/null || true").text
                parseWmDisplayResolution(raw)
            }) { (w, h) ->
                trackpad.state = VirtualCursorState(x = w / 2, y = h / 2, screenWidth = w, screenHeight = h)
                updateCoordLabel(trackpad.state)
            }
        }
    }
}
