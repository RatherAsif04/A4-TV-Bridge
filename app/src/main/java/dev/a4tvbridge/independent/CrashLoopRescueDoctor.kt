package dev.a4tvbridge.independent

import android.view.Gravity
import android.widget.LinearLayout

internal data class CrashingTvAppEntry(
    val packageName: String,
    val crashType: String,
    val summaryLine: String,
    val hitCount: Int
)

internal data class CrashDoctorReport(
    val topForegroundPackage: String,
    val activeHomeLauncher: String,
    val safeOverlayCleanupDone: Boolean,
    val crashingApps: List<CrashingTvAppEntry>
)

internal fun parseCrashDoctorReport(rawOutput: String): CrashDoctorReport {
    var section = ""
    var topPkg = ""
    var homePkg = ""
    val crashHits = linkedMapOf<String, Triple<String, String, Int>>()
    val pkgRegex = Regex("""([a-zA-Z][a-zA-Z0-9_]*(?:\.[a-zA-Z0-9_]+){2,})""")

    fun recordHit(pkg: String, kind: String, detail: String) {
        if (pkg.startsWith("android.") || pkg == "com.android.systemui") return
        val existing = crashHits[pkg]
        if (existing == null) {
            crashHits[pkg] = Triple(kind, detail.take(120), 1)
        } else {
            crashHits[pkg] = Triple(existing.first, existing.second, existing.third + 1)
        }
    }

    for (rawLine in rawOutput.lineSequence()) {
        val line = rawLine.trim()
        when (line) {
            "__top_pkg" -> { section = "top"; continue }
            "__home_pkg" -> { section = "home"; continue }
            "__crashes" -> { section = "crashes"; continue }
            "__dropbox" -> { section = "dropbox"; continue }
            "__logcat_fatal" -> { section = "logcat"; continue }
        }
        if (line.isEmpty()) continue

        when (section) {
            "top" -> if (topPkg.isEmpty()) {
                pkgRegex.find(line)?.value?.let { topPkg = it }
            }
            "home" -> if (homePkg.isEmpty()) {
                pkgRegex.find(line)?.value?.let { homePkg = it }
            }
            "crashes" -> {
                val match = pkgRegex.find(line)
                if (match != null) {
                    val kind = if (line.contains("ANR", true) || line.contains("Not Responding", true)) "ANR Freeze" else "App Crash"
                    recordHit(match.value, kind, line)
                }
            }
            "dropbox" -> {
                val match = pkgRegex.find(line)
                if (match != null) {
                    val kind = if (line.contains("anr", true)) "ANR Freeze" else "Crash Dump"
                    recordHit(match.value, kind, line)
                }
            }
            "logcat" -> {
                if (line.contains("Process:", true) || line.contains("ANR in", true) || line.contains("FATAL", true)) {
                    val match = pkgRegex.find(line)
                    if (match != null) {
                        val kind = if (line.contains("ANR", true)) "ANR Freeze" else "Fatal Exception"
                        recordHit(match.value, kind, line)
                    }
                }
            }
        }
    }

    val list = crashHits.map { (pkg, meta) ->
        CrashingTvAppEntry(
            packageName = pkg,
            crashType = meta.first,
            summaryLine = meta.second,
            hitCount = meta.third
        )
    }.sortedByDescending { it.hitCount }

    return CrashDoctorReport(
        topForegroundPackage = topPkg,
        activeHomeLauncher = homePkg,
        safeOverlayCleanupDone = false,
        crashingApps = list
    )
}

internal fun TvConnection.readCrashDoctorReport(): CrashDoctorReport {
    val raw = command("""
        echo "__top_pkg"
        dumpsys activity activities 2>/dev/null | grep -E 'mResumedActivity|topResumedActivity' | head -n 4 || true
        dumpsys window displays 2>/dev/null | grep -E 'mCurrentFocus|mFocusedApp' | head -n 4 || true
        echo "__home_pkg"
        cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.HOME 2>/dev/null | tail -n 1 || true
        echo "__crashes"
        dumpsys activity crashes 2>/dev/null | head -n 40 || true
        echo "__dropbox"
        dumpsys dropbox 2>/dev/null | grep -iE 'crash|anr' | tail -n 25 || true
        echo "__logcat_fatal"
        logcat -d -b crash -t 60 2>/dev/null | grep -iE 'Process:|FATAL EXCEPTION|ANR in' || true
    """.trimIndent()).text
    return parseCrashDoctorReport(raw)
}

