package dev.a4tvbridge.independent

import android.view.Gravity
import android.widget.LinearLayout

internal data class MediaCenterCacheEntry(
    val appName: String,
    val packageName: String,
    val cacheDir: String,
    val thumbnailKb: Long,
    val appCacheKb: Long
) {
    val totalReclaimableKb: Long get() = thumbnailKb + appCacheKb
}

internal fun parseMediaCenterCacheEntries(rawOutput: String): List<MediaCenterCacheEntry> {
    val entries = mutableListOf<MediaCenterCacheEntry>()
    for (rawLine in rawOutput.lineSequence()) {
        val line = rawLine.trim()
        if (!line.startsWith("MC|")) continue
        val parts = line.split('|')
        if (parts.size < 6) continue
        val appName = parts[1].trim()
        val pkg = parts[2].trim()
        val path = parts[3].trim()
        val thumbKb = parts[4].trim().toLongOrNull() ?: 0L
        val cacheKb = parts[5].trim().toLongOrNull() ?: 0L
        entries += MediaCenterCacheEntry(appName, pkg, path, thumbKb, cacheKb)
    }
    return entries.sortedByDescending { it.totalReclaimableKb }
}

private data class MediaCenterCacheSpec(
    val appName: String,
    val packageName: String,
    val thumbDir: String,
    val cacheDir: String
)

private val KNOWN_MEDIA_CENTER_TARGETS = listOf(
    MediaCenterCacheSpec(
        "Kodi",
        "org.xbmc.kodi",
        "/sdcard/Android/data/org.xbmc.kodi/files/.kodi/userdata/Thumbnails",
        "/sdcard/Android/data/org.xbmc.kodi/cache"
    ),
    MediaCenterCacheSpec(
        "SmartTube",
        "com.teamsmart.videomanager.tv",
        "/sdcard/Android/data/com.teamsmart.videomanager.tv/cache/image_manager_disk_cache",
        "/sdcard/Android/data/com.teamsmart.videomanager.tv/cache"
    ),
    MediaCenterCacheSpec(
        "SmartTube Stable",
        "org.smarttube.stable",
        "/sdcard/Android/data/org.smarttube.stable/cache/image_manager_disk_cache",
        "/sdcard/Android/data/org.smarttube.stable/cache"
    ),
    MediaCenterCacheSpec(
        "Jellyfin",
        "org.jellyfin.androidtv",
        "/sdcard/Android/data/org.jellyfin.androidtv/cache/image_cache",
        "/sdcard/Android/data/org.jellyfin.androidtv/cache"
    ),
    MediaCenterCacheSpec(
        "Plex",
        "com.plexapp.android",
        "/sdcard/Android/data/com.plexapp.android/cache/image_cache",
        "/sdcard/Android/data/com.plexapp.android/cache"
    )
)

internal fun TvConnection.scanMediaCenterArtworkCaches(): List<MediaCenterCacheEntry> {
    val installedIds = installed().mapTo(HashSet()) { it.id }
    val targets = KNOWN_MEDIA_CENTER_TARGETS.filter { it.packageName in installedIds }
    if (targets.isEmpty()) return emptyList()
    val script = buildString {
        for (spec in targets) {
            val nestedInCache = spec.thumbDir.startsWith(spec.cacheDir.trimEnd('/') + "/")
            appendLine("TH=${'$'}(du -sk \"${spec.thumbDir}\" 2>/dev/null | awk '{print ${'$'}1}'); [ -z \"${'$'}TH\" ] && TH=0")
            appendLine("CA=${'$'}(du -sk \"${spec.cacheDir}\" 2>/dev/null | awk '{print ${'$'}1}'); [ -z \"${'$'}CA\" ] && CA=0")
            if (nestedInCache) {
                appendLine("if [ \"${'$'}CA\" -ge \"${'$'}TH\" ] 2>/dev/null; then CA=${'$'}((CA - TH)); else CA=0; fi")
            }
            appendLine("echo \"MC|${spec.appName}|${spec.packageName}|${spec.thumbDir}|${'$'}TH|${'$'}CA\"")
        }
    }
    return parseMediaCenterCacheEntries(command(script).text)
}

