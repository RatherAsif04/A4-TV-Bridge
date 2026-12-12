package dev.a4tvbridge.independent

import android.view.Gravity
import android.widget.LinearLayout

internal data class HostsEntryItem(
    val ip: String,
    val domain: String
)

internal data class DomainBlockProbeResult(
    val domain: String,
    val resolvedIp: String?,
    val blocked: Boolean
)

internal data class TvHostsAndDohState(
    val privateDnsMode: String,
    val privateDnsSpecifier: String,
    val hostsEntries: List<HostsEntryItem>,
    val totalHostsLines: Int,
    val adProbe: DomainBlockProbeResult?
)

internal fun validatePrivateDnsHostname(raw: String): String? {
    val clean = raw.trim().lowercase()
    if (clean.isEmpty() || clean.length > 120) return null
    val hostRegex = Regex("""^[a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?(\.[a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?)+$""")
    return if (hostRegex.matches(clean)) clean else null
}

internal fun parseTvHostsAndDohState(rawOutput: String): TvHostsAndDohState {
    var mode = "opportunistic"
    var spec = ""
    var totalHosts = 0
    val hostsList = mutableListOf<HostsEntryItem>()
    var probeDomain = ""
    var probeIp: String? = null
    var section = ""

    for (rawLine in rawOutput.lineSequence()) {
        val line = rawLine.trim()
        when (line) {
            "__hosts" -> { section = "hosts"; continue }
            "__probe" -> { section = "probe"; continue }
        }
        when {
            line.startsWith("dns_mode=") -> {
                val v = line.substringAfter('=', "").trim()
                if (v.isNotEmpty() && v != "null") mode = v
            }
            line.startsWith("dns_spec=") -> {
                val v = line.substringAfter('=', "").trim()
                if (v != "null") spec = v
            }
            line.startsWith("hosts_count=") -> {
                totalHosts = line.substringAfter('=', "").trim().toIntOrNull() ?: 0
            }
            section == "hosts" && line.isNotEmpty() && !line.startsWith("#") -> {
                val parts = line.split(Regex("\\s+"))
                if (parts.size >= 2) {
                    hostsList += HostsEntryItem(parts[0], parts[1])
                }
            }
            section == "probe" && line.startsWith("domain=") -> {
                probeDomain = line.substringAfter('=', "").trim()
            }
            section == "probe" && line.startsWith("resolved=") -> {
                val ip = line.substringAfter('=', "").trim()
                probeIp = ip.takeIf { it.isNotEmpty() && it != "null" }
            }
        }
    }

    val adProbe = if (probeDomain.isNotEmpty()) {
        val blocked = probeIp == null || probeIp == "0.0.0.0" || probeIp == "127.0.0.1" || probeIp == "::"
        DomainBlockProbeResult(probeDomain, probeIp, blocked)
    } else null

    return TvHostsAndDohState(
        privateDnsMode = mode,
        privateDnsSpecifier = spec,
        hostsEntries = hostsList.take(30),
        totalHostsLines = maxOf(totalHosts, hostsList.size),
        adProbe = adProbe
    )
}

internal fun TvConnection.readTvHostsAndDohState(testDomain: String = "doubleclick.net"): TvHostsAndDohState {
    val safeDomain = validatePrivateDnsHostname(testDomain) ?: "doubleclick.net"
    val raw = command("""
        echo "dns_mode=${'$'}(settings get global private_dns_mode 2>/dev/null)"
        echo "dns_spec=${'$'}(settings get global private_dns_specifier 2>/dev/null)"
        if [ -r /system/etc/hosts ]; then
            CNT=${'$'}(grep -cvE '^(#|[[:space:]]*$)' /system/etc/hosts 2>/dev/null || echo 0)
        elif [ -r /etc/hosts ]; then
            CNT=${'$'}(grep -cvE '^(#|[[:space:]]*$)' /etc/hosts 2>/dev/null || echo 0)
        else
            CNT=0
        fi
        echo "hosts_count=${'$'}CNT"
        echo "__hosts"
        grep -vE '^(#|[[:space:]]*$)' /system/etc/hosts 2>/dev/null | head -n 20 || grep -vE '^(#|[[:space:]]*$)' /etc/hosts 2>/dev/null | head -n 20 || true
        echo "__probe"
        echo "domain=$safeDomain"
        POUT=${'$'}(ping -c 1 -W 2 $safeDomain 2>&1 | head -n 1)
        RES=${'$'}(echo "${'$'}POUT" | grep -oE '\(([0-9a-fA-F.:]+)\)' | tr -d '()' | head -n 1)
        echo "resolved=${'$'}RES"
    """.trimIndent()).text
    return parseTvHostsAndDohState(raw)
}

internal fun TvConnection.applyCustomPrivateDnsHostname(hostname: String?) {
    if (hostname == null) {
        command("""
            settings put global private_dns_mode opportunistic 2>/dev/null || true
            settings delete global private_dns_specifier 2>/dev/null || true
        """.trimIndent())
    } else {
        val valid = requireNotNull(validatePrivateDnsHostname(hostname)) { "Invalid DNS hostname" }
        command("""
            settings put global private_dns_mode hostname 2>/dev/null || true
            settings put global private_dns_specifier $valid 2>/dev/null || true
        """.trimIndent())
    }
}

