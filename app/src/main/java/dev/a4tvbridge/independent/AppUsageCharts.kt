package dev.a4tvbridge.independent

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.view.MotionEvent
import android.view.View
import java.util.Locale
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

internal data class UsageChartDatum(
    val key: String,
    val label: String,
    val value: Long,
    val formattedValue: String,
    val color: Int,
    val entry: AppUsageEntry? = null
)

internal fun BridgeActivity.usagePalette(): List<Int> = if (dark) {
    listOf(
        0xFF38BDF8.toInt(), // Sky
        0xFFA78BFA.toInt(), // Violet
        0xFF34D399.toInt(), // Emerald
        0xFFFBBF24.toInt(), // Amber
        0xFFFB7185.toInt(), // Rose
        0xFF22D3EE.toInt(), // Cyan
        0xFF818CF8.toInt(), // Indigo
        0xFFA3E635.toInt()  // Lime
    )
} else {
    listOf(
        0xFF0284C7.toInt(), // Sky
        0xFF7C3AED.toInt(), // Violet
        0xFF059669.toInt(), // Emerald
        0xFFD97706.toInt(), // Amber
        0xFFE11D48.toInt(), // Rose
        0xFF0891B2.toInt(), // Cyan
        0xFF4F46E5.toInt(), // Indigo
        0xFF65A30D.toInt()  // Lime
    )
}

internal fun niceAxisUpperBound(rawMax: Double): Double {
    if (rawMax <= 0.0) return 1.0
    val exp = kotlin.math.floor(log10(rawMax))
    val base = 10.0.pow(exp)
    val frac = rawMax / base
    val niceFrac = when {
        frac <= 1.0 -> 1.0
        frac <= 1.5 -> 1.5
        frac <= 2.0 -> 2.0
        frac <= 3.0 -> 3.0
        frac <= 4.0 -> 4.0
        frac <= 5.0 -> 5.0
        frac <= 6.0 -> 6.0
        frac <= 8.0 -> 8.0
        else -> 10.0
    }
    return niceFrac * base
}

/**
 * D3-inspired interactive Donut / Arc share visualization with angular padding,
 * active-slice radial pop-out, center KPI callout, and polar hit-testing.
 */
internal class UsageDonutChartView(private val activity: BridgeActivity) : View(activity) {
    private var slices: List<UsageChartDatum> = emptyList()
    private var selectedKey: String? = null
    private var totalTitle: String = "Total"
    private var totalFormatted: String = "0m"
    private var totalValue: Long = 0L

    var onSliceSelected: ((String?) -> Unit)? = null

