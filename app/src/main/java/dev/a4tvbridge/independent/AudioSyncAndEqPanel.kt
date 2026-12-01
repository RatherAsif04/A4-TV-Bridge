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
    command("cmd media_session dispatch volume 0 2>/dev/null || input keyevent 24; input keyevent 25")
}

internal fun BridgeActivity.audioSyncAndEqPage() {
    val owner = content
    enablePullToRefresh { refresh() }
    pageHeader(
        "Audio Lip-Sync Delay & Dialog Enhancer",
        "Fix HDMI soundbar / Bluetooth headphone lip-sync delay (-100ms to +300ms) and apply Clear Voice or Night DRC presets"
    )

    val host = column()
    host.addView(text("Reading TV digital audio delay & sound processing flags…", 13, muted).apply {
        setPadding(px(4), px(6), px(4), px(6))
    })
    content.addView(host)

    fun loadState() {
        tvTask({ readAudioSyncAndEqState() }) { st ->
            if (content !== owner) return@tvTask
            host.removeAllViews()

            // 1. HDMI / Bluetooth Lip-Sync Audio Delay Card
            val syncCard = outlinedCard(field, radius = 18, stroke = 1)
            val top = row().apply {
                gravity = Gravity.CENTER_VERTICAL
                addView(text("HDMI & Bluetooth Lip-Sync Offset", 16, bold = true),
                    LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f))
                val sign = if (st.audioDelayMs > 0) "+" else ""
                addView(text("$sign${st.audioDelayMs} ms", 12, accent, bold = true).apply {
                    typeface = monoTypeface
                    background = card(tint, 9, outlined = false)
                    setPadding(px(10), px(4), px(10), px(4))
                })
            }
            syncCard.addView(top)
            syncCard.addView(text(
                "Adjust digital audio output delay if voices on your TV screen don't match your soundbar, eARC receiver, or Bluetooth headphones.",
                12,
                muted
            ).apply { setPadding(0, px(4), 0, px(10)) })

            fun setDelay(nextMs: Int) {
                val target = nextMs.coerceIn(-150, 350)
                tvTask({ applyTvAudioDelayMs(target) }) {
                    report("TV audio lip-sync offset set to ${target} ms.", NoticeTone.SUCCESS)
                    loadState()
                }
            }

            // Step Controls: -25ms | 0ms Reset | +25ms | +50ms
            val stepRow = row()
            listOf(
                "−25 ms" to (st.audioDelayMs - 25),
                "0 ms Reset" to 0,
                "+25 ms" to (st.audioDelayMs + 25),
                "+50 ms" to (st.audioDelayMs + 50)
            ).forEachIndexed { idx, (label, targetMs) ->
                stepRow.addView(button(label, emphasis = idx == 2) {
                    setDelay(targetMs)
                }, LinearLayout.LayoutParams(0, px(44), 1f).apply {
                    if (idx > 0) marginStart = px(6)
                })
            }
            syncCard.addView(stepRow, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
                bottomMargin = px(8)
            })

            // Common Soundbar / Bluetooth Delay Presets
            val presetRow = row()
            listOf(0, 40, 80, 120, 180).forEachIndexed { idx, ms ->
                presetRow.addView(button("${ms}ms", emphasis = st.audioDelayMs == ms && ms > 0) {
                    setDelay(ms)
                }, LinearLayout.LayoutParams(0, px(40), 1f).apply {
                    if (idx > 0) marginStart = px(5)
                })
            }
            syncCard.addView(presetRow, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
                bottomMargin = px(8)
            })

            syncCard.addView(button("Pulse TV Audio & Visual Volume HUD (Lip-Sync Check)") {
                tvTask({ triggerLipSyncFlashAndClickOnTv() }) {
                    report("Triggered TV volume HUD & audio pulse for lip-sync check.", NoticeTone.INFO)
                }
            })
            host.addView(syncCard, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
                bottomMargin = px(14)
            })

            // 2. TV Audio Equalizer, Dialog Boost & DRC Presets
            host.addView(sectionLabel("TV Audio Equalizer & Dialog Enhancer Presets"),
                LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(6) })

            TvAudioSoundPreset.entries.forEach { preset ->
                val isCurrent = st.surroundOutputMode == preset.surroundMode &&
                    st.drcMode == preset.drcMode &&
                    st.dialogEnhancerEnabled == (preset.dialogEnhancer == 1)
                val card = outlinedCard(surfaceElevated, radius = 16, stroke = 1)
                val rowView = row().apply {
                    gravity = Gravity.CENTER_VERTICAL
                    val col = column().apply {
                        addView(text(preset.title, 14, bold = true))
                        addView(text(preset.subtitle, 11, muted).apply { setPadding(0, px(2), 0, 0) })
                    }
                    addView(col, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f).apply { marginEnd = px(8) })
                    addView(button(if (isCurrent) "Active" else "Apply", emphasis = !isCurrent && preset == TvAudioSoundPreset.CLEAR_VOICE_DIALOG) {
                        tvTask({ applyTvAudioSoundPreset(preset) }) {
                            report("Applied ${preset.title} on TV.", NoticeTone.SUCCESS)
                            loadState()
                        }
                    }, LinearLayout.LayoutParams(BridgeActivity.WRAP, px(40)))
                }
                card.addView(rowView)
                host.addView(card, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
                    bottomMargin = px(8)
                })
            }
        }
    }

    loadState()
}
