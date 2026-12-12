package dev.a4tvbridge.independent

import android.graphics.Color
import android.view.Gravity
import android.widget.LinearLayout

internal data class AppNetTrafficEntry(
    val packageName: String,
    val uid: Int,
    val rxBytes: Long,
    val txBytes: Long,
    val backgroundRestricted: Boolean,
    val isUserApp: Boolean
) {
    val totalBytes: Long get() = rxBytes + txBytes
}

internal data class TvNetTrafficSnapshot(
    val entries: List<AppNetTrafficEntry>,
    val dataSaverEnabled: Boolean
)

internal fun parseAppNetworkTraffic(raw: String, userPackages: Set<String>): TvNetTrafficSnapshot {
    var section = ""
    val uidToPkg = LinkedHashMap<Int, String>()
    val rxByUid = HashMap<Int, Long>()
    val txByUid = HashMap<Int, Long>()
    val qtaguidUids = HashSet<Int>()
    val restrictedUids = HashSet<Int>()
    var dataSaver = false

    val pkgUidRegex = Regex("""package:([A-Za-z0-9._]+)\s+uid:(\d+)""")
    val netstatsRbRegex = Regex("""uid=(\d+).*?\brb=(\d+).*?\btb=(\d+)""")
    val netstatsRxRegex = Regex("""uid=(\d+).*?\brxBytes=(\d+).*?\btxBytes=(\d+)""")

    for (line in raw.lineSequence()) {
        val t = line.trim()
        when (t) {
            "__pkg_uids" -> { section = "pkgs"; continue }
            "__qtaguid" -> { section = "qtaguid"; continue }
            "__netstats" -> { section = "netstats"; continue }
            "__blacklist" -> { section = "blacklist"; continue }
            "__datasaver" -> { section = "datasaver"; continue }
        }
        if (t.isEmpty()) continue
        when (section) {
            "pkgs" -> {
                val m = pkgUidRegex.find(t) ?: continue
                val pkg = m.groupValues[1]
                val uid = m.groupValues[2].toIntOrNull() ?: continue
                if (uid >= 10000 && (!uidToPkg.containsKey(uid) || pkg in userPackages)) {
                    uidToPkg[uid] = pkg
                }
            }
            "qtaguid" -> {
                // idx iface acct_tag_hex uid_tag_int cnt_set rx_bytes rx_packets tx_bytes ...
                val parts = t.split(Regex("\\s+"))
                if (parts.size >= 8 && parts[0].all(Char::isDigit)) {
                    val uid = parts[3].toIntOrNull() ?: continue
                    val rx = parts[5].toLongOrNull() ?: 0L
                    val tx = parts[7].toLongOrNull() ?: 0L
                    if (uid >= 10000 && (rx > 0L || tx > 0L)) {
                        qtaguidUids += uid
                        rxByUid[uid] = (rxByUid[uid] ?: 0L) + rx
                        txByUid[uid] = (txByUid[uid] ?: 0L) + tx
                    }
                }
            }
            "netstats" -> {
                // Only use if qtaguid was empty for this uid
                val m = netstatsRbRegex.find(t) ?: netstatsRxRegex.find(t)
                if (m != null) {
                    val uid = m.groupValues[1].toIntOrNull() ?: continue
                    if (uid in qtaguidUids) continue
                    val rb = m.groupValues[2].toLongOrNull() ?: 0L
                    val tb = m.groupValues[3].toLongOrNull() ?: 0L
                    if (uid >= 10000) {
                        rxByUid[uid] = (rxByUid[uid] ?: 0L) + rb
                        txByUid[uid] = (txByUid[uid] ?: 0L) + tb
                    }
                }
            }
            "blacklist" -> {
                // Restrict background blacklist UIDs: 10085 10112
                for (tok in t.split(Regex("[^0-9]+"))) {
                    val uid = tok.toIntOrNull() ?: continue
                    if (uid >= 10000) restrictedUids += uid
                }
            }
            "datasaver" -> {
                if (t.contains("enabled", true) || t == "true" || t == "1") {
                    dataSaver = true
                }
            }
        }
    }

    val entries = uidToPkg.map { (uid, pkg) ->
        AppNetTrafficEntry(
            packageName = pkg,
            uid = uid,
            rxBytes = rxByUid[uid] ?: 0L,
            txBytes = txByUid[uid] ?: 0L,
            backgroundRestricted = uid in restrictedUids,
            isUserApp = pkg in userPackages
        )
    }.sortedWith(
        compareByDescending<AppNetTrafficEntry> { it.totalBytes }
            .thenByDescending { it.backgroundRestricted }
            .thenByDescending { it.isUserApp }
            .thenBy { displayName(it.packageName).lowercase() }
    )

    return TvNetTrafficSnapshot(entries = entries, dataSaverEnabled = dataSaver)
}

