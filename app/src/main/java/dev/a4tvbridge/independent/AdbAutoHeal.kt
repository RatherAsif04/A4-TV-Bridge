package dev.a4tvbridge.independent

import android.content.Context
import android.view.Gravity
import android.widget.LinearLayout
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.net.InetSocketAddress
import java.net.Socket
import java.util.Collections

internal data class AdbAutoHealResult(
    val host: String,
    val previousPort: Int,
    val recoveredPort: Int?,
    val method: String
) {
    val recovered: Boolean get() = recoveredPort != null && recoveredPort in 1..65535
}

internal fun buildCandidateAdbPorts(currentPort: Int, rememberedPorts: Collection<Int> = emptyList()): List<Int> {
    val ordered = linkedSetOf<Int>()
    if (currentPort in 1..65535) ordered.add(currentPort)
    ordered.add(5555)
    ordered.add(5556)
    ordered.add(5557)
    ordered.add(5558)
    for (p in rememberedPorts) {
        if (p in 1..65535) ordered.add(p)
    }
    return ordered.toList()
}

internal fun Context.rememberDynamicAdbPort(host: String, port: Int) {
    if (host.isBlank() || port !in 1..65535) return
    val prefs = getSharedPreferences("bridge", Context.MODE_PRIVATE)
    val key = "adb-port-history-$host"
    val existing = prefs.getStringSet(key, emptySet()).orEmpty()
    val updated = (existing + port.toString()).take(12).toSet()
    prefs.edit().putStringSet(key, updated).apply()
}

internal fun Context.loadRememberedAdbPorts(host: String): List<Int> {
    val prefs = getSharedPreferences("bridge", Context.MODE_PRIVATE)
    return prefs.getStringSet("adb-port-history-$host", emptySet())
        .orEmpty()
        .mapNotNull { it.toIntOrNull() }
        .filter { it in 1..65535 }
}

internal suspend fun discoverDynamicAdbPortForHost(
    context: Context,
    host: String,
    failedPort: Int,
    timeoutMs: Long = 1900L
): AdbAutoHealResult = withContext(Dispatchers.IO) {
    val mdnsPorts = Collections.synchronizedSet(linkedSetOf<Int>())
    val discovery = runCatching {
        TvDiscovery(context) { _, station, addr ->
            if (addr.host == host && station != AdvertisedService.PAIR && addr.port in 1..65535) {
                mdnsPorts.add(addr.port)
            }
        }.also { it.start() }
    }.getOrNull()

    try {
        // 1. First probe standard & remembered ports in parallel while mDNS resolves
        val candidates = buildCandidateAdbPorts(failedPort, context.loadRememberedAdbPorts(host))
            .filter { it != failedPort }
        val directHit = coroutineScope {
            candidates.map { candidatePort ->
                async {
                    val ok = runCatching {
                        Socket().use { s ->
                            s.connect(InetSocketAddress(host, candidatePort), 420)
                            true
                        }
                    }.getOrDefault(false)
                    if (ok) candidatePort else null
                }
            }.awaitAll().filterNotNull().firstOrNull()
        }
        if (directHit != null) {
            context.rememberDynamicAdbPort(host, directHit)
            return@withContext AdbAutoHealResult(host, failedPort, directHit, "Direct Port Probe")
        }

        // 2. Wait briefly for mDNS (_adb-tls-connect._tcp. / _adb._tcp.) advertisement from the TV
        val stepMs = 150L
        var waited = 0L
        while (waited < timeoutMs) {
            val found = mdnsPorts.firstOrNull { it != failedPort } ?: mdnsPorts.firstOrNull()
            if (found != null) {
                context.rememberDynamicAdbPort(host, found)
                return@withContext AdbAutoHealResult(host, failedPort, found, "mDNS Wireless Debugging Discovery")
            }
            delay(stepMs)
            waited += stepMs
        }
        AdbAutoHealResult(host, failedPort, null, "None")
    } finally {
        runCatching { discovery?.close() }
    }
}

