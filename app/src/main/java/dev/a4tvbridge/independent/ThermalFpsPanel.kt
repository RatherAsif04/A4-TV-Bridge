package dev.a4tvbridge.independent

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

internal data class ThermalSensorReading(val label: String, val celsius: Float)

internal data class ThermalFpsSnapshot(
    val socTempC: Float?,
    val sensors: List<ThermalSensorReading>,
    val thermalStatus: String,
    val totalFrames: Int,
    val jankyFrames: Int,
    val jankPercent: Float?,
    val p95FrameMs: Float?,
    val refreshRateOverlayOn: Boolean,
    val gpuBarsOverlayOn: Boolean,
    val activePackage: String?
)

internal fun parseThermalAndFpsSnapshot(raw: String): ThermalFpsSnapshot {
    val sections = mutableMapOf<String, MutableList<String>>()
    var cur = ""
    for (line in raw.lineSequence()) {
        val t = line.trim()
        if (t.startsWith("__") && ' ' !in t) cur = t
        else if (cur.isNotEmpty() && t.isNotEmpty()) sections.getOrPut(cur) { mutableListOf() }.add(t)
    }

    val sensors = mutableListOf<ThermalSensorReading>()
    for (line in sections["__thermal"].orEmpty()) {
        val parts = line.split('|')
        if (parts.size == 2) {
            val rawNum = parts[1].trim().toFloatOrNull() ?: continue
            val tempC = when {
                rawNum > 1000f -> rawNum / 1000f
                rawNum > 150f -> rawNum / 10f
                else -> rawNum
            }
            if (tempC in 10f..125f) {
                sensors += ThermalSensorReading(parts[0].trim().ifBlank { "SoC" }, tempC)
            }
        }
    }
    val socTemp = sensors.firstOrNull {
        it.label.contains("cpu", true) || it.label.contains("soc", true) || it.label.contains("tsens", true)
    }?.celsius ?: sensors.maxOfOrNull { it.celsius }

    val thermalDump = sections["__thermal_status"].orEmpty().joinToString(" ")
    val thermalStatus = when {
        thermalDump.contains("CRITICAL", true) || thermalDump.contains("status: 4") -> "Critical Throttling"
        thermalDump.contains("SEVERE", true) || thermalDump.contains("status: 3") -> "Severe Throttling"
        thermalDump.contains("MODERATE", true) || thermalDump.contains("status: 2") -> "Moderate Heat"
        thermalDump.contains("LIGHT", true) || thermalDump.contains("status: 1") -> "Warm"
        socTemp != null && socTemp >= 80f -> "Hot (Throttling Risk)"
        socTemp != null && socTemp >= 68f -> "Warm"
        else -> "Normal"
    }

    val gfxDump = sections["__gfx"].orEmpty().joinToString("\n")
    val totalFrames = Regex("""Total frames rendered:\s*(\d+)""", RegexOption.IGNORE_CASE)
        .find(gfxDump)?.groupValues?.get(1)?.toIntOrNull() ?: 0
    val jankMatch = Regex("""Janky frames:\s*(\d+)\s*\(([0-9.]+)%\)""", RegexOption.IGNORE_CASE).find(gfxDump)
    val jankyFrames = jankMatch?.groupValues?.get(1)?.toIntOrNull() ?: 0
    val jankPct = jankMatch?.groupValues?.get(2)?.toFloatOrNull()
        ?: if (totalFrames > 0) (jankyFrames * 100f / totalFrames) else null
    val p95Ms = Regex("""95th percentile:\s*([0-9.]+)ms""", RegexOption.IGNORE_CASE)
        .find(gfxDump)?.groupValues?.get(1)?.toFloatOrNull()

    val refreshOn = sections["__refresh_hud"].orEmpty().firstOrNull()?.trim() == "1"
    val gpuBarsOn = sections["__gpu_hud"].orEmpty().firstOrNull()?.contains("visual_bars", true) == true
    val activePkg = sections["__top_pkg"].orEmpty().firstOrNull()?.trim()?.takeIf { '.' in it }

    return ThermalFpsSnapshot(
        socTempC = socTemp,
        sensors = sensors.take(6),
        thermalStatus = thermalStatus,
        totalFrames = totalFrames,
        jankyFrames = jankyFrames,
        jankPercent = jankPct,
        p95FrameMs = p95Ms,
        refreshRateOverlayOn = refreshOn,
        gpuBarsOverlayOn = gpuBarsOn,
        activePackage = activePkg
    )
}

