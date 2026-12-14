package dev.a4tvbridge.independent

import android.content.Context
import com.flyfishxu.kadb.Kadb
import com.flyfishxu.kadb.cert.KadbCert
import com.flyfishxu.kadb.cert.OkioFilePrivateKeyStore
import com.flyfishxu.kadb.stream.AdbStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.util.UUID
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock
import okio.Path.Companion.toOkioPath

internal data class TvAddress(val host: String, val port: Int) {
    init {
        require(host.matches(Regex("[0-9A-Za-z.:%_-]+")) && port in 1..65535) { "Enter a TV address and port." }
    }

    override fun toString() = if (':' in host) "[$host]:$port" else "$host:$port"

    companion object {
        fun parse(input: String, fallbackPort: Int = 5555): TvAddress? {
            val text = input.trim()
            val address = Regex("""^\[([^\]]+)](?::([0-9]+))?$""").matchEntire(text)
            val (host, port) = when {
                address != null -> address.groupValues[1] to address.groupValues[2]
                text.count { it == ':' } == 1 -> text.substringBefore(':') to text.substringAfter(':')
                else -> text to ""
            }
            return runCatching {
                TvAddress(host, if (port.isEmpty()) fallbackPort else port.toInt())
            }.getOrNull()
        }
    }
}

internal data class RemoteFile(val name: String, val kind: Char) {
    val folder get() = kind == 'd'
    val link get() = kind == 'l'
}

internal data class InstalledPackage(val id: String, val system: Boolean, val enabled: Boolean)
internal data class TerminalResult(val status: Int, val text: String)
internal data class UserAppBackupDetails(
    val versionName: String? = null,
    val installerPackage: String? = null,
    val grantedPermissions: List<String> = emptyList(),
    val deniedPermissions: List<String> = emptyList()
)

internal object TvPath {
    const val root = "/sdcard"

    fun validName(input: String): Boolean =
        input.isNotBlank() && input != "." && input != ".." &&
            input.toByteArray().size <= 255 && input.none { it == '/' || it.isISOControl() }

    fun folder(input: String): String {
        val path = input.trim().trimEnd('/')
        require(path == root || path.startsWith("$root/") && path.substring(root.length + 1).split('/').all(::validName)) {
            "Choose a folder in TV shared storage."
        }
        return path
    }

    fun child(folder: String, name: String): String {
        require(validName(name)) { "Enter a valid file name." }
        return "${folder(folder)}/$name"
    }
}

internal fun shellText(value: String) = "'" + value.replace("'", "'\"'\"'") + "'"

internal fun packageId(input: String): String {
    require(input.matches(Regex("[A-Za-z0-9_]+(\\.[A-Za-z0-9_]+)*"))) { "Invalid package name." }
    return input
}

private class PersistentShellChannel(
    private val adb: Kadb,
    private val stream: AdbStream
) : AutoCloseable {
    private val lock = ReentrantLock()
    @Volatile private var closed = false
    private var seq = 0

    fun ping(): Long {
        lock.withLock {
            if (closed) throw IOException("Persistent shell closed.")
            val token = "__a4p_${++seq}__"
            val startedNs = System.nanoTime()
            val sink = stream.sink
            sink.writeUtf8("printf '%s\\n' '$token'\n")
            sink.flush()
            val source = stream.source
            while (true) {
                val line = source.readUtf8Line()
                    ?: throw IOException("Persistent shell EOF during ping.")
                if (line.trim() == token) {
                    return ((System.nanoTime() - startedNs) / 1_000_000L).coerceAtLeast(1L)
                }
            }
        }
    }

    fun runInput(cmd: String) {
        lock.withLock {
            if (closed) throw IOException("Persistent shell closed.")
            val token = "__a4i_${++seq}__"
            val sink = stream.sink
            sink.writeUtf8("$cmd\nprintf '%s:%d\\n' '$token' \"\$?\"\n")
            sink.flush()
            val source = stream.source
            while (true) {
                val line = source.readUtf8Line()
                    ?: throw IOException("Persistent shell EOF during input.")
                val trimmed = line.trim()
                if (trimmed.startsWith("$token:")) {
                    val code = trimmed.substringAfter(':').toIntOrNull() ?: 0
                    if (code != 0) throw IOException("The TV rejected this input operation.")
                    return
                }
            }
        }
    }

    /**
     * Executes an arbitrary shell command over the already-open persistent `exec:sh` stream
     * without paying ADB OPEN/OKAY/CLSE or adbd fork overhead. Returns null immediately if this
     * channel is currently busy so the caller can use another pool slot or multiplexed fallback.
     */
    fun tryRunCommand(cmd: String): TerminalResult? {
        if (!lock.tryLock()) return null
        try {
            if (closed) throw IOException("Persistent shell closed.")
            val token = "__a4c_${++seq}_${UUID.randomUUID().toString().take(8)}__"
            val sink = stream.sink
            sink.writeUtf8("(\n$cmd\n) 2>&1\n__a4_ec=\$?\nprintf '\\n%s:%d\\n' '$token' \"\$__a4_ec\"\n")
            sink.flush()
            val source = stream.source
            val out = StringBuilder()
            var firstLine = true
            while (true) {
                val rawLine = source.readUtf8Line()
                    ?: throw IOException("Persistent shell EOF during command.")
                if (rawLine.startsWith("$token:")) {
                    val code = rawLine.substringAfter(':').trim().toIntOrNull() ?: 0
                    return TerminalResult(code, out.toString().trimEnd('\r', '\n'))
                }
                if (!firstLine) out.append('\n')
                out.append(rawLine)
                firstLine = false
            }
        } finally {
            lock.unlock()
        }
    }

    fun matches(candidate: Kadb): Boolean = !closed && adb === candidate

    override fun close() {
        closed = true
        runCatching { stream.close() }
    }
}

