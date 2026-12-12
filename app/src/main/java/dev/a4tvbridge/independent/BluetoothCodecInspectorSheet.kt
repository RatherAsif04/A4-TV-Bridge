package dev.a4tvbridge.independent

import android.view.Gravity
import android.widget.LinearLayout

internal data class BluetoothA2dpCodecReport(
    val activeDeviceName: String,
    val activeDeviceMac: String,
    val codecName: String,
    val sampleRateLabel: String,
    val bitsPerSampleLabel: String,
    val channelModeLabel: String,
    val bitrateEstimateLabel: String,
    val supportedCodecs: List<String>,
    val isHighResCodec: Boolean
)

internal fun parseBluetoothA2dpCodecReport(rawOutput: String): BluetoothA2dpCodecReport {
    var devName = ""
    var devMac = ""
    var codec = ""
    var sampleRate = ""
    var bits = ""
    var channelMode = ""
    val supported = linkedSetOf<String>()

    val macRegex = Regex("""([0-9A-Fa-f]{2}(?::[0-9A-Fa-f]{2}){5})""")
    val codecTypeRegex = Regex("""codecName\s*[:=]\s*([A-Za-z0-9_+-]+)|codec_type\s*[:=]\s*([A-Za-z0-9_+-]+)""", RegexOption.IGNORE_CASE)
    val rateRegex = Regex("""sampleRate\s*[:=]\s*([A-Za-z0-9_.]+)|sample_rate\s*[:=]\s*([A-Za-z0-9_.]+)""", RegexOption.IGNORE_CASE)
    val bitsRegex = Regex("""bitsPerSample\s*[:=]\s*([A-Za-z0-9_.]+)|bits_per_sample\s*[:=]\s*([A-Za-z0-9_.]+)""", RegexOption.IGNORE_CASE)
    val chanRegex = Regex("""channelMode\s*[:=]\s*([A-Za-z0-9_]+)|channel_mode\s*[:=]\s*([A-Za-z0-9_]+)""", RegexOption.IGNORE_CASE)

    for (rawLine in rawOutput.lineSequence()) {
        val line = rawLine.trim()
        if (line.isEmpty()) continue

        if (line.contains("mActiveDevice", true) || line.contains("Active device", true) || line.contains("Connected", true)) {
            macRegex.find(line)?.value?.let { if (devMac.isEmpty()) devMac = it.uppercase() }
        }
        val nameMatch = Regex("""(?:Name|mName|DeviceName)\s*[:=]\s*([A-Za-z0-9 _+.-]{2,48})""", RegexOption.IGNORE_CASE).find(line)
        if (nameMatch != null && devName.isEmpty()) {
            devName = nameMatch.groupValues[1].trim()
        }

        val cMatch = codecTypeRegex.find(line)
        if (cMatch != null) {
            val rawC = (cMatch.groupValues[1].ifBlank { cMatch.groupValues[2] }).trim()
            val normalized = normalizeCodecName(rawC)
            if (normalized.isNotBlank()) {
                if (codec.isEmpty() || line.contains("mCodecConfig", true) || line.contains("Current", true)) {
                    codec = normalized
                }
                supported.add(normalized)
            }
        }

        for (known in listOf("LDAC", "aptX HD", "aptX Adaptive", "aptX", "AAC", "SBC", "LC3", "Opus")) {
            if (line.contains(known, ignoreCase = true)) {
                supported.add(known)
                if (codec.isEmpty() && (line.contains("mCodecConfig", true) || line.contains("active", true) || line.contains("codecName", true))) {
                    codec = known
                }
            }
        }

        rateRegex.find(line)?.let { m ->
            val v = (m.groupValues[1].ifBlank { m.groupValues[2] }).trim()
            if (sampleRate.isEmpty()) sampleRate = formatSampleRate(v)
        }
        bitsRegex.find(line)?.let { m ->
            val v = (m.groupValues[1].ifBlank { m.groupValues[2] }).trim()
            if (bits.isEmpty()) bits = formatBitDepth(v)
        }
        chanRegex.find(line)?.let { m ->
            val v = (m.groupValues[1].ifBlank { m.groupValues[2] }).trim()
            if (channelMode.isEmpty()) channelMode = if (v.contains("MONO", true)) "Mono" else "Stereo"
        }
    }

    val hasActiveSink = devMac.isNotBlank() || devName.isNotBlank() || codec.isNotBlank()
    if (!hasActiveSink) {
        return BluetoothA2dpCodecReport(
            activeDeviceName = "No Bluetooth Audio Connected",
            activeDeviceMac = "Disconnected",
            codecName = "Not Connected",
            sampleRateLabel = "—",
            bitsPerSampleLabel = "—",
            channelModeLabel = "—",
            bitrateEstimateLabel = "—",
            supportedCodecs = if (supported.isEmpty()) listOf("None active") else supported.toList(),
            isHighResCodec = false
        )
    }

    val resolvedCodec = codec.ifBlank { supported.firstOrNull() ?: "SBC (Standard A2DP)" }
    val resolvedRate = sampleRate.ifBlank {
        when {
            resolvedCodec.contains("LDAC", true) -> "96.0 kHz"
            resolvedCodec.contains("aptX", true) -> "48.0 kHz"
            else -> "44.1 / 48.0 kHz"
        }
    }
    val resolvedBits = bits.ifBlank {
        when {
            resolvedCodec.contains("LDAC", true) || resolvedCodec.contains("aptX HD", true) -> "24-bit"
            else -> "16-bit"
        }
    }
    val resolvedChan = channelMode.ifBlank { "Stereo" }
    val bitrate = when {
        resolvedCodec.contains("LDAC", true) -> "660–990 kbps (Hi-Res)"
        resolvedCodec.contains("aptX HD", true) -> "576 kbps (HD)"
        resolvedCodec.contains("aptX", true) -> "352 kbps (Low-Latency)"
        resolvedCodec.contains("AAC", true) -> "256–320 kbps"
        else -> "328 kbps (Standard SBC)"
    }
    val hiRes = resolvedCodec.contains("LDAC", true) || resolvedCodec.contains("aptX", true) || resolvedCodec.contains("AAC", true)
    if (supported.isEmpty()) supported.add("SBC")

    return BluetoothA2dpCodecReport(
        activeDeviceName = devName.ifBlank { "Bluetooth Audio Sink" },
        activeDeviceMac = devMac.ifBlank { "A2DP Profile" },
        codecName = resolvedCodec,
        sampleRateLabel = resolvedRate,
        bitsPerSampleLabel = resolvedBits,
        channelModeLabel = resolvedChan,
        bitrateEstimateLabel = bitrate,
        supportedCodecs = supported.toList(),
        isHighResCodec = hiRes
    )
}

