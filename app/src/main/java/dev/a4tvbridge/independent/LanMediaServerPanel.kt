package dev.a4tvbridge.independent

import android.content.ClipData
import android.content.ClipboardManager
import android.view.Gravity
import android.widget.LinearLayout
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import java.net.InetSocketAddress
import java.net.Socket

internal enum class LanMediaProtocol(
    val port: Int,
    val label: String,
    val badge: String,
    val scheme: String
) {
    SMB(445, "SMB / Windows / NAS Share", "SMB", "smb"),
    JELLYFIN(8096, "Jellyfin Media Server", "JF", "http"),
    PLEX(32400, "Plex Media Server", "PX", "http"),
    DLNA_MINIDLNA(8200, "DLNA / MiniDLNA Server", "DLNA", "http"),
    SYNOLOGY_DSM(5000, "Synology NAS Media Server", "NAS", "http"),
    FTP(21, "FTP Media Share", "FTP", "ftp")
}

internal data class DiscoveredLanServer(
    val host: String,
    val protocol: LanMediaProtocol,
    val rttMs: Int
) {
    val shareUri: String
        get() = when (protocol) {
            LanMediaProtocol.SMB -> "smb://$host/"
            LanMediaProtocol.PLEX -> "http://$host:${protocol.port}/web"
            LanMediaProtocol.FTP -> "ftp://$host:${protocol.port}/"
            else -> "http://$host:${protocol.port}/"
        }
}

internal fun extractSubnetPrefix(ip: String): String? {
    val parts = ip.trim().split('.')
    if (parts.size != 4) return null
    val octets = parts.map { it.toIntOrNull() ?: return null }
    if (octets.any { it !in 0..255 }) return null
    return "${octets[0]}.${octets[1]}.${octets[2]}"
}

internal fun buildLanServerScanHosts(tvIp: String, gatewayIp: String? = null): List<String> {
    val prefix = extractSubnetPrefix(tvIp) ?: return listOf(tvIp)
    val priority = linkedSetOf<String>()
    if (!gatewayIp.isNullOrBlank() && gatewayIp.startsWith("$prefix.")) priority.add(gatewayIp)
    priority.add("$prefix.1")
    priority.add("$prefix.2")
    priority.add("$prefix.10")
    priority.add("$prefix.50")
    priority.add("$prefix.100")
    priority.add("$prefix.101")
    priority.add("$prefix.200")
    priority.add("$prefix.254")
    for (hostNum in 1..254) {
        val candidate = "$prefix.$hostNum"
        if (candidate != tvIp) priority.add(candidate)
    }
    return priority.toList()
}

internal suspend fun scanLanMediaServers(tvIp: String): List<DiscoveredLanServer> = withContext(Dispatchers.IO) {
    val hosts = buildLanServerScanHosts(tvIp)
    val protocols = listOf(
        LanMediaProtocol.SMB,
        LanMediaProtocol.JELLYFIN,
        LanMediaProtocol.PLEX,
        LanMediaProtocol.DLNA_MINIDLNA,
        LanMediaProtocol.SYNOLOGY_DSM
    )
    val found = mutableListOf<DiscoveredLanServer>()
    for (batch in hosts.chunked(48)) {
        val batchResults = coroutineScope {
            batch.flatMap { h ->
                protocols.map { proto ->
                    async {
                        val start = System.currentTimeMillis()
                        val open = runCatching {
                            Socket().use { s ->
                                s.connect(InetSocketAddress(h, proto.port), 180)
                                true
                            }
                        }.getOrDefault(false)
                        if (open) {
                            val rtt = (System.currentTimeMillis() - start).toInt().coerceAtLeast(1)
                            DiscoveredLanServer(h, proto, rtt)
                        } else null
                    }
                }
            }.awaitAll().filterNotNull()
        }
        found += batchResults
    }
    found.sortedWith(
        compareBy<DiscoveredLanServer> { it.rttMs }.thenBy { it.host }
    )
}

internal fun TvConnection.measureTvToServerThroughputMbps(serverHost: String, port: Int): Pair<Double?, String> {
    val cleanHost = serverHost.trim()
    require(cleanHost.matches(Regex("[0-9a-zA-Z.:-]+"))) { "Invalid server host." }
    val raw = command("ping -c 3 -W 1 ${shellText(cleanHost)} 2>/dev/null || true").text
    val avgMatch = Regex("""min/avg/max(?:/mdev)?\s*=\s*[\d.]+/([\d.]+)/""", RegexOption.IGNORE_CASE).find(raw)
        ?: Regex("""time[=<]([\d.]+)\s*ms""", RegexOption.IGNORE_CASE).find(raw)
    val avgRtt = avgMatch?.groupValues?.get(1)?.toDoubleOrNull()
    val verdict = when {
        avgRtt == null -> "Reachable over TCP :$port (ICMP ping blocked by host)"
        avgRtt <= 4.0 -> String.format(java.util.Locale.US, "%.1f ms avg LAN ping · Low Latency", avgRtt)
        avgRtt <= 15.0 -> String.format(java.util.Locale.US, "%.1f ms avg LAN ping · Good Wi-Fi Link", avgRtt)
        else -> String.format(java.util.Locale.US, "%.1f ms avg LAN ping · High Wi-Fi Latency/Jitter", avgRtt)
    }
    return avgRtt to verdict
}

