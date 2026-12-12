package dev.a4tvbridge.independent

import android.view.Gravity
import android.widget.LinearLayout

internal data class StorageBenchmarkTarget(
    val label: String,
    val path: String,
    val isInternal: Boolean
)

internal data class StorageSpeedBenchmarkResult(
    val targetLabel: String,
    val targetPath: String,
    val testSizeMb: Int,
    val writeSpeedMbSec: Double,
    val readSpeedMbSec: Double
) {
    val gradeTitle: String
        get() = when {
            writeSpeedMbSec >= 40.0 && readSpeedMbSec >= 80.0 -> "Excellent · 4K Remux & Adoptable App Ready"
            writeSpeedMbSec >= 18.0 && readSpeedMbSec >= 35.0 -> "Good · Adoptable Storage & 4K Streaming Safe"
            readSpeedMbSec >= 18.0 -> "Moderate · Media Playback OK (Slow for Apps)"
            else -> "Slow Storage · Not Recommended for Adoptable Apps"
        }

    val isAdoptableSafe: Boolean
        get() = writeSpeedMbSec >= 18.0 && readSpeedMbSec >= 35.0
}

internal fun parseDdSpeedMbPerSec(ddOutput: String, testSizeMb: Int, elapsedMsFallback: Long): Double {
    // Handles GNU/Toybox/BusyBox formats like:
    // "33554432 bytes (32 M) copied, 0.842 s, 39.8 MB/s" or "33554432 bytes transferred in 0.842 secs (39850869 bytes/sec)"
    Regex("""([0-9]+(?:\.[0-9]+)?)\s*([KMG])B/s""", RegexOption.IGNORE_CASE).find(ddOutput)?.let { m ->
        val num = m.groupValues[1].toDoubleOrNull() ?: 0.0
        val unit = m.groupValues[2].uppercase()
        return when (unit) {
            "G" -> num * 1024.0
            "K" -> num / 1024.0
            else -> num
        }
    }
    Regex("""\(([0-9]+)\s*bytes/sec\)""", RegexOption.IGNORE_CASE).find(ddOutput)?.let { m ->
        val bps = m.groupValues[1].toDoubleOrNull() ?: 0.0
        if (bps > 0.0) return bps / (1024.0 * 1024.0)
    }
    Regex("""(?:copied,\s*|in\s+)([0-9]+(?:\.[0-9]+)?)\s*(?:s|secs)""", RegexOption.IGNORE_CASE).find(ddOutput)?.let { m ->
        val secs = m.groupValues[1].toDoubleOrNull() ?: 0.0
        if (secs > 0.001) return testSizeMb.toDouble() / secs
    }
    val safeSec = (elapsedMsFallback.coerceAtLeast(50L)) / 1000.0
    return testSizeMb.toDouble() / safeSec
}

internal fun parseStorageSpeedBenchmarkOutput(
    rawOutput: String,
    target: StorageBenchmarkTarget,
    testSizeMb: Int
): StorageSpeedBenchmarkResult {
    var section = ""
    val writeBuf = StringBuilder()
    val readBuf = StringBuilder()
    var writeMs = 1000L
    var readMs = 1000L

    for (rawLine in rawOutput.lineSequence()) {
        val line = rawLine.trim()
        when (line) {
            "__write" -> { section = "w"; continue }
            "__read" -> { section = "r"; continue }
        }
        if (line.startsWith("__w_ms=")) {
            writeMs = line.substringAfter('=').trim().toLongOrNull()?.coerceAtLeast(1L) ?: 1000L
            continue
        }
        if (line.startsWith("__r_ms=")) {
            readMs = line.substringAfter('=').trim().toLongOrNull()?.coerceAtLeast(1L) ?: 1000L
            continue
        }
        when (section) {
            "w" -> writeBuf.appendLine(line)
            "r" -> readBuf.appendLine(line)
        }
    }

    val wSpeed = parseDdSpeedMbPerSec(writeBuf.toString(), testSizeMb, writeMs)
    val rSpeed = parseDdSpeedMbPerSec(readBuf.toString(), testSizeMb, readMs)

    return StorageSpeedBenchmarkResult(
        targetLabel = target.label,
        targetPath = target.path,
        testSizeMb = testSizeMb,
        writeSpeedMbSec = wSpeed,
        readSpeedMbSec = rSpeed
    )
}

