package dev.a4tvbridge.independent

import android.graphics.Color
import android.graphics.drawable.ClipDrawable
import android.graphics.drawable.LayerDrawable
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.ProgressBar
import java.util.Locale

internal data class TvPerformanceState(
    val backgroundProcessLimit: Int = -1,
    val fontScale: Float = 1.0f,
    val physicalDpi: Int? = null,
    val overrideDpi: Int? = null,
    val matchContentFrameRate: Int = 1,
    val animationScales: List<String> = listOf("1.0", "1.0", "1.0"),
    val ramTotalBytes: Long? = null,
    val ramAvailableBytes: Long? = null
) {
    val effectiveDpi: Int? get() = overrideDpi ?: physicalDpi
    val ramUsedPercent: Int?
        get() {
            val total = ramTotalBytes ?: return null
            val avail = ramAvailableBytes ?: return null
            if (total <= 0L) return null
            return (((total - avail).coerceAtLeast(0L) * 100L) / total).toInt().coerceIn(0, 100)
        }
}

internal data class RamTrimResult(
    val freedBytes: Long,
    val availableAfterBytes: Long,
    val totalRamBytes: Long
)

internal fun parsePerformanceTweaksState(raw: String): TvPerformanceState {
    val sections = mutableMapOf<String, MutableList<String>>()
    var current = ""
    for (line in raw.lineSequence()) {
        val t = line.trim()
        if (t.startsWith("__") && !t.contains(' ')) {
            current = t
        } else if (current.isNotEmpty() && t.isNotEmpty()) {
            sections.getOrPut(current) { mutableListOf() }.add(t)
        }
    }
    fun single(key: String): String? =
        sections[key]?.firstOrNull()?.takeUnless { it.equals("null", ignoreCase = true) || it.isBlank() }

    val bgLimit = single("__bg_limit")?.toIntOrNull()?.coerceIn(-1, 4) ?: -1
    val fontScale = single("__font_scale")?.toFloatOrNull()?.coerceIn(0.75f, 1.5f) ?: 1.0f

    var physDpi: Int? = null
    var overDpi: Int? = null
    for (line in sections["__density"].orEmpty()) {
        when {
            line.startsWith("Physical density:", ignoreCase = true) ->
                physDpi = line.substringAfter(':').trim().toIntOrNull()
            line.startsWith("Override density:", ignoreCase = true) ->
                overDpi = line.substringAfter(':').trim().toIntOrNull()
        }
    }

    val frameRate = single("__frame_rate")?.toIntOrNull()?.coerceIn(0, 2) ?: 1
    val anims = sections["__anims"].orEmpty()
        .map { it.takeUnless { s -> s.equals("null", true) || s.isBlank() } ?: "1.0" }
        .let { list ->
            if (list.size >= 3) list.take(3)
            else list + List((3 - list.size).coerceAtLeast(0)) { "1.0" }
        }

    var memTotalBytes: Long? = null
    var memAvailBytes: Long? = null
    for (line in sections["__mem"].orEmpty()) {
        val kb = Regex("""(\d+)""").find(line)?.groupValues?.get(1)?.toLongOrNull() ?: continue
        when {
            line.startsWith("MemTotal:") -> memTotalBytes = kb * 1024L
            line.startsWith("MemAvailable:") -> memAvailBytes = kb * 1024L
        }
    }

    return TvPerformanceState(
        backgroundProcessLimit = bgLimit,
        fontScale = fontScale,
        physicalDpi = physDpi,
        overrideDpi = overDpi,
        matchContentFrameRate = frameRate,
        animationScales = anims,
        ramTotalBytes = memTotalBytes,
        ramAvailableBytes = memAvailBytes
    )
}

