package dev.a4tvbridge.independent

import android.content.Context
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import org.json.JSONObject

internal enum class ReleaseApp(
    val title: String,
    val repository: String,
    val packageName: String,
    val summary: String,
    val playStoreAllowed: Boolean = true
) {
    SMART_TUBE("SmartTube", "yuliskov/SmartTube", "org.smarttube.stable", "Ad-free YouTube client built for TVs", playStoreAllowed = false),
    JELLYFIN("Jellyfin for Android TV", "jellyfin/jellyfin-androidtv", "org.jellyfin.androidtv", "Open-source self-hosted media player"),
    AERIAL("Aerial Views", "theothernt/AerialViews", "com.neilturner.aerialviews", "4K HDR Apple TV & nature screensaver"),
    PROJECTIVY("Projectivy Launcher", "spocky/miproja1", "com.spocky.projengmenu", "Clean, customizable ad-free TV launcher"),
    AURA_TV("Aura TV", "cookedzera/aura-tv", "com.aura.tv", "Lightweight ad-free frosted-glass TV launcher & theme"),
    MOONLIGHT("Moonlight", "moonlight-stream/moonlight-android", "com.limelight", "Open-source PC game streaming for TV (Sunshine / GameStream)"),
    NOVA_PLAYER("Nova Video Player", "nova-video-player/aos-AVP", "org.courville.nova", "Open-source local, SMB & NAS 4K video player"),
    VLC("VLC Player", "videolan/vlc-android", "org.videolan.vlc", "Open-source all-format 4K video, audio, SMB & UPnP player"),
    KODI("Kodi", "xbmc/xbmc", "org.xbmc.kodi", "Open-source home theater, local/NAS media center & PVR"),
    FLAUNCHER("FLauncher", "flauncher/flauncher", "me.efesser.flauncher", "Lightweight open-source ad-free Android TV launcher"),
    TUBULAR("Tubular", "polymorphicshade/Tubular", "org.polymorphicshade.tubular", "Ad-free YouTube client with SponsorBlock & ReturnYouTubeDislike", playStoreAllowed = false),
    LOCALSEND("LocalSend", "localsend/localsend", "org.localsend.localsend_app", "Private LAN file sharing between phone, PC & TV"),
}

internal fun visibleReleaseApps(isPlayBuild: Boolean = BuildConfig.IS_PLAY_BUILD): List<ReleaseApp> =
    if (isPlayBuild) ReleaseApp.entries.filter { it.playStoreAllowed } else ReleaseApp.entries.toList()

internal data class OfficialReleaseAsset(
    val name: String,
    val downloadUrl: String,
    val size: Long,
    val digest: String = ""
)

