package dev.a4tvbridge.independent

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.util.LruCache
import java.io.ByteArrayOutputStream
import java.io.File
import java.lang.ref.WeakReference
import java.util.Collections
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.zip.Inflater
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal sealed interface ManifestLabelValue {
    data class Literal(val text: String) : ManifestLabelValue
    data class ResourceRef(val resId: Int) : ManifestLabelValue
}

internal data class RemoteZipEntry(
    val name: String,
    val compressionMethod: Int,
    val compressedSize: Long,
    val uncompressedSize: Long,
    val localHeaderOffset: Long
)

internal data class ZipEocdInfo(
    val centralDirSize: Long,
    val centralDirOffset: Long,
    val entryCount: Int
)

internal object TvAppIconLoader {
    private const val ICON_MAX_PX = 128
    private const val TAIL_INITIAL_BYTES = 65_536
    private const val MAX_CD_BYTES = 2 * 1024 * 1024
    private const val MAX_ARSC_BYTES = 6_000_000L
    private const val MAX_ENTRY_BYTES = 6 * 1024 * 1024
    private const val LABEL_PREFS_NAME = "tv_app_labels_v1"

    private val memoryCache = object : LruCache<String, Bitmap>(8 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = (value.byteCount / 1024).coerceAtLeast(1)
    }
    private val failedSession = Collections.synchronizedSet(HashSet<String>())
    private val inFlight = Collections.synchronizedSet(HashSet<String>())
    private val waiters = HashMap<String, MutableList<Pair<WeakReference<android.view.View>, (Bitmap) -> Unit>>>()
    private val waitersLock = Any()

    // Real TV APK app labels (in-memory O(1) map + persistent SharedPreferences backing)
    private val labelMemoryCache = ConcurrentHashMap<String, String>()
    private val labelPathCache = ConcurrentHashMap<String, String>()
    private val labelFailedSession = Collections.synchronizedSet(HashSet<String>())
    private val labelInFlight = Collections.synchronizedSet(HashSet<String>())
    private val labelWaiters = HashMap<String, MutableList<Pair<WeakReference<android.view.View>, (String) -> Unit>>>()
    private val labelWaitersLock = Any()
    private val labelDiskLock = Any()
    @Volatile private var labelDiskLoaded = false

    private val loaderScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val adbMutex = Mutex()

    @Volatile private var cachedTvKey: String? = null
    @Volatile private var cachedApkPaths: Map<String, String> = emptyMap()

    /**
     * Pure O(1) in-memory lookup — zero disk I/O or PackageManager Binder IPC on the UI thread.
     */
    fun getCachedOrLocal(context: Context, packageName: String): Bitmap? =
        memoryCache.get(packageName)

    /**
     * Pure O(1) in-memory lookup for the authentic APK label extracted from the TV or phone.
     */
    fun getCachedLabel(packageName: String): String? =
        labelMemoryCache[packageName.lowercase()]

    fun warmLabelCache(context: Context) {
        if (labelDiskLoaded) return
        synchronized(labelDiskLock) {
            if (labelDiskLoaded) return
            runCatching {
                val prefs = context.applicationContext.getSharedPreferences(LABEL_PREFS_NAME, Context.MODE_PRIVATE)
                for ((key, value) in prefs.all) {
                    val str = value as? String ?: continue
                    when {
                        key.startsWith("l:") -> {
                            val pkg = key.removePrefix("l:")
                            sanitizeResolvedAppLabel(str, pkg)?.let { labelMemoryCache[pkg] = it }
                        }
                        key.startsWith("p:") -> {
                            val pkg = key.removePrefix("p:")
                            if (str.startsWith("/")) labelPathCache[pkg] = str
                        }
                    }
                }
            }
            labelDiskLoaded = true
        }
    }

    internal fun putCachedLabel(context: Context?, packageName: String, rawLabel: String, apkPath: String? = null): String? {
        val clean = sanitizeResolvedAppLabel(rawLabel, packageName) ?: return null
        val pkgLower = packageName.lowercase()
        labelMemoryCache[pkgLower] = clean
        if (!apkPath.isNullOrBlank()) labelPathCache[pkgLower] = apkPath
        if (context != null) {
            runCatching {
                val editor = context.applicationContext
                    .getSharedPreferences(LABEL_PREFS_NAME, Context.MODE_PRIVATE)
                    .edit()
                    .putString("l:$pkgLower", clean)
                if (!apkPath.isNullOrBlank()) editor.putString("p:$pkgLower", apkPath)
                editor.apply()
            }
        }
        return clean
    }

    fun clearSessionFailures() {
        failedSession.clear()
        labelFailedSession.clear()
        cachedTvKey = null
        cachedApkPaths = emptyMap()
    }

    internal fun clearLabelCacheForTests(context: Context? = null) {
        labelMemoryCache.clear()
        labelPathCache.clear()
        labelFailedSession.clear()
        labelDiskLoaded = false
        if (context != null) {
            runCatching {
                context.applicationContext
                    .getSharedPreferences(LABEL_PREFS_NAME, Context.MODE_PRIVATE)
                    .edit()
                    .clear()
                    .apply()
            }
        }
    }

    private fun loadDiskOrLocalIcon(context: Context, packageName: String): Bitmap? {
        memoryCache.get(packageName)?.let { return it }

        val diskFile = diskCacheFile(context, packageName)
        if (diskFile.isFile && diskFile.length() > 0L) {
            val decoded = runCatching { BitmapFactory.decodeFile(diskFile.absolutePath) }.getOrNull()
            if (decoded != null) {
                memoryCache.put(packageName, decoded)
                return decoded
            }
        }

        // Fast-path: if the same package is also installed on this phone, use its real icon off-thread.
        val localIcon = runCatching {
            val drawable = context.packageManager.getApplicationIcon(packageName)
            drawableToBitmap(drawable, ICON_MAX_PX)
        }.getOrNull()
        if (localIcon != null) {
            memoryCache.put(packageName, localIcon)
            return localIcon
        }
        return null
    }

    fun requestFromTv(
        activity: BridgeActivity,
        packageName: String,
        targetView: android.view.View,
        onLoaded: (Bitmap) -> Unit
    ) {
        val tv = activity.connection
        val tvKey = tv?.let { "${it.serial}@${it.address}" }
        val cacheKey = tvKey?.let { "$it|$packageName" }
        if (cacheKey != null && cacheKey in failedSession && memoryCache.get(packageName) == null) {
            // Still allow fast disk/local hit even if remote extraction failed earlier
        }

        val shouldLaunch: Boolean
        synchronized(waitersLock) {
            val list = waiters.getOrPut(packageName) { mutableListOf() }
            list += WeakReference(targetView) to onLoaded
            shouldLaunch = inFlight.add(packageName)
        }
        if (!shouldLaunch) return

        val appContext = activity.applicationContext
        loaderScope.launch {
            try {
                if (!hasActiveWaiter(packageName)) return@launch

                // 1. Check disk cache & local phone PackageManager off-thread without touching ADB
                val localOrDisk = loadDiskOrLocalIcon(appContext, packageName)
                if (localOrDisk != null) {
                    val callbacks = takeWaiters(packageName)
                    withContext(Dispatchers.Main) {
                        for ((ref, cb) in callbacks) {
                            val v = ref.get()
                            if (v != null && v.isAttachedToWindow) cb(localOrDisk)
                        }
                    }
                    return@launch
                }

                // 2. Fall back to remote TV APK icon extraction if connected and not previously failed
                if (tv == null || tvKey == null || cacheKey == null || cacheKey in failedSession) {
                    takeWaiters(packageName)
                    return@launch
                }

                val bitmap = adbMutex.withLock {
                    if (!hasActiveWaiter(packageName)) return@withLock null
                    memoryCache.get(packageName)?.let { return@withLock it }
                    extractIconFromTv(appContext, tv, tvKey, packageName)
                }

                if (bitmap != null) {
                    memoryCache.put(packageName, bitmap)
                    saveDiskCache(appContext, packageName, bitmap)
                    val callbacks = takeWaiters(packageName)
                    withContext(Dispatchers.Main) {
                        for ((ref, cb) in callbacks) {
                            val v = ref.get()
                            if (v != null && v.isAttachedToWindow) cb(bitmap)
                        }
                    }
                } else {
                    failedSession += cacheKey
                    takeWaiters(packageName)
                }
            } catch (_: Exception) {
                if (cacheKey != null) failedSession += cacheKey
                takeWaiters(packageName)
            } finally {
                inFlight.remove(packageName)
            }
        }
    }