internal fun TvConnection.listBenchmarkableStorageTargets(): List<StorageBenchmarkTarget> {
    val targets = mutableListOf(
        StorageBenchmarkTarget("Internal TV Storage (/sdcard)", "/sdcard/Download", isInternal = true)
    )
    val usbState = runCatching { readUsbStorageState() }.getOrNull()
    usbState?.externalVolumes?.filter { it.isMounted && !it.mountPath.isNullOrBlank() }?.forEach { vol ->
        targets += StorageBenchmarkTarget(
            label = vol.displayTitle,
            path = vol.mountPath!!,
            isInternal = false
        )
    }
    return targets
}

internal fun TvConnection.runStorageSpeedBenchmark(
    target: StorageBenchmarkTarget,
    testSizeMb: Int = 32
): StorageSpeedBenchmarkResult {
    val safeSize = testSizeMb.coerceIn(16, 128)
    val cleanBase = target.path.trimEnd('/')
    require(cleanBase.startsWith("/sdcard") || cleanBase.startsWith("/storage/")) {
        "Benchmark path must be inside /sdcard or /storage."
    }
    val testFile = "$cleanBase/.a4_speed_bench_${System.currentTimeMillis()}.tmp"
    val dropCachesCmd = when {
        capabilities.isAdbRoot -> "echo 3 > /proc/sys/vm/drop_caches 2>/dev/null || true"
        capabilities.hasSu -> "su -c 'echo 3 > /proc/sys/vm/drop_caches' 2>/dev/null || true"
        else -> ""
    }
    val script = """
        mkdir -p ${shellText(cleanBase)} 2>/dev/null || true
        T1=${'$'}(date +%s%3N 2>/dev/null || echo 0)
        echo "__write"
        dd if=/dev/zero of=${shellText(testFile)} bs=1048576 count=$safeSize 2>&1 || echo "__w_err"
        sync 2>/dev/null || true
        $dropCachesCmd
        T2=${'$'}(date +%s%3N 2>/dev/null || echo 0)
        if [ "${'$'}T1" -gt 0 ] 2>/dev/null && [ "${'$'}T2" -gt "${'$'}T1" ] 2>/dev/null; then
            echo "__w_ms=${'$'}((T2 - T1))"
        fi
        T3=${'$'}(date +%s%3N 2>/dev/null || echo 0)
        echo "__read"
        dd if=${shellText(testFile)} of=/dev/null bs=1048576 2>&1 || echo "__r_err"
        T4=${'$'}(date +%s%3N 2>/dev/null || echo 0)
        if [ "${'$'}T3" -gt 0 ] 2>/dev/null && [ "${'$'}T4" -gt "${'$'}T3" ] 2>/dev/null; then
            echo "__r_ms=${'$'}((T4 - T3))"
        fi
        rm -f ${shellText(testFile)} 2>/dev/null || true
    """.trimIndent()
    val raw = command(script).text
    check(!raw.contains("__w_err")) { "Write test failed on ${target.path} (storage may be read-only or full)." }
    return parseStorageSpeedBenchmarkOutput(raw, target, safeSize)
}

