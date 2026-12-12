package dev.a4tvbridge.independent

import android.view.Gravity
import android.widget.LinearLayout

internal enum class JunkCategory(val id: String, val title: String, val subtitle: String) {
    ORPHANED_APKS("apks", "Leftover .APK Installers", "Sideloaded APK files left behind in /sdcard/Download"),
    TEMP_PARTIAL("temp", "Incomplete .TMP / .PART Downloads", "Interrupted transfers & temporary scratch files"),
    THUMBNAILS("thumbs", "Thumbnail Databases & .Trash", "Cached media thumbnails (.thumbnails) & deleted trash"),
    EMPTY_DIRS("empty", "Empty Orphaned Folders", "Empty leftover directories inside /sdcard/Download")
}

internal data class JunkItemEntry(
    val category: JunkCategory,
    val path: String,
    val sizeBytes: Long
)

internal data class JunkSweeperReport(
    val items: List<JunkItemEntry>
) {
    val totalBytes: Long get() = items.sumOf { it.sizeBytes }
    fun itemsFor(cat: JunkCategory): List<JunkItemEntry> = items.filter { it.category == cat }
    fun bytesFor(cat: JunkCategory): Long = itemsFor(cat).sumOf { it.sizeBytes }
}

internal fun parseJunkSweeperReport(rawOutput: String): JunkSweeperReport {
    val list = mutableListOf<JunkItemEntry>()
    for (rawLine in rawOutput.lineSequence()) {
        val line = rawLine.trim()
        if (line.isEmpty() || !line.contains('|')) continue
        val parts = line.split('|', limit = 3)
        if (parts.size < 3) continue
        val catId = parts[0].trim()
        val sizeKb = parts[1].trim().toLongOrNull() ?: 0L
        val path = parts[2].trim()
        if (!path.startsWith("/sdcard/")) continue
        val cat = JunkCategory.entries.firstOrNull { it.id == catId } ?: continue
        list.add(JunkItemEntry(cat, path, sizeKb * 1024L))
    }
    return JunkSweeperReport(list.sortedByDescending { it.sizeBytes })
}

internal fun TvConnection.scanTvJunkSweeper(): JunkSweeperReport {
    val raw = command("""
        for f in /sdcard/Download/*.apk /sdcard/*.apk; do
            if [ -f "${'$'}f" ]; then
                KB=${'$'}(du -k "${'$'}f" 2>/dev/null | awk '{print ${'$'}1}')
                echo "apks|${'$'}{KB:-0}|${'$'}f"
            fi
        done
        for f in /sdcard/Download/*.part /sdcard/Download/*.tmp /sdcard/Download/*.crdownload /sdcard/Download/a4_cal_*.png /sdcard/Download/a4_ui_scan.xml /sdcard/Download/.a4_speed_bench_*.tmp /sdcard/Download/a4_profile_*.tar.gz /sdcard/Download/a4_restore_*.tar.gz; do
            if [ -f "${'$'}f" ]; then
                KB=${'$'}(du -k "${'$'}f" 2>/dev/null | awk '{print ${'$'}1}')
                echo "temp|${'$'}{KB:-0}|${'$'}f"
            fi
        done
        for d in /sdcard/DCIM/.thumbnails /sdcard/Pictures/.thumbnails /sdcard/.Trash /sdcard/Movies/.thumbnails; do
            if [ -e "${'$'}d" ]; then
                KB=${'$'}(du -sk "${'$'}d" 2>/dev/null | awk '{print ${'$'}1}')
                echo "thumbs|${'$'}{KB:-0}|${'$'}d"
            fi
        done
        for d in /sdcard/Download/*; do
            if [ -d "${'$'}d" ] && [ -z "${'$'}(ls -A "${'$'}d" 2>/dev/null)" ]; then
                echo "empty|4|${'$'}d"
            fi
        done
    """.trimIndent()).text
    return parseJunkSweeperReport(raw)
}

internal fun TvConnection.sweepJunkPaths(paths: Collection<String>): Int {
    val safePaths = paths.filter { it.startsWith("/sdcard/") && !it.contains("..") && it.length > 9 }
    if (safePaths.isEmpty()) return 0
    val script = safePaths.joinToString("; ") { p -> "rm -rf ${shellText(p)} 2>/dev/null || true" }
    command(script)
    return safePaths.size
}