internal class ThermalSparklineView(private val activity: BridgeActivity) : View(activity) {
    private val samples = mutableListOf<Float>()
    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = activity.px(2).toFloat()
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = activity.px(1).toFloat()
    }
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = activity.px(10).toFloat()
        typeface = activity.monoTypeface
    }

    fun pushSample(tempC: Float) {
        samples += tempC
        if (samples.size > 30) samples.removeAt(0)
        invalidate()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val availW = MeasureSpec.getSize(widthMeasureSpec).coerceAtLeast(activity.px(160))
        val screenHDp = activity.resources.configuration.screenHeightDp
        val maxH = (activity.px(screenHDp) * 0.24f).roundToInt().coerceIn(activity.px(96), activity.px(140))
        val targetH = (availW * 0.32f).roundToInt().coerceIn(activity.px(96), maxH)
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
        val padL = activity.px(32).toFloat()
        val padR = activity.px(8).toFloat()
        val padT = activity.px(10).toFloat()
        val padB = activity.px(14).toFloat()
        val plotW = (w - padL - padR).coerceAtLeast(10f)
        val plotH = (h - padT - padB).coerceAtLeast(10f)

        gridPaint.color = activity.edge
        labelPaint.color = activity.dim
        val minT = 25f
        val maxT = maxOf(85f, (samples.maxOrNull() ?: 60f) + 5f)
        for (tick in listOf(30f, 55f, 80f)) {
            val y = padT + plotH * (1f - ((tick - minT) / (maxT - minT)).coerceIn(0f, 1f))
            canvas.drawLine(padL, y, w - padR, y, gridPaint)
            canvas.drawText("${tick.toInt()}°", activity.px(2).toFloat(), y + activity.px(3), labelPaint)
        }

        if (samples.size < 2) return
        val latest = samples.last()
        val strokeCol = when {
            latest >= 78f -> activity.rose
            latest >= 65f -> activity.orange
            else -> activity.greenStroke
        }
        linePaint.color = strokeCol
        fillPaint.color = (strokeCol and 0x00FFFFFF) or (0x28 shl 24)

        val strokePath = Path()
        val fillPath = Path()
        samples.forEachIndexed { idx, temp ->
            val x = padL + plotW * (idx.toFloat() / (samples.size - 1).coerceAtLeast(1))
            val norm = ((temp - minT) / (maxT - minT)).coerceIn(0f, 1f)
            val y = padT + plotH * (1f - norm)
            if (idx == 0) {
                strokePath.moveTo(x, y)
                fillPath.moveTo(x, padT + plotH)
                fillPath.lineTo(x, y)
            } else {
                strokePath.lineTo(x, y)
                fillPath.lineTo(x, y)
            }
        }
        val lastX = padL + plotW
        fillPath.lineTo(lastX, padT + plotH)
        fillPath.close()
        canvas.drawPath(fillPath, fillPaint)
        canvas.drawPath(strokePath, linePaint)
    }
}

