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
    val id: String,
    val title: String,
    val subtitle: String,
    val status: String,
    val icon: Mark,
    val accentColor: Int,
    val badgeFill: Int,
    val locked: Boolean = false,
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
        content.addView(connectButton(), LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(10) })
        content.addView(bluetoothConnectButton(), LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(8) })
        val dualTip = row().apply {
            background = card(if (dark) surfaceElevated else tint, 12, outlined = false).apply {
                setStroke(px(1), edge)
            }
            setPadding(px(12), px(9), px(12), px(9))
            addView(
                Glyph(this@dashboard, Mark.INFO, accent, 15),
                LinearLayout.LayoutParams(px(16), px(16)).apply { marginEnd = px(8) }
            )
            addView(
                text(
                    "Tip: For all features to work together, connect both Wi-Fi / ADB & Bluetooth.",
                    12,
                    muted
                ).apply {
                    setLineSpacing(px(2).toFloat(), 1f)
                },
                LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f)
            )
        }
        content.addView(dualTip, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(14) })

        // 1-Tap Quick Reconnect for Saved TVs
        val savedTvs = TvDirectory(this).saved()
        if (savedTvs.isNotEmpty()) {
            val savedHeader = row().apply {
                addView(text("SAVED TVS · 1-TAP RECONNECT", 11, dim, bold = true).apply {
                    letterSpacing = 0.08f
                    isSingleLine = true
                    maxLines = 1
                    ellipsize = android.text.TextUtils.TruncateAt.END
                }, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f).apply { marginEnd = px(6) })
                addView(text("Swipe left to delete", 11, dim).apply {
                    isSingleLine = true
                    maxLines = 1
                    ellipsize = android.text.TextUtils.TruncateAt.END
                })
            }
            content.addView(savedHeader,
                LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(8) })
            var activeSwipeRow: SwipeDeleteRevealRow? = null
            val compactSavedRow = resources.configuration.screenWidthDp < 365 || resources.configuration.fontScale > 1.15f
            savedTvs.forEachIndexed { idx, saved ->
                val iconBox = FrameLayout(this).apply {
                    background = card(tint, 11, outlined = false).apply { setStroke(px(1), accent) }
                    addView(Glyph(this@dashboard, Mark.TV, accent, 18),
                        FrameLayout.LayoutParams(px(20), px(20), Gravity.CENTER))
                }
                val copy = column().apply {
                    addView(text(saved.model, 15, bold = true).apply {
                        isSingleLine = true
                        maxLines = 1
                        ellipsize = android.text.TextUtils.TruncateAt.END
                    })
                    val savedMeta = if (saved.mac != null) "${saved.address} · WoL" else "${saved.address} · Saved"
                    addView(text(savedMeta, 11, muted).apply {
                        typeface = monoTypeface
                        setPadding(0, px(2), 0, 0)
                        isSingleLine = true
                        maxLines = 1
                        ellipsize = android.text.TextUtils.TruncateAt.END
                    })
                }
                val wakeBtn = text("Wake", 12, green, bold = true).apply {
                    background = interactiveBackground(
                        card(greenBg, 12, outlined = false).apply { setStroke(px(1), greenStroke) },
                        focusFill = greenBg,
                        radius = 12
                    )
                    minHeight = px(40)
                    minimumHeight = px(40)
                    gravity = Gravity.CENTER
                    isSingleLine = true
                    maxLines = 1
                    ellipsize = android.text.TextUtils.TruncateAt.END
                    setPadding(px(11), px(6), px(11), px(6))
                    isClickable = true
                    isFocusable = true
                    isLongClickable = true
                    contentDescription = "Wake ${saved.model} via Wake-on-LAN"
                    setOnClickListener { wakeSavedTv(saved) }
                    setOnLongClickListener {
                        showWakeMacSheet(saved, sendAfterSave = false)
                        true
                    }
                }
                val connectPill = text("Connect", 12, onAccent, bold = true).apply {
                    background = card(accentStrong, 12, outlined = false).apply {
                        if (dark) setStroke(px(1), accent)
                    }
                    minHeight = px(40)
                    minimumHeight = px(40)
                    gravity = Gravity.CENTER
                    isSingleLine = true
                    maxLines = 1
                    ellipsize = android.text.TextUtils.TruncateAt.END
                    setPadding(px(12), px(6), px(12), px(6))
                }
                val savedRow = if (compactSavedRow) {
                    column().apply {
                        background = interactiveBackground(card(field, 18, outlined = true), radius = 18)
                        setPadding(px(14), px(11), px(12), px(11))
                        isClickable = true
                        isFocusable = true
                        contentDescription = "Reconnect to ${saved.model}"
                        setOnClickListener { connect(saved.address) }
                        val infoStrip = row().apply {
                            gravity = Gravity.CENTER_VERTICAL
                            addView(iconBox, LinearLayout.LayoutParams(px(36), px(36)).apply { marginEnd = px(12) })
                            addView(copy, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f))
                        }
                        addView(infoStrip, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(8) })
                        val actionStrip = row().apply {
                            addView(wakeBtn, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f).apply { marginEnd = px(6) })
                            addView(connectPill, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f))
                        }
                        addView(actionStrip, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP))
                    }
                } else {
                    row().apply {
                        background = interactiveBackground(card(field, 18, outlined = true), radius = 18)
                        minimumHeight = px(62)
                        setPadding(px(14), px(11), px(12), px(11))
                        isClickable = true
                        isFocusable = true
                        contentDescription = "Reconnect to ${saved.model}"
                        setOnClickListener { connect(saved.address) }
                        addView(iconBox, LinearLayout.LayoutParams(px(36), px(36)).apply { marginEnd = px(12) })
                        addView(copy, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f).apply { marginEnd = px(8) })
                        addView(wakeBtn, LinearLayout.LayoutParams(BridgeActivity.WRAP, BridgeActivity.WRAP).apply { marginEnd = px(6) })
                        addView(connectPill, LinearLayout.LayoutParams(BridgeActivity.WRAP, BridgeActivity.WRAP))
                    }
                }
                val swipeWrapper = swipeToDeleteCard(
                    foreground = savedRow,
                    cornerRadiusDp = 18,
                    deleteDescription = "Delete ${saved.model}",
                    onRevealStart = { opened ->
                        if (activeSwipeRow != null && activeSwipeRow !== opened) {
                            activeSwipeRow?.close(animated = true)
                        }
                        activeSwipeRow = opened
                    }
                ) {
                    TvDirectory(this).forget(saved.address)
                    TvRemoteWidgetProvider.refreshAll(this)
                    report("Removed ${saved.model} from saved TVs.", NoticeTone.INFO)
                    refresh()
                }
                content.addView(swipeWrapper, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
                    bottomMargin = px(if (idx == savedTvs.lastIndex) 14 else 8)
                })
            }
        }

        if (isLiteMode()) {
            tiles(content, 1,
                Tile("ADB Debugging Guide", Mark.INFO, "4-step setup for Google TV, Android TV, Fire TV & Xiaomi") {
                    show(Panel.ADB_GUIDE)
                }
            )
        } else {
            tiles(content, 1,
                Tile("Wireless ADB Auto-Heal & Port Recovery", Mark.WIFI, "Recover rotated Android 11–14+ Wireless Debugging ports automatically") {
                    showAdbAutoHealSheet()
                },
                Tile("ADB Debugging Guide", Mark.INFO, "4-step setup for Google TV, Android TV, Fire TV & Xiaomi") {
                    show(Panel.ADB_GUIDE)
                }
            )
        }

        // Ergonomic floating bottom-center circular Connect button anchored in the thumb zone
        val lastHost = preferences.getString("host", null)
        val lastPort = preferences.getString("port", null)?.toIntOrNull()
        val primarySavedTv = savedTvs.firstOrNull {
            it.address.host == lastHost && (lastPort == null || it.address.port == lastPort)
        } ?: savedTvs.firstOrNull()
        content.setPadding(0, px(6), 0, px(164))
        screenBody.addView(
            thumbConnectOrb(primarySavedTv),
            FrameLayout.LayoutParams(
                BridgeActivity.WRAP,
                BridgeActivity.WRAP,
                Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            ).apply {
                bottomMargin = px(10)
            }
        )
        return
    }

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

    val stackLinkRow = resources.configuration.screenWidthDp < 350 || resources.configuration.fontScale > 1.15f
    val linkRow = (if (stackLinkRow) column() else row()).apply {
        if (!stackLinkRow) gravity = Gravity.CENTER_VERTICAL
        setPadding(0, px(8), 0, px(2))
    }
    val addrView = text("${tv.address} · ADB", 12, accent).apply {
        typeface = monoTypeface
        isSingleLine = true
        maxLines = 1
        ellipsize = android.text.TextUtils.TruncateAt.END
    }
    val btHeroBadge = text("", 11, accent, bold = true).apply {
        gravity = Gravity.CENTER
        isSingleLine = true
        maxLines = 1
        ellipsize = android.text.TextUtils.TruncateAt.END
        minHeight = px(28)
        setPadding(px(10), px(4), px(10), px(4))
        isClickable = true
        isFocusable = true
        contentDescription = "Configure Hybrid Dual Connectivity (Bluetooth HID + Wi-Fi)"
        setOnClickListener { showBluetoothHidSheet() }
    }
    fun syncBtHeroBadge() {
        val btActive = BluetoothHidController.isReadyForFastInput(this)
        btHeroBadge.text = if (btActive) "Bluetooth + Wi-Fi" else "+Bluetooth Fast"
        btHeroBadge.setTextColor(if (btActive) green else accent)
        btHeroBadge.background = interactiveBackground(
            card(if (btActive) greenBg else tint, 10, outlined = false).apply {
                setStroke(px(1), if (btActive) greenStroke else accent)
            },
            radius = 10
        )
    }
    syncBtHeroBadge()
    val btDashListener: (BtHidStatusSnapshot) -> Unit = {
        runOnUiThread {
            if (!isFinishing && !isDestroyed) syncBtHeroBadge()
        }
    }
    btHeroBadge.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
        override fun onViewAttachedToWindow(v: View) {
            BluetoothHidController.addListener(btDashListener)
            syncBtHeroBadge()
        }
        override fun onViewDetachedFromWindow(v: View) {
            BluetoothHidController.removeListener(btDashListener)
        }
    })
    if (stackLinkRow) {
        linkRow.addView(addrView, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(6) })
        linkRow.addView(btHeroBadge, LinearLayout.LayoutParams(BridgeActivity.WRAP, BridgeActivity.WRAP))
    } else {
        linkRow.addView(addrView, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f).apply { marginEnd = px(8) })
        linkRow.addView(btHeroBadge, LinearLayout.LayoutParams(BridgeActivity.WRAP, BridgeActivity.WRAP))
    }
    tvCard.addView(linkRow, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP))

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

    // 2. LIVE TV METRICS (3 accent-dotted cards — available in both Lite & Advanced with On/Off dropdown toggle)
    var metricsOn = liveMetricsEnabled()
    val metricsHeaderRow = row().apply {
        gravity = Gravity.CENTER_VERTICAL
        setPadding(px(2), 0, px(2), 0)
    }
    metricsHeaderRow.addView(text("LIVE TV METRICS", 11, dim, bold = true).apply {
        letterSpacing = 0.08f
        isSingleLine = true
        maxLines = 1
        ellipsize = android.text.TextUtils.TruncateAt.END
    }, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f).apply { marginEnd = px(6) })

    val metricsToggleDot = View(this)
    val metricsToggleLabel = text("", 11, green, bold = true).apply {
        isSingleLine = true
        maxLines = 1
        ellipsize = android.text.TextUtils.TruncateAt.END
    }
    val metricsTogglePill = row().apply {
        gravity = Gravity.CENTER_VERTICAL
        minimumHeight = px(32)
        setPadding(px(9), px(4), px(9), px(4))
        isClickable = true
        isFocusable = true
        addView(metricsToggleDot, LinearLayout.LayoutParams(px(6), px(6)).apply { marginEnd = px(5) })
        addView(metricsToggleLabel)
    }
    metricsHeaderRow.addView(metricsTogglePill, LinearLayout.LayoutParams(BridgeActivity.WRAP, BridgeActivity.WRAP).apply {
        marginEnd = px(6)
    })
    metricsHeaderRow.addView(text("Device Info ›", 12, accent, bold = true).apply {
        background = RippleDrawable(ColorStateList.valueOf(ripple), null, card(radius = 8))
        setPadding(px(6), px(4), px(6), px(4))
        isSingleLine = true
        maxLines = 1
        ellipsize = android.text.TextUtils.TruncateAt.END
        isClickable = true
        isFocusable = true
        contentDescription = "Device Info"
        setOnClickListener { show(Panel.INFO) }
    })
    content.addView(metricsHeaderRow, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
        bottomMargin = px(6)
    })

    val monitors = equalHeightRow()
    fun metricCard(label: String, dotColor: Int, initialSub: String, isLast: Boolean = false): Pair<TextView, TextView> {
        val screenW = resources.configuration.screenWidthDp
        val compactMetrics = screenW < 360
        val padH = px(if (compactMetrics) 8 else 12)
        val box = outlinedCard(field, radius = 16, stroke = 1).apply {
            background = interactiveBackground(card(field, 16, outlined = true), radius = 16)
            setPadding(padH, px(11), padH, px(11))
            isClickable = true
            isFocusable = true
            contentDescription = "$label live metric — open Device Info"
            setOnClickListener { show(Panel.INFO) }
        }
        val titleRow = row()
        val dot = View(this).apply { background = rounded(dotColor, 8) }
        titleRow.addView(dot, LinearLayout.LayoutParams(px(7), px(7)).apply { marginEnd = px(if (compactMetrics) 4 else 6) })
        titleRow.addView(text(label, if (compactMetrics) 10 else 12, muted, true).apply {
            isSingleLine = true
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
        }, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f))
        box.addView(titleRow)

        val value = text("—", if (compactMetrics) 16 else 20, bold = true).apply {
            setPadding(0, px(7), 0, 0)
            isSingleLine = true
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
        }
        val sub = text(initialSub, 11, dim).apply {
            setPadding(0, px(4), 0, 0)
            isSingleLine = true
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
        }
        box.addView(value)
        box.addView(sub)
        monitors.addView(box, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f).apply {
            if (!isLast) marginEnd = px(if (compactMetrics) 6 else 8)
        })
        return value to sub
    }
    val (cpuVal, cpuSub) = metricCard("CPU", accentBright, "Reading…")
    val (ramVal, ramSub) = metricCard("Memory", purple, "Reading…")
    val (netVal, netSub) = metricCard("Network", green, "Live rate", isLast = true)
    content.addView(monitors, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
        bottomMargin = px(14)
    })

    // 2b. LIVE NOW PLAYING & TV VOLUME SLIDER
    content.addView(sectionLabel("Now playing & volume", "HDMI") { showHdmiInputSwitcherSheet() },
        LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(6) })
    val nowPlayingHolder = createNowPlayingVolumeCard()
    content.addView(nowPlayingHolder.root, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
        bottomMargin = px(18)
    })

    // 3. QUICK ACTIONS (customizable Add / Remove in both Lite & Advanced modes)
    val selectedQuickActionIds = loadQuickActionFeatureIds()
    val quickHeaderRow = row().apply {
        setPadding(px(2), 0, px(2), 0)
        addView(text("QUICK ACTIONS", 11, dim, bold = true).apply {
            letterSpacing = 0.08f
        }, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f))
        addView(text("+ Add / Remove (${selectedQuickActionIds.size})", 12, accent, bold = true).apply {
            background = RippleDrawable(ColorStateList.valueOf(ripple), null, card(radius = 8))
            setPadding(px(8), px(4), px(8), px(4))
            isClickable = true
            isFocusable = true
            contentDescription = "Add or remove Quick Actions"
            setOnClickListener { showManageQuickActionsSheet { refresh() } }
        }, LinearLayout.LayoutParams(BridgeActivity.WRAP, BridgeActivity.WRAP).apply { marginEnd = px(6) })
        addView(text("All Tools ›", 12, accent, bold = true).apply {
            background = RippleDrawable(ColorStateList.valueOf(ripple), null, card(radius = 8))
            setPadding(px(6), px(4), px(6), px(4))
            isClickable = true
            isFocusable = true
            contentDescription = "All Tools"
            setOnClickListener { show(Panel.CARE) }
        })
    }
    content.addView(quickHeaderRow,
        LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(8) })

    val savedOffCount = savedChanges(tv).size
    val updateHint = availableUpdate?.let { "Update ${it.tagName} available" }
        ?: "Up to date · v${BuildConfig.VERSION_NAME}"
    val purpleFill = if (dark) 0xFF1C1436.toInt() else 0xFFF3E8FF.toInt()
    val defaultCardById = mapOf(
        "tool_cleanup" to QuickCardSpec(
            "tool_cleanup",
            "Clean Up TV",
            "$CLEAN_YOUR_TV_LIST_COUNT CleanYourTV lists",
            if (savedOffCount > 0) "$savedOffCount apps cleaned" else "Auto-match & guards",
            Mark.CLEAN,
            accentBright,
            tint
        ) { show(Panel.CLEAN) },
        "tool_check" to QuickCardSpec(
            "tool_check",
            "Check my TV",
            "Verify drift & reboot",
            if (savedOffCount > 0) "Verify $savedOffCount off" else "Run health check",
            Mark.CHECK,
            greenStroke,
            greenBg
        ) { show(Panel.CHECK) },
        "tool_install" to QuickCardSpec(
            "tool_install",
            "1-Click Apps",
            "Verified GitHub APKs",
            "SmartTube, Moonlight…",
            Mark.DOWNLOAD,
            purple,
            purpleFill
        ) { show(Panel.INSTALL) },
        "tool_home" to QuickCardSpec(
            "tool_home",
            "Home & Themes",
            "Launchers & 1080p",
            "4 clean-room themes",
            Mark.HOME,
            orange,
            warningBg
        ) { show(Panel.HOME) },
        "tool_space" to QuickCardSpec(
            "tool_space",
            "Free Up Space",
            "Cache & leftover APKs",
            "Clear caches & thumbnails",
            Mark.STORAGE,
            accentBright,
            tint
        ) { show(Panel.SPACE) },
        "tool_dns" to QuickCardSpec(
            "tool_dns",
            "Block Ads & Network",
            "Private DNS & Wi-Fi tools",
            "Ad-block, VPN & speed test",
            Mark.SHIELD,
            greenStroke,
            greenBg
        ) { showDnsOptions() },
        "tool_usage" to QuickCardSpec(
            "tool_usage",
            "App Usage",
            "Screen time & activity",
            "Watch time & launch charts",
            Mark.CHART,
            purple,
            purpleFill
        ) { show(Panel.USAGE) },
        "tool_backup" to QuickCardSpec(
            "tool_backup",
            "Backup & Switch TV",
            "Export setup to JSON",
            "Restore or switch saved TVs",
            Mark.DOCUMENT,
            orange,
            warningBg
        ) { show(Panel.BACKUP) }
    )
    val paletteCycle = listOf(
        accentBright to tint,
        greenStroke to greenBg,
        purple to purpleFill,
        orange to warningBg
    )
    val catalogById = buildGlobalSearchCatalog {}.associateBy { it.id }
    val userQuickCards = selectedQuickActionIds.mapIndexedNotNull { index, featureId ->
        val compat = featureForSearchId(featureId)?.let(tv::compatFor)
        val compatColor = when (compat?.tone) {
            CompatTone.ROOT_ONLY, CompatTone.PARTIAL -> orange
            CompatTone.UNSUPPORTED -> dangerInk
            CompatTone.INFO -> accent
            else -> null
        }
        val baseDefault = defaultCardById[featureId]
        if (baseDefault != null) {
            val badgeText = compat?.badge?.takeIf { it.isNotBlank() }
            if (badgeText != null && compatColor != null) {
                baseDefault.copy(status = badgeText, accentColor = compatColor)
            } else {
                baseDefault
            }
        } else {
            catalogById[featureId]?.let { item ->
                val (accColor, bgFill) = paletteCycle[index % paletteCycle.size]
                val statusText = compat?.badge ?: when (item.kind) {
                    SearchResultKind.ROUTINE -> "1-tap macro"
                    SearchResultKind.TV_APP -> "Launch TV app"
                    SearchResultKind.TOOL -> "Open tool"
                }
                QuickCardSpec(
                    id = item.id,
                    title = item.title,
                    subtitle = item.subtitle,
                    status = statusText,
                    icon = item.icon,
                    accentColor = compatColor ?: accColor,
                    badgeFill = bgFill,
                    locked = false,
                    action = item.onRun
                )
            }
        }
    }
    val aboutCard = QuickCardSpec(
        id = "builtin_about_updates",
        title = "About & Updates",
        subtitle = "App info & releases",
        status = updateHint,
        icon = Mark.INFO,
        accentColor = accentBright,
        badgeFill = tint,
        locked = true
    ) { openAbout() }

    val quickCards = userQuickCards + aboutCard

    val quickCols = if (resources.configuration.screenWidthDp < 320 || resources.configuration.fontScale > 1.25f) 1 else 2
    for (pair in quickCards.chunked(quickCols)) {
        val gridRow = equalHeightRow()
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
                addView(text(item.title, 15, bold = true).apply {
                    isSingleLine = true
                    ellipsize = android.text.TextUtils.TruncateAt.END
                })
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
                if (!item.locked) {
                    setOnLongClickListener {
                        showManageQuickActionsSheet { refresh() }
                        true
                    }
                }
            }
            gridRow.addView(cardView, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f).apply {
                if (idx > 0) marginStart = px(10)
            })
        }
        content.addView(gridRow, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(10) })
    }

    // Live TV polling loop (single batched round-trip when metrics are On; pauses background telemetry when Off)
    var previous: DeviceReading? = null
    var previousAt = 0L
    var pollTick = 0
    var initialStorageLoaded = false

    fun applyMetricsSnapshot(snapshot: DeviceReading) {
        val now = SystemClock.elapsedRealtime()
        val total = snapshot.diskTotal
        val free = snapshot.diskFree
        storageText.text = if (total != null && free != null) "${formatBytes(free)} free of ${formatBytes(total)}" else "—"
        bar.progress = snapshot.diskUsage ?: 0
        initialStorageLoaded = true

        if (metricsOn) {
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

    fun syncMetricsToggleUi() {
        monitors.visibility = if (metricsOn) View.VISIBLE else View.GONE
        (metricsHeaderRow.layoutParams as? LinearLayout.LayoutParams)?.let { lp ->
            lp.bottomMargin = px(if (metricsOn) 6 else 14)
            metricsHeaderRow.layoutParams = lp
        }
        metricsToggleDot.background = rounded(if (metricsOn) green else muted, 6)
        metricsToggleLabel.text = if (metricsOn) "On ▾" else "Off · Low Latency ▸"
        metricsToggleLabel.setTextColor(if (metricsOn) green else muted)
        metricsTogglePill.background = interactiveBackground(
            if (metricsOn) {
                card(greenBg, 10, outlined = false).apply { setStroke(px(1), greenStroke) }
            } else {
                card(field, 10, outlined = true)
            },
            radius = 10
        )
        metricsTogglePill.contentDescription = if (metricsOn) {
            "Turn Off Live TV Metrics"
        } else {
            "Turn On Live TV Metrics"
        }
    }

    metricsTogglePill.setOnClickListener {
        metricsOn = !metricsOn
        setLiveMetricsEnabled(metricsOn)
        previous = null
        previousAt = 0L
        syncMetricsToggleUi()
        if (metricsOn) {
            cpuSub.text = "Reading…"
            ramSub.text = "Reading…"
            netSub.text = "Live rate"
            tvTask({ details() }) { snapshot -> applyMetricsSnapshot(snapshot) }
            report("Live TV Metrics turned On.", NoticeTone.INFO)
        } else {
            report("Live TV Metrics paused for lower ADB latency.", NoticeTone.SUCCESS)
        }
    }
    syncMetricsToggleUi()

    watch(intervalMs = 2_500L) {
        val readMetrics = metricsOn || !initialStorageLoaded
        val readMedia = pollTick % 2 == 0
        val (snapshot, mediaState) = withContext(Dispatchers.IO) {
            when {
                readMetrics && readMedia -> {
                    val (d, m) = tv.detailsAndNowPlaying()
                    d to m
                }
                readMetrics -> tv.details() to null
                readMedia -> null to runCatching { tv.readNowPlayingAndVolume() }.getOrNull()
                else -> null to null
            }
        }
        pollTick++
        mediaState?.let(nowPlayingHolder.update)
        if (snapshot != null) {
            applyMetricsSnapshot(snapshot)
        }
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
    gravity = Gravity.CENTER_VERTICAL
    minimumHeight = px(64)
    setPadding(px(16), px(12), px(14), px(12))
    background = interactiveBackground(
        card(accentStrong, 18, false).apply {
            if (dark) setStroke(px(1), accent)
        },
        focusFill = accentStrong,
        radius = 18
    )
    val iconBadge = FrameLayout(this@connectButton).apply {
        background = rounded(0x24FFFFFF, 11)
        addView(Glyph(this@connectButton, Mark.TV, onAccent, 20), FrameLayout.LayoutParams(px(22), px(22), Gravity.CENTER))
    }
    addView(iconBadge, LinearLayout.LayoutParams(px(38), px(38)).apply { marginEnd = px(12) })
    val copy = column().apply {
        addView(text("Connect via Wi-Fi / ADB", 15, onAccent, bold = true).apply {
            isSingleLine = true
            ellipsize = android.text.TextUtils.TruncateAt.END
        })
        addView(text("Apps, File/APK Sharing, Mirror & Tools", 11, 0xFFD4ECF7.toInt()).apply {
            setPadding(0, px(2), 0, 0)
            maxLines = 2
            ellipsize = android.text.TextUtils.TruncateAt.END
        })
    }
    addView(copy, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f).apply { marginEnd = px(8) })
    addView(text("Full", 11, onAccent, bold = true).apply {
        background = rounded(0x28FFFFFF, 10)
        setPadding(px(9), px(4), px(9), px(4))
        gravity = Gravity.CENTER
    })
    contentDescription = getString(R.string.action_connect_tv)
    isClickable = true
    isFocusable = true
    setOnClickListener { connectionPicker() }
}

private fun BridgeActivity.bluetoothConnectButton(): View {
    val container = row().apply {
        gravity = Gravity.CENTER_VERTICAL
        minimumHeight = px(64)
        setPadding(px(16), px(12), px(14), px(12))
        isClickable = true
        isFocusable = true
    }
    val iconBadge = FrameLayout(this)
    val labelView = text("Connect via Bluetooth", 15, if (dark) ink else accent, bold = true).apply {
        isSingleLine = true
        ellipsize = android.text.TextUtils.TruncateAt.END
    }
    val detailView = text("Fast Remote, Air Mouse & Keyboard", 11, muted).apply {
        setPadding(0, px(2), 0, 0)
        maxLines = 2
        ellipsize = android.text.TextUtils.TruncateAt.END
    }
    val copy = column().apply {
        addView(labelView)
        addView(detailView)
    }
    val badgeView = text("~10ms", 11, accent, bold = true).apply {
        setPadding(px(9), px(4), px(9), px(4))
        gravity = Gravity.CENTER
    }

    container.addView(iconBadge, LinearLayout.LayoutParams(px(38), px(38)).apply { marginEnd = px(12) })
    container.addView(copy, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f).apply { marginEnd = px(8) })
    container.addView(badgeView, LinearLayout.LayoutParams(BridgeActivity.WRAP, BridgeActivity.WRAP))

    fun syncState() {
        val snap = BluetoothHidController.currentStatus(this)
        val connected = BluetoothHidController.isReadyForFastInput(this)
        iconBadge.removeAllViews()
        if (connected) {
            val host = snap.hostName?.takeIf { it.isNotBlank() } ?: "Bluetooth Device"
            container.background = interactiveBackground(
                card(greenBg, 18, outlined = false).apply { setStroke(px(1), greenStroke) },
                focusFill = greenBg,
                radius = 18
            )
            iconBadge.background = rounded(if (dark) 0x2210B981 else 0x1F059669, 11)
            iconBadge.addView(Glyph(this, Mark.BLUETOOTH, green, 20), FrameLayout.LayoutParams(px(22), px(22), Gravity.CENTER))
            labelView.text = "Bluetooth Remote Only"
            labelView.setTextColor(if (dark) ink else green)
            detailView.text = "Connected to $host (${snap.activeProfile.shortLabel}) · Remote, Air Mouse & Keys"
            detailView.setTextColor(if (dark) muted else 0xFF15803D.toInt())
            badgeView.text = "Open ›"
            badgeView.setTextColor(Color.WHITE)
            badgeView.background = rounded(greenStroke, 10)
            container.contentDescription = "Open Bluetooth Remote Only for $host (long press for Bluetooth settings)"
            container.setOnClickListener { show(Panel.REMOTE) }
            container.isLongClickable = true
            container.setOnLongClickListener {
                showBluetoothHidSheet()
                true
            }
        } else {
            val pillFill = if (dark) surfaceElevated else 0xFFE8F4FA.toInt()
            val pillStroke = if (dark) accent else 0xFF006288.toInt()
            val textTint = if (dark) 0xFFB0DEFF.toInt() else 0xFF005577.toInt()
            val subTint = if (dark) muted else 0xFF2E6680.toInt()
            val badgeFill = if (dark) 0xFF0E293D.toInt() else 0xFFD2EAF5.toInt()
            container.background = interactiveBackground(
                card(pillFill, 18, outlined = false).apply { setStroke(px(1), pillStroke) },
                focusFill = pillFill,
                radius = 18
            )
            iconBadge.background = rounded(badgeFill, 11)
            iconBadge.addView(Glyph(this, Mark.BLUETOOTH, textTint, 20), FrameLayout.LayoutParams(px(22), px(22), Gravity.CENTER))
            labelView.text = "Connect via Bluetooth"
            labelView.setTextColor(textTint)
            detailView.text = "Fast Remote, Air Mouse & Keyboard"
            detailView.setTextColor(subTint)
            badgeView.text = "~10ms"
            badgeView.setTextColor(textTint)
            badgeView.background = rounded(badgeFill, 10)
            container.contentDescription = "Connect via Bluetooth (~10ms Remote, Keyboard & Air Mouse)"
            container.setOnClickListener { showBluetoothHidSheet() }
            container.isLongClickable = false
            container.setOnLongClickListener(null)
        }
    }

    syncState()
    val listener: (BtHidStatusSnapshot) -> Unit = {
        runOnUiThread {
            if (!isFinishing && !isDestroyed) syncState()
        }
    }
    container.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
        override fun onViewAttachedToWindow(v: View) {
            BluetoothHidController.addListener(listener)
            syncState()
        }
        override fun onViewDetachedFromWindow(v: View) {
            BluetoothHidController.removeListener(listener)
        }
    })
    return container
}

