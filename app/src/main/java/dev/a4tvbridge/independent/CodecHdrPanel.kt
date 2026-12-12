package dev.a4tvbridge.independent

import android.content.Intent
import android.graphics.Color
import android.view.Gravity
import android.widget.LinearLayout

internal data class CodecCapabilityItem(
    val name: String,
    val subtitle: String,
    val supported: Boolean,
    val detailBadge: String
)

internal data class TvCodecHdrReport(
    val hdrCapabilities: List<CodecCapabilityItem>,
    val videoCodecs: List<CodecCapabilityItem>,
    val audioCodecs: List<CodecCapabilityItem>,
    val surroundOutputMode: Int, // 0=Auto, 1=Never(Stereo), 2=Always
    val maxDisplayMode: String
) {
    val supportedHdrCount: Int get() = hdrCapabilities.count { it.supported }
    val supportedVideoCount: Int get() = videoCodecs.count { it.supported }
    val supportedAudioCount: Int get() = audioCodecs.count { it.supported }
}

internal fun parseCodecAndHdrCapabilities(raw: String): TvCodecHdrReport {
    val lower = raw.lowercase()

    // Check HDR types from dumpsys display (1=Dolby Vision, 2=HDR10, 3=HLG, 4=HDR10+)
    val hdrTypesLine = Regex("""(?:supportedHdrTypes|mSupportedHdrTypes|hdrCapabilities)[^\n]*\[([0-9,\s]+)]""", RegexOption.IGNORE_CASE)
        .find(raw)?.groupValues?.get(1).orEmpty()
    val hdrTypeNums = hdrTypesLine.split(',').mapNotNull { it.trim().toIntOrNull() }.toSet()

    val hasDolbyVision = 1 in hdrTypeNums ||
        "dolby_vision" in lower ||
        "dolby.vision" in lower ||
        "dvhe" in lower ||
        "dvh1" in lower
    val hasHdr10 = 2 in hdrTypeNums ||
        "hdr10" in lower ||
        "hdr_10" in lower
    val hasHlg = 3 in hdrTypeNums ||
        "hlg" in lower
    val hasHdr10Plus = 4 in hdrTypeNums ||
        "hdr10_plus" in lower ||
        "hdr10plus" in lower ||
        "hdr10+" in lower

    val hdrList = listOf(
        CodecCapabilityItem(
            "Dolby Vision",
            "Dynamic metadata 12-bit HDR (Netflix, Disney+, Jellyfin)",
            hasDolbyVision,
            if (hasDolbyVision) "Supported" else "Not Advertised"
        ),
        CodecCapabilityItem(
            "HDR10+",
            "Dynamic metadata HDR (Prime Video, Samsung/TCL/Hisense)",
            hasHdr10Plus,
            if (hasHdr10Plus) "Supported" else "Not Advertised"
        ),
        CodecCapabilityItem(
            "HDR10 (Static PQ)",
            "Standard 10-bit UHD HDR10 (SMPTE ST 2084)",
            hasHdr10,
            if (hasHdr10) "Supported" else "SDR Only"
        ),
        CodecCapabilityItem(
            "HLG (Hybrid Log-Gamma)",
            "Live broadcast & YouTube 4K HDR",
            hasHlg,
            if (hasHlg) "Supported" else "Not Advertised"
        )
    )

    val hasHwAv1 = Regex("""(?:omx|c2)\.(?!android\.)[a-z0-9_.-]*av1""", RegexOption.IGNORE_CASE).containsMatchIn(raw)
    val hasSwAv1 = "av1" in lower || "av01" in lower
    val hasHwHevc = Regex("""(?:omx|c2)\.(?!android\.)[a-z0-9_.-]*(?:hevc|h265)""", RegexOption.IGNORE_CASE).containsMatchIn(raw) || "hevc" in lower
    val hasHwVp9 = Regex("""(?:omx|c2)\.(?!android\.)[a-z0-9_.-]*vp9""", RegexOption.IGNORE_CASE).containsMatchIn(raw) || "vp9" in lower

    val hasAvc = "avc" in lower || "h264" in lower || "h.264" in lower || hasHwHevc || hasHwVp9

    val videoList = listOf(
        CodecCapabilityItem(
            "AV1 4K Decoder",
            "Next-gen royalty-free codec for YouTube, SmartTube & Netflix",
            hasHwAv1 || hasSwAv1,
            when {
                hasHwAv1 -> "Hardware SoC"
                hasSwAv1 -> "Software Only"
                else -> "Unavailable"
            }
        ),
        CodecCapabilityItem(
            "HEVC / H.265 (10-bit)",
            "4K Blu-ray remuxes, Jellyfin, Kodi & Nova Player",
            hasHwHevc,
            if (hasHwHevc) "Hardware SoC" else "Software"
        ),
        CodecCapabilityItem(
            "VP9 Profile 2 (HDR)",
            "YouTube & SmartTube 4K 60fps HDR streams",
            hasHwVp9,
            if (hasHwVp9) "Hardware SoC" else "Software"
        ),
        CodecCapabilityItem(
            "AVC / H.264 High Profile",
            "Universal 1080p/4K broadcast & streaming video",
            hasAvc,
            if (hasAvc) "Hardware SoC" else "Not Reported"
        )
    )

    val audioSection = if ("__codecs" in lower || "__audio" in lower) {
        lower.substringAfter("__codecs", "")
    } else {
        lower
    }
    val hasAtmos = "eac3-joc" in audioSection || "eac3_joc" in audioSection || "atmos" in audioSection || "joc" in audioSection
    val hasEac3 = hasAtmos || "eac3" in audioSection || "e-ac3" in audioSection || "ac3" in audioSection || "ac-3" in audioSection
    val hasDts = "dts" in audioSection
    val hasOpusFlac = "opus" in audioSection || "flac" in audioSection

    val audioList = listOf(
        CodecCapabilityItem(
            "Dolby Atmos (E-AC3-JOC)",
            "Spatial object audio over HDMI ARC / eARC",
            hasAtmos,
            if (hasAtmos) "Supported" else "Not Detected"
        ),
        CodecCapabilityItem(
            "Dolby Digital Plus (E-AC3 / AC3)",
            "5.1 & 7.1 surround sound for streaming & local movies",
            hasEac3,
            if (hasEac3) "Supported" else "PCM Stereo"
        ),
        CodecCapabilityItem(
            "DTS / DTS-HD Passthrough",
            "Blu-ray & MKV surround passthrough",
            hasDts,
            if (hasDts) "Supported" else "Transcode / PCM"
        ),
        CodecCapabilityItem(
            "FLAC / Opus Lossless Audio",
            "High-resolution music & SmartTube Opus 251 audio",
            hasOpusFlac,
            if (hasOpusFlac) "Supported" else "Not Detected"
        )
    )

    val surroundMode = raw.substringAfter("__surround", "")
        .substringBefore("__")
        .lineSequence()
        .map { it.trim() }
        .firstOrNull { it.isNotEmpty() }
        ?.toIntOrNull()
        ?.coerceIn(0, 3) ?: 0

    val modeMatch = Regex("""width=(\d+),\s*height=(\d+),\s*fps=([0-9.]+)""").findAll(raw)
        .map { m ->
            val w = m.groupValues[1].toIntOrNull() ?: 0
            val h = m.groupValues[2].toIntOrNull() ?: 0
            val fps = m.groupValues[3].toFloatOrNull() ?: 60f
            Triple(w, h, fps)
        }
        .maxByOrNull { it.first * it.second }

    val maxModeStr = if (modeMatch != null && modeMatch.first > 0) {
        "${modeMatch.first}×${modeMatch.second} @ ${modeMatch.third.toInt()}Hz"
    } else {
        "Unknown (EDID not reported)"
    }

    return TvCodecHdrReport(
        hdrCapabilities = hdrList,
        videoCodecs = videoList,
        audioCodecs = audioList,
        surroundOutputMode = surroundMode,
        maxDisplayMode = maxModeStr
    )
}

