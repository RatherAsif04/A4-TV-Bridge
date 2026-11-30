package dev.a4tvbridge.independent

import android.content.Context
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress

private val MAC_REGEX = Regex("""([0-9A-Fa-f]{2}[:-]){5}[0-9A-Fa-f]{2}""")

internal fun normalizeMacAddress(input: String?): String? {
    if (input.isNullOrBlank()) return null
    val match = MAC_REGEX.find(input.trim())?.value ?: return null
    val normalized = match.replace('-', ':').uppercase()
    if (normalized == "00:00:00:00:00:00" || normalized == "FF:FF:FF:FF:FF:FF" || normalized == "02:00:00:00:00:00") {
        return null
    }
    return normalized
}

internal fun parseTvMacAddress(raw: String): String? {
    var ethernetCandidate: String? = null
    var wifiCandidate: String? = null
    var currentSection = ""

    for (line in raw.lineSequence()) {
        val trimmed = line.trim()
        if (trimmed.isEmpty()) continue
        if (trimmed.startsWith("__eth")) {
            currentSection = "eth"
            continue
        }
        if (trimmed.startsWith("__wlan")) {
            currentSection = "wlan"
            continue
        }
        if (trimmed.startsWith("__ip")) {
            currentSection = "ip"
            continue
        }
        val mac = normalizeMacAddress(trimmed) ?: continue
        when (currentSection) {
            "eth" -> if (ethernetCandidate == null) ethernetCandidate = mac
            "wlan" -> if (wifiCandidate == null) wifiCandidate = mac
            else -> {
                if (line.contains("link/ether", ignoreCase = true) || currentSection.isEmpty()) {
                    if (wifiCandidate == null) wifiCandidate = mac
                }
            }
        }
    }
    return ethernetCandidate ?: wifiCandidate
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

internal fun BridgeActivity.wakeSavedTv(saved: SavedTv) {
    val directory = TvDirectory(this)
    val mac = directory.macFor(saved.address)
    if (mac == null) {
        ask("Enter TV MAC address for Wake-on-LAN", "AA:BB:CC:DD:EE:FF") { entered ->
            val normalized = normalizeMacAddress(entered)
            if (normalized == null) {
                report("Enter a valid MAC address like AA:BB:CC:DD:EE:FF.", NoticeTone.ERROR)
                return@ask
            }
            directory.saveMac(saved.address, normalized)
            backgroundTask({ sendWakeOnLan(this@wakeSavedTv, normalized, saved.address.host) }) {
                report("Wake-on-LAN sent to ${saved.model} ($normalized). Wait a moment, then tap Connect.", NoticeTone.SUCCESS)
                refresh()
            }
        }
        return
    }
    backgroundTask({ sendWakeOnLan(this@wakeSavedTv, mac, saved.address.host) }) {
        report("Wake-on-LAN magic packet sent to ${saved.model} ($mac).", NoticeTone.SUCCESS)
    }
}
