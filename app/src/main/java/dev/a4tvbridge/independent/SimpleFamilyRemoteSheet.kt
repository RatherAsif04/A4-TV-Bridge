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

        // 1. Top Row: Power | Mute | Vol - | Vol +
        val topHost = column()
        adaptiveGrid(
            parent = topHost,
            views = listOf(
                button("Power") { fireKey(26) }.apply { minHeight = px(52); minimumHeight = px(52) },
                button("Mute") { fireKey(164) }.apply { minHeight = px(52); minimumHeight = px(52) },
                button("Vol −") { fireKey(25) }.apply { minHeight = px(52); minimumHeight = px(52) },
                button("Vol +", emphasis = true) { fireKey(24) }.apply { minHeight = px(52); minimumHeight = px(52) }
            ),
            compactCols = 2,
            wideCols = 4,
            gapDp = 6,
            rowGapDp = 6,
            compactThresholdDp = 360
        )
        body.addView(topHost, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
            bottomMargin = px(12)
        })

        // 2. Giant Tactile 3×3 Cross D-Pad
        val dpadCard = outlinedCard(field, radius = 20, stroke = 1)
        val row1 = row().apply { gravity = Gravity.CENTER }
        row1.addView(android.view.View(this), LinearLayout.LayoutParams(0, 1, 0.9f))
        row1.addView(button("▲  UP", emphasis = true) {
            fireKey(19)
        }.apply {
            minHeight = px(56)
            minimumHeight = px(56)
        }, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1.3f))
        row1.addView(android.view.View(this), LinearLayout.LayoutParams(0, 1, 0.9f))
        dpadCard.addView(row1, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
            bottomMargin = px(8)
        })

        val row2 = row()
        row2.addView(button("◄ LEFT") {
            fireKey(21)
        }.apply {
            minHeight = px(58)
            minimumHeight = px(58)
        }, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f).apply { marginEnd = px(8) })
        row2.addView(button("OK / SELECT", emphasis = true) {
            fireKey(23)
        }.apply {
            minHeight = px(58)
            minimumHeight = px(58)
        }, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1.25f).apply { marginEnd = px(8) })
        row2.addView(button("RIGHT ►") {
            fireKey(22)
        }.apply {
            minHeight = px(58)
            minimumHeight = px(58)
        }, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f))
        dpadCard.addView(row2, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
            bottomMargin = px(8)
        })

        val row3 = row().apply { gravity = Gravity.CENTER }
        row3.addView(android.view.View(this), LinearLayout.LayoutParams(0, 1, 0.9f))
        row3.addView(button("▼  DOWN", emphasis = true) {
            fireKey(20)
        }.apply {
            minHeight = px(56)
            minimumHeight = px(56)
        }, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1.3f))
        row3.addView(android.view.View(this), LinearLayout.LayoutParams(0, 1, 0.9f))
        dpadCard.addView(row3, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP))
        body.addView(dpadCard, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
            bottomMargin = px(12)
        })

        // 3. Big Navigation & Playback Strip (Back | Home | Play/Pause)
        val navHost = column()
        adaptiveGrid(
            parent = navHost,
            views = listOf(
                button("← Back") { fireKey(4) }.apply { minHeight = px(52); minimumHeight = px(52) },
                button("Home", emphasis = true) { fireKey(3) }.apply { minHeight = px(52); minimumHeight = px(52) },
                button("Play / Pause") { fireKey(85) }.apply { minHeight = px(52); minimumHeight = px(52) }
            ),
            compactCols = 2,
            wideCols = 3,
            gapDp = 6,
            rowGapDp = 6,
            compactThresholdDp = 380
        )
        body.addView(navHost, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
            bottomMargin = px(12)
        })

        // 4. 4 Big Favorite TV App Buttons (Adaptive 2×2 / 1-Col Grid)
        body.addView(sectionLabel("Favorite TV Apps"),
            LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(6) })
        val favApps = buildFamilyFavoriteApps(pinnedPackages(tv))
        val favGrid = column()
        adaptiveGrid(
            parent = favGrid,
            views = favApps.map { app ->
                button(app.label) {
                    tvTask({ openApp(app.packageName) }) {
                        report("Opened ${app.label} on TV.", NoticeTone.SUCCESS)
                    }
                }.apply {
                    minHeight = px(50)
                    minimumHeight = px(50)
                }
            },
            compactCols = 1,
            wideCols = 2,
            gapDp = 6,
            rowGapDp = 6,
            compactThresholdDp = 330
        )
        body.addView(favGrid, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
            bottomMargin = px(6)
        })

        attachSheetBody(frame, body)
        frame.addView(button("Exit Simple Family Remote") { popup.dismiss() }, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
            topMargin = px(6)
        })
    }
}