internal class TvConnection private constructor(
    @Volatile private var client: Kadb?,
    @Volatile var address: TvAddress,
    val model: String,
    val androidVersion: String,
    val serial: String,
    val manufacturer: String = "",
    val brand: String = "",
    val device: String = "",
    val board: String = "",
    private val shellOverride: ((String) -> TerminalResult)? = null,
    private val reconnectOverride: (() -> Boolean)? = null,
    initialCapabilities: TvCapabilities = TvCapabilities.UNKNOWN,
) : AutoCloseable {
    @Volatile
    internal var capabilities: TvCapabilities = initialCapabilities
        private set

    internal fun refreshCapabilities(): TvCapabilities {
        val raw = runCatching { command(TV_CAPABILITY_PROBE_COMMAND).text }.getOrDefault("")
        val parsed = parseTvCapabilities(raw, androidVersion)
        capabilities = parsed
        return parsed
    }

    internal fun runAsRoot(cmd: String): TerminalResult {
        return when {
            capabilities.isAdbRoot -> command(cmd)
            capabilities.hasSu -> command("su -c ${shellText(cmd)} 2>&1")
            else -> command(cmd)
        }
    }

    val identity: TvIdentity
        get() = TvIdentity(manufacturer, brand, model, device, board, androidVersion)
    internal val supportsMultiKeyEvent: Boolean
        get() {
            val major = androidVersion.trim().substringBefore('.').toIntOrNull()
            return major == null || major >= 9
        }
    private val transportLock = Any()
    private val transferLock = Any()
    private val pingLock = Any()
    private val inputLock = Any()
    private val cmdPoolLock = Any()
    private val cmdChannels = arrayOfNulls<PersistentShellChannel>(2)
    @Volatile
    private var pingChannel: PersistentShellChannel? = null
    @Volatile
    private var inputChannel: PersistentShellChannel? = null
    @Volatile
    private var execShellUnsupported: Boolean = false
    @Volatile
    internal var lastActivityMs: Long = System.currentTimeMillis()
        private set
    @Volatile
    private var closedByUser: Boolean = false
    @Volatile
    private var cachedInstalled: List<InstalledPackage>? = null
    @Volatile
    private var cachedInstalledAtMs: Long = 0L

    internal fun invalidatePackageCache() {
        cachedInstalled = null
        cachedInstalledAtMs = 0L
    }

    internal fun cachedInstalledPackages(): List<InstalledPackage>? = cachedInstalled

    private fun closePersistentChannels() {
        val oldPing = pingChannel
        pingChannel = null
        runCatching { oldPing?.close() }
        val oldInput = inputChannel
        inputChannel = null
        runCatching { oldInput?.close() }
        synchronized(cmdPoolLock) {
            for (i in cmdChannels.indices) {
                val old = cmdChannels[i]
                cmdChannels[i] = null
                runCatching { old?.close() }
            }
        }
    }

    private fun activeClient(): Kadb {
        val current = client
        if (current != null && current.connectionCheck()) return current
        return synchronized(transportLock) {
            val again = client
            if (again != null && again.connectionCheck()) return@synchronized again
            if (reconnectSocketLocked()) checkNotNull(client)
            else throw IOException("The TV connection ended before running the command.")
        }
    }

    private fun openPersistentShell(adb: Kadb): PersistentShellChannel? {
        if (closedByUser || execShellUnsupported) return null
        return try {
            val stream = adb.open("exec:sh")
            val channel = PersistentShellChannel(adb, stream)
            try {
                // Warm up sh so the very first ping or key press has zero process-fork latency.
                channel.ping()
            } catch (error: Exception) {
                channel.close()
                throw error
            }
            channel
        } catch (error: Exception) {
            if (adb.connectionCheck() && !isConnectionLostError(error)) {
                execShellUnsupported = true
                null
            } else {
                throw error
            }
        }
    }

    private fun executeShellOnce(adb: Kadb, line: String): TerminalResult {
        if (adb.supportsFeature("shell_v2")) {
            val result = adb.shell(line)
            lastActivityMs = System.currentTimeMillis()
            return TerminalResult(result.exitCode, result.allOutput.trimEnd())
        }
        // Some TVs expose only the legacy shell service, which has no exit-status channel.
        val marker = "a4-status-${UUID.randomUUID()}:"
        val result = adb.shell("(\n$line\n)\nprintf '\n%s%d\n' '$marker' \"\$?\"")
        val combined = result.allOutput.trimEnd()
        val code = combined.lineSequence().lastOrNull { it.startsWith(marker) }
            ?.removePrefix(marker)?.toIntOrNull()
            ?: throw IOException("The TV connection ended before reporting the command status.")
        lastActivityMs = System.currentTimeMillis()
        return TerminalResult(code, combined.lineSequence().filterNot { it.startsWith(marker) }.joinToString("\n").trimEnd())
    }

    private fun reconnectSocketLocked(target: TvAddress = address): Boolean {
        if (closedByUser) return false
        closePersistentChannels()
        reconnectOverride?.let { override ->
            val ok = runCatching { override() }.getOrDefault(false)
            if (ok) {
                address = target
                lastActivityMs = System.currentTimeMillis()
            }
            return ok
        }
        if (shellOverride != null) return false
        val previous = client
        client = null
        runCatching { previous?.close() }
        return try {
            KadbCert.ensureReady()
            val fresh = Kadb.create(target.host, target.port, connectTimeout = 7000, socketTimeout = 120_000)
            val probe = fresh.shell("echo a4ok").allOutput
            if ("a4ok" !in probe) {
                runCatching { fresh.close() }
                false
            } else {
                execShellUnsupported = false
                client = fresh
                address = target
                lastActivityMs = System.currentTimeMillis()
                true
            }
        } catch (_: Exception) {
            false
        }
    }

    internal fun warmUpFastChannels() {
        if (closedByUser || shellOverride != null) return
        runCatching {
            val adb = activeClient()
            synchronized(inputLock) {
                if (inputChannel?.matches(adb) != true) {
                    inputChannel?.close()
                    inputChannel = openPersistentShell(adb)
                }
            }
            synchronized(cmdPoolLock) {
                if (cmdChannels[0]?.matches(adb) != true) {
                    cmdChannels[0]?.close()
                    cmdChannels[0] = openPersistentShell(adb)
                }
            }
        }
    }

    private fun shouldBypassCommandPool(line: String): Boolean {
        val trimmed = line.trim()
        return trimmed.contains("screenrecord") || trimmed.startsWith("reboot") || trimmed.contains("logcat -f")
    }

    private fun executeCommandFast(adb: Kadb, line: String): TerminalResult {
        if (execShellUnsupported || closedByUser || shouldBypassCommandPool(line)) {
            return executeShellOnce(adb, line)
        }
        // Try existing warm command shell slots without blocking
        for (slot in cmdChannels.indices) {
            val existing = synchronized(cmdPoolLock) { cmdChannels[slot]?.takeIf { it.matches(adb) } }
            if (existing != null) {
                try {
                    val result = existing.tryRunCommand(line)
                    if (result != null) {
                        lastActivityMs = System.currentTimeMillis()
                        return result
                    }
                } catch (error: Exception) {
                    synchronized(cmdPoolLock) {
                        if (cmdChannels[slot] === existing) cmdChannels[slot] = null
                    }
                    runCatching { existing.close() }
                    if (isConnectionLostError(error)) throw error
                    return executeShellOnce(adb, line)
                }
            }
        }
        // Open a warm slot if one is empty
        var createdSlot = -1
        var createdChannel: PersistentShellChannel? = null
        synchronized(cmdPoolLock) {
            for (slot in cmdChannels.indices) {
                if (cmdChannels[slot]?.matches(adb) != true) {
                    cmdChannels[slot]?.close()
                    cmdChannels[slot] = null
                    createdSlot = slot
                    break
                }
            }
        }
        if (createdSlot >= 0) {
            createdChannel = openPersistentShell(adb)
            if (createdChannel != null) {
                synchronized(cmdPoolLock) {
                    cmdChannels[createdSlot] = createdChannel
                }
                try {
                    val result = createdChannel.tryRunCommand(line)
                    if (result != null) {
                        lastActivityMs = System.currentTimeMillis()
                        return result
                    }
                } catch (error: Exception) {
                    synchronized(cmdPoolLock) {
                        if (cmdChannels[createdSlot] === createdChannel) cmdChannels[createdSlot] = null
                    }
                    runCatching { createdChannel.close() }
                    if (isConnectionLostError(error)) throw error
                    return executeShellOnce(adb, line)
                }
            }
        }
        // Both persistent slots are busy simultaneously — run multiplexed directly with zero wait
        return executeShellOnce(adb, line)
    }

    internal fun keepAlivePing(): Long {
        shellOverride?.let { override ->
            val startedNs = System.nanoTime()
            val res = override("echo a4ok")
            if (res.status != 0) throw IOException("Keep-alive ping failed.")
            lastActivityMs = System.currentTimeMillis()
            return ((System.nanoTime() - startedNs) / 1_000_000L).coerceAtLeast(1L)
        }
        return synchronized(pingLock) {
            if (closedByUser) throw IOException("The TV connection was closed.")
            fun attemptPing(): Long {
                val adb = activeClient()
                val channel = pingChannel?.takeIf { it.matches(adb) }
                    ?: openPersistentShell(adb)?.also { created ->
                        pingChannel?.close()
                        pingChannel = created
                    }
                if (channel != null) {
                    val rtt = channel.ping()
                    lastActivityMs = System.currentTimeMillis()
                    return rtt
                }
                val startedNs = System.nanoTime()
                val reply = adb.shell("echo a4ok").allOutput
                if ("a4ok" !in reply) throw IOException("The TV connection ended during keep-alive.")
                lastActivityMs = System.currentTimeMillis()
                return ((System.nanoTime() - startedNs) / 1_000_000L).coerceAtLeast(1L)
            }
            try {
                attemptPing()
            } catch (error: Exception) {
                val broken = pingChannel
                pingChannel = null
                runCatching { broken?.close() }
                if (!closedByUser && isConnectionLostError(error) &&
                    synchronized(transportLock) { reconnectSocketLocked() }
                ) {
                    attemptPing()
                } else {
                    throw error
                }
            }
        }
    }

    private fun runFastInput(line: String) {
        if (shellOverride != null) {
            checked(line)
            return
        }
        synchronized(inputLock) {
            if (closedByUser) throw IOException("The TV connection was closed.")
            fun attemptInput() {
                val adb = activeClient()
                val channel = inputChannel?.takeIf { it.matches(adb) }
                    ?: openPersistentShell(adb)?.also { created ->
                        inputChannel?.close()
                        inputChannel = created
                    }
                if (channel != null) {
                    channel.runInput(line)
                    lastActivityMs = System.currentTimeMillis()
                } else {
                    checked(line)
                }
            }
            try {
                attemptInput()
            } catch (error: Exception) {
                val broken = inputChannel
                inputChannel = null
                runCatching { broken?.close() }
                if (!closedByUser && isConnectionLostError(error) &&
                    synchronized(transportLock) { reconnectSocketLocked() }
                ) {
                    attemptInput()
                } else {
                    throw error
                }
            }
        }
    }

    internal suspend fun reconnectTransport(context: Context? = null): Boolean {
        if (closedByUser) return false
        val directOk = synchronized(transportLock) { reconnectSocketLocked(address) }
        if (directOk) return true
        if (context == null || shellOverride != null || reconnectOverride != null) return false
        val healed = runCatching {
            discoverDynamicAdbPortForHost(context, address.host, address.port, timeoutMs = 1500L)
        }.getOrNull()
        val recoveredPort = healed?.recoveredPort
        if (recoveredPort != null && recoveredPort != address.port) {
            return synchronized(transportLock) {
                reconnectSocketLocked(TvAddress(address.host, recoveredPort))
            }
        }
        return false
    }

    fun command(line: String): TerminalResult {
        require(line.isNotBlank() && '\u0000' !in line && line.length <= 16_384) { "Enter a valid command." }
        shellOverride?.let { override ->
            return try {
                override(line).also { lastActivityMs = System.currentTimeMillis() }
            } catch (error: Exception) {
                if (!closedByUser && reconnectOverride != null && isConnectionLostError(error) &&
                    synchronized(transportLock) { reconnectSocketLocked() }
                ) {
                    override(line).also { lastActivityMs = System.currentTimeMillis() }
                } else {
                    throw error
                }
            }
        }
        val adb = activeClient()
        return try {
            executeCommandFast(adb, line)
        } catch (error: Exception) {
            if (!closedByUser && isConnectionLostError(error) &&
                synchronized(transportLock) { reconnectSocketLocked() }
            ) {
                executeCommandFast(activeClient(), line)
            } else {
                throw error
            }
        }
    }

    private fun checked(line: String): String {
        val result = command(line)
        if (result.status != 0) throw IOException(result.text.ifEmpty { "The TV rejected this operation." })
        return result.text
    }

    private fun verifiedFolder(folder: String): String {
        val path = TvPath.folder(folder)
        checked("""
            resolve() { realpath "${'$'}1" 2>/dev/null || readlink -f "${'$'}1" 2>/dev/null || (cd "${'$'}1" 2>/dev/null && pwd -P); }
            base=${'$'}(resolve /sdcard) && target=${'$'}(resolve ${shellText(path)}) &&
            test -n "${'$'}base" && test -d "${'$'}target" &&
            case "${'$'}target/" in "${'$'}base/"*) true;; *) exit 1;; esac
        """.trimIndent())
        return path
    }

    fun entries(folder: String): List<RemoteFile> {
        val path = TvPath.folder(folder)
        val quoted = shellText(path)
        val discovered = checked("""
            resolve() { realpath "${'$'}1" 2>/dev/null || readlink -f "${'$'}1" 2>/dev/null || (cd "${'$'}1" 2>/dev/null && pwd -P); }
            base=${'$'}(resolve /sdcard) && target=${'$'}(resolve $quoted) &&
            test -n "${'$'}base" && test -d "${'$'}target" &&
            case "${'$'}target/" in "${'$'}base/"*) true;; *) exit 1;; esac
            cd "${'$'}target" || exit 1
            for entry in * .[!.]* ..?*; do
                if [ -L "${'$'}entry" ]; then kind=l
                elif [ -d "${'$'}entry" ]; then kind=d
                elif [ -f "${'$'}entry" ]; then kind=f
                else continue
                fi
                printf '%s\0%s\0' "${'$'}kind" "${'$'}entry"
            done
        """.trimIndent()).split('\u0000')
        return discovered.chunked(2).mapNotNull { pair ->
            val kind = pair.first().singleOrNull()?.takeIf { it in "dfl" }
            if (pair.size == 2 && kind != null && TvPath.validName(pair[1])) RemoteFile(pair[1], kind) else null
        }.sortedWith(compareBy<RemoteFile> { !it.folder }.thenBy { it.name.lowercase() })
    }

    fun prepareDownloads() { checked("mkdir -p /sdcard/Download") }

    fun transferDestination(volume: String): String {
        require(volume in setOf("Download", "Movies", "Music", "Pictures", "Documents"))
        val base = "/sdcard/$volume"
        checked("mkdir -p ${shellText(base)}")
        verifiedFolder(base)
        val destination = "$base/A4TVBridge"
        checked("mkdir -p ${shellText(destination)}")
        return verifiedFolder(destination)
    }

    fun createFolder(folder: String, name: String) {
        val target = TvPath.child(verifiedFolder(folder), name)
        checked("mkdir ${shellText(target)}")
    }

    fun rename(folder: String, old: String, new: String) {
        val verified = verifiedFolder(folder)
        val from = shellText(TvPath.child(verified, old))
        val to = shellText(TvPath.child(verified, new))
        checked("if [ -e $to ] || [ -L $to ]; then echo 'A file with that name already exists.' >&2; exit 1; fi; mv -- $from $to")
    }

    fun delete(folder: String, file: RemoteFile) {
        val option = if (file.folder) "rmdir" else "rm"
        checked("$option ${shellText(TvPath.child(verifiedFolder(folder), file.name))}")
    }

    fun download(folder: String, name: String, output: File) {
        val path = TvPath.child(verifiedFolder(folder), name)
        val quoted = shellText(path)
        checked("test -f $quoted && test ! -L $quoted")
        synchronized(transferLock) { activeClient().pull(output, path) }
    }

    fun upload(folder: String, name: String, input: File) {
        val safeFolder = verifiedFolder(folder)
        val destination = shellText(TvPath.child(safeFolder, name))
        val temporary = "$safeFolder/.a4-${UUID.randomUUID()}.part"
        val staged = shellText(temporary)
        checked("if [ -e $destination ] || [ -L $destination ]; then echo 'File already exists on the TV.' >&2; exit 1; fi")
        try {
            synchronized(transferLock) { activeClient().push(input, temporary) }
            checked("mv -- $staged $destination")
        } finally {
            runCatching { checked("rm -f $staged") }
        }
    }

    fun uploadOverwrite(folder: String, name: String, input: File) {
        val safeFolder = verifiedFolder(folder)
        val destination = shellText(TvPath.child(safeFolder, name))
        val temporary = "$safeFolder/.a4-${UUID.randomUUID()}.part"
        val staged = shellText(temporary)
        try {
            synchronized(transferLock) { activeClient().push(input, temporary) }
            checked("mv -f -- $staged $destination")
        } finally {
            runCatching { checked("rm -f $staged") }
        }
    }

    fun scanMediaFile(path: String) {
        val safe = TvPath.child(path.substringBeforeLast('/'), path.substringAfterLast('/'))
        val target = shellText("file://$safe")
        runCatching {
            command("am broadcast -a android.intent.action.MEDIA_SCANNER_SCAN_FILE -d $target >/dev/null 2>&1 || true")
        }
    }

    private fun packages(flag: String = "") = checked("pm list packages --user 0 $flag")
        .lineSequence().mapNotNull { it.trim().takeIf { text -> text.startsWith("package:") }?.substringAfter(':') }
        .toSet()

    private fun parseInstalledSections(raw: String): Pair<List<InstalledPackage>, Set<String>> {
        val system = HashSet<String>()
        val disabled = HashSet<String>()
        val all = HashSet<String>()
        val running = HashSet<String>()
        var section = ""
        for (line in raw.lineSequence()) {
            val trimmed = line.trim()
            when (trimmed) {
                "__sys", "__dis", "__all", "__ps" -> {
                    section = trimmed
                    continue
                }
            }
            if (trimmed.isEmpty()) continue
            when (section) {
                "__sys" -> if (trimmed.startsWith("package:")) system += trimmed.substringAfter(':')
                "__dis" -> if (trimmed.startsWith("package:")) disabled += trimmed.substringAfter(':')
                "__all" -> if (trimmed.startsWith("package:")) all += trimmed.substringAfter(':')
                "__ps" -> {
                    val proc = trimmed.split(Regex("\\s+")).lastOrNull()?.substringBefore(':')
                    if (proc != null && '.' in proc) running += proc
                }
            }
        }
        val list = all.sorted().map { InstalledPackage(it, it in system, it !in disabled) }
        return list to running
    }

    fun installed(forceRefresh: Boolean = false): List<InstalledPackage> {
        val now = System.currentTimeMillis()
        val existing = cachedInstalled
        if (!forceRefresh && existing != null && (now - cachedInstalledAtMs) < PACKAGE_CACHE_TTL_MS) {
            return existing
        }
        val raw = command("""
            echo __sys
            pm list packages --user 0 -s 2>/dev/null || true
            echo __dis
            pm list packages --user 0 -d 2>/dev/null || true
            echo __all
            pm list packages --user 0 2>/dev/null || true
        """.trimIndent()).text
        val parsed = parseInstalledSections(raw).first
        val resolved = if (parsed.isNotEmpty() || shellOverride == null) {
            parsed
        } else {
            val system = packages("-s")
            val disabled = packages("-d")
            packages().sorted().map { InstalledPackage(it, it in system, it !in disabled) }
        }
        cachedInstalled = resolved
        cachedInstalledAtMs = System.currentTimeMillis()
        return resolved
    }

    fun installedAndRunning(forceRefresh: Boolean = false): Pair<List<InstalledPackage>, Set<String>> {
        val now = System.currentTimeMillis()
        val existing = cachedInstalled
        if (!forceRefresh && existing != null && (now - cachedInstalledAtMs) < PACKAGE_CACHE_TTL_MS) {
            return existing to runningPackages()
        }
        val raw = command("""
            echo __sys
            pm list packages --user 0 -s 2>/dev/null || true
            echo __dis
            pm list packages --user 0 -d 2>/dev/null || true
            echo __all
            pm list packages --user 0 2>/dev/null || true
            echo __ps
            ps -A -o NAME 2>/dev/null || ps -A 2>/dev/null || ps
        """.trimIndent()).text
        val (parsedApps, parsedRunning) = parseInstalledSections(raw)
        if (parsedApps.isNotEmpty() || shellOverride == null) {
            cachedInstalled = parsedApps
            cachedInstalledAtMs = System.currentTimeMillis()
            return parsedApps to parsedRunning
        }
        return installed(forceRefresh) to runningPackages()
    }

    fun runningPackages(): Set<String> {
        val out = command("ps -A -o NAME 2>/dev/null || ps -A 2>/dev/null || ps").text
        return out.lineSequence()
            .mapNotNull { it.trim().split(Regex("\\s+")).lastOrNull()?.substringBefore(':') }
            .filter { '.' in it }.toSet()
    }

    fun reinstallSystemApp(id: String) {
        val result = checked("cmd package install-existing --user 0 ${packageId(id)}")
        invalidatePackageCache()
        check(id in packages()) { result.ifBlank { "The TV could not restore this system app." } }
    }

    fun install(apks: List<File>) {
        require(apks.isNotEmpty() && apks.size <= 32)
        synchronized(transferLock) {
            val adb = activeClient()
            if (apks.size == 1) adb.install(apks.single(), "-r")
            else adb.installMultiple(apks, "-r")
        }
        invalidatePackageCache()
    }

    fun exportPackage(name: String, write: (String, (File) -> Unit) -> Unit) {
        val paths = checked("pm path ${packageId(name)}").lines()
            .filter { it.startsWith("package:/") && it.endsWith(".apk") }
            .map { it.removePrefix("package:").trim() }.distinct()
        check(paths.isNotEmpty()) { "The TV did not provide any APK files." }
        paths.forEach { path ->
            write(File(path).name) { target -> synchronized(transferLock) { activeClient().pull(target, path) } }
        }
    }

    fun packageApkPaths(): Map<String, String> =
        parsePackageApkPaths(command("pm list packages -f --user 0 2>/dev/null || true").text)

    fun packageVersions(names: Collection<String>): Map<String, String> {
        val valid = names.mapNotNull { runCatching { packageId(it) }.getOrNull() }
        if (valid.isEmpty()) return emptyMap()
        val script = valid.joinToString(";") { pkg ->
            "echo '__pkg:$pkg'; dumpsys package $pkg 2>/dev/null | grep 'versionName=' | head -n 1 || true"
        }
        return parsePackageVersionNames(command(script).text)
    }

    fun userAppsBackupDetails(names: Collection<String>): Map<String, UserAppBackupDetails> {
        val valid = names.mapNotNull { runCatching { packageId(it) }.getOrNull() }.distinct()
        if (valid.isEmpty()) return emptyMap()
        val combined = StringBuilder()
        for (batch in valid.chunked(20)) {
            val script = batch.joinToString("; ") { pkg ->
                "echo '__pkg:$pkg'; dumpsys package $pkg 2>/dev/null | " +
                    "grep -E 'versionName=|installerPackageName=|User [0-9]+:|runtime permissions:|: granted=' || true"
            }
            combined.appendLine(command(script).text)
        }
        return parseUserAppBackupDetails(combined.toString())
    }

    fun packageSplitPaths(name: String): List<String> =
        command("pm path ${packageId(name)} 2>/dev/null || true").text.lines()
            .filter { it.startsWith("package:/") && it.endsWith(".apk") }
            .map { it.removePrefix("package:").trim() }
            .distinct()

    fun readRemoteTail(path: String, maxBytes: Int): ByteArray {
        require(path.startsWith("/") && '\u0000' !in path && maxBytes in 1..4_194_304)
        return readExecBytes("tail -c $maxBytes ${shellText(path)} 2>/dev/null", maxBytes)
    }

    fun readRemoteRange(path: String, offset: Long, length: Int): ByteArray {
        require(path.startsWith("/") && '\u0000' !in path && offset >= 0L && length in 1..6_291_456)
        return readExecBytes("tail -c +${offset + 1} ${shellText(path)} 2>/dev/null | head -c $length", length)
    }

    private fun readExecBytes(shellCommand: String, limit: Int): ByteArray {
        fun readOnce(adb: Kadb): ByteArray = adb.open("exec:$shellCommand").use { stream ->
            val output = ByteArrayOutputStream(minOf(limit, 65_536))
            val buffer = ByteArray(32_768)
            while (true) {
                val count = stream.source.read(buffer)
                if (count < 0) break
                val remaining = limit - output.size()
                if (remaining <= 0) break
                output.write(buffer, 0, minOf(count, remaining))
            }
            lastActivityMs = System.currentTimeMillis()
            output.toByteArray()
        }
        val adb = activeClient()
        return try {
            readOnce(adb)
        } catch (error: Exception) {
            if (!closedByUser && isConnectionLostError(error) &&
                synchronized(transportLock) { reconnectSocketLocked() }
            ) {
                readOnce(activeClient())
            } else {
                throw error
            }
        }
    }

    fun openApp(name: String) {
        val id = packageId(name)
        if (shellOverride != null) {
            val target = listOf("android.intent.category.LEANBACK_LAUNCHER", "android.intent.category.LAUNCHER")
                .firstNotNullOfOrNull { category ->
                    command("cmd package resolve-activity --brief --user 0 -a android.intent.action.MAIN -c $category $id")
                        .text.lineSequence().lastOrNull { it.startsWith("$id/") }
                } ?: throw IOException("This package has no launchable activity on the TV.")
            checked("am start --user 0 -n ${shellText(target)}")
            return
        }
        val res = command("""
            t=${'$'}(cmd package resolve-activity --brief --user 0 -a android.intent.action.MAIN -c android.intent.category.LEANBACK_LAUNCHER $id 2>/dev/null | grep "^$id/" | tail -n 1)
            if [ -z "${'$'}t" ]; then
              t=${'$'}(cmd package resolve-activity --brief --user 0 -a android.intent.action.MAIN -c android.intent.category.LAUNCHER $id 2>/dev/null | grep "^$id/" | tail -n 1)
            fi
            if [ -z "${'$'}t" ]; then echo "__NO_ACTIVITY__"; exit 1; fi
            am start --user 0 -n "${'$'}t"
        """.trimIndent())
        if (res.status != 0) {
            if ("__NO_ACTIVITY__" in res.text) {
                throw IOException("This package has no launchable activity on the TV.")
            }
            throw IOException(res.text.ifEmpty { "The TV rejected this operation." })
        }
    }

    fun cleanupProtection(): CleanupProtection {
        val raw = command("""
            echo __home
            cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.HOME 2>/dev/null || true
            echo __claims
            cmd package query-activities --brief -a android.intent.action.MAIN -c android.intent.category.HOME 2>/dev/null || true
            echo __ime
            settings get secure default_input_method 2>/dev/null || true
            echo __wifi
            dumpsys wifi 2>/dev/null | grep -o 'cname=[^ ]*' | head -n 40 || true
            echo __channel
            cmd package query-activities --brief -a android.intent.action.VIEW -t vnd.android.cursor.item/channel 2>/dev/null || true
            echo __settings
            cmd package query-activities --brief -a android.settings.SETTINGS 2>/dev/null || true
            echo __tvinput
            pm query-services --components -a android.media.tv.TvInputService 2>/dev/null || true
            echo __adbsecure
            getprop ro.adb.secure 2>/dev/null || true
        """.trimIndent()).text

        val sections = mutableMapOf<String, MutableList<String>>()
        var current = ""
        for (line in raw.lineSequence()) {
            val t = line.trim()
            if (t.startsWith("__")) current = t
            else if (current.isNotEmpty() && t.isNotEmpty()) sections.getOrPut(current) { mutableListOf() }.add(t)
        }

        val componentRegex = Regex("""^([A-Za-z0-9_.]+)/[A-Za-z0-9_.$]+$""")
        fun componentPackages(lines: List<String>): Set<String> = lines.mapNotNull { line ->
            componentRegex.matchEntire(line)?.groupValues?.get(1)
        }.toSet()

        val homeComponent = sections["__home"].orEmpty().lastOrNull { componentRegex.matches(it) }
        val homePkg = homeComponent?.substringBefore('/')?.takeIf { it != "android" }
        val homeClaims = sections["__claims"].orEmpty()
        val realLaunchers = homeClaims
            .filter { componentRegex.matches(it) && isRealLauncherComponent(it) }
            .map { it.substringBefore('/') }
            .toSet()
        val setupwraithAnswersHome = homeClaims.any { it.startsWith("$SETUPWRAITH_PACKAGE/") }

        val imePkg = sections["__ime"].orEmpty().firstOrNull()?.takeIf { '/' in it }?.substringBefore('/')

        val wifiOwners = sections["__wifi"].orEmpty()
        val wifiChecked = wifiOwners.isNotEmpty()
        val setupwraithOwnsWifi = wifiOwners.any { it.contains("setupwraith", ignoreCase = true) }

        val channelPkgs = componentPackages(sections["__channel"].orEmpty())
        val settingsPkgs = componentPackages(sections["__settings"].orEmpty())
        val tvInputPkgs = componentPackages(sections["__tvinput"].orEmpty())
        val adbSecureRaw = sections["__adbsecure"].orEmpty().firstOrNull() ?: ""

        return CleanupProtection(
            activeHomePackage = homePkg,
            realHomeLaunchers = realLaunchers,
            activeKeyboardPackage = imePkg,
            setupwraithOwnsWifi = setupwraithOwnsWifi,
            wifiOwnersChecked = wifiChecked,
            setupwraithAnswersHome = setupwraithAnswersHome,
            inputHardwarePackages = tvInputPkgs,
            channelHandlerPackages = channelPkgs,
            settingsHandlerPackages = settingsPkgs,
            adbSecureRaw = adbSecureRaw
        )
    }

    fun protectForCleanup(name: String): Boolean = cleanupProtection().isProtected(name)

    fun enabledPackages(): Set<String> = packages("-e")

    fun userPackages(): Set<String> = packages("-3")

    fun forceStop(name: String) {
        checked("am force-stop --user 0 ${packageId(name)}")
    }

    fun readAnimationScales(): List<String> {
        if (shellOverride != null) {
            return listOf(
                "window_animation_scale",
                "transition_animation_scale",
                "animator_duration_scale"
            ).map { key ->
                command("settings get global $key 2>/dev/null || true").text.trim().takeUnless { it == "null" || it.isBlank() } ?: "1.0"
            }
        }
        val raw = command(
            "echo __w; settings get global window_animation_scale 2>/dev/null || true; " +
                "echo __t; settings get global transition_animation_scale 2>/dev/null || true; " +
                "echo __a; settings get global animator_duration_scale 2>/dev/null || true"
        ).text
        val sections = mutableMapOf<String, String>()
        var current = ""
        for (line in raw.lineSequence()) {
            val trimmed = line.trim()
            when (trimmed) {
                "__w", "__t", "__a" -> current = trimmed
                else -> if (current.isNotEmpty() && trimmed.isNotEmpty() && current !in sections) {
                    sections[current] = trimmed
                }
            }
        }
        return listOf("__w", "__t", "__a").map { key ->
            sections[key]?.takeUnless { it == "null" || it.isBlank() } ?: "1.0"
        }
    }

    fun writeAnimationScales(scales: List<String>) {
        require(scales.size == 3)
        val keys = listOf("window_animation_scale", "transition_animation_scale", "animator_duration_scale")
        val valid = Regex("""^-?\d+(\.\d+)?$""")
        val cmds = keys.zip(scales).map { (key, value) ->
            val clean = value.trim()
            require(valid.matches(clean)) { "Invalid animation scale." }
            "settings put global $key ${shellText(clean)}"
        }
        if (shellOverride != null) {
            cmds.forEach { checked(it) }
        } else {
            checked(cmds.joinToString(" && "))
        }
    }

    fun readTvDisabledLog(): Set<String> {
        val out = command("if [ -f /data/local/tmp/a4tvbridge/disabled.txt ]; then cat /data/local/tmp/a4tvbridge/disabled.txt; fi").text
        return out.lineSequence()
            .map(String::trim)
            .mapNotNull { runCatching { packageId(it) }.getOrNull() }
            .toSet()
    }

    fun recordTvDisabled(name: String, disabled: Boolean) {
        val id = shellText(packageId(name))
        val file = "/data/local/tmp/a4tvbridge/disabled.txt"
        runCatching {
            if (disabled) {
                command(
                    "mkdir -p /data/local/tmp/a4tvbridge && " +
                        "(grep -qxF $id $file 2>/dev/null || printf '%s\n' $id >> $file)"
                )
            } else {
                command(
                    "if [ -f $file ]; then grep -vxF $id $file > $file.tmp || true; mv -f $file.tmp $file; fi"
                )
            }
        }
    }

    fun togglePackage(name: String, enabled: Boolean) {
        checked("pm ${if (enabled) "enable" else "disable-user"} --user 0 ${packageId(name)}")
        invalidatePackageCache()
        check((name !in packages("-d")) == enabled) { "Android did not apply the requested package state." }
    }

    fun setPackageRuntimePermission(pkg: String, permission: String, grant: Boolean) {
        val safePkg = packageId(pkg)
        val safePerm = validPermissionName(permission)
        val verb = if (grant) "grant" else "revoke"
        checked("pm $verb --user 0 $safePkg ${shellText(safePerm)}")
    }

    fun key(code: Int) {
        require(code in 1..300)
        runFastInput("input keyevent $code")
    }

    fun keys(codes: List<Int>) {
        if (codes.isEmpty()) return
        codes.forEach { require(it in 1..300) }
        val cmd = if (codes.size == 1) {
            "input keyevent ${codes[0]}"
        } else if (supportsMultiKeyEvent) {
            "input keyevent ${codes.joinToString(" ")}"
        } else {
            codes.joinToString("; ") { "input keyevent $it" }
        }
        runFastInput(cmd)
    }

    fun sendText(raw: String) {
        val safe = raw.replace("%", "").replace(" ", "%s")
        require(safe.isNotBlank()) { "Enter text to send." }
        runFastInput("input text ${shellText(safe)}")
    }

    /**
     * Wakes the TV's configured default Voice Assistant (Google Assistant, Gemini on Google TV,
     * Alexa on Fire TV, etc.) via Android's standard KEYCODE_ASSIST (219).
     */
    fun triggerTvAssistant() {
        runFastInput("input keyevent 219")
    }

    /**
     * Submits a spoken voice query captured from the phone microphone to the TV Assistant
     * (Google Assistant / Gemini / Android TV Global Search), falling back cleanly to typing
     * into the already-open Assistant or Search field on Fire TV / custom OEM ROMs.
     */
    fun submitTvAssistantQuery(raw: String) {
        val cleaned = raw.trim()
        require(cleaned.isNotEmpty()) { "Speak a command or query first." }
        val q = shellText(cleaned)
        val probe = command(
            "q=$q; " +
                "out=\$(am start -a android.search.action.GLOBAL_SEARCH --es query \"\$q\" 2>&1) && " +
                "! echo \"\$out\" | grep -qi 'Error:' && echo __ASSIST_OK__ || { " +
                "out=\$(am start -a android.intent.action.WEB_SEARCH --es query \"\$q\" 2>&1) && " +
                "! echo \"\$out\" | grep -qi 'Error:' && echo __ASSIST_OK__ || echo __FALLBACK_TYPE__; }"
        ).text
        if ("__ASSIST_OK__" !in probe) {
            pasteClipboardText(cleaned)
            Thread.sleep(150)
            key(66) // KEYCODE_ENTER
        }
    }

    fun gesture(startX: Int, startY: Int, endX: Int, endY: Int, duration: Long) {
        require(listOf(startX, startY, endX, endY).all { it in 0..16_384 })
        val movement = kotlin.math.abs(endX - startX) + kotlin.math.abs(endY - startY)
        if (movement < 12 && duration < 450) runFastInput("input tap $startX $startY")
        else runFastInput("input swipe $startX $startY $endX $endY ${duration.coerceIn(100L, 2_000L)}")
    }

    /**
     * Opens a live virtual USB mouse on the TV via `/dev/uhid` over raw ADB `exec:`.
     * Returns null cleanly if the TV ROM does not grant `shell` access to `/dev/uhid`.
     */
    fun openUhidMouseSession(): TvUhidMouseSession? {
        if (closedByUser || shellOverride != null) return null
        return try {
            val adb = activeClient()
            val stream = adb.open("exec:sh -c ${shellText(UHID_MOUSE_SHELL_SCRIPT)}")
            val session = TvUhidMouseSession.start(AdbUhidTransport(stream)) ?: return null
            runCatching { session.nudgeToRevealCursor() }
            lastActivityMs = System.currentTimeMillis()
            session
        } catch (_: Exception) {
            null
        }
    }

    /**
     * Best-effort software hover fallback when a TV ROM blocks `/dev/uhid`.
     */
    fun mouseMoveFallback(x: Int, y: Int) {
        if (x !in 0..16_384 || y !in 0..16_384) return
        runCatching { runFastInput("input mouse motionevent MOVE $x $y 2>/dev/null || true") }
    }

    fun screenshot(): ByteArray {
        fun captureOnce(adb: Kadb): ByteArray = adb.open("exec:screencap -p").use { stream ->
            val output = ByteArrayOutputStream(262_144)
            val buffer = ByteArray(65_536)
            while (true) {
                val count = stream.source.read(buffer)
                if (count < 0) break
                check(output.size() + count <= 24 * 1024 * 1024) { "The screenshot is too large." }
                output.write(buffer, 0, count)
            }
            output.toByteArray().also { bytes ->
                check(bytes.size >= 8 && bytes[0] == 0x89.toByte()) { "The TV did not return a PNG screenshot." }
                lastActivityMs = System.currentTimeMillis()
            }
        }
        val adb = activeClient()
        return try {
            captureOnce(adb)
        } catch (error: Exception) {
            if (!closedByUser && isConnectionLostError(error) &&
                synchronized(transportLock) { reconnectSocketLocked() }
            ) {
                captureOnce(activeClient())
            } else {
                throw error
            }
        }
    }

    /**
     * Reads the TV's active display dimensions via `wm size`, preferring Override size over Physical size.
     */
    fun readTvDisplaySize(): Pair<Int, Int>? {
        if (closedByUser) return null
        val out = runCatching { command("wm size 2>/dev/null").text }.getOrNull().orEmpty()
        return parseWmSizeOutput(out)
    }

    /**
     * Opens a dedicated raw binary ADB `exec:` stream (no PTY CRLF translation) for high-throughput
     * video streaming (e.g. `screenrecord --output-format=h264 -`). Returns null in test/closed modes.
     */
    fun openRawExecStream(commandLine: String): AdbStream? {
        if (closedByUser || shellOverride != null) return null
        val adb = activeClient()
        return try {
            adb.open("exec:$commandLine").also {
                lastActivityMs = System.currentTimeMillis()
            }
        } catch (error: Exception) {
            if (!closedByUser && isConnectionLostError(error) &&
                synchronized(transportLock) { reconnectSocketLocked() }
            ) {
                activeClient().open("exec:$commandLine").also {
                    lastActivityMs = System.currentTimeMillis()
                }
            } else {
                throw error
            }
        }
    }

    /**
     * Captures an uncompressed raw framebuffer via `exec:screencap` (without `-p` PNG compression).
     * Avoids slow CPU PNG encoding on Android TV boxes when H.264 streaming is unavailable.
     */
    fun rawScreenshot(): ByteArray {
        fun captureOnce(adb: Kadb): ByteArray = adb.open("exec:screencap").use { stream ->
            val output = ByteArrayOutputStream(1_048_576)
            val buffer = ByteArray(131_072)
            while (true) {
                val count = stream.source.read(buffer)
                if (count < 0) break
                check(output.size() + count <= 40 * 1024 * 1024) { "The raw frame is too large." }
                output.write(buffer, 0, count)
            }
            output.toByteArray().also { bytes ->
                check(bytes.size >= 16) { "The TV did not return a raw framebuffer." }
                lastActivityMs = System.currentTimeMillis()
            }
        }
        val adb = activeClient()
        return try {
            captureOnce(adb)
        } catch (error: Exception) {
            if (!closedByUser && isConnectionLostError(error) &&
                synchronized(transportLock) { reconnectSocketLocked() }
            ) {
                captureOnce(activeClient())
            } else {
                throw error
            }
        }
    }

    fun record(seconds: Int, output: File) {
        require(seconds in 5..30)
        val path = "/data/local/tmp/a4-record-${UUID.randomUUID()}.mp4"
        try {
            checked("screenrecord --time-limit $seconds ${shellText(path)} || screenrecord --bit-rate 4000000 --time-limit $seconds ${shellText(path)}")
            synchronized(transferLock) { activeClient().pull(output, path) }
            check(output.length() > 0) { "The TV did not create a recording." }
        } finally {
            runCatching { checked("rm -f ${shellText(path)}") }
        }
    }

    fun startScreenRecordProcess(commandLine: String, remotePath: String, errorLogPath: String): Int {
        val quotedOut = shellText(remotePath)
        val quotedErr = shellText(errorLogPath)
        val raw = checked(
            "rm -f $quotedOut $quotedErr; " +
                "($commandLine </dev/null >/dev/null 2>$quotedErr & printf '%s\n' \"\$!\")"
        )
        return raw.lineSequence().map(String::trim).firstNotNullOfOrNull { it.toIntOrNull() }
            ?: throw IOException("Could not start screenrecord on the TV.")
    }

    fun isRemoteProcessAlive(pid: Int): Boolean {
        if (pid <= 0) return false
        return command("kill -0 $pid 2>/dev/null").status == 0
    }

    fun stopScreenRecordProcess(pid: Int) {
        if (pid <= 0) return
        // SIGINT (-2) signals Android screenrecord to flush MediaMuxer and write the MP4 moov atom cleanly.
        command("kill -2 $pid 2>/dev/null || kill -15 $pid 2>/dev/null || true")
    }

    fun remoteFileSize(remotePath: String): Long {
        val out = command("stat -c %s ${shellText(remotePath)} 2>/dev/null || wc -c < ${shellText(remotePath)} 2>/dev/null || echo 0").text
        return out.trim().split(Regex("\\s+")).firstOrNull()?.toLongOrNull() ?: 0L
    }

    fun readRemoteErrorLog(errorLogPath: String): String =
        command("if [ -f ${shellText(errorLogPath)} ]; then head -c 400 ${shellText(errorLogPath)}; fi").text.trim()

    fun pullRemoteRecording(remotePath: String, output: File) {
        synchronized(transferLock) { activeClient().pull(output, remotePath) }
        check(output.length() > 0L) { "The TV did not produce a valid MP4 recording." }
    }

    fun cleanupRemotePaths(vararg paths: String) {
        val valid = paths.filter { it.isNotBlank() }
        if (valid.isEmpty()) return
        val quoted = valid.joinToString(" ") { shellText(it) }
        runCatching { command("rm -f $quoted") }
    }

    fun details() = checked("""
        echo __cpu
        grep '^cpu' /proc/stat
        echo __memory
        cat /proc/meminfo
        echo __disk
        df -Pk /data 2>/dev/null || df -k /data
        echo __network
        cat /proc/net/dev 2>/dev/null
        echo __uptime
        cat /proc/uptime
        echo __end
    """.trimIndent()).let(DeviceReading::parse)

    fun detailsAndNowPlaying(): Pair<DeviceReading, TvNowPlayingState> {
        val raw = checked("""
            echo __cpu
            grep '^cpu' /proc/stat
            echo __memory
            cat /proc/meminfo
            echo __disk
            df -Pk /data 2>/dev/null || df -k /data
            echo __network
            cat /proc/net/dev 2>/dev/null
            echo __uptime
            cat /proc/uptime
            echo __end
            echo __media
            dumpsys media_session 2>/dev/null | grep -E 'ownerPid=|package=|active=|state=PlaybackState|metadata:' | head -n 60 || true
            echo __volume
            cmd media_session volume --stream 3 --get 2>/dev/null || true
            dumpsys audio 2>/dev/null | grep -A 7 'STREAM_MUSIC:' | head -n 10 || true
        """.trimIndent())
        val mediaIdx = raw.indexOf("\n__media")
        val detailsPart = if (mediaIdx >= 0) raw.substring(0, mediaIdx) else raw
        val mediaPart = if (mediaIdx >= 0) raw.substring(mediaIdx + 1) else ""
        return DeviceReading.parse(detailsPart) to parseNowPlayingAndVolume(mediaPart)
    }

    fun processMemory(): MemoryBreakdown {
        val pss = parseProcessMemory(command("dumpsys meminfo").text)
        if (pss.isNotEmpty()) return MemoryBreakdown("PSS", pss)
        return MemoryBreakdown("RSS estimate", parseProcessRss(command("ps -A -o RSS,NAME").text))
    }

    fun processCpu(): CpuBreakdown {
        val cpuInfo = parseProcessCpuInfo(command("dumpsys cpuinfo 2>/dev/null || true").text)
        if (cpuInfo.isNotEmpty()) return CpuBreakdown("cpuinfo", cpuInfo)
        val topRaw = command("top -b -n 1 -o %CPU,ARGS 2>/dev/null || top -b -n 1 2>/dev/null || true").text
        return CpuBreakdown("top", parseTopCpu(topRaw))
    }

    fun connectedDevices(): ConnectedDevicesSnapshot {
        val raw = command("""
            echo __bt_bonded
            (dumpsys bluetooth_manager 2>/dev/null | grep -A 35 'Bonded devices:') 2>/dev/null || true
            echo __bt_conn
            (dumpsys bluetooth_manager 2>/dev/null | grep -A 12 'mInputDevices') 2>/dev/null || true
            dumpsys bluetooth_manager 2>/dev/null | grep -iE 'Connected devices|Active device|STATE_CONNECTED|state=Connected|mConnectionState|\(connected\)' | head -n 60 || true
            echo __audio_music
            (dumpsys audio 2>/dev/null | grep -A 14 'STREAM_MUSIC:') 2>/dev/null || true
            echo __audio_out
            dumpsys audio 2>/dev/null | grep -iE 'Devices:|mActiveDevice|AUDIO_DEVICE_OUT_' | head -n 40 || true
        """.trimIndent()).text

        val sections = mutableMapOf<String, StringBuilder>()
        var current = ""
        for (line in raw.lineSequence()) {
            val trimmed = line.trim()
            if (trimmed in setOf("__bt_bonded", "__bt_conn", "__audio_music", "__audio_out")) {
                current = trimmed
            } else if (current.isNotEmpty()) {
                sections.getOrPut(current) { StringBuilder() }.appendLine(line)
            }
        }
        return parseConnectedDevices(
            btBonded = sections["__bt_bonded"]?.toString().orEmpty(),
            btConn = sections["__bt_conn"]?.toString().orEmpty(),
            audioMusic = sections["__audio_music"]?.toString().orEmpty(),
            audioOut = sections["__audio_out"]?.toString().orEmpty()
        )
    }

    fun wifiSummary(): WifiSnapshot {
        val raw = command("(dumpsys wifi 2>/dev/null | grep -iE 'mWifiInfo|Link speed|linkSpeed|Frequency|freq|RSSI' | head -n 12; ip link show eth0 2>/dev/null || true)").text
        return parseWifiSnapshot(raw)
    }

    fun networkByApp(): List<AppTraffic> {
        val uidMap = parseUidPackages(command("pm list packages -U --user 0 2>/dev/null || true").text)
        val qtaguid = command("cat /proc/net/xt_qtaguid/stats 2>/dev/null || true").text
        val legacy = parseQtaguidTraffic(qtaguid, uidMap)
        if (legacy.isNotEmpty()) return legacy
        val netstats = command("dumpsys netstats --uid 2>/dev/null || dumpsys netstats 2>/dev/null || true").text
        return parseNetstatsUidTraffic(netstats, uidMap)
    }

    fun readDns(): List<String> {
        if (shellOverride != null) {
            return listOf("private_dns_mode", "private_dns_specifier").map {
                checked("settings get global $it").takeUnless { value -> value == "null" }.orEmpty()
            }
        }
        val raw = checked(
            "echo __mode; settings get global private_dns_mode 2>/dev/null || true; " +
                "echo __spec; settings get global private_dns_specifier 2>/dev/null || true"
        )
        var mode = ""
        var spec = ""
        var current = ""
        for (line in raw.lineSequence()) {
            val trimmed = line.trim()
            when (trimmed) {
                "__mode", "__spec" -> current = trimmed
                else -> if (trimmed.isNotEmpty() && trimmed != "null") {
                    if (current == "__mode" && mode.isEmpty()) mode = trimmed
                    else if (current == "__spec" && spec.isEmpty()) spec = trimmed
                }
            }
        }
        return listOf(mode, spec)
    }

    fun writeDns(values: List<String>) {
        require(values.size == 2)
        val previous = readDns()
        fun apply(settings: List<String>) {
            listOf("private_dns_mode", "private_dns_specifier").zip(settings).reversed().forEach { (key, value) ->
                if (value.isBlank()) checked("settings delete global $key")
                else checked("settings put global $key ${shellText(value)}")
            }
        }
        try {
            apply(values)
            check(readDns() == values) { "The TV did not apply the DNS settings." }
        } catch (error: Exception) {
            runCatching { apply(previous) }
            throw error
        }
    }

    fun homeOptions(): List<String> {
        val raw = command("cmd package query-activities --brief -a android.intent.action.MAIN -c android.intent.category.HOME 2>/dev/null || pm query-activities --brief -a android.intent.action.MAIN -c android.intent.category.HOME 2>/dev/null || true")
        return raw.text.lineSequence()
            .map(String::trim)
            .filter { it.matches(HOME_COMPONENT_REGEX) && !it.startsWith("android/") }
            .distinct()
            .toList()
    }

    internal fun homeLauncherEntries(rememberedDisabled: Collection<String> = emptyList()): List<HomeLauncherOption> {
        val enabledComponents = homeOptions()
        val enabledByPkg = linkedMapOf<String, String>()
        for (comp in enabledComponents) {
            val pkg = comp.substringBefore('/')
            enabledByPkg.putIfAbsent(pkg, comp)
        }

        val entries = mutableListOf<HomeLauncherOption>()
        for ((pkg, comp) in enabledByPkg) {
            entries += HomeLauncherOption(
                component = comp,
                packageName = pkg,
                enabled = true,
                isStockLauncher = isStockTvLauncherPackage(pkg)
            )
        }

        val disabledPkgs = runCatching { packages("-d") }.getOrDefault(emptySet())
        val disabledCandidates = (disabledPkgs.filter { isStockTvLauncherPackage(it) || it in KNOWN_THIRD_PARTY_TV_LAUNCHERS } +
            rememberedDisabled.map { it.substringBefore('/') }.filter { it in disabledPkgs })
            .distinct()
            .filter { it !in enabledByPkg && !isProtectedSettingsPackage(it) }

        for (pkg in disabledCandidates) {
            val savedComp = rememberedDisabled.firstOrNull { it.startsWith("$pkg/") }
            entries += HomeLauncherOption(
                component = savedComp ?: "$pkg/.MainActivity",
                packageName = pkg,
                enabled = false,
                isStockLauncher = isStockTvLauncherPackage(pkg)
            )
        }

        return entries.sortedWith(
            compareBy<HomeLauncherOption>(
                { isProtectedSettingsPackage(it.packageName) },
                { !it.enabled },
                { it.packageName }
            )
        )
    }

    fun activeHomeActivity(): String? {
        val resolved = command("cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.HOME 2>/dev/null || true")
            .text.lineSequence()
            .map(String::trim)
            .lastOrNull { it.matches(HOME_COMPONENT_REGEX) }
            ?.takeUnless { it.startsWith("android/") }
        if (resolved != null) return resolved

        val roleHolder = command("cmd role get-role-holders --user 0 android.app.role.HOME 2>/dev/null || true")
            .text.lineSequence()
            .map(String::trim)
            .firstOrNull { it.matches(PACKAGE_NAME_REGEX) }
        return roleHolder?.let { pkg ->
            homeOptions().firstOrNull { it.startsWith("$pkg/") } ?: "$pkg/.MainActivity"
        }
    }

    internal fun setHomeActivityDetailed(
        component: String,
        disableCompetingStock: Boolean = false
    ): HomeSwitchResult {
        require(component.matches(HOME_COMPONENT_REGEX)) { "Invalid launcher component." }
        val targetPkg = packageId(component.substringBefore('/'))

        // 1. Always re-enable the target launcher first so restoring a previously disabled launcher works seamlessly.
        command("pm enable --user 0 $targetPkg 2>&1 || true")
        invalidatePackageCache()
        val enabledOptions = homeOptions()
        val resolvedComponent = enabledOptions.firstOrNull { it.equals(component, ignoreCase = false) }
            ?: enabledOptions.firstOrNull { it.startsWith("$targetPkg/") }
            ?: component
        val safeComp = shellText(resolvedComponent)

        val previousActivePkg = activeHomeActivity()?.substringBefore('/')
        fun applyRoleAndPackageSwitch() {
            // Android 10–15 RoleManager owns android.app.role.HOME
            command("cmd role set-bypassing-role-qualification true 2>/dev/null || true")
            command("cmd role add-role-holder --user 0 android.app.role.HOME $targetPkg 2>&1 || true")
            val holders = command("cmd role get-role-holders --user 0 android.app.role.HOME 2>/dev/null || true")
                .text.lineSequence().map(String::trim).filter { it.matches(PACKAGE_NAME_REGEX) }.toList()
            if (targetPkg in holders) {
                for (other in holders) {
                    if (other != targetPkg) {
                        command("cmd role remove-role-holder --user 0 android.app.role.HOME $other 2>/dev/null || true")
                    }
                }
            }
            if (previousActivePkg != null && previousActivePkg != targetPkg && previousActivePkg.matches(PACKAGE_NAME_REGEX)) {
                command("pm clear-package-preferred-activities $previousActivePkg 2>/dev/null || true")
            }
            val pkgRes = command("cmd package set-home-activity --user 0 $safeComp 2>&1")
            if (pkgRes.status != 0 || isHomeCommandFailure(pkgRes.text)) {
                val fallback1 = command("cmd package set-home-activity $safeComp 2>&1")
                if (fallback1.status != 0 || isHomeCommandFailure(fallback1.text)) {
                    val fallback2 = command("pm set-home-activity --user 0 $safeComp 2>&1")
                    if (fallback2.status != 0 || isHomeCommandFailure(fallback2.text)) {
                        command("pm set-home-activity $safeComp 2>&1 || true")
                    }
                }
            }
        }

        fun launchNewHome() {
            command("am start --user 0 -a android.intent.action.MAIN -c android.intent.category.HOME -n $safeComp 2>/dev/null || am start -a android.intent.action.MAIN -c android.intent.category.HOME 2>/dev/null || input keyevent 3 2>/dev/null || true")
        }

        applyRoleAndPackageSwitch()
        val afterStandard = activeHomeActivity()
        if (afterStandard?.substringBefore('/').equals(targetPkg, ignoreCase = true)) {
            launchNewHome()
            return HomeSwitchResult(
                status = HomeSwitchStatus.APPLIED,
                activeAfter = afterStandard
            )
        }

        // 2. Android TV / Google TV stock launchers often hold locked system HOME priority.
        val afterPkg = afterStandard?.substringBefore('/')
        val currentEnabledPkgs = homeOptions().map { it.substringBefore('/') }.distinct()
        val competingBlockers = currentEnabledPkgs.filter { pkg ->
            pkg != targetPkg &&
                !isProtectedSettingsPackage(pkg) &&
                (pkg == afterPkg || isStockTvLauncherPackage(pkg))
        }

        if (!disableCompetingStock) {
            if (competingBlockers.isNotEmpty() && !isProtectedSettingsPackage(targetPkg)) {
                return HomeSwitchResult(
                    status = HomeSwitchStatus.NEEDS_STOCK_DISABLE,
                    activeAfter = afterStandard,
                    blockingPackages = competingBlockers,
                    detail = "TV ROM kept ${competingBlockers.joinToString(", ")} as default Home."
                )
            }
            runCatching { homeSettings() }
            return HomeSwitchResult(
                status = HomeSwitchStatus.OPENED_HOME_SETTINGS,
                activeAfter = afterStandard
            )
        }

        // 3. Confirmed override: verify target is still enabled, disable competing stock launcher(s) for user 0, and re-apply.
        val targetStillEnabled = homeOptions().any { it.startsWith("$targetPkg/") }
        val disabledList = mutableListOf<String>()
        if (targetStillEnabled && !isProtectedSettingsPackage(targetPkg)) {
            for (blocker in competingBlockers) {
                val safeBlocker = packageId(blocker)
                val dis = command("pm disable-user --user 0 $safeBlocker 2>&1")
                if (dis.status == 0 && !isHomeCommandFailure(dis.text)) {
                    disabledList += safeBlocker
                } else {
                    val hidden = command("pm hide --user 0 $safeBlocker 2>&1")
                    if (hidden.status == 0 && !isHomeCommandFailure(hidden.text)) {
                        disabledList += safeBlocker
                    }
                }
            }
            if (disabledList.isNotEmpty()) {
                invalidatePackageCache()
            }
        }

        applyRoleAndPackageSwitch()
        val afterOverride = activeHomeActivity()
        val remainingNonSettings = homeOptions().map { it.substringBefore('/') }.distinct()
            .filter { !isProtectedSettingsPackage(it) }
        val succeeded = afterOverride?.substringBefore('/').equals(targetPkg, ignoreCase = true) ||
            (disabledList.isNotEmpty() && remainingNonSettings == listOf(targetPkg))

        if (succeeded) {
            launchNewHome()
            return HomeSwitchResult(
                status = HomeSwitchStatus.APPLIED,
                activeAfter = afterOverride ?: resolvedComponent,
                disabledPackages = disabledList
            )
        }

        runCatching { homeSettings() }
        return HomeSwitchResult(
            status = HomeSwitchStatus.OPENED_HOME_SETTINGS,
            activeAfter = afterOverride,
            blockingPackages = competingBlockers,
            disabledPackages = disabledList
        )
    }

    fun setHomeActivity(component: String): Boolean {
        val result = setHomeActivityDetailed(component, disableCompetingStock = false)
        if (result.status == HomeSwitchStatus.APPLIED) return true
        if (result.status == HomeSwitchStatus.NEEDS_STOCK_DISABLE) {
            runCatching { homeSettings() }
        }
        return false
    }

    fun restart() {
        synchronized(transportLock) { activeClient().open("reboot:").close() }
    }

    fun homeSettings() {
        val intents = listOf(
            "am start -a android.settings.HOME_SETTINGS 2>&1",
            "am start -a android.settings.MANAGE_DEFAULT_APPS_SETTINGS 2>&1",
            "am start -a android.settings.APPLICATION_SETTINGS 2>&1",
            "am start -a android.settings.SETTINGS 2>&1"
        )
        for (cmd in intents) {
            val res = command(cmd)
            if (res.status == 0 && !res.text.contains("Error", ignoreCase = true) && !res.text.contains("Exception", ignoreCase = true)) {
                return
            }
        }
        checked("am start -a android.settings.SETTINGS")
    }

    fun openUrl(url: String, targetPackage: String? = null) {
        val safeUrl = extractShareableUrl(url) ?: throw IllegalArgumentException("Enter a valid http:// or https:// URL.")
        val pkg = targetPackage?.takeIf { it.isNotBlank() }?.let(::packageId)
        if (pkg != null) {
            val targeted = command("am start --user 0 -a android.intent.action.VIEW -d ${shellText(safeUrl)} -p $pkg 2>&1")
            if (targeted.status == 0 && !targeted.text.contains("Error:", ignoreCase = true)) return
        }
        checked("am start --user 0 -a android.intent.action.VIEW -d ${shellText(safeUrl)}")
    }

    fun putTvToSleep(action: SleepTimerAction) {
        when (action) {
            SleepTimerAction.PAUSE_ONLY -> {
                key(127) // KEYCODE_MEDIA_PAUSE
            }
            SleepTimerAction.SLEEP_ONLY -> {
                if (command("input keyevent 223").status != 0) key(26)
            }
            SleepTimerAction.PAUSE_AND_SLEEP -> {
                runCatching { key(127) }
                if (command("input keyevent 223").status != 0) key(26)
            }
        }
    }

    fun setMediaVolumePercent(percent: Int) {
        val clamped = percent.coerceIn(0, 100)
        val raw = command("cmd media_session volume --stream 3 --get 2>/dev/null || dumpsys audio 2>/dev/null | grep -A 8 'STREAM_MUSIC:' || true").text
        val maxVol = parseMaxMusicVolume(raw)
        val targetIndex = ((clamped / 100.0) * maxVol).toInt().coerceIn(0, maxVol)
        val res = command("cmd media_session volume --stream 3 --set $targetIndex 2>&1")
        if (res.status != 0 || res.text.contains("Error", ignoreCase = true)) {
            command("media volume --stream 3 --set $targetIndex 2>/dev/null || true")
        }
    }

    fun readDisplayScreensaverState(): TvDisplayState {
        val raw = command("""
            echo __saver_comp
            settings get secure screensaver_components 2>/dev/null || true
            echo __saver_en
            settings get secure screensaver_enabled 2>/dev/null || true
            echo __timeout
            settings get system screen_off_timeout 2>/dev/null || true
            echo __stay_awake
            settings get global stay_on_while_plugged_in 2>/dev/null || true
            echo __hdmi_cec
            settings get global hdmi_control_enabled 2>/dev/null || true
            echo __dreams
            pm query-services --components -a android.service.dreams.DreamService 2>/dev/null || cmd package query-services --brief -a android.service.dreams.DreamService 2>/dev/null || true
            echo __wm_size
            wm size 2>/dev/null || true
            echo __wm_density
            wm density 2>/dev/null || true
            echo __display_mode
            dumpsys display 2>/dev/null | grep -iE 'mBaseDisplayInfo|mActiveMode|DisplayModeRecord|renderFrameRate|fps=|refreshRate' | head -n 12 || true
        """.trimIndent()).text
        return parseTvDisplayState(raw)
    }

    fun setScreensaverComponent(component: String) {
        require(component.matches(Regex("[A-Za-z0-9_.]+/[A-Za-z0-9_.$]+"))) { "Invalid screensaver component." }
        checked("settings put secure screensaver_enabled 1")
        checked("settings put secure screensaver_activate_on_sleep 1")
        checked("settings put secure screensaver_components ${shellText(component)}")
    }

    fun setScreensaverTimeoutMs(timeoutMs: Long) {
        require(timeoutMs in 15_000L..2_147_483_647L) { "Invalid timeout value." }
        checked("settings put system screen_off_timeout $timeoutMs")
    }

    fun setStayAwake(enabled: Boolean) {
        checked("settings put global stay_on_while_plugged_in ${if (enabled) 3 else 0}")
    }

    fun setHdmiCecEnabled(enabled: Boolean) {
        checked("settings put global hdmi_control_enabled ${if (enabled) 1 else 0}")
    }

    fun startScreensaverNow() {
        val primary = command("cmd dreams start-dreaming 2>&1")
        if (primary.status == 0 && !primary.text.contains("Error", ignoreCase = true) && !primary.text.contains("Unknown", ignoreCase = true)) {
            return
        }
        val fallback = command("am start --user 0 -n com.android.systemui/.Somnambulator 2>&1")
        if (fallback.status != 0 || fallback.text.contains("Error", ignoreCase = true)) {
            checked("am start --user 0 -a android.intent.action.MAIN -c android.intent.category.DEFAULT -n com.android.systemui/.Somnambulator")
        }
    }

    fun readLogcat(minLevel: LogcatLevel, maxLines: Int = 250): String {
        val count = maxLines.coerceIn(50, 500)
        return command("logcat -d -t $count -v time ${minLevel.filterSpec} 2>&1 || true").text
    }

    fun clearLogcat() {
        checked("logcat -c")
    }

    fun readMacAddress(): String? {
        val hostEscaped = address.host.replace("'", "")
        val raw = command("""
            echo __active
            ip -o addr show 2>/dev/null | grep -F '$hostEscaped' | head -n 2 || true
            echo __iplink
            ip -o link show 2>/dev/null || true
            echo __eth
            cat /sys/class/net/eth0/address 2>/dev/null || true
            echo __wlan
            cat /sys/class/net/wlan0/address 2>/dev/null || true
            echo __cmdwifi
            cmd wifi status 2>/dev/null | grep -iE 'mac|address' | head -n 6 || true
            echo __dumpsys_wifi
            dumpsys wifi 2>/dev/null | grep -iE 'mWifiInfo|MAC:|macAddress|HardwareAddress|FactoryMac|mMacAddress' | head -n 14 || true
            echo __dumpsys_eth
            dumpsys ethernet 2>/dev/null | grep -iE 'hwAddr|mac|eth' | head -n 8 || true
            echo __ifconfig_eth
            ifconfig eth0 2>/dev/null | head -n 3 || true
            echo __ifconfig_wlan
            ifconfig wlan0 2>/dev/null | head -n 3 || true
            echo __props
            getprop ro.boot.wifimacaddr 2>/dev/null || true
            getprop ro.boot.mac 2>/dev/null || true
            getprop persist.vendor.wifi.mac 2>/dev/null || true
            getprop ro.mac 2>/dev/null || true
        """.trimIndent()).text
        return parseTvMacAddress(raw)
    }

    fun readBluetoothIdentity(): TvBluetoothIdentity {
        val raw = command("""
            echo __bt_addr
            settings get secure bluetooth_address 2>/dev/null || true
            echo __bt_name
            settings get secure bluetooth_name 2>/dev/null || true
            echo __bt_dump
            dumpsys bluetooth_manager 2>/dev/null | grep -iE '^[[:space:]]*(enabled|state|address|name):' | head -n 14 || true
        """.trimIndent()).text
        return parseTvBluetoothIdentity(raw)
    }

    fun ensureBluetoothEnabledAndOpenPairing(openAccessoryScreen: Boolean = true): Boolean {
        command("svc bluetooth enable 2>/dev/null || true")
        if (!openAccessoryScreen) return true
        val candidates = listOf(
            "am start -a android.settings.BLUETOOTH_SETTINGS 2>&1",
            "am start -n com.android.tv.settings/.accessories.AddAccessoryActivity 2>&1",
            "am start -n com.android.tv.settings/.accessories.AccessoriesActivity 2>&1",
            "am start -n com.android.tv.settings/.connectivity.BluetoothActivity 2>&1",
            "am start -n 'com.android.settings/.Settings\$BluetoothSettingsActivity' 2>&1",
            "am start -n com.android.settings/.bluetooth.BluetoothSettings 2>&1",
            "am start -a android.settings.SETTINGS 2>&1"
        )
        for (cmd in candidates) {
            val res = runCatching { command(cmd) }.getOrNull() ?: continue
            if (isAmStartSuccessful(res.text)) {
                return true
            }
        }
        return false
    }

    fun powerOff() {
        val primary = command("reboot -p 2>&1 || true")
        if (primary.status != 0 || primary.text.contains("Permission denied", ignoreCase = true)) {
            command("svc power shutdown 2>&1 || true")
        }
    }

    fun rebootToMode(mode: String) {
        require(mode in setOf("recovery", "bootloader")) { "Unsupported reboot mode." }
        synchronized(transportLock) { activeClient().open("reboot:$mode").close() }
    }

    fun readNowPlayingAndVolume(): TvNowPlayingState {
        val raw = command("""
            echo __media
            dumpsys media_session 2>/dev/null | grep -E 'ownerPid=|package=|active=|state=PlaybackState|metadata:' | head -n 60 || true
            echo __volume
            cmd media_session volume --stream 3 --get 2>/dev/null || true
            dumpsys audio 2>/dev/null | grep -A 7 'STREAM_MUSIC:' | head -n 10 || true
        """.trimIndent()).text
        return parseNowPlayingAndVolume(raw)
    }

    fun setMediaVolumeIndex(index: Int) {
        val safe = index.coerceIn(0, 100)
        command("cmd media_session volume --stream 3 --set $safe 2>/dev/null || media volume --stream 3 --set $safe 2>/dev/null || true")
    }

    fun readHdmiInputs(): List<TvHdmiInput> {
        val raw = command("""
            dumpsys tv_input 2>/dev/null | grep -iE 'TvInputInfo\{|mLabel|customLabel|portId|hdmiPortId|INPUT_STATE_|state=|isConnected|/HW[0-9]' | head -n 160 || true
            dumpsys hdmi_control 2>/dev/null | grep -iE 'port_id|display_name|osd_name' | head -n 40 || true
        """.trimIndent()).text
        return parseTvHdmiInputs(raw)
    }

    fun switchHdmiInput(input: TvHdmiInput) {
        switchHdmiInputById(input.id)
    }

    fun switchHdmiInputById(inputId: String) {
        val trimmed = inputId.trim()
        require(trimmed.matches(Regex("[A-Za-z0-9._/$:+-]{3,160}"))) { "Invalid TV input ID." }
        val encoded = java.net.URLEncoder.encode(trimmed, "UTF-8")
        val uri = "content://android.media.tv/passthrough/$encoded"
        val res = command("am start --user 0 -a android.intent.action.VIEW -d ${shellText(uri)} 2>&1")
        if (res.status != 0 || res.text.contains("Error:", ignoreCase = true)) {
            key(178) // Fallback to TV Input menu
        }
    }

    fun pasteClipboardText(text: String): String {
        val setClip = command("cmd clipboard set-text ${shellText(text)} 2>&1")
        if (setClip.status == 0 && !setClip.text.contains("Unknown", ignoreCase = true) &&
            !setClip.text.contains("Error", ignoreCase = true) && !setClip.text.contains("Can't find", ignoreCase = true)
        ) {
            key(279) // KEYCODE_PASTE
            return "clipboard paste"
        }
        val cmds = buildSafeInputTextCommands(text)
        for (cmd in cmds) {
            checked(cmd)
        }
        return "keyboard input"
    }

    fun readTvClipboard(): String? {
        val primary = command("cmd clipboard get-text 2>&1").text
        parseTvClipboardOutput(primary)?.let { return it }
        val fallback = command("service call clipboard 2 i32 1 2>&1 || true").text
        return parseTvClipboardOutput(fallback)
    }

    fun readStorageBreakdown(): TvStorageBreakdown {
        val raw = command("""
            echo __diskstats
            dumpsys diskstats 2>/dev/null | grep -E '^(Package Names:|App Sizes:|App Data Sizes:|Cache Sizes:)' || true
            echo __folders
            du -sk /sdcard/* 2>/dev/null | head -n 40 || true
        """.trimIndent()).text
        return parseStorageBreakdown(raw)
    }

    fun readAppUsageStats(
        window: UsageWindow,
        userPackages: Set<String> = emptySet(),
        installedPackages: Set<String> = emptySet()
    ): TvUsageSnapshot {
        val raw = command("""
            echo __stats
            dumpsys usagestats 2>/dev/null | grep -E '^user=|In-memory (daily|weekly|monthly|yearly) stats|timeRange=|package=.*(totalTime|totalTimeUsed)' | head -n 900 || true
            echo __events
            dumpsys usagestats 2>/dev/null | grep -E 'type=(MOVE_TO_FOREGROUND|ACTIVITY_RESUMED)' | tail -n 300 || true
        """.trimIndent()).text
        return parseUsageStatsOutput(raw, window, userPackages, installedPackages)
    }

    fun readBluetoothAudioState(): BluetoothAudioState {
        val devices = runCatching { connectedDevices() }.getOrDefault(ConnectedDevicesSnapshot(emptyList(), "TV Speakers"))
        val media = runCatching { readNowPlayingAndVolume() }.getOrDefault(TvNowPlayingState())
        val raw = command("""
            echo __bt_on
            settings get global bluetooth_on 2>/dev/null || true
            echo __cc
            settings get secure accessibility_captioning_enabled 2>/dev/null || true
        """.trimIndent()).text
        return parseBluetoothAudioState(raw, devices, media)
    }

    fun setBluetoothAdapterEnabled(enabled: Boolean) {
        val verb = if (enabled) "enable" else "disable"
        val res = command("cmd bluetooth_manager $verb 2>&1 || svc bluetooth $verb 2>&1")
        if (res.status != 0) {
            command("settings put global bluetooth_on ${if (enabled) 1 else 0} 2>/dev/null || true")
        }
    }

    fun toggleBluetoothDeviceConnection(mac: String, connect: Boolean): Boolean {
        val clean = normalizeMacAddress(mac) ?: throw IllegalArgumentException("Invalid Bluetooth MAC address.")
        val verb = if (connect) "connect" else "disconnect"
        val res = command("cmd bluetooth_manager $verb $clean 2>&1")
        val failed = res.status != 0 ||
            res.text.contains("Unknown", ignoreCase = true) ||
            res.text.contains("not found", ignoreCase = true) ||
            res.text.contains("Error", ignoreCase = true) ||
            res.text.contains("Exception", ignoreCase = true)
        if (!failed) return true
        // Older Android TV firmware (e.g. Android TV 9/10) restricts CLI BT connect — open TV Bluetooth Settings cleanly
        command("am start --user 0 -a android.settings.BLUETOOTH_SETTINGS 2>/dev/null || am start --user 0 -a android.settings.SETTINGS 2>/dev/null || true")
        return false
    }

    fun openTvBluetoothSettings() {
        command("am start --user 0 -a android.settings.BLUETOOTH_SETTINGS 2>/dev/null || am start --user 0 -a android.settings.SETTINGS 2>/dev/null || true")
    }

    fun setClosedCaptionsEnabled(enabled: Boolean) {
        checked("settings put secure accessibility_captioning_enabled ${if (enabled) 1 else 0}")
    }

    fun readPerformanceTweaksState(): TvPerformanceState {
        val raw = command("""
            echo __bg_limit
            settings get global background_process_limit 2>/dev/null || true
            echo __font_scale
            settings get system font_scale 2>/dev/null || true
            echo __density
            wm density 2>/dev/null || true
            echo __frame_rate
            settings get global match_content_frame_rate 2>/dev/null || true
            echo __anims
            settings get global window_animation_scale 2>/dev/null || true
            settings get global transition_animation_scale 2>/dev/null || true
            settings get global animator_duration_scale 2>/dev/null || true
            echo __mem
            grep -E '^(MemTotal|MemAvailable):' /proc/meminfo 2>/dev/null || true
        """.trimIndent()).text
        return parsePerformanceTweaksState(raw)
    }

    fun setBackgroundProcessLimit(limit: Int) {
        require(limit in -1..4) { "Background process limit must be between Standard (-1) and 4." }
        checked("settings put global background_process_limit $limit")
        command("am set-process-limit $limit 2>/dev/null || true")
    }

    fun setFontScale(scale: Float) {
        require(scale in 0.8f..1.4f) { "Font scale must be between 0.80 and 1.40." }
        val formatted = String.format(java.util.Locale.US, "%.2f", scale)
        checked("settings put system font_scale $formatted")
    }

    fun setDisplayDensity(dpi: Int?) {
        if (dpi == null) {
            checked("wm density reset")
        } else {
            require(dpi in 160..640) { "Display density must be between 160 and 640 dpi." }
            checked("wm density $dpi")
        }
    }

    fun setMatchContentFrameRate(mode: Int) {
        require(mode in 0..2) { "Frame rate match mode must be 0, 1, or 2." }
        checked("settings put global match_content_frame_rate $mode")
    }

    fun trimBackgroundAppsAndCaches(): RamTrimResult {
        val before = runCatching { details() }.getOrNull()
        command("am kill-all 2>/dev/null || true; pm trim-caches 512M 2>/dev/null || true")
        Thread.sleep(350)
        val after = runCatching { details() }.getOrNull()
        val beforeAvail = before?.ramAvailable ?: 0L
        val afterAvail = after?.ramAvailable ?: beforeAvail
        val freed = (afterAvail - beforeAvail).coerceAtLeast(0L)
        return RamTrimResult(
            freedBytes = freed,
            availableAfterBytes = afterAvail,
            totalRamBytes = after?.ramTotal ?: before?.ramTotal ?: 0L
        )
    }

    fun runNetworkDiagnostics(): TvNetworkDiagnostics {
        val wifi = runCatching { wifiSummary() }.getOrNull()
        val dns = runCatching { readDns() }.getOrDefault(listOf("", ""))
        val raw = command("""
            gw=${'$'}(ip route show default 2>/dev/null | awk '/default/ {print ${'$'}3; exit}')
            echo "__gw:${'$'}gw"
            echo __gw_ping
            if [ -n "${'$'}gw" ]; then ping -c 4 -W 2 "${'$'}gw" 2>&1 || true; fi
            echo __inet_ping
            ping -c 4 -W 2 1.1.1.1 2>&1 || true
            echo __dns_ping
            t0=${'$'}(date +%s%3N 2>/dev/null || echo 0)
            ping -c 1 -W 3 dns.google 2>&1 || true
            t1=${'$'}(date +%s%3N 2>/dev/null || echo 0)
            echo "__dns_ms:${'$'}t0:${'$'}t1"
        """.trimIndent()).text
        val dnsLabel = when {
            dns.getOrElse(0) { "" }.equals("hostname", true) && dns.getOrElse(1) { "" }.isNotBlank() -> dns[1]
            dns.getOrElse(0) { "" }.equals("off", true) -> "Off"
            else -> "Automatic"
        }
        return parseNetworkDiagnostics(raw, wifi, dnsLabel)
    }

    fun openStreamOnTv(url: String, mimeType: String, targetPackage: String? = null) {
        val safeUrl = extractShareableUrl(url) ?: throw IllegalArgumentException("Invalid local stream URL.")
        val safeMime = mimeType.trim().takeIf { it.matches(Regex("""[A-Za-z0-9.+_-]+/[A-Za-z0-9.+_*-]+""")) } ?: "video/*"
        val pkg = targetPackage?.takeIf { it.isNotBlank() }?.let(::packageId)
        if (pkg != null) {
            val targeted = command("am start --user 0 -a android.intent.action.VIEW -d ${shellText(safeUrl)} -t ${shellText(safeMime)} -p $pkg 2>&1")
            if (targeted.status == 0 && !targeted.text.contains("Error:", ignoreCase = true)) return
        }
        val typed = command("am start --user 0 -a android.intent.action.VIEW -d ${shellText(safeUrl)} -t ${shellText(safeMime)} 2>&1")
        if (typed.status != 0 || typed.text.contains("Error:", ignoreCase = true)) {
            checked("am start --user 0 -a android.intent.action.VIEW -d ${shellText(safeUrl)}")
        }
    }

    fun readBootAndBackgroundEntries(): List<BootAppEntry> {
        val installedList = installed()
        val protection = runCatching { cleanupProtection() }.getOrDefault(CleanupProtection())
        val raw = command("""
            echo __boot_receivers
            cmd package query-receivers --brief --user 0 -a android.intent.action.BOOT_COMPLETED 2>/dev/null || dumpsys package 2>/dev/null | grep -A 80 'android.intent.action.BOOT_COMPLETED:' | head -n 90 || true
            echo __restricted_any
            cmd appops query-op --user 0 RUN_ANY_IN_BACKGROUND ignore 2>/dev/null || true
            echo __restricted_bg
            cmd appops query-op --user 0 RUN_IN_BACKGROUND ignore 2>/dev/null || true
        """.trimIndent()).text
        return parseBootAndBackgroundState(raw, installedList, protection)
    }

    fun setAppBackgroundRestricted(pkg: String, restricted: Boolean) {
        val safe = packageId(pkg)
        val mode = if (restricted) "ignore" else "allow"
        command("cmd appops set --user 0 $safe RUN_ANY_IN_BACKGROUND $mode 2>/dev/null || true")
        command("cmd appops set --user 0 $safe RUN_IN_BACKGROUND $mode 2>/dev/null || true")
        command("cmd appops set --user 0 $safe BOOT_COMPLETED $mode 2>/dev/null || true")
        if (restricted) {
            runCatching { forceStop(safe) }
        }
    }

    fun readThermalAndFpsSnapshot(): ThermalFpsSnapshot {
        val raw = command("""
            echo __thermal
            for z in /sys/class/thermal/thermal_zone*; do
                if [ -r "${'$'}z/temp" ]; then
                    t=${'$'}(cat "${'$'}z/type" 2>/dev/null || basename "${'$'}z")
                    v=${'$'}(cat "${'$'}z/temp" 2>/dev/null || true)
                    echo "${'$'}t|${'$'}v"
                fi
            done 2>/dev/null | head -n 12 || true
            echo __thermal_status
            dumpsys thermalservice 2>/dev/null | grep -iE 'Thermal Status|Current Status|mStatus' | head -n 6 || true
            echo __top_pkg
            top_p=${'$'}(dumpsys activity activities 2>/dev/null | grep -E 'mResumedActivity|topResumedActivity' | grep -oE '[A-Za-z0-9_]+(\.[A-Za-z0-9_]+)+/' | head -n 1 | tr -d '/')
            if [ -z "${'$'}top_p" ]; then
                top_p=${'$'}(dumpsys window displays 2>/dev/null | grep -E 'mCurrentFocus|mFocusedApp' | grep -oE '[A-Za-z0-9_]+(\.[A-Za-z0-9_]+)+/' | grep -v 'com\.android\.systemui/' | head -n 1 | tr -d '/')
            fi
            echo "${'$'}top_p"
            echo __gfx
            if [ -n "${'$'}top_p" ]; then dumpsys gfxinfo "${'$'}top_p" 2>/dev/null | grep -iE 'Total frames rendered|Janky frames|95th percentile' | head -n 6 || true; fi
            echo __refresh_hud
            settings get system show_refresh_rate 2>/dev/null || true
            echo __gpu_hud
            getprop debug.hwui.profile 2>/dev/null || true
        """.trimIndent()).text
        return parseThermalAndFpsSnapshot(raw)
    }

    fun setRefreshRateOverlay(enabled: Boolean): Boolean {
        val v = if (enabled) 1 else 0
        command("settings put system show_refresh_rate $v 2>/dev/null || true")
        val sf = command("service call SurfaceFlinger 1034 i32 $v 2>&1")
        return sf.status == 0 && !sf.text.contains("Permission Denial", ignoreCase = true) && !sf.text.contains("Error", ignoreCase = true)
    }

    fun setGpuProfileBarsOverlay(enabled: Boolean) {
        val v = if (enabled) "visual_bars" else "false"
        command("setprop debug.hwui.profile $v 2>/dev/null || true")
        command("service call activity 1599295570 2>/dev/null || true")
    }

    fun readTvWifiManagerState(): TvWifiManagerState {
        val summary = runCatching { wifiSummary() }.getOrNull()
        val raw = command("""
            echo __wifi_on
            settings get global wifi_on 2>/dev/null || true
            echo __ssid
            dumpsys wifi 2>/dev/null | grep -E 'mWifiInfo|SSID:' | head -n 8 || true
            echo __saved
            cmd wifi list-networks 2>/dev/null || dumpsys wifi 2>/dev/null | grep -E 'ID: [0-9]+ SSID:' | head -n 25 || true
            echo __scan
            cmd wifi list-scan-results 2>/dev/null | head -n 25 || true
        """.trimIndent()).text
        return parseTvWifiManagerState(raw, summary)
    }

    fun scanTvWifiNetworks() {
        command("cmd wifi start-scan 2>/dev/null || true")
        Thread.sleep(1200)
    }

    fun connectTvWifiNetwork(ssid: String, securityType: String, password: String): Boolean {
        require(ssid.isNotBlank() && ssid.length <= 64 && '\u0000' !in ssid) { "Enter a valid Wi-Fi network name." }
        val sec = when (securityType.lowercase()) {
            "wpa3" -> "wpa3"
            "open" -> "open"
            else -> "wpa2"
        }
        val cmdLine = if (sec == "open") {
            "cmd wifi connect-network ${shellText(ssid)} open 2>&1"
        } else {
            "cmd wifi connect-network ${shellText(ssid)} $sec ${shellText(password)} 2>&1"
        }
        val res = command(cmdLine)
        val ok = res.status == 0 && !res.text.contains("Unknown", true) &&
            !res.text.contains("Error", true) && !res.text.contains("Can't find", true) &&
            !res.text.contains("Exception", true)
        if (ok) return true
        // Fallback for Android TV 9/10 firmware: copy password to TV clipboard and open Wi-Fi settings
        if (password.isNotBlank()) {
            runCatching { command("cmd clipboard set-text ${shellText(password)} 2>/dev/null || true") }
        }
        openTvWifiSettings()
        return false
    }

    fun forgetTvWifiNetwork(networkId: Int) {
        require(networkId >= 0) { "Invalid Wi-Fi network ID." }
        val res = command("cmd wifi forget-network $networkId 2>&1")
        if (res.status != 0 || res.text.contains("Unknown", true) || res.text.contains("Error", true)) {
            openTvWifiSettings()
        }
    }

    fun openTvWifiSettings() {
        command("am start --user 0 -a android.settings.WIFI_SETTINGS 2>/dev/null || am start --user 0 -a android.settings.SETTINGS 2>/dev/null || true")
    }

    fun readTvSecurityAudit(): TvSecurityAuditReport {
        val userPkgs = runCatching { userPackages() }.getOrDefault(emptySet())
        val runtimeScript = userPkgs.take(35).joinToString("; ") { pkg ->
            val id = packageId(pkg)
            "echo 'PKG:$id'; dumpsys package $id 2>/dev/null | grep -E '(RECORD_AUDIO|CAMERA|ACCESS_FINE_LOCATION): granted=true' || true"
        }
        val raw = command("""
            echo __adb_sec
            getprop ro.adb.secure 2>/dev/null || true
            echo __patch
            getprop ro.build.version.security_patch 2>/dev/null || true
            echo __selinux
            getenforce 2>/dev/null || true
            echo __dns_mode
            settings get global private_dns_mode 2>/dev/null || true
            echo __dns_host
            settings get global private_dns_specifier 2>/dev/null || true
            echo __a11y
            settings get secure enabled_accessibility_services 2>/dev/null || true
            echo __op_overlay
            cmd appops query-op --user 0 SYSTEM_ALERT_WINDOW allow 2>/dev/null || true
            echo __op_install
            cmd appops query-op --user 0 REQUEST_INSTALL_PACKAGES allow 2>/dev/null || true
            echo __runtime
            $runtimeScript
        """.trimIndent()).text
        return parseSecurityAuditReport(raw, userPkgs)
    }

    fun revokeRiskyAppGrant(grant: RiskyAppGrant) {
        val safe = packageId(grant.packageName)
        if (grant.kind.revokeType == "appops") {
            checked("cmd appops set --user 0 $safe ${grant.kind.targetName} ignore")
        } else {
            checked("pm revoke --user 0 $safe ${grant.kind.targetName}")
        }
    }

    fun capturePhysicalRemoteKeys(seconds: Int = 6): List<CapturedRemoteEvent> {
        val sec = seconds.coerceIn(2, 12)
        val raw = command("timeout $sec getevent -lt 2>/dev/null || (getevent -lt & p=\$!; sleep $sec; kill \$p 2>/dev/null) || true").text
        return parseGeteventKeyPresses(raw)
    }

    fun readComfortAccessibilityState(): TvComfortAccessibilityState {
        val raw = command("""
            echo __night_on
            settings get secure night_display_activated 2>/dev/null || true
            echo __night_temp
            settings get secure night_display_color_temperature 2>/dev/null || true
            echo __mono
            settings get system master_mono 2>/dev/null || true
            echo __balance
            settings get system master_balance 2>/dev/null || true
            echo __contrast
            settings get secure high_text_contrast_enabled 2>/dev/null || true
            echo __cc
            settings get secure accessibility_captioning_enabled 2>/dev/null || true
            echo __dalt_en
            settings get secure accessibility_display_daltonizer_enabled 2>/dev/null || true
            echo __dalt_mode
            settings get secure accessibility_display_daltonizer 2>/dev/null || true
        """.trimIndent()).text
        return parseComfortAccessibilityState(raw)
    }

    fun setNightDisplay(enabled: Boolean, tempK: Int) {
        val clamped = tempK.coerceIn(2200, 5000)
        checked("settings put secure night_display_color_temperature $clamped")
        checked("settings put secure night_display_activated ${if (enabled) 1 else 0}")
    }

    fun setMonoAudio(enabled: Boolean) {
        checked("settings put system master_mono ${if (enabled) 1 else 0}")
    }

    fun setAudioBalance(balance: Float) {
        val clamped = balance.coerceIn(-1f, 1f)
        val formatted = String.format(java.util.Locale.US, "%.2f", clamped)
        checked("settings put system master_balance $formatted")
    }

    fun setHighContrastText(enabled: Boolean) {
        checked("settings put secure high_text_contrast_enabled ${if (enabled) 1 else 0}")
    }

    fun setColorCorrectionMode(mode: ColorCorrectionMode) {
        if (mode == ColorCorrectionMode.OFF || mode.daltonizerValue == null) {
            checked("settings put secure accessibility_display_daltonizer_enabled 0")
        } else {
            checked("settings put secure accessibility_display_daltonizer ${mode.daltonizerValue}")
            checked("settings put secure accessibility_display_daltonizer_enabled 1")
        }
    }

    fun ensureScreensaverAlbumFolder() {
        checked("mkdir -p ${shellText(TV_SCREENSAVER_ALBUM_FOLDER)}")
    }

    override fun close() {
        closedByUser = true
        closePersistentChannels()
        val existing = client
        client = null
        runCatching { existing?.close() }
    }

    companion object {
        private const val PACKAGE_CACHE_TTL_MS = 15_000L
        private var identityReady = false

        internal fun createForTest(
            address: TvAddress = TvAddress("192.168.1.131", 5555),
            model: String = "Android TV Box 1",
            androidVersion: String = "9",
            serial: String = "192.168.1.131:5555",
            manufacturer: String = "Xiaomi",
            brand: String = "Xiaomi",
            device: String = "oneday",
            board: String = "oneday",
            reconnectOverride: (() -> Boolean)? = null,
            shellOverride: (String) -> TerminalResult
        ): TvConnection = TvConnection(
            client = null,
            address = address,
            model = model,
            androidVersion = androidVersion,
            serial = serial,
            manufacturer = manufacturer,
            brand = brand,
            device = device,
            board = board,
            shellOverride = shellOverride,
            reconnectOverride = reconnectOverride
        )

        @Synchronized
        fun configureIdentity(directory: File) {
            if (identityReady) return
            val retainedKey = File(directory, "keys/adbkey.pem")
            val key = retainedKey.takeIf { it.isFile && it.length() > 0L }
                ?: File(directory, "a4-identity.pem").also { if (it.isFile && it.length() == 0L) it.delete() }
            KadbCert.configure(OkioFilePrivateKeyStore(key.toOkioPath()))
            identityReady = true
        }

        suspend fun pair(address: TvAddress, pairingPort: Int, code: String) {
            require(pairingPort in 1..65535 && code.matches(Regex("\\d{6}"))) { "Enter the pairing port and six-digit code shown on the TV." }
            KadbCert.ensureReady()
            Kadb.pair(address.host, pairingPort, code)
        }

        fun connect(address: TvAddress): TvConnection {
            KadbCert.ensureReady()
            val adb = Kadb.create(address.host, address.port, connectTimeout = 8000, socketTimeout = 120_000)
            try {
                val marker = "a4-link-${UUID.randomUUID()}"
                val reply = adb.shell(
                    "echo $marker; getprop ro.product.model; getprop ro.build.version.release; getprop ro.serialno; " +
                        "getprop ro.product.manufacturer; getprop ro.product.brand; getprop ro.product.device; getprop ro.product.board; " +
                        TV_CAPABILITY_PROBE_COMMAND
                )
                val rows = reply.allOutput.lineSequence().map(String::trim).toList()
                val markerIndex = rows.indexOf(marker)
                check(markerIndex >= 0) { "The TV opened a connection but did not return an ADB shell response." }
                val model = rows.getOrNull(markerIndex + 1).orEmpty().ifBlank { "Android TV" }
                val version = rows.getOrNull(markerIndex + 2).orEmpty()
                val hardware = rows.getOrNull(markerIndex + 3).orEmpty()
                val manufacturer = rows.getOrNull(markerIndex + 4).orEmpty()
                val brand = rows.getOrNull(markerIndex + 5).orEmpty()
                val device = rows.getOrNull(markerIndex + 6).orEmpty()
                val board = rows.getOrNull(markerIndex + 7).orEmpty()
                val caps = parseTvCapabilities(reply.allOutput, version)
                return TvConnection(
                    adb, address, model, version, hardware.ifBlank { address.host },
                    manufacturer, brand, device, board,
                    initialCapabilities = caps
                )
            } catch (error: Exception) {
                adb.close()
                throw error
            }
        }
    }
}

