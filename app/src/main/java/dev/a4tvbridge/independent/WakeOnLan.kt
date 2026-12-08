package dev.a4tvbridge.independent

import android.content.Context
import android.widget.LinearLayout
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress

private val MAC_REGEX = Regex("""([0-9A-Fa-f]{2}[:-]){5}[0-9A-Fa-f]{2}""")
private val BARE_MAC_REGEX = Regex("""\b([0-9A-Fa-f]{12})\b""")
private val IP_LINK_IFACE_REGEX = Regex("""^\d+:\s*([^:@\s]+)(?:@[^:\s]+)?:\s*<([^>]*)>.*?\blink/ether\s+(([0-9A-Fa-f]{2}[:-]){5}[0-9A-Fa-f]{2})""", RegexOption.IGNORE_CASE)
private val IP_ADDR_IFACE_REGEX = Regex("""^\d+:\s*([^:@\s]+)(?:@[^:\s]+)?\s+inet\b""", RegexOption.IGNORE_CASE)
private val WIFI_MAC_FIELD_REGEX = Regex("""(?:^|[,\s])(?:m?MacAddress|HardwareAddress|FactoryMac|MAC\s+address|MAC)\s*[:=]\s*(([0-9A-Fa-f]{2}[:-]){5}[0-9A-Fa-f]{2})""", RegexOption.IGNORE_CASE)
private val ETH_MAC_FIELD_REGEX = Regex("""(?:hwAddr|macAddress|MAC|HWaddr|ether)\s*[:=]?\s*(([0-9A-Fa-f]{2}[:-]){5}[0-9A-Fa-f]{2})""", RegexOption.IGNORE_CASE)

private val PLACEHOLDER_MACS = setOf(
    "00:00:00:00:00:00",
    "FF:FF:FF:FF:FF:FF",
    "02:00:00:00:00:00",
    "AA:BB:CC:DD:EE:FF",
    "11:22:33:44:55:66"
)

private val IGNORED_IFACE_PREFIXES = listOf(
    "lo", "dummy", "p2p", "sit", "ip6", "tun", "tap", "veth", "rmnet",
    "ap", "swlan", "br", "docker", "bond", "gre", "wlan_p2p", "wigig"
)

private fun isIgnoredInterface(name: String): Boolean {
    val lower = name.lowercase()
    return IGNORED_IFACE_PREFIXES.any { prefix ->
        lower == prefix || lower.startsWith(prefix)
    }
}

private fun isEthernetInterface(name: String): Boolean {
    val lower = name.lowercase()
    return !isIgnoredInterface(lower) && (lower.startsWith("eth") || lower.startsWith("en"))
}

private fun isWifiInterface(name: String): Boolean {
    val lower = name.lowercase()
    return !isIgnoredInterface(lower) && (lower.startsWith("wlan") || lower.startsWith("mlan") || lower.startsWith("wl"))
}

internal fun normalizeMacAddress(input: String?): String? {
    if (input.isNullOrBlank()) return null
    val match = MAC_REGEX.find(input.trim())?.value ?: return null
    val normalized = match.replace('-', ':').uppercase()
    if (normalized in PLACEHOLDER_MACS) return null
    val firstOctet = normalized.substring(0, 2).toIntOrNull(16) ?: return null
    if ((firstOctet and 0x01) != 0) return null
    return normalized
}

private fun normalizeCompactOrColonMac(input: String?): String? {
    normalizeMacAddress(input)?.let { return it }
    if (input.isNullOrBlank()) return null
    val bare = BARE_MAC_REGEX.find(input.trim())?.groupValues?.getOrNull(1) ?: return null
    val formatted = bare.chunked(2).joinToString(":")
    return normalizeMacAddress(formatted)
}

