package dev.a4tvbridge.independent

import android.content.ClipData
import android.content.ClipboardManager
import android.view.Gravity
import android.widget.LinearLayout

internal data class WidevineDrmReport(
    val widevineLevel: String,
    val widevineVersion: String,
    val systemId: String,
    val hdcpLevel: String,
    val maxHdcpLevel: String,
    val playReadySupported: Boolean,
    val clearKeySupported: Boolean,
    val drmServiceEnabled: Boolean
) {
    val is4kStreamingReady: Boolean
        get() = widevineLevel.equals("L1", ignoreCase = true)
}

internal fun parseWidevineDrmReport(rawOutput: String): WidevineDrmReport {
    var level = ""
    var version = ""
    var sysId = ""
    var hdcp = ""
    var maxHdcp = ""
    var playReady = false
    var clearKey = false
    var drmEnabled = true

    for (rawLine in rawOutput.lineSequence()) {
        val line = rawLine.trim()
        if (line.isEmpty()) continue

        if (line.startsWith("drm_enabled=")) {
            val v = line.substringAfter('=').trim()
            if (v.isNotEmpty()) drmEnabled = v == "1" || v.equals("true", true)
        }
        if (line.contains("PlayReady", true) || line.contains("9a04f079", true)) {
            playReady = true
        }
        if (line.contains("ClearKey", true) || line.contains("e2719d58", true)) {
            clearKey = true
        }

        Regex("""securityLevel\s*[:=]\s*(L[123])""", RegexOption.IGNORE_CASE).find(line)?.let {
            if (level.isEmpty()) level = it.groupValues[1].uppercase()
        }
        if (level.isEmpty() && line.contains("Widevine", true)) {
            Regex("""\b(L1|L2|L3)\b""").find(line)?.let { level = it.groupValues[1].uppercase() }
        }
        Regex("""(?:version|cdm_version)\s*[:=]\s*([0-9]+\.[0-9.]+)""", RegexOption.IGNORE_CASE).find(line)?.let {
            if (version.isEmpty()) version = it.groupValues[1]
        }
        Regex("""systemId\s*[:=]\s*([0-9]+)""", RegexOption.IGNORE_CASE).find(line)?.let {
            if (sysId.isEmpty()) sysId = it.groupValues[1]
        }
        Regex("""maxHdcpLevel\s*[:=]\s*([A-Za-z0-9._ -]+)""", RegexOption.IGNORE_CASE).find(line)?.let {
            if (maxHdcp.isEmpty()) maxHdcp = it.groupValues[1].trim().take(28)
        }
        Regex("""(?:currentHdcpLevel|hdcpLevel|HDCP)\s*[:=]\s*([A-Za-z0-9._ -]+)""", RegexOption.IGNORE_CASE).find(line)?.let {
            if (hdcp.isEmpty() && !line.contains("maxHdcp", true)) {
                hdcp = it.groupValues[1].trim().take(28)
            }
        }
        if (hdcp.isEmpty() && line.contains("HDCP-2", true)) {
            Regex("""HDCP-[0-9.]+""", RegexOption.IGNORE_CASE).find(line)?.let { hdcp = it.value.uppercase() }
        }
    }

    val resolvedLevel = level.ifBlank {
        if (rawOutput.contains("widevine", true)) "Unverified" else "Unknown"
    }

    return WidevineDrmReport(
        widevineLevel = resolvedLevel,
        widevineVersion = version.ifBlank { if (rawOutput.contains("widevine", true)) "CDM Present (version hidden)" else "Not Reported" },
        systemId = sysId.ifBlank { "—" },
        hdcpLevel = hdcp.ifBlank { "Not Reported" },
        maxHdcpLevel = maxHdcp.ifBlank { "Not Reported" },
        playReadySupported = playReady,
        clearKeySupported = clearKey,
        drmServiceEnabled = drmEnabled
    )
}

internal fun TvConnection.readWidevineDrmReport(): WidevineDrmReport {
    val raw = command("""
        echo "drm_enabled=${'$'}(getprop drm.service.enabled 2>/dev/null)"
        getprop 2>/dev/null | grep -iE 'widevine|hdcp|drm\.level' | head -n 20 || true
        dumpsys media.drm 2>/dev/null | grep -iE 'widevine|securityLevel|systemId|version|hdcp|PlayReady|ClearKey' | head -n 60 || true
        dumpsys display 2>/dev/null | grep -iE 'hdcp' | head -n 10 || true
    """.trimIndent()).text
    return parseWidevineDrmReport(raw)
}

