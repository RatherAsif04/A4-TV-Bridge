package dev.a4tvbridge.independent

import android.graphics.Bitmap
import android.graphics.Matrix
import android.graphics.SurfaceTexture
import android.media.MediaCodec
import android.media.MediaFormat
import android.os.Build
import android.view.Surface
import android.view.TextureView
import android.widget.FrameLayout
import com.flyfishxu.kadb.stream.AdbStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import kotlin.math.min
import kotlin.math.roundToInt

internal enum class MirrorStreamMode(val label: String) {
    CONNECTING("Connecting…"),
    H264_HARDWARE("H.264 Live"),
    FAST_RAW("Fast Raw"),
    PNG_FALLBACK("Snapshot"),
    PAUSED("Paused")
}

internal fun parseWmSizeOutput(raw: String): Pair<Int, Int>? {
    var physical: Pair<Int, Int>? = null
    var overrideSize: Pair<Int, Int>? = null
    val pattern = Regex("""(\d{3,4})x(\d{3,4})""")
    for (line in raw.lineSequence()) {
        val m = pattern.find(line) ?: continue
        val w = m.groupValues[1].toIntOrNull() ?: continue
        val h = m.groupValues[2].toIntOrNull() ?: continue
        if (w !in 160..8192 || h !in 160..8192) continue
        when {
            line.contains("Override", ignoreCase = true) -> overrideSize = w to h
            line.contains("Physical", ignoreCase = true) -> physical = w to h
            physical == null -> physical = w to h
        }
    }
    return overrideSize ?: physical
}

internal fun computeStreamEncodeSize(
    nativeW: Int,
    nativeH: Int,
    limit: MirrorResolutionLimit
): Pair<Int, Int>? {
    if (nativeW <= 0 || nativeH <= 0) return null
    val maxH = limit.maxHeightPx
    if (maxH <= 0 || nativeH <= maxH) return null
    val scale = maxH.toFloat() / nativeH.toFloat()
    val alignedH = ((maxH / 16) * 16).coerceAtLeast(160)
    val rawW = (nativeW * scale).roundToInt()
    val alignedW = (((rawW + 8) / 16) * 16).coerceAtLeast(160)
    return alignedW to alignedH
}

internal fun buildScreenrecordH264Command(
    settings: MirrorSettings,
    targetSize: Pair<Int, Int>?
): String {
    val bitrateBps = settings.videoBitrateMbps
        .coerceIn(MirrorSettings.MIN_BITRATE_MBPS, MirrorSettings.MAX_BITRATE_MBPS) * 1_000_000
    val sizeFlag = targetSize?.let { " --size ${it.first}x${it.second}" }.orEmpty()
    return "screenrecord --output-format=h264 --bit-rate $bitrateBps$sizeFlag --time-limit 180 -"
}

internal fun h264NalUnitType(nal: ByteArray): Int {
    if (nal.size < 5) return -1
    val offset = when {
        nal[0] == 0.toByte() && nal[1] == 0.toByte() && nal[2] == 0.toByte() && nal[3] == 1.toByte() -> 4
        nal[0] == 0.toByte() && nal[1] == 0.toByte() && nal[2] == 1.toByte() -> 3
        else -> return -1
    }
    if (offset >= nal.size) return -1
    return nal[offset].toInt() and 0x1F
}

/**
 * Stateful streaming parser that splits raw H.264 Annex-B byte chunks into complete NAL units,
 * normalized with a 4-byte `00 00 00 01` start code prefix even when start codes span chunk boundaries.
 */
internal class AnnexBNalSplitter {
    private val buf = ByteArrayOutputStream(65_536)
    private var zeroCount = 0
    private var started = false

    fun feed(data: ByteArray, offset: Int = 0, length: Int = data.size, onNal: (ByteArray) -> Unit) {
        val end = (offset + length).coerceAtMost(data.size)
        for (i in offset until end) {
            val b = data[i].toInt() and 0xFF
            if (b == 0) {
                zeroCount++
            } else if (b == 1 && zeroCount >= 2) {
                val trailingZeros = zeroCount.coerceAtMost(3)
                val extraZeros = zeroCount - trailingZeros
                if (started) {
                    repeat(extraZeros) { buf.write(0) }
                    emitCurrent(onNal)
                }
                started = true
                zeroCount = 0
                buf.reset()
                buf.write(0)
                buf.write(0)
                buf.write(0)
                buf.write(1)
            } else {
                if (started) {
                    repeat(zeroCount) { buf.write(0) }
                    buf.write(b)
                }
                zeroCount = 0
            }
        }
    }