internal fun BridgeActivity.junkSweeperPage() {
    val owner = content
    enablePullToRefresh { refresh() }
    pageHeader(
        "Orphaned .APK, Temp & Thumbnail Junk Sweeper",
        "Reclaim TV storage by sweeping leftover APK installers, incomplete .part/.tmp transfers, thumbnail caches & empty folders"
    )

    val host = column()
    host.addView(text("Scanning /sdcard for orphaned APK installers, temp files & thumbnail caches…", 13, muted).apply {
        setPadding(px(4), px(6), px(4), px(6))
    })
    content.addView(host)

    fun runScan() {
        tvTask({ scanTvJunkSweeper() }) { report ->
            if (content !== owner) return@tvTask
            host.removeAllViews()

            val hero = outlinedCard(field, radius = 18, stroke = 1)
            val top = row().apply {
                gravity = Gravity.CENTER_VERTICAL
                addView(text("Recoverable Junk Storage", 16, bold = true),
                    LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f))
                val tone = if (report.items.isNotEmpty()) orange else successInk
                val bg = if (report.items.isNotEmpty()) warningBg else greenBg
                addView(text(formatBytes(report.totalBytes), 12, tone, bold = true).apply {
                    typeface = monoTypeface
                    background = card(bg, 9, outlined = false)
                    setPadding(px(10), px(4), px(10), px(4))
                })
            }
            hero.addView(top)
            hero.addView(text(
                "${report.items.size} junk item(s) found across leftover APKs, partial downloads, thumbnail caches, and empty folders.",
                12,
                muted
            ).apply { setPadding(0, px(4), 0, px(10)) })

            val heroBtns = column()
            val sweepAllBtn = button(
                if (report.items.isEmpty()) "Storage Is Clean" else "Sweep All (${formatBytes(report.totalBytes)})",
                emphasis = report.items.isNotEmpty()
            ) {
                if (report.items.isEmpty()) return@button
                confirm(
                    "Sweep All ${report.items.size} Junk Item(s)?",
                    "Deletes ${formatBytes(report.totalBytes)} of leftover APK installers, partial temp files, and thumbnail caches from /sdcard."
                ) {
                    val paths = report.items.map { it.path }
                    tvTask({ sweepJunkPaths(paths) }) { count ->
                        report("Swept $count item(s) · Freed ${formatBytes(report.totalBytes)}.", NoticeTone.SUCCESS)
                        runScan()
                    }
                }
            }
            val rescanBtn = button("Rescan") { runScan() }
            adaptiveGrid(heroBtns, listOf(sweepAllBtn, rescanBtn), compactCols = 1, wideCols = 2, gapDp = 8, rowGapDp = 8, compactThresholdDp = 360)
            hero.addView(heroBtns)
            host.addView(hero, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
                bottomMargin = px(14)
            })

            JunkCategory.entries.forEach { cat ->
                val catItems = report.itemsFor(cat)
                val catBytes = report.bytesFor(cat)
                val card = outlinedCard(surfaceElevated, radius = 16, stroke = 1)
                val hdr = row().apply {
                    gravity = Gravity.CENTER_VERTICAL
                    val col = column().apply {
                        addView(text("${cat.title} (${catItems.size})", 14, bold = true))
                        addView(text(cat.subtitle, 11, muted).apply { setPadding(0, px(2), 0, 0) })
                    }
                    addView(col, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f).apply { marginEnd = px(8) })
                    addView(button(if (catItems.isEmpty()) "0 B" else "Clean ${formatBytes(catBytes)}", emphasis = catItems.isNotEmpty()) {
                        if (catItems.isEmpty()) return@button
                        val paths = catItems.map { it.path }
                        tvTask({ sweepJunkPaths(paths) }) { count ->
                            report("Cleaned $count item(s) from ${cat.title}.", NoticeTone.SUCCESS)
                            runScan()
                        }
                    }, LinearLayout.LayoutParams(BridgeActivity.WRAP, BridgeActivity.WRAP))
                }
                card.addView(hdr)

                if (catItems.isNotEmpty()) {
                    val samplePaths = catItems.take(4).joinToString("\n") {
                        "• ${it.path.removePrefix("/sdcard/")} (${formatBytes(it.sizeBytes)})"
                    }
                    card.addView(text(samplePaths, 11, muted).apply {
                        typeface = monoTypeface
                        setPadding(0, px(6), 0, 0)
                    })
                }
                host.addView(card, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
                    bottomMargin = px(8)
                })
            }
        }
    }

    runScan()
}
