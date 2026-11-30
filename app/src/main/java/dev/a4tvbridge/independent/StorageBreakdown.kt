package dev.a4tvbridge.independent

internal data class TvStorageAppEntry(
    val packageName: String,
    val appBytes: Long,
    val dataBytes: Long,
    val cacheBytes: Long
) {
    val totalBytes: Long get() = (appBytes + dataBytes + cacheBytes).coerceAtLeast(0L)
}

internal data class TvStorageFolderEntry(
    val path: String,
    val name: String,
    val bytes: Long
)

internal data class TvStorageBreakdown(
    val apps: List<TvStorageAppEntry> = emptyList(),
    val folders: List<TvStorageFolderEntry> = emptyList()
)

private fun parseDiskstatsStringList(line: String): List<String> {
    val inner = line.substringAfter('[', "").substringBeforeLast(']', "")
    if (inner.isBlank()) return emptyList()
    return inner.split(',').map { it.trim().trim('"', '\'') }.filter(String::isNotBlank)
}

private fun parseDiskstatsLongList(line: String): List<Long> {
    val inner = line.substringAfter('[', "").substringBeforeLast(']', "")
    if (inner.isBlank()) return emptyList()
    return inner.split(',').mapNotNull { it.trim().toLongOrNull() }
}

internal fun parseStorageBreakdown(raw: String): TvStorageBreakdown {
    var section = ""
    var packageNames = emptyList<String>()
    var appSizes = emptyList<Long>()
    var dataSizes = emptyList<Long>()
    var cacheSizes = emptyList<Long>()
    val folders = mutableListOf<TvStorageFolderEntry>()

    for (line in raw.lineSequence()) {
        val trimmed = line.trim()
        when (trimmed) {
            "__diskstats" -> { section = "diskstats"; continue }
            "__folders" -> { section = "folders"; continue }
        }
        if (trimmed.isEmpty()) continue
        when (section) {
            "diskstats" -> {
                when {
                    trimmed.startsWith("Package Names:", ignoreCase = true) ->
                        packageNames = parseDiskstatsStringList(trimmed)
                    trimmed.startsWith("App Sizes:", ignoreCase = true) ->
                        appSizes = parseDiskstatsLongList(trimmed)
                    trimmed.startsWith("App Data Sizes:", ignoreCase = true) ->
                        dataSizes = parseDiskstatsLongList(trimmed)
                    trimmed.startsWith("Cache Sizes:", ignoreCase = true) ->
                        cacheSizes = parseDiskstatsLongList(trimmed)
                }
            }
            "folders" -> {
                // `du -sk /sdcard/*` format: `<kb>\t/sdcard/Download`
                val match = Regex("""^(\d+)\s+(/sdcard/.+)$""").matchEntire(trimmed) ?: continue
                val kb = match.groupValues[1].toLongOrNull() ?: continue
                val path = match.groupValues[2].trimEnd('/')
                val name = path.substringAfterLast('/')
                if (name.isNotBlank() && !name.startsWith(".") && kb > 0L) {
                    folders += TvStorageFolderEntry(path = path, name = name, bytes = kb * 1024L)
                }
            }
        }
    }

    val apps = mutableListOf<TvStorageAppEntry>()
    val count = packageNames.size
    for (i in 0 until count) {
        val pkg = packageNames[i]
        val appB = appSizes.getOrElse(i) { 0L }.coerceAtLeast(0L)
        val dataB = dataSizes.getOrElse(i) { 0L }.coerceAtLeast(0L)
        val cacheB = cacheSizes.getOrElse(i) { 0L }.coerceAtLeast(0L)
        if (appB + dataB + cacheB > 0L) {
            apps += TvStorageAppEntry(pkg, appB, dataB, cacheB)
        }
    }

    return TvStorageBreakdown(
        apps = apps.sortedByDescending(TvStorageAppEntry::totalBytes),
        folders = folders.sortedByDescending(TvStorageFolderEntry::bytes)
    )
}
