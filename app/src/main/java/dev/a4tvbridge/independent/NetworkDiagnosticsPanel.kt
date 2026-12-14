package dev.a4tvbridge.independent

import android.content.Intent
import android.graphics.Color
import android.view.Gravity
import android.widget.FrameLayout
import android.widget.LinearLayout
import java.util.Locale

internal data class PingStats(
    val transmitted: Int = 0,
    val received: Int = 0,
    val packetLossPercent: Int = 100,
    val avgMs: Double? = null,
    val minMs: Double? = null,
    val maxMs: Double? = null
) {
    val reachable: Boolean get() = received > 0 && avgMs != null
}

internal enum class StreamingVerdict(val title: String, val badge: String) {
    READY_4K("4K HDR Streaming Ready", "EXCELLENT"),
    READY_1080P("1080p Streaming Ready", "GOOD"),
    BUFFERING_RISK("Buffering Risk Detected", "FAIR"),
    OFFLINE("No Internet Reachability", "OFFLINE")
}

internal data class TvNetworkDiagnostics(
    val gatewayIp: String? = null,
    val gatewayPing: PingStats = PingStats(),
    val internetPing: PingStats = PingStats(),
    val dnsPing: PingStats = PingStats(),
    val dnsLookupMs: Long? = null,
    val wifi: WifiSnapshot? = null,
    val dnsLabel: String = "Automatic",
    val verdict: StreamingVerdict = StreamingVerdict.OFFLINE,
    val tips: List<String> = emptyList()
)

internal fun parsePingOutput(raw: String): PingStats {
    if (raw.isBlank()) return PingStats()
    val summaryMatch = Regex("""(\d+)\s+packets?\s+transmitted,\s*(\d+)\s+(?:packets?\s+)?received(?:,[^,\n]*?)?,\s*(\d+(?:\.\d+)?)%\s+packet\s+loss""", RegexOption.IGNORE_CASE)
        .find(raw)
    val transmitted = summaryMatch?.groupValues?.get(1)?.toIntOrNull() ?: 0
    val received = summaryMatch?.groupValues?.get(2)?.toIntOrNull() ?: 0
    val loss = summaryMatch?.groupValues?.get(3)?.toDoubleOrNull()?.toInt()?.coerceIn(0, 100)
        ?: if (transmitted > 0) (((transmitted - received) * 100) / transmitted).coerceIn(0, 100) else 100

    val rttMatch = Regex("""(?:min/avg/max(?:/[a-z]+)?|round-trip[^=]*)\s*=\s*([0-9.]+)/([0-9.]+)/([0-9.]+)""", RegexOption.IGNORE_CASE)
        .find(raw)
    var minMs = rttMatch?.groupValues?.get(1)?.toDoubleOrNull()
    var avgMs = rttMatch?.groupValues?.get(2)?.toDoubleOrNull()
    var maxMs = rttMatch?.groupValues?.get(3)?.toDoubleOrNull()

    if (avgMs == null) {
        val singleTimes = Regex("""time[=<]\s*([0-9.]+)\s*ms""", RegexOption.IGNORE_CASE)
            .findAll(raw)
            .mapNotNull { it.groupValues[1].toDoubleOrNull() }
            .toList()
        if (singleTimes.isNotEmpty()) {
            minMs = singleTimes.min()
            avgMs = singleTimes.average()
            maxMs = singleTimes.max()
        }
    }

    val inferredRx = if (received > 0) received else if (avgMs != null) 1 else 0
    val inferredTx = if (transmitted > 0) transmitted else inferredRx
    val inferredLoss = if (summaryMatch != null) loss else if (inferredRx > 0) 0 else 100

    return PingStats(
        transmitted = inferredTx,
        received = inferredRx,
        packetLossPercent = inferredLoss,
        avgMs = avgMs,
        minMs = minMs,
        maxMs = maxMs
    )
}

