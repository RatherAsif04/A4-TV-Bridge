package dev.a4tvbridge.independent

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import android.os.Handler
import android.os.Looper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import org.json.JSONObject
import java.io.File
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.util.concurrent.CancellationException

internal data class SavedTv(val address: TvAddress, val model: String, val mac: String? = null)

internal class TvDirectory(private val context: Context) {
    private val preferences get() = context.getSharedPreferences("bridge", Context.MODE_PRIVATE)

    private fun previous() = File(context.filesDir, "tvs").listFiles().orEmpty().mapNotNull { device ->
        val profile = File(device, "tv.json")
        if (!profile.isFile || profile.length() !in 1..65_536) return@mapNotNull null
        runCatching {
            val record = JSONObject(profile.readText())
            val address = TvAddress.parse(record.optString("host")) ?: return@runCatching null
            SavedTv(
                address,
                record.optString("title").ifBlank { record.optString("model", "Android TV") },
                macFor(address)
            )
        }.getOrNull()
    }

    fun macFor(address: TvAddress): String? =
        normalizeMacAddress(
            preferences.getString("tv-mac-$address", null)
                ?: preferences.getString("tv-mac-host-${address.host}", null)
        )

    fun saveMac(address: TvAddress, mac: String) {
        val clean = normalizeMacAddress(mac) ?: return
        preferences.edit()
            .putString("tv-mac-$address", clean)
            .putString("tv-mac-host-${address.host}", clean)
            .apply()
    }

    fun clearMac(address: TvAddress) {
        preferences.edit()
            .remove("tv-mac-$address")
            .remove("tv-mac-host-${address.host}")
            .apply()
    }

    fun customNameFor(address: TvAddress): String? =
        preferences.getString("tv-custom-name-$address", null)?.trim()?.takeIf { it.isNotEmpty() }
            ?: preferences.getString("tv-custom-name-host-${address.host}", null)?.trim()?.takeIf { it.isNotEmpty() }

    fun displayNameFor(address: TvAddress, fallbackModel: String): String =
        customNameFor(address)
            ?: preferences.getString("tv-model-$address", null)?.trim()?.takeIf { it.isNotEmpty() }
            ?: fallbackModel

    fun setCustomName(address: TvAddress, name: String) {
        val clean = name.trim().take(48)
        if (clean.isEmpty()) return
        preferences.edit()
            .putString("tv-custom-name-$address", clean)
            .putString("tv-custom-name-host-${address.host}", clean)
            .putString("tv-model-$address", clean)
            .apply()
    }

    fun clearCustomName(address: TvAddress, fallbackModel: String? = null) {
        val editor = preferences.edit()
            .remove("tv-custom-name-$address")
            .remove("tv-custom-name-host-${address.host}")
        if (!fallbackModel.isNullOrBlank()) {
            editor.putString("tv-model-$address", fallbackModel)
        } else {
            editor.remove("tv-model-$address")
        }
        editor.apply()
    }

    fun saved(): List<SavedTv> {
        val newer = preferences.getStringSet("tv-addresses", emptySet()).orEmpty().mapNotNull { text ->
            TvAddress.parse(text)?.let { addr ->
                SavedTv(addr, displayNameFor(addr, "Android TV"), macFor(addr))
            }
        }
        return (newer + previous()).distinctBy(SavedTv::address).sortedBy(SavedTv::model)
    }

    fun remember(tv: TvConnection) {
        val address = tv.address.toString()
        val addresses = preferences.getStringSet("tv-addresses", emptySet()).orEmpty() + address
        val title = customNameFor(tv.address)
            ?: previous().firstOrNull { it.address.host == tv.address.host }?.model
            ?: tv.model
        preferences.edit().putStringSet("tv-addresses", addresses)
            .putString("tv-model-$address", title).putString("host", tv.address.host)
            .putString("port", tv.address.port.toString()).apply()
    }

    fun forget(address: TvAddress) {
        val targetKey = address.toString()
        val remaining = preferences.getStringSet("tv-addresses", emptySet()).orEmpty()
            .filterTo(mutableSetOf()) { raw -> raw != targetKey && TvAddress.parse(raw) != address }
        val sameHostStillSaved = remaining.any { TvAddress.parse(it)?.host == address.host }

        val editor = preferences.edit()
            .putStringSet("tv-addresses", remaining)
            .remove("tv-model-$targetKey")
            .remove("tv-custom-name-$targetKey")
            .remove("tv-mac-$targetKey")
        if (!sameHostStillSaved) {
            editor.remove("tv-mac-host-${address.host}")
            editor.remove("tv-custom-name-host-${address.host}")
        }
        val storedHost = preferences.getString("host", null)
        val storedPort = preferences.getString("port", null)?.toIntOrNull()
        if (storedHost == address.host && (storedPort == null || storedPort == address.port)) {
            val fallback = remaining.firstOrNull()?.let(TvAddress::parse)
            if (fallback != null) {
                editor.putString("host", fallback.host).putString("port", fallback.port.toString())
            } else {
                editor.remove("host").remove("port")
            }
        }
        editor.apply()

        // Also remove any legacy per-TV profile directory matching this address
        File(context.filesDir, "tvs").listFiles().orEmpty().forEach { deviceDir ->
            val profile = File(deviceDir, "tv.json")
            if (!profile.isFile || profile.length() !in 1..65_536) return@forEach
            val parsed = runCatching {
                TvAddress.parse(JSONObject(profile.readText()).optString("host"))
            }.getOrNull()
            if (parsed == address) {
                runCatching { deviceDir.deleteRecursively() }
            }
        }
    }
}