internal fun TvConnection.rescueCrashingPackage(
    packageName: String,
    rollbackSystemUpdates: Boolean = false
): String {
    val safePkg = packageId(packageName)
    val script = buildString {
        appendLine("am force-stop ${shellText(safePkg)} 2>/dev/null || true")
        appendLine("if pm clear --cache-only ${shellText(safePkg)} >/dev/null 2>&1; then echo CACHE_FULL; else rm -rf /sdcard/Android/data/${shellText(safePkg)}/cache/* 2>/dev/null || true; echo CACHE_EXT; fi")
        appendLine("cmd appops reset ${shellText(safePkg)} 2>/dev/null || true")
        if (rollbackSystemUpdates) {
            appendLine("RB=${'$'}(pm uninstall-system-updates ${shellText(safePkg)} 2>&1)")
            appendLine("echo \"ROLLBACK:${'$'}RB\"")
        }
        appendLine("echo RESCUED_OK")
    }
    val out = command(script).text
    if (rollbackSystemUpdates) invalidatePackageCache()
    return out
}

internal fun TvConnection.runEmergencyCrashLoopBreaker(): String {
    return command("""
        wm size reset 2>/dev/null || true
        wm density reset 2>/dev/null || true
        wm overscan reset 2>/dev/null || true
        settings put global policy_control null 2>/dev/null || true
        am kill-all 2>/dev/null || true
        pm trim-caches 512M 2>/dev/null || true
        input keyevent 3 2>/dev/null || true
        echo EMERGENCY_RESCUE_DONE
    """.trimIndent()).text
}

