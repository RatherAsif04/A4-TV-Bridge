package dev.a4tvbridge.independent

import android.view.Gravity
import android.widget.LinearLayout
import org.json.JSONObject

internal data class TvVpnStatusReport(
    val vpnTunnelActive: Boolean,
    val tunnelInterface: String,
    val tunnelIp: String,
    val alwaysOnVpnPackage: String,
    val killSwitchLockdown: Boolean,
    val publicExitIp: String,
    val exitLocation: String,
    val exitOrg: String,
    val installedVpnApps: List<String>
)

private val KNOWN_TV_VPN_PACKAGES = listOf(
    "com.wireguard.android",
    "com.tailscale.ipn",
    "net.mullvad.mullvadvpn",
    "ch.protonvpn.android",
    "com.surfshark.vpnclient.android",
    "com.nordvpn.android",
    "com.expressvpn.vpn",
    "com.ixolit.ipvanish",
    "de.blinkt.openvpn",
    "net.openvpn.openvpn",
    "com.privateinternetaccess.android",
    "com.windscribe.vpn",
    "com.cloudflare.onedotonedotonedotone",
    "com.adguard.vpn"
)

internal fun parseTvVpnStatusReport(rawOutput: String): TvVpnStatusReport {
    var section = ""
    var tunIf = ""
    var tunIp = ""
    var alwaysOnPkg = ""
    var lockdown = false
    val ipInfoBuf = StringBuilder()
    val installedVpns = linkedSetOf<String>()

    for (rawLine in rawOutput.lineSequence()) {
        val line = rawLine.trim()
        when (line) {
            "__ifaces" -> { section = "ifaces"; continue }
            "__always_on" -> { section = "always_on"; continue }
            "__lockdown" -> { section = "lockdown"; continue }
            "__ipinfo" -> { section = "ipinfo"; continue }
            "__vpn_pkgs" -> { section = "pkgs"; continue }
        }
        if (line.isEmpty() || line == "null") continue

        when (section) {
            "ifaces" -> {
                // e.g. 12: tun0: <POINTOPOINT,UP,...> or inet 10.64.0.2/32 ... tun0
                val ifMatch = Regex("""\b(tun\d+|wg\d+|tailscale\d+|ppp\d+)\b""").find(line)
                if (ifMatch != null && tunIf.isEmpty()) {
                    tunIf = ifMatch.groupValues[1]
                }
                if (tunIf.isNotEmpty() && line.contains("inet ")) {
                    val ipMatch = Regex("""inet\s+(\d+\.\d+\.\d+\.\d+)""").find(line)
                    if (ipMatch != null && tunIp.isEmpty()) {
                        tunIp = ipMatch.groupValues[1]
                    }
                }
            }
            "always_on" -> if (alwaysOnPkg.isEmpty()) alwaysOnPkg = line
            "lockdown" -> lockdown = line == "1" || line.equals("true", ignoreCase = true)
            "ipinfo" -> ipInfoBuf.append(line)
            "pkgs" -> {
                val pkg = line.removePrefix("package:").trim()
                if (pkg.isNotEmpty()) installedVpns.add(pkg)
            }
        }
    }

    var pubIp = ""
    var location = ""
    var org = ""
    val ipJson = ipInfoBuf.toString().trim()
    if (ipJson.startsWith("{")) {
        runCatching {
            val obj = JSONObject(ipJson)
            pubIp = obj.optString("ip", "")
            val city = obj.optString("city", "")
            val region = obj.optString("region", "")
            val country = obj.optString("country", "")
            location = listOf(city, region, country).filter { it.isNotBlank() }.joinToString(", ")
            org = obj.optString("org", "")
        }
    } else if (ipJson.matches(Regex("""\d{1,3}(?:\.\d{1,3}){3}"""))) {
        pubIp = ipJson
    }

    val matchedVpns = installedVpns.filter { pkg ->
        pkg in KNOWN_TV_VPN_PACKAGES ||
            pkg.contains("vpn", true) ||
            pkg.contains("wireguard", true) ||
            pkg.contains("tailscale", true)
    }.sortedBy { displayName(it).lowercase() }

    return TvVpnStatusReport(
        vpnTunnelActive = tunIf.isNotEmpty(),
        tunnelInterface = tunIf,
        tunnelIp = tunIp,
        alwaysOnVpnPackage = alwaysOnPkg,
        killSwitchLockdown = lockdown,
        publicExitIp = pubIp,
        exitLocation = location,
        exitOrg = org,
        installedVpnApps = matchedVpns
    )
}

