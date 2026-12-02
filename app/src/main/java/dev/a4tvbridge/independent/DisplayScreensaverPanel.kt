package dev.a4tvbridge.independent

import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.RippleDrawable
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout

internal const val AERIAL_VIEWS_PACKAGE = "com.neilturner.aerialviews"

internal data class DreamServiceOption(
    val component: String,
    val packageName: String,
    val label: String,
    val isAerialViews: Boolean
)

internal data class TvDisplayState(
    val activeScreensaver: String?,
    val screensaverEnabled: Boolean,
    val timeoutMs: Long?,
    val stayAwakeMode: Int,
    val hdmiCecEnabled: Boolean?,
    val resolution: String?,
    val densityDpi: Int?,
    val refreshRateHz: String?,
    val dreams: List<DreamServiceOption>
) {
    val stayAwakeEnabled: Boolean get() = stayAwakeMode > 0
}

internal fun friendlyDreamLabel(component: String): String {
    val pkg = component.substringBefore('/')
    return when {
        pkg.equals(AERIAL_VIEWS_PACKAGE, ignoreCase = true) -> "Aerial Views (4K/HDR)"
        pkg.contains("dreamx", ignoreCase = true) -> "Google Ambient Mode"
        pkg.contains("backdrop", ignoreCase = true) -> "Backdrop / Ambient"
        pkg.contains("dreams.basic", ignoreCase = true) -> "Colors (Basic)"
        pkg.contains("deskclock", ignoreCase = true) -> "Clock Screensaver"
        pkg.contains("photos", ignoreCase = true) -> "Google Photos"
        pkg.contains("photo", ignoreCase = true) -> "Photo Frame"
        else -> displayName(pkg)
    }
}

internal fun parseTvDisplayState(raw: String): TvDisplayState {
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
        sections[key]?.firstOrNull()?.takeUnless { it == "null" || it.isBlank() }

    val activeRaw = single("__saver_comp")
        ?.split(',')
        ?.firstOrNull()
        ?.trim()
        ?.takeIf { '/' in it }

    val enabled = single("__saver_en") != "0"
    val timeoutMs = single("__timeout")?.toLongOrNull()
    val stayAwake = single("__stay_awake")?.toIntOrNull() ?: 0
    val hdmiCec = when (single("__hdmi_cec")) {
        "1" -> true
        "0" -> false
        else -> null
    }

    val wmSizeLines = sections["__wm_size"].orEmpty()
    val overrideSize = wmSizeLines.firstOrNull { it.startsWith("Override size:", ignoreCase = true) }
        ?.substringAfter(':')?.trim()
    val physicalSize = wmSizeLines.firstOrNull { it.startsWith("Physical size:", ignoreCase = true) }
        ?.substringAfter(':')?.trim()
    val resolution = overrideSize ?: physicalSize

    val wmDensityLines = sections["__wm_density"].orEmpty()
    val densityDpi = wmDensityLines.lastOrNull { it.contains("density:", ignoreCase = true) }
        ?.substringAfter(':')?.trim()?.toIntOrNull()

    val displayDump = sections["__display_mode"].orEmpty().joinToString("\n")
    val refreshMatch = Regex("""fps[=:\s]+(\d{2,3}(?:\.\d{1,2})?)""", RegexOption.IGNORE_CASE).find(displayDump)
        ?: Regex("""(\d{2,3}(?:\.\d{1,2})?)\s*fps""", RegexOption.IGNORE_CASE).find(displayDump)
        ?: Regex("""renderFrameRate[=:\s]+(\d{2,3}(?:\.\d{1,2})?)""", RegexOption.IGNORE_CASE).find(displayDump)
        ?: Regex("""refreshRate[=:\s]+(\d{2,3}(?:\.\d{1,2})?)""", RegexOption.IGNORE_CASE).find(displayDump)
    val refreshHz = refreshMatch?.groupValues?.get(1)?.toDoubleOrNull()?.let { rate ->
        if (kotlin.math.abs(rate - kotlin.math.round(rate)) < 0.08) "${kotlin.math.round(rate).toInt()} Hz"
        else String.format(java.util.Locale.US, "%.2f Hz", rate)
    }

    val compRegex = Regex("""^([A-Za-z0-9_.]+)/([A-Za-z0-9_.$]+)$""")
    val discovered = linkedSetOf<String>()
    sections["__dreams"].orEmpty().forEach { line ->
        val token = line.trim().substringAfterLast(' ')
        if (compRegex.matches(token)) discovered.add(token)
    }
    if (activeRaw != null && compRegex.matches(activeRaw)) {
        discovered.add(activeRaw)
    }
    val dreams = discovered.map { comp ->
        val pkg = comp.substringBefore('/')
        DreamServiceOption(
            component = comp,
            packageName = pkg,
            label = friendlyDreamLabel(comp),
            isAerialViews = pkg.equals(AERIAL_VIEWS_PACKAGE, ignoreCase = true)
        )
    }.sortedWith(
        compareByDescending<DreamServiceOption> { it.isAerialViews }
            .thenByDescending { it.component == activeRaw }
            .thenBy { it.label.lowercase() }
    )

    return TvDisplayState(
        activeScreensaver = activeRaw,
        screensaverEnabled = enabled,
        timeoutMs = timeoutMs,
        stayAwakeMode = stayAwake,
        hdmiCecEnabled = hdmiCec,
        resolution = resolution,
        densityDpi = densityDpi,
        refreshRateHz = refreshHz,
        dreams = dreams
    )
}