private fun BridgeActivity.thumbConnectOrb(primaryTv: SavedTv?): View {
    val wrapper = column().apply {
        gravity = Gravity.CENTER_HORIZONTAL
        clipChildren = false
        clipToPadding = false
        setPadding(px(12), px(10), px(12), px(6))
    }

    val haloRing = FrameLayout(this).apply {
        clipChildren = false
        clipToPadding = false
        background = android.graphics.drawable.GradientDrawable().apply {
            shape = android.graphics.drawable.GradientDrawable.OVAL
            setColor(if (dark) 0xD90A1624.toInt() else 0xE6EDF6FA.toInt())
            setStroke(px(2), if (dark) 0x6638BDF8 else 0x55006B8F)
        }
        elevation = px(8).toFloat()
    }

    val orb = column().apply {
        gravity = Gravity.CENTER
        val fill = android.graphics.drawable.GradientDrawable().apply {
            shape = android.graphics.drawable.GradientDrawable.OVAL
            setColor(accentStrong)
            if (dark) setStroke(px(2), accent)
        }
        background = interactiveBackground(fill, focusFill = accentStrong, radius = 46)
        elevation = px(10).toFloat()
        isClickable = true
        isFocusable = true
        isLongClickable = true
        contentDescription = if (primaryTv != null) {
            "Quick connect to ${primaryTv.model}"
        } else {
            "Connect to TV"
        }
        addView(
            Glyph(this@thumbConnectOrb, Mark.TV, onAccent, 26),
            LinearLayout.LayoutParams(px(28), px(28)).apply { bottomMargin = px(4) }
        )
        addView(text("Connect", 13, onAccent, bold = true).apply {
            gravity = Gravity.CENTER
        })
        setOnClickListener {
            if (primaryTv != null) {
                connect(primaryTv.address)
            } else {
                connectionPicker()
            }
        }
        setOnLongClickListener {
            connectionPicker()
            true
        }
    }

    haloRing.addView(orb, FrameLayout.LayoutParams(px(90), px(90), Gravity.CENTER))
    wrapper.addView(haloRing, LinearLayout.LayoutParams(px(110), px(110)))

    val caption = if (primaryTv != null) {
        "1-tap · ${primaryTv.model}"
    } else {
        "Tap to scan & connect your TV"
    }
    wrapper.addView(text(caption, 11, muted, bold = true).apply {
        gravity = Gravity.CENTER
        isSingleLine = true
        maxWidth = px(220)
        ellipsize = android.text.TextUtils.TruncateAt.END
        background = card(if (dark) 0xE80D1524.toInt() else 0xF2FFFFFF.toInt(), 999, outlined = false).apply {
            setStroke(px(1), edge)
        }
        elevation = px(4).toFloat()
        setPadding(px(12), px(4), px(12), px(4))
    }, LinearLayout.LayoutParams(BridgeActivity.WRAP, BridgeActivity.WRAP).apply {
        topMargin = px(6)
    })

    return wrapper
}

