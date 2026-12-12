package dev.a4tvbridge.independent

import android.graphics.Color
import android.view.Gravity
import android.widget.LinearLayout
import kotlin.math.roundToInt

internal data class DnsBenchmarkTarget(
    val id: String,
    val name: String,
    val badge: String,
    val badgeColor: Int,
    val ip: String,
    val tlsHostname: String,
    val blocksAds: Boolean
)

internal val DNS_BENCHMARK_TARGETS = listOf(
    DnsBenchmarkTarget("adguard", "AdGuard DNS", "AG", 0xFF059669.toInt(), "94.140.14.14", "dns.adguard-dns.com", true),
    DnsBenchmarkTarget("cloudflare", "Cloudflare 1.1.1.1", "CF", 0xFFF97316.toInt(), "1.1.1.1", "one.one.one.one", false),
    DnsBenchmarkTarget("quad9", "Quad9 Security", "Q9", 0xFF2563EB.toInt(), "9.9.9.9", "dns.quad9.net", true),
    DnsBenchmarkTarget("google", "Google Public DNS", "GG", 0xFF0284C7.toInt(), "8.8.8.8", "dns.google", false),
    DnsBenchmarkTarget("mullvad", "Mullvad Adblock", "MV", 0xFF6D28D9.toInt(), "194.242.2.3", "adblock.dns.mullvad.net", true),
    DnsBenchmarkTarget("controld", "Control D Adblock", "CD", 0xFF0D9488.toInt(), "76.76.2.2", "p2.freedns.controld.com", true)
)

internal data class DnsBenchmarkEntry(
    val target: DnsBenchmarkTarget,
    val latencyMs: Double?,
    val reachable: Boolean
)

internal data class AdBlockVerificationResult(
    val activeDnsMode: String,
    val activeDnsHostname: String,
    val blockedCount: Int,
    val totalTested: Int,
    val domainResults: List<Pair<String, Boolean>>,
    val benchmarks: List<DnsBenchmarkEntry>
) {
    val adBlockingVerified: Boolean get() = blockedCount > 0
}

internal fun parseDnsBenchmarkAndAdBlockOutput(rawOutput: String): AdBlockVerificationResult {
    var dnsMode = "opportunistic"
    var dnsHost = ""
    val latencyByTargetId = mutableMapOf<String, Double?>()
    val domainBlocked = mutableListOf<Pair<String, Boolean>>()

    var section = ""
    var currentId = ""
    for (rawLine in rawOutput.lineSequence()) {
        val line = rawLine.trim()
        if (line.isEmpty()) continue
        when {
            line.startsWith("__dns_mode=") -> {
                dnsMode = line.substringAfter("__dns_mode=").trim()
                continue
            }
            line.startsWith("__dns_host=") -> {
                dnsHost = line.substringAfter("__dns_host=").trim()
                continue
            }
            line.startsWith("__bench_") -> {
                section = "bench"
                currentId = line.removePrefix("__bench_").trim()
                continue
            }
            line.startsWith("__adcheck_") -> {
                section = "adcheck"
                currentId = line.removePrefix("__adcheck_").trim()
                continue
            }
        }
        when (section) {
            "bench" -> {
                val rttMatch = Regex("""time[=<]([\d.]+)\s*ms""", RegexOption.IGNORE_CASE).find(line)
                    ?: Regex("""min/avg/max(?:/mdev)?\s*=\s*[\d.]+/([\d.]+)/""", RegexOption.IGNORE_CASE).find(line)
                if (rttMatch != null) {
                    val ms = rttMatch.groupValues[1].toDoubleOrNull()
                    if (ms != null && ms > 0.0) {
                        latencyByTargetId[currentId] = ms
                    }
                }
            }
            "adcheck" -> {
                if (line.startsWith("RESULT=")) {
                    val v = line.removePrefix("RESULT=").trim()
                    val resolvedIp = Regex("""\(([0-9.]+)\)""").find(v)?.groupValues?.get(1)
                    val blocked = if (resolvedIp != null) {
                        resolvedIp == "0.0.0.0" || resolvedIp == "127.0.0.1"
                    } else {
                        v.contains("0.0.0.0") ||
                            v.contains("127.0.0.1") ||
                            v.contains("NXDOMAIN", ignoreCase = true) ||
                            v.contains("unknown host", ignoreCase = true) ||
                            v.contains("bad address", ignoreCase = true) ||
                            v.contains("BLOCKED", ignoreCase = true)
                    }
                    domainBlocked.add(currentId to blocked)
                }
            }
        }
    }

    val entries = DNS_BENCHMARK_TARGETS.map { t ->
        val ms = latencyByTargetId[t.id]
        DnsBenchmarkEntry(t, ms, ms != null)
    }.sortedWith(
        compareBy<DnsBenchmarkEntry> { it.latencyMs ?: Double.MAX_VALUE }
            .thenByDescending { it.target.blocksAds }
    )

    val finalDomains = if (domainBlocked.isEmpty()) {
        listOf(
            "pagead2.googlesyndication.com" to false,
            "doubleclick.net" to false,
            "adservice.google.com" to false
        )
    } else {
        domainBlocked
    }

    return AdBlockVerificationResult(
        activeDnsMode = dnsMode,
        activeDnsHostname = if (dnsHost == "null") "" else dnsHost,
        blockedCount = finalDomains.count { it.second },
        totalTested = finalDomains.size,
        domainResults = finalDomains,
        benchmarks = entries
    )
}