internal fun pickOfficialReleaseAsset(
    app: ReleaseApp,
    files: List<OfficialReleaseAsset>,
    abis: List<String> = emptyList()
): OfficialReleaseAsset? = when (app) {
    ReleaseApp.SMART_TUBE -> (abis + "universal").firstNotNullOfOrNull { abi ->
        files.firstOrNull { it.name.startsWith("SmartTube_stable_", true) && it.name.endsWith("_$abi.apk", true) }
    }
    ReleaseApp.JELLYFIN -> files.firstOrNull {
        it.name.startsWith("jellyfin-androidtv-") && it.name.endsWith("-release.apk")
    }
    ReleaseApp.AERIAL -> files.firstOrNull { it.name.startsWith("aerial-views-") }
    ReleaseApp.PROJECTIVY -> {
        val stableApks = files.filter { asset ->
            val lower = asset.name.lowercase()
            !lower.contains("debug") && !lower.contains("unsigned")
        }
        val projectivyApks = stableApks.filter { it.name.startsWith("ProjectivyLauncher", true) }
        val candidates = projectivyApks.ifEmpty { stableApks }
        (abis + "universal").firstNotNullOfOrNull { abi ->
            candidates.firstOrNull { it.name.contains(abi, true) && it.name.endsWith("-release.apk", true) }
        }
            ?: candidates.firstOrNull { it.name.endsWith("-github-release.apk", true) }
            ?: candidates.firstOrNull { it.name.endsWith("-xda-release.apk", true) }
            ?: candidates.firstOrNull { it.name.endsWith("-release.apk", true) }
            ?: projectivyApks.firstOrNull()
            ?: stableApks.singleOrNull()
    }
    ReleaseApp.AURA_TV -> {
        val stable = files.filter { asset ->
            val lower = asset.name.lowercase()
            lower.endsWith(".apk") && !lower.contains("debug") && !lower.contains("unsigned") && !lower.contains("test")
        }
        stable.firstOrNull { it.name.equals("Aura.apk", ignoreCase = true) }
            ?: (abis + "universal").firstNotNullOfOrNull { abi ->
                stable.firstOrNull { it.name.contains(abi, true) }
            }
            ?: stable.firstOrNull { it.name.startsWith("Aura", true) }
            ?: stable.firstOrNull { it.name.contains("release", true) }
            ?: stable.firstOrNull()
    }
    ReleaseApp.MOONLIGHT -> {
        val stable = files.filter { asset ->
            val lower = asset.name.lowercase()
            !lower.contains("debug") && !lower.contains("unsigned")
        }
        stable.firstOrNull { it.name.contains("nonRoot", true) && it.name.endsWith("-release.apk", true) }
            ?: stable.firstOrNull { it.name.contains("nonRoot", true) }
            ?: stable.firstOrNull { !it.name.contains("root", true) && it.name.endsWith("-release.apk", true) }
            ?: stable.firstOrNull { it.name.endsWith("-release.apk", true) }
            ?: stable.firstOrNull()
    }
    ReleaseApp.NOVA_PLAYER -> {
        val stable = files.filter { asset ->
            val lower = asset.name.lowercase()
            !lower.contains("debug") && !lower.contains("unsigned")
        }
        (abis + "universal").firstNotNullOfOrNull { abi ->
            stable.firstOrNull { it.name.contains(abi, true) }
        }
            ?: stable.firstOrNull { it.name.contains("universal", true) }
            ?: stable.firstOrNull { it.name.contains("release", true) }
            ?: stable.firstOrNull()
    }
    ReleaseApp.VLC -> {
        val stable = files.filter { asset ->
            val lower = asset.name.lowercase()
            lower.endsWith(".apk") && !lower.contains("debug") && !lower.contains("unsigned")
        }
        val preferredAbis = (abis + listOf("arm64-v8a", "armeabi-v7a", "x86_64", "x86", "universal")).distinct()
        preferredAbis.firstNotNullOfOrNull { abi ->
            stable.firstOrNull { it.name.contains(abi, true) }
        }
            ?: stable.firstOrNull { it.name.startsWith("VLC-Android-", true) }
            ?: stable.firstOrNull()
    }
    ReleaseApp.KODI -> {
        val stable = files.filter { asset ->
            val lower = asset.name.lowercase()
            lower.endsWith(".apk") && !lower.contains("debug") && !lower.contains("unsigned")
        }
        val preferredAbis = (abis + listOf("arm64-v8a", "armeabi-v7a", "x86", "universal")).distinct()
        preferredAbis.firstNotNullOfOrNull { abi ->
            stable.firstOrNull { it.name.contains(abi, true) }
        }
            ?: stable.firstOrNull { it.name.startsWith("kodi-", true) }
            ?: stable.firstOrNull()
    }
    ReleaseApp.FLAUNCHER -> {
        val stable = files.filter { asset ->
            val lower = asset.name.lowercase()
            lower.endsWith(".apk") && !lower.contains("debug") && !lower.contains("unsigned")
        }
        val preferredAbis = (abis + listOf("arm64-v8a", "armeabi-v7a", "x86_64", "x86", "universal")).distinct()
        preferredAbis.firstNotNullOfOrNull { abi ->
            stable.firstOrNull { it.name.contains(abi, true) }
        }
            ?: stable.firstOrNull { it.name.contains("universal", true) }
            ?: stable.firstOrNull { it.name.contains("release", true) }
            ?: stable.firstOrNull()
    }
    ReleaseApp.TUBULAR -> {
        val stable = files.filter { asset ->
            val lower = asset.name.lowercase()
            lower.endsWith(".apk") && !lower.contains("debug") && !lower.contains("unsigned")
        }
        val preferredAbis = (abis + listOf("arm64-v8a", "armeabi-v7a", "x86_64", "x86", "universal")).distinct()
        preferredAbis.firstNotNullOfOrNull { abi ->
            stable.firstOrNull { it.name.contains(abi, true) }
        }
            ?: stable.firstOrNull { it.name.contains("release", true) }
            ?: stable.firstOrNull()
    }
    ReleaseApp.LOCALSEND -> {
        val androidApks = files.filter { asset ->
            val lower = asset.name.lowercase()
            lower.endsWith(".apk") && !lower.contains("debug") && !lower.contains("unsigned")
        }
        val mappedAbis = abis.mapNotNull { abi ->
            when (abi.lowercase()) {
                "arm64-v8a" -> "arm64v8"
                "armeabi-v7a" -> "arm32v7"
                "x86_64" -> "x64"
                "x86" -> "x86"
                else -> null
            }
        } + listOf("arm64v8", "arm32v7", "universal")
        mappedAbis.firstNotNullOfOrNull { token ->
            androidApks.firstOrNull { it.name.contains(token, true) }
        } ?: androidApks.firstOrNull { it.name.contains("android", true) }
            ?: androidApks.firstOrNull()
    }
}

