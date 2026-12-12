package dev.a4tvbridge.independent

import android.graphics.Color
import android.view.Gravity
import android.widget.LinearLayout
import kotlin.math.roundToInt

internal data class TvProcessItem(
    val pid: Int,
    val packageName: String,
    val cpuPercent: Double,
    val ramMb: Int,
    val stateLabel: String,
    val isUserApp: Boolean
)

internal data class TvTaskManagerSnapshot(
    val totalRamMb: Int,
    val usedRamMb: Int,
    val freeRamMb: Int,
    val totalCpuPercent: Double,
    val processes: List<TvProcessItem>
)

internal fun parseTvTaskManagerSnapshot(rawOutput: String, userPackages: Set<String>): TvTaskManagerSnapshot {
    var totalRamKb = 0L
    var availRamKb = 0L
    val processByPkg = linkedMapOf<String, TvProcessItem>()
    val pkgRegex = Regex("""([a-zA-Z][a-zA-Z0-9_]*(?:\.[a-zA-Z0-9_]+)+)(?::[a-zA-Z0-9_.-]+)?""")

    var section = ""
    for (rawLine in rawOutput.lineSequence()) {
        val line = rawLine.trim()
        if (line.isEmpty()) continue
        when (line) {
            "__meminfo" -> { section = "meminfo"; continue }
            "__top" -> { section = "top"; continue }
            "__ps" -> { section = "ps"; continue }
        }
        when (section) {
            "meminfo" -> {
                if (line.startsWith("MemTotal:", ignoreCase = true)) {
                    totalRamKb = Regex("""(\d+)""").find(line)?.groupValues?.get(1)?.toLongOrNull() ?: 0L
                } else if (line.startsWith("MemAvailable:", ignoreCase = true) ||
                    (availRamKb == 0L && line.startsWith("MemFree:", ignoreCase = true))
                ) {
                    availRamKb = Regex("""(\d+)""").find(line)?.groupValues?.get(1)?.toLongOrNull() ?: 0L
                }
            }
            "top", "ps" -> {
                val match = pkgRegex.findAll(line).lastOrNull() ?: continue
                val pkg = match.groupValues[1]
                if (!pkg.contains('.') || pkg.startsWith("android.hardware")) continue
                val tokens = line.split(Regex("\\s+")).filter { it.isNotBlank() }
                val pid = tokens.firstOrNull()?.toIntOrNull() ?: continue

                // Extract CPU% and RSS/RES from top or ps line
                var cpu = 0.0
                var ramMb = 0
                for (tok in tokens.drop(1)) {
                    val cleanTok = tok.removeSuffix("%")
                    if (tok.endsWith("%") || cleanTok.contains('.')) {
                        val parsed = cleanTok.toDoubleOrNull()
                        if (parsed != null && parsed in 0.0..800.0 && cpu == 0.0) {
                            cpu = parsed
                            continue
                        }
                    }
                    // Look for memory token like 142M, 185000K, or raw KB integer in ps
                    val upper = tok.uppercase()
                    when {
                        upper.endsWith("M") -> {
                            val m = upper.removeSuffix("M").toDoubleOrNull()
                            if (m != null && m in 4.0..8192.0 && ramMb == 0) ramMb = m.roundToInt()
                        }
                        upper.endsWith("G") -> {
                            val g = upper.removeSuffix("G").toDoubleOrNull()
                            if (g != null && g in 0.1..16.0 && ramMb == 0) ramMb = (g * 1024).roundToInt()
                        }
                        upper.endsWith("K") -> {
                            val k = upper.removeSuffix("K").toLongOrNull()
                            if (k != null && k in 4096..8_388_608 && ramMb == 0) ramMb = (k / 1024L).toInt()
                        }
                        section == "ps" -> {
                            val kb = tok.toLongOrNull()
                            if (kb != null && kb in 1024..8_388_608 && ramMb == 0) ramMb = (kb / 1024L).toInt()
                        }
                    }
                }
                val isUser = pkg in userPackages
                val stateLabel = when {
                    cpu >= 12.0 -> "High CPU"
                    cpu >= 1.5 -> "Active"
                    else -> "Background"
                }
                val existing = processByPkg[pkg]
                if (existing == null) {
                    processByPkg[pkg] = TvProcessItem(
                        pid = pid,
                        packageName = pkg,
                        cpuPercent = cpu,
                        ramMb = ramMb,
                        stateLabel = stateLabel,
                        isUserApp = isUser
                    )
                } else {
                    processByPkg[pkg] = existing.copy(
                        cpuPercent = (existing.cpuPercent + cpu).coerceAtMost(400.0),
                        ramMb = maxOf(existing.ramMb, ramMb),
                        stateLabel = if (existing.cpuPercent + cpu >= 12.0) "High CPU" else existing.stateLabel
                    )
                }
            }
        }
    }

    val totalMb = if (totalRamKb > 0) (totalRamKb / 1024L).toInt() else 0
    val freeMb = if (availRamKb > 0) (availRamKb / 1024L).toInt() else 0
    val usedMb = if (totalMb > 0) (totalMb - freeMb).coerceAtLeast(0) else 0
    val sorted = processByPkg.values.sortedWith(
        compareByDescending<TvProcessItem> { it.cpuPercent }
            .thenByDescending { it.ramMb }
            .thenBy { displayName(it.packageName).lowercase() }
    )
    val totalCpu = sorted.sumOf { it.cpuPercent }.coerceIn(0.0, 100.0)
    return TvTaskManagerSnapshot(
        totalRamMb = totalMb,
        usedRamMb = usedMb,
        freeRamMb = freeMb,
        totalCpuPercent = totalCpu,
        processes = sorted
    )
}