    fun requestLabelFromTv(
        activity: BridgeActivity,
        packageName: String,
        targetView: android.view.View,
        onLoaded: (String) -> Unit
    ) {
        val pkgLower = packageName.lowercase()
        val tv = activity.connection
        val tvKey = tv?.let { "${it.serial}@${it.address}" }
        val cacheKey = tvKey?.let { "$it|$pkgLower" }

        val shouldLaunch: Boolean
        synchronized(labelWaitersLock) {
            val list = labelWaiters.getOrPut(pkgLower) { mutableListOf() }
            list += WeakReference(targetView) to onLoaded
            shouldLaunch = labelInFlight.add(pkgLower)
        }
        if (!shouldLaunch) return

        val appContext = activity.applicationContext
        loaderScope.launch {
            try {
                if (!hasActiveLabelWaiter(pkgLower)) return@launch
                warmLabelCache(appContext)

                // 1. Check persisted cache first (fast, zero ADB)
                val cached = labelMemoryCache[pkgLower]
                if (cached != null) {
                    deliverLabel(pkgLower, cached)
                    return@launch
                }

                // 2. Fast-path: if the same package is also installed on this phone, use its real label
                val localLabel = loadLocalPhoneLabel(appContext, packageName)
                if (localLabel != null) {
                    val stored = putCachedLabel(appContext, packageName, localLabel)
                    if (stored != null) {
                        deliverLabel(pkgLower, stored)
                        return@launch
                    }
                }

                // 3. Extract authentic android:label from the TV's APK (AndroidManifest.xml + resources.arsc)
                if (tv == null || tvKey == null || cacheKey == null || cacheKey in labelFailedSession) {
                    takeLabelWaiters(pkgLower)
                    return@launch
                }

                val extracted = adbMutex.withLock {
                    if (!hasActiveLabelWaiter(pkgLower)) return@withLock null
                    labelMemoryCache[pkgLower]?.let { return@withLock it }
                    extractLabelFromTv(appContext, tv, tvKey, packageName)
                }

                if (extracted != null) {
                    deliverLabel(pkgLower, extracted)
                } else {
                    labelFailedSession += cacheKey
                    takeLabelWaiters(pkgLower)
                }
            } catch (_: Exception) {
                if (cacheKey != null) labelFailedSession += cacheKey
                takeLabelWaiters(pkgLower)
            } finally {
                labelInFlight.remove(pkgLower)
            }
        }
    }

    private fun loadLocalPhoneLabel(context: Context, packageName: String): String? = runCatching {
        val pm = context.packageManager
        val info = pm.getApplicationInfo(packageName, 0)
        val raw = pm.getApplicationLabel(info)?.toString()
        sanitizeResolvedAppLabel(raw, packageName)
    }.getOrNull()

    private suspend fun deliverLabel(pkgLower: String, label: String) {
        val callbacks = takeLabelWaiters(pkgLower)
        if (callbacks.isEmpty()) return
        withContext(Dispatchers.Main) {
            for ((ref, cb) in callbacks) {
                val v = ref.get()
                if (v != null && v.isAttachedToWindow) cb(label)
            }
        }
    }

    private fun notifyLabelWaitersAsync(pkgLower: String, label: String) {
        val callbacks = takeLabelWaiters(pkgLower)
        if (callbacks.isEmpty()) return
        loaderScope.launch(Dispatchers.Main) {
            for ((ref, cb) in callbacks) {
                val v = ref.get()
                if (v != null && v.isAttachedToWindow) cb(label)
            }
        }
    }

    private fun hasActiveWaiter(packageName: String): Boolean = synchronized(waitersLock) {
        val list = waiters[packageName] ?: return false
        list.removeAll { it.first.get() == null }
        list.isNotEmpty()
    }

    private fun takeWaiters(packageName: String): List<Pair<WeakReference<android.view.View>, (Bitmap) -> Unit>> =
        synchronized(waitersLock) { waiters.remove(packageName).orEmpty() }

    private fun hasActiveLabelWaiter(pkgLower: String): Boolean = synchronized(labelWaitersLock) {
        val list = labelWaiters[pkgLower] ?: return false
        list.removeAll { it.first.get() == null }
        list.isNotEmpty()
    }

    private fun takeLabelWaiters(pkgLower: String): List<Pair<WeakReference<android.view.View>, (String) -> Unit>> =
        synchronized(labelWaitersLock) { labelWaiters.remove(pkgLower).orEmpty() }

    private fun diskCacheFile(context: Context, packageName: String): File {
        val dir = File(context.cacheDir, "tv_app_icons")
        if (!dir.exists()) dir.mkdirs()
        val safe = packageName.replace(Regex("[^A-Za-z0-9._-]"), "_")
        return File(dir, "$safe.png")
    }

    private fun saveDiskCache(context: Context, packageName: String, bitmap: Bitmap) {
        runCatching {
            val target = diskCacheFile(context, packageName)
            val tmp = File(target.parentFile, "${target.name}.tmp")
            tmp.outputStream().use { out ->
                bitmap.compress(Bitmap.CompressFormat.PNG, 92, out)
            }
            if (!tmp.renameTo(target)) tmp.delete()
        }
    }

    private fun ensureApkPaths(tv: TvConnection, tvKey: String): Map<String, String> {
        if (cachedTvKey == tvKey && cachedApkPaths.isNotEmpty()) return cachedApkPaths
        val fresh = runCatching { tv.packageApkPaths() }.getOrDefault(emptyMap())
        if (fresh.isNotEmpty()) {
            cachedTvKey = tvKey
            cachedApkPaths = fresh
            // Invalidate cached labels for any package whose APK path changed (i.e. updated on TV)
            for ((pkg, newPath) in fresh) {
                val lower = pkg.lowercase()
                val oldPath = labelPathCache[lower]
                if (oldPath != null && oldPath != newPath) {
                    labelMemoryCache.remove(lower)
                    labelPathCache.remove(lower)
                }
            }
        }
        return fresh
    }