private const val VIDEOLAN_ANDROID_BASE_URL = "https://download.videolan.org/pub/videolan/vlc-android/"
private const val KODI_ANDROID_BASE_URL = "https://mirrors.kodi.tv/releases/android/"
private const val MAX_APK_BYTES = 200L * 1024 * 1024

internal fun parseLatestKodiAssetFromHtml(html: String, archFolder: String): OfficialReleaseAsset? {
    val cleanArch = archFolder.trim().removeSuffix("/")
    val apkRegex = Regex("""href=["'](kodi-(\d+\.\d+(?:\.\d+)*)-[A-Za-z0-9_.-]+\.apk)["']""", RegexOption.IGNORE_CASE)
    val candidates = apkRegex.findAll(html).map { m ->
        val fileName = m.groupValues[1]
        val ver = m.groupValues[2]
        ver to fileName
    }.filter { (_, name) ->
        val lower = name.lowercase()
        !lower.contains("alpha") && !lower.contains("beta") && !lower.contains("rc") && !lower.contains("nightly")
    }.toList()
    if (candidates.isEmpty()) return null
    var best = candidates.first()
    for (cand in candidates.drop(1)) {
        if (isNewerVersion(cand.first, best.first)) {
            best = cand
        }
    }
    val fileName = best.second
    return OfficialReleaseAsset(
        name = fileName,
        downloadUrl = "$KODI_ANDROID_BASE_URL$cleanArch/$fileName",
        size = MAX_APK_BYTES
    )
}

internal fun parseLatestVlcVersionFromIndexHtml(html: String): String? {
    val versionRegex = Regex("""href=["'](\d+\.\d+(?:\.\d+)*)/["']""")
    val versions = versionRegex.findAll(html).map { it.groupValues[1] }.distinct().toList()
    if (versions.isEmpty()) return null
    var best = versions.first()
    for (candidate in versions.drop(1)) {
        if (isNewerVersion(candidate, best)) {
            best = candidate
        }
    }
    return best
}

internal fun parseVlcVersionDirectoryHtml(html: String, version: String): List<OfficialReleaseAsset> {
    val cleanVer = version.trim().removeSuffix("/")
    val apkRegex = Regex("""href=["'](VLC-Android-[A-Za-z0-9_.-]+\.apk)["']""", RegexOption.IGNORE_CASE)
    return apkRegex.findAll(html)
        .map { it.groupValues[1] }
        .distinct()
        .map { name ->
            OfficialReleaseAsset(
                name = name,
                downloadUrl = "$VIDEOLAN_ANDROID_BASE_URL$cleanVer/$name",
                size = MAX_APK_BYTES
            )
        }
        .toList()
}

internal fun parseSha256Checksum(raw: String): String? {
    val token = raw.trim().lineSequence().firstOrNull()?.trim()?.split(Regex("\\s+"))?.firstOrNull().orEmpty()
    return if (token.matches(Regex("[a-fA-F0-9]{64}"))) "sha256:${token.lowercase()}" else null
}

