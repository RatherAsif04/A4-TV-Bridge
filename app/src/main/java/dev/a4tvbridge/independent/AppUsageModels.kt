package dev.a4tvbridge.independent

import java.util.Locale

internal enum class UsageWindow(val label: String, val sectionKey: String) {
    DAILY("24 Hours", "daily"),
    WEEKLY("7 Days", "weekly"),
    MONTHLY("30 Days", "monthly")
}

internal enum class UsageChartMode(val label: String) {
    TIME_SPENT("Time Spent"),
    LAUNCHES("Launches"),
    ENGAGEMENT("Scatter")
}

internal data class AppUsageEntry(
    val packageName: String,
    val totalTimeMs: Long,
    val launchCount: Int,
    val lastUsedLabel: String = "",
    val isUserApp: Boolean = false
) {
    val avgSessionMs: Long
        get() = when {
            launchCount > 0 && totalTimeMs > 0L -> totalTimeMs / launchCount
            else -> totalTimeMs
        }
}

internal data class TvUsageSnapshot(
    val window: UsageWindow,
    val timeRangeLabel: String = "",
    val entries: List<AppUsageEntry> = emptyList(),
    val fallbackNote: String? = null
) {
    val totalTimeMs: Long get() = entries.sumOf { it.totalTimeMs }
    val totalLaunches: Int get() = entries.sumOf { it.launchCount }
    val topByTime: AppUsageEntry? get() = entries.maxByOrNull { it.totalTimeMs }
    val topByLaunches: AppUsageEntry? get() = entries.maxByOrNull { it.launchCount }
}

private val NOISE_PACKAGES = setOf(
    "android",
    "com.android.systemui",
    "com.android.shell",
    "com.android.providers.settings",
    "com.android.providers.media",
    "com.android.providers.media.module",
    "com.android.keychain",
    "com.android.permissioncontroller",
    "com.google.android.permissioncontroller",
    "com.google.android.packageinstaller",
    "com.android.packageinstaller"
)

internal fun parseDurationToMs(raw: String): Long {
    val cleaned = raw.trim().trim('"', '\'')
    if (cleaned.isEmpty() || cleaned == "0") return 0L

    // Pure integer milliseconds (e.g., 5055000)
    cleaned.toLongOrNull()?.let { return it.coerceAtLeast(0L) }

    // Explicit ms suffix (e.g., 12345ms)
    if (cleaned.endsWith("ms", ignoreCase = true)) {
        cleaned.dropLast(2).trim().toLongOrNull()?.let { return it.coerceAtLeast(0L) }
    }

    // Optional leading days: "1d 02:15:30" or "2d 4h 12m"
    var days = 0L
    var rest = cleaned
    val dayMatch = Regex("""^(\d+)\s*d(?:ays?)?\s*(.*)$""", RegexOption.IGNORE_CASE).matchEntire(rest)
    if (dayMatch != null) {
        days = dayMatch.groupValues[1].toLongOrNull() ?: 0L
        rest = dayMatch.groupValues[2].trim()
    }

    // Colon format: "HH:MM:SS" or "MM:SS" (optionally with .mmm)
    if (':' in rest) {
        val parts = rest.split(':')
        val parsedMs = when (parts.size) {
            2 -> {
                val mins = parts[0].trim().toLongOrNull() ?: 0L
                val secs = parts[1].trim().toDoubleOrNull() ?: 0.0
                mins * 60_000L + (secs * 1000.0).toLong()
            }
            3 -> {
                val hrs = parts[0].trim().toLongOrNull() ?: 0L
                val mins = parts[1].trim().toLongOrNull() ?: 0L
                val secs = parts[2].trim().toDoubleOrNull() ?: 0.0
                hrs * 3_600_000L + mins * 60_000L + (secs * 1000.0).toLong()
            }
            else -> 0L
        }
        return (days * 86_400_000L + parsedMs).coerceAtLeast(0L)
    }

    // Token format: "1h 23m 10s" or "45m" or "12s"
    var total = days * 86_400_000L
    val tokenRegex = Regex("""(\d+)\s*(h|hr|hrs|m|min|mins|s|sec|secs|ms)\b""", RegexOption.IGNORE_CASE)
    var matchedAny = days > 0L
    for (m in tokenRegex.findAll(rest)) {
        val value = m.groupValues[1].toLongOrNull() ?: continue
        matchedAny = true
        total += when (m.groupValues[2].lowercase(Locale.US)) {
            "h", "hr", "hrs" -> value * 3_600_000L
            "m", "min", "mins" -> value * 60_000L
            "s", "sec", "secs" -> value * 1000L
            "ms" -> value
            else -> 0L
        }
    }
    return if (matchedAny) total.coerceAtLeast(0L) else 0L
}