internal fun parseTvMacAddress(raw: String): String? {
    var activeIface: String? = null
    val ifaceMacs = linkedMapOf<String, String>()
    val upIfaces = mutableSetOf<String>()

    var ethernetCandidate: String? = null
    var wifiCandidate: String? = null
    var propCandidate: String? = null
    var currentSection = ""

    for (line in raw.lineSequence()) {
        val trimmed = line.trim()
        if (trimmed.isEmpty()) continue
        when {
            trimmed.startsWith("__active") -> { currentSection = "active"; continue }
            trimmed.startsWith("__iplink") -> { currentSection = "iplink"; continue }
            trimmed.startsWith("__eth") -> { currentSection = "eth"; continue }
            trimmed.startsWith("__wlan") -> { currentSection = "wlan"; continue }
            trimmed.startsWith("__cmdwifi") -> { currentSection = "cmdwifi"; continue }
            trimmed.startsWith("__dumpsys_wifi") -> { currentSection = "dumpsys_wifi"; continue }
            trimmed.startsWith("__dumpsys_eth") -> { currentSection = "dumpsys_eth"; continue }
            trimmed.startsWith("__ifconfig_eth") -> { currentSection = "ifconfig_eth"; continue }
            trimmed.startsWith("__ifconfig_wlan") -> { currentSection = "ifconfig_wlan"; continue }
            trimmed.startsWith("__props") -> { currentSection = "props"; continue }
            trimmed.startsWith("__ip") -> { currentSection = "ip"; continue }
        }

        when (currentSection) {
            "active" -> {
                if (activeIface == null) {
                    val iface = IP_ADDR_IFACE_REGEX.find(trimmed)?.groupValues?.getOrNull(1)
                    if (iface != null && !isIgnoredInterface(iface)) {
                        activeIface = iface
                    }
                }
            }
            "iplink" -> {
                val m = IP_LINK_IFACE_REGEX.find(trimmed) ?: continue
                val iface = m.groupValues[1]
                val flags = m.groupValues[2]
                val mac = normalizeMacAddress(m.groupValues[3]) ?: continue
                if (isIgnoredInterface(iface)) continue
                ifaceMacs.putIfAbsent(iface, mac)
                val isUp = flags.contains("LOWER_UP", ignoreCase = true) ||
                    (flags.contains("UP", ignoreCase = true) && !flags.contains("NO-CARRIER", ignoreCase = true))
                if (isUp) upIfaces.add(iface)
                if (isEthernetInterface(iface) && ethernetCandidate == null) {
                    ethernetCandidate = mac
                } else if (isWifiInterface(iface) && wifiCandidate == null) {
                    wifiCandidate = mac
                }
            }
            "eth", "ifconfig_eth" -> {
                val mac = ETH_MAC_FIELD_REGEX.find(trimmed)?.groupValues?.getOrNull(1)?.let(::normalizeMacAddress)
                    ?: normalizeMacAddress(trimmed)
                if (mac != null && ethernetCandidate == null) ethernetCandidate = mac
            }
            "wlan", "ifconfig_wlan" -> {
                val mac = ETH_MAC_FIELD_REGEX.find(trimmed)?.groupValues?.getOrNull(1)?.let(::normalizeMacAddress)
                    ?: normalizeMacAddress(trimmed)
                if (mac != null && wifiCandidate == null) wifiCandidate = mac
            }
            "cmdwifi", "dumpsys_wifi" -> {
                // Explicitly match TV's own MAC fields and ignore router BSSID
                val matched = WIFI_MAC_FIELD_REGEX.find(trimmed)?.groupValues?.getOrNull(1)
                val mac = normalizeMacAddress(matched)
                if (mac != null && wifiCandidate == null) wifiCandidate = mac
            }
            "dumpsys_eth" -> {
                val matched = ETH_MAC_FIELD_REGEX.find(trimmed)?.groupValues?.getOrNull(1)
                val mac = normalizeMacAddress(matched)
                if (mac != null && ethernetCandidate == null) ethernetCandidate = mac
            }
            "props" -> {
                val mac = normalizeCompactOrColonMac(trimmed)
                if (mac != null && propCandidate == null) propCandidate = mac
            }
            else -> {
                // Legacy fallback (__ip or plain MAC output)
                val mac = normalizeMacAddress(trimmed) ?: continue
                if (line.contains("link/ether", ignoreCase = true) || currentSection.isEmpty()) {
                    if (wifiCandidate == null) wifiCandidate = mac
                }
            }
        }
    }

    // 1. If we know the exact active interface carrying the TV's connected IP, prefer its MAC
    if (activeIface != null) {
        ifaceMacs[activeIface]?.let { return it }
        if (isWifiInterface(activeIface) && wifiCandidate != null) return wifiCandidate
        if (isEthernetInterface(activeIface) && ethernetCandidate != null) return ethernetCandidate
    }

    // 2. Prefer an active UP physical interface (Ethernet first, then Wi-Fi)
    upIfaces.firstOrNull(::isEthernetInterface)?.let { ifaceMacs[it] }?.let { return it }
    upIfaces.firstOrNull(::isWifiInterface)?.let { ifaceMacs[it] }?.let { return it }

    // 3. Fallback to any valid Ethernet, then Wi-Fi, then vendor boot property MAC
    return ethernetCandidate ?: wifiCandidate ?: propCandidate
}

