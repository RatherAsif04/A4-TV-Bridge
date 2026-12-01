package dev.a4tvbridge.independent

import android.content.Context
import android.graphics.Color
import android.net.Uri
import android.provider.OpenableColumns
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

internal data class HttpByteRange(val start: Long, val end: Long) {
    val length: Long get() = (end - start + 1L).coerceAtLeast(0L)
}

internal fun parseHttpByteRange(header: String?, totalLength: Long): HttpByteRange? {
    if (header.isNullOrBlank() || totalLength <= 0L) return null
    val match = Regex("""bytes=(\d*)-(\d*)""", RegexOption.IGNORE_CASE).find(header.trim()) ?: return null
    val startRaw = match.groupValues[1]
    val endRaw = match.groupValues[2]
    val start: Long
    val end: Long
    when {
        startRaw.isEmpty() && endRaw.isEmpty() -> return null
        startRaw.isEmpty() -> {
            val suffix = endRaw.toLongOrNull() ?: return null
            if (suffix <= 0L) return null
            start = (totalLength - suffix).coerceAtLeast(0L)
            end = totalLength - 1L
        }
        else -> {
            start = startRaw.toLongOrNull() ?: return null
            if (start >= totalLength) return null
            end = (endRaw.toLongOrNull() ?: (totalLength - 1L)).coerceAtMost(totalLength - 1L)
            if (end < start) return null
        }
    }
    return HttpByteRange(start, end)
}

internal data class CastMediaItem(
    val uri: Uri,
    val displayName: String,
    val mimeType: String,
    val sizeBytes: Long
)

internal data class CastServerSnapshot(
    val running: Boolean = false,
    val streamUrl: String = "",
    val mediaName: String = "",
    val mimeType: String = "",
    val bytesServed: Long = 0L,
    val activeClients: Int = 0
)

internal class LocalMediaCastServer(
    private val context: Context,
    private val hostIp: String,
    private val item: CastMediaItem
) : AutoCloseable {
    private val token = UUID.randomUUID().toString().replace("-", "").take(12)
    private val serverSocket = ServerSocket().apply {
        reuseAddress = true
        bind(InetSocketAddress("0.0.0.0", 0))
    }
    private val pool = Executors.newCachedThreadPool()
    private val bytesServed = AtomicLong(0L)
    private val activeClients = AtomicInteger(0)
    @Volatile
    private var running = true

    val port: Int get() = serverSocket.localPort
    val streamUrl: String get() = "http://$hostIp:$port/stream/$token"

    fun snapshot(): CastServerSnapshot = CastServerSnapshot(
        running = running && !serverSocket.isClosed,
        streamUrl = streamUrl,
        mediaName = item.displayName,
        mimeType = item.mimeType,
        bytesServed = bytesServed.get(),
        activeClients = activeClients.get()
    )

    fun start() {
        pool.execute {
            while (running && !serverSocket.isClosed) {
                val client = try {
                    serverSocket.accept()
                } catch (_: Exception) {
                    break
                }
                pool.execute { handleClient(client) }
            }
        }
    }

    private fun handleClient(socket: Socket) {
        activeClients.incrementAndGet()
        try {
            socket.soTimeout = 15_000
            val reader = BufferedReader(InputStreamReader(socket.getInputStream()))
            val requestLine = reader.readLine() ?: return
            val parts = requestLine.split(' ')
            if (parts.size < 2) return
            val method = parts[0].uppercase()
            val path = parts[1].substringBefore('?')
            var rangeHeader: String? = null
            while (true) {
                val line = reader.readLine() ?: break
                if (line.isEmpty()) break
                if (line.startsWith("Range:", ignoreCase = true)) {
                    rangeHeader = line.substringAfter(':').trim()
                }
            }

            val out = socket.getOutputStream()
            if (path != "/stream/$token") {
                out.write("HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
                out.flush()
                return
            }

            val afd = context.contentResolver.openAssetFileDescriptor(item.uri, "r")
            val totalLen = afd?.length?.takeIf { it > 0L } ?: item.sizeBytes
            afd?.close()

            val range = if (totalLen > 0L) parseHttpByteRange(rangeHeader, totalLen) else null
            val headers = StringBuilder()
            if (range != null && totalLen > 0L) {
                headers.append("HTTP/1.1 206 Partial Content\r\n")
                headers.append("Content-Type: ${item.mimeType}\r\n")
                headers.append("Accept-Ranges: bytes\r\n")
                headers.append("Content-Range: bytes ${range.start}-${range.end}/$totalLen\r\n")
                headers.append("Content-Length: ${range.length}\r\n")
                headers.append("Connection: close\r\n\r\n")
            } else {
                headers.append("HTTP/1.1 200 OK\r\n")
                headers.append("Content-Type: ${item.mimeType}\r\n")
                if (totalLen > 0L) {
                    headers.append("Accept-Ranges: bytes\r\n")
                    headers.append("Content-Length: $totalLen\r\n")
                }
                headers.append("Connection: close\r\n\r\n")
            }
            out.write(headers.toString().toByteArray())
            out.flush()
            if (method == "HEAD") return

            context.contentResolver.openInputStream(item.uri)?.use { input ->
                var remaining = range?.length ?: Long.MAX_VALUE
                if (range != null && range.start > 0L) {
                    var toSkip = range.start
                    val skipBuf = ByteArray(16_384)
                    while (toSkip > 0L) {
                        val skipped = input.skip(toSkip)
                        if (skipped > 0L) {
                            toSkip -= skipped
                        } else {
                            val read = input.read(skipBuf, 0, minOf(skipBuf.size.toLong(), toSkip).toInt())
                            if (read <= 0) break
                            toSkip -= read
                        }
                    }
                }
                val buf = ByteArray(65_536)
                while (running && remaining > 0L) {
                    val toRead = minOf(buf.size.toLong(), remaining).toInt()
                    val count = input.read(buf, 0, toRead)
                    if (count <= 0) break
                    out.write(buf, 0, count)
                    bytesServed.addAndGet(count.toLong())
                    if (remaining != Long.MAX_VALUE) remaining -= count
                }
                out.flush()
            }
        } catch (_: Exception) {
            // Client disconnected or scrubbed
        } finally {
            activeClients.decrementAndGet()
            runCatching { socket.close() }
        }
    }

    override fun close() {
        running = false
        runCatching { serverSocket.close() }
        pool.shutdownNow()
    }
}

internal object ActiveLocalCastHolder {
    @Volatile
    var server: LocalMediaCastServer? = null
        private set

    @Synchronized
    fun replace(next: LocalMediaCastServer?) {
        runCatching { server?.close() }
        server = next
    }

    @Synchronized
    fun stop() {
        runCatching { server?.close() }
        server = null
    }
}

private val PREFERRED_TV_PLAYERS = listOf(
    "Auto (TV Default)" to null,
    "Nova Video Player" to "org.courville.nova",
    "VLC for Android TV" to "org.videolan.vlc",
    "Kodi" to "org.xbmc.kodi",
    "MX Player" to "com.mxtech.videoplayer.ad"
)

internal fun BridgeActivity.resolveCastMediaItem(uri: Uri): CastMediaItem {
    var name = "Local Media"
    var size = 0L
    runCatching {
        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                val nIdx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                val sIdx = c.getColumnIndex(OpenableColumns.SIZE)
                if (nIdx >= 0) name = c.getString(nIdx)?.ifBlank { name } ?: name
                if (sIdx >= 0 && !c.isNull(sIdx)) size = c.getLong(sIdx)
            }
        }
    }
    val mime = contentResolver.getType(uri)?.takeIf { it.isNotBlank() && it != "*/*" } ?: when {
        name.endsWith(".mp4", true) -> "video/mp4"
        name.endsWith(".mkv", true) -> "video/x-matroska"
        name.endsWith(".webm", true) -> "video/webm"
        name.endsWith(".mp3", true) -> "audio/mpeg"
        name.endsWith(".flac", true) -> "audio/flac"
        name.endsWith(".png", true) -> "image/png"
        name.endsWith(".webp", true) -> "image/webp"
        name.endsWith(".jpg", true) || name.endsWith(".jpeg", true) -> "image/jpeg"
        else -> "video/*"
    }
    return CastMediaItem(uri, name, mime, size)
}

