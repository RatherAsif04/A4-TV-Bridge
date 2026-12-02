package dev.a4tvbridge.independent

import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.ClipDrawable
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.RippleDrawable
import android.os.SystemClock
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private data class QuickCardSpec(
    val title: String,
    val subtitle: String,
    val status: String,
    val icon: Mark,
    val accentColor: Int,
    val badgeFill: Int,
    val action: () -> Unit
)

internal fun BridgeActivity.dashboard() {
    val tv = connection
    if (tv == null) {
        val welcome = row().apply {
            background = if (dark) card(field, 22, outlined = true) else card(0xFF0B1327.toInt(), 22, false)
            minimumHeight = px(143)
            setPadding(px(16), px(20), px(16), px(20))
        }
        val words = column().apply {
            addView(text(getString(R.string.app_name), 24, if (dark) ink else Color.WHITE, true))
            addView(text(getString(R.string.app_tagline), 14, if (dark) muted else 0xFFB4C4D6.toInt()).apply {
                setPadding(0, px(8), 0, 0)
                setLineSpacing(px(4).toFloat(), 1f)
            })
        }
        welcome.addView(words, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f))
        welcome.addView(ImageView(this).apply {
            setImageResource(R.drawable.a4_mark)
            contentDescription = getString(R.string.app_name)
        }, LinearLayout.LayoutParams(px(88), px(88)).apply { marginStart = px(8) })
        content.addView(welcome, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(14) })
        content.addView(connectButton(), LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(14) })

        // 1-Tap Quick Reconnect for Saved TVs
        val savedTvs = TvDirectory(this).saved()
        if (savedTvs.isNotEmpty()) {
            content.addView(sectionLabel("Saved TVs · 1-tap reconnect"),
                LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(8) })
            savedTvs.take(4).forEachIndexed { idx, saved ->
                val savedRow = row().apply {
                    background = interactiveBackground(card(field, 18, outlined = true), radius = 18)
                    minimumHeight = px(62)
                    setPadding(px(14), px(11), px(12), px(11))
                    isClickable = true
                    isFocusable = true
                    contentDescription = "Reconnect to ${saved.model}"
                    setOnClickListener { connect(saved.address) }
                }
                val iconBox = FrameLayout(this).apply {
                    background = card(tint, 11, outlined = false).apply { setStroke(px(1), accent) }
                    addView(Glyph(this@dashboard, Mark.TV, accent, 18),
                        FrameLayout.LayoutParams(px(20), px(20), Gravity.CENTER))
                }
                savedRow.addView(iconBox, LinearLayout.LayoutParams(px(36), px(36)).apply { marginEnd = px(12) })
                val copy = column().apply {
                    addView(text(saved.model, 15, bold = true).apply {
                        isSingleLine = true
                        ellipsize = android.text.TextUtils.TruncateAt.END
                    })
                    val savedMeta = if (saved.mac != null) "${saved.address} · WoL ready" else "${saved.address} · Saved"
                    addView(text(savedMeta, 11, muted).apply {
                        typeface = monoTypeface
                        setPadding(0, px(2), 0, 0)
                        isSingleLine = true
                        ellipsize = android.text.TextUtils.TruncateAt.END
                    })
                }
                savedRow.addView(copy, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f).apply { marginEnd = px(8) })
                val wakeBtn = text("Wake", 12, green, bold = true).apply {
                    background = interactiveBackground(
                        card(greenBg, 12, outlined = false).apply { setStroke(px(1), greenStroke) },
                        focusFill = greenBg,
                        radius = 12
                    )
                    minHeight = px(40)
                    minimumHeight = px(40)
                    gravity = Gravity.CENTER
                    setPadding(px(11), px(6), px(11), px(6))
                    isClickable = true
                    isFocusable = true
                    contentDescription = "Wake ${saved.model} via Wake-on-LAN"
                    setOnClickListener { wakeSavedTv(saved) }
                }
                savedRow.addView(wakeBtn, LinearLayout.LayoutParams(BridgeActivity.WRAP, BridgeActivity.WRAP).apply { marginEnd = px(6) })
                savedRow.addView(text("Connect", 12, onAccent, bold = true).apply {
                    background = card(accentStrong, 12, outlined = false).apply {
                        if (dark) setStroke(px(1), accent)
                    }
                    minHeight = px(40)
                    minimumHeight = px(40)
                    gravity = Gravity.CENTER
                    setPadding(px(12), px(6), px(12), px(6))
                })
                content.addView(savedRow, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
                    bottomMargin = px(if (idx == savedTvs.take(4).lastIndex) 14 else 8)
                })
            }
        }

        tiles(content, 1,
            Tile("Wireless ADB Auto-Heal & Port Recovery", Mark.WIFI, "Recover rotated Android 11–14+ Wireless Debugging ports automatically") {
                showAdbAutoHealSheet()
            },
            Tile("ADB Debugging Guide", Mark.INFO, "4-step setup for Google TV, Android TV, Fire TV & Xiaomi") {
                show(Panel.ADB_GUIDE)
            }
        )
        return
    }

    // 0. Universal Quick Search Bar
    val searchBar = row().apply {
        background = interactiveBackground(card(field, 16, outlined = true), radius = 16)
        minimumHeight = px(48)
        setPadding(px(14), px(10), px(12), px(10))
        isClickable = true
        isFocusable = true
        contentDescription = "Search tools, TV apps, macros and settings"
        addView(Glyph(this@dashboard, Mark.SEARCH, muted, 18),
            LinearLayout.LayoutParams(px(20), px(20)).apply { marginEnd = px(10) })
        addView(text("Search tools, TV apps, macros…", 14, muted).apply {
            isSingleLine = true
            ellipsize = android.text.TextUtils.TruncateAt.END
        }, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f))
        addView(text("Search", 11, accent, bold = true).apply {
            background = card(tint, 9, outlined = false)
            setPadding(px(9), px(4), px(9), px(4))
        })
        setOnClickListener { showGlobalSearchSheet() }
    }
    content.addView(searchBar, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(12) })

    // 1. Connected TV Hero Card
    val tvCard = outlinedCard(field, radius = 20, stroke = 1)
    val topRow = row().apply { gravity = Gravity.TOP }
    val idCol = column()
    val name = tvTitle() ?: tv.model
    val modelLine = buildString {
        append(tv.model)
        if (tv.identity.device.isNotBlank() && !tv.model.contains(tv.identity.device, ignoreCase = true)) {
            append(" (${tv.identity.device})")
        }
        if (tv.androidVersion.isNotBlank()) {
            append(" · Android TV ${tv.androidVersion}")
        }
    }
    idCol.addView(text(name, 20, bold = true))
    idCol.addView(text(modelLine, 12, muted).apply { setPadding(0, px(4), 0, 0) })
    idCol.addView(text("${tv.address} · ADB", 12, accent).apply {
        typeface = monoTypeface
        setPadding(0, px(3), 0, 0)
    })
    topRow.addView(idCol, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f).apply { marginEnd = px(8) })

    val renameBtn = text("Rename", 12, if (dark) 0xFFB0DEFF.toInt() else accent, bold = true).apply {
        background = interactiveBackground(
            card(if (dark) surfaceElevated else tint, 12, outlined = false).apply {
                setStroke(px(1), if (dark) 0xFF2A3F5A.toInt() else edge)
            },
            radius = 12
        )
        minHeight = px(48)
        minimumHeight = px(48)
        gravity = Gravity.CENTER
        setPadding(px(14), 0, px(14), 0)
        isClickable = true
        isFocusable = true
        contentDescription = "Rename TV"
        setOnClickListener { renameConnectedTv() }
    }
    val powerIconBtn = FrameLayout(this).apply {
        background = interactiveBackground(
            card(if (dark) warningBg else surfaceElevated, 12, outlined = false).apply {
                setStroke(px(1), orange)
            },
            focusFill = warningBg,
            radius = 12
        )
        isClickable = true
        isFocusable = true
        contentDescription = "Open TV Power Menu"
        addView(Glyph(this@dashboard, Mark.POWER, orange, 20),
            FrameLayout.LayoutParams(px(22), px(22), Gravity.CENTER))
        setOnClickListener { showPowerMenuSheet() }
    }
    topRow.addView(powerIconBtn, LinearLayout.LayoutParams(px(48), px(48)).apply { marginEnd = px(6) })
    topRow.addView(renameBtn, LinearLayout.LayoutParams(BridgeActivity.WRAP, BridgeActivity.WRAP))
    tvCard.addView(topRow)

    val storageRow = row()
    val storageText = text("—", 12, if (dark) 0xFFCBD5E1.toInt() else ink).apply {
        typeface = monoTypeface
    }
    storageRow.addView(text("TV Storage", 12, muted, true), LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f))
    storageRow.addView(storageText)
    tvCard.addView(storageRow, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { topMargin = px(14) })

    val bar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
        val track = card(edge, 6, outlined = false)
        val fill = ClipDrawable(
            card(accentBright, 6, outlined = false),
            Gravity.START,
            ClipDrawable.HORIZONTAL
        )
        progressDrawable = LayerDrawable(arrayOf(track, fill)).apply {
            setId(0, android.R.id.background)
            setId(1, android.R.id.progress)
        }
        max = 100
    }
    tvCard.addView(bar, LinearLayout.LayoutParams(BridgeActivity.MATCH, px(9)).apply { topMargin = px(7) })
    content.addView(tvCard, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(14) })

    // 2. LIVE TV METRICS (3 accent-dotted cards)
    content.addView(sectionLabel("Live TV metrics", "Device Info") { show(Panel.INFO) },
        LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(6) })

    val monitors = row()
    fun metricCard(label: String, dotColor: Int, initialSub: String, isLast: Boolean = false): Pair<TextView, TextView> {
        val box = outlinedCard(field, radius = 16, stroke = 1).apply {
            background = interactiveBackground(card(field, 16, outlined = true), radius = 16)
            setPadding(px(12), px(11), px(10), px(11))
            isClickable = true
            isFocusable = true
            contentDescription = "$label live metric — open Device Info"
            setOnClickListener { show(Panel.INFO) }
        }
        val titleRow = row()
        val dot = View(this).apply { background = rounded(dotColor, 8) }
        titleRow.addView(dot, LinearLayout.LayoutParams(px(7), px(7)).apply { marginEnd = px(6) })
        titleRow.addView(text(label, 12, muted, true))
        box.addView(titleRow)

        val value = text("—", 20, bold = true).apply {
            setPadding(0, px(7), 0, 0)
            isSingleLine = true
            ellipsize = android.text.TextUtils.TruncateAt.END
        }
        val sub = text(initialSub, 11, dim).apply {
            setPadding(0, px(4), 0, 0)
            isSingleLine = true
            ellipsize = android.text.TextUtils.TruncateAt.END
        }
        box.addView(value)
        box.addView(sub)
        monitors.addView(box, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f).apply {
            if (!isLast) marginEnd = px(8)
        })
        return value to sub
    }
    val (cpuVal, cpuSub) = metricCard("CPU", accentBright, "Reading…")
    val (ramVal, ramSub) = metricCard("Memory", purple, "Reading…")
    val (netVal, netSub) = metricCard("Network", green, "Live rate", isLast = true)
    content.addView(monitors, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(14) })

    // 2b. LIVE NOW PLAYING & TV VOLUME SLIDER
    content.addView(sectionLabel("Now playing & volume", "HDMI") { showHdmiInputSwitcherSheet() },
        LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(6) })
    val nowPlayingHolder = createNowPlayingVolumeCard()
    content.addView(nowPlayingHolder.root, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
        bottomMargin = px(18)
    })

    // 3. QUICK ACTIONS (2x2 signature feature cards)
    content.addView(sectionLabel("Quick actions"),
        LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(8) })

    val savedOffCount = savedChanges(tv).size
    val quickCards = listOf(
        QuickCardSpec(
            "Clean Up TV",
            "518 CleanYourTV lists",
            if (savedOffCount > 0) "$savedOffCount apps cleaned" else "Auto-match & guards",
            Mark.CLEAN,
            accentBright,
            tint
        ) { show(Panel.CLEAN) },
        QuickCardSpec(
            "Check my TV",
            "Verify drift & reboot",
            if (savedOffCount > 0) "Verify $savedOffCount off" else "Run health check",
            Mark.CHECK,
            greenStroke,
            greenBg
        ) { show(Panel.CHECK) },
        QuickCardSpec(
            "1-Click Apps",
            "Verified GitHub APKs",
            "SmartTube, Moonlight…",
            Mark.DOWNLOAD,
            purple,
            if (dark) 0xFF1C1436.toInt() else 0xFFF3E8FF.toInt()
        ) { show(Panel.INSTALL) },
        QuickCardSpec(
            "Home & Themes",
            "Launchers & 1080p",
            "4 clean-room themes",
            Mark.HOME,
            orange,
            warningBg
        ) { show(Panel.HOME) }
    )

    for (pair in quickCards.chunked(2)) {
        val gridRow = row()
        for ((idx, item) in pair.withIndex()) {
            val cardView = column().apply {
                background = interactiveBackground(card(field, 18, outlined = true), radius = 18)
                setPadding(px(14), px(14), px(14), px(14))
                val iconBox = FrameLayout(this@dashboard).apply {
                    background = card(item.badgeFill, 10, outlined = false).apply {
                        setStroke(px(1), item.accentColor)
                    }
                    addView(Glyph(this@dashboard, item.icon, item.accentColor, 18),
                        FrameLayout.LayoutParams(px(20), px(20), Gravity.CENTER))
                }
                addView(iconBox, LinearLayout.LayoutParams(px(34), px(34)).apply { bottomMargin = px(10) })
                addView(text(item.title, 15, bold = true))
                addView(text(item.subtitle, 12, muted).apply {
                    setPadding(0, px(3), 0, 0)
                    isSingleLine = true
                    ellipsize = android.text.TextUtils.TruncateAt.END
                })
                addView(text(item.status, 11, item.accentColor, bold = true).apply {
                    setPadding(0, px(6), 0, 0)
                    isSingleLine = true
                    ellipsize = android.text.TextUtils.TruncateAt.END
                })
                isClickable = true
                isFocusable = true
                contentDescription = item.title
                setOnClickListener { item.action() }
            }
            gridRow.addView(cardView, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f).apply {
                if (idx > 0) marginStart = px(10)
            })
        }
        content.addView(gridRow, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(10) })
    }

    // 3b. ONE-TAP TV ROUTINES STRIP
    addDashboardRoutinesStrip()

    // 3c. TV APP USAGE ANALYTICS HIGHLIGHT
    content.addView(sectionLabel("TV app usage", "Open Charts") { show(Panel.USAGE) },
        LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(6) })
    tiles(content, 1,
        Tile("App Usage Dashboard", Mark.CHART, "Interactive screen time, launch frequency & scatter charts") {
            show(Panel.USAGE)
        },
        gap = 12
    )

    // 4. CATEGORIZED PARENT TOOL SECTIONS (grouped hairline list cards)
    val updateHint = availableUpdate?.let { "Update ${it.tagName} available" }
        ?: "Up to date · v${BuildConfig.VERSION_NAME}"
    val sleepSnap = SleepTimerSession.snapshot
    val sleepHint = if (sleepSnap.active) {
        "Active · ${formatSleepCountdown(sleepSnap.remainingSeconds)} left"
    } else {
        "Auto-pause & sleep TV with +15m notification"
    }

    fun addDashboardCategorySection(
        sectionTitle: String,
        items: List<Triple<String, String, () -> Unit>>,
        highlightLastIfUpdate: Boolean = false
    ) {
        content.addView(sectionLabel(sectionTitle),
            LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { topMargin = px(4); bottomMargin = px(8) })
        val sectionCard = outlinedCard(field, radius = 18, stroke = 1).apply {
            setPadding(0, px(4), 0, px(4))
        }
        items.forEachIndexed { idx, (title, sub, action) ->
            val itemRow = row().apply {
                background = RippleDrawable(ColorStateList.valueOf(ripple), null, card(radius = 12))
                minimumHeight = px(56)
                setPadding(px(16), px(12), px(14), px(12))
                val isHighlighted = highlightLastIfUpdate && idx == items.lastIndex && availableUpdate != null
                val textCol = column().apply {
                    addView(text(title, 15, bold = true))
                    addView(text(sub, 12, if (isHighlighted) accent else muted).apply {
                        setPadding(0, px(2), 0, 0)
                    })
                }
                addView(textCol, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f))
                addView(text("›", 20, dim, bold = true))
                isClickable = true
                isFocusable = true
                contentDescription = title
                setOnClickListener { action() }
            }
            sectionCard.addView(itemRow, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP))
            if (idx < items.lastIndex) {
                sectionCard.addView(rule(), LinearLayout.LayoutParams(BridgeActivity.MATCH, px(1)).apply {
                    marginStart = px(16)
                    marginEnd = px(16)
                })
            }
        }
        content.addView(sectionCard, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(12) })
    }

    addDashboardCategorySection(
        "Remote, Input & Cast",
        listOf(
            Triple("Simple Family / Guest Remote Mode", "High-contrast XL remote with Power, Volume, D-Pad & 4 favorite app tiles") { showSimpleFamilyRemoteSheet { code -> sendInput { key(code) } } },
            Triple("Touchpad · Virtual Mouse & 2-Finger Scroll", "On-screen cursor click, long-press & 2-finger page scroll for sideloaded apps") { showVirtualMouseSheet() },
            Triple("Virtual Gamepad Controller", "Tactile D-Pad, A/B/X/Y & L1/R1/L2/R2 controller for Moonlight & TV games") { showVirtualGamepadSheet() },
            Triple("TV Channels, Tuner & IPTV Keypad", "0–9 number pad, CH+/CH−, Guide/EPG, Last CH & Red/Green/Yellow/Blue keys") { showChannelZapperSheet() },
            Triple("Physical Remote Button Remapper", "Intercept Netflix/Prime/Disney+ buttons & remap to SmartTube, VLC or macros") { show(Panel.KEY_INSPECTOR) },
            Triple("TV Virtual Keyboard (IME) & Auto-Hide", "Auto-hide giant on-screen TV keyboard & switch between Gboard, Leanback & ADB IME") { showImeKeyboardManagerSheet() },
            Triple("Quick Snippets & 15s Auto-Wipe Login Vault", "Beam saved emails, IPTV URLs & masked passwords with 15s clipboard wipe") { showQuickSnippetsSheet() },
            Triple("Scan TV Screen (QR, URL & Activation Code Reader)", "Capture TV screen to decode QR codes, URLs & 6–8 char activation codes on phone") { showTvScreenActivationSheet() },
            Triple("Instant Local Media Caster", "Stream phone videos, music & photos to TV over Wi-Fi (no upload wait)") { show(Panel.MEDIA_CAST) },
            Triple("Open Link on TV", "Send YouTube (SmartTube) or web URLs straight to TV") { openLinkOnTvSheet() },
            Triple("Screen Mirror & Capture", "Live tap/swipe mirror, PNG & MP4 record") { controls() },
            Triple("TV Ambient Clock HUD & Family Intercom Banner", "Flash time/status HUD or beam household messages ('Dinner is ready!') to TV screen") { showTvHudAndIntercomSheet() }
        )
    )

    addDashboardCategorySection(
        "Display, Audio & Calibration",
        listOf(
            Triple("Screensaver & Display", "Switch Aerial Views, timeout, Stay Awake & HDMI-CEC") { show(Panel.DISPLAY) },
            Triple("HDMI Input Switcher", "Jump directly to HDMI 1 / 2 / 3 / eARC ports") { showHdmiInputSwitcherSheet() },
            Triple("HDMI Resolution & Refresh Rate Switcher", "Switch 4K/1080p & 23.976Hz / 24Hz / 50Hz / 60Hz / 120Hz for judder-free cinema") { show(Panel.DISPLAY_MODES) },
            Triple("TV Screen Calibration, Overscan & OLED Suite", "Adjust wm overscan margins & beam lossless OLED uniformity / dead-pixel slides") { show(Panel.SCREEN_CALIBRATION) },
            Triple("4K HDR & Audio Codec Inspector", "Check Dolby Vision, HDR10+, AV1, HEVC 10-bit, Atmos & HDMI passthrough") { show(Panel.CODEC_HDR) },
            Triple("Widevine DRM (L1 / L3) & HDCP 2.2 Inspector", "Check Widevine security level, HDCP 2.2 & why Netflix/Prime drops from 4K to 480p") { showWidevineDrmInspectorSheet() },
            Triple("Picture-in-Picture (PiP) Enabler", "Dock video into a floating corner window & enable PiP across media apps") { show(Panel.PIP_ENABLER) },
            Triple("Night Comfort & Accessibility", "Warm Night Light, Mono Audio, balance, high-contrast & color modes") { showComfortAccessibilitySheet() },
            Triple("TV Subtitle & Closed Caption Style Customizer", "Customize TV caption size (50%–200%), Yellow-on-Black, drop-shadow & background") { show(Panel.CAPTION_STYLE) },
            Triple("Bluetooth & Audio Switcher", "1-tap headphones/soundbar connect, Closed Captions & Late-Night Mode") { showBluetoothAudioSheet() },
            Triple("Private Listening & BT Latency Tuner", "Toggle A2DP hardware offload, independent Bluetooth earbud volume & check AudioFlinger buffer ms") { showBluetoothLowLatencySheet() },
            Triple("TV Bluetooth Audio A2DP Codec Inspector", "Inspect active Bluetooth headphone codec (LDAC, aptX HD, AAC, SBC), kHz & bitrate") { showBluetoothCodecInspectorSheet() },
            Triple("HDMI / Bluetooth Audio Lip-Sync & Dialog Enhancer", "Fix audio delay (-200ms to +500ms), test flash-sync & boost voice clarity") { show(Panel.AUDIO_SYNC_EQ) },
            Triple("Bluetooth Remote, Gamepad & Headphone Battery Monitor", "Inspect live battery % for paired TV remotes, controllers & Bluetooth earbuds") { showBluetoothBatterySheet() },
            Triple("TV Photo Frame Album Sync", "Push favorite phone photos into your TV screensaver folder") { show(Panel.PHOTO_FRAME) }
        )
    )

    addDashboardCategorySection(
        "Apps, Sideloading & Launcher",
        listOf(
            Triple("Direct TV-Side URL & APK Downloader", "Download APKs & media directly onto TV from URLs without double Wi-Fi hop") { show(Panel.TV_DOWNLOADER) },
            Triple("TV APK Extractor & Backup", "Pull & share installed TV APKs or batch-export bundles to phone") { show(Panel.APK_EXTRACTOR) },
            Triple("App Config & Profile Migrator", "Backup & clone SmartTube, Kodi, VLC & Nova settings between TVs") { show(Panel.APP_MIGRATOR) },
            Triple("Sideloaded App Force-Landscape Rotator", "Fix portrait mobile APKs rendering sideways or narrow on a 16:9 widescreen TV") { showForceLandscapeRotatorSheet() },
            Triple("Play Store Auto-Update Blocker & Version Freeze", "Prevent Google Play from overwriting sideloaded Kodi, SmartTube or custom APKs") { show(Panel.AUTO_UPDATE_GUARD) },
            Triple("App Crash Loop Rescue & Safe-Mode Doctor", "Detect apps stuck in crash/ANR loops, break black-screen flickers & rollback updates") { show(Panel.CRASH_DOCTOR) },
            Triple("Split-Screen & Freeform Multi-Window Mode", "Enable freeform multi-window & launch 2 apps side-by-side on your TV screen") { show(Panel.MULTI_WINDOW) },
            Triple("Auto-Start & Boot Manager", "Restrict apps that auto-launch at boot without uninstalling them") { show(Panel.BOOT_MANAGER) },
            Triple("Per-App Doze & Standby Keep-Alive Whitelist", "Stop Android TV from killing VPNs, Tailscale, Plex, Syncthing or Kodi in standby") { show(Panel.DOZE_WHITELIST) },
            Triple("Accessibility Service Manager & Auto-Repair", "Fix Projectivy, Button Mapper & tvQuickActions turning off after TV reboot") { show(Panel.ACCESSIBILITY_MGR) },
            Triple("Startup / Boot Auto-Launch Target (\"Always Wake Into…\")", "Automatically open SmartTube, Jellyfin, Kodi or HDMI 1–4 when waking TV") { showStartupAutoLaunchSheet() },
            Triple("Multi-User & Restricted Guest Profiles", "Create restricted Kids/Guest profiles, switch Android TV users & manage owner isolation") { show(Panel.MULTI_USER) },
            Triple("App Freeze / Kids Mode", "Hide & lock selected TV apps in 1 tap with optional 4-digit PIN") { show(Panel.KIDS_MODE) },
            Triple("App Usage Dashboard", "Interactive charts for screen time & app launch frequency") { show(Panel.USAGE) }
        )
    )

    addDashboardCategorySection(
        "Storage, Files & Media Centers",
        listOf(
            Triple("File Manager", "Browse TV /sdcard storage & folders") { show(Panel.FILES) },
            Triple("Send Files to TV", "Push APKs, videos & media over Wi-Fi") { show(Panel.SEND) },
            Triple("Orphaned .APK, Temp File & Thumbnail Junk Sweeper", "Reclaim gigabytes from leftover APK installers, thumbnails & partial downloads") { show(Panel.JUNK_SWEEPER) },
            Triple("Kodi, SmartTube, Jellyfin & Plex Cache Optimizer", "Clear multi-GB poster artwork & thumbnail caches without touching libraries or logins") { show(Panel.MEDIA_CACHE_OPT) },
            Triple("1-Tap Kodi / VLC Subtitle & M3U Playlist Pusher", "Push .SRT / .ASS / .VTT subtitles or .M3U playlists straight to TV media folders") { show(Panel.SUBTITLE_PLAYLIST_PUSHER) },
            Triple("USB Drive & External Storage Manager", "Inspect USB flash drives/SSDs, browse files & safely eject/mount drives") { show(Panel.USB_STORAGE) },
            Triple("Adoptable Storage & Move Apps to USB", "Enable Force Allow on External & move heavy TV apps to a USB flash drive or SSD") { show(Panel.ADOPTABLE_STORAGE) },
            Triple("Internal & USB Storage Speed Benchmark", "Test real sequential Read/Write MB/s to verify if a USB drive is fast enough for 4K") { show(Panel.STORAGE_BENCHMARK) },
            Triple("LAN Media Server (SMB / NAS / Jellyfin / Plex) Scanner", "Discover home SMB/NAS/Jellyfin/Plex shares, test speed & open in VLC/Kodi") { show(Panel.LAN_SERVERS) }
        )
    )

    addDashboardCategorySection(
        "Network, Ad-Blocking & VPN",
        listOf(
            Triple("TV Wi-Fi Network Manager", "View saved Wi-Fi, forget stale networks & join SSID/hotspot from phone") { show(Panel.WIFI_MANAGER) },
            Triple("Ethernet & Wi-Fi IP, Gateway & DNS Config", "Inspect TV IPv4 subnet, gateway, MAC & DNS resolvers and flush stale DNS caches") { show(Panel.NET_IFACE_CONFIG) },
            Triple("Hotel / Travel Wi-Fi Captive Portal Helper", "Launch hotel captive web login on TV or toggle offline portal checks") { showCaptivePortalHelperSheet() },
            Triple("Network & Streaming Test", "TV-side router ping, internet latency, packet loss & 4K readiness") { show(Panel.NET_DIAG) },
            Triple("Per-App Network & Bandwidth Monitor", "See which TV apps use bandwidth & block background data in 1 tap") { show(Panel.NET_TRAFFIC) },
            Triple("Block Ads (Private DNS)", "AdGuard / Mullvad / Control D / NextDNS") { showDnsOptions() },
            Triple("Live DNS Speed Benchmark & Ad-Block Verifier", "Benchmark DNS latency on TV, verify ad blocking & apply fastest server") { show(Panel.DNS_BENCHMARK) },
            Triple("Hosts File Inspector & Custom Private DNS", "Inspect TV /etc/hosts entries & set custom NextDNS / ControlD DNS-over-TLS hostnames") { show(Panel.HOSTS_DOH) },
            Triple("TV VPN Tunnel Monitor & Kill-Switch Guard", "Inspect tun0/wg0 tunnel, exit IP, split-tunnel DNS & Always-On VPN lockdown") { show(Panel.VPN_MONITOR) },
            Triple("Wireless ADB Auto-Heal & Port 5555 Lock", "Auto-recover rotated Android 11–14+ ports & persist fixed port 5555") { showAdbAutoHealSheet() }
        )
    )

    addDashboardCategorySection(
        "More tools · TV Care, Security & System",
        listOf(
            Triple("Backup & Restore Setup", "Export apps & settings to JSON or restore after reset") { show(Panel.BACKUP) },
            Triple("System OTA Firmware Blocker & Guard", "Stop forced Android TV / Fire TV / OEM firmware updates from removing launchers or breaking ADB") { show(Panel.OTA_BLOCKER) },
            Triple("Performance & Display Tweaks", "Trim RAM/caches, background process limit, font scale, DPI & frame rate") { show(Panel.TWEAKS) },
            Triple("RAM ZRAM & Low-Memory Optimizer", "Inspect ZRAM swap pressure, swappiness & cap background processes for 1 GB / 2 GB TVs") { show(Panel.ZRAM_OPTIMIZER) },
            Triple("Live CPU & RAM Task Manager", "Per-app live CPU % & RAM inspector with 1-tap Force Stop & Cache Clear") { show(Panel.TASK_MANAGER) },
            Triple("FPS, Frame-Drop & Thermal Monitor", "Live SoC temperature chart, jank stats & on-TV refresh/GPU overlays") { show(Panel.THERMAL_FPS) },
            Triple("HDMI-CEC & WakeLock Inspector", "See why your TV turned on by itself, tune CEC wake flags & block WakeLocks") { show(Panel.CEC_WAKE) },
            Triple("TV Security & Privacy Audit", "Score ADB security, SELinux & revoke risky app permissions in 1 tap") { show(Panel.SECURITY_AUDIT) },
            Triple("Installed App Permission Matrix", "Audit which apps hold Mic, Camera, Location & Storage grants and revoke in 1 tap") { show(Panel.PERMISSION_MATRIX) },
            Triple("TV Mic, Camera & Assistant Privacy Kill-Switch", "Disable TV microphone/camera sensors, mute voice assistant & opt out of ad tracking") { showPrivacyKillSwitchSheet() },
            Triple("TV Notifications & Toast Suppressor", "Cinema Do Not Disturb mode, inspect TV banners & block pop-up toasts") { show(Panel.NOTIF_DND) },
            Triple("TV Clock, NTP & Timezone Fixer", "Fix HTTPS certificate errors after power loss with 1-tap NTP & timezone sync") { show(Panel.CLOCK_NTP) },
            Triple("Hidden TV System Menus & Native Settings Deep-Linker", "Open hidden Android TV settings panels blocked by stock Google/Fire TV launchers") { showHiddenTvMenusSheet() },
            Triple("TV Routines, Macros & Schedules", "1-tap shortcuts, live macro recorder & time-based automations") { show(Panel.ROUTINES) },
            Triple("Smart Home & LAN Webhook Triggers", "Trigger Home Assistant, WLED, Philips Hue or custom LAN HTTP scenes in 1 tap") { show(Panel.SMART_HOME_WEBHOOKS) },
            Triple("Multi-TV Switcher & Room Actions", "Live online status for saved TVs, 1-tap switch, WoL & Sleep All TVs") { showMultiTvSwitcherSheet() },
            Triple("Power Menu", "Sleep, Wake, Restart, Power Off, Recovery & Wake-on-LAN") { showPowerMenuSheet() },
            Triple("TV Sleep Timer", sleepHint) { showSleepTimerSheet() },
            Triple("TV Diagnostic Health Report Exporter", "Export a single-page privacy-scrubbed Markdown/Text TV health dossier") { showDiagnosticReportExporterSheet() },
            Triple("About & In-App Updates", updateHint) { openAbout() }
        ),
        highlightLastIfUpdate = true
    )

    // Live 1s TV polling loop (Now Playing & Volume refreshed every 2 ticks)
    var previous: DeviceReading? = null
    var previousAt = 0L
    var pollTick = 0
    watch {
        val snapshot = withContext(Dispatchers.IO) { tv.details() }
        val mediaState = if (pollTick % 2 == 0) {
            withContext(Dispatchers.IO) { runCatching { tv.readNowPlayingAndVolume() }.getOrNull() }
        } else null
        pollTick++
        mediaState?.let(nowPlayingHolder.update)
        val now = SystemClock.elapsedRealtime()
        val total = snapshot.diskTotal
        val free = snapshot.diskFree
        storageText.text = if (total != null && free != null) "${formatBytes(free)} free of ${formatBytes(total)}" else "—"
        bar.progress = snapshot.diskUsage ?: 0
        cpuVal.text = percent(snapshot.cpuUsage(previous))
        cpuSub.text = if (snapshot.cpuCores.isNotEmpty()) "${snapshot.cpuCores.size} cores" else "Processor"

        val ramTotal = snapshot.ramTotal
        val ramAvail = snapshot.ramAvailable
        if (ramTotal != null && ramAvail != null) {
            val used = (ramTotal - ramAvail).coerceAtLeast(0)
            ramVal.text = formatBytes(used)
            ramSub.text = "${percent(snapshot.ramUsage)} of ${formatBytes(ramTotal)}"
        } else {
            ramVal.text = percent(snapshot.ramUsage)
        }

        val old = previous
        if (old != null && now > previousAt) {
            val incoming = snapshot.received
            val outgoing = snapshot.transmitted
            val previousRx = old.received
            val previousTx = old.transmitted
            if (incoming != null && outgoing != null && previousRx != null && previousTx != null &&
                incoming >= previousRx && outgoing >= previousTx) {
                val bps = (incoming - previousRx + outgoing - previousTx) * 1000 / (now - previousAt)
                netVal.text = "${formatBytes(bps)}/s"
                netSub.text = "Live traffic"
            }
        }
        previous = snapshot
        previousAt = now
    }
}

private fun BridgeActivity.connectButton() = row().apply {
    gravity = Gravity.CENTER
    background = interactiveBackground(
        card(accentStrong, 15, false).apply {
            if (dark) setStroke(px(1), accent)
        },
        focusFill = accentStrong,
        radius = 15
    )
    addView(Glyph(this@connectButton, Mark.TV, onAccent), LinearLayout.LayoutParams(px(22), px(22)))
    addView(text(getString(R.string.action_connect_tv), 16, onAccent, true), LinearLayout.LayoutParams(BridgeActivity.WRAP, BridgeActivity.WRAP).apply {
        marginStart = px(10)
    })
    contentDescription = getString(R.string.action_connect_tv)
    isClickable = true
    isFocusable = true
    setOnClickListener { connectionPicker() }
}