private data class RawPkgAccum(
    var totalTimeMs: Long = 0L,
    var launchCount: Int = 0,
    var lastUsedLabel: String = ""
)

internal fun parseUsageStatsOutput(
    raw: String,
    window: UsageWindow,
    userPackages: Set<String> = emptySet(),
    installedPackages: Set<String> = emptySet()
): TvUsageSnapshot {
    val statsPart = if ("__events" in raw) raw.substringBefore("__events") else raw
    val eventsPart = if ("__events" in raw) raw.substringAfter("__events") else raw

    // Count foreground events per package as launch frequency fallback (important on Android TV 8/9)
    val eventLaunches = mutableMapOf<String, Int>()
    val eventPkgRegex = Regex("""package=([A-Za-z0-9._]+)""")
    for (line in eventsPart.lineSequence()) {
        if ("MOVE_TO_FOREGROUND" in line || "ACTIVITY_RESUMED" in line) {
            val pkg = eventPkgRegex.find(line)?.groupValues?.get(1)?.trim() ?: continue
            if (pkg.isNotEmpty()) {
                eventLaunches[pkg] = (eventLaunches[pkg] ?: 0) + 1
            }
        }
    }

    val sectionRegex = Regex("""In-memory\s+(daily|weekly|monthly|yearly)\s+stats""", RegexOption.IGNORE_CASE)
    val userRegex = Regex("""^user=(\d+)""", RegexOption.IGNORE_CASE)
    val timeRangeRegex = Regex("""timeRange="([^"]+)"""")
    val pkgRegex = Regex("""\bpackage=([A-Za-z0-9._]+)""")
    val totalTimeQuotedRegex = Regex("""\b(?:totalTimeUsed|totalTime)="([^"]+)"""")
    val totalTimeBareRegex = Regex("""\b(?:totalTimeUsed|totalTime)=([0-9A-Za-z:._]+)""")
    val launchCountRegex = Regex("""\b(?:appLaunchCount|launchCount|count)=(\d+)""")
    val lastUsedQuotedRegex = Regex("""\b(?:lastTimeUsed|lastTimeActive|lastTime)="([^"]+)"""")

    val buckets = linkedMapOf<String, MutableMap<String, RawPkgAccum>>()
    val ranges = mutableMapOf<String, String>()
    var activeUser = 0
    var activeSection: String? = null

    for (rawLine in statsPart.lineSequence()) {
        val line = rawLine.trim()
        if (line.isEmpty() || line == "__stats") continue

        userRegex.find(line)?.let { uMatch ->
            activeUser = uMatch.groupValues[1].toIntOrNull() ?: 0
            activeSection = null
            continue
        }
        if (activeUser != 0) continue

        sectionRegex.find(line)?.let { sMatch ->
            activeSection = sMatch.groupValues[1].lowercase(Locale.US)
            continue
        }

        val sec = activeSection ?: continue
        if (line.startsWith("timeRange=")) {
            timeRangeRegex.find(line)?.groupValues?.get(1)?.let { tr ->
                ranges[sec] = tr
            }
            continue
        }

        if ("package=" !in line) continue
        if ("totalTime" !in line) continue
        val pkg = pkgRegex.find(line)?.groupValues?.get(1)?.trim() ?: continue
        val timeRaw = totalTimeQuotedRegex.find(line)?.groupValues?.get(1)
            ?: totalTimeBareRegex.find(line)?.groupValues?.get(1)
            ?: continue
        val timeMs = parseDurationToMs(timeRaw)
        val launches = launchCountRegex.find(line)?.groupValues?.get(1)?.toIntOrNull() ?: 0
        val lastUsed = lastUsedQuotedRegex.find(line)?.groupValues?.get(1).orEmpty()

        val map = buckets.getOrPut(sec) { linkedMapOf() }
        val acc = map.getOrPut(pkg) { RawPkgAccum() }
        // Multiple sub-buckets can appear in daily/weekly stats; aggregate safely
        acc.totalTimeMs += timeMs
        acc.launchCount += launches
        if (lastUsed.isNotBlank()) acc.lastUsedLabel = lastUsed
    }

    // Choose requested window or fallback to closest non-empty window
    val preferredOrder = when (window) {
        UsageWindow.DAILY -> listOf("daily", "weekly", "monthly", "yearly")
        UsageWindow.WEEKLY -> listOf("weekly", "monthly", "daily", "yearly")
        UsageWindow.MONTHLY -> listOf("monthly", "weekly", "yearly", "daily")
    }
    val chosenKey = preferredOrder.firstOrNull { key ->
        val m = buckets[key]
        m != null && m.values.any { it.totalTimeMs > 0L || it.launchCount > 0 }
    } ?: window.sectionKey

    val fallbackNote = if (chosenKey != window.sectionKey && buckets[chosenKey]?.isNotEmpty() == true) {
        "Showing $chosenKey TV stats (no ${window.sectionKey} bucket recorded yet)"
    } else null

    val selectedMap = buckets[chosenKey].orEmpty()
    val entries = selectedMap.mapNotNull { (pkg, acc) ->
        if (pkg in NOISE_PACKAGES) return@mapNotNull null
        if (installedPackages.isNotEmpty() && pkg !in installedPackages) return@mapNotNull null
        val effectiveLaunches = when {
            acc.launchCount > 0 -> acc.launchCount
            eventLaunches.containsKey(pkg) -> eventLaunches[pkg] ?: 0
            acc.totalTimeMs > 0L -> 1
            else -> 0
        }
        if (acc.totalTimeMs <= 0L && effectiveLaunches <= 0) return@mapNotNull null
        AppUsageEntry(
            packageName = pkg,
            totalTimeMs = acc.totalTimeMs,
            launchCount = effectiveLaunches,
            lastUsedLabel = acc.lastUsedLabel,
            isUserApp = pkg in userPackages
        )
    }.sortedWith(compareByDescending<AppUsageEntry> { it.totalTimeMs }.thenByDescending { it.launchCount })

    return TvUsageSnapshot(
        window = window,
        timeRangeLabel = ranges[chosenKey].orEmpty(),
        entries = entries,
        fallbackNote = fallbackNote
    )
}

internal fun formatUsageDuration(ms: Long): String {
    if (ms <= 0L) return "0s"
    val totalSeconds = ms / 1000L
    if (totalSeconds == 0L) return "<1s"
    val hours = totalSeconds / 3600L
    val minutes = (totalSeconds % 3600L) / 60L
    val seconds = totalSeconds % 60L
    return when {
        hours >= 10L -> "${hours}h ${minutes}m"
        hours > 0L -> if (minutes > 0L) "${hours}h ${minutes}m" else "${hours}h"
        minutes >= 10L -> "${minutes}m"
        minutes > 0L -> if (seconds > 0L) "${minutes}m ${seconds}s" else "${minutes}m"
        else -> "${seconds}s"
    }
}

internal fun formatUsageShare(part: Long, total: Long): String {
    if (total <= 0L || part <= 0L) return "0%"
    val pct = (part.toDouble() * 100.0 / total.toDouble())
    return when {
        pct < 1.0 -> "<1%"
        pct >= 10.0 -> "${pct.toInt()}%"
        else -> String.format(Locale.US, "%.1f%%", pct)
    }
}

internal fun buildUsageShareReport(
    tvModel: String,
    snapshot: TvUsageSnapshot,
    visibleEntries: List<AppUsageEntry>
): String = buildString {
    appendLine("A4 TV Bridge — TV App Usage (${snapshot.window.label})")
    appendLine("TV: $tvModel")
    if (snapshot.timeRangeLabel.isNotBlank()) {
        appendLine("Range: ${snapshot.timeRangeLabel}")
    }
    val totalMs = visibleEntries.sumOf { it.totalTimeMs }
    val totalLaunches = visibleEntries.sumOf { it.launchCount }
    appendLine("Total Screen Time: ${formatUsageDuration(totalMs)}")
    appendLine("Total Launches: $totalLaunches")
    appendLine()
    visibleEntries.take(10).forEachIndexed { idx, item ->
        val share = formatUsageShare(item.totalTimeMs, totalMs)
        appendLine("${idx + 1}. ${displayName(item.packageName)} — ${formatUsageDuration(item.totalTimeMs)} ($share) · ${item.launchCount} launches")
    }
}.trim()