internal fun TvConnection.readTvVpnStatusReport(): TvVpnStatusReport {
    val raw = command("""
        echo "__ifaces"
        ip -o addr show 2>/dev/null | grep -E 'tun[0-9]|wg[0-9]|tailscale[0-9]|ppp[0-9]' || ifconfig 2>/dev/null | grep -A 2 -E '^(tun|wg|tailscale|ppp)' || true
        echo "__always_on"
        settings get secure always_on_vpn_app 2>/dev/null || true
        echo "__lockdown"
        settings get secure always_on_vpn_lockdown 2>/dev/null || echo 0
        echo "__ipinfo"
        if command -v curl >/dev/null 2>&1; then
            curl -s --connect-timeout 4 --max-time 6 https://ipinfo.io/json 2>/dev/null || true
        elif command -v wget >/dev/null 2>&1; then
            wget -q -T 5 -O - https://ipinfo.io/json 2>/dev/null || true
        elif toybox wget --help >/dev/null 2>&1; then
            toybox wget -O - https://ipinfo.io/json 2>/dev/null || true
        fi
        echo ""
        echo "__vpn_pkgs"
        pm list packages -3 2>/dev/null || true
    """.trimIndent()).text
    return parseTvVpnStatusReport(raw)
}

internal fun TvConnection.configureAlwaysOnVpn(packageName: String?, enableKillSwitch: Boolean) {
    if (packageName.isNullOrBlank()) {
        command("""
            settings delete secure always_on_vpn_app 2>/dev/null || true
            settings put secure always_on_vpn_lockdown 0 2>/dev/null || true
        """.trimIndent())
    } else {
        val safePkg = packageId(packageName)
        val lockFlag = if (enableKillSwitch) "1" else "0"
        command("""
            settings put secure always_on_vpn_app ${shellText(safePkg)} 2>/dev/null || true
            settings put secure always_on_vpn_lockdown $lockFlag 2>/dev/null || true
        """.trimIndent())
    }
}