internal fun BridgeActivity.crashDoctorPage() {
    val owner = content
    enablePullToRefresh { refresh() }
    pageHeader(
        "App Crash Loop Rescue & Safe-Mode Doctor",
        "Detect apps stuck in crash/ANR loops, break black-screen launcher flickers, rollback bad updates & reset display overrides"
    )

    val host = column()
    host.addView(text("Analyzing TV crash buffers, ANR traces & active window stack…", 13, muted).apply {
        setPadding(px(4), px(6), px(4), px(6))
    })
    content.addView(host)

    fun loadReport() {
        tvTask({ readCrashDoctorReport() }) { report ->
            if (content !== owner) return@tvTask
            host.removeAllViews()

            // 1. 1-Tap Emergency Flicker / Black-Screen Breaker Card
            val rescueHero = outlinedCard(field, radius = 18, stroke = 1)
            rescueHero.addView(text("1-Tap Emergency Screen & Crash-Loop Breaker", 15, bold = true))
            rescueHero.addView(text(
                "If your TV screen is flickering, stuck on 'Optimizing Storage', or locked in a bad DPI/overscan state, run the emergency rescue to reset display overrides, kill background crash loops, trim caches, and return Home.",
                12,
                muted
            ).apply { setPadding(0, px(4), 0, px(10)) })

            val metaLine = buildString {
                if (report.topForegroundPackage.isNotBlank()) {
                    append("Focused: ${displayName(report.topForegroundPackage)}")
                }
                if (report.activeHomeLauncher.isNotBlank()) {
                    if (isNotEmpty()) append(" · ")
                    append("Launcher: ${displayName(report.activeHomeLauncher)}")
                }
            }
            if (metaLine.isNotEmpty()) {
                rescueHero.addView(text(metaLine, 12, accent, bold = true).apply {
                    setPadding(0, 0, 0, px(10))
                })
            }

            rescueHero.addView(button("Run Emergency TV Rescue & Reset Overrides", emphasis = true) {
                tvTask({ runEmergencyCrashLoopBreaker() }) {
                    report("Emergency rescue complete: reset display overrides, killed background loops & returned Home.", NoticeTone.SUCCESS)
                    loadReport()
                }
            })
            if (report.topForegroundPackage.isNotBlank() && !isCoreProtectedPackage(report.topForegroundPackage)) {
                rescueHero.addView(button("Force-Stop Stuck Foreground App (${displayName(report.topForegroundPackage)})") {
                    tvTask({ rescueCrashingPackage(report.topForegroundPackage, rollbackSystemUpdates = false) }) {
                        report("Force-stopped & cleared cache for ${displayName(report.topForegroundPackage)}.", NoticeTone.SUCCESS)
                        loadReport()
                    }
                }, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { topMargin = px(8) })
            }
            host.addView(rescueHero, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
                bottomMargin = px(14)
            })

            // 2. Detected Crashing / ANR Apps
            host.addView(sectionLabel("Detected Crash & ANR Offenders (${report.crashingApps.size})", "Rescan") {
                loadReport()
            }, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(6) })

            if (report.crashingApps.isEmpty()) {
                host.addView(outlinedCard(greenBg, radius = 16, stroke = 1).apply {
                    addView(text("✓ No Active Crash Loops or ANR Freezes Detected", 14, successInk, bold = true))
                    addView(text("Your TV crash log buffer and ActivityManager ANR queues are clean.", 12, muted).apply {
                        setPadding(0, px(3), 0, 0)
                    })
                }, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(12) })
            } else {
                for (entry in report.crashingApps) {
                    val card = outlinedCard(field, radius = 16, stroke = 1)
                    val topRow = row().apply { gravity = Gravity.CENTER_VERTICAL }
                    topRow.addView(appBadge(entry.packageName), LinearLayout.LayoutParams(px(36), px(36)).apply { marginEnd = px(10) })
                    val col = column().apply {
                        addView(text(displayName(entry.packageName), 15, ink, bold = true))
                        addView(text("${entry.packageName} · ${entry.crashType} (${entry.hitCount}×)", 11, dangerInk, bold = true).apply {
                            setPadding(0, px(2), 0, 0)
                        })
                    }
                    topRow.addView(col, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f))
                    card.addView(topRow)

                    if (entry.summaryLine.isNotBlank()) {
                        card.addView(text(entry.summaryLine, 11, muted).apply {
                            typeface = monoTypeface
                            setPadding(0, px(6), 0, px(8))
                        })
                    }

                    val actionRow = row()
                    actionRow.addView(button("Rescue (Stop + Cache)", emphasis = true) {
                        tvTask({ rescueCrashingPackage(entry.packageName, rollbackSystemUpdates = false) }) {
                            report("Rescued ${displayName(entry.packageName)} (Force-stopped, cache cleared & AppOps reset).", NoticeTone.SUCCESS)
                            loadReport()
                        }
                    }, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1.15f).apply { marginEnd = px(6) })

                    actionRow.addView(button("Rollback Update") {
                        confirm(
                            "Rollback updates for ${displayName(entry.packageName)}?",
                            "Rolls back Play Store updates on pre-installed system apps (not applicable to user-sideloaded apps)."
                        ) {
                            tvTask({ rescueCrashingPackage(entry.packageName, rollbackSystemUpdates = true) }) { out ->
                                val rbLine = out.lineSequence().firstOrNull { it.startsWith("ROLLBACK:") }?.substringAfter("ROLLBACK:")?.trim().orEmpty()
                                val ok = rbLine.contains("Success", ignoreCase = true)
                                report(
                                    if (ok) "Rolled back system updates & stopped ${displayName(entry.packageName)}."
                                    else "Stopped ${displayName(entry.packageName)}. Rollback only applies to updated system apps (${rbLine.take(70).ifBlank { "not a system app" }}).",
                                    if (ok) NoticeTone.SUCCESS else NoticeTone.INFO
                                )
                                loadReport()
                            }
                        }
                    }, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f))

                    card.addView(actionRow, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
                        topMargin = px(4)
                    })
                    host.addView(card, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
                        bottomMargin = px(8)
                    })
                }
            }
        }
    }

    loadReport()
}
