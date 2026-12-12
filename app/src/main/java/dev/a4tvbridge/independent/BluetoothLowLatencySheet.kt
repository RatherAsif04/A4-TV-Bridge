package dev.a4tvbridge.independent

import android.view.Gravity
import android.widget.LinearLayout

internal data class BtAudioLatencyState(
    val a2dpOffloadDisabled: Boolean,
    val btAbsoluteVolumeDisabled: Boolean,
    val activeSinkCodec: String,
    val reportedLatencyMs: Int?,
    val connectedDevice: String
)

internal fun parseBtAudioLatencyState(rawOutput: String): BtAudioLatencyState {
    var offloadDisabled = false
    var absVolDisabled = false
    var codec = "Unknown / Speaker"
    var latencyMs: Int? = null
    var device = "No active A2DP sink"

    for (rawLine in rawOutput.lineSequence()) {
        val line = rawLine.trim()
        when {
            line.startsWith("offload_disabled=") -> {
                val v = line.substringAfter('=', "").trim()
                offloadDisabled = v == "true" || v == "1"
            }
            line.startsWith("abs_vol_disabled=") -> {
                val v = line.substringAfter('=', "").trim()
                absVolDisabled = v == "true" || v == "1"
            }
            line.startsWith("codec=") -> {
                val v = line.substringAfter('=', "").trim()
                if (v.isNotEmpty() && v != "null") codec = v
            }
            line.startsWith("latency_ms=") -> {
                latencyMs = line.substringAfter('=', "").trim().toIntOrNull()
            }
            line.startsWith("device=") -> {
                val v = line.substringAfter('=', "").trim()
                if (v.isNotEmpty() && v != "null") device = v
            }
        }
    }
    return BtAudioLatencyState(
        a2dpOffloadDisabled = offloadDisabled,
        btAbsoluteVolumeDisabled = absVolDisabled,
        activeSinkCodec = codec,
        reportedLatencyMs = latencyMs,
        connectedDevice = device
    )
}

internal fun TvConnection.readBtAudioLatencyState(): BtAudioLatencyState {
    val raw = command("""
        echo "offload_disabled=${'$'}(getprop persist.bluetooth.a2dp_offload.disabled 2>/dev/null)"
        echo "abs_vol_disabled=${'$'}(getprop persist.bluetooth.disableabsvol 2>/dev/null)"
        BT=${'$'}(dumpsys bluetooth_manager 2>/dev/null)
        DEV=${'$'}(printf "%s\n" "${'$'}BT" | grep -iE "mActiveDevice:|ActiveDevice:" | head -n 1 | sed 's/.*://')
        echo "device=${'$'}DEV"
        CODEC=${'$'}(printf "%s\n" "${'$'}BT" | grep -iE "codecType:|mCodecConfig" | head -n 1 | grep -oE "SBC|AAC|APTX_HD|APTX|LDAC|LC3" | head -n 1)
        echo "codec=${'$'}CODEC"
        LAT=${'$'}(dumpsys media.audio_flinger 2>/dev/null | grep -iE "bluetooth|a2dp" -A 8 | grep -i "latency" | grep -oE "[0-9]+" | head -n 1)
        echo "latency_ms=${'$'}LAT"
    """.trimIndent()).text
    return parseBtAudioLatencyState(raw)
}

internal fun TvConnection.setBtA2dpOffloadDisabled(disabled: Boolean): Boolean {
    val value = if (disabled) "true" else "false"
    val res = runAsRoot("""
        setprop persist.bluetooth.a2dp_offload.disabled $value 2>/dev/null
        getprop persist.bluetooth.a2dp_offload.disabled 2>/dev/null
    """.trimIndent()).text.trim()
    return res.equals(value, ignoreCase = true)
}

internal fun TvConnection.setBtAbsoluteVolumeDisabled(disabled: Boolean): Boolean {
    val value = if (disabled) "true" else "false"
    val res = runAsRoot("""
        setprop persist.bluetooth.disableabsvol $value 2>/dev/null
        getprop persist.bluetooth.disableabsvol 2>/dev/null
    """.trimIndent()).text.trim()
    return res.equals(value, ignoreCase = true)
}