internal fun BridgeActivity.lanMediaServerPage() {
    val tv = connection ?: return
    val owner = content
    enablePullToRefresh { refresh() }
    pageHeader(
        "LAN Media Server (SMB / NAS / Jellyfin / Plex) Scanner",
        "Discover local SMB, NAS, DLNA, Jellyfin & Plex servers, test TV link latency, and open shares in VLC/Nova/Kodi"
    )

    val host = column()
    host.addView(text("Scanning home LAN around ${tv.address.host} for SMB, Jellyfin, Plex & DLNA servers…", 13, muted).apply {
        setPadding(px(4), px(6), px(4), px(6))
    })
    content.addView(host)

    fun copyShareUri(uri: String) {
        getSystemService(ClipboardManager::class.java)
            ?.setPrimaryClip(ClipData.newPlainText("LAN Media Server URL", uri))
        tvTask({ pasteClipboardText(uri) }) {
            report("Copied $uri to phone & TV clipboard.", NoticeTone.SUCCESS)
        }
    }

    fun openShareOnTv(server: DiscoveredLanServer) {
        tvTask({
            val uri = server.shareUri
            command(
                "am start -a android.intent.action.VIEW -d ${shellText(uri)} >/dev/null 2>&1 || " +
                    "monkey -p org.videolan.vlc -c android.intent.category.LEANBACK_LAUNCHER 1 >/dev/null 2>&1 || true"
            )
            pasteClipboardText(uri)
        }) {
            report("Sent ${server.shareUri} to TV & copied share path to TV clipboard.", NoticeTone.SUCCESS)
        }
    }

    fun runScan() {
        tvTask({
            // Blocking wrapper around coroutine scan on IO
            kotlinx.coroutines.runBlocking {
                scanLanMediaServers(tv.address.host)
            }
        }) { servers ->
            if (content !== owner) return@tvTask
            host.removeAllViews()

            // 1. Custom Server / NAS Tester Card
            val customCard = outlinedCard(field, radius = 18, stroke = 1)
            customCard.addView(text("Test or Open Specific NAS / SMB / Media Server IP", 15, bold = true))
            val prefix = extractSubnetPrefix(tv.address.host) ?: "192.168.1"
            val ipField = input("$prefix.100 or smb://$prefix.100/Movies").apply {
                setSingleLine()
                typeface = monoTypeface
                background = inputBackground(surfaceElevated, 14)
                setPadding(px(14), px(11), px(14), px(11))
            }
            customCard.addView(ipField, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
                topMargin = px(8)
                bottomMargin = px(8)
            })
            val customBtns = column()
            val latencyBtn = button("Test Latency from TV", emphasis = true) {
                val raw = ipField.text.toString().trim()
                val cleanHost = raw.removePrefix("smb://").removePrefix("http://").substringBefore('/').substringBefore(':')
                if (cleanHost.isBlank()) {
                    ipField.error = "Enter a NAS/PC IP address."
                    return@button
                }
                tvTask({ measureTvToServerThroughputMbps(cleanHost, 445) }) { (_, verdict) ->
                    report("$cleanHost: $verdict", NoticeTone.SUCCESS)
                }
            }
            val copySmbBtn = button("Copy smb:// to TV") {
                val raw = ipField.text.toString().trim().ifBlank { "$prefix.1" }
                val uri = if (raw.contains("://")) raw else "smb://$raw/"
                copyShareUri(uri)
            }
            adaptiveGrid(customBtns, listOf(latencyBtn, copySmbBtn), compactCols = 1, wideCols = 2, gapDp = 8, rowGapDp = 8, compactThresholdDp = 360)
            customCard.addView(customBtns)
            host.addView(customCard, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
                bottomMargin = px(14)
            })

            // 2. Discovered Servers Section
            val hdr = row().apply {
                gravity = Gravity.CENTER_VERTICAL
                addView(sectionLabel("Discovered Home Media Servers (${servers.size})"),
                    LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f))
                addView(textButton("Rescan") { runScan() }.apply {
                    textSize = 12f
                    minHeight = px(38)
                    minimumHeight = px(38)
                })
            }
            host.addView(hdr, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
                bottomMargin = px(6)
            })

            if (servers.isEmpty()) {
                host.addView(outlinedCard(surfaceElevated, radius = 14, stroke = 1).apply {
                    addView(text(
                        "No open SMB (:445), Jellyfin (:8096), Plex (:32400), or DLNA (:8200) ports responded in the quick scan. You can test any NAS IP directly above.",
                        12,
                        muted
                    ))
                })
            } else {
                servers.forEach { srv ->
                    val card = outlinedCard(surfaceElevated, radius = 16, stroke = 1)
                    val top = row().apply {
                        gravity = Gravity.CENTER_VERTICAL
                        addView(text("${srv.protocol.label} (${srv.host})", 14, bold = true),
                            LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f))
                        addView(text("${srv.rttMs} ms", 11, successInk, bold = true).apply {
                            typeface = monoTypeface
                            background = card(greenBg, 8, outlined = false)
                            setPadding(px(8), px(3), px(8), px(3))
                        })
                    }
                    card.addView(top)
                    card.addView(text("${srv.shareUri} · Port ${srv.protocol.port}", 11, accent).apply {
                        typeface = monoTypeface
                        setPadding(0, px(3), 0, px(8))
                    })

                    val btns = column()
                    val openBtn = button("Open on TV", emphasis = true) {
                        openShareOnTv(srv)
                    }
                    val speedBtn = button("Test LAN Ping") {
                        tvTask({ measureTvToServerThroughputMbps(srv.host, srv.protocol.port) }) { (_, verdict) ->
                            report("${srv.host}: $verdict", NoticeTone.SUCCESS)
                        }
                    }
                    val copyBtn = button("Copy Path") {
                        copyShareUri(srv.shareUri)
                    }
                    adaptiveGrid(btns, listOf(openBtn, speedBtn, copyBtn), compactCols = 1, wideCols = 3, gapDp = 6, rowGapDp = 6, compactThresholdDp = 420)
                    card.addView(btns)
                    host.addView(card, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
                        bottomMargin = px(8)
                    })
                }
            }
        }
    }

    runScan()
}