    fun flush(onNal: (ByteArray) -> Unit) {
        if (started) {
            repeat(zeroCount) { buf.write(0) }
            emitCurrent(onNal)
        }
        reset()
    }

    fun reset() {
        buf.reset()
        zeroCount = 0
        started = false
    }

    private fun emitCurrent(onNal: (ByteArray) -> Unit) {
        if (buf.size() > 4) {
            onNal(buf.toByteArray())
        }
    }
}

private fun readInt32Le(bytes: ByteArray, offset: Int): Int =
    (bytes[offset].toInt() and 0xFF) or
        ((bytes[offset + 1].toInt() and 0xFF) shl 8) or
        ((bytes[offset + 2].toInt() and 0xFF) shl 16) or
        ((bytes[offset + 3].toInt() and 0xFF) shl 24)

/**
 * Decodes Android's raw `screencap` output (uncompressed RGBA_8888 / RGBX_8888 / RGB_565)
 * with zero PNG compression or decompression overhead.
 */
internal fun decodeRawScreencapFrame(
    bytes: ByteArray,
    limit: MirrorResolutionLimit
): DecodedMirrorFrame? {
    if (bytes.size < 16) return null
    val width = readInt32Le(bytes, 0)
    val height = readInt32Le(bytes, 4)
    val format = readInt32Le(bytes, 8)
    if (width !in 64..8192 || height !in 64..8192) return null

    val (config, bytesPerPixel) = when (format) {
        1, 2 -> Bitmap.Config.ARGB_8888 to 4
        4 -> Bitmap.Config.RGB_565 to 2
        else -> return null
    }
    val expectedPixelBytesLong = width.toLong() * height.toLong() * bytesPerPixel.toLong()
    if (expectedPixelBytesLong <= 0L || expectedPixelBytesLong > 40L * 1024L * 1024L) return null
    val expectedPixelBytes = expectedPixelBytesLong.toInt()

    // Android 9+ includes a 4-byte colorspace field (16-byte header); Android 5-8 uses 12-byte header.
    val headerSize = when {
        bytes.size == 16 + expectedPixelBytes -> 16
        bytes.size == 12 + expectedPixelBytes -> 12
        bytes.size > 16 + expectedPixelBytes -> 16
        bytes.size >= 12 + expectedPixelBytes -> 12
        else -> return null
    }

    val rawBitmap = Bitmap.createBitmap(width, height, config)
    val pixelBuffer = ByteBuffer.wrap(bytes, headerSize, expectedPixelBytes)
    rawBitmap.copyPixelsFromBuffer(pixelBuffer)

    val finalBitmap = if (limit.maxHeightPx > 0 && height > limit.maxHeightPx) {
        val ratio = limit.maxHeightPx.toFloat() / height.toFloat()
        val targetW = (width * ratio).roundToInt().coerceAtLeast(1)
        val targetH = limit.maxHeightPx.coerceAtLeast(1)
        val scaled = Bitmap.createScaledBitmap(rawBitmap, targetW, targetH, true)
        if (scaled !== rawBitmap) rawBitmap.recycle()
        scaled
    } else {
        rawBitmap
    }

    return DecodedMirrorFrame(
        bitmap = finalBitmap,
        nativeWidth = width,
        nativeHeight = height
    )
}

/**
 * Hardware-accelerated live viewport combining a [TextureView] (for 30–60 FPS MediaCodec H.264 video)
 * with [TouchPreview] layered transparently on top for touch-to-TV input, zoom/pan, pixel inspector,
 * and automatic fallback bitmap rendering.
 */
