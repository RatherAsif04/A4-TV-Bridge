package dev.a4tvbridge.independent

import android.view.Gravity
import android.widget.LinearLayout

internal enum class TvAudioSoundPreset(
    val id: String,
    val title: String,
    val subtitle: String,
    val surroundMode: Int,
    val drcMode: Int,
    val dialogEnhancer: Int
) {
    CLEAR_VOICE_DIALOG(
        "clear_voice",
        "Clear Voice & Dialog Enhancer",
        "Boosts center-channel speech clarity & normalizes loud explosions",
        0,
        2,
        1
    ),
    NIGHT_DRC_QUIET(
        "night_drc",
        "Late-Night Dynamic Range Compression",
        "Compresses sudden volume spikes for quiet late-night viewing",
        2,
        3,
        1
    ),
    CINEMA_SURROUND(
        "cinema_surround",
        "Cinema Dolby / Bitstream Surround",
        "Full dynamic range + HDMI eARC/ARC surround bitstream passthrough",
        1,
        0,
        0
    ),
    MUSIC_FLAT(
        "music_flat",
        "Pure Stereo / Uncompressed Flat",
        "Disables dynamic range compression & dialog coloring for music",
        0,
        0,
        0
    )
}

internal data class AudioSyncAndEqState(
    val audioDelayMs: Int,
    val surroundOutputMode: Int,
    val drcMode: Int,
    val dialogEnhancerEnabled: Boolean
)

internal fun parseAudioSyncAndEqState(rawOutput: String): AudioSyncAndEqState {
    var delayMs = 0
    var surround = 0
    var drc = 1
    var dialog = false

    for (rawLine in rawOutput.lineSequence()) {
        val line = rawLine.trim()
        val k = line.substringBefore('=').trim()
        val v = line.substringAfter('=', "").trim()
        if (v.isEmpty() || v == "null") continue
        when (k) {
            "delay" -> delayMs = v.toIntOrNull()?.coerceIn(-250, 500) ?: 0
            "surround" -> surround = v.toIntOrNull()?.coerceIn(0, 2) ?: 0
            "drc" -> drc = v.toIntOrNull()?.coerceIn(0, 3) ?: 1
            "dialog" -> dialog = v == "1" || v.equals("true", ignoreCase = true)
        }
    }
    return AudioSyncAndEqState(delayMs, surround, drc, dialog)
}

internal fun TvConnection.readAudioSyncAndEqState(): AudioSyncAndEqState {
    val raw = command("""
        D=${'$'}(settings get global hdmi_audio_delay_ms 2>/dev/null)
        if [ -z "${'$'}D" ] || [ "${'$'}D" = "null" ]; then
            D=${'$'}(settings get global tv_audio_delay 2>/dev/null)
        fi
        echo "delay=${'$'}D"
        echo "surround=${'$'}(settings get global encoded_surround_output 2>/dev/null)"
        echo "drc=${'$'}(settings get global drc_mode 2>/dev/null)"
        echo "dialog=${'$'}(settings get global dialogue_enhancer_enabled 2>/dev/null)"
    """.trimIndent()).text
    return parseAudioSyncAndEqState(raw)
}

internal fun TvConnection.applyTvAudioDelayMs(delayMs: Int) {
    val clamped = delayMs.coerceIn(-200, 450)
    command("""
        settings put global hdmi_audio_delay_ms $clamped 2>/dev/null || true
        settings put global tv_audio_delay $clamped 2>/dev/null || true
        settings put secure audio_latency_offset_ms $clamped 2>/dev/null || true
    """.trimIndent())
}

internal fun TvConnection.applyTvAudioSoundPreset(preset: TvAudioSoundPreset) {
    command("""
        settings put global encoded_surround_output ${preset.surroundMode} 2>/dev/null || true
        settings put global drc_mode ${preset.drcMode} 2>/dev/null || true
        settings put global dialogue_enhancer_enabled ${preset.dialogEnhancer} 2>/dev/null || true
    """.trimIndent())
}

internal fun TvConnection.triggerLipSyncFlashAndClickOnTv() {
    // Sends a synchronized visual focus click + audio navigation tick so user can judge soundbar/headphone delay
    command("cmd media_session dispatch volume 0 2>/dev/null || (input keyevent 24 && sleep 0.1 && input keyevent 25)")
}

internal fun TvConnection.applyTvSurroundOutputMode(mode: Int) {
    val clamped = mode.coerceIn(0, 2)
    command("settings put global encoded_surround_output $clamped 2>/dev/null || true")
}