internal fun TvConnection.readTvTaskManagerSnapshot(): TvTaskManagerSnapshot {
    val userPkgs = runCatching { userPackages() }.getOrDefault(emptySet())
    val raw = command("""
        echo __meminfo
        cat /proc/meminfo 2>/dev/null | head -n 6 || true
        echo __top
        top -b -n 1 2>/dev/null | head -n 45 || true
        echo __ps
        ps -A -o PID,RSS,NAME 2>/dev/null || ps 2>/dev/null | head -n 60 || true
    """.trimIndent()).text
    return parseTvTaskManagerSnapshot(raw, userPkgs)
}

internal fun BridgeActivity.taskManagerPage() {
    val owner = content
    enablePullToRefresh { refresh() }
    pageHeader(
        "Live CPU & RAM Task Manager",
        "Inspect active TV processes ranked by live CPU % and RAM usage with 1-tap Force Stop & Cache Clear"
    )

    var sortMode = 0 // 0=By CPU %, 1=By RAM (MB), 2=User Apps Only
    val host = column()
    host.addView(text("Sampling live TV CPU & RAM processes…", 13, muted).apply { setPadding(px(4), px(6), px(4), px(6)) })
    content.addView(host)

    fun loadProcesses() {
        tvTask({ readTvTaskManagerSnapshot() }) { snap ->
            if (content !== owner) return@tvTask
            host.removeAllViews()

            // 1. Hero Telemetry Summary Card
            val hero = outlinedCard(field, radius = 18, stroke = 1)
            val ramPct = ((snap.usedRamMb.toFloat() / snap.totalRamMb.coerceAtLeast(1)) * 100f).roundToInt().coerceIn(1, 99)
            val top = row().apply {
                gravity = Gravity.CENTER_VERTICAL
                addView(text("TV System Load", 16, bold = true), LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f))
                val cpuStr = String.format(java.util.Locale.US, "CPU %.1f%% · RAM %d%%", snap.totalCpuPercent, ramPct)
                val badgeTone = if (ramPct >= 85 || snap.totalCpuPercent >= 70.0) orange else successInk
                val badgeBg = if (ramPct >= 85 || snap.totalCpuPercent >= 70.0) warningBg else greenBg
                addView(text(cpuStr, 11, badgeTone, bold = true).apply {
                    background = card(badgeBg, 9, outlined = false)
                    setPadding(px(10), px(4), px(10), px(4))
                })
            }
            hero.addView(top)
            hero.addView(text(
                "Used RAM: ${snap.usedRamMb} MB / ${snap.totalRamMb} MB (${snap.freeRamMb} MB free) · ${snap.processes.size} active app processes",
                12,
                muted
            ).apply { setPadding(0, px(4), 0, px(10)) })

            val heroActions = column()
            val killBgBtn = button("Kill Background Processes", emphasis = true) {
                tvTask({
                    command("am kill-all 2>/dev/null || true; pm trim-caches 512M 2>/dev/null || true")
                }) {
                    report("Trimmed background TV processes & caches.", NoticeTone.SUCCESS)
                    loadProcesses()
                }
            }
            val refreshProcBtn = button("Refresh") { loadProcesses() }
            adaptiveGrid(heroActions, listOf(killBgBtn, refreshProcBtn), compactCols = 1, wideCols = 2, gapDp = 8, rowGapDp = 8, compactThresholdDp = 360)
            hero.addView(heroActions)
            host.addView(hero, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
                bottomMargin = px(12)
            })

            // 2. Sort & Filter Strip
            val filterBar = column().apply {
                setPadding(px(4), px(4), px(4), px(4))
                background = card(field, 14, outlined = true)
            }
            val modes = listOf("By CPU %", "By RAM (MB)", "User Apps (${snap.processes.count { it.isUserApp }})")
            val filterBtns = modes.mapIndexed { idx, label ->
                val active = sortMode == idx
                textButton(label) {
                    sortMode = idx
                    loadProcesses()
                }.apply {
                    textSize = 12f
                    minHeight = px(40)
                    minimumHeight = px(40)
                    setPadding(px(6), px(6), px(6), px(6))
                    background = if (active) card(accentPill, 10, outlined = false) else null
                    setTextColor(if (active) Color.WHITE else dim)
                }
            }
            adaptiveGrid(filterBar, filterBtns, compactCols = 1, wideCols = 3, gapDp = 6, rowGapDp = 6, compactThresholdDp = 360)
            host.addView(filterBar, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
                bottomMargin = px(10)
            })

            // 3. Process List
            val filtered = when (sortMode) {
                1 -> snap.processes.sortedByDescending { it.ramMb }
                2 -> snap.processes.filter { it.isUserApp }.sortedByDescending { it.cpuPercent }
                else -> snap.processes
            }

            if (filtered.isEmpty()) {
                host.addView(outlinedCard(surfaceElevated, radius = 14, stroke = 1).apply {
                    addView(text("No matching running app processes found.", 12, muted))
                })
                return@tvTask
            }

            filtered.take(35).forEach { proc ->
                val itemCard = outlinedCard(surfaceElevated, radius = 16, stroke = 1)
                val titleRow = row().apply {
                    gravity = Gravity.CENTER_VERTICAL
                    addView(text(displayName(proc.packageName), 15, bold = true),
                        LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f))
                    val cpuFormatted = String.format(java.util.Locale.US, "%.1f%% CPU", proc.cpuPercent)
                    val ramFormatted = if (proc.ramMb > 0) "${proc.ramMb} MB" else "— MB"
                    val cpuColor = if (proc.cpuPercent >= 12.0) orange else accent
                    addView(text("$cpuFormatted · $ramFormatted", 11, cpuColor, bold = true).apply {
                        typeface = monoTypeface
                        background = card(if (proc.cpuPercent >= 12.0) warningBg else tint, 8, outlined = false)
                        setPadding(px(8), px(3), px(8), px(3))
                    })
                }
                itemCard.addView(titleRow)
                itemCard.addView(text(
                    "${proc.packageName} · PID ${proc.pid} · ${if (proc.isUserApp) "Installed App" else "System"}",
                    11,
                    muted
                ).apply {
                    typeface = monoTypeface
                    setPadding(0, px(3), 0, px(8))
                })

                val protectedPkg = isCoreProtectedPackage(proc.packageName)
                val btnRow = column()
                val forceBtn = button(if (protectedPkg) "Protected Core" else "Force Stop", emphasis = !protectedPkg) {
                    if (protectedPkg) {
                        report("${displayName(proc.packageName)} is a protected Android TV core process.", NoticeTone.INFO)
                        return@button
                    }
                    tvTask({ forceStop(proc.packageName) }) {
                        report("Force-stopped ${displayName(proc.packageName)}.", NoticeTone.SUCCESS)
                        loadProcesses()
                    }
                }
                val clearCacheBtn = button("Clear Cache") {
                    tvTask({
                        val safePkg = packageId(proc.packageName)
                        val full = command("pm clear --cache-only $safePkg 2>&1")
                        if (full.status == 0 && full.text.contains("Success", ignoreCase = true)) {
                            true
                        } else {
                            command("rm -rf /sdcard/Android/data/$safePkg/cache/* 2>/dev/null || true")
                            false
                        }
                    }) { fullCleared ->
                        report(
                            if (fullCleared) "Cleared full app cache for ${displayName(proc.packageName)}."
                            else "Cleared external cache for ${displayName(proc.packageName)} (private cache clear via ADB requires Android 14+).",
                            if (fullCleared) NoticeTone.SUCCESS else NoticeTone.INFO
                        )
                    }
                }
                adaptiveGrid(btnRow, listOf(forceBtn, clearCacheBtn), compactCols = 1, wideCols = 2, gapDp = 8, rowGapDp = 8, compactThresholdDp = 340)
                itemCard.addView(btnRow)

                host.addView(itemCard, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
                    bottomMargin = px(8)
                })
            }
        }
    }

    loadProcesses()
}
