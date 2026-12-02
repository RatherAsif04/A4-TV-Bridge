package dev.a4tvbridge.independent

import android.graphics.Color
import android.view.Gravity
import android.widget.LinearLayout

internal data class BootAppEntry(
    val packageName: String,
    val system: Boolean,
    val receivesBoot: Boolean,
    val backgroundRestricted: Boolean,
    val protectedCore: Boolean
)

internal fun parseBootAndBackgroundState(
    raw: String,
    installed: List<InstalledPackage>,
    protection: CleanupProtection
): List<BootAppEntry> {
    val bootReceivers = linkedSetOf<String>()
    val restricted = linkedSetOf<String>()
    var section = ""
    val pkgRegex = Regex("""([A-Za-z0-9_]+(?:\.[A-Za-z0-9_]+)+)""")

    for (line in raw.lineSequence()) {
        val t = line.trim()
        if (t in setOf("__boot_receivers", "__restricted_any", "__restricted_bg")) {
            section = t
            continue
        }
        if (t.isEmpty()) continue
        when (section) {
            "__boot_receivers" -> {
                val candidate = t.substringBefore('/').substringAfterLast(' ').trim()
                val match = pkgRegex.find(candidate)?.groupValues?.get(1)
                if (match != null && '.' in match) bootReceivers += match
            }
            "__restricted_any", "__restricted_bg" -> {
                val match = pkgRegex.find(t)?.groupValues?.get(1)
                if (match != null && '.' in match) restricted += match
            }
        }
    }

    return installed.filter { it.enabled }.mapNotNull { pkg ->
        val hasBoot = pkg.id in bootReceivers
        val isRestricted = pkg.id in restricted
        if (!hasBoot && !isRestricted && pkg.system) return@mapNotNull null
        BootAppEntry(
            packageName = pkg.id,
            system = pkg.system,
            receivesBoot = hasBoot,
            backgroundRestricted = isRestricted,
            protectedCore = protection.isProtected(pkg.id)
        )
    }.sortedWith(
        compareByDescending<BootAppEntry> { it.receivesBoot }
            .thenBy { it.system }
            .thenBy { it.protectedCore }
            .thenBy { displayName(it.packageName).lowercase() }
    )
}

