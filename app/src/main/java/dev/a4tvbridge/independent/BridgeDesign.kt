package dev.a4tvbridge.independent

import android.app.Dialog
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.graphics.drawable.StateListDrawable
import android.os.Build
import android.view.Gravity
import android.view.View
import android.view.Window
import android.widget.FrameLayout
import android.widget.LinearLayout

internal data class Tile(
    val title: String,
    val icon: Mark,
    val detail: String = "",
    val selected: Boolean = false,
    val longClick: (() -> Unit)? = null,
    val badge: String? = null,
    val badgeTone: CompatTone = CompatTone.READY,
    val click: () -> Unit
)

internal fun BridgeActivity.card(fill: Int = field, radius: Int = corner, outlined: Boolean = true) = GradientDrawable().apply {
    setColor(fill)
    cornerRadius = px(radius).toFloat()
    if (outlined) setStroke(px(1), edge)
}

internal fun BridgeActivity.interactiveBackground(
    normal: Drawable,
    focusFill: Int = tint,
    radius: Int = corner
): Drawable {
    val focused = card(focusFill, radius, outlined = false).apply {
        setStroke(px(2), accent)
    }
    val states = StateListDrawable().apply {
        addState(intArrayOf(android.R.attr.state_focused), focused)
        addState(intArrayOf(), normal)
    }
    return RippleDrawable(ColorStateList.valueOf(ripple), states, null)
}

internal fun BridgeActivity.pageHeader(title: String, subtitle: String? = null) {
    content.addView(text(title, 24, bold = true).apply {
        setPadding(0, px(2), 0, if (subtitle.isNullOrBlank()) px(12) else px(3))
    })
    if (!subtitle.isNullOrBlank()) {
        content.addView(text(subtitle, 13, muted).apply {
            setLineSpacing(px(2).toFloat(), 1f)
            setPadding(0, 0, 0, px(14))
        })
    }
}

internal fun BridgeActivity.sectionLabel(title: String, actionLabel: String? = null, onAction: (() -> Unit)? = null): View =
    row().apply {
        addView(text(title.uppercase(), 11, dim, bold = true).apply {
            letterSpacing = 0.08f
        }, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f))
        if (actionLabel != null && onAction != null) {
            addView(textButton("$actionLabel  ›", actionLabel, onAction).apply {
                textSize = 12f
                minHeight = px(48)
                minimumHeight = px(48)
                gravity = Gravity.CENTER_VERTICAL or Gravity.END
                setPadding(px(10), 0, 0, 0)
            })
        }
    }

internal fun BridgeActivity.tile(tile: Tile): View = row().apply {
    val compactWidth = resources.configuration.screenWidthDp < 360
    val surfaceBg = card(if (tile.selected) tint else field, corner).apply {
        if (tile.selected) setStroke(px(1), accent)
    }
    background = interactiveBackground(surfaceBg, radius = corner)
    minimumHeight = px(if (compactWidth) 58 else 64)
    val padH = px(if (compactWidth) 10 else 13)
    val padV = px(if (compactWidth) 10 else 12)
    setPadding(padH, padV, padH, padV)
    val iconColor = when (tile.icon) {
        Mark.REMOTE, Mark.SHELL, Mark.VIDEO, Mark.SHIELD, Mark.SPARK, Mark.MUSIC, Mark.CHART, Mark.TUNE -> purple
        Mark.FOLDER, Mark.UPLOAD, Mark.HOME, Mark.TIMER, Mark.POWER, Mark.WAKE, Mark.LOCK, Mark.STAR -> orange
        Mark.CHECK, Mark.RESTORE, Mark.DISPLAY, Mark.HDMI, Mark.SPEED -> green
        Mark.BUG -> rose
        else -> accent
    }
    val badgeSize = px(if (compactWidth) 32 else 36)
    val iconBadge = FrameLayout(this@tile).apply {
        val badgeBg = if (dark) 0xFF0C1A28.toInt() else 0xFFF1F5F9.toInt()
        background = card(badgeBg, 10, outlined = false).apply {
            setStroke(px(1), if (tile.selected) accent else edge)
        }
        val glyphDp = if (compactWidth) 16 else 18
        addView(Glyph(this@tile, tile.icon, iconColor, glyphDp), FrameLayout.LayoutParams(px(glyphDp + 2), px(glyphDp + 2), Gravity.CENTER))
    }
    addView(iconBadge, LinearLayout.LayoutParams(badgeSize, badgeSize))
    val copy = column().apply {
        addView(text(tile.title, if (compactWidth) 14 else 15, bold = true).apply {
            maxLines = 2
            ellipsize = android.text.TextUtils.TruncateAt.END
        })
        if (tile.detail.isNotBlank()) {
            addView(text(tile.detail, if (compactWidth) 11 else 12, muted).apply {
                setPadding(0, px(2), 0, 0)
                maxLines = 2
                ellipsize = android.text.TextUtils.TruncateAt.END
            })
        }
        if (!tile.badge.isNullOrBlank()) {
            addView(compatPill(tile.badge, tile.badgeTone), LinearLayout.LayoutParams(BridgeActivity.WRAP, BridgeActivity.WRAP).apply {
                topMargin = px(5)
            })
        }
    }
    addView(copy, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f).apply { marginStart = px(if (compactWidth) 9 else 12) })
    addView(text("›", 19, dim, bold = true).apply { setPadding(px(4), 0, 0, 0) })
    isFocusable = true
    isClickable = true
    contentDescription = if (!tile.badge.isNullOrBlank()) "${tile.title} (${tile.badge})" else tile.title
    setOnClickListener { tile.click() }
    tile.longClick?.let { onHold ->
        isLongClickable = true
        setOnLongClickListener {
            onHold()
            true
        }
    }
}