internal fun BridgeActivity.performanceTweaksPage() {
    val tv = connection ?: return
    val owner = content
    pageHeader(
        "Performance & Display Tweaks",
        "Boost low-RAM TVs, trim background caches, tune font scale, DPI & frame-rate matching"
    )

    val host = column()
    content.addView(host, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP))

    fun loadState(bannerMessage: String? = null) {
        host.removeAllViews()
        host.addView(text("Reading TV performance & display tuning…", 13, muted).apply {
            background = card(field, corner)
            setPadding(px(15), px(14), px(15), px(14))
        }, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP))

        tvTask({ readPerformanceTweaksState() }) { state ->
            if (content !== owner) return@tvTask
            host.removeAllViews()

            // 1. Live RAM Headroom & 1-Tap Trim Card
            val ramCard = outlinedCard(field, radius = 20, stroke = 1)
            val ramTop = row()
            ramTop.addView(text("RAM HEADROOM", 11, dim, bold = true).apply { letterSpacing = 0.08f },
                LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f))
            val usedPct = state.ramUsedPercent
            ramTop.addView(text(if (usedPct != null) "$usedPct% used" else "—", 11, purple, bold = true).apply {
                typeface = monoTypeface
                background = card(if (dark) 0xFF1C1436.toInt() else 0xFFF3E8FF.toInt(), 9, outlined = false)
                setPadding(px(9), px(4), px(9), px(4))
            })
            ramCard.addView(ramTop, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(8) })

            val availStr = formatBytes(state.ramAvailableBytes)
            val totalStr = formatBytes(state.ramTotalBytes)
            ramCard.addView(text("$availStr available", 20, ink, bold = true))
            ramCard.addView(text("of $totalStr total TV memory", 12, muted).apply {
                typeface = monoTypeface
                setPadding(0, px(3), 0, 0)
            })

            val bar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
                max = 100
                progress = usedPct ?: 0
                progressDrawable = LayerDrawable(arrayOf(
                    card(edge, 6, outlined = false),
                    ClipDrawable(card(purple, 6, outlined = false), Gravity.START, ClipDrawable.HORIZONTAL)
                )).apply {
                    setId(0, android.R.id.background)
                    setId(1, android.R.id.progress)
                }
            }
            ramCard.addView(bar, LinearLayout.LayoutParams(BridgeActivity.MATCH, px(9)).apply {
                topMargin = px(10)
                bottomMargin = px(12)
            })

            if (!bannerMessage.isNullOrBlank()) {
                ramCard.addView(text(bannerMessage, 12, successInk, bold = true).apply {
                    background = card(greenBg, 10, outlined = false).apply { setStroke(px(1), greenStroke) }
                    setPadding(px(10), px(7), px(10), px(7))
                }, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(10) })
            }

            ramCard.addView(button("Trim Background Apps & Caches", emphasis = true) {
                tvTask({ trimBackgroundAppsAndCaches() }) { result ->
                    val freedText = if (result.freedBytes >= 1024 * 1024) {
                        "Trimmed caches & background apps · Freed ${formatBytes(result.freedBytes)} RAM"
                    } else {
                        "Trimmed background apps & caches · ${formatBytes(result.availableAfterBytes)} RAM available"
                    }
                    report(freedText, NoticeTone.SUCCESS)
                    loadState(freedText)
                }
            }, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP))
            host.addView(ramCard, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(14) })

            fun addPresetSection(
                title: String,
                subtitle: String,
                options: List<Pair<String, Boolean>>,
                onSelect: (Int) -> Unit
            ) {
                val cardBox = outlinedCard(field, radius = 18, stroke = 1)
                cardBox.addView(text(title, 15, ink, bold = true))
                cardBox.addView(text(subtitle, 12, muted).apply {
                    setPadding(0, px(3), 0, px(10))
                })
                val chipGrid = column()
                val chips = options.mapIndexed { idx, (label, active) ->
                    text(label, 12, if (active) Color.WHITE else ink, bold = true).apply {
                        gravity = Gravity.CENTER
                        minHeight = px(48)
                        minimumHeight = px(48)
                        setPadding(px(6), px(8), px(6), px(8))
                        background = interactiveBackground(
                            if (active) card(accentStrong, 12, outlined = false).apply { if (dark) setStroke(px(1), accent) }
                            else card(surfaceElevated, 12, outlined = true),
                            focusFill = if (active) accentStrong else tint,
                            radius = 12
                        )
                        isClickable = true
                        isFocusable = true
                        contentDescription = "$title: $label"
                        setOnClickListener { onSelect(idx) }
                    }
                }
                val compactCols = if (options.size <= 4) 2 else 3
                val wideCols = options.size.coerceIn(1, 5)
                adaptiveGrid(chipGrid, chips, compactCols = compactCols, wideCols = wideCols, gapDp = 6, rowGapDp = 6, compactThresholdDp = 380)
                cardBox.addView(chipGrid, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP))
                host.addView(cardBox, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
                    bottomMargin = px(12)
                })
            }

            // 2. Background Process Limit (Android Developer Options native control)
            val bgCard = outlinedCard(field, radius = 18, stroke = 1)
            bgCard.addView(text("Background Process Limit", 15, ink, bold = true))
            bgCard.addView(text(
                "Android TV's ActivityManager only applies background process caps from Developer Options (ADB shell has no live set-process-limit API). Use Trim RAM above or open Developer Options directly:",
                12,
                muted
            ).apply { setPadding(0, px(3), 0, px(10)) })
            bgCard.addView(button("Open TV Developer Options (Background Process Limit)") {
                tvTask({
                    command("am start --user 0 -a android.settings.APPLICATION_DEVELOPMENT_SETTINGS >/dev/null 2>&1 || am start --user 0 -a android.settings.SETTINGS >/dev/null 2>&1 || true")
                }) {
                    report("Opened TV Developer Options — scroll to 'Background process limit'.", NoticeTone.SUCCESS)
                }
            }, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP))
            host.addView(bgCard, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
                bottomMargin = px(12)
            })

            // 3. UI Animation Speed
            val animFirst = state.animationScales.firstOrNull()?.toFloatOrNull() ?: 1.0f
            val animOptions = listOf("Off (0×)" to "0", "Snappy (0.5×)" to "0.5", "Normal (1×)" to "1.0")
            addPresetSection(
                title = "UI Animation Speed",
                subtitle = "Current: ${String.format(Locale.US, "%.1f×", animFirst)} · Faster transitions make menus feel instant.",
                options = animOptions.map { (lbl, scale) ->
                    val v = scale.toFloat()
                    lbl to (kotlin.math.abs(animFirst - v) < 0.08f)
                }
            ) { idx ->
                val (lbl, scale) = animOptions[idx]
                tvTask({ writeAnimationScales(listOf(scale, scale, scale)) }) {
                    report("TV animations set to $lbl.", NoticeTone.SUCCESS)
                    loadState()
                }
            }

            // 4. Font Scale
            val fontOptions = listOf("0.85×" to 0.85f, "1.0×" to 1.0f, "1.15×" to 1.15f, "1.3×" to 1.3f)
            addPresetSection(
                title = "TV Text & Font Scale",
                subtitle = "Current: ${String.format(Locale.US, "%.2f×", state.fontScale)} · Make menus easier to read from the couch.",
                options = fontOptions.map { (lbl, v) -> lbl to (kotlin.math.abs(state.fontScale - v) < 0.04f) }
            ) { idx ->
                val (lbl, v) = fontOptions[idx]
                tvTask({ setFontScale(v) }) {
                    report("TV font scale set to $lbl.", NoticeTone.SUCCESS)
                    loadState()
                }
            }

            // 5. Display Density (DPI)
            val dpiOptions = listOf("240" to 240, "280" to 280, "320" to 320, "360" to 360, "Reset" to null)
            val dpiDesc = buildString {
                append("Active: ${state.effectiveDpi?.let { "$it dpi" } ?: "Unknown"}")
                if (state.physicalDpi != null && state.overrideDpi != null) {
                    append(" (default ${state.physicalDpi} dpi)")
                }
                append(" · Lower DPI fits more content on screen.")
            }
            addPresetSection(
                title = "Display Density (DPI)",
                subtitle = dpiDesc,
                options = dpiOptions.map { (lbl, value) ->
                    val isSelected = if (value == null) state.overrideDpi == null else state.effectiveDpi == value
                    lbl to isSelected
                }
            ) { idx ->
                val (lbl, value) = dpiOptions[idx]
                if (value == null) {
                    tvTask({ setDisplayDensity(null) }) {
                        report("Display density reset to TV default.", NoticeTone.SUCCESS)
                        loadState()
                    }
                } else {
                    confirm("Change TV DPI to $lbl?", "You can tap Reset at any time to restore the TV's physical DPI.") {
                        tvTask({ setDisplayDensity(value) }) {
                            report("Display density set to $lbl dpi.", NoticeTone.SUCCESS)
                            loadState()
                        }
                    }
                }
            }

            // 6. Match Content Frame Rate (24p / 50Hz / 60Hz)
            val frOptions = listOf("Off" to 0, "Seamless" to 1, "Always" to 2)
            val frName = frOptions.firstOrNull { it.second == state.matchContentFrameRate }?.first ?: "Seamless"
            addPresetSection(
                title = "Match Content Frame Rate",
                subtitle = "Current: $frName · Reduces judder in 24fps movies on supported Android TV 12+ firmware.",
                options = frOptions.map { (lbl, mode) -> lbl to (state.matchContentFrameRate == mode) }
            ) { idx ->
                val (lbl, mode) = frOptions[idx]
                tvTask({ setMatchContentFrameRate(mode) }) {
                    report("Match Content Frame Rate set to $lbl.", NoticeTone.SUCCESS)
                    loadState()
                }
            }

            tiles(host, 1,
                Tile("Screensaver, Timeout & HDMI-CEC", Mark.DISPLAY, "Switch Aerial Views, Stay Awake & display output info") {
                    show(Panel.DISPLAY)
                }
            )
        }
    }

    enablePullToRefresh { loadState() }
    loadState()
}
