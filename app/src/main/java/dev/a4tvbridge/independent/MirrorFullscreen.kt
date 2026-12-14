package dev.a4tvbridge.independent

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.drawable.RippleDrawable
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

internal data class MirrorFullscreenSizing(
    val btnSideDp: Int,
    val toolbarSideDp: Int,
    val iconDp: Int,
    val okTextSp: Float,
    val buttonGapDp: Int,
    val toolbarGapDp: Int,
    val edgeMarginDp: Int,
    val portraitSectionGapDp: Int
)

internal fun computeMirrorFullscreenSizing(
    availWidthDp: Int,
    availHeightDp: Int,
    scale: Float,
    isLandscape: Boolean,
    overlayMode: Boolean
): MirrorFullscreenSizing {
    val safeW = availWidthDp.coerceAtLeast(240)
    val safeH = availHeightDp.coerceAtLeast(240)
    val rawBtnDp = (50f * scale).roundToInt().coerceIn(36, 66)
    val rawToolbarDp = (46f * scale).roundToInt().coerceIn(34, 60)
    val buttonGapDp = if (safeW < 380 || safeH < 380) 5 else 8
    val toolbarGapDp = if (safeW < 380) 6 else 10
    val edgeMarginDp = if (safeW < 380 || safeH < 380) 10 else 16
    val portraitSectionGapDp = if (safeH < 640) 8 else 14

    val prelimToolbarMaxW = (safeW - 2 * edgeMarginDp - 4 * toolbarGapDp) / 5
    var toolbarSideDp = rawToolbarDp.coerceAtMost(prelimToolbarMaxW.coerceAtLeast(30)).coerceAtLeast(30)

    val btnSideDp = when {
        overlayMode -> {
            // Two 3x3 cross clusters horizontally + clear top/bottom floating toolbars vertically
            val maxBtnW = (safeW - 2 * edgeMarginDp - 16 - 4 * buttonGapDp) / 6
            val maxBtnH = (safeH - 2 * toolbarSideDp - 40 - 2 * buttonGapDp) / 3
            rawBtnDp.coerceAtMost(minOf(maxBtnW, maxBtnH).coerceAtLeast(30)).coerceAtLeast(30)
        }
        isLandscape -> {
            // Two 5-button vertical side rails leaving >= 52% horizontal room for the TV stage
            val maxBtnH = (safeH - 16 - 4 * buttonGapDp) / 5
            val maxBtnW = ((safeW * 0.44f).toInt() / 2) - 20
            rawBtnDp.coerceAtMost(minOf(maxBtnW, maxBtnH).coerceAtLeast(30)).coerceAtLeast(30)
        }
        else -> {
            // Portrait fit: 5 buttons horizontally + preserve >= 38% vertical room for the TV stage
            val maxBtnW = (safeW - 28 - 4 * buttonGapDp) / 5
            val maxBtnH = ((safeH * 0.62f).toInt() - 2 * toolbarSideDp - 4 * portraitSectionGapDp - 24) / 2
            rawBtnDp.coerceAtMost(minOf(maxBtnW, maxBtnH).coerceAtLeast(32)).coerceAtLeast(32)
        }
    }

    if (!overlayMode && isLandscape) {
        val centerStageW = (safeW - 2 * (btnSideDp + 20)).coerceAtLeast(180)
        val centerToolbarMaxW = (centerStageW - 20 - 4 * toolbarGapDp) / 5
        toolbarSideDp = toolbarSideDp.coerceAtMost(centerToolbarMaxW.coerceAtLeast(30)).coerceAtLeast(30)
    }

    val effectiveScale = btnSideDp / 50f
    val iconDp = (20f * effectiveScale).roundToInt().coerceIn(13, 26)
    val okTextSp = (14f * effectiveScale).coerceIn(10f, 18f)
    return MirrorFullscreenSizing(
        btnSideDp = btnSideDp,
        toolbarSideDp = toolbarSideDp,
        iconDp = iconDp,
        okTextSp = okTextSp,
        buttonGapDp = buttonGapDp,
        toolbarGapDp = toolbarGapDp,
        edgeMarginDp = edgeMarginDp,
        portraitSectionGapDp = portraitSectionGapDp
    )
}