internal fun TvConnection.readCodecAndHdrCapabilities(): TvCodecHdrReport {
    val raw = command("""
        echo __display
        dumpsys display 2>/dev/null | grep -iE 'supportedHdrTypes|mSupportedHdrTypes|hdrCapabilities|DisplayModeRecord|DOLBY_VISION|HDR10|HLG' | head -n 80 || true
        echo __codecs
        dumpsys media.player 2>/dev/null | grep -iE 'omx\.|c2\.|av1|hevc|vp9|avc|h264|eac3|ac3|dts|atmos|opus|flac' | head -n 160 || true
        grep -iE 'omx\.|c2\.|av1|hevc|vp9|avc|h264|eac3|ac3|dts|opus|flac' /vendor/etc/media_codecs*.xml /etc/media_codecs*.xml 2>/dev/null | head -n 160 || true
        echo __audio
        dumpsys audio 2>/dev/null | grep -iE 'ENCODED_SURROUND|AC3|EAC3|DTS|ATMOS|HDMI' | head -n 60 || true
        echo __surround
        settings get global encoded_surround_output 2>/dev/null || echo 0
    """.trimIndent()).text
    return parseCodecAndHdrCapabilities(raw)
}

internal fun TvConnection.setSurroundPassthroughMode(mode: Int) {
    require(mode in 0..2) { "Invalid surround output mode." }
    command("settings put global encoded_surround_output $mode")
}