internal fun buildWakeOnLanPacket(mac: String): ByteArray {
    val clean = normalizeMacAddress(mac) ?: throw IllegalArgumentException("Invalid MAC address.")
    val macBytes = clean.split(':').map { it.toInt(16).toByte() }.toByteArray()
    val packet = ByteArray(6 + 16 * 6)
    for (i in 0 until 6) packet[i] = 0xFF.toByte()
    for (rep in 0 until 16) {
        System.arraycopy(macBytes, 0, packet, 6 + rep * 6, 6)
    }
    return packet
}

internal fun computeDirectedBroadcastAddress(hostIp: String?, prefixLength: Int = 24): String? {
    if (hostIp.isNullOrBlank()) return null
    val addr = runCatching { InetAddress.getByName(hostIp.trim()) }.getOrNull() as? Inet4Address ?: return null
    val bytes = addr.address
    val safePrefix = prefixLength.coerceIn(8, 30)
    val ipInt = ((bytes[0].toInt() and 0xFF) shl 24) or
        ((bytes[1].toInt() and 0xFF) shl 16) or
        ((bytes[2].toInt() and 0xFF) shl 8) or
        (bytes[3].toInt() and 0xFF)
    val mask = if (safePrefix == 0) 0 else (-1 shl (32 - safePrefix))
    val bcast = ipInt or mask.inv()
    return "${(bcast ushr 24) and 0xFF}.${(bcast ushr 16) and 0xFF}.${(bcast ushr 8) and 0xFF}.${bcast and 0xFF}"
}

internal fun sendWakeOnLan(context: Context, mac: String, hostIp: String? = null) {
    val payload = buildWakeOnLanPacket(mac)
    val targets = linkedSetOf("255.255.255.255")
    val localLink = runCatching { context.tvLocalLink() }.getOrNull()
    computeDirectedBroadcastAddress(hostIp, localLink?.prefix ?: 24)?.let(targets::add)
    localLink?.let { link ->
        computeDirectedBroadcastAddress(link.address.hostAddress, link.prefix)?.let(targets::add)
    }

    val ports = intArrayOf(9, 7)
    DatagramSocket().use { socket ->
        socket.broadcast = true
        for (target in targets) {
            val inet = runCatching { InetAddress.getByName(target) }.getOrNull() ?: continue
            for (port in ports) {
                repeat(2) {
                    runCatching {
                        socket.send(DatagramPacket(payload, payload.size, inet, port))
                    }
                }
            }
        }
    }
}