internal enum class AdvertisedService(val protocol: String) {
    LEGACY("_adb._tcp."), CONNECT("_adb-tls-connect._tcp."), PAIR("_adb-tls-pairing._tcp.")
}

internal class TvDiscovery(context: Context, private val result: (String, AdvertisedService, TvAddress) -> Unit) : AutoCloseable {
    private val manager = context.getSystemService(NsdManager::class.java)
    private val multicast = runCatching {
        context.applicationContext.getSystemService(WifiManager::class.java)?.createMulticastLock("a4-bridge-discovery")
    }.getOrNull()
    private val main = Handler(Looper.getMainLooper())
    private val registry = mutableListOf<NsdManager.DiscoveryListener>()
    private val resolvingQueue = ArrayDeque<Pair<AdvertisedService, NsdServiceInfo>>()
    private var resolving = false
    private var stopped = false

    fun start() {
        runCatching { multicast?.acquire() }
        for (station in AdvertisedService.entries) {
            val listener = object : NsdManager.DiscoveryListener {
                override fun onDiscoveryStarted(serviceType: String) = Unit
                override fun onDiscoveryStopped(serviceType: String) = Unit
                override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) = Unit
                override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) = Unit
                override fun onServiceLost(info: NsdServiceInfo) = Unit
                override fun onServiceFound(info: NsdServiceInfo) {
                    main.post {
                        if (!stopped) {
                            resolvingQueue.addLast(station to info)
                            advance()
                        }
                    }
                }
            }
            runCatching { manager.discoverServices(station.protocol, NsdManager.PROTOCOL_DNS_SD, listener) }
                .onSuccess { registry.add(listener) }
        }
    }

    private fun advance() {
        if (stopped || resolving || resolvingQueue.isEmpty()) return
        val (station, candidate) = resolvingQueue.removeFirst()
        resolving = true
        val request = object : NsdManager.ResolveListener {
            override fun onResolveFailed(info: NsdServiceInfo, errorCode: Int) {
                main.post(::finishResolution)
            }
            override fun onServiceResolved(info: NsdServiceInfo) {
                main.post {
                    if (!stopped) {
                        val addresses = if (android.os.Build.VERSION.SDK_INT >= 34) info.hostAddresses
                            else listOfNotNull(info.host)
                        val preferred = addresses.firstOrNull { it is Inet4Address } ?: addresses.firstOrNull()
                        val address = runCatching { TvAddress(preferred?.hostAddress.orEmpty(), info.port) }.getOrNull()
                        if (address != null) result(info.serviceName, station, address)
                    }
                    finishResolution()
                }
            }
        }
        runCatching { manager.resolveService(candidate, request) }.onFailure { finishResolution() }
    }

    private fun finishResolution() {
        resolving = false
        advance()
    }

    override fun close() {
        stopped = true
        resolvingQueue.clear()
        for (listener in registry) runCatching { manager.stopServiceDiscovery(listener) }
        registry.clear()
        runCatching { if (multicast?.isHeld == true) multicast.release() }
    }
}

internal fun localTvCandidates(address: Inet4Address, prefix: Int): List<String> {
    val octets = address.address.map { it.toInt() and 255 }
    val privateNetwork = octets[0] == 10 || octets[0] == 172 && octets[1] in 16..31 ||
        octets[0] == 192 && octets[1] == 168
    if (!privateNetwork || prefix !in 1..30) return emptyList()
    val block = 1 shl (32 - prefix.coerceAtLeast(24))
    val start = octets[3] / block * block
    val stem = octets.take(3).joinToString(".")
    return (start + 1 until start + block - 1).filterNot { it == octets[3] }.map { "$stem.$it" }
}

internal data class LocalLink(val network: Network, val address: Inet4Address, val prefix: Int, val ethernet: Boolean = false)

internal fun Context.tvLocalLink(): LocalLink? {
    val connectivity = getSystemService(ConnectivityManager::class.java)
    val networks = listOfNotNull(connectivity.activeNetwork) + connectivity.allNetworks.asList()
    return networks.distinct().firstNotNullOfOrNull { network ->
        val capabilities = connectivity.getNetworkCapabilities(network) ?: return@firstNotNullOfOrNull null
        val isEth = capabilities.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
        val isWifi = capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
        if (!isWifi && !isEth) return@firstNotNullOfOrNull null
        connectivity.getLinkProperties(network)?.linkAddresses.orEmpty().firstNotNullOfOrNull { assigned ->
            val address = assigned.address as? Inet4Address ?: return@firstNotNullOfOrNull null
            if (localTvCandidates(address, assigned.prefixLength).isEmpty()) return@firstNotNullOfOrNull null
            LocalLink(network, address, assigned.prefixLength, ethernet = isEth && !isWifi)
        }
    }
}

internal suspend fun Context.findLegacyEndpoints(): List<TvAddress> {
    val local = tvLocalLink() ?: throw IllegalStateException("Connect to the TV’s Wi-Fi or Ethernet network, or enter its address.")
    val candidates = localTvCandidates(local.address, local.prefix)
    return coroutineScope {
        candidates.chunked(32).flatMap { group ->
            group.map { host ->
                async(Dispatchers.IO) {
                    try {
                        local.network.socketFactory.createSocket().use {
                            it.connect(InetSocketAddress(host, 5555), 450)
                            TvAddress(host, 5555)
                        }
                    } catch (cancel: CancellationException) {
                        throw cancel
                    } catch (_: java.io.IOException) {
                        null
                    }
                }
            }.awaitAll().filterNotNull()
        }
    }
}

internal fun BridgeActivity.connectionPicker(after: Panel = Panel.DASHBOARD) {
    openScanner(after)
}