    private val arcPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val centerTitlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
    }
    private val centerValuePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
    }
    private val centerSubPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = activity.monoTypeface
    }
    private val arcRect = RectF()
    private val sliceAngles = mutableListOf<Triple<String, Float, Float>>() // key, startDeg, sweepDeg

    fun setData(
        items: List<UsageChartDatum>,
        selected: String?,
        centerLabel: String,
        centerFormatted: String,
        totalRaw: Long
    ) {
        slices = items
        selectedKey = selected
        totalTitle = centerLabel
        totalFormatted = centerFormatted
        totalValue = totalRaw
        invalidate()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val availW = MeasureSpec.getSize(widthMeasureSpec).coerceAtLeast(activity.px(160))
        val screenHDp = activity.resources.configuration.screenHeightDp
        val maxH = (activity.px(screenHDp) * 0.32f).roundToInt().coerceIn(activity.px(150), activity.px(220))
        val targetH = (availW * 0.52f).roundToInt().coerceIn(activity.px(150), maxH)
        val h = if (MeasureSpec.getMode(heightMeasureSpec) == MeasureSpec.EXACTLY) {
            MeasureSpec.getSize(heightMeasureSpec)
        } else {
            resolveSize(targetH, heightMeasureSpec)
        }
        setMeasuredDimension(resolveSize(availW, widthMeasureSpec), h)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        val cx = w / 2f
        val cy = h / 2f
        val strokeW = activity.px(24).toFloat()
        val popOut = activity.px(5).toFloat()
        val radius = (minOf(w, h) / 2f - strokeW / 2f - popOut - activity.px(4)).coerceAtLeast(activity.px(32).toFloat())

        trackPaint.color = activity.edge
        trackPaint.alpha = if (activity.dark) 110 else 85
        trackPaint.strokeWidth = strokeW
        canvas.drawCircle(cx, cy, radius, trackPaint)

        sliceAngles.clear()
        val sum = slices.sumOf { it.value }.coerceAtLeast(1L)
        val padDeg = if (slices.size > 1) 2.2f else 0f
        var cursor = -90f

        for (slice in slices) {
            val rawSweep = (slice.value.toDouble() / sum.toDouble() * 360.0).toFloat()
            if (rawSweep < 0.8f) continue
            val sweep = (rawSweep - padDeg).coerceAtLeast(1.2f)
            val isSelected = selectedKey != null && selectedKey == slice.key
            val isDimmed = selectedKey != null && !isSelected

            val r = if (isSelected) radius + popOut * 0.55f else radius
            arcRect.set(cx - r, cy - r, cx + r, cy + r)
            arcPaint.color = slice.color
            arcPaint.alpha = if (isDimmed) 95 else 255
            arcPaint.strokeWidth = if (isSelected) strokeW + popOut else strokeW
            arcPaint.strokeCap = Paint.Cap.BUTT
            canvas.drawArc(arcRect, cursor + padDeg / 2f, sweep, false, arcPaint)
            sliceAngles += Triple(slice.key, cursor, rawSweep)
            cursor += rawSweep
        }

        val active = slices.firstOrNull { it.key == selectedKey }
        val innerMaxWidth = (radius * 1.32f).coerceAtLeast(activity.px(80).toFloat())

        centerTitlePaint.color = activity.muted
        centerTitlePaint.textSize = activity.px(11).toFloat()
        centerValuePaint.color = active?.color ?: activity.ink
        centerValuePaint.textSize = activity.px(21).toFloat()
        centerSubPaint.color = activity.dim
        centerSubPaint.textSize = activity.px(11).toFloat()

        val topText = truncateToWidth(active?.label ?: totalTitle, centerTitlePaint, innerMaxWidth)
        val midText = active?.formattedValue ?: totalFormatted
        val botText = if (active != null) {
            "${formatUsageShare(active.value, totalValue)} of total"
        } else {
            "${slices.size} ${if (slices.size == 1) "app" else "apps"}"
        }

        canvas.drawText(topText, cx, cy - activity.px(16), centerTitlePaint)
        canvas.drawText(midText, cx, cy + activity.px(8), centerValuePaint)
        canvas.drawText(botText, cx, cy + activity.px(25), centerSubPaint)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.action == MotionEvent.ACTION_UP) {
            val cx = width / 2f
            val cy = height / 2f
            val dx = event.x - cx
            val dy = event.y - cy
            val dist = hypot(dx.toDouble(), dy.toDouble()).toFloat()
            val strokeW = activity.px(26).toFloat()
            val radius = (minOf(width, height) / 2f - strokeW / 2f - activity.px(9))
            val innerR = (radius - strokeW * 0.7f).coerceAtLeast(0f)
            val outerR = radius + strokeW * 0.85f

            if (dist < innerR) {
                if (selectedKey != null) {
                    performClick()
                    onSliceSelected?.invoke(null)
                }
                return true
            }
            if (dist in innerR..outerR) {
                var angleDeg = (atan2(dy.toDouble(), dx.toDouble()) * 180.0 / PI).toFloat()
                if (angleDeg < -90f) angleDeg += 360f
                val hit = sliceAngles.firstOrNull { (_, start, sweep) ->
                    angleDeg >= start && angleDeg <= start + sweep
                }
                if (hit != null) {
                    performClick()
                    val next = if (selectedKey == hit.first) null else hit.first
                    onSliceSelected?.invoke(next)
                    return true
                }
            }
        }
        return event.action == MotionEvent.ACTION_DOWN || super.onTouchEvent(event)
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }
}

/**
 * D3-inspired Horizontal Ranked Bar Chart with linear nice-scale vertical gridlines,
 * monospace axis ticks, rounded bars, inline value annotations, and tap selection.
 */
internal class UsageRankedBarChartView(private val activity: BridgeActivity) : View(activity) {
    private var bars: List<UsageChartDatum> = emptyList()
    private var selectedKey: String? = null
    private var tickFormatter: (Double) -> String = { it.toInt().toString() }