internal fun parsePackageVersionNames(raw: String): Map<String, String> {
    val result = mutableMapOf<String, String>()
    var currentPkg = ""
    for (line in raw.lineSequence()) {
        val trimmed = line.trim()
        if (trimmed.startsWith("__pkg:")) {
            currentPkg = trimmed.removePrefix("__pkg:").trim().lowercase()
        } else if (currentPkg.isNotEmpty() && trimmed.contains("versionName=")) {
            val ver = trimmed.substringAfter("versionName=").substringBefore(' ').trim().trim('\'', '"')
            if (ver.isNotEmpty() && ver != "null") {
                result[currentPkg] = ver
            }
        }
    }
    return result
}

internal fun parseUserAppBackupDetails(raw: String): Map<String, UserAppBackupDetails> {
    val result = mutableMapOf<String, UserAppBackupDetails>()
    var currentPkg = ""
    var versionName: String? = null
    var installerPackage: String? = null
    val granted = linkedSetOf<String>()
    val denied = linkedSetOf<String>()
    var sawUserHeader = false
    var inUser0 = false
    var inRuntimePerms = false

    val permRegex = Regex("""^\s*([A-Za-z0-9_.-]+):\s*granted=(true|false)(?:[,\s].*)?$""")
    val userRegex = Regex("""^User\s+(\d+):.*""")

    fun flush() {
        if (currentPkg.isNotEmpty()) {
            result[currentPkg] = UserAppBackupDetails(
                versionName = versionName,
                installerPackage = installerPackage,
                grantedPermissions = granted.sorted(),
                deniedPermissions = denied.sorted()
            )
        }
    }

    for (line in raw.lineSequence()) {
        val trimmed = line.trim()
        if (trimmed.startsWith("__pkg:")) {
            flush()
            currentPkg = trimmed.removePrefix("__pkg:").trim()
            versionName = null
            installerPackage = null
            granted.clear()
            denied.clear()
            sawUserHeader = false
            inUser0 = false
            inRuntimePerms = false
            continue
        }
        if (currentPkg.isEmpty() || trimmed.isEmpty()) continue

        if (versionName == null && trimmed.contains("versionName=")) {
            val ver = trimmed.substringAfter("versionName=").substringBefore(' ').trim().trim('\'', '"')
            if (ver.isNotEmpty() && ver != "null") versionName = ver
        }
        if (installerPackage == null && trimmed.contains("installerPackageName=")) {
            val inst = trimmed.substringAfter("installerPackageName=").substringBefore(' ').trim().trim('\'', '"')
            if (inst.isNotEmpty() && inst != "null") {
                installerPackage = runCatching { packageId(inst) }.getOrNull()
            }
        }
        val userMatch = userRegex.matchEntire(trimmed)
        if (userMatch != null) {
            sawUserHeader = true
            inUser0 = userMatch.groupValues[1] == "0"
            inRuntimePerms = false
            continue
        }
        if (trimmed.contains("runtime permissions:")) {
            if (!sawUserHeader || inUser0) inRuntimePerms = true
            continue
        }
        if (inRuntimePerms && (!sawUserHeader || inUser0)) {
            val match = permRegex.matchEntire(trimmed)
            if (match != null) {
                val perm = match.groupValues[1]
                val isGranted = match.groupValues[2] == "true"
                if (isGranted) granted.add(perm) else denied.add(perm)
            }
        }
    }
    flush()
    return result
}

