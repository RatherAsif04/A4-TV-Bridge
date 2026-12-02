package dev.a4tvbridge.independent

import android.graphics.Color
import android.view.Gravity
import android.widget.LinearLayout

internal enum class ColorCorrectionMode(val label: String, val daltonizerValue: Int?) {
    OFF("Off", null),
    DEUTERANOMALY("Red-Green (Deuter)", 12),
    PROTANOMALY("Red-Green (Protan)", 11),
    TRITANOMALY("Blue-Yellow", 13),
    GRAYSCALE("Grayscale", 0);

    companion object {
        fun fromSettings(enabled: Boolean, value: Int?): ColorCorrectionMode =
            if (!enabled) OFF else entries.firstOrNull { it.daltonizerValue == value } ?: OFF
    }
}

internal data class TvComfortAccessibilityState(
    val nightDisplayOn: Boolean = false,
    val nightDisplayTempK: Int = 3200,
    val monoAudioOn: Boolean = false,
    val audioBalance: Float = 0f,
    val highContrastTextOn: Boolean = false,
    val closedCaptionsOn: Boolean = false,
    val colorCorrection: ColorCorrectionMode = ColorCorrectionMode.OFF
)

internal fun parseComfortAccessibilityState(raw: String): TvComfortAccessibilityState {
    val map = mutableMapOf<String, String>()
    var cur = ""
    for (line in raw.lineSequence()) {
        val t = line.trim()
        if (t.startsWith("__") && ' ' !in t) cur = t
        else if (cur.isNotEmpty() && t.isNotEmpty() && t != "null") {
            map.putIfAbsent(cur, t)
        }
    }
    val daltonizerEn = map["__dalt_en"] == "1"
    val daltonizerVal = map["__dalt_mode"]?.toIntOrNull()
    return TvComfortAccessibilityState(
        nightDisplayOn = map["__night_on"] == "1",
        nightDisplayTempK = map["__night_temp"]?.toIntOrNull()?.coerceIn(2200, 5000) ?: 3200,
        monoAudioOn = map["__mono"] == "1",
        audioBalance = map["__balance"]?.toFloatOrNull()?.coerceIn(-1f, 1f) ?: 0f,
        highContrastTextOn = map["__contrast"] == "1",
        closedCaptionsOn = map["__cc"] == "1",
        colorCorrection = ColorCorrectionMode.fromSettings(daltonizerEn, daltonizerVal)
    )
}

