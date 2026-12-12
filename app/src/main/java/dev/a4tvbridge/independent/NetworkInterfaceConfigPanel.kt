package dev.a4tvbridge.independent

import android.view.Gravity
import android.widget.LinearLayout

internal data class TvNetworkInterfaceInfo(
    val ifaceName: String,
    val linkType: String,
    val ipAddress: String?,
    val prefixLen: Int?,
    val gateway: String?,
    val dnsServers: List<String>,
    val linkUp: Boolean,
    val macAddress: String?
)

internal fun validateIpv4Address(raw: String): String? {
    val clean = raw.trim()
    val parts = clean.split('.')
    if (parts.size != 4) return null
    val nums = parts.map { it.toIntOrNull() ?: return null }
    if (nums.any { it !in 0..255 }) return null
    return nums.joinToString(".")
}

internal fun parseTvNetworkInterfaceInfo(rawOutput: String): List<TvNetworkInterfaceInfo> {
    val ifaces = mutableListOf<TvNetworkInterfaceInfo>()
    var defaultGateway: String? = null
    val globalDns = mutableListOf<String>()

    var curName: String? = null
    var curUp = false
    var curMac: String? = null
    var curIp: String? = null
    var curPrefix: Int? = null
    var section = ""

    fun flushCurrent() {
        val name = curName ?: return
        if (name != "lo" && (curIp != null || name.startsWith("eth") || name.startsWith("wlan"))) {
            val type = when {
                name.startsWith("eth") || name.startsWith("en") -> "Ethernet"
                name.startsWith("wlan") || name.startsWith("wl") -> "Wi-Fi"
                name.startsWith("tun") || name.startsWith("wg") -> "VPN Tunnel"
                else -> "Network"
            }
            ifaces += TvNetworkInterfaceInfo(
                ifaceName = name,
                linkType = type,
                ipAddress = curIp,
                prefixLen = curPrefix,
                gateway = if (curIp != null) defaultGateway else null,
                dnsServers = globalDns.distinct(),
                linkUp = curUp,
                macAddress = curMac
            )
        }
        curName = null
        curUp = false
        curMac = null
        curIp = null
        curPrefix = null
    }

    for (rawLine in rawOutput.lineSequence()) {
        val line = rawLine.trim()
        when (line) {
            "__route" -> { flushCurrent(); section = "route"; continue }
            "__dns" -> { flushCurrent(); section = "dns"; continue }
            "__addr" -> { section = "addr"; continue }
        }
        when {
            section == "route" && line.startsWith("default") -> {
                defaultGateway = Regex("""via\s+([0-9.]+)""").find(line)?.groupValues?.get(1)
            }
            section == "dns" && line.startsWith("dns=") -> {
                val ip = validateIpv4Address(line.substringAfter('=', ""))
                if (ip != null) globalDns += ip
            }
            section == "addr" || section.isEmpty() -> {
                val headerMatch = Regex("""^\d+:\s+([^:@]+)[@:].*<(.*)>""").find(line)
                if (headerMatch != null) {
                    flushCurrent()
                    curName = headerMatch.groupValues[1].trim()
                    val flags = headerMatch.groupValues[2]
                    curUp = flags.contains("UP") && !flags.contains("NO-CARRIER")
                } else if (line.startsWith("link/ether")) {
                    curMac = line.split(Regex("\\s+")).getOrNull(1)
                } else if (line.startsWith("inet ")) {
                    val cidr = line.split(Regex("\\s+")).getOrNull(1)
                    if (cidr != null && cidr.contains('/')) {
                        curIp = cidr.substringBefore('/')
                        curPrefix = cidr.substringAfter('/').toIntOrNull()
                    }
                }
            }
        }
    }
    flushCurrent()
    return ifaces
}

internal fun TvConnection.readTvNetworkInterfaceInfo(): List<TvNetworkInterfaceInfo> {
    val raw = command("""
        echo "__route"
        ip route show default 2>/dev/null
        echo "__dns"
        for p in net.dns1 net.dns2 net.dns3; do
            echo "dns=${'$'}(getprop ${'$'}p 2>/dev/null)"
        done
        echo "__addr"
        ip addr show 2>/dev/null
    """.trimIndent()).text
    return parseTvNetworkInterfaceInfo(raw)
}

internal fun TvConnection.flushTvDnsCache(): Boolean {
    val res = runAsRoot("""
        ndc resolver flushdefaultif 2>&1
    """.trimIndent())
    val out = res.text
    return res.status == 0 &&
        !out.contains("Permission denied", ignoreCase = true) &&
        !out.contains("Error", ignoreCase = true) &&
        !out.contains("500 ", ignoreCase = true) &&
        !out.contains("not found", ignoreCase = true)
}