internal fun BridgeActivity.hostsAndDohPage() {
    val owner = content
    enablePullToRefresh { refresh() }
    pageHeader(
        "Hosts Inspector & Custom Private DNS",
        "Inspect TV /etc/hosts entries, test live tracker blocking, and configure NextDNS, ControlD or custom DoT hostnames"
    )

    val host = column()
    host.addView(text("Reading TV /system/etc/hosts & Private DNS resolver…", 13, muted).apply {
        setPadding(px(4), px(6), px(4), px(6))
    })
    content.addView(host)

    fun loadState(probeDomain: String = "doubleclick.net") {
        tvTask({ readTvHostsAndDohState(probeDomain) }) { st ->
            if (content !== owner) return@tvTask
            host.removeAllViews()

            val activeCard = outlinedCard(if (st.privateDnsMode == "hostname") greenBg else field, radius = 18, stroke = 1)
            activeCard.addView(text("ACTIVE PRIVATE DNS (DNS-OVER-TLS)", 10, dim, bold = true).apply {
                letterSpacing = 0.08f
            })
            val label = when {
                st.privateDnsMode == "hostname" && st.privateDnsSpecifier.isNotBlank() -> st.privateDnsSpecifier
                st.privateDnsMode == "off" -> "Off (ISP / Router Plaintext DNS)"
                else -> "Automatic (Opportunistic)"
            }
            activeCard.addView(text(label, 16, if (st.privateDnsMode == "hostname") successInk else ink, bold = true).apply {
                setPadding(0, px(4), 0, px(4))
                typeface = monoTypeface
            })
            st.adProbe?.let { probe ->
                activeCard.addView(text(
                    if (probe.blocked) "Probe ${probe.domain}: Blocked (${probe.resolvedIp ?: "NXDOMAIN / 0.0.0.0"})"
                    else "Probe ${probe.domain}: Resolved to ${probe.resolvedIp} (Unblocked)",
                    12,
                    if (probe.blocked) successInk else orange,
                    bold = true
                ))
            }
            host.addView(activeCard, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
                bottomMargin = px(12)
            })

            // Custom Private DNS Input Card (NextDNS / ControlD / Custom)
            val customCard = outlinedCard(field, radius = 16, stroke = 1)
            customCard.addView(text("Apply Custom Private DNS Hostname", 14, bold = true))
            customCard.addView(text(
                "Enter your personal NextDNS (e.g. abc123.dns.nextdns.io), ControlD, or self-hosted DoT endpoint.",
                12,
                muted
            ).apply { setPadding(0, px(3), 0, px(8)) })
            val dnsInput = input("e.g. abc123.dns.nextdns.io").apply {
                setSingleLine()
                setText(st.privateDnsSpecifier)
                setPadding(px(12), px(10), px(12), px(10))
            }
            customCard.addView(dnsInput, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
                bottomMargin = px(8)
            })
            val btnList = listOf(
                button("Apply Hostname", emphasis = true) {
                    val valid = validatePrivateDnsHostname(dnsInput.text.toString())
                    if (valid == null) {
                        dnsInput.error = "Enter a valid DNS hostname"
                        return@button
                    }
                    tvTask({ applyCustomPrivateDnsHostname(valid) }) {
                        report("Applied Private DNS: $valid", NoticeTone.SUCCESS)
                        loadState()
                    }
                },
                button("Reset to Auto") {
                    tvTask({ applyCustomPrivateDnsHostname(null) }) {
                        report("Reset Private DNS to Automatic.", NoticeTone.INFO)
                        loadState()
                    }
                }
            )
            adaptiveGrid(customCard, btnList, compactCols = 2, wideCols = 2, gapDp = 8, rowGapDp = 6, compactThresholdDp = 360)
            host.addView(customCard, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
                bottomMargin = px(12)
            })

            // Quick Presets
            host.addView(sectionLabel("Privacy & Ad-Blocking Presets"),
                LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(6) })
            val presets = listOf(
                "NextDNS" to "dns.nextdns.io",
                "ControlD Ads" to "p2.freedns.controld.com",
                "Quad9 Secure" to "dns.quad9.net",
                "Cloudflare" to "one.one.one.one"
            ).map { (title, endpoint) ->
                button(title) {
                    tvTask({ applyCustomPrivateDnsHostname(endpoint) }) {
                        report("Switched TV Private DNS to $endpoint.", NoticeTone.SUCCESS)
                        loadState()
                    }
                }
            }
            adaptiveGrid(host, presets, compactCols = 2, wideCols = 4, gapDp = 6, rowGapDp = 6, compactThresholdDp = 440)
            host.addView(android.view.View(this@hostsAndDohPage), LinearLayout.LayoutParams(BridgeActivity.MATCH, px(12)))

            // TV /system/etc/hosts Entries
            host.addView(sectionLabel("TV /system/etc/hosts Entries (${st.totalHostsLines} active)"),
                LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(6) })
            val hostsCard = outlinedCard(surfaceElevated, radius = 16, stroke = 1)
            if (st.hostsEntries.isEmpty()) {
                hostsCard.addView(text("No host mappings found in /system/etc/hosts.", 12, muted))
            } else {
                st.hostsEntries.forEachIndexed { idx, item ->
                    val r = row().apply {
                        setPadding(0, px(4), 0, px(4))
                        addView(text(item.ip, 12, accent, bold = true).apply {
                            typeface = monoTypeface
                            setPadding(0, 0, px(10), 0)
                        })
                        addView(text(item.domain, 12, ink).apply { typeface = monoTypeface },
                            LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f))
                    }
                    hostsCard.addView(r)
                    if (idx < st.hostsEntries.lastIndex) hostsCard.addView(rule())
                }
            }
            host.addView(hostsCard, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP))
        }
    }

    loadState()
}