private fun downloadOfficialVlcRelease(context: Context, abis: List<String>): File {
    val indexHtml = get(URL(VIDEOLAN_ANDROID_BASE_URL), setOf("download.videolan.org")) { conn ->
        conn.inputStream.bufferedReader().use { it.readText() }
    }
    val latestVer = parseLatestVlcVersionFromIndexHtml(indexHtml)
        ?: error("Could not resolve the latest stable VLC release.")
    val dirHtml = get(URL("$VIDEOLAN_ANDROID_BASE_URL$latestVer/"), setOf("download.videolan.org")) { conn ->
        conn.inputStream.bufferedReader().use { it.readText() }
    }
    val files = parseVlcVersionDirectoryHtml(dirHtml, latestVer)
    val chosen = pickOfficialReleaseAsset(ReleaseApp.VLC, files, abis)
        ?: error("The VLC release has no verified APK for this TV.")
    val expectedDigest = runCatching {
        val rawSha = get(URL("${chosen.downloadUrl}.sha256"), setOf("download.videolan.org")) { conn ->
            conn.inputStream.bufferedReader().use { it.readText() }
        }
        parseSha256Checksum(rawSha)
    }.getOrNull() ?: error("Could not verify official SHA-256 checksum for ${chosen.name}.")

    return downloadVerifiedMirrorApk(context, chosen, expectedDigest, ReleaseApp.VLC.packageName, "verified-vlc-")
}

private fun downloadOfficialKodiRelease(context: Context, abis: List<String>): File {
    val archFolder = when {
        abis.any { it.equals("arm64-v8a", true) } -> "arm64-v8a"
        abis.any { it.equals("armeabi-v7a", true) } -> "arm"
        abis.any { it.equals("x86", true) } -> "x86"
        else -> "arm64-v8a"
    }
    val dirHtml = get(URL("$KODI_ANDROID_BASE_URL$archFolder/"), setOf("mirrors.kodi.tv")) { conn ->
        conn.inputStream.bufferedReader().use { it.readText() }
    }
    val chosen = parseLatestKodiAssetFromHtml(dirHtml, archFolder)
        ?: error("The Kodi release has no verified APK for this TV.")
    val expectedDigest = runCatching {
        val rawSha = get(URL("${chosen.downloadUrl}.sha256"), setOf("mirrors.kodi.tv")) { conn ->
            conn.inputStream.bufferedReader().use { it.readText() }
        }
        parseSha256Checksum(rawSha)
    }.getOrNull() ?: runCatching {
        val rawSha = get(URL("${chosen.downloadUrl}?sha256"), setOf("mirrors.kodi.tv")) { conn ->
            conn.inputStream.bufferedReader().use { it.readText() }
        }
        parseSha256Checksum(rawSha)
    }.getOrNull() ?: error("Could not verify official SHA-256 checksum for ${chosen.name}.")

    return downloadVerifiedMirrorApk(context, chosen, expectedDigest, ReleaseApp.KODI.packageName, "verified-kodi-")
}

private fun downloadVerifiedMirrorApk(
    context: Context,
    chosen: OfficialReleaseAsset,
    expectedDigest: String,
    expectedPackage: String,
    tempPrefix: String
): File {
    val hash = MessageDigest.getInstance("SHA-256")
    var bytes = 0L
    val file = File.createTempFile(tempPrefix, ".apk", context.cacheDir)
    try {
        get(URL(chosen.downloadUrl), trustedHosts = null) { response ->
            val contentLength = response.contentLengthLong
            val maxAllowed = if (contentLength in 1..MAX_APK_BYTES) contentLength else MAX_APK_BYTES
            file.outputStream().use { output ->
                response.inputStream.use { input ->
                    val buffer = ByteArray(32_768)
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        bytes += count
                        check(bytes <= maxAllowed) { "APK exceeded its published size." }
                        hash.update(buffer, 0, count)
                        output.write(buffer, 0, count)
                    }
                }
            }
        }
        val digest = "sha256:" + hash.digest().joinToString("") { "%02x".format(it.toInt() and 255) }
        check(bytes > 0L && digest.equals(expectedDigest, ignoreCase = true)) {
            "The release checksum did not match."
        }
        check(context.packageManager.getPackageArchiveInfo(file.path, 0)?.packageName == expectedPackage) {
            "The APK has an unexpected package ID."
        }
        return file
    } catch (error: Exception) {
        file.delete()
        throw error
    }
}

