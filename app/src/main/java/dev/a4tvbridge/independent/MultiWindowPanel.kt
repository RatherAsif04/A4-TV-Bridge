package dev.a4tvbridge.independent

import android.view.Gravity
import android.widget.LinearLayout

internal data class TvMultiWindowState(
    val freeformEnabled: Boolean,
    val forceResizableEnabled: Boolean,
    val nonResizableMultiWindowEnabled: Boolean,
    val screenWidth: Int,
    val screenHeight: Int
) {
    val isReady: Boolean get() = freeformEnabled && forceResizableEnabled
}

internal data class SplitWindowBounds(
    val leftBoundsArg: String,
    val rightBoundsArg: String
)

internal fun computeSideBySideWindowBounds(screenWidth: Int, screenHeight: Int, gapPx: Int = 16): SplitWindowBounds {
    val w = screenWidth.coerceAtLeast(1280)
    val h = screenHeight.coerceAtLeast(720)
    val halfW = (w - gapPx) / 2
    val top = 24
    val bottom = h - 24
    val left = "$gapPx,$top,$halfW,$bottom"
    val right = "${halfW + gapPx},$top,${w - gapPx},$bottom"
    return SplitWindowBounds(left, right)
}

internal fun parseTvMultiWindowState(rawOutput: String): TvMultiWindowState {
    var freeform = false
    var resizable = false
    var nonRes = false
    var w = 1920
    var h = 1080

    for (rawLine in rawOutput.lineSequence()) {
        val line = rawLine.trim()
        val k = line.substringBefore('=').trim()
        val v = line.substringAfter('=', "").trim()
        when (k) {
            "freeform" -> freeform = v == "1" || v.equals("true", true)
            "resizable" -> resizable = v == "1" || v.equals("true", true)
            "non_resizable" -> nonRes = v == "1" || v.equals("true", true)
            "wm_size" -> {
                val (pw, ph) = parseWmDisplayResolution(v)
                w = pw
                h = ph
            }
        }
    }

    return TvMultiWindowState(freeform, resizable, nonRes, w, h)
}

internal fun TvConnection.readTvMultiWindowState(): TvMultiWindowState {
    val raw = command("""
        echo "freeform=${'$'}(settings get global enable_freeform_support 2>/dev/null || echo 0)"
        echo "resizable=${'$'}(settings get global force_resizable_activities 2>/dev/null || echo 0)"
        echo "non_resizable=${'$'}(settings get global enable_non_resizable_multi_window 2>/dev/null || echo 0)"
        echo "wm_size=${'$'}(wm size 2>/dev/null | tail -n 1)"
    """.trimIndent()).text
    return parseTvMultiWindowState(raw)
}

internal fun TvConnection.setTvFreeformMultiWindowEnabled(enabled: Boolean) {
    val flag = if (enabled) "1" else "0"
    command("""
        settings put global enable_freeform_support $flag 2>/dev/null || true
        settings put global force_resizable_activities $flag 2>/dev/null || true
        settings put global enable_non_resizable_multi_window $flag 2>/dev/null || true
    """.trimIndent())
}

internal fun TvConnection.launchTwoAppsSideBySide(
    leftPackage: String,
    rightPackage: String,
    screenWidth: Int,
    screenHeight: Int
): Pair<Boolean, String> {
    val leftPkg = packageId(leftPackage)
    val rightPkg = packageId(rightPackage)
    val bounds = computeSideBySideWindowBounds(screenWidth, screenHeight)
    val out = command("""
        settings put global enable_freeform_support 1 2>/dev/null || true
        settings put global force_resizable_activities 1 2>/dev/null || true
        L_COMP=${'$'}(cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.LEANBACK_LAUNCHER ${shellText(leftPkg)} 2>/dev/null | tail -n 1)
        if ! echo "${'$'}L_COMP" | grep -q '/'; then
            L_COMP=${'$'}(cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.LAUNCHER ${shellText(leftPkg)} 2>/dev/null | tail -n 1)
        fi
        R_COMP=${'$'}(cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.LEANBACK_LAUNCHER ${shellText(rightPkg)} 2>/dev/null | tail -n 1)
        if ! echo "${'$'}R_COMP" | grep -q '/'; then
            R_COMP=${'$'}(cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.LAUNCHER ${shellText(rightPkg)} 2>/dev/null | tail -n 1)
        fi
        echo "L=${'$'}L_COMP"
        echo "R=${'$'}R_COMP"
        if echo "${'$'}L_COMP" | grep -q '/'; then
            am start --windowingMode 5 --bounds ${bounds.leftBoundsArg} -n "${'$'}L_COMP" 2>&1 || am start --windowingMode 5 -n "${'$'}L_COMP" 2>&1
        fi
        sleep 1
        if echo "${'$'}R_COMP" | grep -q '/'; then
            am start --windowingMode 5 --bounds ${bounds.rightBoundsArg} -n "${'$'}R_COMP" 2>&1 || am start --windowingMode 5 -n "${'$'}R_COMP" 2>&1
        fi
    """.trimIndent()).text
    val lOk = out.lineSequence().firstOrNull { it.startsWith("L=") }?.contains('/') == true
    val rOk = out.lineSequence().firstOrNull { it.startsWith("R=") }?.contains('/') == true
    if (!lOk || !rOk) {
        return false to "Could not resolve a launchable activity for one of the selected apps."
    }
    val hasErr = out.contains("Error:", ignoreCase = true) || out.contains("Exception", ignoreCase = true)
    return if (hasErr) {
        false to "This TV firmware rejected Freeform windowing flags (most stock Android TV ROMs force fullscreen)."
    } else {
        true to "Sent Freeform side-by-side launch for ${displayName(leftPkg)} + ${displayName(rightPkg)} (requires TV firmware with Freeform support)."
    }
}

