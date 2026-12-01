package dev.a4tvbridge.independent

import android.view.Gravity
import android.widget.LinearLayout

internal data class FamilyQuickApp(
    val packageName: String,
    val label: String
)

internal fun buildFamilyFavoriteApps(pinnedPackages: Set<String>): List<FamilyQuickApp> {
    val defaultApps = listOf(
        "com.teamsmart.videomanager.tv" to "SmartTube",
        "org.jellyfin.androidtv" to "Jellyfin",
        "org.xbmc.kodi" to "Kodi",
        "org.videolan.vlc" to "VLC Player"
    )
    val fromPinned = pinnedPackages.take(4).map { pkg -> FamilyQuickApp(pkg, displayName(pkg)) }
    if (fromPinned.size >= 4) return fromPinned
    val combined = fromPinned.toMutableList()
    for ((pkg, title) in defaultApps) {
        if (combined.size >= 4) break
        if (combined.none { it.packageName == pkg }) {
            combined.add(FamilyQuickApp(pkg, title))
        }
    }
    return combined
}

internal fun BridgeActivity.showSimpleFamilyRemoteSheet(onSendKey: ((Int) -> Unit)? = null) {
    val tv = connection ?: return
    fun fireKey(code: Int) {
        if (onSendKey != null) onSendKey(code) else sendInput { key(code) }
    }

    showSheet("Simple Family & Guest Remote") { popup, frame ->
        val body = column()

        // 1. Top Row: Big Power | Mute | Vol - | Vol +
        val topRow = row()
        topRow.addView(button("Power ⏻") {
            fireKey(26)
        }, LinearLayout.LayoutParams(0, px(54), 1.1f).apply { marginEnd = px(6) })
        topRow.addView(button("Mute") {
            fireKey(164)
        }, LinearLayout.LayoutParams(0, px(54), 0.9f).apply { marginEnd = px(6) })
        topRow.addView(button("Vol −") {
            fireKey(25)
        }, LinearLayout.LayoutParams(0, px(54), 1f).apply { marginEnd = px(6) })
        topRow.addView(button("Vol +", emphasis = true) {
            fireKey(24)
        }, LinearLayout.LayoutParams(0, px(54), 1f))
        body.addView(topRow, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
            bottomMargin = px(12)
        })

        // 2. Giant Tactile 3×3 Cross D-Pad
        val dpadCard = outlinedCard(field, radius = 20, stroke = 1)
        val row1 = row().apply { gravity = Gravity.CENTER }
        row1.addView(button("▲  UP", emphasis = true) {
            fireKey(19)
        }, LinearLayout.LayoutParams(px(140), px(58)))
        dpadCard.addView(row1, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
            bottomMargin = px(8)
        })

        val row2 = row()
        row2.addView(button("◄ LEFT") {
            fireKey(21)
        }, LinearLayout.LayoutParams(0, px(62), 1f).apply { marginEnd = px(8) })
        row2.addView(button("OK / SELECT", emphasis = true) {
            fireKey(23)
        }, LinearLayout.LayoutParams(0, px(62), 1.25f).apply { marginEnd = px(8) })
        row2.addView(button("RIGHT ►") {
            fireKey(22)
        }, LinearLayout.LayoutParams(0, px(62), 1f))
        dpadCard.addView(row2, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
            bottomMargin = px(8)
        })

        val row3 = row().apply { gravity = Gravity.CENTER }
        row3.addView(button("▼  DOWN", emphasis = true) {
            fireKey(20)
        }, LinearLayout.LayoutParams(px(140), px(58)))
        dpadCard.addView(row3, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP))
        body.addView(dpadCard, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
            bottomMargin = px(12)
        })

        // 3. Big Navigation & Playback Strip (Back | Home | Play/Pause)
        val navRow = row()
        navRow.addView(button("← Back") {
            fireKey(4)
        }, LinearLayout.LayoutParams(0, px(54), 1f).apply { marginEnd = px(6) })
        navRow.addView(button("⌂ Home", emphasis = true) {
            fireKey(3)
        }, LinearLayout.LayoutParams(0, px(54), 1f).apply { marginEnd = px(6) })
        navRow.addView(button("⏯ Play / Pause") {
            fireKey(85)
        }, LinearLayout.LayoutParams(0, px(54), 1.15f))
        body.addView(navRow, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
            bottomMargin = px(12)
        })

        // 4. 4 Big Favorite TV App Buttons (2×2 Grid)
        body.addView(sectionLabel("Favorite TV Apps"),
            LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(6) })
        val favApps = buildFamilyFavoriteApps(pinnedPackages(tv))
        favApps.chunked(2).forEach { pair ->
            val appRow = row()
            pair.forEachIndexed { idx, app ->
                appRow.addView(button(app.label) {
                    tvTask({ openApp(app.packageName) }) {
                        report("Opened ${app.label} on TV.", NoticeTone.SUCCESS)
                    }
                }, LinearLayout.LayoutParams(0, px(50), 1f).apply {
                    if (idx > 0) marginStart = px(6)
                })
            }
            body.addView(appRow, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
                bottomMargin = px(6)
            })
        }

        attachSheetBody(frame, body)
        frame.addView(button("Exit Simple Family Remote") { popup.dismiss() }, LinearLayout.LayoutParams(BridgeActivity.MATCH, px(48)).apply {
            topMargin = px(6)
        })
    }
}