internal class MirrorSessionController(
    private val activity: BridgeActivity,
    private val tv: TvConnection,
    private val getSettings: () -> MirrorSettings,
    private val isPaused: () -> Boolean
) {
    private val clipboardManager =
        activity.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    private var clipListenerRegistered = false
    private var lastSyncedClip: String? = null
    private var remoteClipPollJob: Job? = null

    private val clipListener = ClipboardManager.OnPrimaryClipChangedListener {
        if (!getSettings().syncClipboard || isPaused() || activity.connection !== tv) {
            return@OnPrimaryClipChangedListener
        }
        val textVal = clipboardManager.primaryClip
            ?.takeIf { it.itemCount > 0 }
            ?.getItemAt(0)
            ?.coerceToText(activity)
            ?.toString()
            ?.trim()
            .orEmpty()
        if (textVal.isNotEmpty() && textVal != lastSyncedClip) {
            lastSyncedClip = textVal
            activity.scope.launch(Dispatchers.IO) {
                runCatching { tv.pasteClipboardText(textVal) }
            }
        }
    }

    fun syncClipboard() {
        val shouldSync = getSettings().syncClipboard && !isPaused()
        if (shouldSync && !clipListenerRegistered) {
            clipboardManager.addPrimaryClipChangedListener(clipListener)
            clipListenerRegistered = true
            remoteClipPollJob?.cancel()
            remoteClipPollJob = activity.scope.launch(Dispatchers.IO) {
                while (isActive && getSettings().syncClipboard && !isPaused() && activity.connection === tv) {
                    val remoteText = runCatching { tv.readTvClipboard()?.trim() }.getOrNull().orEmpty()
                    if (remoteText.isNotEmpty() && remoteText != lastSyncedClip) {
                        lastSyncedClip = remoteText
                        withContext(Dispatchers.Main) {
                            clipboardManager.setPrimaryClip(ClipData.newPlainText("TV Clipboard", remoteText))
                        }
                    }
                    delay(2_500L)
                }
            }
        } else if (!shouldSync && clipListenerRegistered) {
            clipboardManager.removePrimaryClipChangedListener(clipListener)
            clipListenerRegistered = false
            remoteClipPollJob?.cancel()
            remoteClipPollJob = null
        }
    }

    fun syncRemoteKeepOn(forceRestore: Boolean = false) {
        val wantOn = !forceRestore && getSettings().keepRemoteScreenOn && !isPaused()
        if (wantOn && !activity.mirrorStayOnApplied) {
            activity.mirrorStayOnApplied = true
            activity.scope.launch(Dispatchers.IO) {
                runCatching {
                    if (activity.mirrorSavedStayOn == null) {
                        activity.mirrorSavedStayOn =
                            tv.command("settings get global stay_on_while_plugged_in 2>/dev/null").text.trim()
                    }
                    tv.command("settings put global stay_on_while_plugged_in 3 2>/dev/null || true; svc power stayon true 2>/dev/null || true")
                }
            }
        } else if (!wantOn && activity.mirrorStayOnApplied) {
            activity.mirrorStayOnApplied = false
            val restoreVal = activity.mirrorSavedStayOn?.toIntOrNull()?.coerceIn(0, 7) ?: 0
            activity.scope.launch(Dispatchers.IO) {
                runCatching {
                    tv.command("settings put global stay_on_while_plugged_in $restoreVal 2>/dev/null || true")
                    if (restoreVal == 0) {
                        tv.command("svc power stayon false 2>/dev/null || true")
                    }
                }
            }
        }
    }

    fun teardown(restoreStayOn: Boolean) {
        remoteClipPollJob?.cancel()
        remoteClipPollJob = null
        if (clipListenerRegistered) {
            clipboardManager.removePrimaryClipChangedListener(clipListener)
            clipListenerRegistered = false
        }
        if (restoreStayOn) {
            syncRemoteKeepOn(forceRestore = true)
        }
    }
}