internal fun BridgeActivity.multiWindowPage() {
    val owner = content
    enablePullToRefresh { refresh() }
    pageHeader(
        "Split-Screen & Freeform Multi-Window Mode",
        "Unlock Android's hidden Freeform multi-window flags and launch 2 TV apps side-by-side (e.g., Live Sports + Browser / Stats)"
    )
    capabilityBanner(TvFeature.MULTI_WINDOW)?.let { banner ->
        content.addView(banner, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(12) })
    }

    val host = column()
    host.addView(text("Reading TV Freeform & Multi-Window flags…", 13, muted).apply {
        setPadding(px(4), px(6), px(4), px(6))
    })
    content.addView(host)

    var leftPkg = "com.teamsmart.videomanager.tv"
    var rightPkg = "org.videolan.vlc"

    fun loadState() {
        tvTask({
            val state = readTvMultiWindowState()
            val pkgs = userPackages().sortedBy { displayName(it).lowercase() }
            state to pkgs
        }) { (state, userPkgs) ->
            if (content !== owner) return@tvTask
            host.removeAllViews()

            if (userPkgs.isNotEmpty()) {
                if (leftPkg !in userPkgs) leftPkg = userPkgs.first()
                if (rightPkg !in userPkgs) rightPkg = userPkgs.getOrElse(1) { userPkgs.first() }
            }

            // 1. Freeform / Resizable Master Toggle Card
            val hero = outlinedCard(if (state.isReady) greenBg else field, radius = 18, stroke = 1)
            val top = row().apply {
                gravity = Gravity.CENTER_VERTICAL
                val col = column().apply {
                    addView(text("Freeform Multi-Window Support", 15, bold = true))
                    addView(text(
                        "Display ${state.screenWidth}×${state.screenHeight} · Enables freeform_support & force_resizable_activities on Android TV.",
                        12,
                        muted
                    ).apply { setPadding(0, px(3), 0, 0) })
                }
                addView(col, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f).apply { marginEnd = px(8) })
                addView(text(if (state.isReady) "UNLOCKED" else "LOCKED", 10, if (state.isReady) successInk else orange, bold = true).apply {
                    background = card(if (state.isReady) field else warningBg, 9, outlined = true)
                    setPadding(px(9), px(4), px(9), px(4))
                })
            }
            hero.addView(top)
            hero.addView(button(
                if (state.isReady) "Disable Freeform Multi-Window Flags" else "Unlock Freeform Multi-Window Support",
                emphasis = !state.isReady
            ) {
                val next = !state.isReady
                tvTask({ setTvFreeformMultiWindowEnabled(next) }) {
                    report(
                        if (next) "Unlocked Freeform & Force-Resizable Multi-Window on TV."
                        else "Restored standard single-window Android TV mode.",
                        NoticeTone.SUCCESS
                    )
                    loadState()
                }
            }, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { topMargin = px(10) })
            host.addView(hero, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(14) })

            // 2. Side-by-Side Dual App Launcher
            val pairCard = outlinedCard(field, radius = 18, stroke = 1)
            pairCard.addView(text("Launch 2 Apps Side-by-Side (50% / 50%)", 15, bold = true))
            pairCard.addView(text(
                "Pick Left and Right apps to launch into side-by-side Freeform windows. Use Mouse & Scroll mode if an app needs drag resizing.",
                12,
                muted
            ).apply { setPadding(0, px(3), 0, px(10)) })

            fun pickApp(title: String, onPick: (String) -> Unit) {
                if (userPkgs.isEmpty()) {
                    report("No user apps found on TV.", NoticeTone.INFO)
                    return
                }
                choose(title, userPkgs.map { pkg -> "${displayName(pkg)} ($pkg)" to { onPick(pkg) } })
            }

            val slotsRow = row()
            val leftBtn = outlinedCard(surfaceElevated, radius = 13, stroke = 1).apply {
                isClickable = true
                isFocusable = true
                addView(text("LEFT HALF", 10, accent, bold = true))
                addView(text(displayName(leftPkg), 13, ink, bold = true).apply { setPadding(0, px(3), 0, 0) })
                setOnClickListener {
                    pickApp("Select Left-Side App") { chosen ->
                        leftPkg = chosen
                        loadState()
                    }
                }
            }
            val rightBtn = outlinedCard(surfaceElevated, radius = 13, stroke = 1).apply {
                isClickable = true
                isFocusable = true
                addView(text("RIGHT HALF", 10, purple, bold = true))
                addView(text(displayName(rightPkg), 13, ink, bold = true).apply { setPadding(0, px(3), 0, 0) })
                setOnClickListener {
                    pickApp("Select Right-Side App") { chosen ->
                        rightPkg = chosen
                        loadState()
                    }
                }
            }
            slotsRow.addView(leftBtn, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f).apply { marginEnd = px(8) })
            slotsRow.addView(rightBtn, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f))
            pairCard.addView(slotsRow, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(10) })

            pairCard.addView(button("Launch Side-by-Side on TV", emphasis = true) {
                tvTask({ launchTwoAppsSideBySide(leftPkg, rightPkg, state.screenWidth, state.screenHeight) }) { (ok, msg) ->
                    report(msg, if (ok) NoticeTone.INFO else NoticeTone.ERROR)
                }
            }, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(8) })

            pairCard.addView(button("Exit Split-Screen & Return Home") {
                tvTask({ key(3) }) {
                    report("Returned TV to fullscreen Home.", NoticeTone.INFO)
                }
            })
            host.addView(pairCard)
        }
    }

    loadState()
}
