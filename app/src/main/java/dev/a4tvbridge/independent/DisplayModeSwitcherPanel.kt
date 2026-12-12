package dev.a4tvbridge.independent

import android.view.Gravity
import android.widget.LinearLayout
import kotlin.math.abs

internal data class TvDisplayHardwareMode(
    val modeId: Int,
    val width: Int,
    val height: Int,
    val refreshRateHz: Float,
    val isActive: Boolean
) {
    val label: String
        get() = "${width}×${height} @ ${String.format(java.util.Locale.US, "%.2f", refreshRateHz).removeSuffix(".00")} Hz"

    val categoryTag: String
        get() = when {
            refreshRateHz >= 115f -> "120Hz Gaming"
            abs(refreshRateHz - 24f) < 0.25f || abs(refreshRateHz - 23.976f) < 0.1f -> "24Hz Cinema"
            abs(refreshRateHz - 50f) < 0.5f -> "50Hz EU Sports / PAL"
            abs(refreshRateHz - 60f) < 0.5f || abs(refreshRateHz - 59.94f) < 0.1f -> "60Hz Standard"
            else -> "Hardware Mode"
        }
}

internal data class TvDisplayModesSnapshot(
    val activeModeId: Int,
    val matchContentFrameRate: Int,
    val modes: List<TvDisplayHardwareMode>
) {
    val activeMode: TvDisplayHardwareMode? get() = modes.firstOrNull { it.isActive } ?: modes.firstOrNull()
}

internal fun parseTvDisplayModesSnapshot(rawOutput: String): TvDisplayModesSnapshot {
    var activeId = -1
    var matchFrameRate = 1
    val parsed = linkedMapOf<Int, TvDisplayHardwareMode>()

    val activeIdRegex = Regex("""(?:mActiveModeId|activeModeId|mBaseModeId)\s*[:=]\s*(\d+)""")
    val modeRegex = Regex(
        """id\s*=\s*(\d+)\s*,\s*width\s*=\s*(\d+)\s*,\s*height\s*=\s*(\d+)\s*,\s*fps\s*=\s*([0-9.]+)""",
        RegexOption.IGNORE_CASE
    )

    for (rawLine in rawOutput.lineSequence()) {
        val line = rawLine.trim()
        if (line.isEmpty()) continue

        if (line.startsWith("match_fps=")) {
            line.substringAfter('=').trim().toIntOrNull()?.let { matchFrameRate = it }
            continue
        }
        activeIdRegex.find(line)?.let { m ->
            if (activeId < 0) activeId = m.groupValues[1].toIntOrNull() ?: -1
        }
        for (m in modeRegex.findAll(line)) {
            val id = m.groupValues[1].toIntOrNull() ?: continue
            val w = m.groupValues[2].toIntOrNull() ?: continue
            val h = m.groupValues[3].toIntOrNull() ?: continue
            val fps = m.groupValues[4].toFloatOrNull() ?: continue
            if (w >= 640 && h >= 480 && fps in 20f..240f) {
                parsed[id] = TvDisplayHardwareMode(id, w, h, fps, isActive = false)
            }
        }
    }

    val modes = parsed.values.map { m ->
        m.copy(isActive = m.modeId == activeId)
    }.sortedWith(
        compareByDescending<TvDisplayHardwareMode> { it.width * it.height }
            .thenByDescending { it.refreshRateHz }
    )

    return TvDisplayModesSnapshot(
        activeModeId = activeId,
        matchContentFrameRate = matchFrameRate,
        modes = modes
    )
}

internal fun TvConnection.readTvDisplayModesSnapshot(): TvDisplayModesSnapshot {
    val raw = command("""
        MFR=${'$'}(settings get global match_content_frame_rate 2>/dev/null)
        if [ -z "${'$'}MFR" ] || [ "${'$'}MFR" = "null" ]; then
            MFR=${'$'}(settings get secure match_content_frame_rate 2>/dev/null || echo 1)
        fi
        echo "match_fps=${'$'}MFR"
        dumpsys display 2>/dev/null | grep -E 'mActiveModeId|activeModeId|mBaseModeId|DisplayModeRecord|width=.*height=.*fps=' | head -n 90 || true
    """.trimIndent()).text
    return parseTvDisplayModesSnapshot(raw)
}

