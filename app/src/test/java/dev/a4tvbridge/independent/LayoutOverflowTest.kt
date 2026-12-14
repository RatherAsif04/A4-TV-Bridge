package dev.a4tvbridge.independent

import android.content.res.Configuration
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import org.robolectric.shadows.ShadowDialog

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@ConscryptMode(ConscryptMode.Mode.OFF)
class LayoutOverflowTest {

    @Test
    fun mirrorFullscreenSizingNeverOverflowsAcrossAspectRatios() {
        val viewports = listOf(
            320 to 568,   // Compact narrow phone portrait
            360 to 640,   // Standard 16:9 portrait
            390 to 844,   // Tall 19.5:9 portrait
            640 to 360,   // Short 16:9 landscape
            844 to 390,   // Ultra-wide landscape
            580 to 580,   // Square foldable / split-screen
            1024 to 768   // Tablet landscape
        )
        val scales = listOf(0.8f, 1.0f, 1.35f)

        for ((w, h) in viewports) {
            val isLandscape = w > h
            for (scale in scales) {
                // 1. Overlay Mode: two 3x3 cross clusters + top/bottom 5-button toolbars
                val overlay = computeMirrorFullscreenSizing(w, h, scale, isLandscape = isLandscape, overlayMode = true)
                val crossClusterW = 3 * overlay.btnSideDp + 2 * overlay.buttonGapDp
                val totalOverlayW = 2 * crossClusterW + 2 * overlay.edgeMarginDp
                assertTrue(
                    "Overlay clusters ($totalOverlayW dp) overflow width ($w dp) at ${w}x$h scale=$scale",
                    totalOverlayW <= w
                )
                val crossClusterH = 3 * overlay.btnSideDp + 2 * overlay.buttonGapDp
                val totalOverlayH = crossClusterH + 2 * overlay.toolbarSideDp + 20
                assertTrue(
                    "Overlay clusters+toolbars ($totalOverlayH dp) overflow height ($h dp) at ${w}x$h scale=$scale",
                    totalOverlayH <= h
                )
                val bottomToolbarW = 5 * overlay.toolbarSideDp + 4 * overlay.toolbarGapDp
                assertTrue(
                    "Overlay toolbar ($bottomToolbarW dp) overflows width ($w dp) at ${w}x$h scale=$scale",
                    bottomToolbarW <= w
                )

                // 2. Fit Mode (Landscape side-bars OR Portrait fit)
                val fit = computeMirrorFullscreenSizing(w, h, scale, isLandscape = isLandscape, overlayMode = false)
                if (isLandscape) {
                    val railH = 5 * fit.btnSideDp + 4 * fit.buttonGapDp + 16
                    assertTrue(
                        "Landscape 5-stack rail ($railH dp) overflows height ($h dp) at ${w}x$h scale=$scale",
                        railH <= h
                    )
                    val centerStageW = w - 2 * (fit.btnSideDp + 20)
                    val centerToolbarW = 5 * fit.toolbarSideDp + 4 * fit.toolbarGapDp
                    assertTrue(
                        "Landscape center toolbar ($centerToolbarW dp) overflows center stage ($centerStageW dp) at ${w}x$h scale=$scale",
                        centerToolbarW <= centerStageW
                    )
                } else {
                    val portraitToolbarW = 5 * fit.toolbarSideDp + 4 * fit.toolbarGapDp + 20
                    assertTrue(
                        "Portrait toolbar ($portraitToolbarW dp) overflows width ($w dp) at ${w}x$h scale=$scale",
                        portraitToolbarW <= w
                    )
                    val chromeH = 2 * fit.btnSideDp + 2 * fit.toolbarSideDp + 4 * fit.portraitSectionGapDp + 24
                    assertTrue(
                        "Portrait chrome ($chromeH dp) starves video stage at ${w}x$h scale=$scale",
                        chromeH < h
                    )
                }
            }
        }
    }

    @Test
    fun connectionPulseUltraCompactLabelsStayConcise() {
        assertEquals("42ms", ConnectionPulseState(LinkHealth.HEALTHY, 42L).pillLabel(compact = true, ultraCompact = true))
        assertEquals("Live", ConnectionPulseState(LinkHealth.HEALTHY, null).pillLabel(compact = true, ultraCompact = true))
        assertEquals("Sync…", ConnectionPulseState(LinkHealth.CONNECTING, null).pillLabel(compact = true, ultraCompact = true))
        assertEquals("Offline", ConnectionPulseState(LinkHealth.STALE, null).pillLabel(compact = true, ultraCompact = true))
    }

    @Test
    @Config(qualifiers = "w320dp-h568dp-mdpi")
    fun compactNarrowViewportRendersRootShellAndDockWithoutHorizontalOverflow() {
        verifyRootAndDockNoOverflow(viewportWidthPx = 320, viewportHeightPx = 568)
    }

