package dev.a4tvbridge.independent

import android.graphics.Color
import android.view.Gravity
import android.widget.LinearLayout

internal enum class CaptionVisualPreset(
    val id: String,
    val title: String,
    val subtitle: String,
    val presetCode: Int,
    val fgColor: Int,
    val bgColor: Int,
    val edgeType: Int,
    val edgeColor: Int
) {
    CINEMA_TRANSLUCENT(
        "cinema_translucent",
        "Cinema Translucent (Recommended for HDR)",
        "Crisp white text on soft 45% translucent dark pill",
        -1,
        0xFFFFFFFF.toInt(),
        0x73000000,
        1,
        0xFF000000.toInt()
    ),
    DROP_SHADOW_NO_BOX(
        "outline_nobox",
        "Drop-Shadow Outline (Zero Background Box)",
        "Pure white text with dark outline & zero black box over video",
        -1,
        0xFFFFFFFF.toInt(),
        0x00000000,
        2,
        0xFF000000.toInt()
    ),
    YELLOW_CINEMA(
        "yellow_cinema",
        "Classic Film Yellow on Translucent",
        "Warm theater yellow subtitles with clean black outline",
        2,
        0xFFFFEB3B.toInt(),
        0x66000000,
        1,
        0xFF000000.toInt()
    ),
    HIGH_CONTRAST_CYAN(
        "cyan_contrast",
        "High-Contrast Cyan on Deep Slate",
        "Easy-to-read sky cyan captions for bright living rooms",
        -1,
        0xFF38BDF8.toInt(),
        0xCC0A121E.toInt(),
        1,
        0xFF000000.toInt()
    )
}

internal data class TvCaptionStyleState(
    val enabled: Boolean,
    val fontScale: Float,
    val presetCode: Int,
    val foregroundColor: Int,
    val backgroundColor: Int
)

internal fun parseTvCaptionStyleState(rawOutput: String): TvCaptionStyleState {
    var enabled = false
    var scale = 1.0f
    var preset = 0
    var fg = 0xFFFFFFFF.toInt()
    var bg = 0x73000000

    for (rawLine in rawOutput.lineSequence()) {
        val line = rawLine.trim()
        val k = line.substringBefore('=').trim()
        val v = line.substringAfter('=', "").trim()
        if (v.isEmpty() || v == "null") continue
        when (k) {
            "enabled" -> enabled = v == "1" || v.equals("true", ignoreCase = true)
            "scale" -> scale = v.toFloatOrNull()?.coerceIn(0.5f, 2.5f) ?: 1.0f
            "preset" -> preset = v.toIntOrNull() ?: 0
            "fg" -> fg = v.toLongOrNull()?.toInt() ?: fg
            "bg" -> bg = v.toLongOrNull()?.toInt() ?: bg
        }
    }
    return TvCaptionStyleState(enabled, scale, preset, fg, bg)
}

internal fun TvConnection.readTvCaptionStyleState(): TvCaptionStyleState {
    val raw = command("""
        echo "enabled=${'$'}(settings get secure accessibility_captioning_enabled 2>/dev/null)"
        echo "scale=${'$'}(settings get secure accessibility_captioning_font_scale 2>/dev/null)"
        echo "preset=${'$'}(settings get secure accessibility_captioning_preset 2>/dev/null)"
        echo "fg=${'$'}(settings get secure accessibility_captioning_foreground_color 2>/dev/null)"
        echo "bg=${'$'}(settings get secure accessibility_captioning_background_color 2>/dev/null)"
    """.trimIndent()).text
    return parseTvCaptionStyleState(raw)
}

internal fun TvConnection.applyTvCaptionFontScale(scale: Float) {
    val clamped = ((scale * 100).toInt() / 100f).coerceIn(0.5f, 2.5f)
    command("settings put secure accessibility_captioning_font_scale $clamped")
}

internal fun TvConnection.applyTvCaptionVisualPreset(preset: CaptionVisualPreset) {
    command("""
        settings put secure accessibility_captioning_enabled 1
        settings put secure accessibility_captioning_preset ${preset.presetCode}
        settings put secure accessibility_captioning_foreground_color ${preset.fgColor}
        settings put secure accessibility_captioning_background_color ${preset.bgColor}
        settings put secure accessibility_captioning_window_color 0
        settings put secure accessibility_captioning_edge_type ${preset.edgeType}
        settings put secure accessibility_captioning_edge_color ${preset.edgeColor}
    """.trimIndent())
}