internal fun downloadOfficialRelease(context: Context, app: ReleaseApp, abis: List<String>): File {
    check(!BuildConfig.IS_PLAY_BUILD || app.playStoreAllowed) {
        "${app.title} is not included in the Google Play build."
    }
    if (app == ReleaseApp.VLC) {
        return downloadOfficialVlcRelease(context, abis)
    }
    if (app == ReleaseApp.KODI) {
        return downloadOfficialKodiRelease(context, abis)
    }
    val index = get(URL("https://api.github.com/repos/${app.repository}/releases/latest"), setOf("api.github.com")) { response ->
        response.inputStream.use { stream ->
            val bytes = java.io.ByteArrayOutputStream()
            val part = ByteArray(8192)
            while (true) {
                val size = stream.read(part)
                if (size < 0) break
                check(bytes.size() + size <= 2 * 1024 * 1024) { "The release index exceeded the download limit." }
                bytes.write(part, 0, size)
            }
            JSONObject(bytes.toString("UTF-8"))
        }
    }
    check(!index.optBoolean("draft") && !index.optBoolean("prerelease")) { "No stable release is available." }
    val assets = index.getJSONArray("assets")
    val files = (0 until assets.length()).mapNotNull { i ->
        val file = assets.getJSONObject(i)
        val name = file.optString("name")
        val link = file.optString("browser_download_url")
        val size = file.optLong("size")
        val digest = if (file.isNull("digest")) "" else file.optString("digest")
        val valid = name.matches(Regex("[A-Za-z0-9_.-]+\\.apk", RegexOption.IGNORE_CASE)) &&
            link.startsWith("https://github.com/${app.repository}/releases/download/") && link.endsWith("/$name") &&
            size in 1..MAX_APK_BYTES &&
            (digest.isBlank() || digest.matches(Regex("sha256:[a-fA-F0-9]{64}")))
        if (valid) OfficialReleaseAsset(name, link, size, digest) else null
    }
    val chosen = pickOfficialReleaseAsset(app, files, abis) ?: error("The release has no verified APK for this TV.")
    val hash = MessageDigest.getInstance("SHA-256")
    val limit = chosen.size
    var bytes = 0L
    val file = File.createTempFile("verified-", ".apk", context.cacheDir)
    try {
        get(URL(chosen.downloadUrl), setOf("github.com", "release-assets.githubusercontent.com", "objects.githubusercontent.com")) { response ->
            file.outputStream().use { output ->
                response.inputStream.use { input ->
                    val buffer = ByteArray(32_768)
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        bytes += count
                        check(bytes <= limit) { "APK exceeded its published size." }
                        hash.update(buffer, 0, count)
                        output.write(buffer, 0, count)
                    }
                }
            }
        }
        val digest = hash.digest().joinToString("") { "%02x".format(it.toInt() and 255) }
        val publishedDigest = chosen.digest
        check(bytes == limit && (publishedDigest.isBlank() || "sha256:$digest".equals(publishedDigest, ignoreCase = true))) {
            "The release checksum did not match."
        }
        val archivePkg = context.packageManager.getPackageArchiveInfo(file.path, 0)?.packageName
        check(verifyReleaseArchivePackage(context, app, archivePkg)) { "The APK has an unexpected package ID." }
        return file
    } catch (error: Exception) {
        file.delete()
        throw error
    }
}

private fun <T> get(start: URL, trustedHosts: Set<String>?, read: (HttpURLConnection) -> T): T {
    var url = start
    repeat(6) {
        val hostAllowed = trustedHosts == null || url.host in trustedHosts
        check(url.protocol == "https" && hostAllowed && url.userInfo == null && url.port in setOf(-1, 443)) {
            "The release server returned an unexpected URL."
        }
        val connection = url.openConnection() as HttpURLConnection
        connection.instanceFollowRedirects = false
        connection.requestMethod = "GET"
        connection.setRequestProperty("User-Agent", "A4-TV-Bridge/${BuildConfig.VERSION_NAME}")
        if (url.host == "api.github.com") {
            connection.setRequestProperty("Accept", "application/vnd.github+json")
        }
        connection.connectTimeout = 12_000
        connection.readTimeout = 18_000
        try {
            val status = connection.responseCode
            if (status == 200) return read(connection)
            check(status in setOf(301, 302, 303, 307, 308)) { "Release server returned HTTP $status." }
            url = URL(url, connection.getHeaderField("Location") ?: error("Release server returned an empty redirect."))
        } finally {
            connection.disconnect()
        }
    }
    error("Release server redirected the download too many times.")
}