internal fun BridgeActivity.localMediaCasterPage() {
    val tv = connection ?: return
    val owner = content
    pageHeader(
        "Instant Local Media Caster",
        "Stream phone videos, music & photos directly to TV over local Wi-Fi without filling TV storage"
    )

    val statusCard = outlinedCard(field, radius = 18, stroke = 1)
    val statusTitle = text("Ready to Cast", 17, bold = true)
    val statusMeta = text("Pick any local video, song, or photo below to start instant LAN HTTP streaming.", 13, muted).apply {
        setPadding(0, px(4), 0, 0)
        setLineSpacing(px(2).toFloat(), 1f)
    }
    val urlText = text("", 11, accent).apply {
        typeface = monoTypeface
        setPadding(0, px(6), 0, 0)
        visibility = View.GONE
    }
    val liveControls = row().apply { visibility = View.GONE }
    liveControls.addView(button("Play / Pause") { sendKey(85) }, LinearLayout.LayoutParams(0, px(46), 1f))
    liveControls.addView(button("−10s") { sendKey(89) }, LinearLayout.LayoutParams(0, px(46), 0.7f).apply { marginStart = px(6) })
    liveControls.addView(button("+10s") { sendKey(90) }, LinearLayout.LayoutParams(0, px(46), 0.7f).apply { marginStart = px(6) })
    val stopBtn = button("Stop Stream Server") {
        ActiveLocalCastHolder.stop()
        report("Local cast server stopped.", NoticeTone.INFO)
        refresh()
    }.apply {
        setTextColor(dangerInk)
        background = interactiveBackground(card(dangerBg, 14, false).apply { setStroke(px(1), rose) }, radius = 14)
        visibility = View.GONE
    }
    statusCard.addView(statusTitle)
    statusCard.addView(statusMeta)
    statusCard.addView(urlText)
    statusCard.addView(liveControls, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { topMargin = px(12) })
    statusCard.addView(stopBtn, LinearLayout.LayoutParams(BridgeActivity.MATCH, px(46)).apply { topMargin = px(8) })
    content.addView(statusCard, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(14) })

    // Player selector
    var selectedPlayerPkg: String? = null
    val playersHost = column()
    content.addView(sectionLabel("TV player target"),
        LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(6) })
    content.addView(playersHost, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(14) })

    fun renderPlayers(installedIds: Set<String>) {
        playersHost.removeAllViews()
        val available = PREFERRED_TV_PLAYERS.filter { (_, pkg) -> pkg == null || pkg in installedIds }
        val cardBox = outlinedCard(field, radius = 16, stroke = 1).apply { setPadding(px(10), px(8), px(10), px(8)) }
        available.chunked(2).forEachIndexed { rIdx, pair ->
            val r = row()
            pair.forEachIndexed { cIdx, (label, pkg) ->
                val active = selectedPlayerPkg == pkg
                val chip = text(label, 12, if (active) Color.WHITE else ink, bold = true).apply {
                    gravity = Gravity.CENTER
                    minHeight = px(44)
                    minimumHeight = px(44)
                    setPadding(px(10), px(6), px(10), px(6))
                    background = interactiveBackground(
                        if (active) card(accentStrong, 12, false) else card(surfaceElevated, 12, outlined = true),
                        radius = 12
                    )
                    isClickable = true
                    isFocusable = true
                    setOnClickListener {
                        selectedPlayerPkg = pkg
                        renderPlayers(installedIds)
                    }
                }
                r.addView(chip, LinearLayout.LayoutParams(0, px(44), 1f).apply {
                    if (cIdx > 0) marginStart = px(8)
                })
            }
            cardBox.addView(r, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
                if (rIdx > 0) topMargin = px(8)
            })
        }
        playersHost.addView(cardBox)
    }
    renderPlayers(emptySet())

    fun syncStatusCard() {
        val snap = ActiveLocalCastHolder.server?.snapshot()
        if (snap != null && snap.running) {
            statusTitle.text = "Streaming: ${snap.mediaName}"
            statusMeta.text = "${snap.mimeType} · Served ${formatBytes(snap.bytesServed)} · ${snap.activeClients} active TV reader(s)"
            urlText.text = snap.streamUrl
            urlText.visibility = View.VISIBLE
            liveControls.visibility = View.VISIBLE
            stopBtn.visibility = View.VISIBLE
        } else {
            statusTitle.text = "Ready to Cast"
            statusMeta.text = "Pick any local video, song, or photo below to start instant LAN HTTP streaming with seek support."
            urlText.visibility = View.GONE
            liveControls.visibility = View.GONE
            stopBtn.visibility = View.GONE
        }
    }
    syncStatusCard()

    fun startCastingUri(uri: Uri) {
        val lan = tvLocalLink()
        val hostIp = lan?.address?.hostAddress
        if (hostIp.isNullOrBlank()) {
            report("Connect your phone to the same Wi-Fi network as your TV first.", NoticeTone.ERROR)
            return
        }
        val media = resolveCastMediaItem(uri)
        val server = runCatching {
            LocalMediaCastServer(applicationContext, hostIp, media).also { it.start() }
        }.getOrElse {
            report("Could not start local streaming server: ${it.message}", NoticeTone.ERROR)
            return
        }
        ActiveLocalCastHolder.replace(server)
        syncStatusCard()
        tvTask({
            openStreamOnTv(server.streamUrl, media.mimeType, selectedPlayerPkg)
        }) {
            report("Streaming ${media.displayName} to ${tvTitle() ?: tv.model}.", NoticeTone.SUCCESS)
            syncStatusCard()
        }
    }

    content.addView(sectionLabel("Choose media from phone"),
        LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(8) })
    tiles(content, 1,
        Tile("Cast Video (MP4 / MKV / WebM)", Mark.VIDEO, "Instant HTTP Range streaming with fast scrubbing — zero upload wait") {
            chooseVisualOrDocument(mime = "video/*", preferPhotoPicker = true) { uris ->
                uris.firstOrNull()?.let(::startCastingUri)
            }
        },
        Tile("Cast Photo to TV Screen", Mark.PHOTO, "Display full-resolution photo from your phone instantly") {
            chooseVisualOrDocument(mime = "image/*", preferPhotoPicker = true) { uris ->
                uris.firstOrNull()?.let(::startCastingUri)
            }
        },
        Tile("Cast Audio / Music Track", Mark.MUSIC, "Play MP3, FLAC, or M4A through your TV or soundbar") {
            chooseDocuments("audio/*", multiple = false) { uris ->
                uris.firstOrNull()?.let(::startCastingUri)
            }
        }
    )

    tvTask({ installed().filter { it.enabled }.mapTo(HashSet()) { it.id } }) { ids ->
        if (content !== owner) return@tvTask
        renderPlayers(ids)
    }

    watch {
        if (content === owner && ActiveLocalCastHolder.server != null) {
            syncStatusCard()
        }
    }
}