internal fun TvConnection.lockPersistentAdbPort5555(): String {
    val out = runAsRoot("""
        setprop service.adb.tcp.port 5555 2>/dev/null || true
        setprop persist.adb.tcp.port 5555 2>/dev/null || true
        settings put global adb_wifi_enabled 1 2>/dev/null || true
        settings put global adb_enabled 1 2>/dev/null || true
        P=${'$'}(getprop persist.adb.tcp.port 2>/dev/null)
        S=${'$'}(getprop service.adb.tcp.port 2>/dev/null)
        echo "persist=${'$'}P"
        echo "service=${'$'}S"
    """.trimIndent()).text
    val persist = out.lineSequence().firstOrNull { it.startsWith("persist=") }?.substringAfter('=')?.trim().orEmpty()
    val service = out.lineSequence().firstOrNull { it.startsWith("service=") }?.substringAfter('=')?.trim().orEmpty()
    return when {
        persist == "5555" -> "5555"
        service == "5555" -> "5555_session"
        else -> ""
    }
}

internal fun BridgeActivity.showAdbAutoHealSheet() {
    showSheet("Wireless ADB Auto-Heal & Port Recovery") { popup, frame ->
        val body = column()
        val tv = connection
        capabilityBanner(TvFeature.ADB_AUTO_HEAL)?.let { banner ->
            body.addView(banner, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
                bottomMargin = px(10)
            })
        }

        // 1. Active Connection Persistent Port 5555 Lock Card
        val lockCard = outlinedCard(field, radius = 18, stroke = 1)
        lockCard.addView(text("Keep Wireless ADB Alive Across Reboots", 15, bold = true))
        val subText = if (tv != null) {
            "Connected to ${tvTitle() ?: tv.model} at ${tv.address}. Lock port 5555 & wireless debugging flags so dynamic port rotation doesn't drop your connection."
        } else {
            "Not currently connected. Select a saved TV below to scan and auto-heal its dynamic Android 11–14+ Wireless Debugging port."
        }
        lockCard.addView(text(subText, 12, muted).apply { setPadding(0, px(4), 0, px(10)) })

        if (tv != null) {
            lockCard.addView(button("Lock Persistent Port 5555 on ${tvTitle() ?: tv.model}", emphasis = true) {
                tvTask({ lockPersistentAdbPort5555() }) { result ->
                    rememberDynamicAdbPort(tv.address.host, tv.address.port)
                    when (result) {
                        "5555" -> {
                            rememberDynamicAdbPort(tv.address.host, 5555)
                            report("Wireless ADB keep-alive & persistent port 5555 verified on TV.", NoticeTone.SUCCESS)
                        }
                        "5555_session" -> {
                            rememberDynamicAdbPort(tv.address.host, 5555)
                            report("Port 5555 active for this session; TV SELinux blocked persist.adb.tcp.port across reboots.", NoticeTone.INFO)
                        }
                        else -> {
                            report("Enabled ADB keep-alive flags, but stock Android TV SELinux blocks setting port 5555 without root. Use Auto-Heal below after reboots.", NoticeTone.INFO)
                        }
                    }
                }
            })
        }
        body.addView(lockCard, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
            bottomMargin = px(14)
        })

        // 2. Saved TVs Dynamic Port Auto-Heal Scanner
        body.addView(sectionLabel("Saved TVs · Dynamic Port Auto-Heal"),
            LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(6) })

        val saved = TvDirectory(this).saved()
        if (saved.isEmpty()) {
            body.addView(outlinedCard(surfaceElevated, radius = 14, stroke = 1).apply {
                addView(text("No saved TVs yet. Connect to a TV once and A4 TV Bridge will automatically heal dynamic ports on future reconnects.", 12, muted))
            })
        } else {
            saved.forEach { item ->
                val rowCard = outlinedCard(surfaceElevated, radius = 16, stroke = 1)
                val top = row().apply {
                    gravity = Gravity.CENTER_VERTICAL
                    val col = column().apply {
                        addView(text(item.model, 14, bold = true))
                        addView(text("Saved endpoint: ${item.address}", 12, muted).apply {
                            typeface = monoTypeface
                            setPadding(0, px(2), 0, 0)
                        })
                    }
                    addView(col, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f).apply { marginEnd = px(8) })
                    addView(button("Auto-Heal & Connect", emphasis = true) {
                        popup.dismiss()
                        connect(item.address)
                    }, LinearLayout.LayoutParams(BridgeActivity.WRAP, BridgeActivity.WRAP))
                }
                rowCard.addView(top)
                body.addView(rowCard, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
                    bottomMargin = px(8)
                })
            }
        }

        attachSheetBody(frame, body)
        frame.addView(button("Close") { popup.dismiss() }, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
            topMargin = px(6)
        })
    }
}