internal fun evaluateStreamingVerdict(
    gatewayPing: PingStats,
    internetPing: PingStats,
    dnsLookupMs: Long?,
    wifi: WifiSnapshot?
): Pair<StreamingVerdict, List<String>> {
    val tips = mutableListOf<String>()

    if (!internetPing.reachable) {
        if (gatewayPing.reachable) {
            tips += "Your TV reaches the local router (${formatMs(gatewayPing.avgMs)}), so your LAN is fine — check your modem/ISP connection."
        } else {
            tips += "TV could not reach the router or internet. Verify the TV's Wi-Fi or Ethernet cable."
        }
        return StreamingVerdict.OFFLINE to tips
    }

    val loss = internetPing.packetLossPercent
    val inetMs = internetPing.avgMs ?: 999.0
    val gwMs = gatewayPing.avgMs
    val rssi = wifi?.rssiDbm
    val linkSpeed = wifi?.linkSpeedMbps
    val isEthernet = wifi?.transport.equals("Ethernet", ignoreCase = true)

    if (loss > 0) {
        tips += "Detected $loss% packet loss to the internet — this causes sudden 4K buffering and live stream drops."
    }
    if (gwMs != null && gwMs > 18.0) {
        tips += "High local router latency (${formatMs(gwMs)}). Try moving the router closer, switching to 5 GHz Wi-Fi, or using Ethernet."
    }
    if (!isEthernet && rssi != null && rssi < -72) {
        tips += "Weak Wi-Fi signal ($rssi dBm). Reposition antennas or use an Ethernet adapter for stable 4K HDR bitrates."
    }
    if (!isEthernet && wifi?.bandLabel?.contains("2.4", ignoreCase = true) == true) {
        tips += "TV is on 2.4 GHz Wi-Fi. Switching to 5 GHz reduces interference and boosts streaming throughput."
    }
    if (!isEthernet && linkSpeed != null && linkSpeed < 65) {
        tips += "Low Wi-Fi link speed ($linkSpeed Mbps) may struggle with high-bitrate 4K REMUX or game streaming."
    }
    if (dnsLookupMs != null && dnsLookupMs > 180L) {
        tips += "Slow DNS lookup (${dnsLookupMs} ms). Setting Private DNS to Cloudflare (1dot1dot1dot1.cloudflare-dns.com) or AdGuard can speed up app loading."
    }

    val verdict = when {
        loss >= 15 || inetMs > 140.0 || (rssi != null && rssi < -80) || (linkSpeed != null && linkSpeed < 25) ->
            StreamingVerdict.BUFFERING_RISK
        loss == 0 && inetMs <= 55.0 && (gwMs == null || gwMs <= 15.0) &&
            (isEthernet || ((rssi == null || rssi >= -67) && (linkSpeed == null || linkSpeed >= 80))) ->
            StreamingVerdict.READY_4K
        else -> StreamingVerdict.READY_1080P
    }

    if (tips.isEmpty()) {
        tips += if (verdict == StreamingVerdict.READY_4K) {
            "Low latency, 0% packet loss, and strong link headroom — ideal for 4K HDR, Dolby Vision, and Moonlight game streaming."
        } else {
            "Connection looks healthy for smooth 1080p and standard 4K streaming."
        }
    }
    return verdict to tips
}