internal fun fetchOfficialReleaseLatestVersion(context: Context, app: ReleaseApp): String? {
    val prefs = context.getSharedPreferences("bridge_releases", Context.MODE_PRIVATE)
    val cacheKey = "ver_${app.name}"
    val timeKey = "time_${app.name}"
    val now = System.currentTimeMillis()
    val cachedVer = prefs.getString(cacheKey, null)?.takeIf { it.isNotBlank() }
    val cachedTime = prefs.getLong(timeKey, 0L)

    if (cachedVer != null && (now - cachedTime) in 0..(30 * 60 * 1000L)) {
        return cachedVer
    }

    return try {
        val tag = if (app == ReleaseApp.VLC) {
            get(URL(VIDEOLAN_ANDROID_BASE_URL), setOf("download.videolan.org")) { conn ->
                if (conn.responseCode != 200) return@get null
                val html = conn.inputStream.bufferedReader().use { it.readText() }
                parseLatestVlcVersionFromIndexHtml(html)
            }
        } else {
            get(
                URL("https://api.github.com/repos/${app.repository}/releases/latest"),
                setOf("api.github.com")
            ) { conn ->
                if (conn.responseCode != 200) return@get null
                val body = conn.inputStream.bufferedReader().use { it.readText() }
                val json = JSONObject(body)
                if (json.optBoolean("draft") || json.optBoolean("prerelease")) return@get null
                json.optString("tag_name").trim().takeIf { it.isNotBlank() }
            }
        }
        val ver = tag?.let(::normalizeVersion)?.takeIf { it.isNotBlank() }
        if (ver != null) {
            prefs.edit().putString(cacheKey, ver).putLong(timeKey, now).apply()
            ver
        } else {
            cachedVer
        }
    } catch (_: Exception) {
        cachedVer
    }
}

private val RELEASE_PACKAGE_REGEX = Regex("[a-zA-Z0-9_]+(\\.[a-zA-Z0-9_]+)+")

internal fun verifyReleaseArchivePackage(
    context: Context,
    app: ReleaseApp,
    archivePackageName: String?
): Boolean {
    if (archivePackageName.isNullOrBlank()) return false
    if (app != ReleaseApp.AURA_TV) {
        return archivePackageName == app.packageName
    }
    val lower = archivePackageName.lowercase()
    val valid = archivePackageName.matches(RELEASE_PACKAGE_REGEX) &&
        (lower == app.packageName.lowercase() || lower.contains("aura"))
    if (valid) {
        context.getSharedPreferences("bridge_releases", Context.MODE_PRIVATE)
            .edit()
            .putString("resolved_pkg_${app.name}", archivePackageName)
            .apply()
    }
    return valid
}

internal fun resolveInstalledReleasePackage(
    context: Context,
    app: ReleaseApp,
    installedLowerPkgs: Set<String>
): String? {
    val primary = app.packageName.lowercase()
    if (primary in installedLowerPkgs) return primary
    if (app == ReleaseApp.AURA_TV) {
        val remembered = context.getSharedPreferences("bridge_releases", Context.MODE_PRIVATE)
            .getString("resolved_pkg_${app.name}", null)
            ?.lowercase()
        if (!remembered.isNullOrBlank() && remembered in installedLowerPkgs) return remembered
        val knownAura = listOf(
            "app.aura.home",
            "com.aura.tv",
            "com.aura.launcher",
            "com.cookedzera.auratv",
            "com.cookedzera.aura",
            "dev.cookedzera.aura",
            "tv.aura.launcher"
        )
        knownAura.firstOrNull { it in installedLowerPkgs }?.let { return it }
        return installedLowerPkgs.firstOrNull { pkg ->
            pkg.contains("cookedzera") ||
                pkg.endsWith(".aura") ||
                pkg.endsWith(".auratv") ||
                pkg.startsWith("app.aura.") ||
                pkg.startsWith("com.aura.")
        }
    }
    return null
}


