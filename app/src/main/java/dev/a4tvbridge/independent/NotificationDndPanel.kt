package dev.a4tvbridge.independent

import android.graphics.Color
import android.view.Gravity
import android.widget.LinearLayout

internal data class TvNotificationItem(
    val packageName: String,
    val title: String,
    val text: String,
    val category: String
)

internal data class TvNotificationDndState(
    val zenMode: Int, // 0=Off, 1=Priority, 2=Total Silence, 3=Alarms
    val notifications: List<TvNotificationItem>,
    val toastMutedPackages: Set<String>
) {
    val dndActive: Boolean get() = zenMode > 0
}

internal fun parseNotificationDndState(raw: String): TvNotificationDndState {
    var section = ""
    var zenMode = 0
    val notifLines = mutableListOf<String>()
    val toastMuted = LinkedHashSet<String>()

    for (line in raw.lineSequence()) {
        val t = line.trim()
        when (t) {
            "__zen" -> { section = "zen"; continue }
            "__notifs" -> { section = "notifs"; continue }
            "__toast_deny" -> { section = "toast"; continue }
        }
        if (t.isEmpty()) continue
        when (section) {
            "zen" -> {
                t.toIntOrNull()?.let { zenMode = it.coerceIn(0, 3) }
            }
            "notifs" -> notifLines += t
            "toast" -> {
                if (t.matches(Regex("[A-Za-z0-9._]+"))) {
                    toastMuted += t
                }
            }
        }
    }

    val items = mutableListOf<TvNotificationItem>()
    var currentPkg = ""
    var currentTitle = ""
    var currentText = ""
    var currentCat = ""

    fun flushCurrent() {
        if (currentPkg.isNotBlank() && (currentTitle.isNotBlank() || currentText.isNotBlank())) {
            items += TvNotificationItem(
                packageName = currentPkg,
                title = currentTitle.ifBlank { displayName(currentPkg) },
                text = currentText.ifBlank { "Active TV notification" },
                category = currentCat.ifBlank { "Notification" }
            )
        }
        currentTitle = ""
        currentText = ""
        currentCat = ""
    }

    val recordRegex = Regex("""NotificationRecord\([^)]*pkg=([A-Za-z0-9._]+)""")
    val titleRegex = Regex("""android\.title=(?:String\s*\()?([^)\n]+)""")
    val textRegex = Regex("""android\.text=(?:String\s*\()?([^)\n]+)""")
    val catRegex = Regex("""category=([A-Za-z0-9._-]+)""")

    for (line in notifLines) {
        val recMatch = recordRegex.find(line)
        if (recMatch != null) {
            flushCurrent()
            currentPkg = recMatch.groupValues[1]
            continue
        }
        if (currentPkg.isNotBlank()) {
            titleRegex.find(line)?.let { currentTitle = it.groupValues[1].trim().removeSurrounding("\"") }
            textRegex.find(line)?.let { currentText = it.groupValues[1].trim().removeSurrounding("\"") }
            catRegex.find(line)?.let {
                val c = it.groupValues[1].trim()
                if (!c.equals("null", true)) currentCat = c
            }
        }
    }
    flushCurrent()

    return TvNotificationDndState(
        zenMode = zenMode,
        notifications = items.distinctBy { "${it.packageName}|${it.title}|${it.text}" },
        toastMutedPackages = toastMuted
    )
}

internal fun TvConnection.readNotificationDndState(): TvNotificationDndState {
    val raw = command("""
        echo __zen
        settings get global zen_mode 2>/dev/null || echo 0
        echo __notifs
        dumpsys notification --noredact 2>/dev/null | grep -E 'NotificationRecord\(|android\.title=|android\.text=|category=' | head -n 220 || true
        echo __toast_deny
        appops query-op TOAST_WINDOW deny 2>/dev/null || true
        appops query-op TOAST_WINDOW ignore 2>/dev/null || true
    """.trimIndent()).text
    return parseNotificationDndState(raw)
}