internal class EqualHeightRow(context: android.content.Context) : LinearLayout(context) {
    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        if (MeasureSpec.getMode(heightMeasureSpec) == MeasureSpec.EXACTLY) return
        var maxChildH = 0
        for (i in 0 until childCount) {
            val c = getChildAt(i)
            if (c.visibility != GONE && c.measuredHeight > maxChildH) {
                maxChildH = c.measuredHeight
            }
        }
        if (maxChildH <= 0) return
        var remeasured = false
        for (i in 0 until childCount) {
            val c = getChildAt(i)
            if (c.visibility != GONE && c.measuredHeight in 2 until maxChildH) {
                val cwSpec = MeasureSpec.makeMeasureSpec(c.measuredWidth, MeasureSpec.EXACTLY)
                val chSpec = MeasureSpec.makeMeasureSpec(maxChildH, MeasureSpec.EXACTLY)
                c.measure(cwSpec, chSpec)
                remeasured = true
            }
        }
        if (remeasured) {
            setMeasuredDimension(measuredWidth, maxChildH + paddingTop + paddingBottom)
        }
    }
}

internal fun BridgeActivity.equalHeightRow(): LinearLayout = EqualHeightRow(this)

internal fun BridgeActivity.tiles(parent: LinearLayout, columns: Int = 2, vararg items: Tile, gap: Int = 10) {
    val screenWDp = resources.configuration.screenWidthDp
    val fontScale = resources.configuration.fontScale
    val effectiveCols = if (columns > 1 && (screenWDp < 320 || (screenWDp < 350 && fontScale > 1.2f))) 1 else columns
    val colGap = px(if (screenWDp < 360) 8 else 10)
    for (chunk in items.toList().chunked(effectiveCols)) {
        val strip = equalHeightRow()
        for ((index, item) in chunk.withIndex()) {
            strip.addView(tile(item), LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f).apply {
                if (index > 0) marginStart = colGap
            })
        }
        repeat(effectiveCols - chunk.size) {
            strip.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f).apply {
                if (chunk.isNotEmpty()) marginStart = colGap
            })
        }
        parent.addView(strip, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(gap) })
    }
}

internal fun BridgeActivity.adaptiveGrid(
    parent: LinearLayout,
    views: List<View>,
    compactCols: Int = 2,
    wideCols: Int = 4,
    gapDp: Int = 6,
    rowGapDp: Int = 6,
    compactThresholdDp: Int = 420
) {
    val screenWDp = resources.configuration.screenWidthDp
    val fontScale = resources.configuration.fontScale
    val useCompact = screenWDp < compactThresholdDp || fontScale > 1.12f
    val baseCols = if (useCompact) compactCols else wideCols
    val cols = if (screenWDp < 330 && fontScale > 1.15f && baseCols > 1) {
        (baseCols - 1).coerceAtLeast(1)
    } else {
        baseCols
    }.coerceAtLeast(1)
    val hGap = px(if (screenWDp < 360 && cols >= 3 && gapDp >= 6) (gapDp - 2).coerceAtLeast(4) else gapDp)
    val chunks = views.chunked(cols)
    chunks.forEachIndexed { rowIdx, chunk ->
        val line = equalHeightRow()
        chunk.forEachIndexed { idx, v ->
            line.addView(v, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f).apply {
                if (idx > 0) marginStart = hGap
            })
        }
        repeat(cols - chunk.size) {
            line.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f).apply {
                if (chunk.isNotEmpty()) marginStart = hGap
            })
        }
        parent.addView(line, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
            if (rowIdx < chunks.lastIndex) bottomMargin = px(rowGapDp)
        })
    }
}

private data class DockTab(
    val label: String,
    val description: String,
    val icon: Mark,
    val destination: Panel?
)