internal fun BridgeActivity.storageSpeedBenchmarkPage() {
    val owner = content
    pageHeader(
        "Internal & USB Storage Speed Benchmark",
        "Test real sequential Write & Read throughput (MB/s) on Internal TV storage or connected USB drives before moving apps or playing 4K Remuxes"
    )
    capabilityBanner(TvFeature.STORAGE_BENCHMARK)?.let { banner ->
        content.addView(banner, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
            bottomMargin = px(12)
        })
    }

    val host = column()
    host.addView(text("Detecting internal storage & mounted USB drives…", 13, muted).apply {
        setPadding(px(4), px(6), px(4), px(6))
    })
    content.addView(host)

    val resultsHistory = mutableListOf<StorageSpeedBenchmarkResult>()

    fun render(targets: List<StorageBenchmarkTarget>) {
        if (content !== owner) return
        host.removeAllViews()

        // 1. Target Picker Cards
        host.addView(sectionLabel("Select Storage Drive to Benchmark (32 MB Safe Test)"),
            LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(6) })

        for (target in targets) {
            val card = outlinedCard(field, radius = 16, stroke = 1)
            val r = row().apply { gravity = Gravity.CENTER_VERTICAL }
            val col = column().apply {
                addView(text(target.label, 14, ink, bold = true))
                addView(text("${target.path} · Temporary file auto-deleted immediately", 11, muted).apply {
                    setPadding(0, px(2), 0, 0)
                })
            }
            r.addView(col, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f).apply { marginEnd = px(8) })
            r.addView(button("Test Speed", emphasis = !target.isInternal || targets.size == 1) {
                report("Running 32 MB sequential Write & Read test on ${target.label}…", NoticeTone.WORKING)
                tvTask({ runStorageSpeedBenchmark(target, 32) }) { res ->
                    resultsHistory.removeAll { it.targetPath == res.targetPath }
                    resultsHistory.add(0, res)
                    report(
                        String.format(java.util.Locale.US, "%s: Write %.1f MB/s · Read %.1f MB/s", res.targetLabel, res.writeSpeedMbSec, res.readSpeedMbSec),
                        NoticeTone.SUCCESS
                    )
                    render(targets)
                }
            })
            card.addView(r)
            host.addView(card, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
                bottomMargin = px(8)
            })
        }

        // 2. Results History
        if (resultsHistory.isNotEmpty()) {
            host.addView(sectionLabel("Benchmark Results"),
                LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { topMargin = px(6); bottomMargin = px(6) })

            for (res in resultsHistory) {
                val resCard = outlinedCard(if (res.isAdoptableSafe) greenBg else warningBg, radius = 16, stroke = 1)
                resCard.addView(text(res.targetLabel, 15, ink, bold = true))
                resCard.addView(text(res.gradeTitle, 12, if (res.isAdoptableSafe) successInk else orange, bold = true).apply {
                    setPadding(0, px(3), 0, px(10))
                })

                val metricsRow = row()
                fun speedTile(title: String, mbps: Double): LinearLayout = outlinedCard(field, radius = 12, stroke = 1).apply {
                    addView(text(title, 10, muted, bold = true).apply { letterSpacing = 0.08f })
                    addView(text(String.format(java.util.Locale.US, "%.1f MB/s", mbps), 20, accent, bold = true).apply {
                        typeface = monoTypeface
                        setPadding(0, px(3), 0, 0)
                    })
                }
                val isRooted = connection?.capabilities?.isRooted == true
                metricsRow.addView(speedTile("SEQUENTIAL WRITE", res.writeSpeedMbSec),
                    LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f).apply { marginEnd = px(8) })
                metricsRow.addView(speedTile(if (isRooted) "UNCACHED READ" else "CACHED READ*", res.readSpeedMbSec),
                    LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f))
                resCard.addView(metricsRow)
                resCard.addView(text(
                    if (isRooted) "Root detected: Linux page cache was flushed before Read measurement."
                    else "*Non-rooted Android TV cannot flush Linux RAM page cache, so Read speed is RAM-assisted. Use Sequential Write speed to judge real USB/flash performance.",
                    10,
                    muted
                ).apply { setPadding(0, px(6), 0, 0) })

                host.addView(resCard, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
                    bottomMargin = px(10)
                })
            }
        }
    }

    tvTask({ listBenchmarkableStorageTargets() }) { targets ->
        render(targets)
    }
}