internal fun BridgeActivity.captionStylePage() {
    val owner = content
    enablePullToRefresh { refresh() }
    pageHeader(
        "TV Subtitle & Closed Caption Styler",
        "Customize system-wide TV subtitle size (0.75×–2.0×), remove solid black caption boxes & apply HDR-friendly cinema presets"
    )

    val host = column()
    host.addView(text("Reading TV Closed Captioning style…", 13, muted).apply {
        setPadding(px(4), px(6), px(4), px(6))
    })
    content.addView(host)

    fun loadStyle() {
        tvTask({ readTvCaptionStyleState() }) { st ->
            if (content !== owner) return@tvTask
            host.removeAllViews()

            // 1. Live Caption Preview & Master Toggle Hero Card
            val hero = outlinedCard(field, radius = 18, stroke = 1)
            val top = row().apply {
                gravity = Gravity.CENTER_VERTICAL
                addView(text("Closed Captions Master", 16, bold = true),
                    LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f))
                val tone = if (st.enabled) successInk else muted
                addView(text(if (st.enabled) "ENABLED · ${st.fontScale}×" else "OFF · ${st.fontScale}×", 11, tone, bold = true).apply {
                    background = card(if (st.enabled) greenBg else surfaceElevated, 9, outlined = !st.enabled)
                    setPadding(px(10), px(4), px(10), px(4))
                })
            }
            hero.addView(top)

            // Live Visual Preview Box
            val previewFrame = column().apply {
                gravity = Gravity.CENTER
                background = card(0xFF101926.toInt(), 14, outlined = true)
                setPadding(px(16), px(18), px(16), px(18))
                val previewSp = (15f * st.fontScale).coerceIn(11f, 26f).toInt()
                val sample = text("“The ships hung in the sky in much the same way that bricks don’t.”", previewSp, st.foregroundColor, bold = true).apply {
                    gravity = Gravity.CENTER
                    val bgAlpha = Color.alpha(st.backgroundColor)
                    val displayBg = if (bgAlpha == 0) Color.TRANSPARENT else st.backgroundColor
                    background = card(displayBg, 8, outlined = false)
                    setPadding(px(12), px(6), px(12), px(6))
                    setShadowLayer(4f, 0f, 2f, Color.BLACK)
                }
                addView(sample)
            }
            hero.addView(previewFrame, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
                topMargin = px(10)
                bottomMargin = px(10)
            })

            val masterHost = column()
            adaptiveGrid(
                parent = masterHost,
                views = listOf(
                    button(if (st.enabled) "Turn Captions OFF" else "Turn Captions ON", emphasis = !st.enabled) {
                        val next = !st.enabled
                        tvTask({
                            command("settings put secure accessibility_captioning_enabled ${if (next) 1 else 0}")
                        }) {
                            report("TV Closed Captions turned ${if (next) "ON" else "OFF"}.", NoticeTone.SUCCESS)
                            loadStyle()
                        }
                    },
                    button("Send CC Key") {
                        sendInput { key(175) }
                        report("Sent CAPTIONS key (175) to TV.", NoticeTone.SUCCESS)
                    }
                ),
                compactCols = 1,
                wideCols = 2,
                gapDp = 6,
                rowGapDp = 6,
                compactThresholdDp = 350
            )
            hero.addView(masterHost)
            host.addView(hero, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
                bottomMargin = px(14)
            })

            // 2. Subtitle Font Scale Selector
            host.addView(sectionLabel("Subtitle Font Scale (${st.fontScale}×)"),
                LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(6) })
            val scaleHost = column()
            adaptiveGrid(
                parent = scaleHost,
                views = listOf(0.75f, 1.0f, 1.25f, 1.5f, 2.0f).map { sc ->
                    val active = kotlin.math.abs(st.fontScale - sc) < 0.08f
                    button("${sc}×", emphasis = active) {
                        tvTask({ applyTvCaptionFontScale(sc) }) {
                            report("Subtitle font scale set to ${sc}×.", NoticeTone.SUCCESS)
                            loadStyle()
                        }
                    }
                },
                compactCols = 3,
                wideCols = 5,
                gapDp = 5,
                rowGapDp = 5,
                compactThresholdDp = 380
            )
            host.addView(scaleHost, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
                bottomMargin = px(14)
            })

            // 3. Cinema & HDR Visual Presets
            host.addView(sectionLabel("Cinema & HDR Caption Style Presets"),
                LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(6) })

            CaptionVisualPreset.entries.forEach { preset ->
                val card = outlinedCard(surfaceElevated, radius = 16, stroke = 1)
                val rowView = row().apply {
                    gravity = Gravity.CENTER_VERTICAL
                    val col = column().apply {
                        addView(text(preset.title, 14, bold = true))
                        addView(text(preset.subtitle, 11, muted).apply { setPadding(0, px(2), 0, 0) })
                    }
                    addView(col, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f).apply { marginEnd = px(8) })
                    addView(button("Apply", emphasis = preset == CaptionVisualPreset.CINEMA_TRANSLUCENT) {
                        tvTask({ applyTvCaptionVisualPreset(preset) }) {
                            report("Applied ${preset.title} subtitles on TV.", NoticeTone.SUCCESS)
                            loadStyle()
                        }
                    }, LinearLayout.LayoutParams(BridgeActivity.WRAP, BridgeActivity.WRAP))
                }
                card.addView(rowView)
                host.addView(card, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
                    bottomMargin = px(8)
                })
            }
        }
    }

    loadStyle()
}
