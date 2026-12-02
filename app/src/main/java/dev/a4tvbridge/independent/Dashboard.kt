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
            setImageResource(appLogoRes())
            contentDescription = getString(R.string.app_name)
        }, LinearLayout.LayoutParams(px(88), px(88)).apply { marginStart = px(8) })
        content.addView(welcome, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(14) })
        content.addView(connectButton(), LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(14) })

        addAppLogoGallerySection(content)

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

    val storageContainer = column().apply {
        background = RippleDrawable(ColorStateList.valueOf(ripple), null, card(radius = 10))
        setPadding(px(4), px(6), px(4), px(4))
        isClickable = true
        isFocusable = true
        contentDescription = "TV Storage — tap to free up space"
        setOnClickListener { show(Panel.SPACE) }
    }
    val storageRow = row()
    val storageText = text("—", 12, if (dark) 0xFFCBD5E1.toInt() else ink).apply {
        typeface = monoTypeface
    }
    storageRow.addView(text("TV Storage", 12, muted, true), LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f))
    storageRow.addView(storageText)
    storageContainer.addView(storageRow, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP))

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
    storageContainer.addView(bar, LinearLayout.LayoutParams(BridgeActivity.MATCH, px(9)).apply { topMargin = px(7) })
    tvCard.addView(storageContainer, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { topMargin = px(10) })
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

    // 2c. FAVOURITES (User-pinned individual features with Star Icon)
    addFavouritesSection()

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

    // 4. ESSENTIAL HUBS (Clean, focused parent-option list; specialized tools live inside their parent hubs)
    val updateHint = availableUpdate?.let { "Update ${it.tagName} available" }
        ?: "Up to date · v${BuildConfig.VERSION_NAME}"

    data class EssentialHub(
        val title: String,
        val subtitle: String,
        val icon: Mark,
        val highlight: Boolean = false,
        val action: () -> Unit
    )

    val essentialHubs = listOf(
        EssentialHub(
            "Screensaver & Display",
            "Aerial Views, resolution, HDR & screen calibration",
            Mark.DISPLAY
        ) { show(Panel.DISPLAY) },
        EssentialHub(
            "Bluetooth & Audio",
            "Headphones, Late-Night mode, lip-sync & codecs",
            Mark.HEADPHONES
        ) { showBluetoothAudioSheet() },
        EssentialHub(
            "File Manager & Send Files",
            "Browse /sdcard, USB drives & push files over Wi-Fi",
            Mark.FOLDER
        ) { show(Panel.FILES) },
        EssentialHub(
            "Free Up Space & Cache Cleaner",
            "Clear app caches, media thumbnails & leftover APKs",
            Mark.STORAGE
        ) { show(Panel.SPACE) },
        EssentialHub(
            "Block Ads & Network Tools",
            "Private DNS ad-block, Wi-Fi, VPN & speed test",
            Mark.SHIELD
        ) { showDnsOptions() },
        EssentialHub(
            "App Usage & Screen Time",
            "Watch time, launch frequency & activity charts",
            Mark.CHART
        ) { show(Panel.USAGE) },
        EssentialHub(
            "Backup, Restore & Switch TV",
            "Export setup to JSON or switch between saved TVs",
            Mark.DOCUMENT
        ) { show(Panel.BACKUP) },
        EssentialHub(
            "About & In-App Updates",
            updateHint,
            Mark.INFO,
            highlight = availableUpdate != null
        ) { openAbout() }
    )

    content.addView(sectionLabel("Essential tools", "All Tools") { show(Panel.CARE) },
        LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { topMargin = px(4); bottomMargin = px(8) })
    val hubsCard = outlinedCard(field, radius = 18, stroke = 1).apply {
        setPadding(0, px(4), 0, px(4))
    }
    essentialHubs.forEachIndexed { idx, hub ->
        val itemRow = row().apply {
            background = RippleDrawable(ColorStateList.valueOf(ripple), null, card(radius = 12))
            minimumHeight = px(58)
            setPadding(px(14), px(11), px(14), px(11))
            val iconBox = FrameLayout(this@dashboard).apply {
                background = card(if (dark) surfaceElevated else tint, 11, outlined = false).apply {
                    setStroke(px(1), if (hub.highlight) accent else edge)
                }
                addView(Glyph(this@dashboard, hub.icon, accent, 17),
                    FrameLayout.LayoutParams(px(19), px(19), Gravity.CENTER))
            }
            addView(iconBox, LinearLayout.LayoutParams(px(36), px(36)).apply { marginEnd = px(12) })
            val textCol = column().apply {
                addView(text(hub.title, 15, bold = true))
                addView(text(hub.subtitle, 12, if (hub.highlight) accent else muted).apply {
                    setPadding(0, px(2), 0, 0)
                })
            }
            addView(textCol, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f))
            addView(text("›", 20, dim, bold = true))
            isClickable = true
            isFocusable = true
            contentDescription = hub.title
            setOnClickListener { hub.action() }
        }
        hubsCard.addView(itemRow, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP))
        if (idx < essentialHubs.lastIndex) {
            hubsCard.addView(rule(), LinearLayout.LayoutParams(BridgeActivity.MATCH, px(1)).apply {
                marginStart = px(62)
                marginEnd = px(16)
            })
        }
    }
    content.addView(hubsCard, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(12) })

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