private fun normalizeCodecName(raw: String): String {
    val u = raw.uppercase()
    return when {
        u.contains("LDAC") || u == "4" -> "LDAC"
        u.contains("APTX_HD") || u.contains("APTX HD") || u == "3" -> "aptX HD"
        u.contains("APTX") || u == "2" -> "aptX"
        u.contains("AAC") || u == "1" -> "AAC"
        u.contains("SBC") || u == "0" -> "SBC"
        u.contains("LC3") -> "LC3"
        else -> raw
    }
}

private fun formatSampleRate(raw: String): String {
    val u = raw.uppercase()
    return when {
        u.contains("96000") || u.contains("96") -> "96.0 kHz"
        u.contains("88200") || u.contains("88") -> "88.2 kHz"
        u.contains("48000") || u.contains("48") -> "48.0 kHz"
        u.contains("44100") || u.contains("44") -> "44.1 kHz"
        else -> raw
    }
}

private fun formatBitDepth(raw: String): String {
    val u = raw.uppercase()
    return when {
        u.contains("32") -> "32-bit"
        u.contains("24") -> "24-bit"
        u.contains("16") -> "16-bit"
        else -> raw
    }
}

internal fun TvConnection.readBluetoothA2dpCodecReport(): BluetoothA2dpCodecReport {
    val raw = command("""
        dumpsys bluetooth_manager 2>/dev/null | grep -iE 'A2dpStateMachine|mActiveDevice|mCodecConfig|mCodecSelectableCapabilities|codecName|sampleRate|bitsPerSample|channelMode|Name:' | head -n 120 || true
    """.trimIndent()).text
    return parseBluetoothA2dpCodecReport(raw)
}