    private fun extractIconFromTv(
        appContext: Context,
        tv: TvConnection,
        tvKey: String,
        packageName: String
    ): Bitmap? {
        val basePath = ensureApkPaths(tv, tvKey)[packageName]
            ?: runCatching { tv.packageSplitPaths(packageName).firstOrNull() }.getOrNull()
            ?: return null

        val entries = readRemoteZipDirectory(tv, basePath) ?: return null
        val pkgLower = packageName.lowercase()
        val needLabel = labelMemoryCache[pkgLower] == null
        var manifestBytes: ByteArray? = null
        var arscBytes: ByteArray? = null

        val manifestEntry = entries.firstOrNull { it.name == "AndroidManifest.xml" }
        val arscEntry = entries.firstOrNull { it.name == "resources.arsc" && it.compressedSize <= MAX_ARSC_BYTES }

        fun loadManifest(): ByteArray? {
            if (manifestBytes == null && manifestEntry != null) {
                manifestBytes = readRemoteZipEntry(tv, basePath, manifestEntry)
            }
            return manifestBytes
        }

        fun loadArsc(): ByteArray? {
            if (arscBytes == null && arscEntry != null) {
                arscBytes = readRemoteZipEntry(tv, basePath, arscEntry)
            }
            return arscBytes
        }

        var iconBitmap: Bitmap? = null

        // 1. Fast path: standard unobfuscated icon entry in base.apk
        pickIconEntryByName(entries)?.let { entry ->
            iconBitmap = decodeZipIcon(tv, basePath, entry)
        }

        // 2. AAPT2-optimized / obfuscated APK path: resolve via AndroidManifest.xml + resources.arsc
        if (iconBitmap == null && manifestEntry != null && arscEntry != null) {
            val mBytes = loadManifest()
            val iconResIds = mBytes?.let(::parseManifestIconResIds).orEmpty()
            if (iconResIds.isNotEmpty()) {
                val aBytes = loadArsc()
                if (aBytes != null) {
                    iconBitmap = resolveIconViaArsc(tv, packageName, basePath, entries, aBytes, iconResIds)
                }
            }
        }

        // Coalesced single-pass label extraction while we already have the ZIP directory / manifest / arsc
        if (needLabel) {
            val resolvedLabel = resolveLabelUsingLoadedApk(packageName, ::loadManifest, ::loadArsc)
            if (resolvedLabel != null) {
                val stored = putCachedLabel(appContext, packageName, resolvedLabel, basePath)
                if (stored != null) notifyLabelWaitersAsync(pkgLower, stored)
            }
        }

        if (iconBitmap != null) return iconBitmap

        // 3. Density split APK fallback (e.g., split_config.xxhdpi.apk / split_config.xhdpi.apk)
        val splits = runCatching { tv.packageSplitPaths(packageName) }.getOrDefault(emptyList())
            .filter { it != basePath && it.contains("dpi", ignoreCase = true) }
        for (splitPath in splits.take(2)) {
            val splitEntries = readRemoteZipDirectory(tv, splitPath) ?: continue
            pickIconEntryByName(splitEntries)?.let { entry ->
                decodeZipIcon(tv, splitPath, entry)?.let { return it }
            }
        }
        return null
    }

    private fun extractLabelFromTv(
        appContext: Context,
        tv: TvConnection,
        tvKey: String,
        packageName: String
    ): String? {
        val basePath = ensureApkPaths(tv, tvKey)[packageName]
            ?: runCatching { tv.packageSplitPaths(packageName).firstOrNull() }.getOrNull()
            ?: return null

        val entries = readRemoteZipDirectory(tv, basePath) ?: return null
        val manifestEntry = entries.firstOrNull { it.name == "AndroidManifest.xml" } ?: return null
        val arscEntry = entries.firstOrNull { it.name == "resources.arsc" && it.compressedSize <= MAX_ARSC_BYTES }

        var manifestBytes: ByteArray? = null
        var arscBytes: ByteArray? = null
        val resolved = resolveLabelUsingLoadedApk(
            packageName = packageName,
            loadManifest = {
                if (manifestBytes == null) manifestBytes = readRemoteZipEntry(tv, basePath, manifestEntry)
                manifestBytes
            },
            loadArsc = {
                if (arscBytes == null && arscEntry != null) arscBytes = readRemoteZipEntry(tv, basePath, arscEntry)
                arscBytes
            }
        ) ?: return null

        return putCachedLabel(appContext, packageName, resolved, basePath)
    }

    private fun resolveLabelUsingLoadedApk(
        packageName: String,
        loadManifest: () -> ByteArray?,
        loadArsc: () -> ByteArray?
    ): String? {
        val manifestBytes = loadManifest() ?: return null
        val candidates = parseManifestAppLabels(manifestBytes)
        if (candidates.isEmpty()) return null

        for (candidate in candidates) {
            when (candidate) {
                is ManifestLabelValue.Literal -> {
                    sanitizeResolvedAppLabel(candidate.text, packageName)?.let { return it }
                }
                is ManifestLabelValue.ResourceRef -> {
                    val arscBytes = loadArsc() ?: continue
                    val resolved = resolveStringFromArsc(arscBytes, candidate.resId)
                    sanitizeResolvedAppLabel(resolved, packageName)?.let { return it }
                }
            }
        }
        return null
    }

    private fun resolveIconViaArsc(
        tv: TvConnection,
        packageName: String,
        basePath: String,
        baseEntries: List<RemoteZipEntry>,
        arscBytes: ByteArray,
        iconResIds: List<Int>
    ): Bitmap? {
        val byName = baseEntries.associateBy { it.name }
        val candidatePaths = mutableListOf<String>()
        val xmlPaths = mutableListOf<String>()

        for (resId in iconResIds) {
            val paths = resolvePathsFromArsc(arscBytes, resId)
            for (path in paths) {
                when {
                    isRasterImagePath(path) -> candidatePaths += path
                    path.endsWith(".xml", ignoreCase = true) -> xmlPaths += path
                }
            }
        }

        // If only adaptive-icon XML paths were found, inspect XML to extract <foreground android:drawable="@0x7f...">
        if (candidatePaths.isEmpty() && xmlPaths.isNotEmpty()) {
            for (xmlPath in xmlPaths.distinct().take(2)) {
                val xmlEntry = byName[xmlPath] ?: continue
                val xmlBytes = readRemoteZipEntry(tv, basePath, xmlEntry) ?: continue
                val fgIds = parseAdaptiveForegroundResIds(xmlBytes)
                for (fgId in fgIds) {
                    for (path in resolvePathsFromArsc(arscBytes, fgId)) {
                        if (isRasterImagePath(path)) candidatePaths += path
                    }
                }
            }
        }

        if (candidatePaths.isEmpty()) return null

        // Try direct matches in base.apk first (preferring larger raster files / higher density)
        val matchedInBase = candidatePaths.distinct().mapNotNull { byName[it] }
            .sortedByDescending { scoreResolvedEntry(it) }
        for (entry in matchedInBase.take(2)) {
            decodeZipIcon(tv, basePath, entry)?.let { return it }
        }

        // If resource lives in a density split APK, check split APKs
        val splitPaths = runCatching { tv.packageSplitPaths(packageName) }.getOrDefault(emptyList())
            .filter { it != basePath }
        for (splitPath in splitPaths.take(3)) {
            val splitEntries = readRemoteZipDirectory(tv, splitPath) ?: continue
            val splitMap = splitEntries.associateBy { it.name }
            val matchedInSplit = candidatePaths.distinct().mapNotNull { splitMap[it] }
                .sortedByDescending { scoreResolvedEntry(it) }
            for (entry in matchedInSplit.take(1)) {
                decodeZipIcon(tv, splitPath, entry)?.let { return it }
            }
        }
        return null
    }