internal fun BridgeActivity.vpnMonitorPage() {
    val owner = content
    enablePullToRefresh { refresh() }
    pageHeader(
        "TV VPN Tunnel Monitor & Kill-Switch Guard",
        "Verify active TV VPN tunnels (tun0 / WireGuard / Tailscale), inspect TV public exit IP & toggle Always-On VPN Kill-Switch"
    )
    capabilityBanner(TvFeature.VPN_MONITOR)?.let { banner ->
        content.addView(banner, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(12) })
    }

    val host = column()
    host.addView(text("Inspecting TV VPN network interfaces & public exit IP…", 13, muted).apply {
        setPadding(px(4), px(6), px(4), px(6))
    })
    content.addView(host)

    fun loadReport() {
        tvTask({ readTvVpnStatusReport() }) { report ->
            if (content !== owner) return@tvTask
            host.removeAllViews()

            // 1. Live Tunnel & Exit IP Hero Card
            val hero = outlinedCard(if (report.vpnTunnelActive) greenBg else warningBg, radius = 18, stroke = 1)
            val top = row().apply {
                gravity = Gravity.CENTER_VERTICAL
                val col = column().apply {
                    addView(text(
                        if (report.vpnTunnelActive) "✓ VPN Tunnel Active (${report.tunnelInterface})"
                        else "No Active VPN Tunnel Detected",
                        16,
                        if (report.vpnTunnelActive) successInk else orange,
                        bold = true
                    ))
                    val ipSub = buildString {
                        if (report.publicExitIp.isNotBlank()) append("Exit IP: ${report.publicExitIp}")
                        if (report.exitLocation.isNotBlank()) append(" · ${report.exitLocation}")
                        if (isEmpty()) {
                            append(
                                if (report.vpnTunnelActive) "Tunnel active (Exit IP unavailable — TV ROM lacks curl/wget)"
                                else "Connect a VPN app below (Exit IP lookup requires curl/wget on TV)"
                            )
                        }
                    }
                    addView(text(ipSub, 12, ink, bold = true).apply { setPadding(0, px(4), 0, 0) })
                    if (report.exitOrg.isNotBlank()) {
                        addView(text("Provider / ASN: ${report.exitOrg}", 11, muted).apply { setPadding(0, px(2), 0, 0) })
                    }
                    if (report.tunnelIp.isNotBlank()) {
                        addView(text("Local Tunnel IP: ${report.tunnelIp}", 11, muted).apply {
                            typeface = monoTypeface
                            setPadding(0, px(2), 0, 0)
                        })
                    }
                }
                addView(col, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f))
            }
            hero.addView(top)
            hero.addView(button("Re-check Tunnel & Public Exit IP", emphasis = true) { loadReport() },
                LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { topMargin = px(10) })
            host.addView(hero, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(14) })

            // 2. Always-On VPN & Kill-Switch Card
            val ksCard = outlinedCard(field, radius = 16, stroke = 1)
            val ksTop = row().apply {
                gravity = Gravity.CENTER_VERTICAL
                val col = column().apply {
                    addView(text("Always-On VPN & Kill-Switch", 15, bold = true))
                    val activeApp = if (report.alwaysOnVpnPackage.isNotBlank()) {
                        "Bound to: ${displayName(report.alwaysOnVpnPackage)} (${report.alwaysOnVpnPackage})"
                    } else {
                        "No Always-On VPN app configured"
                    }
                    addView(text(activeApp, 12, muted).apply { setPadding(0, px(3), 0, 0) })
                }
                addView(col, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f).apply { marginEnd = px(8) })
                addView(text(if (report.killSwitchLockdown) "LOCKDOWN ON" else "LOCKDOWN OFF", 10, if (report.killSwitchLockdown) successInk else muted, bold = true).apply {
                    background = card(if (report.killSwitchLockdown) greenBg else surfaceElevated, 9, outlined = true)
                    setPadding(px(8), px(4), px(8), px(4))
                })
            }
            ksCard.addView(ksTop)

            if (report.alwaysOnVpnPackage.isNotBlank()) {
                val btnRow = column()
                val toggleKsBtn = button(if (report.killSwitchLockdown) "Disable Kill-Switch" else "Enable Kill-Switch", emphasis = !report.killSwitchLockdown) {
                    val nextLock = !report.killSwitchLockdown
                    tvTask({ configureAlwaysOnVpn(report.alwaysOnVpnPackage, nextLock) }) {
                        report(
                            if (nextLock) "Saved Kill-Switch flag. On Android TV 9+, confirm Always-On & Block connections without VPN in TV VPN Settings."
                            else "Cleared VPN lockdown flag.",
                            NoticeTone.INFO
                        )
                        loadReport()
                    }
                }
                val clearAlwaysOnBtn = button("Clear Always-On") {
                    tvTask({ configureAlwaysOnVpn(null, false) }) {
                        report("Cleared Always-On VPN & Kill-Switch settings.", NoticeTone.INFO)
                        loadReport()
                    }
                }
                adaptiveGrid(btnRow, listOf(toggleKsBtn, clearAlwaysOnBtn), compactCols = 1, wideCols = 2, gapDp = 8, rowGapDp = 8, compactThresholdDp = 360)
                ksCard.addView(btnRow, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { topMargin = px(10) })
            }
            ksCard.addView(button("Open TV Native VPN Settings") {
                tvTask({ command("am start --user 0 -a android.settings.VPN_SETTINGS >/dev/null 2>&1 || am start --user 0 -a android.settings.SETTINGS >/dev/null 2>&1 || true") }) {
                    report("Opened TV VPN Settings.", NoticeTone.SUCCESS)
                }
            }, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { topMargin = px(8) })
            host.addView(ksCard, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(14) })

            // 3. Installed VPN Apps on TV
            host.addView(
                sectionLabel("Installed TV VPN Apps (${report.installedVpnApps.size})", "TV VPN Settings") {
                    tvTask({ command("am start -a android.settings.VPN_SETTINGS >/dev/null 2>&1 || true") }) {
                        report("Opened TV VPN Settings.", NoticeTone.SUCCESS)
                    }
                },
                LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(6) }
            )

            if (report.installedVpnApps.isEmpty()) {
                host.addView(outlinedCard(surfaceElevated, radius = 14, stroke = 1).apply {
                    addView(text("No VPN apps (WireGuard, Tailscale, Mullvad, ProtonVPN, Surfshark, NordVPN, OpenVPN) detected on this TV.", 12, muted))
                })
            } else {
                for (pkg in report.installedVpnApps) {
                    val isBound = pkg.equals(report.alwaysOnVpnPackage, ignoreCase = true)
                    val card = outlinedCard(field, radius = 15, stroke = 1)
                    val r = row().apply { gravity = Gravity.CENTER_VERTICAL }
                    r.addView(appBadge(pkg), LinearLayout.LayoutParams(px(36), px(36)).apply { marginEnd = px(10) })
                    val col = column().apply {
                        addView(text(displayName(pkg), 14, ink, bold = true))
                        addView(text(if (isBound) "$pkg · Always-On Active" else pkg, 11, if (isBound) successInk else muted).apply {
                            setPadding(0, px(2), 0, 0)
                        })
                    }
                    r.addView(col, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f))
                    card.addView(r)
                    val appBtns = column()
                    val openBtn = button("Open") {
                        tvTask({ openApp(pkg) }) { report("Launched ${displayName(pkg)} on TV.", NoticeTone.SUCCESS) }
                    }
                    val bindBtn = button(if (isBound) "Bound" else "Always-On", emphasis = !isBound) {
                        tvTask({ configureAlwaysOnVpn(pkg, enableKillSwitch = false) }) {
                            report("Set ${displayName(pkg)} as Always-On VPN on TV.", NoticeTone.SUCCESS)
                            loadReport()
                        }
                    }
                    adaptiveGrid(appBtns, listOf(openBtn, bindBtn), compactCols = 1, wideCols = 2, gapDp = 8, rowGapDp = 8, compactThresholdDp = 320)
                    card.addView(appBtns, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { topMargin = px(8) })
                    host.addView(card, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
                        bottomMargin = px(8)
                    })
                }
            }
        }
    }

    loadReport()
}