internal fun BridgeActivity.showWakeMacSheet(saved: SavedTv, sendAfterSave: Boolean = true) {
    val directory = TvDirectory(this)
    val existingMac = directory.macFor(saved.address)
    val activeTv = connection?.takeIf { it.address == saved.address || it.address.host == saved.address.host }

    showSheet("TV MAC for Wake-on-LAN") { popup, frame ->
        val body = column()
        body.addView(text(
            "Enter your TV's real Wi-Fi or Ethernet MAC address (found on TV under Settings → About / Network → Status).",
            13,
            muted
        ).apply {
            setLineSpacing(px(2).toFloat(), 1f)
            setPadding(0, 0, 0, px(12))
        })

        val macInput = input("e.g. D4:3B:04:12:34:56").apply {
            setSingleLine()
            typeface = monoTypeface
            if (existingMac != null) {
                setText(existingMac)
                setSelection(text.length)
            }
            background = inputBackground(surfaceElevated, 14)
            setPadding(px(14), px(13), px(14), px(13))
        }
        body.addView(macInput, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
            bottomMargin = px(10)
        })

        if (activeTv != null) {
            body.addView(button("Detect MAC from Connected TV") {
                backgroundTask({ activeTv.readMacAddress() }) { detected ->
                    if (detected != null) {
                        macInput.setText(detected)
                        macInput.setSelection(detected.length)
                        directory.saveMac(saved.address, detected)
                        TvRemoteWidgetProvider.refreshAll(this@showWakeMacSheet)
                        report("Detected TV MAC: $detected", NoticeTone.SUCCESS)
                    } else {
                        report("Your TV hides its MAC from ADB. Check TV Settings → About → Status and enter it above.", NoticeTone.INFO)
                    }
                }
            }, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
                bottomMargin = px(10)
            })
        }

        if (existingMac != null) {
            body.addView(button("Clear Saved MAC") {
                directory.clearMac(saved.address)
                TvRemoteWidgetProvider.refreshAll(this@showWakeMacSheet)
                popup.dismiss()
                report("Cleared saved MAC for ${saved.model}.", NoticeTone.INFO)
                refresh()
            }, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
                bottomMargin = px(8)
            })
        }

        attachSheetBody(frame, body)

        val btnRow = row()
        btnRow.addView(button(getString(R.string.action_cancel)) { popup.dismiss() },
            LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f))
        btnRow.addView(button(if (sendAfterSave) "Save & Wake" else "Save MAC", emphasis = true) {
            val entered = macInput.text.toString().trim()
            val normalized = normalizeMacAddress(entered)
            if (normalized == null) {
                report("Enter your TV's real MAC address (6 hex pairs like D4:3B:04:12:34:56).", NoticeTone.ERROR)
                return@button
            }
            directory.saveMac(saved.address, normalized)
            TvRemoteWidgetProvider.refreshAll(this@showWakeMacSheet)
            popup.dismiss()
            if (sendAfterSave) {
                backgroundTask({ sendWakeOnLan(this@showWakeMacSheet, normalized, saved.address.host) }) {
                    report("Wake-on-LAN sent to ${saved.model} ($normalized). Wait a moment, then tap Connect.", NoticeTone.SUCCESS)
                    refresh()
                }
            } else {
                report("Saved TV MAC $normalized for ${saved.model}.", NoticeTone.SUCCESS)
                refresh()
            }
        }, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1.3f).apply { marginStart = px(10) })
        frame.addView(btnRow, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { topMargin = px(4) })
    }
}

internal fun BridgeActivity.wakeSavedTv(saved: SavedTv) {
    val directory = TvDirectory(this)
    val mac = directory.macFor(saved.address)
    if (mac == null) {
        showWakeMacSheet(saved, sendAfterSave = true)
        return
    }
    backgroundTask({ sendWakeOnLan(this@wakeSavedTv, mac, saved.address.host) }) {
        report("Wake-on-LAN sent to ${saved.model} ($mac). Long-press Wake to edit MAC.", NoticeTone.SUCCESS)
    }
}
