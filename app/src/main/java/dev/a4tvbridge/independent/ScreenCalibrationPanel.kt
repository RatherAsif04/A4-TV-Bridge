package dev.a4tvbridge.independent

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.graphics.Typeface
import android.view.Gravity
import android.widget.LinearLayout
import java.io.ByteArrayOutputStream
import java.io.File

internal data class OverscanMargins(
    val left: Int = 0,
    val top: Int = 0,
    val right: Int = 0,
    val bottom: Int = 0
) {
    val isDefault: Boolean get() = left == 0 && top == 0 && right == 0 && bottom == 0
    fun formatCommandArg(): String = "$left,$top,$right,$bottom"
}

internal enum class CalibrationPattern(val id: String, val title: String, val subtitle: String) {
    OVERSCAN_GRID("overscan_grid", "Overscan & Geometry Border Grid", "1%, 2.5% & 5% safe-area borders + aspect ratio circle"),
    OLED_GRAY_5("oled_gray_5", "5% Near-Black OLED Uniformity", "Check OLED vertical banding & dark-room panel uniformity"),
    OLED_GRAY_15("oled_gray_15", "15% Gray DSE / Dirty Screen Check", "Spot backlight clouding or dirty-screen effect on LED/OLED"),
    SOLID_RED("solid_red", "Pure Red Dead-Pixel Slide", "Inspect red subpixels across the entire panel"),
    SOLID_GREEN("solid_green", "Pure Green Dead-Pixel Slide", "Inspect green subpixels across the entire panel"),
    SOLID_BLUE("solid_blue", "Pure Blue Dead-Pixel Slide", "Inspect blue subpixels across the entire panel"),
    SOLID_WHITE("solid_white", "100% Pure White Peak Slide", "Check color tint uniformity & dead dark pixels"),
    COLOR_GRADIENT("color_gradient", "Color Bars & Grayscale Ramp", "Check 8-bit/10-bit gradient banding & color clipping")
}

internal fun parseOverscanMargins(rawOutput: String): OverscanMargins {
    val match = Regex("""Overscan\s*\(?(\d+)\s*,\s*(\d+)\s*,\s*(\d+)\s*,\s*(\d+)\)?""", RegexOption.IGNORE_CASE)
        .find(rawOutput)
    if (match != null) {
        return OverscanMargins(
            left = match.groupValues[1].toIntOrNull() ?: 0,
            top = match.groupValues[2].toIntOrNull() ?: 0,
            right = match.groupValues[3].toIntOrNull() ?: 0,
            bottom = match.groupValues[4].toIntOrNull() ?: 0
        )
    }
    return OverscanMargins()
}

internal fun renderCalibrationPatternBitmap(
    pattern: CalibrationPattern,
    width: Int = 1280,
    height: Int = 720
): Bitmap {
    val w = width.coerceIn(320, 1920)
    val h = height.coerceIn(180, 1080)
    val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bmp)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG)

    when (pattern) {
        CalibrationPattern.OLED_GRAY_5 -> canvas.drawColor(Color.rgb(13, 13, 13))
        CalibrationPattern.OLED_GRAY_15 -> canvas.drawColor(Color.rgb(38, 38, 38))
        CalibrationPattern.SOLID_RED -> canvas.drawColor(Color.rgb(255, 0, 0))
        CalibrationPattern.SOLID_GREEN -> canvas.drawColor(Color.rgb(0, 255, 0))
        CalibrationPattern.SOLID_BLUE -> canvas.drawColor(Color.rgb(0, 0, 255))
        CalibrationPattern.SOLID_WHITE -> canvas.drawColor(Color.rgb(255, 255, 255))
        CalibrationPattern.COLOR_GRADIENT -> {
            val colors = intArrayOf(
                Color.WHITE, Color.YELLOW, Color.CYAN, Color.GREEN,
                Color.MAGENTA, Color.RED, Color.BLUE
            )
            val barW = w.toFloat() / colors.size
            val topH = h * 0.65f
            colors.forEachIndexed { idx, col ->
                paint.style = Paint.Style.FILL
                paint.color = col
                canvas.drawRect(idx * barW, 0f, (idx + 1) * barW, topH, paint)
            }
            // Bottom 35%: smooth black-to-white grayscale ramp
            paint.shader = LinearGradient(0f, topH, w.toFloat(), topH, Color.BLACK, Color.WHITE, Shader.TileMode.CLAMP)
            canvas.drawRect(0f, topH, w.toFloat(), h.toFloat(), paint)
            paint.shader = null
        }
        CalibrationPattern.OVERSCAN_GRID -> {
            canvas.drawColor(Color.rgb(12, 16, 23))
            paint.style = Paint.Style.STROKE
            // Outer 0% exact pixel border in bright white
            paint.strokeWidth = 4f
            paint.color = Color.WHITE
            canvas.drawRect(2f, 2f, w - 2f, h - 2f, paint)

            // 2.5% and 5% safe-area guides
            paint.strokeWidth = 2f
            paint.color = 0xFF38BDF8.toInt()
            val m25x = w * 0.025f
            val m25y = h * 0.025f
            canvas.drawRect(m25x, m25y, w - m25x, h - m25y, paint)

            paint.color = 0xFF10B981.toInt()
            val m5x = w * 0.05f
            val m5y = h * 0.05f
            canvas.drawRect(m5x, m5y, w - m5x, h - m5y, paint)

            // Center crosshair + aspect ratio reference circle
            val cx = w / 2f
            val cy = h / 2f
            paint.color = 0x88FFFFFF.toInt()
            canvas.drawLine(0f, cy, w.toFloat(), cy, paint)
            canvas.drawLine(cx, 0f, cx, h.toFloat(), paint)
            canvas.drawCircle(cx, cy, minOf(w, h) * 0.36f, paint)

            paint.style = Paint.Style.FILL
            paint.color = Color.WHITE
            paint.typeface = Typeface.DEFAULT_BOLD
            paint.textSize = (h * 0.032f).coerceAtLeast(14f)
            paint.textAlign = Paint.Align.CENTER
            canvas.drawText("A4 TV BRIDGE · 0% / 2.5% / 5% OVERSCAN & GEOMETRY GRID", cx, cy - 16f, paint)
        }
    }
    return bmp
}