internal fun TvConnection.setTvCinemaDndEnabled(enabled: Boolean) {
    val dndArg = if (enabled) "priority" else "off"
    val zenVal = if (enabled) 1 else 0
    command("cmd notification set_dnd $dndArg 2>/dev/null || true; settings put global zen_mode $zenVal 2>/dev/null || true")
}

internal fun TvConnection.dismissAllTvNotifications(): Boolean {
    val res = runAsRoot("cmd notification cancel_all 2>&1")
    val ok = res.status == 0 &&
        !res.text.contains("Unknown", ignoreCase = true) &&
        !res.text.contains("Error", ignoreCase = true) &&
        !res.text.contains("Exception", ignoreCase = true)
    if (!ok) {
        command("cmd statusbar collapse 2>/dev/null || true")
    }
    return ok
}

internal fun TvConnection.setPackageToastMuted(packageName: String, muted: Boolean) {
    val id = packageId(packageName)
    val mode = if (muted) "ignore" else "allow"
    command("appops set $id TOAST_WINDOW $mode")
}

internal fun BridgeActivity.notificationDndPage() {
    val owner = content
    enablePullToRefresh { refresh() }
    pageHeader(
        "TV Notifications & Toast Suppressor",
        "Enable Cinema Do Not Disturb, inspect active TV notifications & silence annoying pop-up toasts"
    )
    capabilityBanner(TvFeature.NOTIF_DND)?.let { banner ->
        content.addView(banner, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
            bottomMargin = px(12)
        })
    }

    val host = column()
    host.addView(text("Reading TV notifications & DND state…", 13, muted).apply { setPadding(px(4), px(6), px(4), px(6)) })
    content.addView(host)

    fun loadState() {
        tvTask({ readNotificationDndState() }) { state ->
            if (content !== owner) return@tvTask
            host.removeAllViews()

            // 1. Cinema Do Not Disturb Hero Card
            val hero = outlinedCard(field, radius = 18, stroke = 1)
            val top = row().apply {
                addView(text("Cinema Do Not Disturb Mode", 16, bold = true), LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f))
                val statusColor = if (state.dndActive) successInk else muted
                addView(text(if (state.dndActive) "ACTIVE" else "OFF", 11, statusColor, bold = true).apply {
                    background = card(if (state.dndActive) greenBg else surfaceElevated, 9, outlined = !state.dndActive)
                    setPadding(px(10), px(4), px(10), px(4))
                })
            }
            hero.addView(top)
            hero.addView(text(
                "Silences TV system banners, recommendation alerts, and background notifications while watching movies or gaming.",
                12,
                muted
            ).apply { setPadding(0, px(4), 0, px(10)) })

            val actionRow = column()
            val dndBtn = button(
                if (state.dndActive) "Disable Cinema DND" else "Enable Cinema DND",
                emphasis = !state.dndActive
            ) {
                val next = !state.dndActive
                tvTask({ setTvCinemaDndEnabled(next) }) {
                    report(
                        if (next) "Cinema Do Not Disturb enabled on TV." else "Cinema Do Not Disturb disabled.",
                        NoticeTone.SUCCESS
                    )
                    loadState()
                }
            }
            val clearBtn = button("Clear All Banners") {
                tvTask({ dismissAllTvNotifications() }) { cleared ->
                    report(
                        if (cleared) "Dismissed clearable TV notifications."
                        else "Android TV restricts ADB shell from dismissing third-party notifications. Use Cinema DND or Mute Toasts below.",
                        if (cleared) NoticeTone.SUCCESS else NoticeTone.INFO
                    )
                    loadState()
                }
            }
            adaptiveGrid(actionRow, listOf(dndBtn, clearBtn), compactCols = 1, wideCols = 2, gapDp = 8, rowGapDp = 8, compactThresholdDp = 380)
            hero.addView(actionRow)
            host.addView(hero, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(14) })

            // 2. Toast-Muted Apps Section
            if (state.toastMutedPackages.isNotEmpty()) {
                host.addView(sectionLabel("Toast-Muted Apps (${state.toastMutedPackages.size})"),
                    LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(6) })
                state.toastMutedPackages.forEach { pkg ->
                    val r = row().apply {
                        background = card(field, 15, outlined = true)
                        minimumHeight = px(54)
                        setPadding(px(12), px(8), px(12), px(8))
                    }
                    r.addView(appBadge(pkg), LinearLayout.LayoutParams(px(32), px(32)).apply { marginEnd = px(10) })
                    val col = column().apply {
                        addView(text(displayName(pkg), 14, ink, bold = true))
                        addView(text("$pkg · TOAST_WINDOW blocked", 11, orange).apply { typeface = monoTypeface })
                    }
                    r.addView(col, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f).apply { marginEnd = px(8) })
                    r.addView(text("Allow Toasts", 11, accent, bold = true).apply {
                        background = interactiveBackground(card(tint, 9, false), radius = 9)
                        gravity = Gravity.CENTER
                        minHeight = px(44)
                        minimumHeight = px(44)
                        setPadding(px(10), px(6), px(10), px(6))
                        isClickable = true
                        isFocusable = true
                        setOnClickListener {
                            tvTask({ setPackageToastMuted(pkg, muted = false) }) {
                                report("Restored toasts for ${displayName(pkg)}.", NoticeTone.SUCCESS)
                                loadState()
                            }
                        }
                    }, LinearLayout.LayoutParams(BridgeActivity.WRAP, BridgeActivity.WRAP))
                    host.addView(r, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(8) })
                }
            }

            // 3. Active & Recent TV Notifications
            host.addView(sectionLabel("Active TV Notifications (${state.notifications.size})"),
                LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(6) })

            if (state.notifications.isEmpty()) {
                host.addView(text("No active notifications on the TV right now.", 13, muted).apply {
                    background = card(field, 16, outlined = true)
                    setPadding(px(14), px(14), px(14), px(14))
                })
            } else {
                state.notifications.forEach { item ->
                    val card = outlinedCard(field, radius = 16, stroke = 1)
                    val topRow = row()
                    topRow.addView(appBadge(item.packageName), LinearLayout.LayoutParams(px(34), px(34)).apply { marginEnd = px(10) })
                    val col = column().apply {
                        addView(text(item.title, 14, ink, bold = true))
                        addView(text(item.text, 12, muted).apply { setPadding(0, px(2), 0, 0) })
                        addView(text("${displayName(item.packageName)} · ${item.packageName}", 11, accent).apply {
                            typeface = monoTypeface
                            setPadding(0, px(2), 0, 0)
                        })
                    }
                    topRow.addView(col, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f).apply { marginEnd = px(8) })

                    val isMuted = item.packageName in state.toastMutedPackages
                    val muteBtn = text(if (isMuted) "Toasts Blocked" else "Mute Toasts", 11, if (isMuted) orange else Color.WHITE, bold = true).apply {
                        background = interactiveBackground(
                            card(if (isMuted) warningBg else accentStrong, 9, false),
                            radius = 9
                        )
                        gravity = Gravity.CENTER
                        minHeight = px(44)
                        minimumHeight = px(44)
                        setPadding(px(10), px(6), px(10), px(6))
                        isClickable = true
                        isFocusable = true
                        setOnClickListener {
                            tvTask({ setPackageToastMuted(item.packageName, muted = !isMuted) }) {
                                report(
                                    if (!isMuted) "Blocked pop-up toasts from ${displayName(item.packageName)}."
                                    else "Allowed pop-up toasts from ${displayName(item.packageName)}.",
                                    NoticeTone.SUCCESS
                                )
                                loadState()
                            }
                        }
                    }
                    topRow.addView(muteBtn, LinearLayout.LayoutParams(BridgeActivity.WRAP, BridgeActivity.WRAP))
                    card.addView(topRow)
                    host.addView(card, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(8) })
                }
            }
        }
    }

    loadState()
}