    private fun readRemoteZipDirectory(tv: TvConnection, apkPath: String): List<RemoteZipEntry>? {
        val tail = tv.readRemoteTail(apkPath, TAIL_INITIAL_BYTES)
        if (tail.size < 22) return null
        val eocd = parseZipEocd(tail) ?: return null
        if (eocd.centralDirSize <= 0L || eocd.centralDirSize > MAX_CD_BYTES) return null

        val eocdPosInTail = findEocdOffset(tail)
        if (eocdPosInTail < 0) return null
        val cdSizeInt = eocd.centralDirSize.toInt()
        val cdStartInTail = eocdPosInTail - cdSizeInt
        if (cdStartInTail >= 0) {
            return parseZipCentralDirectory(tail, cdStartInTail, eocd.centralDirSize)
        }

        // Central Directory is larger than 64KB; read the exact Central Directory byte range.
        val cdBytes = tv.readRemoteRange(apkPath, eocd.centralDirOffset, cdSizeInt)
        if (cdBytes.size < cdSizeInt) return null
        return parseZipCentralDirectory(cdBytes, 0, eocd.centralDirSize)
    }

    private fun readRemoteZipEntry(tv: TvConnection, apkPath: String, entry: RemoteZipEntry): ByteArray? {
        if (entry.compressedSize <= 0L || entry.compressedSize > MAX_ENTRY_BYTES) return null
        val readSize = (30 + entry.name.toByteArray().size + 512 + entry.compressedSize).toInt()
            .coerceAtMost(MAX_ENTRY_BYTES + 2048)
        val chunk = tv.readRemoteRange(apkPath, entry.localHeaderOffset, readSize)
        if (chunk.size < 30) return null
        return extractZipEntryPayload(chunk, entry)
    }

    private fun decodeZipIcon(tv: TvConnection, apkPath: String, entry: RemoteZipEntry): Bitmap? {
        val payload = readRemoteZipEntry(tv, apkPath, entry) ?: return null
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(payload, 0, payload.size, opts)
        if (opts.outWidth <= 0 || opts.outHeight <= 0) return null

        val decodeOpts = BitmapFactory.Options().apply {
            var sample = 1
            while (opts.outWidth / sample > ICON_MAX_PX * 2 || opts.outHeight / sample > ICON_MAX_PX * 2) {
                sample *= 2
            }
            inSampleSize = sample
        }
        val raw = BitmapFactory.decodeByteArray(payload, 0, payload.size, decodeOpts) ?: return null
        return scaleDownBitmap(raw, ICON_MAX_PX)
    }

    private fun scaleDownBitmap(source: Bitmap, maxEdge: Int): Bitmap {
        val w = source.width
        val h = source.height
        if (w <= maxEdge && h <= maxEdge) return source
        val ratio = maxEdge.toFloat() / maxOf(w, h).toFloat()
        val nw = (w * ratio).toInt().coerceAtLeast(1)
        val nh = (h * ratio).toInt().coerceAtLeast(1)
        val scaled = Bitmap.createScaledBitmap(source, nw, nh, true)
        if (scaled !== source) source.recycle()
        return scaled
    }

    private fun drawableToBitmap(drawable: Drawable, sizePx: Int): Bitmap? {
        if (drawable is BitmapDrawable && drawable.bitmap != null) {
            return scaleDownBitmap(drawable.bitmap.copy(Bitmap.Config.ARGB_8888, false), sizePx)
        }
        val bitmap = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        drawable.setBounds(0, 0, sizePx, sizePx)
        drawable.draw(canvas)
        return bitmap
    }
}

internal fun parsePackageApkPaths(input: String): Map<String, String> {
    val result = HashMap<String, String>()
    for (raw in input.lineSequence()) {
        val line = raw.trim()
        if (!line.startsWith("package:")) continue
        val body = line.removePrefix("package:")
        val eq = body.lastIndexOf('=')
        if (eq <= 0 || eq >= body.lastIndex) continue
        val path = body.substring(0, eq).trim()
        val pkg = body.substring(eq + 1).trim()
        if (path.startsWith("/") && pkg.isNotBlank()) {
            result[pkg] = path
        }
    }
    return result
}

internal fun isRasterImagePath(path: String): Boolean {
    val lower = path.lowercase()
    if (lower.endsWith(".9.png")) return false
    return lower.endsWith(".png") || lower.endsWith(".webp") || lower.endsWith(".jpg") || lower.endsWith(".jpeg")
}

internal fun pickIconEntryByName(entries: List<RemoteZipEntry>): RemoteZipEntry? {
    var best: RemoteZipEntry? = null
    var bestScore = Int.MIN_VALUE
    for (entry in entries) {
        val score = scoreNamedIconEntry(entry)
        if (score > bestScore) {
            bestScore = score
            best = entry
        }
    }
    return if (bestScore > 0) best else null
}

private fun scoreNamedIconEntry(entry: RemoteZipEntry): Int {
    val lower = entry.name.lowercase()
    if (!isRasterImagePath(lower)) return -1
    if (entry.uncompressedSize !in 200L..2_500_000L) return -1
    if (!lower.startsWith("res/")) return -1

    val fileName = lower.substringAfterLast('/')
    val base = fileName.substringBeforeLast('.')
    val excluded = listOf(
        "abc_", "ic_stat_", "notification", "notif", "monochrome", "ic_launcher_background",
        "splash", "onboarding", "placeholder", "ic_arrow", "ic_back", "ic_close", "ic_search",
        "ic_dialog", "ic_menu", "ic_action", "ic_play", "ic_pause", "ic_check", "ic_delete",
        "ic_add", "ic_edit", "ic_share", "ic_warning", "ic_error", "btn_", "bg_"
    )
    if (excluded.any { it in base }) return -1

    val nameScore = when {
        base == "ic_launcher" -> 1000
        base == "ic_launcher_round" -> 960
        base in setOf("app_icon", "ic_app", "ic_app_icon", "launcher_icon", "appicon", "icon_app") -> 940
        base == "ic_launcher_foreground" || base == "launcher_foreground" -> 840
        base in setOf("ic_tv_icon", "tv_icon", "ic_launcher_tv", "app_logo", "ic_logo") -> 800
        base == "icon" || base == "logo" -> 700
        base.startsWith("ic_launcher") -> 760
        base in setOf("tv_banner", "ic_banner", "app_banner", "banner") -> 520
        base.contains("launcher") && !base.contains("background") -> 600
        base.contains("app_icon") || base.contains("tv_banner") -> 500
        else -> return -1
    }

    val dirScore = when {
        lower.startsWith("res/mipmap") -> 70
        lower.startsWith("res/drawable") -> 30
        else -> 0
    }
    val densityScore = when {
        "xxhdpi" in lower -> 80
        "xhdpi" in lower -> 75
        "xxxhdpi" in lower -> 70
        "hdpi" in lower -> 55
        "tvdpi" in lower -> 50
        "nodpi" in lower || "anydpi" in lower -> 45
        "mdpi" in lower -> 35
        "ldpi" in lower -> 15
        else -> 40
    }
    val sizeBonus = if (entry.uncompressedSize in 2_000L..250_000L) 20 else 0
    return nameScore + dirScore + densityScore + sizeBonus
}