internal fun TvConnection.applyOverscanMargins(margins: OverscanMargins): Pair<Boolean, String> {
    val l = margins.left.coerceIn(-120, 240)
    val t = margins.top.coerceIn(-120, 240)
    val r = margins.right.coerceIn(-120, 240)
    val b = margins.bottom.coerceIn(-120, 240)
    val cmd = if (l == 0 && t == 0 && r == 0 && b == 0) "wm overscan reset 2>&1" else "wm overscan $l,$t,$r,$b 2>&1"
    val res = command(cmd)
    val out = res.text
    val unsupported = res.status != 0 ||
        out.contains("Unknown command", ignoreCase = true) ||
        out.contains("Error", ignoreCase = true) ||
        out.contains("Exception", ignoreCase = true)
    return if (unsupported) {
        false to "Google removed 'wm overscan' in Android 11+. Use your TV's native Picture Size / Screen Fit settings instead."
    } else if (margins.isDefault) {
        true to "TV overscan margins reset to 0,0,0,0."
    } else {
        true to "Applied TV overscan margins (${margins.formatCommandArg()})."
    }
}

internal fun TvConnection.beamCalibrationPatternToTv(cacheDir: File, pattern: CalibrationPattern): Pair<Boolean, String> {
    val bmp = renderCalibrationPatternBitmap(pattern, 1280, 720)
    val localFile = File(cacheDir, "a4_cal_${pattern.id}.png")
    try {
        ByteArrayOutputStream().use { bos ->
            bmp.compress(Bitmap.CompressFormat.PNG, 100, bos)
            localFile.writeBytes(bos.toByteArray())
        }
        val fileName = "a4_cal_${pattern.id}.png"
        val remotePath = "/sdcard/Download/$fileName"
        prepareDownloads()
        uploadOverwrite("/sdcard/Download", fileName, localFile)
        command("am broadcast -a android.intent.action.MEDIA_SCANNER_SCAN_FILE -d ${shellText("file://$remotePath")} >/dev/null 2>&1 || true")
        val launch = command(
            "am start --user 0 -a android.intent.action.VIEW -d ${shellText("file://$remotePath")} -t 'image/png' 2>&1"
        )
        val out = launch.text
        val failed = launch.status != 0 ||
            out.contains("Error:", ignoreCase = true) ||
            out.contains("unable to resolve", ignoreCase = true) ||
            out.contains("No Activity found", ignoreCase = true) ||
            out.contains("FileUriExposedException", ignoreCase = true)
        return if (!failed) {
            true to "Displayed ${pattern.title} on TV (press Back on Remote to exit)."
        } else {
            false to "Saved ${pattern.title} to /sdcard/Download/$fileName on TV, but no built-in TV image viewer accepted the file:// intent. Open it from Files/Gallery on TV."
        }
    } finally {
        bmp.recycle()
        localFile.delete()
    }
}

internal fun BridgeActivity.screenCalibrationPage() {
    val owner = content
    enablePullToRefresh { refresh() }
    pageHeader(
        "TV Screen Calibration, Overscan & OLED Suite",
        "Fix cut-off screen edges (wm overscan) and project lossless OLED uniformity, dead-pixel & geometry slides"
    )
    capabilityBanner(TvFeature.SCREEN_CALIBRATION)?.let { banner ->
        content.addView(banner, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(12) })
    }

    var margins = OverscanMargins()
    val host = column()
    content.addView(host)

    fun renderUi() {
        if (content !== owner) return
        host.removeAllViews()

        // 1. Live Overscan & Safe-Area Margin Adjuster Card
        val overCard = outlinedCard(field, radius = 18, stroke = 1)
        val top = row().apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(text("Overscan & Edge Margin Adjuster", 16, bold = true),
                LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f))
            addView(text(margins.formatCommandArg(), 11, accent, bold = true).apply {
                typeface = monoTypeface
                background = card(tint, 8, outlined = false)
                setPadding(px(9), px(4), px(9), px(4))
            })
        }
        overCard.addView(top)
        overCard.addView(text(
            "If your TV or projector cuts off the outer edges of apps, add positive margin insets (in pixels) or tap Reset.",
            12,
            muted
        ).apply { setPadding(0, px(4), 0, px(10)) })

        fun applyMargins(next: OverscanMargins) {
            val candidate = next.copy(
                left = next.left.coerceIn(0, 180),
                top = next.top.coerceIn(0, 180),
                right = next.right.coerceIn(0, 180),
                bottom = next.bottom.coerceIn(0, 180)
            )
            tvTask({ applyOverscanMargins(candidate) }) { (ok, msg) ->
                if (ok) margins = candidate
                report(msg, if (ok) NoticeTone.SUCCESS else NoticeTone.INFO)
                renderUi()
            }
        }

        // Uniform Quick Presets
        val presetRow = column()
        val presetButtons = listOf(
            "0% Reset" to OverscanMargins(0, 0, 0, 0),
            "1% Inset" to OverscanMargins(19, 11, 19, 11),
            "2.5% Inset" to OverscanMargins(48, 27, 48, 27),
            "4% Inset" to OverscanMargins(76, 43, 76, 43)
        ).map { (label, preset) ->
            button(label, emphasis = margins == preset && !preset.isDefault) {
                applyMargins(preset)
            }
        }
        adaptiveGrid(presetRow, presetButtons, compactCols = 2, wideCols = 4, gapDp = 6, rowGapDp = 6, compactThresholdDp = 380)
        overCard.addView(presetRow, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
            bottomMargin = px(8)
        })

        // Fine +/- 5px All-Edge & Axis Controls
        val stepRow = column()
        val minusBtn = button("All Edges -5px") {
            applyMargins(OverscanMargins(margins.left - 5, margins.top - 5, margins.right - 5, margins.bottom - 5))
        }
        val plusBtn = button("All Edges +5px", emphasis = true) {
            applyMargins(OverscanMargins(margins.left + 5, margins.top + 5, margins.right + 5, margins.bottom + 5))
        }
        adaptiveGrid(stepRow, listOf(minusBtn, plusBtn), compactCols = 1, wideCols = 2, gapDp = 8, rowGapDp = 8, compactThresholdDp = 340)
        overCard.addView(stepRow)
        overCard.addView(button("Open TV Display / Screen Position Settings") {
            tvTask({
                command("am start --user 0 -a android.settings.DISPLAY_SETTINGS >/dev/null 2>&1 || am start --user 0 -a android.settings.SETTINGS >/dev/null 2>&1 || true")
            }) {
                report("Opened TV Display Settings (use for Android 11+ overscan/screen position).", NoticeTone.SUCCESS)
            }
        }, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { topMargin = px(8) })

        host.addView(overCard, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
            bottomMargin = px(14)
        })

        // 2. Zero-Compression Calibration & OLED Uniformity Slides
        host.addView(sectionLabel("Lossless Calibration, OLED Uniformity & Dead-Pixel Slides"),
            LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(6) })

        CalibrationPattern.entries.forEach { pat ->
            val card = outlinedCard(surfaceElevated, radius = 16, stroke = 1)
            val rowView = row().apply {
                gravity = Gravity.CENTER_VERTICAL
                val col = column().apply {
                    addView(text(pat.title, 14, bold = true))
                    addView(text(pat.subtitle, 11, muted).apply { setPadding(0, px(2), 0, 0) })
                }
                addView(col, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f).apply { marginEnd = px(8) })
                addView(button("Beam to TV", emphasis = pat == CalibrationPattern.OVERSCAN_GRID) {
                    tvTask({ beamCalibrationPatternToTv(cacheDir, pat) }) { (ok, msg) ->
                        report(msg, if (ok) NoticeTone.SUCCESS else NoticeTone.INFO)
                    }
                }, LinearLayout.LayoutParams(BridgeActivity.WRAP, BridgeActivity.WRAP))
            }
            card.addView(rowView)
            host.addView(card, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
                bottomMargin = px(8)
            })
        }
    }

    renderUi()
    tvTask({
        val raw = command("dumpsys display 2>/dev/null | grep -i overscan | head -n 10 || true").text
        parseOverscanMargins(raw)
    }) { detected ->
        margins = detected
        renderUi()
    }
}
