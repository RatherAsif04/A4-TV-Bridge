package dev.a4tvbridge.independent

import android.view.Gravity
import android.widget.LinearLayout

internal data class TvZramMemoryState(
    val totalRamMb: Int,
    val availableRamMb: Int,
    val zramTotalMb: Int,
    val zramUsedMb: Int,
    val swappiness: Int?,
    val cachedBgProcesses: Int
) {
    val usedRamMb: Int get() = (totalRamMb - availableRamMb).coerceAtLeast(0)
    val usedRamPercent: Int get() = if (totalRamMb > 0) ((usedRamMb * 100f) / totalRamMb).toInt().coerceIn(0, 100) else 0
    val isLowRamBox: Boolean get() = totalRamMb in 1..2300
}

internal fun parseTvZramMemoryState(rawOutput: String): TvZramMemoryState {
    var totalKb = 0L
    var availKb = 0L
    var swapTotalKb = 0L
    var swapFreeKb = 0L
    var swappiness: Int? = null
    var bgCount = 0

    for (rawLine in rawOutput.lineSequence()) {
        val line = rawLine.trim()
        when {
            line.startsWith("MemTotal:") -> {
                totalKb = Regex("""\d+""").find(line)?.value?.toLongOrNull() ?: 0L
            }
            line.startsWith("MemAvailable:") -> {
                availKb = Regex("""\d+""").find(line)?.value?.toLongOrNull() ?: 0L
            }
            line.startsWith("SwapTotal:") -> {
                swapTotalKb = Regex("""\d+""").find(line)?.value?.toLongOrNull() ?: 0L
            }
            line.startsWith("SwapFree:") -> {
                swapFreeKb = Regex("""\d+""").find(line)?.value?.toLongOrNull() ?: 0L
            }
            line.startsWith("swappiness=") -> {
                swappiness = line.substringAfter('=', "").trim().toIntOrNull()
            }
            line.startsWith("bg_procs=") -> {
                bgCount = line.substringAfter('=', "").trim().toIntOrNull() ?: 0
            }
        }
    }

    val zramTotalMb = (swapTotalKb / 1024L).toInt().coerceAtLeast(0)
    val zramUsedMb = ((swapTotalKb - swapFreeKb).coerceAtLeast(0L) / 1024L).toInt()
    return TvZramMemoryState(
        totalRamMb = (totalKb / 1024L).toInt().coerceAtLeast(0),
        availableRamMb = (availKb / 1024L).toInt().coerceAtLeast(0),
        zramTotalMb = zramTotalMb,
        zramUsedMb = zramUsedMb,
        swappiness = swappiness,
        cachedBgProcesses = bgCount
    )
}

internal fun TvConnection.readTvZramMemoryState(): TvZramMemoryState {
    val raw = command("""
        grep -E "^(MemTotal|MemAvailable|SwapTotal|SwapFree):" /proc/meminfo 2>/dev/null
        echo "swappiness=${'$'}(cat /proc/sys/vm/swappiness 2>/dev/null)"
        echo "bg_procs=${'$'}(dumpsys activity processes 2>/dev/null | grep -cE "Proc #.*cached" || echo 0)"
    """.trimIndent()).text
    return parseTvZramMemoryState(raw)
}

internal fun TvConnection.trimAllBackgroundTvApps(maxProcessLimit: Int? = null): Int {
    val before = readTvZramMemoryState().availableRamMb
    command("am kill-all 2>/dev/null || true; pm trim-caches 512M 2>/dev/null || true")
    Thread.sleep(300)
    val after = readTvZramMemoryState().availableRamMb
    return (after - before).coerceAtLeast(0)
}

internal fun BridgeActivity.zramOptimizerPage() {
    val owner = content
    enablePullToRefresh { refresh() }
    pageHeader(
        "RAM ZRAM & Low-Memory Optimizer",
        "Inspect ZRAM swap pressure, swappiness, and background process limits on 1 GB / 2 GB Android TV boxes"
    )

    val host = column()
    host.addView(text("Reading /proc/meminfo & ZRAM swap metrics…", 13, muted).apply {
        setPadding(px(4), px(6), px(4), px(6))
    })
    content.addView(host)

    fun loadState() {
        tvTask({ readTvZramMemoryState() }) { st ->
            if (content !== owner) return@tvTask
            host.removeAllViews()

            val heroCard = outlinedCard(if (st.isLowRamBox) warningBg else field, radius = 18, stroke = 1)
            val top = row().apply {
                gravity = Gravity.CENTER_VERTICAL
                addView(text("${st.availableRamMb} MB Free RAM", 18, bold = true),
                    LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f))
                addView(text("${st.usedRamPercent}% used", 12, if (st.usedRamPercent > 82) orange else accent, bold = true).apply {
                    background = card(tint, 9, outlined = false)
                    setPadding(px(10), px(4), px(10), px(4))
                })
            }
            heroCard.addView(top)
            heroCard.addView(text(
                "Total RAM: ${st.totalRamMb} MB · ZRAM Swap Used: ${st.zramUsedMb} / ${st.zramTotalMb} MB" +
                    (st.swappiness?.let { " · vm.swappiness=$it" } ?: ""),
                12,
                muted
            ).apply { setPadding(0, px(4), 0, px(10)) })

            heroCard.addView(button("Boost Free RAM Now (Kill Background & Trim 512MB)", emphasis = true) {
                tvTask({ trimAllBackgroundTvApps() }) { freedMb ->
                    report("Reclaimed ~${freedMb} MB RAM by clearing background cached processes.", NoticeTone.SUCCESS)
                    loadState()
                }
            })
            host.addView(heroCard, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
                bottomMargin = px(14)
            })

            host.addView(sectionLabel("Low-Memory Killer & Background Process Cap"),
                LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(6) })
            val lmkCard = outlinedCard(field, radius = 16, stroke = 1)
            lmkCard.addView(text(
                "Currently tracking ${st.cachedBgProcesses} cached background process(es). Android TV restricts changing the persistent Background Process Limit from non-rooted ADB — open TV Developer Options below to set 'At most 2/3 processes'.",
                12,
                muted
            ).apply { setPadding(0, 0, 0, px(8)) })
            val lmkBtns = listOf(
                button("Kill Cached Apps Now", emphasis = true) {
                    tvTask({ trimAllBackgroundTvApps() }) { freed ->
                        report("Killed cached background apps and freed ~${freed} MB RAM.", NoticeTone.SUCCESS)
                        loadState()
                    }
                },
                button("Open TV Developer Options") {
                    tvTask({
                        command("am start --user 0 -a android.settings.APPLICATION_DEVELOPMENT_SETTINGS >/dev/null 2>&1 || am start --user 0 -a android.settings.SETTINGS >/dev/null 2>&1 || true")
                    }) {
                        report("Opened TV Developer Options — scroll to 'Background process limit'.", NoticeTone.SUCCESS)
                    }
                }
            )
            adaptiveGrid(lmkCard, lmkBtns, compactCols = 1, wideCols = 2, gapDp = 6, rowGapDp = 6, compactThresholdDp = 380)
            host.addView(lmkCard, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP))
        }
    }

    loadState()
}