internal fun BridgeActivity.addFavouritesSection() {
    val favourites = resolveFavouriteFeatures()

    val headerRow = row().apply {
        setPadding(px(2), 0, px(2), 0)
        addView(
            Glyph(this@addFavouritesSection, Mark.STAR, orange, 15),
            LinearLayout.LayoutParams(px(16), px(16)).apply { marginEnd = px(6) }
        )
        addView(text("FAVOURITES", 11, dim, bold = true).apply {
            letterSpacing = 0.08f
        }, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f))
        val actionLabel = if (favourites.isEmpty()) "+ Add Features" else "+ Add / Edit (${favourites.size})"
        addView(text(actionLabel, 12, accent, bold = true).apply {
            background = RippleDrawable(ColorStateList.valueOf(ripple), null, card(radius = 8))
            setPadding(px(8), px(4), px(8), px(4))
            isClickable = true
            isFocusable = true
            contentDescription = "Manage Favourite features"
            setOnClickListener { showManageFavouritesSheet { refresh() } }
        })
    }
    content.addView(headerRow, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
        bottomMargin = px(8)
    })

    if (favourites.isEmpty()) {
        val emptyRow = row().apply {
            background = interactiveBackground(card(field, 18, outlined = true), radius = 18)
            minimumHeight = px(60)
            setPadding(px(14), px(12), px(12), px(12))
            isClickable = true
            isFocusable = true
            contentDescription = "Add individual features to Favourites"
            setOnClickListener { showManageFavouritesSheet { refresh() } }
        }
        val starBadge = FrameLayout(this).apply {
            background = card(warningBg, 11, outlined = false).apply { setStroke(px(1), orange) }
            addView(
                Glyph(this@addFavouritesSection, Mark.STAR, orange, 18),
                FrameLayout.LayoutParams(px(20), px(20), Gravity.CENTER)
            )
        }
        emptyRow.addView(starBadge, LinearLayout.LayoutParams(px(36), px(36)).apply { marginEnd = px(12) })
        val copyCol = column().apply {
            addView(text("Pin your favourite features", 14, ink, bold = true))
            addView(text("Add any individual tool or macro for 1-tap Home access", 12, muted).apply {
                setPadding(0, px(2), 0, 0)
            })
        }
        emptyRow.addView(copyCol, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f).apply { marginEnd = px(8) })
        val addPill = row().apply {
            gravity = Gravity.CENTER
            background = card(warningBg, 10, outlined = false).apply { setStroke(px(1), orange) }
            minimumHeight = px(34)
            setPadding(px(10), px(5), px(10), px(5))
            addView(
                Glyph(this@addFavouritesSection, Mark.STAR, orange, 13),
                LinearLayout.LayoutParams(px(13), px(13)).apply { marginEnd = px(4) }
            )
            addView(text("+ Add", 12, orange, bold = true))
        }
        emptyRow.addView(addPill)
        content.addView(emptyRow, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
            bottomMargin = px(14)
        })
        return
    }

    val favCard = outlinedCard(field, radius = 18, stroke = 1).apply {
        setPadding(0, px(4), 0, px(4))
    }
    favourites.forEachIndexed { idx, item ->
        val itemRow = row().apply {
            background = RippleDrawable(ColorStateList.valueOf(ripple), null, card(radius = 12))
            minimumHeight = px(58)
            setPadding(px(14), px(10), px(12), px(10))
            isClickable = true
            isFocusable = true
            contentDescription = item.title
            setOnClickListener { item.onRun() }
            setOnLongClickListener {
                showManageFavouritesSheet { refresh() }
                true
            }
        }
        val iconBox = FrameLayout(this).apply {
            background = card(if (dark) surfaceElevated else tint, 11, outlined = false).apply {
                setStroke(px(1), edge)
            }
            addView(
                Glyph(this@addFavouritesSection, item.icon, accent, 17),
                FrameLayout.LayoutParams(px(19), px(19), Gravity.CENTER)
            )
        }
        itemRow.addView(iconBox, LinearLayout.LayoutParams(px(36), px(36)).apply { marginEnd = px(12) })
        val textCol = column().apply {
            addView(text(item.title, 15, bold = true).apply {
                isSingleLine = true
                ellipsize = android.text.TextUtils.TruncateAt.END
            })
            addView(text(item.subtitle, 12, muted).apply {
                setPadding(0, px(2), 0, 0)
                isSingleLine = true
                ellipsize = android.text.TextUtils.TruncateAt.END
            })
        }
        itemRow.addView(textCol, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f).apply { marginEnd = px(8) })

        val starBtn = FrameLayout(this).apply {
            background = interactiveBackground(
                card(warningBg, 10, outlined = false).apply { setStroke(px(1), orange) },
                focusFill = warningBg,
                radius = 10
            )
            isClickable = true
            isFocusable = true
            contentDescription = "Remove ${item.title} from Favourites"
            addView(
                Glyph(this@addFavouritesSection, Mark.STAR, orange, 15),
                FrameLayout.LayoutParams(px(16), px(16), Gravity.CENTER)
            )
            setOnClickListener {
                toggleFavouriteFeature(item.id)
                report("Removed \"${item.title}\" from Favourites.", NoticeTone.INFO)
                refresh()
            }
        }
        itemRow.addView(starBtn, LinearLayout.LayoutParams(px(34), px(34)).apply { marginEnd = px(8) })
        itemRow.addView(text("›", 20, dim, bold = true))

        favCard.addView(itemRow, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP))
        if (idx < favourites.lastIndex) {
            favCard.addView(rule(), LinearLayout.LayoutParams(BridgeActivity.MATCH, px(1)).apply {
                marginStart = px(62)
                marginEnd = px(16)
            })
        }
    }
    content.addView(favCard, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
        bottomMargin = px(14)
    })
}

private fun BridgeActivity.connectButton() = row().apply {
    gravity = Gravity.CENTER
    minimumHeight = px(56)
    setPadding(px(20), px(15), px(20), px(15))
    background = interactiveBackground(
        card(accentStrong, 18, false).apply {
            if (dark) setStroke(px(1), accent)
        },
        focusFill = accentStrong,
        radius = 18
    )
    addView(Glyph(this@connectButton, Mark.TV, onAccent, 20), LinearLayout.LayoutParams(px(22), px(22)))
    addView(text(getString(R.string.action_connect_tv), 16, onAccent, true), LinearLayout.LayoutParams(BridgeActivity.WRAP, BridgeActivity.WRAP).apply {
        marginStart = px(10)
    })
    contentDescription = getString(R.string.action_connect_tv)
    isClickable = true
    isFocusable = true
    setOnClickListener { connectionPicker() }
}