internal fun BridgeActivity.audioSyncAndEqPage() {
    val owner = content
    enablePullToRefresh { refresh() }
    pageHeader(
        "TV Audio Output & Lip-Sync Helper",
        "Control real Android TV Digital Surround output mode over ADB, pulse volume HUD for lip-sync checks, or open native TV Sound Settings"
    )
    capabilityBanner(TvFeature.AUDIO_SYNC_EQ)?.let { banner ->
        content.addView(banner, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(12) })
    }

    val host = column()
    host.addView(text("Reading TV digital audio output configuration…", 13, muted).apply {
        setPadding(px(4), px(6), px(4), px(6))
    })
    content.addView(host)

    fun loadState() {
        tvTask({ readAudioSyncAndEqState() }) { st ->
            if (content !== owner) return@tvTask
            host.removeAllViews()

            val surroundLabels = listOf(
                Triple(0, "Auto (Recommended)", "Let TV automatically negotiate Dolby / DTS / PCM with your HDMI ARC/eARC receiver"),
                Triple(1, "Always Surround (Bitstream)", "Force encoded surround passthrough whenever supported by apps and soundbar"),
                Triple(2, "Never Surround (PCM Stereo)", "Downmix all TV audio to stereo PCM — fixes silent dialogue or crackling on older speakers")
            )

            // 1. Real ADB-Controllable Digital Surround Output Mode
            host.addView(
                sectionLabel("Digital Surround Output (Works Over ADB)"),
                LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(6) }
            )

            surroundLabels.forEach { (mode, title, subtitle) ->
                val isCurrent = st.surroundOutputMode == mode
                val card = outlinedCard(if (isCurrent) tint else surfaceElevated, radius = 16, stroke = 1).apply {
                    if (isCurrent) background = card(tint, 16, outlined = false).apply { setStroke(px(1), accent) }
                }
                val rowView = row().apply {
                    gravity = Gravity.CENTER_VERTICAL
                    val col = column().apply {
                        addView(text(title, 14, if (isCurrent) accent else ink, bold = true))
                        addView(text(subtitle, 11, muted).apply { setPadding(0, px(2), 0, 0) })
                    }
                    addView(col, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f).apply { marginEnd = px(8) })
                    addView(button(if (isCurrent) "Active" else "Select", emphasis = isCurrent) {
                        tvTask({ applyTvSurroundOutputMode(mode) }) {
                            report("Set TV Digital Surround Output to $title.", NoticeTone.SUCCESS)
                            loadState()
                        }
                    }, LinearLayout.LayoutParams(BridgeActivity.WRAP, BridgeActivity.WRAP))
                }
                card.addView(rowView)
                host.addView(card, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
                    bottomMargin = px(8)
                })
            }

            // 2. Native TV Lip-Sync, DRC & Equalizer Settings Card
            val syncCard = outlinedCard(field, radius = 18, stroke = 1)
            val top = row().apply {
                gravity = Gravity.CENTER_VERTICAL
                addView(
                    text("Lip-Sync Delay, DRC & Dialog EQ", 15, bold = true),
                    LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f)
                )
                addView(compatPill("TV Settings", CompatTone.PARTIAL))
            }
            syncCard.addView(top)
            syncCard.addView(text(
                "Hardware HDMI/Bluetooth audio delay (ms), Night Dynamic Range Compression, and Dialog Enhancer DSP are controlled directly by your TV's vendor audio HAL inside TV Sound Settings.",
                12,
                muted
            ).apply {
                setPadding(0, px(4), 0, px(10))
                setLineSpacing(px(2).toFloat(), 1f)
            })

            syncCard.addView(button("Open TV Native Sound & Lip-Sync Settings", emphasis = true) {
                tvTask({
                    command("am start --user 0 -a android.settings.SOUND_SETTINGS >/dev/null 2>&1 || am start --user 0 -a android.settings.SETTINGS >/dev/null 2>&1 || true")
                }) {
                    report("Opened TV Sound Settings for hardware lip-sync, DRC & equalizer controls.", NoticeTone.SUCCESS)
                }
            })
            syncCard.addView(button("Pulse TV Audio & Visual Volume HUD (Lip-Sync Check)") {
                tvTask({ triggerLipSyncFlashAndClickOnTv() }) {
                    report("Triggered TV volume HUD & audio pulse so you can gauge speaker/headphone delay.", NoticeTone.INFO)
                }
            }, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { topMargin = px(8) })
            host.addView(syncCard, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
                topMargin = px(6)
                bottomMargin = px(14)
            })
        }
    }

    loadState()
}