internal fun parseNetworkDiagnostics(
    raw: String,
    wifi: WifiSnapshot?,
    dnsLabel: String
): TvNetworkDiagnostics {
    var gatewayIp: String? = null
    var dnsDeltaMs: Long? = null
    val gwBuf = StringBuilder()
    val inetBuf = StringBuilder()
    val dnsBuf = StringBuilder()
    var section = ""

    for (line in raw.lineSequence()) {
        val trimmed = line.trim()
        when {
            trimmed.startsWith("__gw:") -> {
                gatewayIp = trimmed.removePrefix("__gw:").trim().takeIf { it.isNotBlank() }
                continue
            }
            trimmed.startsWith("__dns_ms:") -> {
                val parts = trimmed.removePrefix("__dns_ms:").split(':')
                val t0 = parts.getOrNull(0)?.toLongOrNull()
                val t1 = parts.getOrNull(1)?.toLongOrNull()
                if (t0 != null && t1 != null && t0 > 0L && t1 >= t0) {
                    dnsDeltaMs = (t1 - t0).coerceAtMost(10_000L)
                }
                continue
            }
            trimmed == "__gw_ping" || trimmed == "__inet_ping" || trimmed == "__dns_ping" -> {
                section = trimmed
                continue
            }
        }
        when (section) {
            "__gw_ping" -> gwBuf.appendLine(line)
            "__inet_ping" -> inetBuf.appendLine(line)
            "__dns_ping" -> dnsBuf.appendLine(line)
        }
    }

    val gwPing = parsePingOutput(gwBuf.toString())
    val inetPing = parsePingOutput(inetBuf.toString())
    val dnsPing = parsePingOutput(dnsBuf.toString())
    val effectiveDnsMs = when {
        dnsPing.reachable && dnsDeltaMs != null -> dnsDeltaMs
        dnsPing.avgMs != null -> dnsPing.avgMs.toLong()
        else -> null
    }
    val (verdict, tips) = evaluateStreamingVerdict(gwPing, inetPing, effectiveDnsMs, wifi)

    return TvNetworkDiagnostics(
        gatewayIp = gatewayIp,
        gatewayPing = gwPing,
        internetPing = inetPing,
        dnsPing = dnsPing,
        dnsLookupMs = effectiveDnsMs,
        wifi = wifi,
        dnsLabel = dnsLabel,
        verdict = verdict,
        tips = tips
    )
}

internal fun formatMs(value: Double?): String = when {
    value == null -> "—"
    value < 10.0 -> String.format(Locale.US, "%.1f ms", value)
    else -> "${value.toInt()} ms"
}

internal fun buildNetworkDiagnosticsReport(tvName: String, host: String, diag: TvNetworkDiagnostics): String = buildString {
    appendLine("A4 TV Bridge — Network & Streaming Diagnostics")
    appendLine("TV: $tvName ($host)")
    appendLine("Verdict: ${diag.verdict.title}")
    appendLine("Router Gateway (${diag.gatewayIp ?: "unknown"}): ${formatMs(diag.gatewayPing.avgMs)} (${diag.gatewayPing.packetLossPercent}% loss)")
    appendLine("Internet Ping (1.1.1.1): ${formatMs(diag.internetPing.avgMs)} (${diag.internetPing.packetLossPercent}% loss)")
    appendLine("DNS Lookup (dns.google): ${diag.dnsLookupMs?.let { "$it ms" } ?: "Failed"} · Private DNS: ${diag.dnsLabel}")
    diag.wifi?.let { w ->
        val link = listOfNotNull(w.transport, w.bandLabel, w.linkSpeedMbps?.let { "$it Mbps" }, w.rssiDbm?.let { "$it dBm" })
            .joinToString(" · ")
        if (link.isNotBlank()) appendLine("Link: $link")
    }
    if (diag.tips.isNotEmpty()) {
        appendLine("Notes:")
        diag.tips.forEach { appendLine("- $it") }
    }
}.trim()