internal fun BridgeActivity.dock(current: Panel, control: () -> Unit): View {
    // Original 5-tab dock: Home | Apps | [Control FAB] | TV Care | Shell
    val options = listOf(
        DockTab(getString(R.string.nav_home), "Dashboard", Mark.DASHBOARD, Panel.DASHBOARD),
        DockTab(getString(R.string.nav_apps), "Apps & Files", Mark.APPS, Panel.APPS),
        DockTab(getString(R.string.nav_control), "Control", Mark.CONTROL, null),
        DockTab(getString(R.string.nav_care), "TV Care", Mark.CARE, Panel.CARE),
        DockTab(getString(R.string.nav_shell), "ADB Shell / Terminal", Mark.SHELL, Panel.SHELL)
    )
    val appsGroup = setOf(Panel.LIBRARY, Panel.APPS, Panel.FILES, Panel.INSTALL, Panel.SEND)
    val careGroup = setOf(
        Panel.CARE, Panel.CLEAN, Panel.CHECK, Panel.RESTORE, Panel.BACKUP,
        Panel.SPACE, Panel.INFO, Panel.HOME, Panel.USAGE,
        Panel.TWEAKS, Panel.KIDS_MODE, Panel.NET_DIAG
    )
    val selected = when (current) {
        in appsGroup -> Panel.APPS
        in careGroup -> Panel.CARE
        else -> current
    }
    val screenWDp = resources.configuration.screenWidthDp
    val fontScale = resources.configuration.fontScale
    val narrowDock = screenWDp < 360
    val labelSp = if (narrowDock || fontScale > 1.2f) 10 else 11
    val fabSize = px(if (narrowDock) 46 else 50)
    val iconWrapW = px(if (narrowDock) 38 else 44)
    return FrameLayout(this).apply {
        clipChildren = false
        val dockFill = if (dark) 0xFF0C1118.toInt() else Color.WHITE
        val surfaceView = View(this@dock).apply {
            background = card(dockFill, 24, outlined = true)
        }
        val surfaceH = px(if (fontScale > 1.25f) 80 else if (fontScale > 1.12f) 74 else 66)
        addView(surfaceView, FrameLayout.LayoutParams(BridgeActivity.MATCH, surfaceH, Gravity.BOTTOM))
        val strip = row().apply { gravity = Gravity.BOTTOM; clipChildren = false }
        addView(strip, FrameLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP, Gravity.BOTTOM))
        for ((label, description, icon, destination) in options) {
            val highlight = destination == selected
            val color = if (highlight) accent else muted
            val tabMinH = px(if (destination == null) 76 else 58)
            val tab = column().apply {
                gravity = Gravity.CENTER
                minimumHeight = tabMinH
                isFocusable = true
                isClickable = true
                contentDescription = description
                background = RippleDrawable(ColorStateList.valueOf(ripple), null, card(radius = 16))
                setOnClickListener { if (destination == null) control() else show(destination) }
                if (destination == null) {
                    val fab = FrameLayout(this@dock).apply {
                        background = card(accentStrong, 50, outlined = false).apply {
                            setStroke(px(2), accentBright)
                        }
                        elevation = px(4).toFloat()
                        addView(Glyph(this@dock, icon, Color.WHITE, if (narrowDock) 24 else 26), FrameLayout.LayoutParams(px(26), px(26), Gravity.CENTER))
                    }
                    addView(fab, LinearLayout.LayoutParams(fabSize, fabSize).apply { bottomMargin = px(3) })
                    addView(text(label, labelSp, if (current == Panel.REMOTE || current == Panel.MIRROR) accent else muted, bold = current == Panel.REMOTE || current == Panel.MIRROR).apply {
                        gravity = Gravity.CENTER
                        isSingleLine = true
                        maxLines = 1
                        ellipsize = android.text.TextUtils.TruncateAt.END
                    }, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP))
                } else {
                    val iconWrap = FrameLayout(this@dock).apply {
                        if (highlight) {
                            background = card(tint, 14, outlined = false)
                        }
                        addView(Glyph(this@dock, icon, color, 19), FrameLayout.LayoutParams(px(20), px(20), Gravity.CENTER))
                    }
                    addView(iconWrap, LinearLayout.LayoutParams(iconWrapW, px(28)).apply { bottomMargin = px(4) })
                    addView(text(label, labelSp, color, bold = highlight).apply {
                        gravity = Gravity.CENTER
                        isSingleLine = true
                        maxLines = 1
                        ellipsize = android.text.TextUtils.TruncateAt.END
                    }, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP))
                }
            }
            strip.addView(tab, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f).apply {
                marginStart = px(if (narrowDock) 1 else 2)
                marginEnd = px(if (narrowDock) 1 else 2)
                bottomMargin = px(if (destination == null) 6 else 4)
            })
        }
    }
}

internal class BottomSheetLayout(context: android.content.Context) : LinearLayout(context) {
    var scrollChild: View? = null
    var maxHeightProvider: () -> Int = { (resources.displayMetrics.heightPixels * 0.85f).toInt() }

    init {
        orientation = VERTICAL
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val maxH = maxHeightProvider().coerceAtLeast(1)
        val specMode = MeasureSpec.getMode(heightMeasureSpec)
        val specSize = MeasureSpec.getSize(heightMeasureSpec)
        val cappedMax = if (specMode == MeasureSpec.UNSPECIFIED) maxH else minOf(maxH, specSize)
        val scroller = scrollChild
        if (scroller == null || scroller.parent !== this || scroller.visibility == GONE) {
            super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(cappedMax, MeasureSpec.AT_MOST))
            return
        }