private fun scoreResolvedEntry(entry: RemoteZipEntry): Int {
    val lower = entry.name.lowercase()
    val densityScore = when {
        "xxhdpi" in lower -> 80
        "xhdpi" in lower -> 75
        "xxxhdpi" in lower -> 70
        "hdpi" in lower -> 55
        "tvdpi" in lower -> 50
        else -> 40
    }
    val sizeScore = (entry.uncompressedSize.coerceAtMost(200_000L) / 2000L).toInt()
    return densityScore + sizeScore
}

internal fun findEocdOffset(bytes: ByteArray): Int {
    val minPos = maxOf(0, bytes.size - 65_557)
    for (i in bytes.size - 22 downTo minPos) {
        if (bytes[i] == 0x50.toByte() &&
            bytes[i + 1] == 0x4B.toByte() &&
            bytes[i + 2] == 0x05.toByte() &&
            bytes[i + 3] == 0x06.toByte()
        ) {
            val commentLen = u16(bytes, i + 20)
            if (i + 22 + commentLen == bytes.size) return i
        }
    }
    return -1
}

internal fun parseZipEocd(tailBytes: ByteArray): ZipEocdInfo? {
    val pos = findEocdOffset(tailBytes)
    if (pos < 0) return null
    val entryCount = u16(tailBytes, pos + 10)
    val cdSize = u32(tailBytes, pos + 12)
    val cdOffset = u32(tailBytes, pos + 16)
    return ZipEocdInfo(cdSize, cdOffset, entryCount)
}

internal fun parseZipCentralDirectory(bytes: ByteArray, offsetInBuffer: Int, cdSize: Long): List<RemoteZipEntry> {
    val entries = ArrayList<RemoteZipEntry>()
    val end = minOf(bytes.size, offsetInBuffer + cdSize.toInt())
    var pos = offsetInBuffer
    while (pos + 46 <= end) {
        if (i32(bytes, pos) != 0x02014b50) break
        val method = u16(bytes, pos + 10)
        val compSize = u32(bytes, pos + 20)
        val uncompSize = u32(bytes, pos + 24)
        val nameLen = u16(bytes, pos + 28)
        val extraLen = u16(bytes, pos + 30)
        val commentLen = u16(bytes, pos + 32)
        val localOffset = u32(bytes, pos + 42)
        val next = pos + 46 + nameLen + extraLen + commentLen
        if (next > end) break
        val name = String(bytes, pos + 46, nameLen, Charsets.UTF_8)
        entries += RemoteZipEntry(name, method, compSize, uncompSize, localOffset)
        pos = next
    }
    return entries
}

internal fun extractZipEntryPayload(localChunk: ByteArray, entry: RemoteZipEntry): ByteArray? {
    if (localChunk.size < 30 || i32(localChunk, 0) != 0x04034b50) return null
    val nameLen = u16(localChunk, 26)
    val extraLen = u16(localChunk, 28)
    val dataStart = 30 + nameLen + extraLen
    val compSize = entry.compressedSize.toInt()
    if (compSize < 0 || dataStart + compSize > localChunk.size) return null

    return when (entry.compressionMethod) {
        0 -> localChunk.copyOfRange(dataStart, dataStart + compSize)
        8 -> {
            val inflater = Inflater(true)
            try {
                inflater.setInput(localChunk, dataStart, compSize)
                val out = ByteArrayOutputStream(entry.uncompressedSize.toInt().coerceIn(256, 512_000))
                val buf = ByteArray(8192)
                val maxOut = maxOf(entry.uncompressedSize, 6_000_000L).coerceAtMost(12_000_000L)
                while (!inflater.finished()) {
                    val count = inflater.inflate(buf)
                    if (count <= 0) {
                        if (inflater.needsInput() || inflater.needsDictionary()) break
                    } else {
                        if (out.size() + count > maxOut) return null
                        out.write(buf, 0, count)
                    }
                }
                out.toByteArray()
            } catch (_: Exception) {
                null
            } finally {
                inflater.end()
            }
        }
        else -> null
    }
}

internal fun parseManifestIconResIds(axml: ByteArray): List<Int> =
    parseAxmlRefAttributes(
        axml = axml,
        targetTag = "application",
        preferredAttrResIds = intArrayOf(0x01010002, 0x0101052c, 0x010103f2), // icon, roundIcon, banner
        preferredAttrNames = setOf("icon", "roundIcon", "banner")
    )

internal fun parseAdaptiveForegroundResIds(axml: ByteArray): List<Int> =
    parseAxmlRefAttributes(
        axml = axml,
        targetTag = "foreground",
        preferredAttrResIds = intArrayOf(0x01010199), // drawable
        preferredAttrNames = setOf("drawable")
    )

private val RAW_PACKAGE_OR_CLASS_LABEL_REGEX =
    Regex("""^[a-z][a-z0-9_]*(\.[a-z0-9_]+){2,}(\.[A-Za-z0-9_$]+)?$""")

internal fun sanitizeResolvedAppLabel(raw: String?, packageName: String): String? {
    val cleaned = raw?.replace(Regex("\\s+"), " ")?.trim().orEmpty()
    if (cleaned.isEmpty() || cleaned.length > 80) return null
    if (cleaned.startsWith("@") || cleaned.startsWith("?")) return null
    if (cleaned.equals(packageName, ignoreCase = true)) return null
    if (RAW_PACKAGE_OR_CLASS_LABEL_REGEX.matches(cleaned)) return null
    return cleaned
}

/**
 * Extracts `android:label` candidates from a compiled binary AndroidManifest.xml (AXML):
 * 1. `<application android:label="...">` (matches Android PackageManager.getApplicationLabel)
 * 2. Launcher `<activity>` / `<activity-alias>` (LEANBACK_LAUNCHER or LAUNCHER intent-filter)
 * 3. Any remaining `<activity>` with an explicit label as fallback
 */