internal fun parseMaxMusicVolume(raw: String): Int {
    val rangeMatch = Regex("""range\s*=\s*\[\s*\d+\s*\.\.\s*(\d+)\s*]""", RegexOption.IGNORE_CASE).find(raw)
        ?: Regex("""Max:\s*(\d+)""", RegexOption.IGNORE_CASE).find(raw)
    return rangeMatch?.groupValues?.get(1)?.toIntOrNull()?.coerceIn(1, 100) ?: 15
}

internal fun isAmStartSuccessful(output: String): Boolean {
    val lower = output.lowercase()
    if (lower.contains("error:") ||
        lower.contains("exception") ||
        lower.contains("unable to resolve") ||
        lower.contains("does not exist") ||
        lower.contains("permission denial") ||
        lower.contains("securityexception")
    ) return false
    return lower.contains("starting:") || output.isBlank()
}

internal data class HomeLauncherOption(
    val component: String,
    val packageName: String,
    val enabled: Boolean = true,
    val isStockLauncher: Boolean = false
)

internal enum class HomeSwitchStatus {
    APPLIED,
    NEEDS_STOCK_DISABLE,
    OPENED_HOME_SETTINGS
}

internal data class HomeSwitchResult(
    val status: HomeSwitchStatus,
    val activeAfter: String?,
    val blockingPackages: List<String> = emptyList(),
    val disabledPackages: List<String> = emptyList(),
    val detail: String = ""
)