        val widthSize = MeasureSpec.getSize(widthMeasureSpec)
        val availWidth = (widthSize - paddingLeft - paddingRight).coerceAtLeast(0)
        val scrollerLp = scroller.layoutParams as LayoutParams
        val scrollerWidthSpec = getChildMeasureSpec(
            widthMeasureSpec,
            paddingLeft + paddingRight + scrollerLp.leftMargin + scrollerLp.rightMargin,
            scrollerLp.width
        )

        // 1. Always measure handle, header, and footer buttons at their FULL natural height first
        var fixedHeight = paddingTop + paddingBottom
        for (i in 0 until childCount) {
            val child = getChildAt(i)
            if (child === scroller || child.visibility == GONE) continue
            val lp = child.layoutParams as LayoutParams
            val cWidthSpec = getChildMeasureSpec(
                widthMeasureSpec,
                paddingLeft + paddingRight + lp.leftMargin + lp.rightMargin,
                lp.width
            )
            val cHeightSpec = if (lp.height >= 0) {
                MeasureSpec.makeMeasureSpec(lp.height, MeasureSpec.EXACTLY)
            } else {
                MeasureSpec.makeMeasureSpec(cappedMax, MeasureSpec.AT_MOST)
            }
            child.measure(cWidthSpec, cHeightSpec)
            fixedHeight += child.measuredHeight + lp.topMargin + lp.bottomMargin
        }

        // 2. Cap the scrollable body strictly to remaining height so footer buttons can NEVER clip
        val scrollerMargins = scrollerLp.topMargin + scrollerLp.bottomMargin
        val maxScrollerHeight = (cappedMax - fixedHeight - scrollerMargins).coerceAtLeast(0)
        scroller.measure(
            scrollerWidthSpec,
            MeasureSpec.makeMeasureSpec(maxScrollerHeight, MeasureSpec.AT_MOST)
        )

        // 3. Wrap tightly when content fits; stop cleanly at cappedMax when scrolling is needed
        val desiredHeight = (fixedHeight + scroller.measuredHeight + scrollerMargins).coerceAtMost(cappedMax)
        val finalWidth = if (MeasureSpec.getMode(widthMeasureSpec) == MeasureSpec.EXACTLY) {
            widthSize
        } else {
            resolveSize(availWidth + paddingLeft + paddingRight, widthMeasureSpec)
        }
        setMeasuredDimension(finalWidth, desiredHeight)
    }
}