internal fun parseManifestAppLabels(axml: ByteArray): List<ManifestLabelValue> {
    if (axml.size < 8 || u16(axml, 0) != 0x0003) return emptyList()
    var pos = u16(axml, 2)
    var strings: List<String> = emptyList()
    var resMap: IntArray = IntArray(0)

    val appLabels = mutableListOf<ManifestLabelValue>()
    val launcherActivityLabels = mutableListOf<ManifestLabelValue>()
    val otherActivityLabels = mutableListOf<ManifestLabelValue>()

    var inActivity = false
    var currentActivityLabel: ManifestLabelValue? = null
    var currentActivityIsLauncher = false

    fun readLabelAttr(chunkPos: Int, chunkEnd: Int): ManifestLabelValue? {
        val attrStart = u16(axml, chunkPos + 24)
        val attrSize = u16(axml, chunkPos + 26)
        val attrCount = u16(axml, chunkPos + 28)
        val attrsBase = chunkPos + 16 + attrStart
        for (i in 0 until attrCount) {
            val aPos = attrsBase + i * attrSize
            if (aPos + 20 > chunkEnd) break
            val attrNameIdx = i32(axml, aPos + 4)
            val attrResId = if (attrNameIdx in resMap.indices) resMap[attrNameIdx] else 0
            val attrName = strings.getOrNull(attrNameIdx)
            if (attrResId == 0x01010001 || attrName == "label") {
                val rawValueIdx = i32(axml, aPos + 8)
                val valueType = axml[aPos + 15].toInt() and 0xFF
                val valueData = i32(axml, aPos + 16)
                when {
                    valueType == 0x03 -> {
                        val literal = strings.getOrNull(valueData)
                            ?: if (rawValueIdx >= 0) strings.getOrNull(rawValueIdx) else null
                        if (!literal.isNullOrBlank()) return ManifestLabelValue.Literal(literal)
                    }
                    valueType == 0x01 && valueData != 0 -> {
                        return ManifestLabelValue.ResourceRef(valueData)
                    }
                    rawValueIdx >= 0 -> {
                        val literal = strings.getOrNull(rawValueIdx)
                        if (!literal.isNullOrBlank()) return ManifestLabelValue.Literal(literal)
                    }
                }
            }
        }
        return null
    }

    fun readNameAttr(chunkPos: Int, chunkEnd: Int): String? {
        val attrStart = u16(axml, chunkPos + 24)
        val attrSize = u16(axml, chunkPos + 26)
        val attrCount = u16(axml, chunkPos + 28)
        val attrsBase = chunkPos + 16 + attrStart
        for (i in 0 until attrCount) {
            val aPos = attrsBase + i * attrSize
            if (aPos + 20 > chunkEnd) break
            val attrNameIdx = i32(axml, aPos + 4)
            val attrResId = if (attrNameIdx in resMap.indices) resMap[attrNameIdx] else 0
            val attrName = strings.getOrNull(attrNameIdx)
            if (attrResId == 0x01010003 || attrName == "name") {
                val rawValueIdx = i32(axml, aPos + 8)
                val valueType = axml[aPos + 15].toInt() and 0xFF
                val valueData = i32(axml, aPos + 16)
                if (valueType == 0x03) return strings.getOrNull(valueData)
                if (rawValueIdx >= 0) return strings.getOrNull(rawValueIdx)
            }
        }
        return null
    }

    while (pos + 8 <= axml.size) {
        val type = u16(axml, pos)
        val headerSize = u16(axml, pos + 2)
        val chunkSize = i32(axml, pos + 4)
        if (chunkSize < 8 || pos + chunkSize > axml.size) break
        val chunkEnd = pos + chunkSize

        when (type) {
            0x0001 -> strings = parseStringPool(axml, pos)
            0x0180 -> {
                val count = (chunkSize - headerSize) / 4
                if (count > 0) {
                    resMap = IntArray(count) { idx -> i32(axml, pos + headerSize + idx * 4) }
                }
            }
            0x0102 -> {
                if (pos + 36 <= chunkEnd) {
                    val tagName = strings.getOrNull(i32(axml, pos + 20))
                    when (tagName) {
                        "application" -> {
                            readLabelAttr(pos, chunkEnd)?.let { appLabels += it }
                        }
                        "activity", "activity-alias" -> {
                            inActivity = true
                            currentActivityLabel = readLabelAttr(pos, chunkEnd)
                            currentActivityIsLauncher = false
                        }
                        "category" -> {
                            if (inActivity) {
                                val catName = readNameAttr(pos, chunkEnd)
                                if (catName == "android.intent.category.LEANBACK_LAUNCHER" ||
                                    catName == "android.intent.category.LAUNCHER"
                                ) {
                                    currentActivityIsLauncher = true
                                }
                            }
                        }
                    }
                }
            }
            0x0103 -> {
                if (pos + 24 <= chunkEnd && inActivity) {
                    val tagName = strings.getOrNull(i32(axml, pos + 20))
                    if (tagName == "activity" || tagName == "activity-alias") {
                        currentActivityLabel?.let { lbl ->
                            if (currentActivityIsLauncher) launcherActivityLabels += lbl
                            else otherActivityLabels += lbl
                        }
                        inActivity = false
                        currentActivityLabel = null
                        currentActivityIsLauncher = false
                    }
                }
            }
        }
        pos += chunkSize
    }

    return (appLabels + launcherActivityLabels + otherActivityLabels).distinct()
}

private fun parseAxmlRefAttributes(
    axml: ByteArray,
    targetTag: String,
    preferredAttrResIds: IntArray,
    preferredAttrNames: Set<String>
): List<Int> {
    if (axml.size < 8 || u16(axml, 0) != 0x0003) return emptyList()
    var pos = u16(axml, 2)
    var strings: List<String> = emptyList()
    var resMap: IntArray = IntArray(0)
    val ordered = LinkedHashMap<Int, Int>() // priority -> resId

    while (pos + 8 <= axml.size) {
        val type = u16(axml, pos)
        val headerSize = u16(axml, pos + 2)
        val chunkSize = i32(axml, pos + 4)
        if (chunkSize < 8 || pos + chunkSize > axml.size) break

        when (type) {
            0x0001 -> strings = parseStringPool(axml, pos)
            0x0180 -> {
                val count = (chunkSize - headerSize) / 4
                if (count > 0) {
                    resMap = IntArray(count) { idx -> i32(axml, pos + headerSize + idx * 4) }
                }
            }
            0x0102 -> {
                if (pos + 36 <= pos + chunkSize) {
                    val nameIdx = i32(axml, pos + 20)
                    val tagName = strings.getOrNull(nameIdx)
                    if (tagName == targetTag) {
                        val attrStart = u16(axml, pos + 24)
                        val attrSize = u16(axml, pos + 26)
                        val attrCount = u16(axml, pos + 28)
                        val attrsBase = pos + 16 + attrStart
                        for (i in 0 until attrCount) {
                            val aPos = attrsBase + i * attrSize
                            if (aPos + 20 > pos + chunkSize) break
                            val attrNameIdx = i32(axml, aPos + 4)
                            val attrResId = if (attrNameIdx in resMap.indices) resMap[attrNameIdx] else 0
                            val attrName = strings.getOrNull(attrNameIdx)
                            val valueType = axml[aPos + 15].toInt() and 0xFF
                            val valueData = i32(axml, aPos + 16)
                            if (valueType == 0x01 && valueData != 0) {
                                val resPriority = preferredAttrResIds.indexOf(attrResId)
                                if (resPriority >= 0) {
                                    ordered[resPriority] = valueData
                                } else if (attrName in preferredAttrNames) {
                                    ordered[10 + i] = valueData
                                }
                            }
                        }
                        if (ordered.isNotEmpty()) {
                            return ordered.entries.sortedBy { it.key }.map { it.value }.distinct()
                        }
                    }
                }
            }
        }
        pos += chunkSize
    }
    return ordered.entries.sortedBy { it.key }.map { it.value }.distinct()
}