private val HOME_COMPONENT_REGEX = Regex("[.a-zA-Z0-9_\$-]+/[.a-zA-Z0-9_\$-]+")
private val PACKAGE_NAME_REGEX = Regex("[a-zA-Z0-9_]+(\\.[a-zA-Z0-9_]+)+")

private val STOCK_TV_LAUNCHER_PACKAGES = setOf(
    "com.google.android.tvlauncher",
    "com.google.android.apps.tv.launcherx",
    "com.google.android.leanbacklauncher",
    "com.amazon.tv.launcher",
    "com.miui.tv.launcher",
    "com.mitv.tvhome",
    "com.xiaomi.tv.launcher",
    "com.tcl.cyberui",
    "com.tcl.home",
    "com.sony.dtv.homelauncher",
    "com.mediatek.tv.launcher",
    "com.realtek.tv.launcher",
    "com.hisense.tv.launcher",
    "com.philips.tv.launcher",
    "com.android.launcher3"
)

private val KNOWN_THIRD_PARTY_TV_LAUNCHERS = setOf(
    "com.spocky.projengmenu",
    "app.aura.home",
    "com.aura.tv",
    "com.aura.launcher",
    "com.cookedzera.auratv",
    "com.cookedzera.aura",
    "me.efesser.flauncher",
    "dxidev.toptvlauncher2",
    "ca.dstudio.atvlauncher.free",
    "ca.dstudio.atvlauncher.pro",
    "com.wolf.firelauncher"
)

internal fun isStockTvLauncherPackage(packageName: String): Boolean =
    packageName.lowercase() in STOCK_TV_LAUNCHER_PACKAGES

internal fun isProtectedSettingsPackage(packageName: String): Boolean {
    val lower = packageName.lowercase()
    return lower == "com.android.tv.settings" ||
        lower == "com.android.settings" ||
        lower == "android"
}

private fun isHomeCommandFailure(output: String): Boolean {
    val lower = output.lowercase()
    return lower.contains("error") ||
        lower.contains("failed") ||
        lower.contains("exception") ||
        lower.contains("unknown command") ||
        lower.contains("permission denial") ||
        lower.contains("not found") ||
        lower.trim() == "false"
}

internal object ActiveTvConnectionHolder {
    @Volatile
    private var active: TvConnection? = null

    fun set(tv: TvConnection?) {
        active = tv
    }

    fun current(): TvConnection? = active
}
