package dev.a4tvbridge.independent

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.view.Gravity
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
        contentDescription = "Virtual mouse trackpad and two-finger scroll surface"
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val availW = MeasureSpec.getSize(widthMeasureSpec).coerceAtLeast(activity.px(220))
        val targetH = (availW * 9f / 16f).roundToInt().coerceIn(activity.px(150), activity.px(260))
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

        paint.style = Paint.Style.STROKE
        paint.strokeWidth = activity.px(1).toFloat()
        paint.color = activity.accent
        canvas.drawRoundRect(1f, 1f, w - 1f, h - 1f, r, r, paint)

        // Subtle rule-of-thirds grid representing the 16:9 TV viewport
        paint.color = if (activity.dark) 0x2238BDF8 else 0x220284C7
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
        paint.color = if (activity.dark) 0x3338BDF8 else 0x330284C7
        canvas.drawCircle(cx, cy, activity.px(20).toFloat(), paint)

        // Crosshair lines
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = activity.px(2).toFloat()
        paint.color = activity.accentBright
        val arm = activity.px(12).toFloat()
        canvas.drawLine(cx - arm, cy, cx + arm, cy, paint)
        canvas.drawLine(cx, cy - arm, cx, cy + arm, paint)
        canvas.drawCircle(cx, cy, activity.px(7).toFloat(), paint)

        // Center dot
        paint.style = Paint.Style.FILL
        paint.color = Color.WHITE
        canvas.drawCircle(cx, cy, activity.px(3).toFloat(), paint)

        // Corner hint caption
        paint.color = activity.muted
        paint.textSize = activity.px(11).toFloat()
        paint.typeface = Typeface.DEFAULT_BOLD
        paint.textAlign = Paint.Align.LEFT
        canvas.drawText(
            "1-Finger Drag: Move Cursor · Tap: Click · 2-Finger Swipe: Scroll",
            activity.px(12).toFloat(),
            h - activity.px(10).toFloat(),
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
            }
        }
        return true
    }
}

internal fun BridgeActivity.showVirtualMouseSheet() {
    val tv = connection ?: return
    showSheet("Touchpad · Virtual Mouse & Scroll") { popup, frame ->
        val body = column()

        val coordBadge = text("TV Cursor: 960, 540 (1920×1080)", 12, accent, bold = true).apply {
            typeface = monoTypeface
            background = card(tint, 10, outlined = false)
            setPadding(px(10), px(5), px(10), px(5))
        }
        val topRow = row().apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(coordBadge, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f))
            addView(textButton("Center") {
                // resets cursor to screen center
            }.apply {
                textSize = 12f
                minHeight = px(38)
                minimumHeight = px(38)
            })
        }

        lateinit var trackpad: VirtualTrackpadView
        fun updateCoordLabel(st: VirtualCursorState) {
            coordBadge.text = "TV Cursor: ${st.x}, ${st.y} (${st.screenWidth}×${st.screenHeight})"
        }

        trackpad = VirtualTrackpadView(
            activity = this,
            onCursorMoved = { st -> updateCoordLabel(st) },
            onPrimaryTap = { st ->
                sendInput { gesture(st.x, st.y, st.x, st.y, 60L) }
                report("Clicked TV at (${st.x}, ${st.y})", NoticeTone.INFO)
            },
            onLongPressTap = { st ->
                sendInput { gesture(st.x, st.y, st.x, st.y, 650L) }
                report("Long-pressed TV at (${st.x}, ${st.y})", NoticeTone.INFO)
            },
            onTwoFingerScroll = { startPt, endPt ->
                sendInput { gesture(startPt.first, startPt.second, endPt.first, endPt.second, 240L) }
                report("Scrolled TV page", NoticeTone.INFO)
            }
        )

        (topRow.getChildAt(1) as android.widget.Button).setOnClickListener {
            val c = trackpad.state
            trackpad.state = c.copy(x = c.screenWidth / 2, y = c.screenHeight / 2)
            updateCoordLabel(trackpad.state)
        }

        body.addView(topRow, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
            bottomMargin = px(8)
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
                minHeight = px(36)
                minimumHeight = px(36)
            }
            sensButtons.add(btn)
            sensRow.addView(btn, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f))
        }
        syncSens(1)
        body.addView(sensRow, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
            bottomMargin = px(10)
        })

        // Interactive Trackpad Canvas (16:9 measured via VirtualTrackpadView.onMeasure)
        body.addView(trackpad, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
            bottomMargin = px(10)
        })

        // Primary Mouse Click & Scroll Bar
        val clickHost = column()
        adaptiveGrid(
            parent = clickHost,
            views = listOf(
                button("Left Click", emphasis = true) {
                    val st = trackpad.state
                    sendInput { gesture(st.x, st.y, st.x, st.y, 60L) }
                },
                button("Long Press") {
                    val st = trackpad.state
                    sendInput { gesture(st.x, st.y, st.x, st.y, 650L) }
                },
                button("Right / Back") {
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
            bottomMargin = px(8)
        })

        // Dedicated Page Scroll Strip for Sideloaded Apps & Browsers
        val scrollHost = column()
        adaptiveGrid(
            parent = scrollHost,
            views = listOf(
                button("Scroll Up ▲") {
                    val st = trackpad.state
                    val (a, b) = buildTwoFingerScrollSwipe(st, scrollDyPx = 180f)
                    sendInput { gesture(a.first, a.second, b.first, b.second, 240L) }
                },
                button("Scroll Down ▼") {
                    val st = trackpad.state
                    val (a, b) = buildTwoFingerScrollSwipe(st, scrollDyPx = -180f)
                    sendInput { gesture(a.first, a.second, b.first, b.second, 240L) }
                },
                button("Browser Tab") {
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
            bottomMargin = px(6)
        })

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
