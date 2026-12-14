package dev.a4tvbridge.independent

import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.RippleDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import java.util.Locale
import kotlin.math.ceil

internal fun BridgeActivity.appUsagePage() {
    val tv = connection ?: return
    val owner = content

    var selectedWindow = UsageWindow.DAILY
    var selectedMode = UsageChartMode.TIME_SPENT
    var userAppsOnly = true
    var selectedPkg: String? = null
    var latestSnapshot: TvUsageSnapshot? = null
    var installedById: Map<String, InstalledPackage> = emptyMap()
    var latestShareReport = "A4 TV Bridge — TV App Usage\nTV: ${tv.model}"

    // Top bar with title + Share action
    val topBar = row()
    topBar.addView(text("App Usage", 24, bold = true), LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f))
    val sharePill = text("Share", 12, accentBright, bold = true).apply {
        gravity = Gravity.CENTER
        minHeight = px(48)
        minimumHeight = px(48)
        background = interactiveBackground(card(surfaceElevated, 12, outlined = true), radius = 12)
        setPadding(px(14), px(8), px(14), px(8))
        isClickable = true
        isFocusable = true
        contentDescription = "Share TV app usage report"
        setOnClickListener {
            val share = Intent(Intent.ACTION_SEND).setType("text/plain")
                .putExtra(Intent.EXTRA_TEXT, latestShareReport)
            startActivity(Intent.createChooser(share, "Share TV App Usage"))
        }
    }
    topBar.addView(sharePill)
    content.addView(topBar, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(4) })
    content.addView(text("Screen time & launch frequency analytics for installed TV apps", 13, muted).apply {
        setPadding(0, 0, 0, px(12))
    })

    // Timeframe segmented pill bar: 24 Hours | 7 Days | 30 Days
    val windowTabs = row().apply {
        background = card(field, 14, outlined = true)
        setPadding(px(4), px(4), px(4), px(4))
    }
    content.addView(windowTabs, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(10) })

    // Filter chip strip: Installed Apps vs All Apps
    val filterRow = row()
    val installedChip = text("Installed Apps", 12, ink, bold = true).apply {
        gravity = Gravity.CENTER
        minHeight = px(40)
        minimumHeight = px(40)
        setPadding(px(14), px(6), px(14), px(6))
        isClickable = true
        isFocusable = true
        contentDescription = "Filter to installed user TV apps"
    }
    val allChip = text("All TV Apps", 12, muted, bold = true).apply {
        gravity = Gravity.CENTER
        minHeight = px(40)
        minimumHeight = px(40)
        setPadding(px(14), px(6), px(14), px(6))
        isClickable = true
        isFocusable = true
        contentDescription = "Show all TV apps including system apps"
    }
    filterRow.addView(installedChip, LinearLayout.LayoutParams(BridgeActivity.WRAP, BridgeActivity.WRAP).apply { marginEnd = px(8) })
    filterRow.addView(allChip, LinearLayout.LayoutParams(BridgeActivity.WRAP, BridgeActivity.WRAP))
    content.addView(filterRow, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(12) })

    val dashboardBody = column()
    content.addView(dashboardBody, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP))

    fun styleWindowTabs() {
        for (i in 0 until windowTabs.childCount) {
            val tab = windowTabs.getChildAt(i) as TextView
            val active = UsageWindow.entries[i] == selectedWindow
            tab.setTextColor(if (active) Color.WHITE else muted)
            tab.typeface = Typeface.create("sans-serif-medium", if (active) Typeface.BOLD else Typeface.NORMAL)
            tab.background = if (active) {
                card(accentPill, 10, outlined = false).apply {
                    if (dark) setStroke(px(1), accent)
                }
            } else null
            tab.isSelected = active
        }
    }

    fun styleFilterChips(userCount: Int, allCount: Int) {
        installedChip.text = if (userCount > 0) "Installed Apps ($userCount)" else "Installed Apps"
        allChip.text = if (allCount > 0) "All TV Apps ($allCount)" else "All TV Apps"

        fun applyChipStyle(view: TextView, active: Boolean) {
            view.setTextColor(if (active) accent else muted)
            view.background = interactiveBackground(
                card(if (active) tint else field, 12, outlined = false).apply {
                    setStroke(px(1), if (active) accent else edge)
                },
                radius = 12
            )
        }
        applyChipStyle(installedChip, userAppsOnly)
        applyChipStyle(allChip, !userAppsOnly)
    }

    lateinit var renderDashboard: () -> Unit

    fun loadUsage(window: UsageWindow) {
        val activeTv = connection ?: return
        selectedWindow = window
        selectedPkg = null
        styleWindowTabs()
        dashboardBody.removeAllViews()
        dashboardBody.addView(text("Reading ${window.label.lowercase(Locale.US)} TV app usage statistics…", 14, muted).apply {
            background = card(field, corner, outlined = true)
            setPadding(px(16), px(16), px(16), px(16))
        })

        tvTask({
            val pkgs = runCatching { installed() }.getOrDefault(emptyList())
            val userSet = pkgs.filter { !it.system }.mapTo(HashSet()) { it.id }
            val allSet = pkgs.mapTo(HashSet()) { it.id }
            val snapshot = readAppUsageStats(window, userSet, allSet)
            snapshot to pkgs.associateBy(InstalledPackage::id)
        }) { (snapshot, pkgMap) ->
            if (content !== owner || connection !== activeTv) return@tvTask
            latestSnapshot = snapshot
            installedById = pkgMap
            // If user-only filter has 0 entries but system/preinstalled TV apps exist (e.g. YouTube/Netflix preinstalled), auto-switch cleanly
            if (userAppsOnly && snapshot.entries.none { it.isUserApp } && snapshot.entries.isNotEmpty()) {
                userAppsOnly = false
            }
            renderDashboard()
        }
    }

    renderDashboard = {
        dashboardBody.removeAllViews()
        val snap = latestSnapshot
        val allEntries = snap?.entries.orEmpty()
        val userEntries = allEntries.filter { it.isUserApp }
        styleFilterChips(userEntries.size, allEntries.size)

        val visible = if (userAppsOnly) userEntries else allEntries
        if (snap != null) {
            latestShareReport = buildUsageShareReport(tvTitle() ?: tv.model, snap, visible)
        }

        if (snap == null || visible.isEmpty()) {
            val emptyCard = outlinedCard(field, radius = 20, stroke = 1)
            val emptyTitle = if (userAppsOnly && allEntries.isNotEmpty()) {
                "No user-installed app usage in ${selectedWindow.label}"
            } else {
                "No TV usage data recorded yet"
            }
            val emptyDetail = if (userAppsOnly && allEntries.isNotEmpty()) {
                "Your TV recorded ${allEntries.size} preinstalled/system TV app(s) (such as YouTube or TV Launcher). Switch to \"All TV Apps\" to view them."
            } else {
                "Some Android TV firmwares only retain recent usage buckets or reset stats on reboot. Try switching to 7 Days or 30 Days."
            }
            emptyCard.addView(text(emptyTitle, 16, ink, bold = true))
            emptyCard.addView(text(emptyDetail, 13, muted).apply {
                setPadding(0, px(6), 0, px(14))
                setLineSpacing(px(3).toFloat(), 1f)
            })
            val btnRow = row()
            if (userAppsOnly && allEntries.isNotEmpty()) {
                btnRow.addView(button("Show All TV Apps", emphasis = true) {
                    userAppsOnly = false
                    selectedPkg = null
                    renderDashboard()
                }, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f))
            } else {
                val nextWin = if (selectedWindow == UsageWindow.MONTHLY) UsageWindow.WEEKLY else UsageWindow.MONTHLY
                btnRow.addView(button("Try ${nextWin.label}", emphasis = true) {
                    loadUsage(nextWin)
                }, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f))
            }
            btnRow.addView(button("Refresh") {
                loadUsage(selectedWindow)
            }, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f).apply { marginStart = px(10) })
            emptyCard.addView(btnRow)
            dashboardBody.addView(emptyCard)
        } else {
            val palette = usagePalette()
            val sortedForMode = when (selectedMode) {
                UsageChartMode.LAUNCHES -> visible.sortedWith(compareByDescending<AppUsageEntry> { it.launchCount }.thenByDescending { it.totalTimeMs })
                else -> visible.sortedWith(compareByDescending<AppUsageEntry> { it.totalTimeMs }.thenByDescending { it.launchCount })
            }
            val colorByPkg = LinkedHashMap<String, Int>()
            sortedForMode.forEachIndexed { idx, entry ->
                colorByPkg[entry.packageName] = if (idx < palette.size) palette[idx] else dim
            }
            if (selectedPkg != null && visible.none { it.packageName == selectedPkg }) {
                selectedPkg = null
            }

            // Optional fallback notice
            if (!snap.fallbackNote.isNullOrBlank()) {
                dashboardBody.addView(text(snap.fallbackNote, 12, accent).apply {
                    background = card(tint, 12, outlined = false).apply { setStroke(px(1), if (dark) accentBright else edge) }
                    setPadding(px(12), px(9), px(12), px(9))
                }, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(12) })
            }

            // 1. KPI Summary Strip (3 cards matching Dashboard live metrics)
            val totalTimeMs = visible.sumOf { it.totalTimeMs }
            val totalLaunches = visible.sumOf { it.launchCount }
            val topApp = visible.maxByOrNull { it.totalTimeMs }
            val kpiRow = row()
            fun addKpi(label: String, dotColor: Int, valueText: String, subText: String, isLast: Boolean = false) {
                val box = outlinedCard(field, radius = 16, stroke = 1).apply {
                    setPadding(px(12), px(11), px(10), px(11))
                }
                val head = row()
                head.addView(View(this).apply { background = rounded(dotColor, 8) },
                    LinearLayout.LayoutParams(px(7), px(7)).apply { marginEnd = px(6) })
                head.addView(text(label, 11, muted, true).apply {
                    isSingleLine = true
                    ellipsize = TextUtils.TruncateAt.END
                })
                box.addView(head)
                box.addView(text(valueText, 18, ink, bold = true).apply {
                    setPadding(0, px(6), 0, 0)
                    isSingleLine = true
                    ellipsize = TextUtils.TruncateAt.END
                })
                box.addView(text(subText, 11, dim).apply {
                    setPadding(0, px(3), 0, 0)
                    isSingleLine = true
                    ellipsize = TextUtils.TruncateAt.END
                })
                kpiRow.addView(box, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f).apply {
                    if (!isLast) marginEnd = px(8)
                })
            }
            addKpi("Screen Time", accentBright, formatUsageDuration(totalTimeMs), "${visible.size} active apps")
            addKpi("Launches", purple, "$totalLaunches×", if (visible.isNotEmpty()) "${totalLaunches / visible.size.coerceAtLeast(1)} avg/app" else "—")
            addKpi(
                "Top App",
                green,
                topApp?.let { displayName(it.packageName) } ?: "—",
                topApp?.let { formatUsageShare(it.totalTimeMs, totalTimeMs) + " share" } ?: "—",
                isLast = true
            )
            dashboardBody.addView(kpiRow, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(14) })

            // 2. Interactive Visualization Card (Donut + Ranked Bar / Scatter)
            val chartCard = outlinedCard(field, radius = 20, stroke = 1)
            val chartHeader = row()
            chartHeader.addView(text("USAGE VISUALIZATION", 11, dim, bold = true).apply {
                letterSpacing = 0.08f
            }, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f))
            if (snap.timeRangeLabel.isNotBlank()) {
                chartHeader.addView(text(snap.timeRangeLabel, 10, dim).apply {
                    typeface = monoTypeface
                    maxWidth = px(180)
                    isSingleLine = true
                    ellipsize = TextUtils.TruncateAt.END
                })
            }
            chartCard.addView(chartHeader, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(10) })

            // Chart Mode Switcher: Time Spent | Launches | Scatter
            val modeTabs = row().apply {
                background = card(surfaceElevated, 12, outlined = true)
                setPadding(px(3), px(3), px(3), px(3))
            }
            for (mode in UsageChartMode.entries) {
                val active = mode == selectedMode
                val tab = text(mode.label, 12, if (active) Color.WHITE else muted, bold = active).apply {
                    gravity = Gravity.CENTER
                    background = if (active) card(accentPill, 9, outlined = false) else null
                    isClickable = true
                    isFocusable = true
                    contentDescription = "Show ${mode.label} chart"
                    setOnClickListener {
                        if (selectedMode != mode) {
                            selectedMode = mode
                            renderDashboard()
                        }
                    }
                }
                modeTabs.addView(tab, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f))
            }
            chartCard.addView(modeTabs, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(12) })

            // Build Donut & Ranked Bar datasets
            val topSix = sortedForMode.take(6)
            val remainder = sortedForMode.drop(6)
            val otherColor = if (dark) 0xFF64748B.toInt() else 0xFF94A3B8.toInt()

            val donutData = buildList {
                topSix.forEach { item ->
                    val metricVal = if (selectedMode == UsageChartMode.LAUNCHES) item.launchCount.toLong() else item.totalTimeMs
                    if (metricVal > 0L) {
                        add(
                            UsageChartDatum(
                                key = item.packageName,
                                label = displayName(item.packageName),
                                value = metricVal,
                                formattedValue = if (selectedMode == UsageChartMode.LAUNCHES) "${item.launchCount}×" else formatUsageDuration(item.totalTimeMs),
                                color = colorByPkg[item.packageName] ?: accent,
                                entry = item
                            )
                        )
                    }
                }
                val otherVal = remainder.sumOf {
                    if (selectedMode == UsageChartMode.LAUNCHES) it.launchCount.toLong() else it.totalTimeMs
                }
                if (otherVal > 0L) {
                    add(
                        UsageChartDatum(
                            key = "__other__",
                            label = "Other (${remainder.size})",
                            value = otherVal,
                            formattedValue = if (selectedMode == UsageChartMode.LAUNCHES) "${otherVal}×" else formatUsageDuration(otherVal),
                            color = otherColor,
                            entry = null
                        )
                    )
                }
            }

            val barData = sortedForMode.take(8).mapNotNull { item ->
                val metricVal = if (selectedMode == UsageChartMode.LAUNCHES) item.launchCount.toLong() else item.totalTimeMs
                if (metricVal <= 0L) return@mapNotNull null
                UsageChartDatum(
                    key = item.packageName,
                    label = displayName(item.packageName),
                    value = metricVal,
                    formattedValue = if (selectedMode == UsageChartMode.LAUNCHES) "${item.launchCount}×" else formatUsageDuration(item.totalTimeMs),
                    color = colorByPkg[item.packageName] ?: accent,
                    entry = item
                )
            }

            val inspectorHost = column()
            val donutView = UsageDonutChartView(this)
            val barView = UsageRankedBarChartView(this)
            val scatterView = UsageScatterChartView(this)
            val legendRow = row()

            lateinit var syncSelection: (String?) -> Unit

            fun renderInspector() {
                inspectorHost.removeAllViews()
                val chosen = visible.firstOrNull { it.packageName == selectedPkg }
                if (chosen == null) {
                    inspectorHost.addView(text("Tap any chart slice, bar, or bubble to inspect app details.", 11, dim).apply {
                        gravity = Gravity.CENTER
                        setPadding(0, px(6), 0, px(2))
                    }, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP))
                    return
                }
                val appColor = colorByPkg[chosen.packageName] ?: accent
                val box = row().apply {
                    background = card(surfaceElevated, 14, outlined = false).apply {
                        setStroke(px(1), appColor)
                    }
                    setPadding(px(12), px(10), px(10), px(10))
                }
                box.addView(appBadge(chosen.packageName), LinearLayout.LayoutParams(px(36), px(36)).apply { marginEnd = px(10) })
                val detailsCol = column().apply {
                    addView(text(displayName(chosen.packageName), 14, ink, bold = true).apply {
                        isSingleLine = true
                        ellipsize = TextUtils.TruncateAt.END
                    })
                    val timeShare = formatUsageShare(chosen.totalTimeMs, totalTimeMs)
                    val line1 = "${formatUsageDuration(chosen.totalTimeMs)} ($timeShare) · ${chosen.launchCount} launches · avg ${formatUsageDuration(chosen.avgSessionMs)}"
                    addView(text(line1, 11, muted).apply {
                        setPadding(0, px(2), 0, 0)
                        setLineSpacing(px(2).toFloat(), 1f)
                    })
                    if (chosen.lastUsedLabel.isNotBlank()) {
                        addView(text("Last used: ${chosen.lastUsedLabel}", 10, dim).apply {
                            typeface = monoTypeface
                            setPadding(0, px(2), 0, 0)
                        })
                    }
                }
                box.addView(detailsCol, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f).apply { marginEnd = px(8) })
                val openBtn = text("Open", 12, onAccent, bold = true).apply {
                    background = interactiveBackground(card(accentStrong, 10, outlined = false), focusFill = accentStrong, radius = 10)
                    minHeight = px(40)
                    minimumHeight = px(40)
                    gravity = Gravity.CENTER
                    setPadding(px(12), 0, px(12), 0)
                    isClickable = true
                    isFocusable = true
                    contentDescription = "Launch ${displayName(chosen.packageName)} on TV"
                    setOnClickListener {
                        tvTask({ openApp(chosen.packageName) }) {
                            report("Opened ${displayName(chosen.packageName)} on TV.", NoticeTone.SUCCESS)
                        }
                    }
                }
                box.addView(openBtn, LinearLayout.LayoutParams(BridgeActivity.WRAP, BridgeActivity.WRAP))
                inspectorHost.addView(box, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { topMargin = px(10) })
            }

            fun renderLegend() {
                legendRow.removeAllViews()
                val totalForMetric = if (selectedMode == UsageChartMode.LAUNCHES) totalLaunches.toLong() else totalTimeMs
                donutData.forEachIndexed { idx, slice ->
                    val isSel = selectedPkg != null && selectedPkg == slice.key
                    val chip = row().apply {
                        background = interactiveBackground(
                            card(if (isSel) tint else surfaceElevated, 10, outlined = false).apply {
                                setStroke(px(1), if (isSel) slice.color else edge)
                            },
                            radius = 10
                        )
                        setPadding(px(9), px(6), px(10), px(6))
                        isClickable = true
                        isFocusable = true
                        addView(View(this@appUsagePage).apply { background = rounded(slice.color, 5) },
                            LinearLayout.LayoutParams(px(8), px(8)).apply { marginEnd = px(6) })
                        val pct = formatUsageShare(slice.value, totalForMetric)
                        addView(text("${slice.label} · $pct", 11, if (isSel) ink else muted, bold = isSel).apply {
                            isSingleLine = true
                            maxLines = 1
                            ellipsize = android.text.TextUtils.TruncateAt.END
                        })
                        setOnClickListener {
                            val next = if (selectedPkg == slice.key) null else slice.key
                            syncSelection(next)
                        }
                    }
                    legendRow.addView(chip, LinearLayout.LayoutParams(BridgeActivity.WRAP, BridgeActivity.WRAP).apply {
                        if (idx > 0) marginStart = px(6)
                    })
                }
            }

            val totalMetricValue = if (selectedMode == UsageChartMode.LAUNCHES) totalLaunches.toLong() else totalTimeMs
            val centerTitle = if (selectedMode == UsageChartMode.LAUNCHES) "Total Launches" else "Screen Time"
            val centerVal = if (selectedMode == UsageChartMode.LAUNCHES) "$totalLaunches×" else formatUsageDuration(totalTimeMs)
            val barTickFormat: (Double) -> String = if (selectedMode == UsageChartMode.LAUNCHES) {
                { v -> "${v.toInt()}×" }
            } else {
                { v ->
                    val mins = v / 60_000.0
                    when {
                        v <= 0.0 -> "0"
                        mins >= 60.0 -> String.format(Locale.US, "%.1fh", mins / 60.0)
                        mins >= 1.0 -> "${ceil(mins).toInt()}m"
                        else -> "${(v / 1000.0).toInt()}s"
                    }
                }
            }

            syncSelection = { nextKey ->
                selectedPkg = if (nextKey == "__other__") null else nextKey
                donutView.setData(donutData, selectedPkg, centerTitle, centerVal, totalMetricValue)
                barView.setData(barData, selectedPkg, barTickFormat)
                scatterView.setData(visible, colorByPkg, selectedPkg)
                renderLegend()
                renderInspector()
            }

            donutView.onSliceSelected = { syncSelection(it) }
            barView.onBarSelected = { syncSelection(it) }
            scatterView.onPointSelected = { syncSelection(it) }

            if (selectedMode == UsageChartMode.ENGAGEMENT) {
                chartCard.addView(text("X: Launch frequency  ·  Y: Screen time  ·  Bubble size: Avg session", 11, muted).apply {
                    setPadding(0, 0, 0, px(6))
                })
                chartCard.addView(scatterView, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP))
            } else {
                chartCard.addView(donutView, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP))
                chartCard.addView(HorizontalScrollView(this).apply {
                    isHorizontalScrollBarEnabled = false
                    addView(legendRow)
                }, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
                    topMargin = px(8)
                    bottomMargin = px(12)
                })
                chartCard.addView(rule(), LinearLayout.LayoutParams(BridgeActivity.MATCH, px(1)).apply { bottomMargin = px(10) })
                val barHeading = if (selectedMode == UsageChartMode.LAUNCHES) "TOP APPS BY LAUNCH FREQUENCY" else "TOP APPS BY TIME SPENT"
                chartCard.addView(text(barHeading, 10, dim, bold = true).apply {
                    letterSpacing = 0.08f
                    setPadding(0, 0, 0, px(4))
                })
                chartCard.addView(barView, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP))
            }

            chartCard.addView(inspectorHost, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP))
            syncSelection(selectedPkg)
            dashboardBody.addView(chartCard, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(14) })

            // 3. Detailed Ranked App Breakdown List
            dashboardBody.addView(sectionLabel("Installed app breakdown (${visible.size})", "All Apps") { show(Panel.APPS) },
                LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(6) })

            val listCard = outlinedCard(field, radius = 18, stroke = 1).apply {
                setPadding(px(14), px(6), px(14), px(6))
            }
            val maxTime = sortedForMode.maxOfOrNull { it.totalTimeMs }?.coerceAtLeast(1L) ?: 1L
            sortedForMode.take(25).forEachIndexed { idx, entry ->
                val appColor = colorByPkg[entry.packageName] ?: accent
                val pkgObj = installedById[entry.packageName]
                val itemBox = column().apply {
                    background = RippleDrawable(ColorStateList.valueOf(ripple), null, card(radius = 12))
                    setPadding(0, px(10), 0, px(10))
                    isClickable = true
                    isFocusable = true
                    contentDescription = "${displayName(entry.packageName)}, ${formatUsageDuration(entry.totalTimeMs)}, ${entry.launchCount} launches"

                    val top = row()
                    top.addView(appBadge(entry.packageName), LinearLayout.LayoutParams(px(36), px(36)).apply { marginEnd = px(10) })
                    val info = column().apply {
                        addView(text(displayName(entry.packageName), 14, ink, bold = true).apply {
                            isSingleLine = true
                            ellipsize = TextUtils.TruncateAt.END
                        })
                        val typeTag = if (entry.isUserApp) "User app" else "System TV"
                        addView(text("${entry.launchCount} launches · avg ${formatUsageDuration(entry.avgSessionMs)} · $typeTag", 11, muted).apply {
                            setPadding(0, px(2), 0, 0)
                            isSingleLine = true
                            ellipsize = TextUtils.TruncateAt.END
                        })
                    }
                    top.addView(info, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f).apply { marginEnd = px(8) })
                    val rightCol = column().apply {
                        gravity = Gravity.END
                        addView(text(formatUsageDuration(entry.totalTimeMs), 13, ink, bold = true).apply {
                            typeface = monoTypeface
                        })
                        addView(text(formatUsageShare(entry.totalTimeMs, totalTimeMs), 10, appColor, bold = true).apply {
                            typeface = monoTypeface
                            setPadding(0, px(2), 0, 0)
                        })
                    }
                    top.addView(rightCol)
                    addView(top)

                    val pct = (entry.totalTimeMs.toFloat() / maxTime.toFloat()).coerceIn(0.03f, 1f)
                    val track = FrameLayout(this@appUsagePage).apply {
                        background = rounded(edge, 3)
                        val fill = View(this@appUsagePage).apply { background = rounded(appColor, 3) }
                        addView(fill, FrameLayout.LayoutParams(0, px(5)))
                        post {
                            val w = (width * pct).toInt().coerceAtLeast(px(10))
                            fill.layoutParams = FrameLayout.LayoutParams(w, px(5))
                        }
                    }
                    addView(track, LinearLayout.LayoutParams(BridgeActivity.MATCH, px(5)).apply { topMargin = px(8) })

                    setOnClickListener {
                        if (pkgObj != null) {
                            packageOptions(pkgObj)
                        } else {
                            syncSelection(entry.packageName)
                        }
                    }
                }
                listCard.addView(itemBox, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP))
                if (idx < sortedForMode.take(25).lastIndex) {
                    listCard.addView(rule())
                }
            }
            dashboardBody.addView(listCard, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP))
        }
    }

    for (win in UsageWindow.entries) {
        windowTabs.addView(textButton(win.label) {
            if (selectedWindow != win) loadUsage(win)
        }.apply {
            textSize = 13f
            minHeight = 0
            minimumHeight = 0
            setPadding(px(2), 0, px(2), 0)
        }, LinearLayout.LayoutParams(0, BridgeActivity.MATCH, 1f))
    }

    installedChip.setOnClickListener {
        if (!userAppsOnly) {
            userAppsOnly = true
            selectedPkg = null
            renderDashboard()
        }
    }
    allChip.setOnClickListener {
        if (userAppsOnly) {
            userAppsOnly = false
            selectedPkg = null
            renderDashboard()
        }
    }

    enablePullToRefresh { loadUsage(selectedWindow) }
    styleWindowTabs()
    styleFilterChips(0, 0)
    loadUsage(UsageWindow.DAILY)
}