internal fun BridgeActivity.networkInterfaceConfigPage() {
    val owner = content
    enablePullToRefresh { refresh() }
    pageHeader(
        "Ethernet & Wi-Fi IP, Gateway & DNS Config",
        "Inspect active TV IPv4, subnet prefix, router gateway, MAC & DNS resolvers and flush stale DNS caches"
    )
    capabilityBanner(TvFeature.NET_IFACE_CONFIG)?.let { banner ->
        content.addView(banner, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
            bottomMargin = px(12)
        })
    }

    val host = column()
    host.addView(text("Inspecting TV network interfaces & routing table…", 13, muted).apply {
        setPadding(px(4), px(6), px(4), px(6))
    })
    content.addView(host)

    fun loadIfaces() {
        tvTask({ readTvNetworkInterfaceInfo() }) { list ->
            if (content !== owner) return@tvTask
            host.removeAllViews()

            val actionBtns = listOf(
                button("Flush TV DNS Cache", emphasis = true) {
                    tvTask({ flushTvDnsCache() }) { flushed ->
                        report(
                            if (flushed) "Flushed TV resolver DNS cache."
                            else "Direct 'ndc resolver' flush requires root on Android 9+. Reconnect Wi-Fi or toggle Private DNS to clear cached lookups.",
                            if (flushed) NoticeTone.SUCCESS else NoticeTone.INFO
                        )
                        loadIfaces()
                    }
                },
                button("Custom Private DNS") { show(Panel.HOSTS_DOH) }
            )
            adaptiveGrid(host, actionBtns, compactCols = 1, wideCols = 2, gapDp = 8, rowGapDp = 8, compactThresholdDp = 380)
            host.addView(android.view.View(this@networkInterfaceConfigPage), LinearLayout.LayoutParams(BridgeActivity.MATCH, px(12)))

            if (list.isEmpty()) {
                val empty = outlinedCard(field, radius = 16, stroke = 1)
                empty.addView(text("No active Ethernet or Wi-Fi interfaces returned.", 13, muted))
                host.addView(empty, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP))
                return@tvTask
            }

            list.forEach { iface ->
                val cardView = outlinedCard(if (iface.linkUp && iface.ipAddress != null) field else surfaceElevated, radius = 16, stroke = 1)
                val header = row().apply {
                    gravity = Gravity.CENTER_VERTICAL
                    addView(text("${iface.linkType} (${iface.ifaceName})", 15, bold = true),
                        LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f))
                    addView(text(if (iface.linkUp) "Link UP" else "Down", 11, if (iface.linkUp) successInk else muted, bold = true).apply {
                        background = card(if (iface.linkUp) greenBg else surfaceSubtle, 8, outlined = false)
                        setPadding(px(8), px(3), px(8), px(3))
                    })
                }
                cardView.addView(header)
                val rows = listOf(
                    "IPv4 Address" to (iface.ipAddress?.let { ip -> iface.prefixLen?.let { "$ip/$it" } ?: ip } ?: "Unassigned"),
                    "Gateway" to (iface.gateway ?: "—"),
                    "DNS Servers" to (if (iface.dnsServers.isNotEmpty()) iface.dnsServers.joinToString(", ") else "—"),
                    "MAC Address" to (iface.macAddress ?: "—")
                )
                rows.forEach { (k, v) ->
                    val r = row().apply {
                        setPadding(0, px(5), 0, 0)
                        addView(text(k, 12, muted), LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f))
                        addView(text(v, 12, ink, bold = true).apply { typeface = monoTypeface })
                    }
                    cardView.addView(r)
                }
                if (iface.ipAddress != null) {
                    cardView.addView(button("Copy IP & Gateway") {
                        val cb = getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                        val summary = "${iface.ifaceName}: IP=${iface.ipAddress}/${iface.prefixLen ?: 24} GW=${iface.gateway ?: "-"} DNS=${iface.dnsServers.joinToString(",")}"
                        cb.setPrimaryClip(android.content.ClipData.newPlainText("TV IP Config", summary))
                        report("Copied interface config for ${iface.ifaceName}.", NoticeTone.SUCCESS)
                    }, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { topMargin = px(10) })
                }
                host.addView(cardView, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
                    bottomMargin = px(10)
                })
            }
        }
    }

    loadIfaces()
}