    var onBarSelected: ((String?) -> Unit)? = null

    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = activity.px(1).toFloat().coerceAtLeast(1f)
        pathEffect = DashPathEffect(floatArrayOf(6f, 6f), 0f)
    }
    private val axisPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = activity.px(1).toFloat().coerceAtLeast(1f)
    }
    private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val highlightStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = activity.px(2).toFloat()
    }
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = activity.px(12).toFloat()
        typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
    }
    private val valuePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = activity.px(11).toFloat()
        textAlign = Paint.Align.RIGHT
        typeface = activity.monoTypeface
    }
    private val tickPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = activity.px(10).toFloat()
        textAlign = Paint.Align.CENTER
        typeface = activity.monoTypeface
    }
    private val rowBounds = mutableListOf<Pair<String, RectF>>()
    private val barRect = RectF()

    private val rowPitchPx get() = activity.px(44)
    private val topPadPx get() = activity.px(6)
    private val axisFooterPx get() = activity.px(24)

    fun setData(
        items: List<UsageChartDatum>,
        selected: String?,
        formatTick: (Double) -> String
    ) {
        bars = items.take(8)
        selectedKey = selected
        tickFormatter = formatTick
        requestLayout()
        invalidate()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val count = bars.size.coerceAtLeast(1)
        val desiredH = topPadPx + count * rowPitchPx + axisFooterPx
        val widthSize = MeasureSpec.getSize(widthMeasureSpec)
        setMeasuredDimension(widthSize, resolveSize(desiredH, heightMeasureSpec))
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (bars.isEmpty() || width <= 0) return

        val padL = activity.px(4).toFloat()
        val padR = activity.px(4).toFloat()
        val chartLeft = padL
        val chartRight = (width - padR).coerceAtLeast(chartLeft + 10f)
        val chartWidth = (chartRight - chartLeft).coerceAtLeast(1f)
        val chartTop = topPadPx.toFloat()
        val chartBottom = (height - axisFooterPx).toFloat()

        val rawMax = bars.maxOfOrNull { it.value }?.toDouble()?.coerceAtLeast(1.0) ?: 1.0
        val axisMax = niceAxisUpperBound(rawMax)

        // Vertical D3-style dashed gridlines + bottom ticks
        gridPaint.color = activity.edge
        gridPaint.alpha = if (activity.dark) 125 else 150
        axisPaint.color = activity.edge
        tickPaint.color = activity.dim

        val ticks = 4
        for (i in 0..ticks) {
            val frac = i.toFloat() / ticks.toFloat()
            val x = chartLeft + chartWidth * frac
            canvas.drawLine(x, chartTop, x, chartBottom, if (i == 0) axisPaint else gridPaint)
            val tickVal = axisMax * frac
            tickPaint.textAlign = when (i) {
                0 -> Paint.Align.LEFT
                ticks -> Paint.Align.RIGHT
                else -> Paint.Align.CENTER
            }
            canvas.drawText(tickFormatter(tickVal), x, height - activity.px(5).toFloat(), tickPaint)
        }
        canvas.drawLine(chartLeft, chartBottom, chartRight, chartBottom, axisPaint)

        rowBounds.clear()
        val barH = activity.px(11).toFloat()
        val cornerR = activity.px(5).toFloat()
        val trackColor = if (activity.dark) 0x22FFFFFF else 0x120F172A

        bars.forEachIndexed { idx, item ->
            val rowTop = chartTop + idx * rowPitchPx
            val isSelected = selectedKey != null && selectedKey == item.key
            val isDimmed = selectedKey != null && !isSelected

            labelPaint.color = if (isSelected) item.color else activity.ink
            labelPaint.alpha = if (isDimmed) 130 else 255
            valuePaint.color = if (isSelected) item.color else activity.muted
            valuePaint.alpha = if (isDimmed) 130 else 255

            val valueTextWidth = valuePaint.measureText(item.formattedValue)
            val labelMaxW = (chartWidth - valueTextWidth - activity.px(12)).coerceAtLeast(activity.px(48).toFloat())
            val title = truncateToWidth(item.label, labelPaint, labelMaxW)
            val textBaseline = rowTop + activity.px(15)
            canvas.drawText(title, chartLeft, textBaseline, labelPaint)
            canvas.drawText(item.formattedValue, chartRight, textBaseline, valuePaint)

            val barTop = rowTop + activity.px(22)
            val barBot = barTop + barH
            trackPaint.color = trackColor
            barRect.set(chartLeft, barTop, chartRight, barBot)
            canvas.drawRoundRect(barRect, cornerR, cornerR, trackPaint)

            val ratio = (item.value.toDouble() / axisMax).toFloat().coerceIn(0.02f, 1f)
            val fillRight = (chartLeft + chartWidth * ratio).coerceAtLeast(chartLeft + activity.px(8))
            barPaint.color = item.color
            barPaint.alpha = if (isDimmed) 95 else 255
            barRect.set(chartLeft, barTop, fillRight, barBot)
            canvas.drawRoundRect(barRect, cornerR, cornerR, barPaint)

            if (isSelected) {
                highlightStrokePaint.color = item.color
                barRect.set(chartLeft - activity.px(1), barTop - activity.px(1), fillRight + activity.px(1), barBot + activity.px(1))
                canvas.drawRoundRect(barRect, cornerR, cornerR, highlightStrokePaint)
            }

            rowBounds += item.key to RectF(chartLeft, rowTop, chartRight, rowTop + rowPitchPx)
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.action == MotionEvent.ACTION_UP) {
            val hit = rowBounds.firstOrNull { (_, rect) -> rect.contains(event.x, event.y) }
            if (hit != null) {
                performClick()
                val next = if (selectedKey == hit.first) null else hit.first
                onBarSelected?.invoke(next)
                return true
            }
        }
        return event.action == MotionEvent.ACTION_DOWN || super.onTouchEvent(event)
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }
}