internal class MirrorLiveViewport(
    private val activity: BridgeActivity,
    val sendGesture: (Pair<Int, Int>, Pair<Int, Int>, Long) -> Unit
) : FrameLayout(activity) {

    val textureView: TextureView = TextureView(activity)
    val touchOverlay: TouchPreview = TouchPreview(activity, sendGesture)

    private var videoWidth = 1920
    private var videoHeight = 1080
    private var surfaceListener: ((Surface?) -> Unit)? = null
    private var activeSurface: Surface? = null

    var fillViewport: Boolean
        get() = touchOverlay.fillViewport
        set(value) {
            touchOverlay.fillViewport = value
            applyVideoTransform()
        }

    var touchLocked: Boolean
        get() = touchOverlay.touchLocked
        set(value) {
            touchOverlay.touchLocked = value
        }

    init {
        setBackgroundColor(0xFF0D1219.toInt())
        addView(textureView, LayoutParams(BridgeActivity.MATCH, BridgeActivity.MATCH))
        addView(touchOverlay, LayoutParams(BridgeActivity.MATCH, BridgeActivity.MATCH))

        touchOverlay.externalBitmapProvider = {
            if (textureView.isAvailable) runCatching { textureView.bitmap }.getOrNull() else null
        }
        touchOverlay.onTransformChanged = { applyVideoTransform() }

        textureView.surfaceTextureListener = object : TextureView.SurfaceTextureListener {
            override fun onSurfaceTextureAvailable(st: SurfaceTexture, width: Int, height: Int) {
                activeSurface?.release()
                val surface = Surface(st)
                activeSurface = surface
                applyVideoTransform()
                surfaceListener?.invoke(surface)
            }

            override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, width: Int, height: Int) {
                applyVideoTransform()
            }

            override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean {
                surfaceListener?.invoke(null)
                activeSurface?.release()
                activeSurface = null
                return true
            }

            override fun onSurfaceTextureUpdated(st: SurfaceTexture) = Unit
        }
    }

    fun setOnSurfaceReadyListener(listener: (Surface?) -> Unit) {
        surfaceListener = listener
        activeSurface?.takeIf { it.isValid }?.let { listener(it) }
    }

    fun setVideoDimensions(width: Int, height: Int) {
        if (width <= 0 || height <= 0) return
        if (videoWidth != width || videoHeight != height) {
            videoWidth = width
            videoHeight = height
            touchOverlay.setExternalVideoSize(width, height)
            applyVideoTransform()
            requestLayout()
        }
    }

    fun setVideoStreamActive(active: Boolean) {
        touchOverlay.videoStreamActive = active
        if (active) applyVideoTransform()
    }

    fun setZoomFactor(factor: Float) {
        touchOverlay.setZoomFactor(factor)
        applyVideoTransform()
    }

    private fun applyVideoTransform() {
        val viewW = textureView.width.toFloat()
        val viewH = textureView.height.toFloat()
        if (viewW <= 0f || viewH <= 0f || videoWidth <= 0 || videoHeight <= 0) return

        val ratio = if (touchOverlay.fillViewport) {
            maxOf(viewW / videoWidth, viewH / videoHeight)
        } else {
            min(viewW / videoWidth, viewH / videoHeight)
        }
        val baseScaleX = (videoWidth * ratio) / viewW
        val baseScaleY = (videoHeight * ratio) / viewH
        val zoom = touchOverlay.currentZoomFactor()
        val panX = touchOverlay.currentPanX()
        val panY = touchOverlay.currentPanY()

        val matrix = Matrix()
        val totalScaleX = baseScaleX * zoom
        val totalScaleY = baseScaleY * zoom
        matrix.setScale(totalScaleX, totalScaleY, viewW / 2f, viewH / 2f)

        if (zoom > 1.01f) {
            val scaledW = videoWidth * ratio * zoom
            val scaledH = videoHeight * ratio * zoom
            val maxShiftX = ((scaledW - viewW).coerceAtLeast(0f)) / 2f
            val maxShiftY = ((scaledH - viewH).coerceAtLeast(0f)) / 2f
            val tx = (0.5f - panX) * 2f * maxShiftX
            val ty = (0.5f - panY) * 2f * maxShiftY
            matrix.postTranslate(tx, ty)
        }
        textureView.setTransform(matrix)
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        if (MeasureSpec.getMode(heightMeasureSpec) == MeasureSpec.EXACTLY) {
            super.onMeasure(widthMeasureSpec, heightMeasureSpec)
            return
        }
        val availW = MeasureSpec.getSize(widthMeasureSpec).coerceAtLeast(activity.px(220))
        val aspect = (videoHeight.toFloat() / videoWidth.toFloat()).coerceIn(0.45f, 1.25f)
        val screenHDp = activity.resources.configuration.screenHeightDp
        val maxH = (activity.px(screenHDp) * 0.44f).roundToInt().coerceIn(activity.px(140), activity.px(380))
        val targetH = (availW * aspect).roundToInt().coerceIn(activity.px(140), maxH)
        val exactHSpec = MeasureSpec.makeMeasureSpec(targetH, MeasureSpec.EXACTLY)
        super.onMeasure(widthMeasureSpec, exactHSpec)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        applyVideoTransform()
    }
}