internal fun BridgeActivity.showSheet(
    title: String,
    closeIcon: Boolean = true,
    icon: Mark? = null,
    populate: (Dialog, LinearLayout) -> Unit
) {
    val sheetTheme = if (dark) R.style.BridgeSheetDark else R.style.BridgeSheetLight
    val popup = Dialog(this, sheetTheme)
    popup.requestWindowFeature(Window.FEATURE_NO_TITLE)
    val compactViewport = resources.configuration.screenHeightDp < 700
    val hPad = px(if (resources.configuration.screenWidthDp < 360) 14 else 20)
    val topPad = px(if (compactViewport) 12 else 16)
    val bottomPad = px(if (compactViewport) 16 else 22)
    val sheet = BottomSheetLayout(this).apply {
        val r = px(22).toFloat()
        background = GradientDrawable().apply {
            setColor(field)
            cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
            if (dark) setStroke(px(1), edge)
        }
        setPadding(hPad, topPad, hPad, bottomPad)
        maxHeightProvider = {
            val dm = resources.displayMetrics
            val visibleRect = android.graphics.Rect()
            popup.window?.decorView?.getWindowVisibleDisplayFrame(visibleRect)
            val rootInsets = androidx.core.view.ViewCompat.getRootWindowInsets(this)
                ?: androidx.core.view.ViewCompat.getRootWindowInsets(this@showSheet.window.decorView)
            val statusInset = rootInsets?.getInsets(androidx.core.view.WindowInsetsCompat.Type.statusBars())?.top ?: 0
            val navInset = rootInsets?.getInsets(androidx.core.view.WindowInsetsCompat.Type.navigationBars())?.bottom ?: 0
            val imeInset = rootInsets?.getInsets(androidx.core.view.WindowInsetsCompat.Type.ime())?.bottom ?: 0
            val visibleH = visibleRect.height()
            val usableScreenH = if (visibleH > px(200) && visibleH <= dm.heightPixels) {
                (visibleH - px(12)).coerceAtLeast(px(240))
            } else {
                (dm.heightPixels - statusInset - maxOf(navInset, imeInset) - px(12)).coerceAtLeast(px(240))
            }
            val isLandscape = dm.widthPixels > dm.heightPixels
            val ratio = dm.heightPixels.toFloat() / dm.widthPixels.coerceAtLeast(1).toFloat()
            val maxSheetFraction = when {
                isLandscape -> 0.92f
                ratio < 1.45f -> 0.92f
                ratio < 1.85f -> 0.90f
                else -> 0.90f
            }
            (usableScreenH * maxSheetFraction).toInt().coerceAtMost(usableScreenH)
        }
        androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(this) { view, insets ->
            val nav = insets.getInsets(androidx.core.view.WindowInsetsCompat.Type.navigationBars())
            val nextBottom = bottomPad + nav.bottom
            if (view.paddingBottom != nextBottom) {
                view.setPadding(hPad, topPad, hPad, nextBottom)
                view.requestLayout()
            }
            insets
        }
        val handle = View(this@showSheet).apply { background = card(dim, 5, false) }
        addView(handle, LinearLayout.LayoutParams(px(36), px(4)).apply {
            gravity = Gravity.CENTER
            bottomMargin = px(if (compactViewport) 10 else 14)
        })
        val header = row()
        if (icon != null) {
            val badge = FrameLayout(this@showSheet).apply {
                background = card(tint, 11, outlined = false).apply {
                    setStroke(px(1), if (dark) accent else edge)
                }
                addView(Glyph(this@showSheet, icon, accent, 18), FrameLayout.LayoutParams(px(20), px(20), Gravity.CENTER))
            }
            header.addView(badge, LinearLayout.LayoutParams(px(36), px(36)).apply { marginEnd = px(11) })
        }
        header.addView(text(title, if (compactViewport) 18 else 20, bold = true).apply {
            maxLines = 2
            ellipsize = android.text.TextUtils.TruncateAt.END
        }, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f).apply { marginEnd = px(8) })
        if (closeIcon) header.addView(Glyph(this@showSheet, Mark.CLOSE, muted, 20).apply {
            contentDescription = getString(R.string.action_close)
            background = RippleDrawable(ColorStateList.valueOf(ripple), null, card(radius = 24))
            isClickable = true
            isFocusable = true
            setOnClickListener { popup.dismiss() }
        }, LinearLayout.LayoutParams(px(48), px(48)))
        else header.minimumHeight = px(44)
        addView(header, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
            bottomMargin = px(if (compactViewport) 8 else 10)
        })
    }
    val headerChildCount = sheet.childCount
    populate(popup, sheet)
    // Safety net: if a sheet added body views directly without attachSheetBody(), auto-wrap them
    // into a ScrollView so tall sheets never clip vertically on landscape, 16:9, or large-font screens.
    if (sheet.scrollChild == null && sheet.childCount > headerChildCount) {
        val strayChildren = (headerChildCount until sheet.childCount).map { sheet.getChildAt(it) }
        sheet.removeViews(headerChildCount, strayChildren.size)
        val autoBody = column()
        strayChildren.forEach { child ->
            val lp = child.layoutParams as? LinearLayout.LayoutParams
                ?: LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP)
            autoBody.addView(child, lp)
        }
        attachSheetBody(sheet, autoBody)
    }
    popup.setContentView(sheet)
    popup.show()
    popup.window?.run {
        setBackgroundDrawableResource(android.R.color.transparent)
        decorView.setPadding(0, 0, 0, 0)
        setDimAmount(0.55f)
        addFlags(android.view.WindowManager.LayoutParams.FLAG_DIM_BEHIND)
        setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        @Suppress("DEPRECATION")
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.VANILLA_ICE_CREAM) {
            navigationBarColor = field
        }
        androidx.core.view.WindowCompat.getInsetsController(this, decorView).isAppearanceLightNavigationBars = !dark
        setGravity(Gravity.BOTTOM)
        val dm = resources.displayMetrics
        val screenWDp = resources.configuration.screenWidthDp
        val widthLimit = when {
            screenWDp >= 900 -> px(640)
            screenWDp >= 600 -> minOf(px(580), (dm.widthPixels * 0.90f).toInt())
            else -> BridgeActivity.MATCH
        }
        setLayout(widthLimit, BridgeActivity.WRAP)
    }
    androidx.core.view.ViewCompat.requestApplyInsets(sheet)
}

internal fun BridgeActivity.attachSheetBody(frame: LinearLayout, body: LinearLayout) {
    val scroller = android.widget.ScrollView(this).apply {
        isVerticalScrollBarEnabled = false
        isHorizontalScrollBarEnabled = false
        overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
        addView(body, FrameLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP))
    }
    if (frame is BottomSheetLayout) {
        frame.scrollChild = scroller
        frame.addView(scroller, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP))
    } else {
        frame.addView(scroller, LinearLayout.LayoutParams(BridgeActivity.MATCH, 0, 1f))
    }
}

internal fun BridgeActivity.outlinedCard(fill: Int = field, radius: Int = 20, stroke: Int = 1) =
    column().apply {
        background = card(fill, radius, outlined = false).apply { setStroke(px(stroke), edge) }
        setPadding(px(16), px(15), px(16), px(15))
    }

internal fun BridgeActivity.rule() = View(this).apply {
    setBackgroundColor(edge)
    layoutParams = LinearLayout.LayoutParams(BridgeActivity.MATCH, px(1))
}