internal fun BridgeActivity.renderFullscreenMirror() {
    val tv = connection ?: return
    var settings = MirrorSettingsStore.load(this)
    if (mirrorPaused == null) {
        mirrorPaused = !settings.startVideoOnOpen
    }
    var paused = mirrorPaused ?: false
    val isLandscape =
        resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE ||
            requestedOrientation == android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE ||
            requestedOrientation == android.content.pm.ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE

    val session = MirrorSessionController(
        activity = this,
        tv = tv,
        getSettings = { settings },
        isPaused = { paused }
    )

    val outerBackdropColor = if (mirrorDarkBackdrop || dark) 0xFF070A0E.toInt() else surface
    val root = FrameLayout(this).apply {
        tag = "mirror_fullscreen_root"
        setBackgroundColor(outerBackdropColor)
    }
    val hiddenContentHost = column()

    val floatingNotice = text("", 12, onAccent, bold = true).apply {
        background = card(0xCC0F172A.toInt(), 16, outlined = false)
        setPadding(px(14), px(8), px(14), px(8))
        visibility = View.GONE
        isClickable = true
        setOnClickListener { report("") }
    }

    val viewport = MirrorLiveViewport(this) { start, end, interval ->
        sendInput { gesture(start.first, start.second, end.first, end.second, interval) }
    }.apply {
        setBackgroundColor(Color.BLACK)
        touchLocked = mirrorTouchLocked
        fillViewport = mirrorInPip || mirrorOverlayLayout
    }
    val screen = viewport.touchOverlay.apply {
        placeholderText = if (paused) "Stream paused · Tap Video to start" else "Waiting for first TV frame…"
    }

    val dimScrim = View(this).apply {
        setBackgroundColor(0x52000000)
        visibility = if (mirrorDarkBackdrop && !mirrorInPip) View.VISIBLE else View.GONE
        isClickable = false
        isFocusable = false
    }

    val streamEngine = MirrorLiveStreamEngine(
        scope = scope,
        tv = tv,
        viewport = viewport,
        getSettings = { settings },
        isPaused = { paused },
        onStatusChanged = { _, _ -> },
        onError = { error ->
            if (isConnectionLostError(error)) {
                handleConnectionLost(tv)
            } else {
                report(error.message?.take(150) ?: "The TV stream could not be read.", NoticeTone.ERROR)
            }
        }
    )

    activeMirrorStreamStop = { streamEngine.stop() }

    // Pure Picture-in-Picture mode: show unobstructed live video only
    if (mirrorInPip) {
        root.setBackgroundColor(Color.BLACK)
        root.addView(viewport, FrameLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.MATCH))
        root.addView(floatingNotice, FrameLayout.LayoutParams(BridgeActivity.WRAP, BridgeActivity.WRAP, Gravity.TOP or Gravity.CENTER_HORIZONTAL))
        viewport.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) {
                if (!paused) streamEngine.start()
            }
            override fun onViewDetachedFromWindow(v: View) {
                streamEngine.stop()
            }
        })
        bindFullscreenMirrorRoot(root, hiddenContentHost, floatingNotice)
        if (!paused) streamEngine.start()
        return
    }

    // Translucent button surface honoring buttonBgOpacity + dark backdrop mode
    fun overlayButtonBg(opacity: Float, active: Boolean = false, radiusDp: Int = 14): RippleDrawable {
        val alpha = (opacity.coerceIn(MirrorSettings.MIN_BG_OPACITY, MirrorSettings.MAX_BG_OPACITY) * 255f).roundToInt()
        val base = when {
            active -> accentStrong
            mirrorDarkBackdrop || dark -> 0xFF1E293B.toInt()
            else -> tint
        }
        val fill = Color.argb(alpha, Color.red(base), Color.green(base), Color.blue(base))
        val strokeColor = if (active) accent else Color.argb((alpha * 0.7f).roundToInt().coerceAtLeast(60), Color.red(edge), Color.green(edge), Color.blue(edge))
        val shape = card(fill, radiusDp, outlined = false).apply {
            setStroke(px(1), strokeColor)
        }
        return RippleDrawable(ColorStateList.valueOf(ripple), shape, null)
    }

    fun overlayIconColor(active: Boolean = false): Int = when {
        active -> onAccent
        mirrorDarkBackdrop || dark -> 0xFFF8FAFC.toInt()
        else -> ink
    }

    val scale = settings.buttonSizeScale
    val opacity = settings.buttonBgOpacity
    val fsSizing = computeMirrorFullscreenSizing(
        availWidthDp = resources.configuration.screenWidthDp,
        availHeightDp = resources.configuration.screenHeightDp,
        scale = scale,
        isLandscape = isLandscape,
        overlayMode = mirrorOverlayLayout
    )
    val btnSidePx = px(fsSizing.btnSideDp)
    val toolbarSidePx = px(fsSizing.toolbarSideDp)
    val iconPx = px(fsSizing.iconDp)
    val okTextSp = fsSizing.okTextSp
    val btnGapPx = px(fsSizing.buttonGapDp)
    val toolbarGapPx = px(fsSizing.toolbarGapDp)
    val edgeMarginPx = px(fsSizing.edgeMarginDp)

    fun squareIconBtn(
        mark: Mark,
        desc: String,
        sizePx: Int = btnSidePx,
        active: Boolean = false,
        onClick: () -> Unit
    ): ImageButton = ImageButton(this).apply {
        contentDescription = desc
        setImageDrawable(BridgeIcon(mark, overlayIconColor(active), iconPx))
        scaleType = ImageView.ScaleType.CENTER
        background = overlayButtonBg(opacity, active = active)
        setOnClickListener { onClick() }
        layoutParams = LinearLayout.LayoutParams(sizePx, sizePx)
    }

    fun squareLabelBtn(
        label: String,
        desc: String,
        sizePx: Int = btnSidePx,
        onClick: () -> Unit
    ) = button(label, desc, action = onClick).apply {
        setTextColor(overlayIconColor(false))
        textSize = okTextSp
        minWidth = 0
        minimumWidth = 0
        minHeight = 0
        minimumHeight = 0
        setPadding(0, 0, 0, 0)
        gravity = Gravity.CENTER
        background = overlayButtonBg(opacity)
        layoutParams = LinearLayout.LayoutParams(sizePx, sizePx)
    }

    fun togglePaused() {
        paused = !paused
        mirrorPaused = paused
        if (paused) streamEngine.stop()
        screen.placeholderText = if (paused) "Stream paused · Tap Video to start" else "Waiting for first TV frame…"
        session.syncRemoteKeepOn()
        session.syncClipboard()
        refresh()
    }

    // Top 4-button floating toolbar: Fullscreen Overlay/Fit | Dark Backdrop | Rotate | Lock Touch
    fun buildTopToolbar(): LinearLayout = row().apply {
        tag = "mirror_fullscreen_top_toolbar"
        gravity = Gravity.CENTER
        val gap = toolbarGapPx
        val layoutBtn = squareIconBtn(
            mark = if (mirrorOverlayLayout) Mark.FIT_SCREEN else Mark.FULLSCREEN,
            desc = if (mirrorOverlayLayout) "Switch to Side-Bars Fit Layout" else "Switch to Edge-to-Edge Overlay Layout",
            sizePx = toolbarSidePx,
            active = mirrorOverlayLayout
        ) {
            mirrorOverlayLayout = !mirrorOverlayLayout
            refresh()
        }
        val darkBtn = squareIconBtn(
            mark = Mark.MOON,
            desc = "Toggle Dark Backdrop",
            sizePx = toolbarSidePx,
            active = mirrorDarkBackdrop
        ) {
            mirrorDarkBackdrop = !mirrorDarkBackdrop
            refresh()
        }
        val rotateBtn = squareIconBtn(
            mark = Mark.ROTATE_SCREEN,
            desc = "Rotate Screen Mirror",
            sizePx = toolbarSidePx,
            active = settings.syncRemoteRotation
        ) {
            rotateMirrorScreen(settings.syncRemoteRotation)
        }
        val lockBtn = squareIconBtn(
            mark = Mark.BLOCK,
            desc = if (mirrorTouchLocked) "Unlock Video Touch Input" else "Lock Video Touch Input",
            sizePx = toolbarSidePx,
            active = mirrorTouchLocked
        ) {
            mirrorTouchLocked = !mirrorTouchLocked
            screen.touchLocked = mirrorTouchLocked
            report(
                if (mirrorTouchLocked) "Video touch input locked." else "Video touch input unlocked.",
                NoticeTone.INFO
            )
            refresh()
        }
        listOf(layoutBtn, darkBtn, rotateBtn, lockBtn).forEachIndexed { idx, v ->
            addView(v, LinearLayout.LayoutParams(toolbarSidePx, toolbarSidePx).apply {
                if (idx > 0) marginStart = gap
            })
        }
    }

    // Bottom 5-button floating toolbar: Settings | Toggle Controls | Hide Toolbars | PiP | Close Fullscreen
    fun buildBottomToolbar(): LinearLayout = row().apply {
        tag = "mirror_fullscreen_bottom_toolbar"
        gravity = Gravity.CENTER
        val gap = toolbarGapPx
        val settingsBtn = squareIconBtn(
            mark = Mark.SETTINGS,
            desc = "Mirroring Settings",
            sizePx = toolbarSidePx
        ) {
            showMirrorSettingsSheet { updated ->
                settings = updated
                session.syncRemoteKeepOn()
                session.syncClipboard()
                refresh()
            }
        }
        val controlsBtn = squareIconBtn(
            mark = Mark.REMOTE,
            desc = if (mirrorControlsVisible) "Hide Control Buttons" else "Show Control Buttons",
            sizePx = toolbarSidePx,
            active = !mirrorControlsVisible
        ) {
            mirrorControlsVisible = !mirrorControlsVisible
            refresh()
        }
        val minimizeBtn = squareIconBtn(
            mark = Mark.MINUS,
            desc = "Hide Mirror Toolbars",
            sizePx = toolbarSidePx
        ) {
            mirrorToolbarsHidden = true
            refresh()
        }
        val pipBtn = squareIconBtn(
            mark = Mark.PIP,
            desc = "Picture-in-Picture Mode",
            sizePx = toolbarSidePx
        ) {
            enterMirrorPictureInPicture()
        }
        val closeBtn = squareIconBtn(
            mark = Mark.CLOSE,
            desc = "Exit Fullscreen Mirror",
            sizePx = toolbarSidePx
        ) {
            exitMirrorFullscreen(restoreOrientation = true)
        }
        listOf(settingsBtn, controlsBtn, minimizeBtn, pipBtn, closeBtn).forEachIndexed { idx, v ->
            addView(v, LinearLayout.LayoutParams(toolbarSidePx, toolbarSidePx).apply {
                if (idx > 0) marginStart = gap
            })
        }
    }

    // Linear 5-button D-Pad (vertical in Landscape side rail, horizontal in Portrait)
    fun buildLinearDpad(vertical: Boolean): LinearLayout =
        (if (vertical) column() else row()).apply {
            tag = "mirror_fs_dpad_linear"
            gravity = Gravity.CENTER
            val gap = btnGapPx
            val buttons = listOf<View>(
                squareIconBtn(Mark.UP, "Up") { sendKey(19) },
                squareIconBtn(Mark.LEFT, "Left") { sendKey(21) },
                squareLabelBtn("OK", "Select") { sendKey(23) },
                squareIconBtn(Mark.RIGHT, "Right") { sendKey(22) },
                squareIconBtn(Mark.DOWN, "Down") { sendKey(20) }
            )
            buttons.forEachIndexed { idx, v ->
                val lp = if (vertical) {
                    LinearLayout.LayoutParams(btnSidePx, btnSidePx).apply { if (idx > 0) topMargin = gap }
                } else {
                    LinearLayout.LayoutParams(0, btnSidePx, 1f).apply { if (idx > 0) marginStart = gap }
                }
                addView(v, lp)
            }
        }

    // Linear 5-button Action bar (Screenshot, Video Toggle, Home, Keyboard, Back)
    fun buildLinearActions(vertical: Boolean): LinearLayout =
        (if (vertical) column() else row()).apply {
            tag = "mirror_fs_actions_linear"
            gravity = Gravity.CENTER
            val gap = btnGapPx
            val buttons = listOf<View>(
                squareIconBtn(Mark.PHOTO, "Screenshot") { saveScreenshot() },
                squareIconBtn(
                    mark = if (paused) Mark.VIDEO_OFF else Mark.VIDEO,
                    desc = if (paused) "Resume video stream" else "Pause video stream",
                    active = paused
                ) { togglePaused() },
                squareIconBtn(Mark.HOME, "Home on TV") { sendKey(3) },
                squareIconBtn(Mark.KEYBOARD, "Quick TV Keyboard") { showMirrorKeyboardDialog() },
                squareIconBtn(Mark.BACK, "Back on TV") { sendKey(4) }
            )
            buttons.forEachIndexed { idx, v ->
                val lp = if (vertical) {
                    LinearLayout.LayoutParams(btnSidePx, btnSidePx).apply { if (idx > 0) topMargin = gap }
                } else {
                    LinearLayout.LayoutParams(0, btnSidePx, 1f).apply { if (idx > 0) marginStart = gap }
                }
                addView(v, lp)
            }
        }

    // 3x3 Cross D-Pad (Screenshot 2 left cluster)
    fun buildCrossDpad(): LinearLayout = column().apply {
        tag = "mirror_fs_dpad_cross"
        gravity = Gravity.CENTER
        val gap = btnGapPx
        val topRow = row().apply {
            gravity = Gravity.CENTER
            addView(squareIconBtn(Mark.UP, "Up") { sendKey(19) }, LinearLayout.LayoutParams(btnSidePx, btnSidePx))
        }
        val midRow = row().apply {
            gravity = Gravity.CENTER
            addView(squareIconBtn(Mark.LEFT, "Left") { sendKey(21) }, LinearLayout.LayoutParams(btnSidePx, btnSidePx))
            addView(squareLabelBtn("OK", "Select") { sendKey(23) }, LinearLayout.LayoutParams(btnSidePx, btnSidePx).apply { marginStart = gap })
            addView(squareIconBtn(Mark.RIGHT, "Right") { sendKey(22) }, LinearLayout.LayoutParams(btnSidePx, btnSidePx).apply { marginStart = gap })
        }
        val botRow = row().apply {
            gravity = Gravity.CENTER
            addView(squareIconBtn(Mark.DOWN, "Down") { sendKey(20) }, LinearLayout.LayoutParams(btnSidePx, btnSidePx))
        }
        addView(topRow, LinearLayout.LayoutParams(BridgeActivity.WRAP, BridgeActivity.WRAP).apply { bottomMargin = gap })
        addView(midRow, LinearLayout.LayoutParams(BridgeActivity.WRAP, BridgeActivity.WRAP).apply { bottomMargin = gap })
        addView(botRow, LinearLayout.LayoutParams(BridgeActivity.WRAP, BridgeActivity.WRAP))
    }

    // 3x3 Cross Action Pad (Screenshot 2 right cluster: Video top, Screenshot/Home/Back middle, Keyboard bottom)
    fun buildCrossActions(): LinearLayout = column().apply {
        tag = "mirror_fs_actions_cross"
        gravity = Gravity.CENTER
        val gap = btnGapPx
        val topRow = row().apply {
            gravity = Gravity.CENTER
            addView(
                squareIconBtn(
                    mark = if (paused) Mark.VIDEO_OFF else Mark.VIDEO,
                    desc = if (paused) "Resume video stream" else "Pause video stream",
                    active = paused
                ) { togglePaused() },
                LinearLayout.LayoutParams(btnSidePx, btnSidePx)
            )
        }
        val midRow = row().apply {
            gravity = Gravity.CENTER
            addView(squareIconBtn(Mark.PHOTO, "Screenshot") { saveScreenshot() }, LinearLayout.LayoutParams(btnSidePx, btnSidePx))
            addView(squareIconBtn(Mark.HOME, "Home on TV") { sendKey(3) }, LinearLayout.LayoutParams(btnSidePx, btnSidePx).apply { marginStart = gap })
            addView(squareIconBtn(Mark.BACK, "Back on TV") { sendKey(4) }, LinearLayout.LayoutParams(btnSidePx, btnSidePx).apply { marginStart = gap })
        }
        val botRow = row().apply {
            gravity = Gravity.CENTER
            addView(squareIconBtn(Mark.KEYBOARD, "Quick TV Keyboard") { showMirrorKeyboardDialog() }, LinearLayout.LayoutParams(btnSidePx, btnSidePx))
        }
        addView(topRow, LinearLayout.LayoutParams(BridgeActivity.WRAP, BridgeActivity.WRAP).apply { bottomMargin = gap })
        addView(midRow, LinearLayout.LayoutParams(BridgeActivity.WRAP, BridgeActivity.WRAP).apply { bottomMargin = gap })
        addView(botRow, LinearLayout.LayoutParams(BridgeActivity.WRAP, BridgeActivity.WRAP))
    }

    val topToolbar = buildTopToolbar()
    val bottomToolbar = buildBottomToolbar()
    if (mirrorToolbarsHidden) {
        topToolbar.visibility = View.GONE
        bottomToolbar.visibility = View.GONE
    }

    val restoreToolbarsPill = button("Show Controls", "Show Mirror Toolbars") {
        mirrorToolbarsHidden = false
        refresh()
    }.apply {
        textSize = 12f
        setTextColor(overlayIconColor(false))
        minHeight = px(40)
        minimumHeight = px(40)
        setPadding(px(14), px(6), px(14), px(6))
        background = overlayButtonBg(0.85f, radiusDp = 20)
        visibility = if (mirrorToolbarsHidden) View.VISIBLE else View.GONE
    }

    if (mirrorOverlayLayout) {
        // MODE 2 (Screenshot 2): Edge-to-Edge Fullscreen Video + Translucent Cross D-Pad & Cross Action Pad Overlays
        root.setBackgroundColor(Color.BLACK)
        root.addView(viewport, FrameLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.MATCH))
        root.addView(dimScrim, FrameLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.MATCH))

        val overlaySafeArea = FrameLayout(this).apply { tag = "mirror_overlay_safe_area" }
        if (mirrorControlsVisible && !mirrorToolbarsHidden) {
            val leftCluster = if (settings.swapButtonPositions) buildCrossActions() else buildCrossDpad()
            val rightCluster = if (settings.swapButtonPositions) buildCrossDpad() else buildCrossActions()
            overlaySafeArea.addView(
                leftCluster,
                FrameLayout.LayoutParams(BridgeActivity.WRAP, BridgeActivity.WRAP, Gravity.START or Gravity.CENTER_VERTICAL).apply {
                    marginStart = edgeMarginPx
                }
            )
            overlaySafeArea.addView(
                rightCluster,
                FrameLayout.LayoutParams(BridgeActivity.WRAP, BridgeActivity.WRAP, Gravity.END or Gravity.CENTER_VERTICAL).apply {
                    marginEnd = edgeMarginPx
                }
            )
        }
        overlaySafeArea.addView(
            topToolbar,
            FrameLayout.LayoutParams(BridgeActivity.WRAP, BridgeActivity.WRAP, Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply {
                topMargin = px(10)
            }
        )
        overlaySafeArea.addView(
            bottomToolbar,
            FrameLayout.LayoutParams(BridgeActivity.WRAP, BridgeActivity.WRAP, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply {
                bottomMargin = px(10)
            }
        )
        overlaySafeArea.addView(
            restoreToolbarsPill,
            FrameLayout.LayoutParams(BridgeActivity.WRAP, BridgeActivity.WRAP, Gravity.BOTTOM or Gravity.END).apply {
                marginEnd = edgeMarginPx
                bottomMargin = px(12)
            }
        )
        ViewCompat.setOnApplyWindowInsetsListener(overlaySafeArea) { view, insets ->
            val cutout = insets.getInsets(WindowInsetsCompat.Type.displayCutout())
            view.setPadding(cutout.left, cutout.top, cutout.right, cutout.bottom)
            insets
        }
        root.addView(overlaySafeArea, FrameLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.MATCH))
    } else if (isLandscape) {
        // MODE 1 (Screenshot 1): Landscape Side-Bars Fit Mode (Left 5-stack | Center Video + Floating Toolbars | Right 5-stack)
        val railBg = if (mirrorDarkBackdrop || dark) 0xFF0A0E14.toInt() else surface
        val hLayout = row().apply {
            tag = "mirror_landscape_sidebars_layout"
            setBackgroundColor(railBg)
        }
        val leftRail = FrameLayout(this).apply {
            tag = "mirror_left_rail"
            setBackgroundColor(railBg)
            setPadding(px(10), px(8), px(10), px(8))
            visibility = if (mirrorControlsVisible) View.VISIBLE else View.GONE
            val cluster = if (settings.swapButtonPositions) buildLinearActions(vertical = true) else buildLinearDpad(vertical = true)
            addView(cluster, FrameLayout.LayoutParams(BridgeActivity.WRAP, BridgeActivity.WRAP, Gravity.CENTER))
        }
        val rightRail = FrameLayout(this).apply {
            tag = "mirror_right_rail"
            setBackgroundColor(railBg)
            setPadding(px(10), px(8), px(10), px(8))
            visibility = if (mirrorControlsVisible) View.VISIBLE else View.GONE
            val cluster = if (settings.swapButtonPositions) buildLinearDpad(vertical = true) else buildLinearActions(vertical = true)
            addView(cluster, FrameLayout.LayoutParams(BridgeActivity.WRAP, BridgeActivity.WRAP, Gravity.CENTER))
        }
        val centerStage = FrameLayout(this).apply {
            setBackgroundColor(Color.BLACK)
            addView(viewport, FrameLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.MATCH))
            addView(dimScrim, FrameLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.MATCH))
            addView(
                topToolbar,
                FrameLayout.LayoutParams(BridgeActivity.WRAP, BridgeActivity.WRAP, Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply {
                    topMargin = px(14)
                }
            )
            addView(
                bottomToolbar,
                FrameLayout.LayoutParams(BridgeActivity.WRAP, BridgeActivity.WRAP, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply {
                    bottomMargin = px(14)
                }
            )
            addView(
                restoreToolbarsPill,
                FrameLayout.LayoutParams(BridgeActivity.WRAP, BridgeActivity.WRAP, Gravity.BOTTOM or Gravity.END).apply {
                    marginEnd = px(14)
                    bottomMargin = px(14)
                }
            )
        }
        hLayout.addView(leftRail, LinearLayout.LayoutParams(BridgeActivity.WRAP, BridgeActivity.MATCH))
        hLayout.addView(centerStage, LinearLayout.LayoutParams(0, BridgeActivity.MATCH, 1f))
        hLayout.addView(rightRail, LinearLayout.LayoutParams(BridgeActivity.WRAP, BridgeActivity.MATCH))
        ViewCompat.setOnApplyWindowInsetsListener(hLayout) { view, insets ->
            val cutout = insets.getInsets(WindowInsetsCompat.Type.displayCutout())
            view.setPadding(cutout.left, cutout.top, cutout.right, cutout.bottom)
            insets
        }
        root.addView(hLayout, FrameLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.MATCH))
    } else {
        // MODE 3: Portrait Fullscreen Layout (Top 5-bar -> Top 4-util -> Center Video -> Bottom 5-util -> Bottom 5-bar)
        val portraitBg = if (mirrorDarkBackdrop || dark) 0xFF0A0E14.toInt() else surface
        val vLayout = column().apply {
            tag = "mirror_portrait_fullscreen_layout"
            setBackgroundColor(portraitBg)
            setPadding(px(14), px(16), px(14), px(16))
        }
        val topControls = if (settings.swapButtonPositions) buildLinearActions(vertical = false) else buildLinearDpad(vertical = false)
        val bottomControls = if (settings.swapButtonPositions) buildLinearDpad(vertical = false) else buildLinearActions(vertical = false)
        if (!mirrorControlsVisible) {
            topControls.visibility = View.GONE
            bottomControls.visibility = View.GONE
        }
        val videoStage = FrameLayout(this).apply {
            setBackgroundColor(Color.BLACK)
            addView(viewport, FrameLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.MATCH))
            addView(dimScrim, FrameLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.MATCH))
            addView(
                restoreToolbarsPill,
                FrameLayout.LayoutParams(BridgeActivity.WRAP, BridgeActivity.WRAP, Gravity.BOTTOM or Gravity.END).apply {
                    marginEnd = px(12)
                    bottomMargin = px(12)
                }
            )
        }
        val sectionGapPx = px(fsSizing.portraitSectionGapDp)
        vLayout.addView(topControls, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = sectionGapPx })
        vLayout.addView(topToolbar, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = sectionGapPx })
        vLayout.addView(videoStage, LinearLayout.LayoutParams(BridgeActivity.MATCH, 0, 1f).apply { bottomMargin = sectionGapPx })
        vLayout.addView(bottomToolbar, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = sectionGapPx })
        vLayout.addView(bottomControls, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP))
        ViewCompat.setOnApplyWindowInsetsListener(vLayout) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            view.setPadding(bars.left + px(14), bars.top + px(12), bars.right + px(14), bars.bottom + px(12))
            insets
        }
        root.addView(vLayout, FrameLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.MATCH))
    }

    root.addView(
        floatingNotice,
        FrameLayout.LayoutParams(BridgeActivity.WRAP, BridgeActivity.WRAP, Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply {
            topMargin = px(72)
        }
    )

    viewport.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
        override fun onViewAttachedToWindow(v: View) {
            session.syncRemoteKeepOn()
            session.syncClipboard()
            if (!paused) streamEngine.start()
        }

        override fun onViewDetachedFromWindow(v: View) {
            streamEngine.stop()
            // Only restore TV stay-on if leaving Mirror entirely (not when redrawing for rotation/overlay toggle)
            session.teardown(restoreStayOn = !isMirrorPanelActive())
        }
    })

    bindFullscreenMirrorRoot(root, hiddenContentHost, floatingNotice)
    session.syncRemoteKeepOn()
    session.syncClipboard()
    if (!paused) streamEngine.start()
}