internal fun TvConnection.runDnsBenchmarkAndAdBlockTest(): AdBlockVerificationResult {
    val script = buildString {
        appendLine("echo __dns_mode=\$(settings get global private_dns_mode 2>/dev/null)")
        appendLine("echo __dns_host=\$(settings get global private_dns_specifier 2>/dev/null)")
        for (target in DNS_BENCHMARK_TARGETS) {
            appendLine("echo __bench_${target.id}")
            appendLine("ping -c 1 -W 1 ${target.ip} 2>/dev/null || true")
        }
        val adDomains = listOf(
            "pagead2.googlesyndication.com",
            "doubleclick.net",
            "adservice.google.com"
        )
        for (dom in adDomains) {
            appendLine("echo __adcheck_$dom")
            appendLine("OUT=\$(ping -c 1 -W 1 $dom 2>&1 | head -n 2 || echo BLOCKED)")
            appendLine("echo RESULT=\$OUT")
        }
    }
    val raw = command(script).text
    return parseDnsBenchmarkAndAdBlockOutput(raw)
}

internal fun BridgeActivity.dnsBenchmarkPage() {
    val tv = connection ?: return
    val owner = content
    enablePullToRefresh { refresh() }
    pageHeader(
        "Live DNS Speed Benchmark & Ad-Block Verifier",
        "Benchmark DNS latency directly from your TV, verify ad-domain blocking & apply the fastest server in 1 tap"
    )

    val host = column()
    host.addView(text("Benchmarking DNS servers & testing ad-domain filtering on TV…", 13, muted).apply {
        setPadding(px(4), px(6), px(4), px(6))
    })
    content.addView(host)

    fun applyPrivateDnsHost(hostname: String, providerName: String) {
        tvTask({ writeDns(listOf("hostname", hostname)) }) {
            report("Applied $providerName ($hostname) on TV.", NoticeTone.SUCCESS)
            refresh()
        }
    }

    fun runBenchmark() {
        tvTask({ runDnsBenchmarkAndAdBlockTest() }) { res ->
            if (content !== owner) return@tvTask
            host.removeAllViews()

            // 1. Ad-Block Verification Verdict Hero Card
            val hero = outlinedCard(field, radius = 18, stroke = 1)
            val top = row().apply {
                gravity = Gravity.CENTER_VERTICAL
                addView(text("TV Ad-Block Verification", 16, bold = true),
                    LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f))
                val tone = if (res.adBlockingVerified) successInk else orange
                val bg = if (res.adBlockingVerified) greenBg else warningBg
                val label = if (res.adBlockingVerified) {
                    "ACTIVE (${res.blockedCount}/${res.totalTested} BLOCKED)"
                } else {
                    "UNFILTERED (0/${res.totalTested})"
                }
                addView(text(label, 10, tone, bold = true).apply {
                    background = card(bg, 8, outlined = false)
                    setPadding(px(9), px(4), px(9), px(4))
                })
            }
            hero.addView(top)
            val currentDnsDesc = if (res.activeDnsMode == "hostname" && res.activeDnsHostname.isNotBlank()) {
                "Current TV Private DNS: ${res.activeDnsHostname}"
            } else {
                "Current TV Private DNS: Automatic / ISP Default (${res.activeDnsMode})"
            }
            hero.addView(text(currentDnsDesc, 12, accent, bold = true).apply {
                typeface = monoTypeface
                setPadding(0, px(5), 0, px(6))
            })

            res.domainResults.forEach { (domain, blocked) ->
                val statusLabel = if (blocked) "BLOCKED" else "RESOLVED (Ads Allowed)"
                val statusColor = if (blocked) successInk else muted
                val domRow = row().apply {
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(0, px(2), 0, px(2))
                    addView(text(domain, 11, muted).apply { typeface = monoTypeface },
                        LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f))
                    addView(text(statusLabel, 11, statusColor, bold = true))
                }
                hero.addView(domRow)
            }

            val fastestAdBlocker = res.benchmarks.firstOrNull { it.reachable && it.target.blocksAds }
                ?: res.benchmarks.firstOrNull { it.target.blocksAds }
            val btnHost = column().apply { setPadding(0, px(10), 0, 0) }
            val actionButtons = buildList {
                if (fastestAdBlocker != null) {
                    val msLabel = fastestAdBlocker.latencyMs?.let { "${it.roundToInt()} ms" } ?: "Recommended"
                    add(button("Apply Fastest Ad-Blocker (${fastestAdBlocker.target.name} · $msLabel)", emphasis = true) {
                        applyPrivateDnsHost(fastestAdBlocker.target.tlsHostname, fastestAdBlocker.target.name)
                    })
                }
                add(button("Re-Test") { runBenchmark() })
            }
            adaptiveGrid(
                parent = btnHost,
                views = actionButtons,
                compactCols = 1,
                wideCols = actionButtons.size.coerceAtLeast(1),
                gapDp = 6,
                rowGapDp = 6,
                compactThresholdDp = 390
            )
            hero.addView(btnHost)
            host.addView(hero, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
                bottomMargin = px(14)
            })

            // 2. Ranked DNS Server Ping RTT Benchmark Table
            host.addView(sectionLabel("Ranked TV-Side DNS Server Ping RTT (ms)"),
                LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(6) })

            res.benchmarks.forEachIndexed { idx, entry ->
                val target = entry.target
                val isCurrent = res.activeDnsMode == "hostname" &&
                    res.activeDnsHostname.equals(target.tlsHostname, ignoreCase = true)
                val card = outlinedCard(surfaceElevated, radius = 16, stroke = 1)
                val rowView = row().apply {
                    gravity = Gravity.CENTER_VERTICAL
                    val badge = text(target.badge, 12, Color.WHITE, bold = true).apply {
                        gravity = Gravity.CENTER
                        background = card(target.badgeColor, 10, outlined = false)
                    }
                    addView(badge, LinearLayout.LayoutParams(px(36), px(36)).apply { marginEnd = px(10) })

                    val col = column().apply {
                        val rankPrefix = if (idx == 0 && entry.reachable) "★ #1 Fastest · " else "#${idx + 1} · "
                        addView(text("$rankPrefix${target.name}", 14, bold = true))
                        val filterTag = if (target.blocksAds) "Ad & Tracker Blocking" else "Fast Unfiltered DNS"
                        addView(text("${target.tlsHostname} · $filterTag", 11, muted).apply {
                            typeface = monoTypeface
                            setPadding(0, px(2), 0, 0)
                        })
                    }
                    addView(col, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f).apply { marginEnd = px(8) })

                    val msText = entry.latencyMs?.let { "${it.roundToInt()} ms" } ?: "Timeout"
                    val msColor = when {
                        entry.latencyMs == null -> muted
                        entry.latencyMs <= 35.0 -> successInk
                        entry.latencyMs <= 90.0 -> accent
                        else -> orange
                    }
                    addView(text(msText, 12, msColor, bold = true).apply {
                        typeface = monoTypeface
                        setPadding(0, 0, px(8), 0)
                    })

                    addView(button(if (isCurrent) "Active" else "Apply", emphasis = !isCurrent && idx == 0) {
                        applyPrivateDnsHost(target.tlsHostname, target.name)
                    }, LinearLayout.LayoutParams(BridgeActivity.WRAP, BridgeActivity.WRAP))
                }
                card.addView(rowView)
                host.addView(card, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
                    bottomMargin = px(8)
                })
            }
        }
    }

    runBenchmark()
}