/**
 * 3-Tier Screen Mirror Streaming Engine:
 * 1) Hardware H.264 (`exec:screenrecord --output-format=h264 -` -> MediaCodec -> TextureView): 30-60 FPS.
 * 2) Fast Raw Framebuffer (`exec:screencap` uncompressed RGBA): zero PNG CPU compression on TV.
 * 3) PNG Snapshot (`exec:screencap -p`): universal compatibility fallback.
 */
internal class MirrorLiveStreamEngine(
    private val scope: CoroutineScope,
    private val tv: TvConnection,
    private val viewport: MirrorLiveViewport,
    private val getSettings: () -> MirrorSettings,
    private val isPaused: () -> Boolean,
    private val onStatusChanged: (MirrorStreamMode, Int) -> Unit,
    private val onError: (Exception) -> Unit
) {
    @Volatile private var currentSurface: Surface? = null
    @Volatile private var activeAdbStream: AdbStream? = null
    @Volatile private var activeCodec: MediaCodec? = null
    private var streamJob: Job? = null

    init {
        viewport.setOnSurfaceReadyListener { surface ->
            currentSurface = surface
            if (surface != null && !isPaused() && streamJob?.isActive != true) {
                start()
            } else if (surface == null) {
                stop()
            }
        }
    }

    fun start(forceRestart: Boolean = false) {
        if (!forceRestart && streamJob?.isActive == true && !isPaused()) {
            return
        }
        stop()
        if (isPaused()) {
            onStatusChanged(MirrorStreamMode.PAUSED, 0)
            return
        }
        streamJob = scope.launch(Dispatchers.IO) {
            try {
                runMirrorPipeline()
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (error: Exception) {
                withContext(Dispatchers.Main) { onError(error) }
            } finally {
                releaseActiveResources()
            }
        }
    }

    fun stop() {
        streamJob?.cancel()
        streamJob = null
        releaseActiveResources()
        viewport.post { viewport.setVideoStreamActive(false) }
    }

    private fun releaseActiveResources() {
        val stream = activeAdbStream
        activeAdbStream = null
        runCatching { stream?.close() }

        val codec = activeCodec
        activeCodec = null
        if (codec != null) {
            runCatching { codec.stop() }
            runCatching { codec.release() }
        }
    }

    private suspend fun runMirrorPipeline() {
        withContext(Dispatchers.Main) {
            onStatusChanged(MirrorStreamMode.CONNECTING, 0)
        }

        val nativeSize = tv.readTvDisplaySize() ?: (1920 to 1080)
        withContext(Dispatchers.Main) {
            viewport.touchOverlay.nativeWidth = nativeSize.first
            viewport.touchOverlay.nativeHeight = nativeSize.second
            viewport.setVideoDimensions(nativeSize.first, nativeSize.second)
        }

        // Wait briefly for TextureView surface if not attached yet
        var waitedMs = 0
        while (currentSurface?.isValid != true && waitedMs < 1500 && scope.isActive) {
            delay(25L)
            waitedMs += 25
        }

        val surface = currentSurface
        if (surface != null && surface.isValid) {
            val h264Worked = runH264HardwareLoop(surface, nativeSize)
            if (h264Worked || !scope.isActive || isPaused()) return
        }

        // Tier 2 & 3: Fast Raw RGBA -> PNG Snapshot fallback
        runFallbackFrameLoop()
    }

    /**
     * Streams raw H.264 Annex-B NAL units from the TV's hardware encoder directly into Android's
     * hardware MediaCodec decoder. Returns true if H.264 streaming succeeded (and ended cleanly via
     * pause/cancel), or false if the TV does not support `screenrecord --output-format=h264`.
     */
    private suspend fun runH264HardwareLoop(
        surface: Surface,
        nativeSize: Pair<Int, Int>
    ): Boolean {
        var useCustomSize = true
        var everRenderedFrame = false
        var consecutiveEmptyRuns = 0

        // Grab 1 instant preview frame in parallel so a completely static TV screen appears immediately
        val initialPreviewJob = scope.launch(Dispatchers.IO) {
            delay(350L)
            if (everRenderedFrame || !isActive || isPaused()) return@launch
            val settings = getSettings()
            val quickFrame = runCatching {
                decodeRawScreencapFrame(tv.rawScreenshot(), settings.resolutionLimit)
            }.getOrNull() ?: runCatching {
                decodeMirrorFrame(tv.screenshot(), settings.resolutionLimit)
            }.getOrNull()
            if (quickFrame != null && !everRenderedFrame && isActive) {
                withContext(Dispatchers.Main) {
                    if (!everRenderedFrame) {
                        viewport.touchOverlay.setDecodedFrame(quickFrame)
                        viewport.setVideoDimensions(quickFrame.nativeWidth, quickFrame.nativeHeight)
                    }
                }
            }
        }

        try {
            while (scope.isActive && !isPaused() && surface.isValid) {
                val settings = getSettings()
                val targetSize = if (useCustomSize) {
                    computeStreamEncodeSize(nativeSize.first, nativeSize.second, settings.resolutionLimit)
                } else {
                    null
                }
                val cmd = buildScreenrecordH264Command(settings, targetSize)
                val adbStream = runCatching { tv.openRawExecStream(cmd) }.getOrNull() ?: return false
                activeAdbStream = adbStream

                var renderedInThisRun = 0
                val splitter = AnnexBNalSplitter()
                var sps: ByteArray? = null
                var pps: ByteArray? = null
                var codecConfigured = false
                var codec: MediaCodec? = null
                val bufferInfo = MediaCodec.BufferInfo()
                var ptsUs = 0L
                val minFrameIntervalNs = 1_000_000_000L / settings.framerateLimitFps.coerceIn(5, 60)
                var lastRenderNs = 0L
                var fpsWindowStartMs = System.currentTimeMillis()
                var fpsFrameCount = 0

                fun drainDecoderOutput(decoder: MediaCodec) {
                    while (true) {
                        val outIdx = decoder.dequeueOutputBuffer(bufferInfo, 0L)
                        when {
                            outIdx >= 0 -> {
                                val nowNs = System.nanoTime()
                                val shouldRender = (nowNs - lastRenderNs) >= minFrameIntervalNs || renderedInThisRun == 0
                                decoder.releaseOutputBuffer(outIdx, shouldRender)
                                if (shouldRender) {
                                    lastRenderNs = nowNs
                                    renderedInThisRun++
                                    fpsFrameCount++
                                    if (!everRenderedFrame) {
                                        everRenderedFrame = true
                                        initialPreviewJob.cancel()
                                        viewport.post {
                                            viewport.setVideoStreamActive(true)
                                            onStatusChanged(MirrorStreamMode.H264_HARDWARE, settings.framerateLimitFps)
                                        }
                                    }
                                    val nowMs = System.currentTimeMillis()
                                    val elapsed = nowMs - fpsWindowStartMs
                                    if (elapsed >= 1_000L) {
                                        val measuredFps = ((fpsFrameCount * 1000L) / elapsed).toInt().coerceAtLeast(1)
                                        fpsFrameCount = 0
                                        fpsWindowStartMs = nowMs
                                        viewport.post {
                                            onStatusChanged(MirrorStreamMode.H264_HARDWARE, measuredFps)
                                        }
                                    }
                                }
                            }
                            outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                                val fmt = decoder.outputFormat
                                val w = fmt.getInteger(MediaFormat.KEY_WIDTH)
                                val h = fmt.getInteger(MediaFormat.KEY_HEIGHT)
                                if (w > 0 && h > 0) {
                                    viewport.post { viewport.setVideoDimensions(w, h) }
                                }
                            }
                            else -> break
                        }
                    }
                }

                fun ensureCodecReady(): MediaCodec? {
                    if (codecConfigured) return codec
                    val spsBytes = sps ?: return null
                    val ppsBytes = pps ?: return null
                    if (!surface.isValid) return null
                    val initW = targetSize?.first ?: nativeSize.first
                    val initH = targetSize?.second ?: nativeSize.second
                    val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, initW, initH).apply {
                        setByteBuffer("csd-0", ByteBuffer.wrap(spsBytes))
                        setByteBuffer("csd-1", ByteBuffer.wrap(ppsBytes))
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                            setInteger(MediaFormat.KEY_LOW_LATENCY, 1)
                        }
                    }
                    val decoder = MediaCodec.createDecoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
                    decoder.configure(format, surface, null, 0)
                    decoder.start()
                    codec = decoder
                    activeCodec = decoder
                    codecConfigured = true
                    return decoder
                }

                fun submitNal(nal: ByteArray) {
                    val nalType = h264NalUnitType(nal)
                    if (nalType == 7) {
                        sps = nal
                        if (!codecConfigured) ensureCodecReady()
                        return
                    }
                    if (nalType == 8) {
                        pps = nal
                        if (!codecConfigured) ensureCodecReady()
                        return
                    }
                    val decoder = ensureCodecReady() ?: return
                    var queued = false
                    var attempts = 0
                    while (!queued && attempts < 10 && scope.isActive && !isPaused()) {
                        drainDecoderOutput(decoder)
                        val inIdx = decoder.dequeueInputBuffer(10_000L)
                        if (inIdx >= 0) {
                            val inBuf = decoder.getInputBuffer(inIdx)
                            if (inBuf != null) {
                                inBuf.clear()
                                if (nal.size <= inBuf.capacity()) {
                                    inBuf.put(nal)
                                    ptsUs += 16_666L
                                    decoder.queueInputBuffer(inIdx, 0, nal.size, ptsUs, 0)
                                } else {
                                    decoder.queueInputBuffer(inIdx, 0, 0, ptsUs, 0)
                                }
                            }
                            queued = true
                        }
                        attempts++
                    }
                    drainDecoderOutput(decoder)
                }

                try {
                    val chunk = ByteArray(32_768)
                    while (scope.isActive && !isPaused()) {
                        val read = adbStream.source.read(chunk)
                        if (read < 0) break
                        if (read > 0) {
                            splitter.feed(chunk, 0, read, ::submitNal)
                        }
                    }
                    splitter.flush(::submitNal)
                    codec?.let { drainDecoderOutput(it) }
                } catch (e: Exception) {
                    if (e is CancellationException) throw e
                    if (!everRenderedFrame) {
                        if (useCustomSize && targetSize != null) {
                            useCustomSize = false
                            continue
                        }
                        return false
                    }
                } finally {
                    runCatching { adbStream.close() }
                    if (activeAdbStream === adbStream) activeAdbStream = null
                    codec?.let { dec ->
                        runCatching { dec.stop() }
                        runCatching { dec.release() }
                        if (activeCodec === dec) activeCodec = null
                    }
                }

                if (renderedInThisRun == 0) {
                    if (useCustomSize && targetSize != null && !everRenderedFrame) {
                        // Retry once without --size in case OEM screenrecord rejected custom size
                        useCustomSize = false
                        continue
                    }
                    consecutiveEmptyRuns++
                    if (!everRenderedFrame || consecutiveEmptyRuns >= 2) {
                        return everRenderedFrame
                    }
                } else {
                    consecutiveEmptyRuns = 0
                }
            }
            return everRenderedFrame
        } finally {
            initialPreviewJob.cancel()
        }
    }

    private suspend fun runFallbackFrameLoop() {
        var useRaw = true
        var fpsWindowStartMs = System.currentTimeMillis()
        var frameCount = 0

        withContext(Dispatchers.Main) {
            viewport.setVideoStreamActive(false)
            onStatusChanged(if (useRaw) MirrorStreamMode.FAST_RAW else MirrorStreamMode.PNG_FALLBACK, 0)
        }

        while (scope.isActive && !isPaused()) {
            val frameStartMs = System.currentTimeMillis()
            val settings = getSettings()
            val decoded = if (useRaw) {
                runCatching {
                    decodeRawScreencapFrame(tv.rawScreenshot(), settings.resolutionLimit)
                }.getOrNull() ?: run {
                    useRaw = false
                    withContext(Dispatchers.Main) {
                        onStatusChanged(MirrorStreamMode.PNG_FALLBACK, 0)
                    }
                    decodeMirrorFrame(tv.screenshot(), settings.resolutionLimit)
                }
            } else {
                decodeMirrorFrame(tv.screenshot(), settings.resolutionLimit)
            }

            if (decoded != null) {
                frameCount++
                val nowMs = System.currentTimeMillis()
                val elapsed = nowMs - fpsWindowStartMs
                val reportedFps = if (elapsed >= 1_000L) {
                    val fps = ((frameCount * 1000L) / elapsed).toInt().coerceAtLeast(1)
                    frameCount = 0
                    fpsWindowStartMs = nowMs
                    fps
                } else {
                    -1
                }
                withContext(Dispatchers.Main) {
                    viewport.touchOverlay.setDecodedFrame(decoded)
                    viewport.setVideoDimensions(decoded.nativeWidth, decoded.nativeHeight)
                    if (reportedFps > 0) {
                        onStatusChanged(
                            if (useRaw) MirrorStreamMode.FAST_RAW else MirrorStreamMode.PNG_FALLBACK,
                            reportedFps
                        )
                    }
                }
            }

            val targetIntervalMs = computeMirrorFrameIntervalMs(settings.framerateLimitFps)
            val spentMs = System.currentTimeMillis() - frameStartMs
            val sleepMs = (targetIntervalMs - spentMs).coerceAtLeast(8L)
            delay(sleepMs)
        }
    }
}