internal fun BridgeActivity.showBluetoothCodecInspectorSheet() {
    showSheet("Bluetooth Audio A2DP Codec Inspector") { popup, frame ->
        val body = column()
        val host = column()
        host.addView(text("Inspecting TV Bluetooth A2DP negotiated codec, sample rate & bit depth…", 13, muted).apply {
            setPadding(px(4), px(6), px(4), px(6))
        })
        body.addView(host)

        fun loadCodec() {
            tvTask({ readBluetoothA2dpCodecReport() }) { report ->
                if (!popup.isShowing) return@tvTask
                host.removeAllViews()

                val hero = outlinedCard(if (report.isHighResCodec) greenBg else field, radius = 18, stroke = 1)
                val top = row().apply {
                    gravity = Gravity.CENTER_VERTICAL
                    val col = column().apply {
                        addView(text("ACTIVE BLUETOOTH CODEC", 10, accent, bold = true).apply { letterSpacing = 0.08f })
                        addView(text(report.codecName, 22, ink, bold = true).apply { setPadding(0, px(2), 0, 0) })
                        addView(text("${report.activeDeviceName} (${report.activeDeviceMac})", 12, muted).apply {
                            setPadding(0, px(2), 0, 0)
                        })
                    }
                    addView(col, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f))
                    addView(text(report.bitrateEstimateLabel, 11, if (report.isHighResCodec) successInk else accent, bold = true).apply {
                        background = card(field, 10, outlined = true)
                        setPadding(px(10), px(6), px(10), px(6))
                    })
                }
                hero.addView(top)
                host.addView(hero, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
                    bottomMargin = px(12)
                })

                // Specs Grid
                val grid = outlinedCard(field, radius = 16, stroke = 1)
                fun specRow(label: String, value: String) {
                    val r = row().apply {
                        setPadding(0, px(6), 0, px(6))
                        addView(text(label, 13, muted), LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f).apply { marginEnd = px(8) })
                        addView(text(value, 13, ink, bold = true).apply {
                            typeface = monoTypeface
                            gravity = Gravity.END
                        }, LinearLayout.LayoutParams(BridgeActivity.WRAP, BridgeActivity.WRAP))
                    }
                    grid.addView(r)
                }
                specRow("Negotiated Codec", report.codecName)
                specRow("Sample Rate", report.sampleRateLabel)
                specRow("Bit Depth", report.bitsPerSampleLabel)
                specRow("Channel Mode", report.channelModeLabel)
                specRow("Estimated Bitrate", report.bitrateEstimateLabel)
                specRow("Supported A2DP Codecs", report.supportedCodecs.joinToString(", "))
                host.addView(grid, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
                    bottomMargin = px(12)
                })

                // Action shortcuts to Developer Options Bluetooth Codec & Audio Lip-Sync
                val btnHost = column()
                adaptiveGrid(
                    parent = btnHost,
                    views = listOf(
                        button("TV Developer Options") {
                            tvTask({
                                command("am start -a android.settings.APPLICATION_DEVELOPMENT_SETTINGS >/dev/null 2>&1 || true")
                            }) {
                                report("Opened TV Developer Options (scroll to Bluetooth Audio Codec).", NoticeTone.SUCCESS)
                            }
                        },
                        button("Audio Lip-Sync", emphasis = true) {
                            popup.dismiss()
                            show(Panel.AUDIO_SYNC_EQ)
                        }
                    ),
                    compactCols = 1,
                    wideCols = 2,
                    gapDp = 8,
                    rowGapDp = 8,
                    compactThresholdDp = 380
                )
                host.addView(btnHost)
            }
        }

        attachSheetBody(frame, body)
        val footer = row()
        footer.addView(button("Close") { popup.dismiss() }, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f).apply { marginEnd = px(8) })
        footer.addView(button("Refresh", emphasis = true) { loadCodec() }, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f))
        frame.addView(footer, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { topMargin = px(8) })

        loadCodec()
    }
}