internal fun BridgeActivity.showComfortAccessibilitySheet() {
    val tv = connection ?: run {
        connectionPicker()
        return
    }
    showSheet("Night Comfort & Accessibility", icon = Mark.DISPLAY) { popup, frame ->
        val body = column()
        val host = column()
        host.addView(text("Reading TV comfort & accessibility settings…", 13, muted).apply {
            background = card(surfaceElevated, 14, outlined = true)
            setPadding(px(14), px(12), px(14), px(12))
        })
        body.addView(host)
        attachSheetBody(frame, body)

        fun render(state: TvComfortAccessibilityState) {
            if (!popup.isShowing) return
            host.removeAllViews()

            fun toggleRow(title: String, sub: String, on: Boolean, onClick: () -> Unit): LinearLayout =
                row().apply {
                    background = interactiveBackground(
                        card(if (on) tint else surfaceElevated, 14, outlined = !on).apply {
                            if (on) setStroke(px(1), accent)
                        },
                        radius = 14
                    )
                    minimumHeight = px(56)
                    setPadding(px(12), px(10), px(12), px(10))
                    isClickable = true
                    isFocusable = true
                    val c = column().apply {
                        addView(text(title, 14, bold = true))
                        addView(text(sub, 11, muted).apply { setPadding(0, px(2), 0, 0) })
                    }
                    addView(c, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f).apply { marginEnd = px(8) })
                    addView(text(if (on) "ON" else "OFF", 11, if (on) Color.WHITE else muted, bold = true).apply {
                        background = if (on) rounded(accentStrong, 9) else card(field, 9, outlined = true)
                        setPadding(px(10), px(5), px(10), px(5))
                    })
                    setOnClickListener { onClick() }
                }

            fun reload() {
                tvTask({ readComfortAccessibilityState() }) { updated -> render(updated) }
            }

            // 1. Night Light / Warm Tint
            host.addView(
                toggleRow(
                    "Night Light / Warm Display",
                    if (state.nightDisplayOn) "Active (${state.nightDisplayTempK}K warm filter)" else "Reduces harsh blue light for night viewing",
                    state.nightDisplayOn
                ) {
                    val next = !state.nightDisplayOn
                    tvTask({ setNightDisplay(next, state.nightDisplayTempK) }) {
                        report("Night Light ${if (next) "enabled" else "disabled"}.", NoticeTone.SUCCESS)
                        reload()
                    }
                },
                LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(8) }
            )

            // Warmth presets
            val tempHost = column()
            adaptiveGrid(
                parent = tempHost,
                views = listOf("Warm 2800K" to 2800, "Balanced 3400K" to 3400, "Mild 4200K" to 4200).map { (lbl, k) ->
                    val active = state.nightDisplayOn && kotlin.math.abs(state.nightDisplayTempK - k) <= 300
                    text(lbl, 11, if (active) Color.WHITE else ink, bold = true).apply {
                        gravity = Gravity.CENTER
                        minHeight = px(40)
                        minimumHeight = px(40)
                        setPadding(px(6), px(6), px(6), px(6))
                        background = interactiveBackground(
                            if (active) card(orange, 10, false) else card(surfaceElevated, 10, outlined = true),
                            radius = 10
                        )
                        isClickable = true
                        isFocusable = true
                        setOnClickListener {
                            tvTask({ setNightDisplay(true, k) }) {
                                report("Set TV warm filter to ${k}K.", NoticeTone.SUCCESS)
                                reload()
                            }
                        }
                    }
                },
                compactCols = 2,
                wideCols = 3,
                gapDp = 6,
                rowGapDp = 6,
                compactThresholdDp = 390
            )
            host.addView(tempHost, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(12) })

            // 2. Mono Audio & Balance
            host.addView(
                toggleRow(
                    "Mono Audio",
                    "Combines left & right channels — great for single-earbud listening",
                    state.monoAudioOn
                ) {
                    val next = !state.monoAudioOn
                    tvTask({ setMonoAudio(next) }) {
                        report("Mono audio ${if (next) "enabled" else "disabled"}.", NoticeTone.SUCCESS)
                        reload()
                    }
                },
                LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(8) }
            )

            host.addView(text("AUDIO BALANCE", 10, dim, bold = true).apply {
                letterSpacing = 0.08f
                setPadding(px(2), px(2), 0, px(5))
            })
            val balRow = row()
            listOf("Left" to -0.6f, "Center" to 0f, "Right" to 0.6f).forEachIndexed { idx, (lbl, v) ->
                val active = kotlin.math.abs(state.audioBalance - v) < 0.25f
                balRow.addView(text(lbl, 12, if (active) Color.WHITE else ink, bold = true).apply {
                    gravity = Gravity.CENTER
                    minHeight = px(40)
                    minimumHeight = px(40)
                    setPadding(px(6), px(6), px(6), px(6))
                    background = interactiveBackground(
                        if (active) card(accentStrong, 10, false) else card(surfaceElevated, 10, outlined = true),
                        radius = 10
                    )
                    isClickable = true
                    isFocusable = true
                    setOnClickListener {
                        tvTask({ setAudioBalance(v) }) {
                            report("Audio balance set to $lbl.", NoticeTone.SUCCESS)
                            reload()
                        }
                    }
                }, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f).apply { if (idx > 0) marginStart = px(6) })
            }
            host.addView(balRow, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(12) })

            // 3. High Contrast Text & Closed Captions
            host.addView(
                toggleRow(
                    "High-Contrast Text",
                    "Sharpens TV menus & subtitles for easier couch reading",
                    state.highContrastTextOn
                ) {
                    val next = !state.highContrastTextOn
                    tvTask({ setHighContrastText(next) }) {
                        report("High-contrast text ${if (next) "enabled" else "disabled"}.", NoticeTone.SUCCESS)
                        reload()
                    }
                },
                LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(8) }
            )
            host.addView(
                toggleRow(
                    "Closed Captions",
                    "System-wide TV subtitle captions",
                    state.closedCaptionsOn
                ) {
                    val next = !state.closedCaptionsOn
                    tvTask({ setClosedCaptionsEnabled(next) }) {
                        report("Closed Captions ${if (next) "enabled" else "disabled"}.", NoticeTone.SUCCESS)
                        reload()
                    }
                },
                LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(12) }
            )

            // 4. Color Correction / Grayscale
            host.addView(text("COLOR CORRECTION / GRAYSCALE", 10, dim, bold = true).apply {
                letterSpacing = 0.08f
                setPadding(px(2), 0, 0, px(6))
            })
            val colorHost = column()
            adaptiveGrid(
                parent = colorHost,
                views = ColorCorrectionMode.entries.map { mode ->
                    val active = state.colorCorrection == mode
                    text(mode.label, 12, if (active) Color.WHITE else ink, bold = true).apply {
                        gravity = Gravity.CENTER
                        minHeight = px(42)
                        minimumHeight = px(42)
                        setPadding(px(8), px(6), px(8), px(6))
                        background = interactiveBackground(
                            if (active) card(accentStrong, 10, false) else card(surfaceElevated, 10, outlined = true),
                            radius = 10
                        )
                        isClickable = true
                        isFocusable = true
                        setOnClickListener {
                            tvTask({ setColorCorrectionMode(mode) }) {
                                report("Color mode set to ${mode.label}.", NoticeTone.SUCCESS)
                                reload()
                            }
                        }
                    }
                },
                compactCols = 1,
                wideCols = 2,
                gapDp = 6,
                rowGapDp = 6,
                compactThresholdDp = 340
            )
            host.addView(colorHost)
        }

        tvTask({ readComfortAccessibilityState() }) { state -> render(state) }
        frame.addView(button("Done") { popup.dismiss() }, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { topMargin = px(6) })
    }
}
