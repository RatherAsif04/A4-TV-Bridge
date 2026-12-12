package dev.a4tvbridge.independent

import android.graphics.Color
import android.text.InputType
import android.view.Gravity
import android.widget.LinearLayout

internal data class TvSavedWifiNetwork(
    val networkId: Int,
    val ssid: String,
    val security: String,
    val active: Boolean = false
)

internal data class TvWifiScanResult(
    val ssid: String,
    val bssid: String,
    val rssiDbm: Int,
    val frequencyMhz: Int,
    val security: String
) {
    val bandLabel: String get() = when {
        frequencyMhz >= 5900 -> "6 GHz"
        frequencyMhz >= 4900 -> "5 GHz"
        frequencyMhz > 0 -> "2.4 GHz"
        else -> ""
    }
}

internal data class TvWifiManagerState(
    val wifiEnabled: Boolean,
    val currentSsid: String?,
    val linkSpeedMbps: Int?,
    val frequencyMhz: Int?,
    val rssiDbm: Int?,
    val savedNetworks: List<TvSavedWifiNetwork>,
    val scanResults: List<TvWifiScanResult>
)

internal fun parseTvWifiManagerState(raw: String, summary: WifiSnapshot?): TvWifiManagerState {
    val sections = mutableMapOf<String, MutableList<String>>()
    var cur = ""
    for (line in raw.lineSequence()) {
        val t = line.trim()
        if (t in setOf("__wifi_on", "__ssid", "__saved", "__scan")) cur = t
        else if (cur.isNotEmpty() && t.isNotEmpty()) sections.getOrPut(cur) { mutableListOf() }.add(t)
    }

    val wifiOn = sections["__wifi_on"].orEmpty().firstOrNull()?.trim() != "0"
    val ssidDump = sections["__ssid"].orEmpty().joinToString("\n")
    val currentSsid = Regex("""SSID:\s*"?([^",\n<]+)"?""").find(ssidDump)?.groupValues?.get(1)
        ?.trim()?.takeUnless { it.isBlank() || it.equals("<unknown ssid>", true) || it.equals("0x", true) }

    val saved = mutableListOf<TvSavedWifiNetwork>()
    val seenSsid = hashSetOf<String>()
    for (line in sections["__saved"].orEmpty()) {
        if (line.startsWith("Network Id", ignoreCase = true) || line.startsWith("No networks", ignoreCase = true)) continue
        val m = Regex("""^(\d+)\s+(.+?)\s{2,}(.+)$""").find(line)
            ?: Regex("""^(\d+)\s+(\S+)\s+(\S.*)$""").find(line)
        if (m != null) {
            val id = m.groupValues[1].toIntOrNull() ?: continue
            val name = m.groupValues[2].trim().trim('"')
            val sec = m.groupValues[3].trim()
            if (name.isNotBlank() && seenSsid.add(name.lowercase())) {
                saved += TvSavedWifiNetwork(id, name, sec, active = currentSsid != null && name.equals(currentSsid, true))
            }
        } else {
            val cfgMatch = Regex("""ID:\s*(\d+)\s+SSID:\s*"([^"]+)"""").find(line)
            if (cfgMatch != null) {
                val id = cfgMatch.groupValues[1].toIntOrNull() ?: continue
                val name = cfgMatch.groupValues[2].trim()
                if (name.isNotBlank() && seenSsid.add(name.lowercase())) {
                    saved += TvSavedWifiNetwork(id, name, "Saved", active = currentSsid != null && name.equals(currentSsid, true))
                }
            }
        }
    }

    val scans = mutableListOf<TvWifiScanResult>()
    val seenScan = hashSetOf<String>()
    for (line in sections["__scan"].orEmpty()) {
        if (line.startsWith("BSSID", ignoreCase = true)) continue
        val parts = line.split(Regex("""\s{2,}|\t+""")).map { it.trim() }.filter { it.isNotEmpty() }
        if (parts.size >= 4 && parts[0].count { it == ':' } == 5) {
            val bssid = parts[0]
            val freq = parts[1].toIntOrNull() ?: 0
            val rssi = parts[2].toIntOrNull() ?: -80
            val flags = parts.getOrNull(3).orEmpty()
            val ssid = parts.getOrNull(4)?.trim('"').orEmpty()
            if (ssid.isNotBlank() && seenScan.add("${ssid.lowercase()}_${freq / 1000}")) {
                val sec = when {
                    "WPA3" in flags || "SAE" in flags -> "WPA3"
                    "WPA2" in flags || "WPA" in flags -> "WPA2"
                    "WEP" in flags -> "WEP"
                    else -> "Open"
                }
                scans += TvWifiScanResult(ssid, bssid, rssi, freq, sec)
            }
        }
    }

    return TvWifiManagerState(
        wifiEnabled = wifiOn,
        currentSsid = currentSsid,
        linkSpeedMbps = summary?.linkSpeedMbps,
        frequencyMhz = summary?.frequencyMhz,
        rssiDbm = summary?.rssiDbm,
        savedNetworks = saved.sortedByDescending { it.active },
        scanResults = scans.sortedByDescending { it.rssiDbm }.take(15)
    )
}

internal fun BridgeActivity.wifiManagerPage() {
    val tv = connection ?: return
    val owner = content
    pageHeader(
        "TV Wi-Fi Network Manager",
        "Switch saved 2.4/5 GHz Wi-Fi networks, forget stale profiles, or join a new Wi-Fi / hotspot right from your phone"
    )
    capabilityBanner(TvFeature.WIFI_MANAGER)?.let { banner ->
        content.addView(banner, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(12) })
    }

    val host = column()
    content.addView(host)

    fun showJoinWifiSheet(prefillSsid: String = "", prefillSec: String = "wpa2") {
        showSheet("Connect TV to Wi-Fi", icon = Mark.WIFI) { popup, frame ->
            val body = column()
            body.addView(text("NETWORK NAME (SSID)", 10, dim, bold = true).apply {
                letterSpacing = 0.08f
                setPadding(px(2), 0, 0, px(5))
            })
            val ssidInput = input("e.g. Home_5G or Phone Hotspot").apply {
                setSingleLine()
                setText(prefillSsid)
                setSelection(text.length)
                setPadding(px(14), px(12), px(14), px(12))
            }
            body.addView(ssidInput, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(12) })

            var secType = prefillSec
            body.addView(text("SECURITY", 10, dim, bold = true).apply {
                letterSpacing = 0.08f
                setPadding(px(2), 0, 0, px(6))
            })
            val secRow = row()
            val secOptions = listOf("WPA2" to "wpa2", "WPA3" to "wpa3", "Open" to "open")
            val secViews = mutableListOf<android.widget.TextView>()
            fun syncSec() {
                secOptions.forEachIndexed { idx, (_, key) ->
                    val active = secType == key
                    secViews[idx].setTextColor(if (active) Color.WHITE else ink)
                    secViews[idx].background = interactiveBackground(
                        if (active) card(accentStrong, 10, false) else card(surfaceElevated, 10, outlined = true),
                        radius = 10
                    )
                }
            }
            secOptions.forEachIndexed { idx, (label, key) ->
                val chip = text(label, 12, ink, bold = true).apply {
                    gravity = Gravity.CENTER
                    minHeight = px(44)
                    minimumHeight = px(44)
                    setPadding(px(8), px(8), px(8), px(8))
                    isClickable = true
                    isFocusable = true
                    setOnClickListener { secType = key; syncSec() }
                }
                secViews += chip
                secRow.addView(chip, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f).apply {
                    if (idx > 0) marginStart = px(6)
                })
            }
            syncSec()
            body.addView(secRow, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(12) })

            body.addView(text("PASSWORD", 10, dim, bold = true).apply {
                letterSpacing = 0.08f
                setPadding(px(2), 0, 0, px(5))
            })
            val passInput = input("Leave blank for Open networks").apply {
                setSingleLine()
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
                setPadding(px(14), px(12), px(14), px(12))
            }
            body.addView(passInput, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(10) })
            body.addView(text("On Android TV 11+ this connects directly. On Android TV 9/10 it opens TV Wi-Fi Settings and copies the password for quick paste.", 11, muted))
            attachSheetBody(frame, body)

            val footer = column()
            val cancelBtn = button("Cancel") { popup.dismiss() }
            val connectBtn = button("Connect TV", emphasis = true) {
                val ssid = ssidInput.text.toString().trim()
                val pass = passInput.text.toString()
                if (ssid.isBlank()) {
                    ssidInput.error = "Enter a Wi-Fi SSID."
                    return@button
                }
                if (secType != "open" && pass.length < 8) {
                    passInput.error = "WPA2/WPA3 passwords need at least 8 characters."
                    return@button
                }
                popup.dismiss()
                tvTask({
                    connectTvWifiNetwork(ssid, secType, pass)
                }) { direct ->
                    if (direct) {
                        report("Connecting TV to \"$ssid\". If TV IP changes, reconnect via Saved TVs.", NoticeTone.SUCCESS)
                    } else {
                        report("Opened TV Wi-Fi Settings for \"$ssid\" (password copied to TV clipboard).", NoticeTone.INFO)
                    }
                }
            }
            adaptiveGrid(footer, listOf(cancelBtn, connectBtn), compactCols = 1, wideCols = 2, gapDp = 10, rowGapDp = 8, compactThresholdDp = 340)
            frame.addView(footer, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { topMargin = px(8) })
        }
    }

    fun loadWifi() {
        host.removeAllViews()
        host.addView(text("Reading TV Wi-Fi configuration…", 13, muted).apply {
            background = card(field, 16, outlined = true)
            setPadding(px(14), px(14), px(14), px(14))
        })
        tvTask({ readTvWifiManagerState() }) { state ->
            if (content !== owner) return@tvTask
            host.removeAllViews()

            // Active Connection Card
            val activeCard = outlinedCard(field, radius = 18, stroke = 1)
            val top = row()
            val copy = column().apply {
                addView(text(state.currentSsid ?: if (state.wifiEnabled) "Connected via LAN / Wi-Fi" else "Wi-Fi Disabled", 18, bold = true))
                val meta = buildList {
                    state.frequencyMhz?.let { add(if (it >= 4900) "5 GHz (${it}MHz)" else "2.4 GHz (${it}MHz)") }
                    state.linkSpeedMbps?.let { add("$it Mbps") }
                    state.rssiDbm?.let { add("$it dBm") }
                }.joinToString(" · ").ifBlank { "${tv.address.host} · Active ADB link" }
                addView(text(meta, 12, muted).apply {
                    typeface = monoTypeface
                    setPadding(0, px(4), 0, 0)
                })
            }
            top.addView(copy, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f).apply { marginEnd = px(8) })
            top.addView(text(if (state.wifiEnabled) "ON" else "OFF", 11, if (state.wifiEnabled) green else orange, bold = true).apply {
                background = card(if (state.wifiEnabled) greenBg else warningBg, 10, false).apply {
                    setStroke(px(1), if (state.wifiEnabled) greenStroke else orange)
                }
                setPadding(px(10), px(5), px(10), px(5))
            })
            activeCard.addView(top)

            val btnRow = column()
            val joinBtn = button("Join Wi-Fi / Hotspot", emphasis = true) { showJoinWifiSheet() }
            val scanBtn = button("Scan") {
                tvTask({ scanTvWifiNetworks() }) {
                    report("Wi-Fi scan completed.", NoticeTone.SUCCESS)
                    loadWifi()
                }
            }
            adaptiveGrid(btnRow, listOf(joinBtn, scanBtn), compactCols = 1, wideCols = 2, gapDp = 8, rowGapDp = 8, compactThresholdDp = 360)
            activeCard.addView(btnRow, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { topMargin = px(12) })
            host.addView(activeCard, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(14) })

            // Saved Networks
            host.addView(sectionLabel("Saved TV Wi-Fi networks (${state.savedNetworks.size})"),
                LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(6) })
            if (state.savedNetworks.isEmpty()) {
                host.addView(text("No saved Wi-Fi list exposed by this firmware. Use \"Join Wi-Fi / Hotspot\" above or open TV Wi-Fi Settings below.", 13, muted).apply {
                    background = card(field, 16, outlined = true)
                    setPadding(px(14), px(12), px(14), px(12))
                }, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(12) })
            } else {
                state.savedNetworks.forEach { net ->
                    val netRow = row().apply {
                        background = card(if (net.active) greenBg else field, 16, outlined = false).apply {
                            setStroke(px(1), if (net.active) greenStroke else edge)
                        }
                        minimumHeight = px(58)
                        setPadding(px(12), px(10), px(12), px(10))
                    }
                    val col = column().apply {
                        addView(text(net.ssid, 14, bold = true))
                        addView(text(if (net.active) "Connected · ${net.security}" else "ID #${net.networkId} · ${net.security}", 11, if (net.active) successInk else muted).apply {
                            setPadding(0, px(2), 0, 0)
                        })
                    }
                    netRow.addView(col, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f).apply { marginEnd = px(8) })
                    if (!net.active) {
                        netRow.addView(text("Forget", 11, dangerInk, bold = true).apply {
                            background = interactiveBackground(card(dangerBg, 10, false).apply { setStroke(px(1), rose) }, radius = 10)
                            minHeight = px(44)
                            minimumHeight = px(44)
                            gravity = Gravity.CENTER
                            setPadding(px(12), px(6), px(12), px(6))
                            isClickable = true
                            isFocusable = true
                            setOnClickListener {
                                confirm("Forget \"${net.ssid}\"?", "Removes this saved Wi-Fi network from your TV.") {
                                    tvTask({ forgetTvWifiNetwork(net.networkId) }) {
                                        report("Forgot Wi-Fi network \"${net.ssid}\".", NoticeTone.SUCCESS)
                                        loadWifi()
                                    }
                                }
                            }
                        })
                    }
                    host.addView(netRow, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(8) })
                }
            }

            // Nearby Scan Results
            if (state.scanResults.isNotEmpty()) {
                host.addView(sectionLabel("Nearby Wi-Fi networks"),
                    LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { topMargin = px(6); bottomMargin = px(6) })
                state.scanResults.forEach { scan ->
                    val r = row().apply {
                        background = interactiveBackground(card(field, 15, outlined = true), radius = 15)
                        minimumHeight = px(54)
                        setPadding(px(12), px(9), px(12), px(9))
                        isClickable = true
                        isFocusable = true
                        setOnClickListener {
                            val sec = when (scan.security) {
                                "WPA3" -> "wpa3"
                                "Open" -> "open"
                                else -> "wpa2"
                            }
                            showJoinWifiSheet(scan.ssid, sec)
                        }
                    }
                    val col = column().apply {
                        addView(text(scan.ssid, 14, bold = true))
                        addView(text("${scan.bandLabel} · ${scan.rssiDbm} dBm · ${scan.security}", 11, muted).apply {
                            typeface = monoTypeface
                            setPadding(0, px(2), 0, 0)
                        })
                    }
                    r.addView(col, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f))
                    r.addView(text("Join ›", 12, accent, bold = true))
                    host.addView(r, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(7) })
                }
            }

            host.addView(button("Open TV Wi-Fi Settings on Screen") {
                tvTask({ openTvWifiSettings() }) { report("Opened Wi-Fi settings on TV.", NoticeTone.INFO) }
            }, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { topMargin = px(8) })
        }
    }

    loadWifi()
}