internal fun formatTimeoutLabel(timeoutMs: Long?): String = when {
    timeoutMs == null -> "Unknown"
    timeoutMs >= 2_000_000_000L -> "Never"
    timeoutMs >= 60_000L -> "${timeoutMs / 60_000L} min"
    else -> "${(timeoutMs / 1000L).coerceAtLeast(1L)}s"
}

internal fun BridgeActivity.displayScreensaverPage() {
    val tv = connection ?: return
    val owner = content
    pageHeader(
        "Screensaver & Display",
        "Switch TV screensavers (including Aerial Views), screen timeout, Stay Awake & HDMI-CEC"
    )

    val container = column()
    content.addView(container, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP))

    fun loadState() {
        container.removeAllViews()
        container.addView(text("Reading TV display & screensaver settings…", 13, muted).apply {
            background = card(field, corner)
            setPadding(px(15), px(14), px(15), px(14))
        }, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP))

        tvTask({ readDisplayScreensaverState() }) { state ->
            if (content !== owner) return@tvTask
            container.removeAllViews()

            // 1. Display Mode Summary Card
            val displayCard = outlinedCard(field, radius = 18, stroke = 1)
            displayCard.addView(text("DISPLAY OUTPUT", 10, dim, bold = true).apply {
                letterSpacing = 0.08f
                setPadding(0, 0, 0, px(8))
            })
            val metricsRow = row()
            fun metric(title: String, value: String, accentCol: Int, isLast: Boolean = false) {
                val box = column().apply {
                    background = card(surfaceElevated, 12, outlined = true)
                    setPadding(px(10), px(9), px(10), px(9))
                    addView(text(title, 10, muted, bold = true))
                    addView(text(value, 14, accentCol, bold = true).apply {
                        typeface = monoTypeface
                        setPadding(0, px(4), 0, 0)
                        isSingleLine = true
                        ellipsize = android.text.TextUtils.TruncateAt.END
                    })
                }
                metricsRow.addView(box, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f).apply {
                    if (!isLast) marginEnd = px(8)
                })
            }
            metric("Resolution", state.resolution ?: "—", accentBright)
            metric("Refresh", state.refreshRateHz ?: "—", green)
            metric("Density", state.densityDpi?.let { "$it dpi" } ?: "—", purple, isLast = true)
            displayCard.addView(metricsRow, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP))
            container.addView(displayCard, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(14) })

            // 2. Screensaver (Daydream) Switcher + Aerial Views Helper
            container.addView(sectionLabel("Screensaver (Daydream)", "Test now") {
                tvTask({ startScreensaverNow() }) { report("Started TV screensaver.", NoticeTone.SUCCESS) }
            }, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(8) })

            val hasAerial = state.dreams.any { it.isAerialViews }
            if (!hasAerial) {
                val aerialBanner = row().apply {
                    background = interactiveBackground(
                        card(tint, 16, outlined = false).apply { setStroke(px(1), if (dark) accentBright else edge) },
                        radius = 16
                    )
                    setPadding(px(14), px(12), px(12), px(12))
                    isClickable = true
                    isFocusable = true
                    contentDescription = "Install Aerial Views screensaver"
                    setOnClickListener { show(Panel.INSTALL) }
                    val copy = column().apply {
                        addView(text("Want 4K HDR Apple TV-style screensavers?", 13, ink, bold = true))
                        addView(text("Install Aerial Views in 1 click, then activate it right here.", 11, muted).apply {
                            setPadding(0, px(2), 0, 0)
                        })
                    }
                    addView(copy, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f).apply { marginEnd = px(8) })
                    addView(text("1-Click", 11, onAccent, bold = true).apply {
                        background = rounded(accentStrong, 10)
                        setPadding(px(10), px(6), px(10), px(6))
                    })
                }
                container.addView(aerialBanner, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(10) })
            }

            if (state.dreams.isEmpty()) {
                container.addView(text("No screensaver services were reported by this TV.", 13, muted).apply {
                    background = card(field, corner)
                    setPadding(px(14), px(12), px(14), px(12))
                }, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(12) })
            } else {
                state.dreams.forEach { dream ->
                    val isActive = dream.component == state.activeScreensaver && state.screensaverEnabled
                    val rowCard = row().apply {
                        val bg = card(if (isActive) tint else field, 16, outlined = !isActive).apply {
                            if (isActive) setStroke(px(2), accent)
                        }
                        background = interactiveBackground(bg, radius = 16)
                        minimumHeight = px(60)
                        setPadding(px(14), px(11), px(12), px(11))
                        isClickable = true
                        isFocusable = true
                        contentDescription = "Select screensaver ${dream.label}"
                        setOnClickListener {
                            tvTask({ setScreensaverComponent(dream.component) }) {
                                report("Active screensaver set to ${dream.label}.", NoticeTone.SUCCESS)
                                loadState()
                            }
                        }
                    }
                    val copy = column().apply {
                        val titleRow = row()
                        titleRow.addView(text(dream.label, 14, ink, bold = true).apply {
                            isSingleLine = true
                            ellipsize = android.text.TextUtils.TruncateAt.END
                        })
                        if (dream.isAerialViews) {
                            titleRow.addView(text("RECOMMENDED", 9, green, bold = true).apply {
                                background = card(greenBg, 6, outlined = false).apply { setStroke(px(1), greenStroke) }
                                setPadding(px(6), px(2), px(6), px(2))
                            }, LinearLayout.LayoutParams(BridgeActivity.WRAP, BridgeActivity.WRAP).apply { marginStart = px(6) })
                        }
                        addView(titleRow)
                        addView(text(dream.component, 11, muted).apply {
                            typeface = monoTypeface
                            setPadding(0, px(3), 0, 0)
                            isSingleLine = true
                            ellipsize = android.text.TextUtils.TruncateAt.END
                        })
                    }
                    rowCard.addView(copy, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f).apply { marginEnd = px(8) })
                    rowCard.addView(text(if (isActive) "Active" else "Set", 11, if (isActive) onAccent else accent, bold = true).apply {
                        background = if (isActive) rounded(greenStroke, 10) else card(tint, 10, outlined = true)
                        setPadding(px(11), px(6), px(11), px(6))
                    })
                    container.addView(rowCard, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(8) })
                }
            }

            // 3. Screensaver Timeout Presets
            container.addView(sectionLabel("Screensaver timeout · ${formatTimeoutLabel(state.timeoutMs)}"),
                LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { topMargin = px(6); bottomMargin = px(8) })

            val timeoutPresets = listOf(
                "5m" to 300_000L,
                "10m" to 600_000L,
                "15m" to 900_000L,
                "30m" to 1_800_000L,
                "Never" to 2_147_483_647L
            )
            val timeoutRow = row()
            timeoutPresets.forEachIndexed { idx, (lbl, ms) ->
                val active = state.timeoutMs != null && (
                    (ms >= 2_000_000_000L && state.timeoutMs >= 2_000_000_000L) ||
                        state.timeoutMs == ms
                    )
                val chip = text(lbl, 12, if (active) Color.WHITE else ink, bold = true).apply {
                    gravity = Gravity.CENTER
                    minHeight = px(48)
                    minimumHeight = px(48)
                    setPadding(px(6), px(6), px(6), px(6))
                    background = interactiveBackground(
                        if (active) card(accentStrong, 12, outlined = false).apply { if (dark) setStroke(px(1), accent) }
                        else card(field, 12, outlined = true),
                        focusFill = if (active) accentStrong else tint,
                        radius = 12
                    )
                    isClickable = true
                    isFocusable = true
                    contentDescription = "Set screensaver timeout to $lbl"
                    setOnClickListener {
                        tvTask({ setScreensaverTimeoutMs(ms) }) {
                            report("Screensaver timeout updated to $lbl.", NoticeTone.SUCCESS)
                            loadState()
                        }
                    }
                }
                timeoutRow.addView(chip, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f).apply {
                    if (idx > 0) marginStart = px(6)
                })
            }
            container.addView(timeoutRow, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(14) })

            // 4. Power & HDMI-CEC Toggles
            container.addView(sectionLabel("Power & HDMI controls"),
                LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(8) })

            fun toggleCard(
                title: String,
                subtitle: String,
                enabled: Boolean,
                statusText: String,
                desc: String,
                onClick: () -> Unit
            ) {
                val cardRow = row().apply {
                    background = RippleDrawable(
                        ColorStateList.valueOf(ripple),
                        card(if (enabled) tint else field, 16, outlined = !enabled).apply {
                            if (enabled) setStroke(px(1), accent)
                        },
                        null
                    )
                    minimumHeight = px(64)
                    setPadding(px(14), px(12), px(14), px(12))
                    isClickable = true
                    isFocusable = true
                    contentDescription = desc
                    setOnClickListener { onClick() }
                }
                val copy = column().apply {
                    addView(text(title, 14, ink, bold = true))
                    addView(text(subtitle, 12, muted).apply { setPadding(0, px(3), 0, 0) })
                }
                cardRow.addView(copy, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f).apply { marginEnd = px(10) })
                cardRow.addView(text(statusText, 12, if (enabled) onAccent else muted, bold = true).apply {
                    background = if (enabled) rounded(accentStrong, 12) else card(surfaceElevated, 12, outlined = true)
                    setPadding(px(12), px(6), px(12), px(6))
                })
                container.addView(cardRow, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(10) })
            }

            toggleCard(
                title = "Stay Awake while powered",
                subtitle = "Prevents the TV from sleeping automatically while connected to AC power.",
                enabled = state.stayAwakeEnabled,
                statusText = if (state.stayAwakeEnabled) "On" else "Off",
                desc = "Toggle Stay Awake on TV"
            ) {
                val next = !state.stayAwakeEnabled
                tvTask({ setStayAwake(next) }) {
                    report(if (next) "Stay Awake turned on." else "Stay Awake turned off.", NoticeTone.SUCCESS)
                    loadState()
                }
            }

            val cecOn = state.hdmiCecEnabled == true
            toggleCard(
                title = "HDMI-CEC Control",
                subtitle = "Lets your TV remote, soundbar, and connected HDMI devices share power & volume.",
                enabled = cecOn,
                statusText = when (state.hdmiCecEnabled) {
                    true -> "On"
                    false -> "Off"
                    null -> "Default"
                },
                desc = "Toggle HDMI-CEC on TV"
            ) {
                val next = !cecOn
                tvTask({ setHdmiCecEnabled(next) }) {
                    report(if (next) "HDMI-CEC enabled on TV." else "HDMI-CEC disabled on TV.", NoticeTone.SUCCESS)
                    loadState()
                }
            }

            addCollapsibleToolbox(
                container,
                "Advanced Display, HDR, Calibration & Captions",
                "Resolution/Hz, overscan/OLED, Dolby Vision, Widevine L1 & captions",
                Mark.DISPLAY,
                columns = 1,
                Tile("HDMI Resolution & Refresh Rate Switcher", Mark.DISPLAY, "Switch 23.976Hz / 24Hz / 50Hz / 60Hz / 120Hz & 4K/1080p hardware display modes") {
                    show(Panel.DISPLAY_MODES)
                },
                Tile("TV Screen Calibration, Overscan & OLED Suite", Mark.DISPLAY, "Adjust wm overscan margins & beam lossless OLED uniformity / dead-pixel slides") {
                    show(Panel.SCREEN_CALIBRATION)
                },
                Tile("4K HDR & Audio Codec Inspector", Mark.DISPLAY, "Check Dolby Vision, HDR10+, AV1, HEVC 10-bit, Atmos & HDMI passthrough") {
                    show(Panel.CODEC_HDR)
                },
                Tile("Widevine DRM (L1 / L3) & HDCP 2.2 Inspector", Mark.CHECK, "Verify Widevine L1 & HDCP 2.2 streaming certification for 4K Netflix, Prime & Disney+") {
                    showWidevineDrmInspectorSheet()
                },
                Tile("TV Subtitle & Closed Caption Style Customizer", Mark.DISPLAY, "Customize TV caption size (50%–200%), Yellow-on-Black, drop-shadow & background") {
                    show(Panel.CAPTION_STYLE)
                },
                Tile("TV Photo Frame Album Sync", Mark.PHOTO, "Sync favorite phone photos into /sdcard/Pictures/A4TVScreensaver") {
                    show(Panel.PHOTO_FRAME)
                },
                Tile("Night Comfort & Accessibility", Mark.DISPLAY, "Night Light warm filter, Mono Audio, balance & high-contrast text") {
                    showComfortAccessibilitySheet()
                },
                Tile("Sideloaded App Force-Landscape Rotator", Mark.DISPLAY, "Fix portrait mobile APKs rendering sideways or narrow on a 16:9 widescreen TV") {
                    showForceLandscapeRotatorSheet()
                },
                Tile("HDMI Input Switcher", Mark.HDMI, "Jump straight to HDMI 1 / 2 / 3 / eARC inputs") {
                    showHdmiInputSwitcherSheet()
                },
                Tile("HDMI-CEC & WakeLock Inspector", Mark.HDMI, "See why your TV turned on by itself, tune CEC wake flags & block WakeLocks") {
                    show(Panel.CEC_WAKE)
                },
                Tile("Performance, Font Scale & DPI Tweaks", Mark.TUNE, "Trim RAM, adjust DPI, font scale & frame-rate match") {
                    show(Panel.TWEAKS)
                }
            )
        }
    }

    enablePullToRefresh { loadState() }
    loadState()
}