/**
 * D3-inspired 2D Engagement Scatter / Bubble Plot:
 * X = Launch Frequency, Y = Total Screen Time, Bubble Area = Average Session Length.
 */
internal class UsageScatterChartView(private val activity: BridgeActivity) : View(activity) {
    private data class BubblePoint(
        val key: String,
        val label: String,
        val cx: Float,
        val cy: Float,
        val radius: Float,
        val color: Int
    )

    private var entries: List<AppUsageEntry> = emptyList()
    private var colorsByPkg: Map<String, Int> = emptyMap()
    private var selectedKey: String? = null
    private val renderedPoints = mutableListOf<BubblePoint>()

    var onPointSelected: ((String?) -> Unit)? = null

    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = activity.px(1).toFloat().coerceAtLeast(1f)
        pathEffect = DashPathEffect(floatArrayOf(5f, 5f), 0f)
    }
    private val axisPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = activity.px(1).toFloat().coerceAtLeast(1f)
    }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val tickPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = activity.px(10).toFloat()
        typeface = activity.monoTypeface
    }
    private val tagPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = activity.px(10).toFloat()
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
    }

    fun setData(items: List<AppUsageEntry>, colorMap: Map<String, Int>, selected: String?) {
        entries = items.take(12)
        colorsByPkg = colorMap
        selectedKey = selected
        invalidate()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val availW = MeasureSpec.getSize(widthMeasureSpec).coerceAtLeast(activity.px(180))
        val screenHDp = activity.resources.configuration.screenHeightDp
        val maxH = (activity.px(screenHDp) * 0.35f).roundToInt().coerceIn(activity.px(160), activity.px(240))
        val targetH = (availW * 0.56f).roundToInt().coerceIn(activity.px(160), maxH)
        val h = if (MeasureSpec.getMode(heightMeasureSpec) == MeasureSpec.EXACTLY) {
            MeasureSpec.getSize(heightMeasureSpec)
        } else {
            resolveSize(targetH, heightMeasureSpec)
        }
        setMeasuredDimension(resolveSize(availW, widthMeasureSpec), h)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (entries.isEmpty() || width <= 0 || height <= 0) return

        val padL = activity.px(44).toFloat()
        val padR = activity.px(16).toFloat()
        val padT = activity.px(18).toFloat()
        val padB = activity.px(28).toFloat()
        val plotW = (width - padL - padR).coerceAtLeast(1f)
        val plotH = (height - padT - padB).coerceAtLeast(1f)

        val maxLaunches = niceAxisUpperBound(entries.maxOf { it.launchCount }.coerceAtLeast(2).toDouble())
        val maxTimeMin = niceAxisUpperBound(entries.maxOf { it.totalTimeMs / 60_000.0 }.coerceAtLeast(1.0))
        val maxAvgMs = entries.maxOf { it.avgSessionMs }.coerceAtLeast(1L).toDouble()

        gridPaint.color = activity.edge
        gridPaint.alpha = if (activity.dark) 120 else 150
        axisPaint.color = activity.edge
        tickPaint.color = activity.dim

        // Horizontal Y-axis gridlines (Screen Time)
        val ySteps = 3
        tickPaint.textAlign = Paint.Align.RIGHT
        for (i in 0..ySteps) {
            val frac = i.toFloat() / ySteps.toFloat()
            val y = padT + plotH * (1f - frac)
            canvas.drawLine(padL, y, padL + plotW, y, if (i == 0) axisPaint else gridPaint)
            val mins = maxTimeMin * frac
            val lbl = if (mins >= 60.0) String.format(Locale.US, "%.1fh", mins / 60.0) else "${ceil(mins).toInt()}m"
            canvas.drawText(lbl, padL - activity.px(6), y + activity.px(3), tickPaint)
        }

        // Vertical X-axis gridlines (Launch Frequency)
        val xSteps = 3
        for (i in 0..xSteps) {
            val frac = i.toFloat() / xSteps.toFloat()
            val x = padL + plotW * frac
            canvas.drawLine(x, padT, x, padT + plotH, if (i == 0) axisPaint else gridPaint)
            tickPaint.textAlign = when (i) {
                0 -> Paint.Align.LEFT
                xSteps -> Paint.Align.RIGHT
                else -> Paint.Align.CENTER
            }
            val cnt = (maxLaunches * frac).toInt()
            canvas.drawText("${cnt}×", x, height - activity.px(6).toFloat(), tickPaint)
        }

        renderedPoints.clear()
        val minR = activity.px(7).toFloat()
        val maxR = activity.px(21).toFloat()

        entries.forEach { item ->
            val xFrac = (item.launchCount.toDouble() / maxLaunches).toFloat().coerceIn(0.03f, 0.98f)
            val yFrac = ((item.totalTimeMs / 60_000.0) / maxTimeMin).toFloat().coerceIn(0.04f, 0.96f)
            val rFrac = sqrt((item.avgSessionMs.toDouble() / maxAvgMs).coerceIn(0.0, 1.0)).toFloat()
            val cx = padL + plotW * xFrac
            val cy = padT + plotH * (1f - yFrac)
            val r = minR + (maxR - minR) * rFrac
            val color = colorsByPkg[item.packageName] ?: activity.accent
            renderedPoints += BubblePoint(item.packageName, displayName(item.packageName), cx, cy, r, color)
        }

        // Draw unselected bubbles first, selected bubble on top
        val ordered = renderedPoints.sortedBy { it.key == selectedKey }
        ordered.forEachIndexed { _, pt ->
            val isSelected = selectedKey != null && selectedKey == pt.key
            val isDimmed = selectedKey != null && !isSelected

            fillPaint.color = pt.color
            fillPaint.alpha = when {
                isSelected -> 215
                isDimmed -> 65
                else -> 150
            }
            strokePaint.color = pt.color
            strokePaint.alpha = if (isDimmed) 100 else 255
            strokePaint.strokeWidth = activity.px(if (isSelected) 2 else 1).toFloat().coerceAtLeast(2f)

            canvas.drawCircle(pt.cx, pt.cy, if (isSelected) pt.radius + activity.px(2) else pt.radius, fillPaint)
            canvas.drawCircle(pt.cx, pt.cy, if (isSelected) pt.radius + activity.px(2) else pt.radius, strokePaint)
        }

        // Label top 3 bubbles + currently selected bubble cleanly
        val labelTargets = renderedPoints.take(3).mapTo(LinkedHashSet()) { it.key }
        selectedKey?.let { labelTargets += it }
        renderedPoints.filter { it.key in labelTargets }.forEach { pt ->
            tagPaint.color = if (pt.key == selectedKey) pt.color else activity.ink
            val shortLabel = truncateToWidth(pt.label, tagPaint, activity.px(74).toFloat())
            val labelY = (pt.cy - pt.radius - activity.px(5)).coerceAtLeast(padT + activity.px(8))
            val labelX = pt.cx.coerceIn(padL + activity.px(26), padL + plotW - activity.px(26))
            canvas.drawText(shortLabel, labelX, labelY, tagPaint)
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.action == MotionEvent.ACTION_UP) {
            val hitSlop = activity.px(16).toFloat()
            val hit = renderedPoints
                .map { pt -> pt to hypot((event.x - pt.cx).toDouble(), (event.y - pt.cy).toDouble()).toFloat() }
                .filter { (pt, dist) -> dist <= pt.radius + hitSlop }
                .minByOrNull { it.second }
                ?.first
            if (hit != null) {
                performClick()
                val next = if (selectedKey == hit.key) null else hit.key
                onPointSelected?.invoke(next)
                return true
            } else if (selectedKey != null) {
                performClick()
                onPointSelected?.invoke(null)
                return true
            }
        }
        return event.action == MotionEvent.ACTION_DOWN || super.onTouchEvent(event)
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }
}

private fun truncateToWidth(text: String, paint: Paint, maxWidth: Float): String {
    if (paint.measureText(text) <= maxWidth) return text
    var end = text.length
    while (end > 1 && paint.measureText(text.substring(0, end) + "…") > maxWidth) {
        end--
    }
    return text.substring(0, max(1, end)) + "…"
}