internal fun BridgeActivity.bootManagerPage() {
    val tv = connection ?: return
    val owner = content
    pageHeader(
        "Auto-Start & Boot Manager",
        "Control which TV apps launch at boot or run in the background without uninstalling or freezing them"
    )

    val summaryCard = outlinedCard(field, radius = 18, stroke = 1)
    val summaryTitle = text("Scanning TV boot receivers…", 17, bold = true)
    val summarySub = text("Reading RECEIVE_BOOT_COMPLETED & AppOps background states", 12, muted).apply {
        setPadding(0, px(4), 0, 0)
    }
    summaryCard.addView(summaryTitle)
    summaryCard.addView(summarySub)
    content.addView(summaryCard, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(12) })

    val quickRow = row()
    val restrictSafeBtn = button("Restrict Safe User Apps", emphasis = true) {}
    val resetBtn = button("Reset All") {}
    quickRow.addView(restrictSafeBtn, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1.4f))
    quickRow.addView(resetBtn, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 0.8f).apply { marginStart = px(8) })
    content.addView(quickRow, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(12) })

    var entries: List<BootAppEntry> = emptyList()
    var filterBootOnly = true
    val filterRow = row()
    val bootTab = text("Boot Auto-Start", 12, Color.WHITE, bold = true)
    val allUserTab = text("All User Apps", 12, muted, bold = true)
    fun styleTab(view: android.widget.TextView, active: Boolean) {
        view.gravity = Gravity.CENTER
        view.minHeight = px(40)
        view.minimumHeight = px(40)
        view.setTextColor(if (active) Color.WHITE else muted)
        view.background = interactiveBackground(
            if (active) card(accentStrong, 12, false) else card(field, 12, outlined = true),
            radius = 12
        )
        view.isClickable = true
        view.isFocusable = true
    }
    filterRow.addView(bootTab, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f))
    filterRow.addView(allUserTab, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f).apply { marginStart = px(8) })
    content.addView(filterRow, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(10) })

    val listHost = column()
    content.addView(listHost)

    var refreshEntries: () -> Unit = {}

    fun loadEntries() {
        tvTask({
            readBootAndBackgroundEntries()
        }) { loaded ->
            if (content !== owner) return@tvTask
            entries = loaded
            val bootCount = entries.count { it.receivesBoot }
            val restrictedCount = entries.count { it.backgroundRestricted }
            summaryTitle.text = "$bootCount Auto-Start · $restrictedCount Restricted"
            summarySub.text = "Restricting background boot activity frees RAM on Android TV without breaking manual launches."
            refreshEntries()
        }
    }

    fun renderEntries() {
        styleTab(bootTab, filterBootOnly)
        styleTab(allUserTab, !filterBootOnly)
        listHost.removeAllViews()
        val visible = entries.filter { if (filterBootOnly) it.receivesBoot || it.backgroundRestricted else !it.system }
        if (visible.isEmpty()) {
            listHost.addView(text("No apps found for this filter.", 13, muted).apply {
                background = card(field, 16, outlined = true)
                setPadding(px(14), px(14), px(14), px(14))
            })
            return
        }
        visible.take(70).forEach { entry ->
            val r = row().apply {
                background = card(if (entry.backgroundRestricted) warningBg else field, 16, outlined = false).apply {
                    setStroke(px(1), if (entry.backgroundRestricted) orange else edge)
                }
                minimumHeight = px(60)
                setPadding(px(12), px(10), px(12), px(10))
            }
            r.addView(appBadge(entry.packageName), LinearLayout.LayoutParams(px(36), px(36)).apply { marginEnd = px(10) })
            val col = column().apply {
                addView(text(displayName(entry.packageName), 14, bold = true).apply {
                    isSingleLine = true
                    ellipsize = android.text.TextUtils.TruncateAt.END
                })
                val tags = buildList {
                    if (entry.receivesBoot) add("Auto-Starts at Boot")
                    if (entry.protectedCore) add("Protected System")
                    else if (entry.system) add("Built-in")
                    else add("User App")
                }.joinToString(" · ")
                addView(text(tags, 11, if (entry.protectedCore) green else muted).apply {
                    setPadding(0, px(2), 0, 0)
                    isSingleLine = true
                    ellipsize = android.text.TextUtils.TruncateAt.END
                })
            }
            r.addView(col, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f).apply { marginEnd = px(8) })

            if (entry.protectedCore) {
                r.addView(text("SAFE", 10, green, bold = true).apply {
                    background = card(greenBg, 9, false).apply { setStroke(px(1), greenStroke) }
                    setPadding(px(9), px(5), px(9), px(5))
                })
            } else {
                val actionLabel = if (entry.backgroundRestricted) "Restricted" else "Allowed"
                val togglePill = text(actionLabel, 11, if (entry.backgroundRestricted) orange else accent, bold = true).apply {
                    background = interactiveBackground(
                        card(if (entry.backgroundRestricted) surface else tint, 10, false).apply {
                            setStroke(px(1), if (entry.backgroundRestricted) orange else accent)
                        },
                        radius = 10
                    )
                    minHeight = px(40)
                    minimumHeight = px(40)
                    gravity = Gravity.CENTER
                    setPadding(px(10), px(5), px(10), px(5))
                    isClickable = true
                    isFocusable = true
                    contentDescription = "Toggle background auto-start for ${displayName(entry.packageName)}"
                    setOnClickListener {
                        val nextRestricted = !entry.backgroundRestricted
                        tvTask({
                            setAppBackgroundRestricted(entry.packageName, nextRestricted)
                        }) {
                            report(
                                "${displayName(entry.packageName)} background auto-start ${if (nextRestricted) "restricted" else "allowed"}.",
                                NoticeTone.SUCCESS
                            )
                            loadEntries()
                        }
                    }
                }
                r.addView(togglePill)
            }
            listHost.addView(r, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(8) })
        }
    }
    refreshEntries = ::renderEntries

    bootTab.setOnClickListener { filterBootOnly = true; renderEntries() }
    allUserTab.setOnClickListener { filterBootOnly = false; renderEntries() }

    restrictSafeBtn.setOnClickListener {
        val targets = entries.filter { !it.system && !it.protectedCore && it.receivesBoot && !it.backgroundRestricted }
        if (targets.isEmpty()) {
            report("All non-protected user boot apps are already restricted.", NoticeTone.INFO)
            return@setOnClickListener
        }
        confirm(
            "Restrict ${targets.size} auto-start app(s)?",
            "Limits background boot activity for user apps while keeping manual app launching intact."
        ) {
            tvTask({
                targets.forEach { setAppBackgroundRestricted(it.packageName, true) }
                targets.size
            }) { count ->
                report("Restricted background auto-start for $count app(s).", NoticeTone.SUCCESS)
                loadEntries()
            }
        }
    }

    resetBtn.setOnClickListener {
        val restrictedList = entries.filter { it.backgroundRestricted }
        if (restrictedList.isEmpty()) {
            report("No apps are currently restricted.", NoticeTone.INFO)
            return@setOnClickListener
        }
        tvTask({
            restrictedList.forEach { setAppBackgroundRestricted(it.packageName, false) }
            restrictedList.size
        }) { count ->
            report("Restored background access for $count app(s).", NoticeTone.SUCCESS)
            loadEntries()
        }
    }

    loadEntries()
}