internal fun BridgeActivity.codecHdrPage() {
    val tv = connection ?: return
    val owner = content
    enablePullToRefresh { refresh() }
    pageHeader(
        "4K HDR & Audio Codec Inspector",
        "Check hardware support for Dolby Vision, HDR10+, AV1, HEVC 10-bit, Dolby Atmos & HDMI passthrough"
    )

    val host = column()
    host.addView(text("Inspecting TV HDR & codec hardware…", 13, muted).apply { setPadding(px(4), px(6), px(4), px(6)) })
    content.addView(host)

    fun loadReport() {
        tvTask({ readCodecAndHdrCapabilities() }) { report ->
            if (content !== owner) return@tvTask
            host.removeAllViews()

            // Summary Hero Card
            val hero = outlinedCard(field, radius = 18, stroke = 1)
            hero.addView(text("${tvTitle() ?: tv.model} · Max Mode ${report.maxDisplayMode}", 16, bold = true))
            val kpiSub = "HDR Formats: ${report.supportedHdrCount}/${report.hdrCapabilities.size} · Video Codecs: ${report.supportedVideoCount}/${report.videoCodecs.size} · Audio: ${report.supportedAudioCount}/${report.audioCodecs.size}"
            hero.addView(text(kpiSub, 12, accent, bold = true).apply { setPadding(0, px(4), 0, px(10)) })

            val shareBtn = button("Share Codec & HDR Report") {
                val shareText = buildString {
                    appendLine("A4 TV Bridge — 4K HDR & Codec Report (${tvTitle() ?: tv.model})")
                    appendLine("Max Display Mode: ${report.maxDisplayMode}")
                    appendLine("\n[HDR Formats]")
                    report.hdrCapabilities.forEach { appendLine("- ${it.name}: ${it.detailBadge}") }
                    appendLine("\n[Hardware Video Decoders]")
                    report.videoCodecs.forEach { appendLine("- ${it.name}: ${it.detailBadge}") }
                    appendLine("\n[Audio & Surround]")
                    report.audioCodecs.forEach { appendLine("- ${it.name}: ${it.detailBadge}") }
                }
                startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_TEXT, shareText)
                }, "Share 4K HDR & Codec Report"))
            }
            hero.addView(shareBtn, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP))
            host.addView(hero, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(14) })

            // HDMI Surround Passthrough Mode Switcher
            host.addView(sectionLabel("HDMI Surround & Passthrough Mode"),
                LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(6) })
            val surroundCard = outlinedCard(field, radius = 16, stroke = 1)
            surroundCard.addView(text("Choose how your TV outputs Dolby / DTS audio to your soundbar or AV receiver:", 12, muted).apply {
                setPadding(0, 0, 0, px(8))
            })
            val modesHost = column()
            val modes = listOf(
                0 to "Auto (EDID)",
                2 to "Always Surround",
                1 to "Stereo PCM"
            )
            adaptiveGrid(
                parent = modesHost,
                views = modes.map { (modeVal, label) ->
                    val active = report.surroundOutputMode == modeVal
                    text(label, 12, if (active) Color.WHITE else ink, bold = true).apply {
                        gravity = Gravity.CENTER
                        minHeight = px(42)
                        minimumHeight = px(42)
                        setPadding(px(6), px(6), px(6), px(6))
                        background = interactiveBackground(
                            if (active) card(accentStrong, 10, false) else card(surfaceElevated, 10, true),
                            radius = 10
                        )
                        isClickable = true
                        isFocusable = true
                        setOnClickListener {
                            tvTask({ setSurroundPassthroughMode(modeVal) }) {
                                report("Set HDMI surround output to $label.", NoticeTone.SUCCESS)
                                loadReport()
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
            surroundCard.addView(modesHost)
            host.addView(surroundCard, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(14) })

            fun renderMatrixSection(title: String, items: List<CodecCapabilityItem>) {
                host.addView(sectionLabel(title),
                    LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(6) })
                items.forEach { item ->
                    val r = row().apply {
                        background = card(field, 15, outlined = true)
                        minimumHeight = px(56)
                        setPadding(px(14), px(10), px(12), px(10))
                    }
                    val col = column().apply {
                        addView(text(item.name, 14, ink, bold = true))
                        addView(text(item.subtitle, 11, muted).apply { setPadding(0, px(2), 0, 0) })
                    }
                    r.addView(col, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f).apply { marginEnd = px(8) })
                    val badgeInk = if (item.supported) successInk else muted
                    val badgeFill = if (item.supported) greenBg else surfaceElevated
                    r.addView(text(item.detailBadge, 11, badgeInk, bold = true).apply {
                        background = card(badgeFill, 9, outlined = !item.supported).apply {
                            if (item.supported) setStroke(px(1), greenStroke)
                        }
                        setPadding(px(10), px(4), px(10), px(4))
                    })
                    host.addView(r, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(8) })
                }
            }

            renderMatrixSection("Display & HDR Formats", report.hdrCapabilities)
            renderMatrixSection("Hardware Video Decoders", report.videoCodecs)
            renderMatrixSection("Surround & Immersive Audio", report.audioCodecs)
        }
    }

    loadReport()
}