    @Test
    @Config(qualifiers = "w640dp-h360dp-land-mdpi")
    fun shortLandscapeViewportRendersRootShellAndAutoWrapsTallSheet() {
        verifyRootAndDockNoOverflow(viewportWidthPx = 640, viewportHeightPx = 360)

        val controller = Robolectric.buildActivity(BridgeActivity::class.java).setup()
        controller.use {
            val app = controller.get()
            app.showSheet("Tall Test Sheet") { _, frame ->
                repeat(20) { idx ->
                    frame.addView(
                        app.button("Action Item #$idx") {},
                        LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP)
                    )
                }
            }
            val dialog = ShadowDialog.getLatestDialog()
            assertNotNull("Sheet dialog should open", dialog)
            val sheet = findFirstOfType<BottomSheetLayout>(dialog.window!!.decorView)
            assertNotNull("Sheet should use BottomSheetLayout", sheet)
            assertNotNull("showSheet safety net must auto-wrap direct children into scrollChild", sheet!!.scrollChild)
            assertTrue("scrollChild must be a ScrollView", sheet.scrollChild is ScrollView)

            sheet.measure(
                View.MeasureSpec.makeMeasureSpec(640, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(360, View.MeasureSpec.AT_MOST)
            )
            assertTrue(
                "Sheet height (${sheet.measuredHeight}) must stay capped within 360px short landscape viewport",
                sheet.measuredHeight <= 360
            )
        }
    }

    @Test
    @Config(qualifiers = "w840dp-h1200dp-mdpi")
    fun tabletViewportCentersShellWithoutOverflow() {
        verifyRootAndDockNoOverflow(viewportWidthPx = 840, viewportHeightPx = 1200)
    }

    @Test
    @Config(qualifiers = "w360dp-h640dp-mdpi")
    fun allFourWidgetLayoutsScaleCleanlyAcrossGridAspectRatios() {
        val controller = Robolectric.buildActivity(BridgeActivity::class.java).setup()
        controller.use {
            val app = controller.get()
            val inflater = LayoutInflater.from(app)
            val widgetSpecs = listOf(
                R.layout.widget_tv_remote to listOf(220 to 90, 300 to 170),
                R.layout.widget_tv_dpad to listOf(160 to 160, 240 to 240),
                R.layout.widget_tv_full_remote to listOf(240 to 240, 320 to 360),
                R.layout.widget_tv_media_actions to listOf(240 to 72, 320 to 150)
            )
            for ((layoutRes, sizes) in widgetSpecs) {
                for ((w, h) in sizes) {
                    val view = inflater.inflate(layoutRes, null)
                    view.measure(
                        View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY),
                        View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY)
                    )
                    view.layout(0, 0, w, h)
                    assertNoChildOverflow(view, allowVerticalScroll = false, label = "widget:$layoutRes@${w}x$h")
                }
            }
        }
    }

    private fun verifyRootAndDockNoOverflow(viewportWidthPx: Int, viewportHeightPx: Int) {
        val controller = Robolectric.buildActivity(BridgeActivity::class.java).setup()
        controller.use {
            val app = controller.get()
            val root = app.window.decorView.findViewById<ViewGroup>(android.R.id.content).getChildAt(0)
            root.measure(
                View.MeasureSpec.makeMeasureSpec(viewportWidthPx, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(viewportHeightPx, View.MeasureSpec.EXACTLY)
            )
            root.layout(0, 0, viewportWidthPx, viewportHeightPx)
            assertNoChildOverflow(root, allowVerticalScroll = true, label = "root@${viewportWidthPx}x$viewportHeightPx")

            val dockView = app.dock(Panel.DASHBOARD, app::controls)
            dockView.measure(
                View.MeasureSpec.makeMeasureSpec(viewportWidthPx, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(viewportHeightPx, View.MeasureSpec.AT_MOST)
            )
            dockView.layout(0, 0, dockView.measuredWidth, dockView.measuredHeight)
            assertNoChildOverflow(dockView, allowVerticalScroll = false, label = "dock@${viewportWidthPx}x$viewportHeightPx")

            // Verify every dock tab label has single-line ellipsize configured
            val labels = collectViews(dockView).filterIsInstance<TextView>()
            assertEquals(5, labels.size)
            for (tv in labels) {
                assertNotNull("Dock label '${tv.text}' must set ellipsize", tv.ellipsize)
            }
        }
    }

    private fun assertNoChildOverflow(root: View, allowVerticalScroll: Boolean, label: String) {
        if (root !is ViewGroup) return
        val parentW = root.width
        val parentH = root.height
        val skipsHorizontalCheck = root is HorizontalScrollView
        val skipsVerticalCheck = allowVerticalScroll && root is ScrollView

        for (i in 0 until root.childCount) {
            val child = root.getChildAt(i)
            if (child.visibility == View.GONE) continue
            if (!skipsHorizontalCheck && parentW > 0) {
                assertTrue(
                    "[$label] Child ${child.javaClass.simpleName} right=${child.right} exceeds parent width=$parentW",
                    child.right <= parentW + 1
                )
            }
            if (!skipsVerticalCheck && parentH > 0 && root !is ScrollView) {
                // Allow slight overhang only for intentionally floating/clipChildren=false dock FABs
                val allowVerticalOverhang = !root.clipChildren
                if (!allowVerticalOverhang) {
                    assertTrue(
                        "[$label] Child ${child.javaClass.simpleName} bottom=${child.bottom} exceeds parent height=$parentH",
                        child.bottom <= parentH + 1
                    )
                }
            }
            assertNoChildOverflow(child, allowVerticalScroll, label)
        }
    }

    private fun collectViews(root: View): List<View> {
        val out = mutableListOf(root)
        if (root is ViewGroup) {
            for (i in 0 until root.childCount) {
                out += collectViews(root.getChildAt(i))
            }
        }
        return out
    }

    private inline fun <reified T : View> findFirstOfType(root: View): T? =
        collectViews(root).filterIsInstance<T>().firstOrNull()
}