internal fun BridgeActivity.networkDiagnosticsPage() {
    val tv = connection ?: return
    val owner = content
    val tvName = tvTitle() ?: tv.model
    pageHeader(
        "Network & Streaming Test",
        "Runs live TV-side router ping, internet latency, packet loss, DNS & Wi-Fi readiness checks"
    )

    val host = column()
    content.addView(host, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP))

    fun runTest() {
        host.removeAllViews()
        host.addView(outlinedCard(field, radius = 18, stroke = 1).apply {
            addView(text("Running TV-side network diagnostics…", 16, ink, bold = true))
            addView(text("Measuring router gateway ping, 1.1.1.1 latency, packet loss, DNS resolution & Wi-Fi link speed directly from ${tvName}.", 12, muted).apply {
                setLineSpacing(px(3).toFloat(), 1f)
                setPadding(0, px(6), 0, 0)
            })
        }, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP))

        tvTask({ runNetworkDiagnostics() }) { diag ->
            if (content !== owner) return@tvTask
            host.removeAllViews()

            // 1. Streaming Readiness Verdict Hero Card
            val (heroBg, heroStroke, badgeTextColor) = when (diag.verdict) {
                StreamingVerdict.READY_4K -> Triple(greenBg, greenStroke, successInk)
                StreamingVerdict.READY_1080P -> Triple(tint, accent, accent)
                StreamingVerdict.BUFFERING_RISK -> Triple(warningBg, orange, orange)
                StreamingVerdict.OFFLINE -> Triple(dangerBg, rose, dangerInk)
            }
            val hero = column().apply {
                background = card(heroBg, 20, outlined = false).apply { setStroke(px(2), heroStroke) }
                setPadding(px(16), px(16), px(16), px(14))
            }
            val heroTop = row()
            val circle = FrameLayout(this).apply {
                background = rounded(heroStroke, 50)
                addView(Glyph(this@networkDiagnosticsPage, Mark.SPEED, Color.WHITE, 20),
                    FrameLayout.LayoutParams(px(22), px(22), Gravity.CENTER))
            }
            heroTop.addView(circle, LinearLayout.LayoutParams(px(46), px(46)).apply { marginEnd = px(12) })
            val heroCopy = column().apply {
                addView(text(diag.verdict.badge, 10, badgeTextColor, bold = true).apply { letterSpacing = 0.08f })
                addView(text(diag.verdict.title, 19, ink, bold = true).apply { setPadding(0, px(2), 0, 0) })
                val summaryLine = buildString {
                    append("Internet ${formatMs(diag.internetPing.avgMs)}")
                    append(" · ${diag.internetPing.packetLossPercent}% loss")
                    diag.wifi?.linkSpeedMbps?.let { append(" · $it Mbps") }
                }
                addView(text(summaryLine, 12, muted).apply {
                    typeface = monoTypeface
                    setPadding(0, px(4), 0, 0)
                })
            }
            heroTop.addView(heroCopy, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f))
            hero.addView(heroTop)
            host.addView(hero, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(12) })

            // 2. 2x2 Diagnostic Metrics Grid
            data class DiagTile(val label: String, val value: String, val sub: String, val color: Int)
            val tilesData = listOf(
                DiagTile(
                    "Router Ping",
                    formatMs(diag.gatewayPing.avgMs),
                    diag.gatewayIp ?: "Gateway N/A",
                    if ((diag.gatewayPing.avgMs ?: 999.0) <= 15.0) green else orange
                ),
                DiagTile(
                    "Internet Ping",
                    formatMs(diag.internetPing.avgMs),
                    "1.1.1.1 (Cloudflare)",
                    if ((diag.internetPing.avgMs ?: 999.0) <= 55.0) accentBright else orange
                ),
                DiagTile(
                    "Packet Loss",
                    "${diag.internetPing.packetLossPercent}%",
                    "${diag.internetPing.received}/${diag.internetPing.transmitted} packets",
                    if (diag.internetPing.packetLossPercent == 0) green else rose
                ),
                DiagTile(
                    "DNS Lookup",
                    diag.dnsLookupMs?.let { "$it ms" } ?: "Failed",
                    "DNS: ${diag.dnsLabel}",
                    if ((diag.dnsLookupMs ?: 999L) <= 150L) purple else orange
                )
            )
            for (pair in tilesData.chunked(2)) {
                val r = equalHeightRow()
                pair.forEachIndexed { idx, item ->
                    val box = outlinedCard(field, radius = 16, stroke = 1).apply {
                        setPadding(px(14), px(12), px(12), px(12))
                        addView(text(item.label, 12, muted, bold = true))
                        addView(text(item.value, 20, item.color, bold = true).apply {
                            typeface = monoTypeface
                            setPadding(0, px(6), 0, 0)
                            isSingleLine = true
                            maxLines = 1
                            ellipsize = android.text.TextUtils.TruncateAt.END
                        })
                        addView(text(item.sub, 11, dim).apply {
                            setPadding(0, px(4), 0, 0)
                            isSingleLine = true
                            ellipsize = android.text.TextUtils.TruncateAt.END
                        })
                    }
                    r.addView(box, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f).apply {
                        if (idx > 0) marginStart = px(10)
                    })
                }
                host.addView(r, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(10) })
            }

            // 3. Link & Signal Details Card
            val linkCard = outlinedCard(field, radius = 18, stroke = 1)
            linkCard.addView(text("TV LINK & SIGNAL DETAILS", 11, dim, bold = true).apply {
                letterSpacing = 0.08f
                setPadding(0, 0, 0, px(6))
            })
            fun kv(k: String, v: String, mono: Boolean = false) {
                val line = row().apply { setPadding(0, px(6), 0, px(6)) }
                line.addView(text(k, 13, muted), LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f))
                line.addView(text(v, 13, ink, bold = true).apply {
                    if (mono) typeface = monoTypeface
                    gravity = Gravity.END
                })
                linkCard.addView(line)
            }
            val w = diag.wifi
            kv("Transport", w?.transport ?: "Local LAN")
            kv("Band & Link Speed", listOfNotNull(w?.bandLabel, w?.linkSpeedMbps?.let { "$it Mbps" }).joinToString(" · ").ifBlank { "—" })
            w?.rssiDbm?.let { rssi ->
                val qual = when {
                    rssi >= -58 -> "Excellent"
                    rssi >= -68 -> "Good"
                    rssi >= -78 -> "Fair"
                    else -> "Weak"
                }
                kv("Wi-Fi Signal", "$rssi dBm ($qual)", mono = true)
            }
            kv("Router Gateway", diag.gatewayIp ?: "—", mono = true)
            kv("Private DNS", diag.dnsLabel, mono = true)
            host.addView(linkCard, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(12) })

            // 4. Recommendations & Actions
            val tipsCard = outlinedCard(field, radius = 18, stroke = 1)
            tipsCard.addView(text("DIAGNOSIS & TIPS", 11, dim, bold = true).apply {
                letterSpacing = 0.08f
                setPadding(0, 0, 0, px(6))
            })
            diag.tips.forEachIndexed { idx, tip ->
                tipsCard.addView(text("• $tip", 13, ink).apply {
                    setLineSpacing(px(3).toFloat(), 1f)
                    setPadding(0, if (idx == 0) 0 else px(6), 0, 0)
                })
            }
            host.addView(tipsCard, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(12) })

            val actionRow = column()
            val runAgainBtn = button("Run Again", emphasis = true) { runTest() }
            val shareReportBtn = button("Share Report") {
                val reportText = buildNetworkDiagnosticsReport(tvName, tv.address.host, diag)
                val share = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, reportText)
                startActivity(Intent.createChooser(share, "Share TV Network Diagnostics"))
            }
            adaptiveGrid(actionRow, listOf(runAgainBtn, shareReportBtn), compactCols = 1, wideCols = 2, gapDp = 10, rowGapDp = 8, compactThresholdDp = 340)
            host.addView(actionRow, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(10) })

            tiles(host, 1,
                Tile("Configure Private DNS", Mark.SHIELD, "Switch to AdGuard, Cloudflare or Control D DNS") {
                    showDnsOptions()
                }
            )
        }
    }

    enablePullToRefresh { runTest() }
    runTest()
}