internal fun BridgeActivity.showWidevineDrmInspectorSheet() {
    showSheet("Widevine DRM (L1/L3) & HDCP 2.2 Inspector") { popup, frame ->
        val body = column()
        val host = column()
        host.addView(text("Inspecting TV Widevine CDM security level, HDCP 2.2 handshake & PlayReady DRM…", 13, muted).apply {
            setPadding(px(4), px(6), px(4), px(6))
        })
        body.addView(host)

        fun loadDrm() {
            tvTask({ readWidevineDrmReport() }) { report ->
                if (!popup.isShowing) return@tvTask
                host.removeAllViews()

                val isL1 = report.is4kStreamingReady
                val hero = outlinedCard(if (isL1) greenBg else warningBg, radius = 18, stroke = 1)
                hero.addView(text(
                    if (isL1) "✓ Widevine L1 Verified — 4K HDR Streaming Ready"
                    else "Widevine ${report.widevineLevel} — Check 4K Netflix/Disney+ Eligibility",
                    15,
                    if (isL1) successInk else orange,
                    bold = true
                ))
                hero.addView(text(
                    if (isL1) "Hardware-backed TEE decryption is active. Netflix, Prime Video & Disney+ can stream in 4K HDR / Dolby Vision."
                    else "If Netflix or Prime Video is stuck at 480p/540p, verify your HDMI cable supports HDCP 2.2 and restart the TV to re-initialize the TEE keystore.",
                    12,
                    muted
                ).apply { setPadding(0, px(4), 0, 0) })
                host.addView(hero, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
                    bottomMargin = px(12)
                })

                val grid = outlinedCard(field, radius = 16, stroke = 1)
                fun rowSpec(label: String, value: String, valueColor: Int = ink) {
                    val r = row().apply {
                        setPadding(0, px(6), 0, px(6))
                        addView(text(label, 13, muted), LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f).apply { marginEnd = px(8) })
                        addView(text(value, 13, valueColor, bold = true).apply {
                            typeface = monoTypeface
                            gravity = Gravity.END
                        })
                    }
                    grid.addView(r)
                }
                rowSpec("Widevine Security Level", report.widevineLevel, if (isL1) successInk else orange)
                rowSpec("Widevine CDM Version", report.widevineVersion)
                rowSpec("Widevine System ID", report.systemId)
                rowSpec("Current HDCP Level", report.hdcpLevel)
                rowSpec("Max HDCP Capability", report.maxHdcpLevel)
                rowSpec("Microsoft PlayReady", if (report.playReadySupported) "Supported" else "Not Reported")
                rowSpec("W3C ClearKey DRM", if (report.clearKeySupported) "Supported" else "Not Reported")
                rowSpec("Android DRM Service", if (report.drmServiceEnabled) "Enabled" else "Disabled")
                host.addView(grid, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
                    bottomMargin = px(12)
                })

                val summary = "Widevine: ${report.widevineLevel} (${report.widevineVersion}, SysID ${report.systemId}) | HDCP: ${report.hdcpLevel} | PlayReady: ${report.playReadySupported}"
                host.addView(button("Copy DRM & HDCP Summary", emphasis = true) {
                    val cm = getSystemService(ClipboardManager::class.java)
                    cm?.setPrimaryClip(ClipData.newPlainText("TV DRM Summary", summary))
                    report("Copied Widevine & HDCP summary to clipboard.", NoticeTone.SUCCESS)
                })
            }
        }

        attachSheetBody(frame, body)
        val footer = column()
        val closeBtn = button("Close") { popup.dismiss() }
        val refreshBtn = button("Refresh", emphasis = true) { loadDrm() }
        adaptiveGrid(footer, listOf(closeBtn, refreshBtn), compactCols = 1, wideCols = 2, gapDp = 8, rowGapDp = 8, compactThresholdDp = 340)
        frame.addView(footer, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { topMargin = px(8) })

        loadDrm()
    }
}
