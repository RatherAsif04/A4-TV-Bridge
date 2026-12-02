package dev.a4tvbridge.independent

import android.content.Intent
import android.graphics.Color
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.view.Gravity
import android.view.View
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView

internal enum class LogcatLevel(val label: String, val filterSpec: String, val rank: Int) {
    ALL("All", "*:V", 0),
    INFO("Info+", "*:I", 1),
    WARN("Warn+", "*:W", 2),
    ERROR("Errors", "*:E", 3)
}

internal data class LogcatEntry(
    val timestamp: String,
    val level: Char,
    val tag: String,
    val pid: String,
    val message: String,
    val raw: String
) {
    val rank: Int
        get() = when (level) {
            'E', 'F', 'A' -> 3
            'W' -> 2
            'I' -> 1
            else -> 0
        }
}

private val LOGCAT_TIME_REGEX = Regex(
    """^(\d{2}-\d{2}\s+\d{2}:\d{2}:\d{2}\.\d{3})\s+([VDIWEFA])/([^(]+?)\(\s*(\d+)\):\s?(.*)$"""
)

private val LOGCAT_THREADTIME_REGEX = Regex(
    """^(\d{2}-\d{2}\s+\d{2}:\d{2}:\d{2}\.\d{3})\s+(\d+)\s+\d+\s+([VDIWEFA])\s+([^:]+?)\s*:\s?(.*)$"""
)

internal fun parseLogcatOutput(raw: String): List<LogcatEntry> {
    val entries = mutableListOf<LogcatEntry>()
    for (line in raw.lineSequence()) {
        val trimmed = line.trimEnd()
        if (trimmed.isBlank() || trimmed.startsWith("--------- beginning of")) continue
        val timeMatch = LOGCAT_TIME_REGEX.matchEntire(trimmed)
        if (timeMatch != null) {
            entries += LogcatEntry(
                timestamp = timeMatch.groupValues[1],
                level = timeMatch.groupValues[2].first(),
                tag = timeMatch.groupValues[3].trim(),
                pid = timeMatch.groupValues[4],
                message = timeMatch.groupValues[5],
                raw = trimmed
            )
            continue
        }
        val threadMatch = LOGCAT_THREADTIME_REGEX.matchEntire(trimmed)
        if (threadMatch != null) {
            entries += LogcatEntry(
                timestamp = threadMatch.groupValues[1],
                level = threadMatch.groupValues[3].first(),
                tag = threadMatch.groupValues[4].trim(),
                pid = threadMatch.groupValues[2],
                message = threadMatch.groupValues[5],
                raw = trimmed
            )
            continue
        }
        entries += LogcatEntry(
            timestamp = "",
            level = 'I',
            tag = "raw",
            pid = "",
            message = trimmed,
            raw = trimmed
        )
    }
    return entries
}

internal fun filterLogcatEntries(
    entries: List<LogcatEntry>,
    minLevel: LogcatLevel,
    query: String
): List<LogcatEntry> {
    val q = query.trim().lowercase()
    return entries.filter { entry ->
        entry.rank >= minLevel.rank && (
            q.isEmpty() ||
                entry.tag.lowercase().contains(q) ||
                entry.message.lowercase().contains(q) ||
                entry.pid == q
            )
    }
}