internal fun TvConnection.readAppNetworkTraffic(): TvNetTrafficSnapshot {
    val userPkgs = runCatching { userPackages() }.getOrDefault(emptySet())
    val raw = command("""
        echo __pkg_uids
        pm list packages -U 2>/dev/null || true
        echo __qtaguid
        cat /proc/net/xt_qtaguid/stats 2>/dev/null | head -n 500 || true
        echo __netstats
        dumpsys netstats 2>/dev/null | grep -E 'uid=[0-9]+.*(rb=[0-9]+|rxBytes=[0-9]+)' | head -n 400 || true
        echo __blacklist
        cmd netpolicy list restrict-background-blacklist 2>/dev/null || true
        echo __datasaver
        cmd netpolicy get restrict-background 2>/dev/null || true
    """.trimIndent()).text
    return parseAppNetworkTraffic(raw, userPkgs)
}

internal fun TvConnection.setAppBackgroundDataRestricted(uid: Int, restricted: Boolean) {
    require(uid >= 10000) { "Only application UIDs (>= 10000) can be background-restricted." }
    val verb = if (restricted) "add" else "remove"
    command("cmd netpolicy $verb restrict-background-blacklist $uid")
}

internal fun TvConnection.setGlobalDataSaverEnabled(enabled: Boolean) {
    command("cmd netpolicy set restrict-background ${if (enabled) "true" else "false"}")
}