internal fun BridgeActivity.showBluetoothLowLatencySheet() {
    if (connection == null) return
    showSheet("Private Listening & BT Latency Tuner", icon = Mark.HEADPHONES) { popup, frame ->
        val body = column()
        capabilityBanner(TvFeature.BT_LATENCY)?.let { banner ->
            body.addView(banner, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
                bottomMargin = px(10)
            })
        }
        val host = column()
        host.addView(text("Inspecting TV Bluetooth A2DP offload & AudioFlinger buffer delay…", 13, muted).apply {
            setPadding(px(4), px(8), px(4), px(8))
        })
        body.addView(host)

        fun loadLatency() {
            tvTask({ readBtAudioLatencyState() }) { st ->
                if (!popup.isShowing) return@tvTask
                host.removeAllViews()

                val statusCard = outlinedCard(field, radius = 16, stroke = 1)
                statusCard.addView(text("ACTIVE PRIVATE LISTENING PIPELINE", 10, dim, bold = true).apply {
                    letterSpacing = 0.08f
                })
                statusCard.addView(text(st.connectedDevice, 15, bold = true).apply {
                    setPadding(0, px(4), 0, px(2))
                })
                val latLabel = st.reportedLatencyMs?.let { "${it} ms AudioFlinger buffer" } ?: "Buffer latency N/A"
                statusCard.addView(text("Codec: ${st.activeSinkCodec} · $latLabel", 12, accent, bold = true))
                host.addView(statusCard, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
                    bottomMargin = px(10)
                })

                val offloadCard = outlinedCard(surfaceElevated, radius = 16, stroke = 1)
                offloadCard.addView(text("A2DP Hardware Offload Toggle", 14, bold = true))
                offloadCard.addView(text(
                    if (st.a2dpOffloadDisabled) "Offload Disabled (Software stack active — reduces lip-sync stutter on some SoCs)"
                    else "Offload Enabled (Default hardware DSP path)",
                    12,
                    muted
                ).apply { setPadding(0, px(3), 0, px(8)) })
                offloadCard.addView(button(
                    if (st.a2dpOffloadDisabled) "Restore Hardware A2DP Offload" else "Switch to Low-Jitter Software A2DP",
                    emphasis = !st.a2dpOffloadDisabled
                ) {
                    val next = !st.a2dpOffloadDisabled
                    tvTask({ setBtA2dpOffloadDisabled(next) }) { ok ->
                        if (ok) {
                            report("Updated A2DP offload property. Reconnect earbuds or reboot TV if needed.", NoticeTone.SUCCESS)
                        } else {
                            report("Blocked by Android TV SELinux (non-rooted ADB cannot change persist.bluetooth.*). Use TV Developer Options below.", NoticeTone.INFO)
                        }
                        loadLatency()
                    }
                })
                host.addView(offloadCard, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
                    bottomMargin = px(10)
                })

                val volCard = outlinedCard(surfaceElevated, radius = 16, stroke = 1)
                volCard.addView(text("Bluetooth Absolute Volume Sync", 14, bold = true))
                volCard.addView(text(
                    if (st.btAbsoluteVolumeDisabled) "Independent Volume Active — adjust TV & headphone steps separately"
                    else "Synced Volume — TV remote jumps Bluetooth earbuds in large steps",
                    12,
                    muted
                ).apply { setPadding(0, px(3), 0, px(8)) })
                volCard.addView(button(
                    if (st.btAbsoluteVolumeDisabled) "Re-Enable Absolute Volume" else "Enable Fine Independent Headphone Volume"
                ) {
                    val next = !st.btAbsoluteVolumeDisabled
                    tvTask({ setBtAbsoluteVolumeDisabled(next) }) { ok ->
                        if (ok) {
                            report("Updated Bluetooth Absolute Volume flag.", NoticeTone.SUCCESS)
                        } else {
                            report("Blocked by Android TV SELinux on non-rooted TVs. Toggle 'Disable absolute volume' inside TV Developer Options.", NoticeTone.INFO)
                        }
                        loadLatency()
                    }
                })
                host.addView(volCard, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
                    bottomMargin = px(10)
                })

                val quickBtns = listOf(
                    button("TV Developer Options", emphasis = true) {
                        tvTask({
                            command("am start --user 0 -a android.settings.APPLICATION_DEVELOPMENT_SETTINGS >/dev/null 2>&1 || am start --user 0 -a android.settings.SETTINGS >/dev/null 2>&1 || true")
                        }) {
                            report("Opened TV Developer Options for Bluetooth A2DP offload & Absolute Volume toggles.", NoticeTone.SUCCESS)
                        }
                    },
                    button("Audio Lip-Sync Page") {
                        popup.dismiss()
                        show(Panel.AUDIO_SYNC_EQ)
                    },
                    button("Bluetooth Switcher") {
                        popup.dismiss()
                        showBluetoothAudioSheet()
                    }
                )
                adaptiveGrid(host, quickBtns, compactCols = 1, wideCols = 2, gapDp = 8, rowGapDp = 8, compactThresholdDp = 380)
            }
        }

        attachSheetBody(frame, body)
        val footer = row()
        footer.addView(button("Close") { popup.dismiss() }, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f).apply { marginEnd = px(8) })
        footer.addView(button("Refresh", emphasis = true) { loadLatency() }, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f))
        frame.addView(footer, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { topMargin = px(8) })
        loadLatency()
    }
}