internal fun BridgeActivity.floatingAction(label: String, icon: Mark, action: () -> Unit) {
    content.setPadding(content.paddingLeft, content.paddingTop, content.paddingRight, px(102))
    val chip = row().apply {
        gravity = Gravity.CENTER
        background = interactiveBackground(
            card(accentStrong, 18, false).apply {
                if (dark) setStroke(px(1), accent)
            },
            focusFill = accentStrong,
            radius = 18
        )
        val graphic = Glyph(this@floatingAction, icon, Color.WHITE)
        addView(graphic, LinearLayout.LayoutParams(px(20), px(20)))
        addView(text(label, 16, Color.WHITE, true), LinearLayout.LayoutParams(BridgeActivity.WRAP, BridgeActivity.WRAP).apply {
            marginStart = px(10)
        })
        setPadding(px(20), px(12), px(20), px(12))
        minimumHeight = px(54)
        elevation = px(6).toFloat()
        contentDescription = label
        isClickable = true
        isFocusable = true
        setOnClickListener { action() }
    }
    screenBody.addView(chip, FrameLayout.LayoutParams(BridgeActivity.WRAP, BridgeActivity.WRAP, Gravity.BOTTOM or Gravity.END).apply {
        bottomMargin = px(24)
    })
}

internal class PullToRefreshLayout(
    private val activity: BridgeActivity,
    private val scrollTarget: () -> View?
) : FrameLayout(activity) {
    var onRefresh: (() -> Unit)? = null
        set(value) {
            field = value
            if (value == null) resetVisuals(animate = false)
        }

    private val touchSlop = android.view.ViewConfiguration.get(activity).scaledTouchSlop
    private val triggerPx = activity.px(68).toFloat()
    private val maxPullPx = activity.px(116).toFloat()
    private val indicatorSize = activity.px(42)
    private var downX = 0f
    private var downY = 0f
    private var startDragY = 0f
    private var pullPx = 0f
    private var dragging = false

    private val spinner = PullArcView(activity)
    private val indicator = FrameLayout(activity).apply {
        background = activity.card(activity.field, 24, outlined = false).apply {
            setStroke(activity.px(1), activity.accent)
        }
        elevation = activity.px(6).toFloat()
        alpha = 0f
        translationY = -indicatorSize.toFloat()
        visibility = View.INVISIBLE
        addView(spinner, FrameLayout.LayoutParams(activity.px(24), activity.px(24), Gravity.CENTER))
    }

    init {
        addView(
            indicator,
            LayoutParams(indicatorSize, indicatorSize, Gravity.TOP or Gravity.CENTER_HORIZONTAL)
        )
    }

    override fun onViewAdded(child: View?) {
        super.onViewAdded(child)
        if (child !== indicator && indexOfChild(indicator) >= 0) {
            bringChildToFront(indicator)
        }
    }

    private fun canTargetScrollUp(): Boolean = scrollTarget()?.canScrollVertically(-1) == true

    override fun onInterceptTouchEvent(ev: android.view.MotionEvent): Boolean {
        if (onRefresh == null) return false
        when (ev.actionMasked) {
            android.view.MotionEvent.ACTION_DOWN -> {
                downX = ev.x
                downY = ev.y
                dragging = false
                pullPx = 0f
            }
            android.view.MotionEvent.ACTION_MOVE -> {
                if (!dragging && !canTargetScrollUp()) {
                    val dx = ev.x - downX
                    val dy = ev.y - downY
                    if (dy > touchSlop && dy > kotlin.math.abs(dx) * 1.25f) {
                        dragging = true
                        startDragY = ev.y
                        parent?.requestDisallowInterceptTouchEvent(true)
                        return true
                    }
                }
            }
            android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL -> {
                dragging = false
            }
        }
        return dragging
    }

    override fun onTouchEvent(ev: android.view.MotionEvent): Boolean {
        if (onRefresh == null) return false
        when (ev.actionMasked) {
            android.view.MotionEvent.ACTION_DOWN -> {
                downX = ev.x
                downY = ev.y
                dragging = false
                pullPx = 0f
                return true
            }
            android.view.MotionEvent.ACTION_MOVE -> {
                if (!dragging) {
                    val dy = ev.y - downY
                    if (dy > touchSlop && !canTargetScrollUp()) {
                        dragging = true
                        startDragY = ev.y
                    } else {
                        return false
                    }
                }
                val rawDy = (ev.y - startDragY).coerceAtLeast(0f)
                pullPx = (rawDy * 0.48f).coerceAtMost(maxPullPx)
                val progress = (pullPx / triggerPx).coerceIn(0f, 1f)
                indicator.visibility = View.VISIBLE
                indicator.alpha = (progress * 1.3f).coerceIn(0f, 1f)
                indicator.translationY = pullPx - activity.px(24)
                indicator.scaleX = 0.78f + 0.22f * progress
                indicator.scaleY = 0.78f + 0.22f * progress
                spinner.progress = progress
                spinner.ready = pullPx >= triggerPx
                scrollTarget()?.translationY = pullPx * 0.42f
                return true
            }
            android.view.MotionEvent.ACTION_UP -> {
                val shouldTrigger = dragging && pullPx >= triggerPx
                dragging = false
                parent?.requestDisallowInterceptTouchEvent(false)
                resetVisuals(animate = true)
                if (shouldTrigger) {
                    performClick()
                    onRefresh?.invoke()
                }
                return true
            }
            android.view.MotionEvent.ACTION_CANCEL -> {
                dragging = false
                parent?.requestDisallowInterceptTouchEvent(false)
                resetVisuals(animate = true)
                return true
            }
        }
        return dragging
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }

    private fun resetVisuals(animate: Boolean) {
        pullPx = 0f
        val target = scrollTarget()
        if (animate) {
            target?.animate()?.translationY(0f)?.setDuration(180L)?.start()
            indicator.animate()
                .translationY(-indicatorSize.toFloat())
                .alpha(0f)
                .setDuration(180L)
                .withEndAction { indicator.visibility = View.INVISIBLE }
                .start()
        } else {
            target?.translationY = 0f
            indicator.translationY = -indicatorSize.toFloat()
            indicator.alpha = 0f
            indicator.visibility = View.INVISIBLE
        }
    }

    private class PullArcView(private val activity: BridgeActivity) : View(activity) {
        private val arcPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            style = android.graphics.Paint.Style.STROKE
            strokeCap = android.graphics.Paint.Cap.ROUND
            strokeWidth = activity.px(2).toFloat().coerceAtLeast(3f)
        }
        private val rect = android.graphics.RectF()
        var progress: Float = 0f
            set(value) {
                field = value
                invalidate()
            }
        var ready: Boolean = false
            set(value) {
                field = value
                invalidate()
            }

        override fun onDraw(canvas: android.graphics.Canvas) {
            super.onDraw(canvas)
            val pad = arcPaint.strokeWidth + activity.px(2)
            rect.set(pad, pad, width - pad, height - pad)
            arcPaint.color = if (ready) activity.accentBright else activity.accent
            val startAngle = -90f + progress * 220f
            val sweepAngle = (45f + progress * 255f).coerceAtMost(300f)
            canvas.drawArc(rect, startAngle, sweepAngle, false, arcPaint)
        }
    }
}

