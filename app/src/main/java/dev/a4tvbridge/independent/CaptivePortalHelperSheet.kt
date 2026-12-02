package dev.a4tvbridge.independent

import android.view.Gravity
import android.widget.LinearLayout

internal data class CaptivePortalStatus(
    val portalDetected: Boolean,
    val portalUrl: String?,
    val captiveDetectionMode: Int,
    val wifiSsid: String?,
    val validationState: String
)

internal fun parseCaptivePortalStatus(rawOutput: String): CaptivePortalStatus {
    var mode = 1
    var url: String? = null
    var ssid: String? = null
    var portalFound = false
    var validation = "Unknown"

    for (rawLine in rawOutput.lineSequence()) {
        val line = rawLine.trim()
        when {
            line.startsWith("captive_mode=") -> {
                mode = line.substringAfter('=', "").trim().toIntOrNull() ?: 1
            }
            line.startsWith("ssid=") -> {
                val s = line.substringAfter('=', "").trim().removeSurrounding("\"")
                if (s.isNotEmpty() && s != "null" && s != "<unknown ssid>") ssid = s
            }
            line.startsWith("portal_url=") -> {
                val u = line.substringAfter('=', "").trim()
                if (u.startsWith("http://") || u.startsWith("https://")) {
                    url = u
                    portalFound = true
                }
            }
            line.contains("CAPTIVE_PORTAL", ignoreCase = true) -> {
                portalFound = true
                validation = "Captive Portal Login Required"
            }
            line.contains("VALIDATED", ignoreCase = true) -> {
                validation = "Validated Internet"
            }
            line.contains("FAILED", ignoreCase = true) && !portalFound -> {
                validation = "Network Validation Failed"
            }
        }
    }

    if (portalFound && validation == "Unknown") validation = "Captive Portal Detected"
    return CaptivePortalStatus(
        portalDetected = portalFound,
        portalUrl = url,
        captiveDetectionMode = mode,
        wifiSsid = ssid,
        validationState = validation
    )
}

internal fun TvConnection.readCaptivePortalStatus(): CaptivePortalStatus {
    val raw = command("""
        echo "captive_mode=${'$'}(settings get global captive_portal_mode 2>/dev/null)"
        SSID=${'$'}(dumpsys wifi 2>/dev/null | grep -oE 'SSID: "[^"]+"' | head -n 1 | sed 's/SSID: //')
        echo "ssid=${'$'}SSID"
        CONN=${'$'}(dumpsys connectivity 2>/dev/null)
        URL=${'$'}(printf "%s\n" "${'$'}CONN" | grep -oE "https?://[^ ]+" | grep -iE "captive|login|portal|welcome|neverssl" | head -n 1)
        echo "portal_url=${'$'}URL"
        printf "%s\n" "${'$'}CONN" | grep -E "VALIDATED|CAPTIVE_PORTAL|FAILED" | head -n 4
    """.trimIndent()).text
    return parseCaptivePortalStatus(raw)
}

internal fun TvConnection.openCaptivePortalOnTv(portalUrl: String?) {
    val safeUrl = portalUrl?.takeIf { it.startsWith("http://") || it.startsWith("https://") }
        ?: "http://neverssl.com"
    command("""
        am start -a android.net.conn.CAPTIVE_PORTAL 2>/dev/null || \
        am start -a android.intent.action.VIEW -d "$safeUrl" 2>/dev/null || true
    """.trimIndent())
}

internal fun TvConnection.setCaptivePortalDetectionEnabled(enabled: Boolean) {
    command("settings put global captive_portal_mode ${if (enabled) 1 else 0} 2>/dev/null || true")
}

internal fun BridgeActivity.showCaptivePortalHelperSheet() {
    if (connection == null) return
    showSheet("Hotel / Travel Wi-Fi Captive Portal Helper", icon = Mark.WIFI) { popup, frame ->
        val body = column()
        val host = column()
        host.addView(text("Checking TV connectivity validation & hotel Wi-Fi portal status…", 13, muted).apply {
            setPadding(px(4), px(8), px(4), px(8))
        })
        body.addView(host)

        fun loadStatus() {
            tvTask({ readCaptivePortalStatus() }) { st ->
                if (!popup.isShowing) return@tvTask
                host.removeAllViews()

                val statusCard = outlinedCard(if (st.portalDetected) warningBg else field, radius = 16, stroke = 1)
                statusCard.addView(text("HOTEL / TRAVEL NETWORK STATUS", 10, dim, bold = true).apply {
                    letterSpacing = 0.08f
                })
                statusCard.addView(text(st.validationState, 16, if (st.portalDetected) orange else ink, bold = true).apply {
                    setPadding(0, px(4), 0, px(2))
                })
                statusCard.addView(text(
                    "Wi-Fi SSID: ${st.wifiSsid ?: "Connected / Unknown"}" +
                        (st.portalUrl?.let { "\nPortal URL: $it" } ?: ""),
                    12,
                    muted
                ).apply { setPadding(0, 0, 0, px(10)) })

                val primaryBtns = listOf(
                    button("Launch Captive Login on TV", emphasis = true) {
                        tvTask({ openCaptivePortalOnTv(st.portalUrl) }) {
                            report("Opened hotel captive portal / neverssl login page on TV.", NoticeTone.SUCCESS)
                        }
                    },
                    button("Open Virtual Mouse") {
                        popup.dismiss()
                        showVirtualMouseSheet()
                    }
                )
                adaptiveGrid(statusCard, primaryBtns, compactCols = 1, wideCols = 2, gapDp = 8, rowGapDp = 8, compactThresholdDp = 380)
                host.addView(statusCard, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
                    bottomMargin = px(10)
                })

                val bypassCard = outlinedCard(surfaceElevated, radius = 16, stroke = 1)
                bypassCard.addView(text("Offline Router / Portal Detection Toggle", 14, bold = true))
                bypassCard.addView(text(
                    if (st.captiveDetectionMode == 0) "Portal Checks Disabled — TV keeps Wi-Fi active on offline travel routers"
                    else "Standard Portal Checks Enabled — TV warns when Wi-Fi requires web sign-in",
                    12,
                    muted
                ).apply { setPadding(0, px(3), 0, px(8)) })
                bypassCard.addView(button(
                    if (st.captiveDetectionMode == 0) "Restore Captive Portal Checks" else "Disable Portal Check (Offline Router)"
                ) {
                    val next = st.captiveDetectionMode == 0
                    tvTask({ setCaptivePortalDetectionEnabled(next) }) {
                        report("Updated captive_portal_mode.", NoticeTone.SUCCESS)
                        loadStatus()
                    }
                })
                host.addView(bypassCard, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP))
            }
        }

        attachSheetBody(frame, body)
        val footer = row()
        footer.addView(button("Close") { popup.dismiss() }, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f).apply { marginEnd = px(8) })
        footer.addView(button("Refresh", emphasis = true) { loadStatus() }, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f))
        frame.addView(footer, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { topMargin = px(8) })
        loadStatus()
    }
}