internal fun TvConnection.applyTvDisplayHardwareMode(mode: TvDisplayHardwareMode): Boolean {
    val fpsFormatted = String.format(java.util.Locale.US, "%.2f", mode.refreshRateHz)
    val cmdRes = command("cmd display set-user-preferred-display-mode ${mode.width} ${mode.height} $fpsFormatted 2>&1")
    command("""
        settings put system min_refresh_rate $fpsFormatted 2>/dev/null || true
        settings put system peak_refresh_rate $fpsFormatted 2>/dev/null || true
    """.trimIndent())
    val out = cmdRes.text
    return cmdRes.status == 0 &&
        !out.contains("Unknown", ignoreCase = true) &&
        !out.contains("Error", ignoreCase = true) &&
        !out.contains("Exception", ignoreCase = true)
}

internal fun TvConnection.resetTvDisplayModeToAuto(): Boolean {
    val cmdRes = command("cmd display clear-user-preferred-display-mode 2>&1")
    command("""
        settings delete system min_refresh_rate 2>/dev/null || true
        settings delete system peak_refresh_rate 2>/dev/null || true
    """.trimIndent())
    val out = cmdRes.text
    return cmdRes.status == 0 &&
        !out.contains("Unknown", ignoreCase = true) &&
        !out.contains("Error", ignoreCase = true) &&
        !out.contains("Exception", ignoreCase = true)
}