internal fun resolvePathsFromArsc(arsc: ByteArray, resId: Int): List<String> {
    if (arsc.size < 12 || u16(arsc, 0) != 0x0002) return emptyList()
    val targetPkgId = (resId ushr 24) and 0xFF
    val targetTypeId = (resId ushr 16) and 0xFF
    val targetEntryId = resId and 0xFFFF

    var globalStrings: List<String> = emptyList()
    val resolved = LinkedHashSet<String>()
    var pos = u16(arsc, 2)

    while (pos + 8 <= arsc.size) {
        val type = u16(arsc, pos)
        val headerSize = u16(arsc, pos + 2)
        val chunkSize = i32(arsc, pos + 4)
        if (chunkSize < 8 || pos + chunkSize > arsc.size) break

        if (type == 0x0001 && globalStrings.isEmpty()) {
            globalStrings = parseStringPool(arsc, pos)
        } else if (type == 0x0200) {
            val pkgId = i32(arsc, pos + 8)
            if (pkgId == targetPkgId) {
                var subPos = pos + headerSize
                val pkgEnd = pos + chunkSize
                while (subPos + 8 <= pkgEnd) {
                    val subType = u16(arsc, subPos)
                    val subHeaderSize = u16(arsc, subPos + 2)
                    val subSize = i32(arsc, subPos + 4)
                    if (subSize < 8 || subPos + subSize > pkgEnd) break

                    if (subType == 0x0201 && subPos + 20 <= pkgEnd) {
                        val typeId = arsc[subPos + 8].toInt() and 0xFF
                        val flags = arsc[subPos + 9].toInt() and 0xFF
                        val entryCount = i32(arsc, subPos + 12)
                        val entriesStart = i32(arsc, subPos + 16)
                        if (typeId == targetTypeId && entryCount > 0) {
                            val relOffset = findArscEntryOffset(arsc, subPos, subHeaderSize, subSize, flags, entryCount, targetEntryId)
                            if (relOffset >= 0) {
                                val ePos = subPos + entriesStart + relOffset
                                if (ePos + 8 <= subPos + subSize) {
                                    val eSize = u16(arsc, ePos)
                                    val eFlags = u16(arsc, ePos + 2)
                                    val isComplex = (eFlags and 0x01) != 0
                                    val isCompact = (eFlags and 0x08) != 0
                                    if (isCompact) {
                                        val valType = (eFlags ushr 8) and 0xFF
                                        val valData = i32(arsc, ePos + 4)
                                        if (valType == 0x03) {
                                            globalStrings.getOrNull(valData)?.let { resolved += it }
                                        }
                                    } else if (!isComplex) {
                                        val valPos = ePos + eSize
                                        if (valPos + 8 <= subPos + subSize) {
                                            val valType = arsc[valPos + 3].toInt() and 0xFF
                                            val valData = i32(arsc, valPos + 4)
                                            if (valType == 0x03) {
                                                globalStrings.getOrNull(valData)?.let { resolved += it }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                    subPos += subSize
                }
            }
        }
        pos += chunkSize
    }
    return resolved.toList()
}

/**
 * Resolves a string resource ID (e.g., `@string/app_name`) from `resources.arsc` using
 * locale-aware `ResTable_config` scoring (preferring device locale -> default `values/` -> `en`),
 * O(1) lazy string-pool reads, and recursive reference-alias resolution.
 */
internal fun resolveStringFromArsc(
    arsc: ByteArray,
    resId: Int,
    preferredLang: String = Locale.getDefault().language,
    preferredCountry: String = Locale.getDefault().country,
    depth: Int = 0
): String? {
    if (depth > 4 || arsc.size < 12 || u16(arsc, 0) != 0x0002) return null
    val targetPkgId = (resId ushr 24) and 0xFF
    val targetTypeId = (resId ushr 16) and 0xFF
    val targetEntryId = resId and 0xFFFF
    val prefLang = preferredLang.lowercase(Locale.US)
    val prefCountry = preferredCountry.uppercase(Locale.US)

    var globalPoolStart = -1
    var bestScore = Int.MIN_VALUE
    var bestString: String? = null
    var pos = u16(arsc, 2)

    while (pos + 8 <= arsc.size) {
        val type = u16(arsc, pos)
        val headerSize = u16(arsc, pos + 2)
        val chunkSize = i32(arsc, pos + 4)
        if (chunkSize < 8 || pos + chunkSize > arsc.size) break

        if (type == 0x0001 && globalPoolStart < 0) {
            globalPoolStart = pos
        } else if (type == 0x0200 && globalPoolStart >= 0) {
            val pkgId = i32(arsc, pos + 8)
            if (pkgId == targetPkgId) {
                var subPos = pos + headerSize
                val pkgEnd = pos + chunkSize
                while (subPos + 8 <= pkgEnd) {
                    val subType = u16(arsc, subPos)
                    val subHeaderSize = u16(arsc, subPos + 2)
                    val subSize = i32(arsc, subPos + 4)
                    if (subSize < 8 || subPos + subSize > pkgEnd) break

                    if (subType == 0x0201 && subPos + 20 <= pkgEnd) {
                        val typeId = arsc[subPos + 8].toInt() and 0xFF
                        val flags = arsc[subPos + 9].toInt() and 0xFF
                        val entryCount = i32(arsc, subPos + 12)
                        val entriesStart = i32(arsc, subPos + 16)
                        if (typeId == targetTypeId && entryCount > 0) {
                            val relOffset = findArscEntryOffset(arsc, subPos, subHeaderSize, subSize, flags, entryCount, targetEntryId)
                            if (relOffset >= 0) {
                                val ePos = subPos + entriesStart + relOffset
                                if (ePos + 8 <= subPos + subSize) {
                                    val eSize = u16(arsc, ePos)
                                    val eFlags = u16(arsc, ePos + 2)
                                    val isComplex = (eFlags and 0x01) != 0
                                    val isCompact = (eFlags and 0x08) != 0
                                    var valType = -1
                                    var valData = 0
                                    if (isCompact) {
                                        valType = (eFlags ushr 8) and 0xFF
                                        valData = i32(arsc, ePos + 4)
                                    } else if (!isComplex) {
                                        val valPos = ePos + eSize
                                        if (valPos + 8 <= subPos + subSize) {
                                            valType = arsc[valPos + 3].toInt() and 0xFF
                                            valData = i32(arsc, valPos + 4)
                                        }
                                    }
                                    val candidate = when {
                                        valType == 0x03 -> readStringFromPool(arsc, globalPoolStart, valData)?.trim()
                                        valType == 0x01 && valData != 0 && valData != resId ->
                                            resolveStringFromArsc(arsc, valData, prefLang, prefCountry, depth + 1)
                                        else -> null
                                    }
                                    if (!candidate.isNullOrBlank()) {
                                        val score = scoreArscStringConfig(arsc, subPos, subHeaderSize, prefLang, prefCountry)
                                        if (score > bestScore) {
                                            bestScore = score
                                            bestString = candidate
                                        }
                                    }
                                }
                            }
                        }
                    }
                    subPos += subSize
                }
            }
        }
        pos += chunkSize
    }
    return bestString
}

private fun scoreArscStringConfig(
    arsc: ByteArray,
    subPos: Int,
    subHeaderSize: Int,
    prefLang: String,
    prefCountry: String
): Int {
    if (subHeaderSize < 32 || subPos + 32 > arsc.size) return 90
    val configSize = i32(arsc, subPos + 20)
    if (configSize < 12) return 90
    val mcc = u16(arsc, subPos + 24)
    val mnc = u16(arsc, subPos + 26)
    val l0 = arsc[subPos + 28].toInt() and 0xFF
    val l1 = arsc[subPos + 29].toInt() and 0xFF
    val c0 = arsc[subPos + 30].toInt() and 0xFF
    val c1 = arsc[subPos + 31].toInt() and 0xFF

    val isDefaultLocale = l0 == 0 && l1 == 0 && c0 == 0 && c1 == 0
    val lang = if (l0 in 0x61..0x7A && l1 in 0x61..0x7A) "${l0.toChar()}${l1.toChar()}" else ""
    val country = if (c0 in 0x41..0x5A && c1 in 0x41..0x5A) "${c0.toChar()}${c1.toChar()}" else ""
    val carrierPenalty = if (mcc != 0 || mnc != 0) -15 else 0

    val base = when {
        lang.isNotEmpty() && lang == prefLang && country.isNotEmpty() && country == prefCountry -> 100
        lang.isNotEmpty() && lang == prefLang && country.isEmpty() -> 95
        isDefaultLocale -> 90
        lang == "en" && country.isEmpty() -> 85
        lang == "en" -> 80
        lang.isNotEmpty() && lang == prefLang -> 75
        else -> 20
    }
    return base + carrierPenalty
}

private fun readStringFromPool(buf: ByteArray, chunkStart: Int, index: Int): String? {
    if (chunkStart < 0 || chunkStart + 28 > buf.size) return null
    val headerSize = u16(buf, chunkStart + 2)
    val chunkSize = i32(buf, chunkStart + 4)
    val chunkEnd = minOf(buf.size, chunkStart + chunkSize)
    val stringCount = i32(buf, chunkStart + 8)
    if (index !in 0 until stringCount) return null
    val flags = i32(buf, chunkStart + 16)
    val stringsStart = i32(buf, chunkStart + 20)
    val isUtf8 = (flags and 0x100) != 0

    val offPos = chunkStart + headerSize + index * 4
    if (offPos + 4 > chunkEnd) return null
    val dataBase = chunkStart + stringsStart
    var p = dataBase + i32(buf, offPos)
    if (p < dataBase || p >= chunkEnd) return null

    return if (isUtf8) {
        val b0 = buf[p++].toInt() and 0xFF
        if ((b0 and 0x80) != 0 && p < chunkEnd) p++
        if (p >= chunkEnd) return null
        var byteLen = buf[p++].toInt() and 0xFF
        if ((byteLen and 0x80) != 0 && p < chunkEnd) {
            byteLen = ((byteLen and 0x7F) shl 8) or (buf[p++].toInt() and 0xFF)
        }
        if (byteLen >= 0 && p + byteLen <= chunkEnd) String(buf, p, byteLen, Charsets.UTF_8) else null
    } else {
        if (p + 2 > chunkEnd) return null
        var charLen = u16(buf, p)
        p += 2
        if ((charLen and 0x8000) != 0 && p + 2 <= chunkEnd) {
            charLen = ((charLen and 0x7FFF) shl 16) or u16(buf, p)
            p += 2
        }
        val byteLen = charLen * 2
        if (byteLen >= 0 && p + byteLen <= chunkEnd) String(buf, p, byteLen, Charsets.UTF_16LE) else null
    }
}

private fun findArscEntryOffset(
    arsc: ByteArray,
    subPos: Int,
    subHeaderSize: Int,
    subSize: Int,
    flags: Int,
    entryCount: Int,
    targetEntryId: Int
): Int {
    val offsetsBase = subPos + subHeaderSize
    val isSparse = (flags and 0x01) != 0
    val isOffset16 = (flags and 0x02) != 0
    if (isSparse) {
        for (i in 0 until entryCount) {
            val p = offsetsBase + i * 4
            if (p + 4 > subPos + subSize) break
            val idx = u16(arsc, p)
            if (idx == targetEntryId) {
                val off = u16(arsc, p + 2)
                return if (off == 0xFFFF) -1 else off * 4
            }
        }
        return -1
    }
    if (targetEntryId >= entryCount) return -1
    if (isOffset16) {
        val p = offsetsBase + targetEntryId * 2
        if (p + 2 > subPos + subSize) return -1
        val off = u16(arsc, p)
        return if (off == 0xFFFF) -1 else off * 4
    }
    val p = offsetsBase + targetEntryId * 4
    if (p + 4 > subPos + subSize) return -1
    return i32(arsc, p)
}

private fun parseStringPool(buf: ByteArray, chunkStart: Int): List<String> {
    if (chunkStart + 28 > buf.size) return emptyList()
    val headerSize = u16(buf, chunkStart + 2)
    val chunkSize = i32(buf, chunkStart + 4)
    val chunkEnd = minOf(buf.size, chunkStart + chunkSize)
    val stringCount = i32(buf, chunkStart + 8).coerceIn(0, 200_000)
    val flags = i32(buf, chunkStart + 16)
    val stringsStart = i32(buf, chunkStart + 20)
    val isUtf8 = (flags and 0x100) != 0

    val result = ArrayList<String>(stringCount)
    val offsetsBase = chunkStart + headerSize
    val dataBase = chunkStart + stringsStart
    for (i in 0 until stringCount) {
        val offPos = offsetsBase + i * 4
        if (offPos + 4 > chunkEnd) break
        var p = dataBase + i32(buf, offPos)
        if (p < dataBase || p >= chunkEnd) {
            result += ""
            continue
        }
        if (isUtf8) {
            // Skip char length (1 or 2 bytes)
            val b0 = buf[p++].toInt() and 0xFF
            if ((b0 and 0x80) != 0 && p < chunkEnd) p++
            if (p >= chunkEnd) { result += ""; continue }
            var byteLen = buf[p++].toInt() and 0xFF
            if ((byteLen and 0x80) != 0 && p < chunkEnd) {
                byteLen = ((byteLen and 0x7F) shl 8) or (buf[p++].toInt() and 0xFF)
            }
            if (p + byteLen <= chunkEnd && byteLen >= 0) {
                result += String(buf, p, byteLen, Charsets.UTF_8)
            } else {
                result += ""
            }
        } else {
            if (p + 2 > chunkEnd) { result += ""; continue }
            var charLen = u16(buf, p)
            p += 2
            if ((charLen and 0x8000) != 0 && p + 2 <= chunkEnd) {
                charLen = ((charLen and 0x7FFF) shl 16) or u16(buf, p)
                p += 2
            }
            val byteLen = charLen * 2
            if (p + byteLen <= chunkEnd && byteLen >= 0) {
                result += String(buf, p, byteLen, Charsets.UTF_16LE)
            } else {
                result += ""
            }
        }
    }
    return result
}

private fun u16(b: ByteArray, o: Int): Int =
    (b[o].toInt() and 0xFF) or ((b[o + 1].toInt() and 0xFF) shl 8)

private fun i32(b: ByteArray, o: Int): Int =
    (b[o].toInt() and 0xFF) or
        ((b[o + 1].toInt() and 0xFF) shl 8) or
        ((b[o + 2].toInt() and 0xFF) shl 16) or
        ((b[o + 3].toInt() and 0xFF) shl 24)

private fun u32(b: ByteArray, o: Int): Long = i32(b, o).toLong() and 0xFFFFFFFFL