internal fun BridgeActivity.thermalFpsPage() {
    val tv = connection ?: return
    val owner = content
    pageHeader(
        "FPS, Frame-Drop & Thermal Monitor",
        "Inspect live TV SoC temperature, jank/frame drops, and toggle on-TV developer performance overlays"
    )

    // KPI row
    val kpiRow = row()
    fun kpiBox(label: String, isLast: Boolean = false): Pair<android.widget.TextView, android.widget.TextView> {
        val box = outlinedCard(field, radius = 16, stroke = 1).apply {
            setPadding(px(12), px(11), px(10), px(11))
        }
        box.addView(text(label, 11, muted, bold = true))
        val value = text("—", 20, bold = true).apply { setPadding(0, px(5), 0, 0) }
        val sub = text("Reading…", 11, dim).apply {
            setPadding(0, px(3), 0, 0)
            isSingleLine = true
            ellipsize = android.text.TextUtils.TruncateAt.END
        }
        box.addView(value)
        box.addView(sub)
        kpiRow.addView(box, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f).apply {
            if (!isLast) marginEnd = px(8)
        })
        return value to sub
    }
    val (tempVal, tempSub) = kpiBox("SoC Temp")
    val (jankVal, jankSub) = kpiBox("Frame Drops")
    val (p95Val, p95Sub) = kpiBox("95th Frame", isLast = true)
    content.addView(kpiRow, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(12) })

    // Live Thermal Chart Card
    val chartCard = outlinedCard(field, radius = 18, stroke = 1)
    chartCard.addView(text("LIVE THERMAL TIMELINE (°C)", 11, dim, bold = true).apply { letterSpacing = 0.08f })
    val sparkline = ThermalSparklineView(this)
    chartCard.addView(sparkline, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { topMargin = px(8) })
    val sensorsRow = text("Waiting for thermal sensor probe…", 11, muted).apply {
        typeface = monoTypeface
        setPadding(0, px(8), 0, 0)
    }
    chartCard.addView(sensorsRow)
    content.addView(chartCard, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(14) })

    // On-TV Developer HUD Toggles
    content.addView(sectionLabel("On-TV screen overlays"),
        LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(8) })

    var refreshHudOn = false
    var gpuHudOn = false
    val hudCard = outlinedCard(field, radius = 18, stroke = 1)
    val refreshPill = text("Off", 11, muted, bold = true)
    val gpuPill = text("Off", 11, muted, bold = true)

    fun stylePill(pill: android.widget.TextView, on: Boolean) {
        pill.text = if (on) "ON" else "OFF"
        pill.setTextColor(if (on) Color.WHITE else muted)
        pill.background = if (on) rounded(accentStrong, 9) else card(surfaceElevated, 9, outlined = true)
        pill.setPadding(px(10), px(5), px(10), px(5))
    }

    fun hudRow(title: String, sub: String, pill: android.widget.TextView, onClick: () -> Unit): LinearLayout =
        row().apply {
            background = interactiveBackground(card(surfaceElevated, 14, outlined = true), radius = 14)
            minimumHeight = px(56)
            setPadding(px(12), px(10), px(12), px(10))
            isClickable = true
            isFocusable = true
            val col = column().apply {
                addView(text(title, 14, bold = true))
                addView(text(sub, 11, muted).apply { setPadding(0, px(2), 0, 0) })
            }
            addView(col, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f).apply { marginEnd = px(8) })
            addView(pill)
            setOnClickListener { onClick() }
        }

    stylePill(refreshPill, false)
    stylePill(gpuPill, false)

    hudCard.addView(
        hudRow("Show Refresh Rate Overlay", "Displays live Hz counter in the corner of your TV screen", refreshPill) {
            val next = !refreshHudOn
            tvTask({ setRefreshRateOverlay(next) }) { sfOk ->
                refreshHudOn = next
                stylePill(refreshPill, next)
                if (sfOk) {
                    report("TV refresh rate overlay ${if (next) "enabled" else "disabled"}.", NoticeTone.SUCCESS)
                } else {
                    report(
                        "Updated system flag, but SurfaceFlinger overlay requires Developer Options on this TV ROM.",
                        NoticeTone.INFO
                    )
                }
            }
        },
        LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(8) }
    )
    hudCard.addView(
        hudRow("GPU Profile Rendering Bars", "Draws live frame-time bars on TV to spot 4K playback stutter", gpuPill) {
            val next = !gpuHudOn
            tvTask({ setGpuProfileBarsOverlay(next) }) {
                gpuHudOn = next
                stylePill(gpuPill, next)
                report("GPU rendering bars ${if (next) "enabled" else "disabled"}.", NoticeTone.SUCCESS)
            }
        },
        LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP)
    )
    content.addView(hudCard, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP))

    watch {
        val snap = withContext(Dispatchers.IO) { tv.readThermalAndFpsSnapshot() }
        if (content !== owner) return@watch
        if (snap.socTempC != null) {
            tempVal.text = String.format(java.util.Locale.US, "%.1f°C", snap.socTempC)
            tempVal.setTextColor(when {
                snap.socTempC >= 78f -> rose
                snap.socTempC >= 65f -> orange
                else -> green
            })
            sparkline.pushSample(snap.socTempC)
        } else {
            tempVal.text = "N/A"
        }
        tempSub.text = snap.thermalStatus

        jankVal.text = snap.jankPercent?.let { String.format(java.util.Locale.US, "%.1f%%", it) } ?: "—"
        jankSub.text = if (snap.totalFrames > 0) "${snap.jankyFrames}/${snap.totalFrames} frames" else snap.activePackage?.let(::displayName) ?: "Idle"
        p95Val.text = snap.p95FrameMs?.let { "${it.toInt()}ms" } ?: "—"
        p95Sub.text = if (snap.p95FrameMs != null && snap.p95FrameMs <= 16.7f) "60fps smooth" else "Frame time"

        sensorsRow.text = if (snap.sensors.isNotEmpty()) {
            snap.sensors.joinToString("  ·  ") { "${it.label}: ${String.format(java.util.Locale.US, "%.1f°C", it.celsius)}" }
        } else {
            "This TV kernel restricts /sys/class/thermal reads; frame metrics remain active."
        }
        refreshHudOn = snap.refreshRateOverlayOn
        gpuHudOn = snap.gpuBarsOverlayOn
        stylePill(refreshPill, refreshHudOn)
        stylePill(gpuPill, gpuHudOn)
    }
}