internal fun BridgeActivity.displayModeSwitcherPage() {
    val owner = content
    enablePullToRefresh { refresh() }
    pageHeader(
        "HDMI Resolution & Refresh Rate Switcher",
        "Switch your TV between 24Hz Cinema (judder-free movies), 50Hz EU Sports/IPTV, 60Hz Standard, 120Hz Gaming, or Auto"
    )
    capabilityBanner(TvFeature.DISPLAY_MODES)?.let { banner ->
        content.addView(banner, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(12) })
    }

    val host = column()
    host.addView(text("Querying HDMI panel display modes from SurfaceFlinger…", 13, muted).apply {
        setPadding(px(4), px(6), px(4), px(6))
    })
    content.addView(host)

    fun loadModes() {
        tvTask({ readTvDisplayModesSnapshot() }) { snap ->
            if (content !== owner) return@tvTask
            host.removeAllViews()

            // 1. Active Display Mode Hero
            val hero = outlinedCard(field, radius = 18, stroke = 1)
            val active = snap.activeMode
            hero.addView(text("ACTIVE HDMI DISPLAY MODE", 10, accent, bold = true).apply { letterSpacing = 0.08f })
            hero.addView(text(active?.label ?: "Auto / Hardware Default", 20, ink, bold = true).apply {
                setPadding(0, px(3), 0, px(2))
            })
            hero.addView(text(
                "${snap.modes.size} hardware mode(s) reported by TV HDMI EDID.",
                12,
                muted
            ))

            val quickRow = row()
            fun findModeForHz(targetHz: Float): TvDisplayHardwareMode? =
                snap.modes.firstOrNull { abs(it.refreshRateHz - targetHz) < 0.6f }

            listOf(
                "24Hz Film" to 24f,
                "50Hz Sports" to 50f,
                "60Hz Std" to 60f,
                "120Hz" to 120f
            ).forEachIndexed { idx, (label, hz) ->
                val found = findModeForHz(hz)
                val pill = text(label, 11, if (found != null) accent else dim, bold = true).apply {
                    gravity = Gravity.CENTER
                    minHeight = px(42)
                    minimumHeight = px(42)
                    setPadding(px(6), px(6), px(6), px(6))
                    background = interactiveBackground(card(surfaceElevated, 11, outlined = true), radius = 11)
                    isClickable = true
                    isFocusable = true
                    setOnClickListener {
                        if (found == null) {
                            report("This TV panel did not report a ${hz.toInt()}Hz HDMI mode.", NoticeTone.INFO)
                        } else {
                            tvTask({ applyTvDisplayHardwareMode(found) }) { applied ->
                                if (applied) {
                                    report("Switched TV HDMI output to ${found.label}.", NoticeTone.SUCCESS)
                                } else {
                                    report("Direct HDMI mode CLI requires Android TV 13+. Applied refresh hint — use TV Display Settings if needed.", NoticeTone.INFO)
                                }
                                loadModes()
                            }
                        }
                    }
                }
                quickRow.addView(pill, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f).apply {
                    if (idx > 0) marginStart = px(6)
                })
            }
            hero.addView(quickRow, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
                topMargin = px(10)
            })
            hero.addView(button("Reset to Auto / Panel Native Default") {
                tvTask({ resetTvDisplayModeToAuto() }) { cleared ->
                    report(
                        if (cleared) "Cleared preferred display mode override (Auto restored)."
                        else "Cleared refresh rate overrides. On Android TV 9–12, reset resolution in TV Display Settings.",
                        if (cleared) NoticeTone.SUCCESS else NoticeTone.INFO
                    )
                    loadModes()
                }
            }, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { topMargin = px(8) })
            hero.addView(button("Open TV Native Display Settings") {
                tvTask({
                    command("am start --user 0 -a android.settings.DISPLAY_SETTINGS >/dev/null 2>&1 || am start --user 0 -a android.settings.SETTINGS >/dev/null 2>&1 || true")
                }) {
                    report("Opened TV Display Settings.", NoticeTone.SUCCESS)
                }
            }, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { topMargin = px(6) })
            host.addView(hero, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(14) })

            // 2. Match Content Frame Rate Toggle (Android TV 12+)
            val mfrCard = outlinedCard(field, radius = 16, stroke = 1)
            mfrCard.addView(text("Match Content Frame Rate (Android TV 12+)", 14, bold = true))
            val mfrRow = row()
            listOf(0 to "Never", 1 to "Seamless", 2 to "Always").forEachIndexed { idx, (code, label) ->
                val selected = snap.matchContentFrameRate == code
                val btn = text(label, 12, if (selected) onAccent else ink, bold = true).apply {
                    gravity = Gravity.CENTER
                    minHeight = px(42)
                    minimumHeight = px(42)
                    setPadding(px(6), px(6), px(6), px(6))
                    background = interactiveBackground(
                        if (selected) rounded(accentStrong, 10) else card(surfaceElevated, 10, outlined = true),
                        radius = 10
                    )
                    isClickable = true
                    isFocusable = true
                    setOnClickListener {
                        tvTask({
                            command("settings put global match_content_frame_rate $code 2>/dev/null || true; settings put secure match_content_frame_rate $code 2>/dev/null || true")
                        }) {
                            report("Set Match Content Frame Rate to $label.", NoticeTone.SUCCESS)
                            loadModes()
                        }
                    }
                }
                mfrRow.addView(btn, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f).apply {
                    if (idx > 0) marginStart = px(6)
                })
            }
            mfrCard.addView(mfrRow, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { topMargin = px(8) })
            host.addView(mfrCard, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(14) })

            // 3. Full Hardware Modes List
            host.addView(sectionLabel("All Supported HDMI Display Modes (${snap.modes.size})", "Refresh") { loadModes() },
                LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(6) })

            if (snap.modes.isEmpty()) {
                host.addView(outlinedCard(surfaceElevated, radius = 14, stroke = 1).apply {
                    addView(text("Could not parse individual DisplayMode records on this TV ROM. You can still use TV Display Settings.", 12, muted))
                })
            } else {
                for (mode in snap.modes) {
                    val card = outlinedCard(if (mode.isActive) greenBg else field, radius = 14, stroke = 1)
                    val r = row().apply { gravity = Gravity.CENTER_VERTICAL }
                    val col = column().apply {
                        addView(text(mode.label, 14, ink, bold = true).apply { typeface = monoTypeface })
                        addView(text("Mode #${mode.modeId} · ${mode.categoryTag}", 11, if (mode.isActive) successInk else muted).apply {
                            setPadding(0, px(2), 0, 0)
                        })
                    }
                    r.addView(col, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f).apply { marginEnd = px(8) })
                    r.addView(button(if (mode.isActive) "Active" else "Apply", emphasis = !mode.isActive) {
                        tvTask({ applyTvDisplayHardwareMode(mode) }) { applied ->
                            report(
                                if (applied) "Applied ${mode.label} on TV."
                                else "Direct mode switch requires Android TV 13+. Applied refresh hint — use TV Display Settings if unchanged.",
                                if (applied) NoticeTone.SUCCESS else NoticeTone.INFO
                            )
                            loadModes()
                        }
                    })
                    card.addView(r)
                    host.addView(card, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
                        bottomMargin = px(7)
                    })
                }
            }
        }
    }

    loadModes()
}