internal fun BridgeActivity.logcatPage() {
    val owner = content
    pageHeader(
        "Logcat Inspector",
        "Inspect live TV warnings, crashes & app logs filtered by severity or package name"
    )

    var selectedLevel = LogcatLevel.WARN
    var filterQuery = ""
    var allEntries: List<LogcatEntry> = emptyList()

    // Severity Level Chips
    val levelStrip = column()
    val levelButtons = mutableListOf<Pair<LogcatLevel, TextView>>()
    val summaryText = text("Loading TV logcat…", 12, muted).apply {
        typeface = monoTypeface
        setPadding(0, px(2), 0, px(8))
    }
    val logView = text("", 11, ink).apply {
        typeface = monoTypeface
        background = card(surfaceSubtle, corner, outlined = true)
        setLineSpacing(px(3).toFloat(), 1f)
        setTextIsSelectable(true)
        setPadding(px(12), px(12), px(12), px(12))
    }

    fun renderLogs() {
        val visible = filterLogcatEntries(allEntries, selectedLevel, filterQuery)
        val errCount = visible.count { it.rank >= 3 }
        val warnCount = visible.count { it.rank == 2 }
        summaryText.text = "Showing ${visible.size} line(s) · $errCount errors · $warnCount warnings"
        if (visible.isEmpty()) {
            logView.text = if (allEntries.isEmpty()) {
                "No logcat entries captured yet. Tap Refresh to pull logs from your TV."
            } else {
                "No entries match level ${selectedLevel.label} and filter \"$filterQuery\"."
            }
            return
        }
        val builder = SpannableStringBuilder()
        val displaySlice = visible.takeLast(160)
        displaySlice.forEachIndexed { idx, entry ->
            val start = builder.length
            val lineText = if (entry.timestamp.isNotEmpty()) {
                "${entry.timestamp.substringAfter(' ')} ${entry.level}/${entry.tag}: ${entry.message}"
            } else {
                entry.raw
            }
            builder.append(lineText)
            val color = when (entry.level) {
                'E', 'F', 'A' -> dangerInk
                'W' -> orange
                'I' -> accent
                else -> muted
            }
            builder.setSpan(ForegroundColorSpan(color), start, builder.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            if (idx < displaySlice.lastIndex) builder.append("\n")
        }
        logView.text = builder
    }

    fun styleLevelChips() {
        levelButtons.forEach { (lvl, chip) ->
            val active = lvl == selectedLevel
            chip.setTextColor(if (active) Color.WHITE else ink)
            chip.background = interactiveBackground(
                if (active) card(accentStrong, 12, outlined = false).apply { if (dark) setStroke(px(1), accent) }
                else card(field, 12, outlined = true),
                focusFill = if (active) accentStrong else tint,
                radius = 12
            )
        }
    }

    fun fetchLogs() {
        summaryText.text = "Pulling ${selectedLevel.label} logs from TV…"
        tvTask({ readLogcat(selectedLevel, maxLines = 300) }) { raw ->
            if (content !== owner) return@tvTask
            allEntries = parseLogcatOutput(raw)
            renderLogs()
        }
    }

    val levelChips = LogcatLevel.entries.map { lvl ->
        val chip = text(lvl.label, 12, ink, bold = true).apply {
            gravity = Gravity.CENTER
            minHeight = px(48)
            minimumHeight = px(48)
            setPadding(px(8), px(8), px(8), px(8))
            isClickable = true
            isFocusable = true
            contentDescription = "Filter logcat by ${lvl.label}"
            setOnClickListener {
                selectedLevel = lvl
                styleLevelChips()
                fetchLogs()
            }
        }
        levelButtons += lvl to chip
        chip
    }
    adaptiveGrid(levelStrip, levelChips, compactCols = 2, wideCols = 4, gapDp = 6, rowGapDp = 6, compactThresholdDp = 340)
    styleLevelChips()
    content.addView(levelStrip, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(10) })

    // Search / Package Filter input
    val searchField = input("Filter by package, tag, or error text…").apply {
        setSingleLine()
        typeface = monoTypeface
        textSize = 13f
        background = inputBackground(field, 14)
        setPadding(px(14), px(11), px(14), px(11))
        contentDescription = "Filter logcat entries"
        addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                filterQuery = s.toString()
                renderLogs()
            }
            override fun afterTextChanged(s: android.text.Editable?) = Unit
        })
    }
    content.addView(searchField, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(8) })

    // Quick Filter Chips
    val quickFilters = listOf("Crashes" to "AndroidRuntime", "Fatal" to "FATAL", "Activity" to "ActivityManager", "Package" to "PackageManager", "Clear Filter" to "")
    val quickStrip = row()
    quickFilters.forEachIndexed { idx, (lbl, token) ->
        val chip = text(lbl, 11, accent, bold = true).apply {
            background = interactiveBackground(card(tint, 12, outlined = true), radius = 12)
            minHeight = px(44)
            minimumHeight = px(44)
            gravity = Gravity.CENTER
            setPadding(px(12), px(8), px(12), px(8))
            isClickable = true
            isFocusable = true
            contentDescription = "Quick filter $lbl"
            setOnClickListener {
                filterQuery = token
                searchField.setText(token)
                searchField.setSelection(token.length)
                renderLogs()
            }
        }
        quickStrip.addView(chip, LinearLayout.LayoutParams(BridgeActivity.WRAP, BridgeActivity.WRAP).apply {
            if (idx > 0) marginStart = px(6)
        })
    }
    content.addView(HorizontalScrollView(this).apply {
        isHorizontalScrollBarEnabled = false
        addView(quickStrip)
    }, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(10) })

    // Action Row: Refresh | Clear TV Log | Share
    val actionRow = column()
    val refreshLogBtn = button("Refresh", emphasis = true) { fetchLogs() }.apply { textSize = 13f }
    val clearLogBtn = button("Clear TV") {
        tvTask({ clearLogcat() }) {
            allEntries = emptyList()
            renderLogs()
            report("TV logcat buffer cleared.", NoticeTone.SUCCESS)
        }
    }.apply { textSize = 13f }
    val shareLogBtn = button("Share") {
        val visible = filterLogcatEntries(allEntries, selectedLevel, filterQuery)
        val payload = visible.joinToString("\n") { it.raw }
        if (payload.isBlank()) {
            report("No log entries to share.", NoticeTone.INFO)
            return@button
        }
        val shareIntent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, "A4 TV Bridge Logcat (${tvTitle() ?: "TV"})")
            putExtra(Intent.EXTRA_TEXT, payload.take(64_000))
        }
        runCatching { startActivity(Intent.createChooser(shareIntent, "Share TV Logcat")) }
            .onFailure { report("Could not open share sheet.", NoticeTone.ERROR) }
    }.apply { textSize = 13f }
    adaptiveGrid(actionRow, listOf(refreshLogBtn, clearLogBtn, shareLogBtn), compactCols = 1, wideCols = 3, gapDp = 8, rowGapDp = 8, compactThresholdDp = 340)
    content.addView(actionRow, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(10) })

    content.addView(summaryText, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP))
    content.addView(logView, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP))

    enablePullToRefresh { fetchLogs() }
    fetchLogs()
}