internal class SwipeDeleteRevealRow(
    private val activity: BridgeActivity,
    private val foreground: View,
    cornerRadiusDp: Int = 18,
    deleteDescription: String = "Delete",
    private val onRevealStart: ((SwipeDeleteRevealRow) -> Unit)? = null,
    private val onDelete: () -> Unit
) : FrameLayout(activity) {
    private val revealWidthPx = activity.px(84).toFloat()
    private val touchSlop = android.view.ViewConfiguration.get(activity).scaledTouchSlop
    private val radiusPx = activity.px(cornerRadiusDp).toFloat()

    private var downX = 0f
    private var downY = 0f
    private var startTranslationX = 0f
    private var dragging = false
    private var tapForegroundToClose = false
    private var velocityTracker: android.view.VelocityTracker? = null
    private var openState = false

    val isOpen: Boolean get() = openState

    private val deleteFill = 0xFFE11D48.toInt()
    private val deleteAction: LinearLayout
    private val redBackdrop: View

    init {
        clipChildren = true
        clipToPadding = true
        outlineProvider = object : android.view.ViewOutlineProvider() {
            override fun getOutline(view: View, outline: android.graphics.Outline) {
                outline.setRoundRect(0, 0, view.width, view.height, radiusPx)
            }
        }
        clipToOutline = true

        redBackdrop = View(activity).apply {
            background = activity.card(deleteFill, cornerRadiusDp, outlined = false)
            visibility = View.INVISIBLE
        }

        deleteAction = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            background = RippleDrawable(
                ColorStateList.valueOf(0x40FFFFFF),
                android.graphics.drawable.ColorDrawable(deleteFill),
                null
            )
            isClickable = true
            isFocusable = true
            visibility = View.INVISIBLE
            contentDescription = deleteDescription
            setPadding(activity.px(8), activity.px(6), activity.px(8), activity.px(6))
            addView(
                Glyph(activity, Mark.TRASH, Color.WHITE, 19),
                LinearLayout.LayoutParams(activity.px(22), activity.px(22))
            )
            addView(
                activity.text("Delete", 11, Color.WHITE, bold = true).apply {
                    gravity = Gravity.CENTER
                    setPadding(0, activity.px(3), 0, 0)
                },
                LinearLayout.LayoutParams(BridgeActivity.WRAP, BridgeActivity.WRAP)
            )
            setOnClickListener {
                close(animated = false)
                onDelete()
            }
        }

        addView(
            redBackdrop,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)
        )
        addView(
            deleteAction,
            LayoutParams(revealWidthPx.toInt(), LayoutParams.MATCH_PARENT, Gravity.END)
        )
        addView(
            foreground,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
        )
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        measureChildWithMargins(foreground, widthMeasureSpec, 0, heightMeasureSpec, 0)
        val w = foreground.measuredWidth
        val h = foreground.measuredHeight
        val exactW = MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY)
        val exactH = MeasureSpec.makeMeasureSpec(h, MeasureSpec.EXACTLY)
        val actionW = MeasureSpec.makeMeasureSpec(revealWidthPx.toInt(), MeasureSpec.EXACTLY)
        redBackdrop.measure(exactW, exactH)
        deleteAction.measure(actionW, exactH)
        setMeasuredDimension(w, h)
    }

    private fun setRevealVisible(visible: Boolean) {
        val state = if (visible) View.VISIBLE else View.INVISIBLE
        if (redBackdrop.visibility != state) redBackdrop.visibility = state
        if (deleteAction.visibility != state) deleteAction.visibility = state
    }

    fun open(animated: Boolean = true) {
        openState = true
        setRevealVisible(true)
        onRevealStart?.invoke(this)
        animateForegroundTo(-revealWidthPx, animated, hideWhenDone = false)
    }

    fun close(animated: Boolean = true) {
        openState = false
        animateForegroundTo(0f, animated, hideWhenDone = true)
    }

    private fun animateForegroundTo(targetX: Float, animated: Boolean, hideWhenDone: Boolean) {
        foreground.animate().cancel()
        if (animated) {
            if (!hideWhenDone) setRevealVisible(true)
            foreground.animate()
                .translationX(targetX)
                .setDuration(180L)
                .setInterpolator(android.view.animation.DecelerateInterpolator())
                .withEndAction {
                    if (hideWhenDone && !openState && foreground.translationX >= -0.5f) {
                        setRevealVisible(false)
                    }
                }
                .start()
        } else {
            foreground.translationX = targetX
            setRevealVisible(!hideWhenDone)
        }
    }

    override fun onInterceptTouchEvent(ev: android.view.MotionEvent): Boolean {
        when (ev.actionMasked) {
            android.view.MotionEvent.ACTION_DOWN -> {
                foreground.animate().cancel()
                downX = ev.x
                downY = ev.y
                startTranslationX = foreground.translationX
                dragging = false
                tapForegroundToClose = openState && ev.x < (width - revealWidthPx)
                velocityTracker?.recycle()
                velocityTracker = android.view.VelocityTracker.obtain().apply { addMovement(ev) }
                return false
            }
            android.view.MotionEvent.ACTION_MOVE -> {
                velocityTracker?.addMovement(ev)
                val dx = ev.x - downX
                val dy = ev.y - downY
                val absDx = kotlin.math.abs(dx)
                val absDy = kotlin.math.abs(dy)
                if (absDx > touchSlop && absDx > absDy * 1.15f) {
                    val canSlide = (dx < 0f && startTranslationX > -revealWidthPx) ||
                        (dx > 0f && startTranslationX < 0f)
                    if (canSlide) {
                        dragging = true
                        tapForegroundToClose = false
                        setRevealVisible(true)
                        parent?.requestDisallowInterceptTouchEvent(true)
                        onRevealStart?.invoke(this)
                        return true
                    }
                }
            }
            android.view.MotionEvent.ACTION_UP -> {
                if (tapForegroundToClose) {
                    tapForegroundToClose = false
                    close(animated = true)
                    return true
                }
                recycleVelocityTracker()
            }
            android.view.MotionEvent.ACTION_CANCEL -> {
                tapForegroundToClose = false
                recycleVelocityTracker()
            }
        }
        return super.onInterceptTouchEvent(ev)
    }

    override fun onTouchEvent(ev: android.view.MotionEvent): Boolean {
        when (ev.actionMasked) {
            android.view.MotionEvent.ACTION_DOWN -> return true
            android.view.MotionEvent.ACTION_MOVE -> {
                velocityTracker?.addMovement(ev)
                val dx = ev.x - downX
                if (!dragging && kotlin.math.abs(dx) > touchSlop) {
                    dragging = true
                    setRevealVisible(true)
                    parent?.requestDisallowInterceptTouchEvent(true)
                    onRevealStart?.invoke(this)
                }
                if (dragging) {
                    val minX = -revealWidthPx * 1.12f
                    val nextX = (startTranslationX + dx).coerceIn(minX, 0f)
                    setRevealVisible(nextX < -0.5f)
                    foreground.translationX = nextX
                    return true
                }
            }
            android.view.MotionEvent.ACTION_UP,
            android.view.MotionEvent.ACTION_CANCEL -> {
                velocityTracker?.addMovement(ev)
                velocityTracker?.computeCurrentVelocity(1000)
                val vx = velocityTracker?.xVelocity ?: 0f
                recycleVelocityTracker()
                parent?.requestDisallowInterceptTouchEvent(false)
                if (dragging) {
                    dragging = false
                    val shouldOpen = vx < -450f || (vx <= 350f && foreground.translationX < -revealWidthPx * 0.35f)
                    if (shouldOpen) open(animated = true) else close(animated = true)
                    return true
                } else if (tapForegroundToClose) {
                    tapForegroundToClose = false
                    close(animated = true)
                    return true
                }
            }
        }
        return super.onTouchEvent(ev)
    }

    private fun recycleVelocityTracker() {
        velocityTracker?.recycle()
        velocityTracker = null
    }
}

internal fun BridgeActivity.swipeToDeleteCard(
    foreground: View,
    cornerRadiusDp: Int = 18,
    deleteDescription: String = "Delete",
    onRevealStart: ((SwipeDeleteRevealRow) -> Unit)? = null,
    onDelete: () -> Unit
): SwipeDeleteRevealRow = SwipeDeleteRevealRow(
    activity = this,
    foreground = foreground,
    cornerRadiusDp = cornerRadiusDp,
    deleteDescription = deleteDescription,
    onRevealStart = onRevealStart,
    onDelete = onDelete
)