internal fun BridgeActivity.netTrafficPage() {
    val owner = content
    enablePullToRefresh { refresh() }
    pageHeader(
        "Per-App Network & Bandwidth Monitor",
        "Inspect per-app downloaded/uploaded data and block background bandwidth for noisy TV apps"
    )

    var filterMode = 0 // 0=All, 1=User Apps, 2=Blocked
    val host = column()
    host.addView(text("Reading per-app network traffic…", 13, muted).apply { setPadding(px(4), px(6), px(4), px(6)) })
    content.addView(host)

    fun loadTraffic() {
        tvTask({ readAppNetworkTraffic() }) { snap ->
            if (content !== owner) return@tvTask
            host.removeAllViews()

            // Global Data Saver Hero Card
            val hero = outlinedCard(field, radius = 18, stroke = 1)
            val top = row().apply {
                addView(text("TV Background Data Saver", 16, bold = true), LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f))
                val statusColor = if (snap.dataSaverEnabled) successInk else muted
                addView(text(if (snap.dataSaverEnabled) "ON" else "OFF", 11, statusColor, bold = true).apply {
                    background = card(if (snap.dataSaverEnabled) greenBg else surfaceElevated, 9, outlined = !snap.dataSaverEnabled)
                    setPadding(px(10), px(4), px(10), px(4))
                })
            }
            hero.addView(top)
            hero.addView(text(
                "Restricts background network access across TV apps so foreground 4K streaming gets 100% of your Wi-Fi bandwidth.",
                12,
                muted
            ).apply { setPadding(0, px(4), 0, px(10)) })

            val toggleSaverBtn = button(
                if (snap.dataSaverEnabled) "Disable Global Data Saver" else "Enable Global Data Saver",
                emphasis = !snap.dataSaverEnabled
            ) {
                tvTask({ setGlobalDataSaverEnabled(!snap.dataSaverEnabled) }) {
                    report(
                        if (!snap.dataSaverEnabled) "Enabled TV Data Saver." else "Disabled TV Data Saver.",
                        NoticeTone.SUCCESS
                    )
                    loadTraffic()
                }
            }
            hero.addView(toggleSaverBtn, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP))
            host.addView(hero, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(12) })

            // Filter Pills
            val filterRow = column()
            val restrictedCount = snap.entries.count { it.backgroundRestricted }
            val tabs = listOf(
                0 to "All (${snap.entries.size})",
                1 to "User Apps (${snap.entries.count { it.isUserApp }})",
                2 to "BG Blocked ($restrictedCount)"
            )
            val listContainer = column()

            fun renderEntries() {
                listContainer.removeAllViews()
                val filtered = when (filterMode) {
                    1 -> snap.entries.filter { it.isUserApp }
                    2 -> snap.entries.filter { it.backgroundRestricted }
                    else -> snap.entries
                }.take(45)

                if (filtered.isEmpty()) {
                    listContainer.addView(text("No matching TV apps in this view.", 13, muted).apply {
                        background = card(field, 16, outlined = true)
                        setPadding(px(14), px(14), px(14), px(14))
                    })
                    return
                }

                filtered.forEach { entry ->
                    val r = row().apply {
                        background = card(field, 16, outlined = true)
                        minimumHeight = px(62)
                        setPadding(px(12), px(10), px(12), px(10))
                    }
                    r.addView(appBadge(entry.packageName), LinearLayout.LayoutParams(px(36), px(36)).apply { marginEnd = px(10) })
                    val col = column().apply {
                        addView(text(displayName(entry.packageName), 14, ink, bold = true).apply {
                            isSingleLine = true
                            ellipsize = android.text.TextUtils.TruncateAt.END
                        })
                        val trafficLine = if (entry.totalBytes > 0L) {
                            "↓ ${formatBytes(entry.rxBytes)} · ↑ ${formatBytes(entry.txBytes)} · UID ${entry.uid}"
                        } else {
                            "${entry.packageName} · UID ${entry.uid}"
                        }
                        addView(text(trafficLine, 11, if (entry.totalBytes > 0L) accent else muted).apply {
                            typeface = monoTypeface
                            setPadding(0, px(2), 0, 0)
                            isSingleLine = true
                            ellipsize = android.text.TextUtils.TruncateAt.END
                        })
                    }
                    r.addView(col, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f).apply { marginEnd = px(8) })

                    val btnLabel = if (entry.backgroundRestricted) "BG Blocked" else "Allow BG"
                    val btnColor = if (entry.backgroundRestricted) orange else ink
                    val btnBg = if (entry.backgroundRestricted) warningBg else surfaceElevated
                    val toggleBtn = text(btnLabel, 11, btnColor, bold = true).apply {
                        background = interactiveBackground(
                            card(btnBg, 10, outlined = !entry.backgroundRestricted).apply {
                                if (entry.backgroundRestricted) setStroke(px(1), orange)
                            },
                            radius = 10
                        )
                        gravity = Gravity.CENTER
                        minHeight = px(44)
                        minimumHeight = px(44)
                        setPadding(px(10), px(6), px(10), px(6))
                        isClickable = true
                        isFocusable = true
                        setOnClickListener {
                            val next = !entry.backgroundRestricted
                            tvTask({ setAppBackgroundDataRestricted(entry.uid, next) }) {
                                report(
                                    if (next) "Blocked background data for ${displayName(entry.packageName)}."
                                    else "Allowed background data for ${displayName(entry.packageName)}.",
                                    NoticeTone.SUCCESS
                                )
                                loadTraffic()
                            }
                        }
                    }
                    r.addView(toggleBtn, LinearLayout.LayoutParams(BridgeActivity.WRAP, BridgeActivity.WRAP))
                    listContainer.addView(r, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(8) })
                }
            }

            val tabViews = mutableListOf<android.widget.TextView>()
            fun syncTabs() {
                tabs.forEachIndexed { i, (mode, _) ->
                    val active = filterMode == mode
                    val v = tabViews[i]
                    v.setTextColor(if (active) Color.WHITE else muted)
                    v.background = interactiveBackground(
                        if (active) card(accentStrong, 10, false) else card(surfaceElevated, 10, true),
                        radius = 10
                    )
                }
                renderEntries()
            }
            tabs.forEach { (mode, label) ->
                val chip = text(label, 12, muted, bold = true).apply {
                    gravity = Gravity.CENTER
                    minHeight = px(44)
                    minimumHeight = px(44)
                    setPadding(px(8), px(8), px(8), px(8))
                    isClickable = true
                    isFocusable = true
                    setOnClickListener {
                        filterMode = mode
                        syncTabs()
                    }
                }
                tabViews += chip
            }
            adaptiveGrid(filterRow, tabViews, compactCols = 1, wideCols = 3, gapDp = 6, rowGapDp = 6, compactThresholdDp = 360)
            host.addView(filterRow, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(10) })
            host.addView(listContainer)
            syncTabs()
        }
    }

    loadTraffic()
}