internal fun TvConnection.pruneMediaCenterArtworkCache(entry: MediaCenterCacheEntry) {
    val safeSpec = KNOWN_MEDIA_CENTER_TARGETS.firstOrNull { it.packageName == entry.packageName } ?: return
    command("""
        rm -rf "${safeSpec.thumbDir}"/* 2>/dev/null || true
        rm -rf "${safeSpec.cacheDir}"/* 2>/dev/null || true
    """.trimIndent())
}

internal fun BridgeActivity.mediaCacheOptimizerPage() {
    val owner = content
    enablePullToRefresh { refresh() }
    pageHeader(
        "Kodi, SmartTube, Jellyfin & Plex Cache Optimizer",
        "Safely clear multi-gigabyte poster artwork & video thumbnail caches without erasing libraries, logins, or databases"
    )

    val host = column()
    host.addView(text("Scanning media player artwork & thumbnail directories…", 13, muted).apply {
        setPadding(px(4), px(6), px(4), px(6))
    })
    content.addView(host)

    fun loadCaches() {
        tvTask({ scanMediaCenterArtworkCaches() }) { entries ->
            if (content !== owner) return@tvTask
            host.removeAllViews()

            val totalKb = entries.sumOf { it.totalReclaimableKb }
            val summary = outlinedCard(field, radius = 18, stroke = 1)
            summary.addView(text("Reclaimable Artwork & Temp Caches", 14, muted, bold = true))
            summary.addView(text(formatBytes(totalKb * 1024L), 24, accent, bold = true).apply {
                setPadding(0, px(2), 0, px(4))
            })
            summary.addView(text(
                "Zero data loss: Only purges replaceable poster artwork & cache folders; databases, bookmarks, and accounts stay untouched.",
                12,
                muted
            ).apply { setPadding(0, 0, 0, px(10)) })

            summary.addView(button("Clean All Scanned Artwork Caches", emphasis = totalKb > 0) {
                confirm("Clear artwork caches?", "Removes cached poster thumbnails for detected media apps. Artwork re-downloads automatically as you browse.") {
                    tvTask({
                        entries.forEach { pruneMediaCenterArtworkCache(it) }
                    }) {
                        report("Cleared media artwork caches (~${formatBytes(totalKb * 1024L)}).", NoticeTone.SUCCESS)
                        loadCaches()
                    }
                }
            })
            host.addView(summary, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
                bottomMargin = px(12)
            })

            if (entries.isEmpty()) {
                host.addView(outlinedCard(surfaceElevated, radius = 14, stroke = 1).apply {
                    addView(text("None of Kodi, SmartTube, Jellyfin, or Plex are installed on this TV.", 13, muted))
                })
                return@tvTask
            }

            entries.forEach { entry ->
                val cardView = outlinedCard(surfaceElevated, radius = 16, stroke = 1)
                val rowView = row().apply {
                    gravity = Gravity.CENTER_VERTICAL
                    addView(appBadge(entry.packageName), LinearLayout.LayoutParams(px(36), px(36)).apply { marginEnd = px(10) })
                    val col = column().apply {
                        addView(text(entry.appName, 15, bold = true))
                        addView(text(
                            "Thumbnails: ${formatBytes(entry.thumbnailKb * 1024L)} · Cache: ${formatBytes(entry.appCacheKb * 1024L)}",
                            12,
                            muted
                        ))
                    }
                    addView(col, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f).apply { marginEnd = px(8) })
                    addView(button("Clean") {
                        tvTask({ pruneMediaCenterArtworkCache(entry) }) {
                            report("Cleaned ${entry.appName} thumbnail cache.", NoticeTone.SUCCESS)
                            loadCaches()
                        }
                    }, LinearLayout.LayoutParams(BridgeActivity.WRAP, BridgeActivity.WRAP))
                }
                cardView.addView(rowView)
                host.addView(cardView, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
                    bottomMargin = px(8)
                })
            }
        }
    }

    loadCaches()
}
