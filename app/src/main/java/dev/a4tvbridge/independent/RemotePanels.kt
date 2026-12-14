package dev.a4tvbridge.independent

import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.RippleDrawable
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.min
import kotlin.math.roundToInt

internal data class RemoteLayoutMetrics(
    val compact: Boolean,
    val titleSizeSp: Int,
    val subtitleSizeSp: Int,
    val headerBottomDp: Int,
    val sectionGapDp: Int,
    val padGapDp: Int,
    val modeBarHeightDp: Int,
    val captureMinHeightDp: Int,
    val captureLabelSp: Int,
    val navHeightDp: Int,
    val splitCardPadDp: Int,
    val splitBtnHeightDp: Int,
    val textCardPadDp: Int,
    val showTextHelper: Boolean,
    val initialPadHeightDp: Int,
    val minPadHeightDp: Int,
    val maxPadHeightDp: Int
)

internal fun computeRemoteLayoutMetrics(availWidthDp: Int, availHeightDp: Int): RemoteLayoutMetrics {
    val safeW = availWidthDp.coerceAtLeast(280)
    val safeH = availHeightDp.coerceAtLeast(420)
    val compact = safeH < 610
    val spacious = safeH >= 710

    val headerBottom = when {
        compact -> 6
        spacious -> 10
        else -> 8
    }
    val sectionGap = when {
        compact -> 6
        spacious -> 10
        else -> 8
    }
    val padGap = when {
        compact -> 6
        spacious -> 12
        else -> 8
    }
    val modeBarH = if (compact) 44 else 48
    val captureMinH = if (spacious) 52 else 48
    val captureLabelSp = if (safeW < 340) 10 else if (safeW < 380) 11 else 12
    val navH = 48
    val splitCardPad = when {
        compact -> 6
        spacious -> 10
        else -> 8
    }
    val splitBtnH = if (spacious) 52 else 48
    val textCardPad = if (spacious) 12 else 8
    val showTextHelper = !compact

    val estimatedFixedDp =
        (if (compact) 46 else if (spacious) 58 else 50) + // header + subtitle + gap
            (modeBarH + sectionGap) +
            (captureMinH + sectionGap) +
            (navH + sectionGap) +
            (splitCardPad * 2 + 16 + splitBtnH + sectionGap) +
            (textCardPad * 2 + 16 + 48 + (if (spacious) 44 else 38) + (if (spacious) 18 else 0) + 4) +
            (padGap * 2) + 4

    val maxPad = minOf(safeW - 12, 296).coerceAtLeast(148)
    val minPad = 136
    val initialPad = (safeH - estimatedFixedDp).coerceIn(minPad, maxPad)

    return RemoteLayoutMetrics(
        compact = compact,
        titleSizeSp = if (compact) 20 else if (spacious) 24 else 22,
        subtitleSizeSp = if (spacious) 13 else 12,
        headerBottomDp = headerBottom,
        sectionGapDp = sectionGap,
        padGapDp = padGap,
        modeBarHeightDp = modeBarH,
        captureMinHeightDp = captureMinH,
        captureLabelSp = captureLabelSp,
        navHeightDp = navH,
        splitCardPadDp = splitCardPad,
        splitBtnHeightDp = splitBtnH,
        textCardPadDp = textCardPad,
        showTextHelper = showTextHelper,
        initialPadHeightDp = initialPad,
        minPadHeightDp = minPad,
        maxPadHeightDp = maxPad
    )
}

internal fun BridgeActivity.pinnedPackages(tv: TvConnection): Set<String> {
    val key = "pinned-${tv.serial}"
    preferences.getStringSet(key, null)?.let { return it }
    val safe = tv.serial.replace(Regex("[^A-Za-z0-9._-]"), "_").take(64)
    if (safe in setOf("", ".", "..")) return emptySet()
    val file = File(filesDir, "tvs/$safe/pinned.txt")
    if (!file.isFile || file.length() > 64_000) return emptySet()
    return file.readLines().mapNotNull { runCatching { packageId(it.trim()) }.getOrNull() }.toSet()
}

internal fun BridgeActivity.setPinned(tv: TvConnection, id: String, enabled: Boolean) {
    val old = pinnedPackages(tv)
    preferences.edit().putStringSet("pinned-${tv.serial}", if (enabled) old + id else old - id).apply()
}

internal fun BridgeActivity.remote() {
    val tv = connection
    val btOnly = tv == null
    if (btOnly && !BluetoothHidController.isReadyForFastInput(this)) return
    val initialBtSnap = BluetoothHidController.currentStatus(this)
    val btHostTitle = initialBtSnap.hostName?.takeIf { it.isNotBlank() } ?: "Bluetooth Device"
    val macroRecorder = RemoteMacroRecorder()
    var syncMacroUi: (() -> Unit)? = null
    fun sendRemoteKey(code: Int) {
        if (macroRecorder.isRecording) {
            macroRecorder.recordKey(code)
            syncMacroUi?.invoke()
        }
        sendKey(code)
    }

    val density = resources.displayMetrics.density.coerceAtLeast(1f)
    val initialAvailW = (resources.configuration.screenWidthDp - 36).coerceIn(280, 604)
    val initialAvailH = (resources.configuration.screenHeightDp - 124).coerceAtLeast(420)
    var currentMetrics = computeRemoteLayoutMetrics(initialAvailW, initialAvailH)

    content.setPadding(0, px(2), 0, px(8))

    // Adaptive Header + Hardware Volume Keys toggle chip
    val titleView = text("Remote Control", currentMetrics.titleSizeSp, bold = true).apply {
        setPadding(0, 0, 0, px(2))
    }
    val subtitleText = if (tv != null) {
        "${tvTitle() ?: tv.model} · Live remote"
    } else {
        "$btHostTitle · BT HID (${initialBtSnap.activeProfile.shortLabel})"
    }
    val subtitleView = text(subtitleText, currentMetrics.subtitleSizeSp, muted).apply {
        isSingleLine = true
        ellipsize = android.text.TextUtils.TruncateAt.END
        setPadding(0, 0, 0, px(currentMetrics.headerBottomDp))
    }
    val titleCol = column().apply {
        addView(titleView)
        addView(subtitleView)
    }
    val hwVolChip = text("", 11, ink, bold = true).apply {
        gravity = Gravity.CENTER
        minHeight = px(40)
        minimumHeight = px(40)
        setPadding(px(10), px(4), px(10), px(4))
        isClickable = true
        isFocusable = true
        contentDescription = "Toggle phone hardware volume keys for TV"
    }
    fun syncHwVolChip() {
        val enabled = hardwareVolumeKeysEnabled()
        hwVolChip.text = if (enabled) "Vol Keys: On" else "Vol Keys: Off"
        hwVolChip.setTextColor(if (enabled) accent else muted)
        hwVolChip.background = interactiveBackground(
            card(if (enabled) tint else surfaceElevated, 12, outlined = false).apply {
                setStroke(px(1), if (enabled) accent else edge)
            },
            radius = 12
        )
    }
    syncHwVolChip()
    hwVolChip.setOnClickListener {
        val next = !hardwareVolumeKeysEnabled()
        preferences.edit().putBoolean("hw_volume_keys", next).apply()
        syncHwVolChip()
        report(
            if (next) "Phone hardware volume buttons now control TV volume."
            else "Phone hardware volume buttons restored to phone volume.",
            NoticeTone.INFO
        )
    }
    val btFastChip = text("", 11, ink, bold = true).apply {
        gravity = Gravity.CENTER
        minHeight = px(40)
        minimumHeight = px(40)
        setPadding(px(10), px(4), px(10), px(4))
        isClickable = true
        isFocusable = true
        isLongClickable = true
        contentDescription = "Open Hybrid Dual Connectivity (Bluetooth HID + Wi-Fi) settings"
        setOnClickListener { showBluetoothHidSheet() }
        setOnLongClickListener {
            val st = BluetoothHidController.currentStatus(this@remote)
            val addr = st.hostAddress
            if (st.state == BtHidConnectionState.CONNECTED && !addr.isNullOrBlank()) {
                showBluetoothHostProfilePicker(addr, st.hostName ?: addr)
                true
            } else {
                false
            }
        }
    }
    fun syncBtFastChip() {
        val btSnap = BluetoothHidController.currentStatus(this)
        val btActive = BluetoothHidController.isReadyForFastInput(this)
        btFastChip.text = when {
            btActive && connection != null -> "BT + Wi-Fi"
            btActive -> "BT · ${btSnap.activeProfile.shortLabel}"
            else -> "BT Fast"
        }
        if (connection == null && btActive) {
            val hName = btSnap.hostName?.takeIf { it.isNotBlank() } ?: "Bluetooth Device"
            subtitleView.text = "$hName · BT HID (${btSnap.activeProfile.shortLabel})"
        }
        btFastChip.setTextColor(if (btActive) green else muted)
        btFastChip.background = interactiveBackground(
            card(if (btActive) greenBg else surfaceElevated, 12, outlined = false).apply {
                setStroke(px(1), if (btActive) greenStroke else edge)
            },
            radius = 12
        )
    }
    syncBtFastChip()
    val btHeaderListener: (BtHidStatusSnapshot) -> Unit = {
        runOnUiThread {
            if (!isFinishing && !isDestroyed) syncBtFastChip()
        }
    }
    btFastChip.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
        override fun onViewAttachedToWindow(v: View) {
            BluetoothHidController.addListener(btHeaderListener)
            syncBtFastChip()
        }
        override fun onViewDetachedFromWindow(v: View) {
            BluetoothHidController.removeListener(btHeaderListener)
        }
    })
    val narrowRemoteHeader = resources.configuration.screenWidthDp < 375 || resources.configuration.fontScale > 1.15f
    btFastChip.isSingleLine = true
    btFastChip.maxLines = 1
    btFastChip.ellipsize = android.text.TextUtils.TruncateAt.END
    val headerBox = if (narrowRemoteHeader) {
        column().apply {
            addView(titleCol, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP))
            val chipStrip = row().apply {
                gravity = Gravity.CENTER_VERTICAL
                addView(btFastChip, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f).apply { marginEnd = px(6) })
                addView(hwVolChip, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f))
            }
            addView(chipStrip, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
                bottomMargin = px(currentMetrics.sectionGapDp)
            })
        }
    } else {
        row().apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(titleCol, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f).apply { marginEnd = px(6) })
            addView(btFastChip, LinearLayout.LayoutParams(BridgeActivity.WRAP, BridgeActivity.WRAP).apply { marginEnd = px(6) })
            addView(hwVolChip, LinearLayout.LayoutParams(BridgeActivity.WRAP, BridgeActivity.WRAP))
        }
    }
    content.addView(headerBox, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP))

    // Full-width segmented D-Pad / Touchpad / Air Mouse bar (all 3 switch inline)
    val modes = row().apply {
        setPadding(px(4), px(4), px(4), px(4))
        background = card(field, 15, outlined = true)
    }
    val touchSurface = RemotePad(this) { code -> sendRemoteKey(code) }
    val initialStageMode = pendingRemoteStartMode
    pendingRemoteStartMode = RemoteStageMode.DPAD
    var stageMode = initialStageMode
    var syncStageMode: ((RemoteStageMode) -> Unit)? = null

    fun styleMode(btn: android.widget.Button, active: Boolean, isAirMouse: Boolean = false) {
        btn.isSelected = active
        btn.background = if (active) {
            card(if (isAirMouse) purple else accentPill, 11, outlined = false).apply {
                if (dark) setStroke(px(1), if (isAirMouse) purple else accent)
            }
        } else null
        btn.setTextColor(if (active) Color.WHITE else dim)
    }

    val dpadModeBtn = textButton("D-Pad") {
        syncStageMode?.invoke(RemoteStageMode.DPAD)
    }.apply {
        textSize = 14f
        minHeight = px(36)
        minimumHeight = px(36)
    }
    val touchModeBtn = textButton("Touchpad") {
        syncStageMode?.invoke(RemoteStageMode.TOUCHPAD)
    }.apply {
        textSize = 14f
        minHeight = px(36)
        minimumHeight = px(36)
    }
    val mouseModeBtn: android.widget.Button = textButton("Air Mouse") {
        syncStageMode?.invoke(RemoteStageMode.AIR_MOUSE)
    }.apply {
        textSize = 13.5f
        minHeight = px(36)
        minimumHeight = px(36)
        contentDescription = "Open Air Mouse & Virtual Touchpad"
    }
    modes.addView(dpadModeBtn, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f))
    modes.addView(touchModeBtn, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f))
    modes.addView(mouseModeBtn, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1.08f))
    val modesLp = LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
        bottomMargin = px(currentMetrics.sectionGapDp)
    }
    content.addView(modes, modesLp)

    // 4-item Capture & Mirror Action Bar (Mirror, Screenshot, Record, Power Menu)
    val captureBar = row()
    val captureItems = listOf(
        Triple("Mirror", accentBright) {
            if (connection == null) report("Connect Wi-Fi ADB to use Screen Mirror.", NoticeTone.INFO)
            else show(Panel.MIRROR)
        },
        Triple("Screenshot", green) {
            if (connection == null) report("Connect Wi-Fi ADB to take TV screenshots.", NoticeTone.INFO)
            else saveScreenshot()
        },
        Triple("Record", rose) {
            if (connection == null) report("Connect Wi-Fi ADB to record TV screen.", NoticeTone.INFO)
            else handleScreenRecordTap()
        },
        Triple("Power", orange) {
            if (connection == null) {
                sendKey(26)
                report("Sent Power toggle via Bluetooth.", NoticeTone.SUCCESS)
            } else {
                showPowerMenuSheet()
            }
        }
    )
    var recordChipView: LinearLayout? = null
    var recordLabelView: android.widget.TextView? = null
    val captureChips = mutableListOf<LinearLayout>()
    val captureLabels = mutableListOf<android.widget.TextView>()
    captureItems.forEachIndexed { idx, (lbl, dotColor, action) ->
        val labelTv = text(lbl, currentMetrics.captureLabelSp, ink, bold = true).apply {
            isSingleLine = true
            ellipsize = android.text.TextUtils.TruncateAt.END
            gravity = Gravity.CENTER
        }
        val chip = column().apply {
            gravity = Gravity.CENTER
            minimumHeight = px(currentMetrics.captureMinHeightDp)
            background = interactiveBackground(card(field, 14, outlined = true), radius = 14)
            setPadding(px(2), px(7), px(2), px(7))
            val dot = View(this@remote).apply { background = rounded(dotColor, 8) }
            addView(dot, LinearLayout.LayoutParams(px(8), px(8)).apply { bottomMargin = px(5) })
            addView(labelTv, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP))
            isClickable = true
            isFocusable = true
            contentDescription = if (idx == 3) "Power Menu (long press for instant power toggle)" else lbl
            setOnClickListener { action() }
            if (idx == 2) {
                isLongClickable = true
                setOnLongClickListener {
                    openScreenRecordSettings()
                    true
                }
            } else if (idx == 3) {
                isLongClickable = true
                setOnLongClickListener {
                    sendKey(26)
                    report("Sent Power toggle to TV.", NoticeTone.SUCCESS)
                    true
                }
            }
        }
        captureChips += chip
        captureLabels += labelTv
        if (idx == 2) {
            recordChipView = chip
            recordLabelView = labelTv
        }
        captureBar.addView(chip, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f).apply {
            if (idx > 0) marginStart = px(8)
        })
    }
    val updateRemoteRecordChip: (ScreenRecordSnapshot) -> Unit = { snap ->
        val chip = recordChipView
        val tvLabel = recordLabelView
        if (chip != null && tvLabel != null) {
            when (snap.phase) {
                ScreenRecordPhase.RECORDING -> {
                    chip.background = interactiveBackground(
                        card(dangerBg, 14, outlined = false).apply { setStroke(px(1), rose) },
                        focusFill = dangerBg,
                        radius = 14
                    )
                    tvLabel.text = "Stop"
                    tvLabel.setTextColor(dangerInk)
                    chip.contentDescription = getString(R.string.screen_record_stop)
                }
                ScreenRecordPhase.SAVING -> {
                    chip.background = interactiveBackground(
                        card(tint, 14, outlined = false).apply { setStroke(px(1), accent) },
                        radius = 14
                    )
                    tvLabel.text = "Saving"
                    tvLabel.setTextColor(accent)
                    chip.contentDescription = getString(R.string.screen_record_notif_saving)
                }
                ScreenRecordPhase.IDLE -> {
                    chip.background = interactiveBackground(card(field, 14, outlined = true), radius = 14)
                    tvLabel.text = "Record"
                    tvLabel.setTextColor(ink)
                    chip.contentDescription = "Record"
                }
            }
        }
    }
    activeRecordUiListener = updateRemoteRecordChip
    ScreenRecordSession.addListener(updateRemoteRecordChip)
    val captureBarLp = LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
        bottomMargin = px(currentMetrics.padGapDp)
    }
    content.addView(captureBar, captureBarLp)

    // Sculpted Circular D-Pad / Touchpad with Left-Handed (above Back) & Right-Handed (above Menu) TV Assistant Mic Buttons
    var triggerAssistantMicTap: () -> Unit = {}
    var triggerVoiceTap: () -> Unit = {}
    var triggerVoiceLongPress: () -> Unit = {}
    fun createCornerMicButton(sideLabel: String): FrameLayout = FrameLayout(this).apply {
        background = interactiveBackground(
            card(field, 24, outlined = false).apply {
                setStroke(px(1), if (dark) 0xFF3B2866.toInt() else edge)
            },
            focusFill = tint,
            radius = 24
        )
        isClickable = true
        isFocusable = true
        isLongClickable = true
        contentDescription = "TV Assistant Mic ($sideLabel) — triggers TV Assistant then listens on phone mic"
        addView(
            Glyph(this@remote, Mark.MIC, purple, 20),
            FrameLayout.LayoutParams(px(22), px(22), Gravity.CENTER)
        )
        setOnClickListener { triggerAssistantMicTap() }
        setOnLongClickListener {
            if (connection != null) {
                sendInput { triggerTvAssistant() }
            } else {
                sendKey(219)
            }
            report("Triggered TV Assistant.", NoticeTone.INFO)
            true
        }
    }

    val leftMicBtn = createCornerMicButton("Left-Handed, above Back")
    val rightMicBtn = createCornerMicButton("Right-Handed, above Menu")

    val padStage = FrameLayout(this).apply {
        addView(touchSurface, FrameLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.MATCH))
        addView(
            leftMicBtn,
            FrameLayout.LayoutParams(px(48), px(48), Gravity.BOTTOM or Gravity.START).apply {
                marginStart = px(6)
                bottomMargin = px(2)
            }
        )
        addView(
            rightMicBtn,
            FrameLayout.LayoutParams(px(48), px(48), Gravity.BOTTOM or Gravity.END).apply {
                marginEnd = px(6)
                bottomMargin = px(2)
            }
        )
    }
    val padLp = LinearLayout.LayoutParams(BridgeActivity.MATCH, px(currentMetrics.initialPadHeightDp)).apply {
        bottomMargin = px(currentMetrics.padGapDp)
    }
    val inlineMouseTrackpad = createInlineMouseTrackpadStage(tv)
    val mouseTrackpadLp = LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
        bottomMargin = px(currentMetrics.padGapDp)
    }
    val inlineAirMouse = createInlineAirMouseStage(tv)
    val airMouseLp = LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
        bottomMargin = px(currentMetrics.padGapDp)
    }

    val applyStageMode: (RemoteStageMode) -> Unit = { next ->
        stageMode = next
        styleMode(dpadModeBtn, next == RemoteStageMode.DPAD)
        styleMode(touchModeBtn, next == RemoteStageMode.TOUCHPAD)
        styleMode(mouseModeBtn, next == RemoteStageMode.AIR_MOUSE, isAirMouse = true)

        val isDpad = next == RemoteStageMode.DPAD
        padStage.visibility = if (isDpad) View.VISIBLE else View.GONE
        val micVis = if (isDpad) View.VISIBLE else View.GONE
        leftMicBtn.visibility = micVis
        rightMicBtn.visibility = micVis
        inlineMouseTrackpad.setActive(next == RemoteStageMode.TOUCHPAD)
        inlineAirMouse.setActive(next == RemoteStageMode.AIR_MOUSE)
    }
    syncStageMode = applyStageMode
    activeSwitchToAirMouse = { applyStageMode(RemoteStageMode.AIR_MOUSE) }
    activeAirMouseTeardown = {
        inlineMouseTrackpad.teardown()
        inlineAirMouse.teardown()
    }

    content.addView(padStage, padLp)
    content.addView(inlineMouseTrackpad.view, mouseTrackpadLp)
    content.addView(inlineAirMouse.view, airMouseLp)
    applyStageMode(stageMode)

    // Nav Row: Back | Home | Menu
    val navRow = row()
    val navs = listOf(Triple("Back", "Back on TV", 4), Triple("Home", "Home on TV", 3), Triple("Menu", "TV menu", 82))
    val navButtons = mutableListOf<android.widget.Button>()
    navs.forEachIndexed { idx, (lbl, desc, code) ->
        val navBtn = button(lbl, desc) { sendRemoteKey(code) }.apply {
            background = interactiveBackground(card(field, 15, outlined = true), radius = 15)
            setTextColor(ink)
        }
        navButtons += navBtn
        navRow.addView(navBtn, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f).apply {
            if (idx > 0) marginStart = px(8)
        })
        navBtn.minHeight = px(currentMetrics.navHeightDp)
        navBtn.minimumHeight = px(currentMetrics.navHeightDp)
    }
    val navRowLp = LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
        bottomMargin = px(currentMetrics.sectionGapDp)
    }
    content.addView(navRow, navRowLp)

    // Volume & Media Split Cards
    val screenWRemote = resources.configuration.screenWidthDp
    val stackSplitCards = screenWRemote < 350 || resources.configuration.fontScale > 1.2f
    val controlPair = if (stackSplitCards) column() else row()
    val splitCards = mutableListOf<LinearLayout>()
    val splitTitleViews = mutableListOf<android.widget.TextView>()
    val splitButtons = mutableListOf<android.widget.Button>()
    fun splitControlCard(title: String, keys: List<Triple<String, String, Pair<Int, Boolean>>>): LinearLayout =
        outlinedCard(field, radius = 16, stroke = 1).apply {
            val pad = px(currentMetrics.splitCardPadDp)
            setPadding(pad, pad, pad, pad)
            val titleTv = text(title, 10, dim, bold = true).apply {
                gravity = Gravity.CENTER
                letterSpacing = 0.08f
                setPadding(0, 0, 0, px(if (currentMetrics.compact) 5 else 7))
            }
            splitTitleViews += titleTv
            addView(titleTv, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP))
            val btnRow = row()
            val innerGap = px(if (screenWRemote < 380 && !stackSplitCards) 4 else 6)
            keys.forEachIndexed { i, (lbl, desc, meta) ->
                val (code, hi) = meta
                val keyBg = if (hi) {
                    card(if (dark) 0xFF082F49.toInt() else accentPill, 12, outlined = false).apply {
                        setStroke(px(1), accent)
                    }
                } else {
                    card(surfaceElevated, 12, outlined = true)
                }
                val b = button(lbl, desc) { sendRemoteKey(code) }.apply {
                    background = interactiveBackground(keyBg, focusFill = if (hi) accentPill else tint, radius = 12)
                    setTextColor(if (hi) Color.WHITE else ink)
                    textSize = if (lbl.length == 1) 18f else if (screenWRemote < 375 && !stackSplitCards) 10.5f else 12f
                    isSingleLine = true
                    maxLines = 1
                    ellipsize = android.text.TextUtils.TruncateAt.END
                    setPadding(px(2), px(2), px(2), px(2))
                    minHeight = px(currentMetrics.splitBtnHeightDp)
                    minimumHeight = px(currentMetrics.splitBtnHeightDp)
                }
                splitButtons += b
                btnRow.addView(b, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f).apply {
                    if (i > 0) marginStart = innerGap
                })
            }
            addView(btnRow, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP))
        }.also { splitCards += it }

    val volCard = splitControlCard("VOLUME", listOf(
        Triple("−", "Volume down", 25 to false),
        Triple("Mute", "Mute", 164 to false),
        Triple("+", "Volume up", 24 to false)
    ))
    val mediaCard = splitControlCard("MEDIA", listOf(
        Triple("◄◄", "Previous", 88 to false),
        Triple("▶ II", "Play or pause", 85 to true),
        Triple("►►", "Next", 87 to false)
    ))
    if (stackSplitCards) {
        controlPair.addView(volCard, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(8) })
        controlPair.addView(mediaCard, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP))
    } else {
        controlPair.addView(volCard, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f))
        controlPair.addView(mediaCard, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f).apply {
            marginStart = px(if (screenWRemote < 380) 6 else 10)
        })
    }
    val controlPairLp = LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
        bottomMargin = px(currentMetrics.sectionGapDp)
    }
    content.addView(controlPair, controlPairLp)

    // Inline SEND TEXT TO TV KEYBOARD Card (preserves unsent draft text + 48dp touch height)
    val textCard = outlinedCard(field, radius = 16, stroke = 1).apply {
        val vPad = px(currentMetrics.textCardPadDp)
        setPadding(px(14), vPad, px(14), vPad)
    }
    val textCardLabel = text(
        if (btOnly) "LIVE SYNC KEYBOARD" else "DEVICE KEYBOARD",
        10,
        dim,
        bold = true
    ).apply {
        letterSpacing = 0.08f
        isSingleLine = true
        ellipsize = android.text.TextUtils.TruncateAt.END
    }
    var liveKeyboardSyncOn = getSharedPreferences("bridge", android.content.Context.MODE_PRIVATE)
        .getBoolean("remote_live_kb_sync", true)
    val liveSyncToggleBtn = text("", 10, green, bold = true).apply {
        setPadding(px(8), px(3), px(8), px(3))
        isClickable = true
        isFocusable = true
        contentDescription = "Toggle Live Keyboard Sync between phone and connected device"
    }
    fun styleLiveSyncToggle() {
        if (liveKeyboardSyncOn) {
            liveSyncToggleBtn.text = "Live Sync ●"
            liveSyncToggleBtn.setTextColor(green)
            liveSyncToggleBtn.background = interactiveBackground(
                card(greenBg, 8, outlined = false).apply { setStroke(px(1), greenStroke) },
                radius = 8
            )
        } else {
            liveSyncToggleBtn.text = "Draft Mode"
            liveSyncToggleBtn.setTextColor(muted)
            liveSyncToggleBtn.background = interactiveBackground(
                card(surfaceElevated, 8, outlined = true),
                radius = 8
            )
        }
    }
    styleLiveSyncToggle()
    val textCardHeaderRow = row().apply {
        gravity = Gravity.CENTER_VERTICAL
        setPadding(0, 0, 0, px(if (currentMetrics.compact) 5 else 7))
        addView(textCardLabel, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f))
        addView(liveSyncToggleBtn, LinearLayout.LayoutParams(BridgeActivity.WRAP, BridgeActivity.WRAP).apply {
            if (!btOnly) marginEnd = px(6)
        })
        if (!btOnly) {
            val imeQuickBtn = text("TV IME", 10, accent, bold = true).apply {
                background = interactiveBackground(
                    card(tint, 8, outlined = false).apply { setStroke(px(1), accent) },
                    radius = 8
                )
                setPadding(px(8), px(3), px(8), px(3))
                isClickable = true
                isFocusable = true
                contentDescription = "Manage TV Virtual Keyboard and Auto-Hide On-Screen Keyboard"
                setOnClickListener { showImeKeyboardManagerSheet() }
            }
            addView(imeQuickBtn, LinearLayout.LayoutParams(BridgeActivity.WRAP, BridgeActivity.WRAP))
        }
    }
    textCard.addView(textCardHeaderRow)
    val inputRow = row()
    val activeSyncHostKey = BluetoothHidController.currentStatus(this)
        .takeIf { it.state == BtHidConnectionState.CONNECTED }
        ?.hostAddress
        ?: connection?.serial
        ?: ""
    if (remoteSyncedHostKey != activeSyncHostKey) {
        remoteSyncedHostKey = activeSyncHostKey
        remoteSyncedText = ""
    }
    var suppressLiveSyncWatcher = false
    val mainSyncHandler = android.os.Handler(android.os.Looper.getMainLooper())
    var pendingAdbSyncRunnable: Runnable? = null

    fun flushLiveTextSync(targetText: String, pressEnterAfter: Boolean = false): Boolean {
        val delta = computeLiveTextSyncDelta(remoteSyncedText, targetText)
        if (delta.isEmpty && !pressEnterAfter) return true
        val btReady = BluetoothHidController.isReadyForFastInput(this)
        if (btReady) {
            val sentBt = BluetoothHidController.trySendLiveTextDelta(
                context = this,
                backspaceCount = delta.backspaceCount,
                insertText = delta.insertText,
                pressEnterAfter = pressEnterAfter
            )
            if (sentBt) {
                remoteSyncedText = targetText
                return true
            }
            if (connection == null) {
                // Non-ASCII character in BT-only mode: still honor Enter if requested
                if (pressEnterAfter) sendRemoteKey(66)
                return false
            }
        }
        if (connection != null) {
            sendInput {
                if (delta.backspaceCount > 0) {
                    val count = delta.backspaceCount.coerceAtMost(80)
                    keys(List(count) { 67 })
                }
                if (delta.insertText.replace("%", "").isNotEmpty()) {
                    sendText(delta.insertText)
                }
                if (pressEnterAfter) {
                    key(66)
                }
            }
            remoteSyncedText = targetText
            return true
        }
        return false
    }

    val hostActivity = this
    lateinit var clearTextBtn: android.widget.TextView
    val textField = RemoteSyncEditText(hostActivity) {
        // User pressed Backspace on the phone keyboard while the phone field is already empty:
        // forward a real Backspace keystroke to the connected PC / Mac / TV / Phone!
        if (liveKeyboardSyncOn) {
            sendRemoteKey(67) // KEYCODE_DEL
        }
    }.apply {
        val selfField = this
        hint = if (liveKeyboardSyncOn) "Type here — syncs live to device…" else "Type search query or URL…"
        setHintTextColor(dim)
        setTextColor(ink)
        typeface = uiRegularTypeface
        setSingleLine()
        setText(remoteDraftText)
        setSelection(text?.length ?: 0)
        textSize = 14f
        backgroundTintList = null
        background = inputBackground(surfaceElevated, 12)
        setPadding(px(12), px(10), px(40), px(10))
        minHeight = px(48)
        minimumHeight = px(48)
        addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                remoteDraftText = s?.toString().orEmpty()
            }
            override fun afterTextChanged(s: android.text.Editable?) {
                val current = s?.toString().orEmpty()
                clearTextBtn.alpha = if (current.isNotEmpty() || remoteSyncedText.isNotEmpty()) 1f else 0.45f
                if (suppressLiveSyncWatcher || !liveKeyboardSyncOn) return
                val btReady = BluetoothHidController.isReadyForFastInput(hostActivity)
                if (btReady) {
                    pendingAdbSyncRunnable?.let(mainSyncHandler::removeCallbacks)
                    pendingAdbSyncRunnable = null
                    flushLiveTextSync(current, pressEnterAfter = false)
                } else if (connection != null) {
                    pendingAdbSyncRunnable?.let(mainSyncHandler::removeCallbacks)
                    val runnable = Runnable {
                        pendingAdbSyncRunnable = null
                        flushLiveTextSync(selfField.text?.toString().orEmpty(), pressEnterAfter = false)
                    }
                    pendingAdbSyncRunnable = runnable
                    mainSyncHandler.postDelayed(runnable, 180L)
                }
            }
        })
        addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) = Unit
            override fun onViewDetachedFromWindow(v: View) {
                pendingAdbSyncRunnable?.let(mainSyncHandler::removeCallbacks)
                pendingAdbSyncRunnable = null
            }
        })
    }

    fun setTextFieldWithoutTriggeringSync(value: String, alsoMarkSynced: Boolean) {
        suppressLiveSyncWatcher = true
        remoteDraftText = value
        if (alsoMarkSynced) remoteSyncedText = value
        textField.setText(value)
        textField.setSelection(value.length)
        suppressLiveSyncWatcher = false
        clearTextBtn.alpha = if (value.isNotEmpty() || remoteSyncedText.isNotEmpty()) 1f else 0.45f
    }

    clearTextBtn = text("✕", 14, muted, bold = true).apply {
        gravity = Gravity.CENTER
        minWidth = px(38)
        minimumWidth = px(38)
        minHeight = px(44)
        minimumHeight = px(44)
        background = interactiveBackground(android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT), radius = 10)
        isClickable = true
        isFocusable = true
        isLongClickable = true
        alpha = if (remoteDraftText.isNotEmpty() || remoteSyncedText.isNotEmpty()) 1f else 0.45f
        contentDescription = "Clear synced text on phone and connected device (long press for Select All and Delete)"
        setOnClickListener {
            pendingAdbSyncRunnable?.let(mainSyncHandler::removeCallbacks)
            pendingAdbSyncRunnable = null
            val hadLocal = textField.text?.isNotEmpty() == true
            val hadSynced = remoteSyncedText.isNotEmpty()
            if (liveKeyboardSyncOn) {
                if (hadLocal || hadSynced) {
                    // Setting empty text triggers diff -> sends exact backspaces to wipe synced word on device
                    if (hadLocal) {
                        textField.setText("")
                    } else {
                        flushLiveTextSync("", pressEnterAfter = false)
                        clearTextBtn.alpha = 0.45f
                    }
                    report("Cleared synced text on device.", NoticeTone.INFO)
                } else {
                    // Already empty: wipe any pre-existing text on the connected PC/TV field via Select All + Backspace
                    val wipedBt = BluetoothHidController.trySendSelectAllAndDelete(hostActivity)
                    if (!wipedBt && connection != null) {
                        sendInput { keys(listOf(67, 67, 67, 67, 67)) }
                    }
                    report("Cleared field on device.", NoticeTone.INFO)
                }
            } else {
                setTextFieldWithoutTriggeringSync("", alsoMarkSynced = true)
            }
        }
        setOnLongClickListener {
            pendingAdbSyncRunnable?.let(mainSyncHandler::removeCallbacks)
            pendingAdbSyncRunnable = null
            val wipedBt = BluetoothHidController.trySendSelectAllAndDelete(hostActivity)
            if (!wipedBt && connection != null) {
                sendInput { keys(List(24) { 67 }) }
            }
            setTextFieldWithoutTriggeringSync("", alsoMarkSynced = true)
            report("Selected all & cleared text on device.", NoticeTone.SUCCESS)
            true
        }
    }

    liveSyncToggleBtn.setOnClickListener {
        liveKeyboardSyncOn = !liveKeyboardSyncOn
        getSharedPreferences("bridge", android.content.Context.MODE_PRIVATE)
            .edit()
            .putBoolean("remote_live_kb_sync", liveKeyboardSyncOn)
            .apply()
        styleLiveSyncToggle()
        textField.hint = if (liveKeyboardSyncOn) "Type here — syncs live to device…" else "Type search query or URL…"
        if (liveKeyboardSyncOn) {
            // Reset baseline to current field so toggling on doesn't resend stale drafts unexpectedly
            remoteSyncedText = textField.text?.toString().orEmpty()
            report("Live Keyboard Sync enabled — letters & backspace sync in real time.", NoticeTone.SUCCESS)
        } else {
            pendingAdbSyncRunnable?.let(mainSyncHandler::removeCallbacks)
            pendingAdbSyncRunnable = null
            report("Draft Mode enabled — text sends when you tap Send ↵.", NoticeTone.INFO)
        }
    }

    fun submitTvText(confirmWithEnter: Boolean) {
        pendingAdbSyncRunnable?.let(mainSyncHandler::removeCallbacks)
        pendingAdbSyncRunnable = null
        val rawText = textField.text?.toString().orEmpty()
        if (liveKeyboardSyncOn) {
            val flushed = flushLiveTextSync(rawText, pressEnterAfter = confirmWithEnter)
            if (!flushed && rawText.isNotEmpty() && connection == null) {
                report("Only standard ASCII text can be typed over Bluetooth keyboard.", NoticeTone.INFO)
                return
            }
            // Keep the synced text in textField so it remains 100% in sync with search boxes
            // (Windows Search, YouTube, Google, Browser). Tap ✕ or Backspace to edit/replace cleanly.
            report(
                if (confirmWithEnter) "Sent OK / Enter." else "Synced text to device.",
                NoticeTone.SUCCESS
            )
            return
        }
        val cleaned = rawText.trim()
        if (cleaned.isNotEmpty()) {
            val sentViaBt = BluetoothHidController.trySendAsciiText(this, cleaned)
            if (!sentViaBt) {
                if (connection == null) {
                    report("Only standard ASCII text can be typed over Bluetooth keyboard.", NoticeTone.INFO)
                    return
                }
                sendInput { sendText(cleaned) }
            }
            if (confirmWithEnter) {
                sendRemoteKey(66) // KEYCODE_ENTER
            }
            setTextFieldWithoutTriggeringSync("", alsoMarkSynced = true)
            report(
                when {
                    sentViaBt && confirmWithEnter -> "Text & Enter sent (BT Fast)."
                    sentViaBt -> "Text sent (BT Fast)."
                    confirmWithEnter -> "Text & Enter sent to TV."
                    else -> "Text sent to TV."
                },
                NoticeTone.SUCCESS
            )
        } else if (confirmWithEnter) {
            sendRemoteKey(66) // KEYCODE_ENTER
            report("Sent OK / Enter.", NoticeTone.SUCCESS)
        }
    }
    textField.imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_SEND
    textField.setOnEditorActionListener { _, actionId, event ->
        val isEnter = actionId == android.view.inputmethod.EditorInfo.IME_ACTION_SEND ||
            actionId == android.view.inputmethod.EditorInfo.IME_ACTION_DONE ||
            actionId == android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH ||
            (event?.action == android.view.KeyEvent.ACTION_DOWN && event.keyCode == android.view.KeyEvent.KEYCODE_ENTER)
        if (isEnter) {
            submitTvText(confirmWithEnter = true)
            true
        } else {
            false
        }
    }
    val sendOkBtn = button("Send ↵", "Send OK / Enter to TV", emphasis = true) {
        submitTvText(confirmWithEnter = true)
    }.apply {
        minHeight = px(48)
        minimumHeight = px(48)
        setPadding(px(16), px(8), px(16), px(8))
        isLongClickable = true
        setOnLongClickListener {
            if (textField.text.toString().trim().isNotEmpty()) {
                submitTvText(confirmWithEnter = false)
            } else {
                submitTvText(confirmWithEnter = true)
            }
            true
        }
    }
    val inputFieldContainer = FrameLayout(this).apply {
        addView(textField, FrameLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP))
        addView(
            clearTextBtn,
            FrameLayout.LayoutParams(px(38), px(44), Gravity.END or Gravity.CENTER_VERTICAL).apply {
                marginEnd = px(3)
            }
        )
    }
    inputRow.addView(inputFieldContainer, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f))
    inputRow.addView(sendOkBtn, LinearLayout.LayoutParams(BridgeActivity.WRAP, BridgeActivity.WRAP).apply { marginStart = px(8) })
    textCard.addView(inputRow, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP))

    // Adaptive quick strip: Paste Clip | Pull TV | Voice | Snippets | Scan TV | HDMI
    val remoteToolsRow = column()
    fun remoteToolPill(
        label: String,
        desc: String,
        accentTint: Int,
        onLong: (() -> Unit)? = null,
        onClick: () -> Unit
    ): android.widget.TextView = text(label, 11, accentTint, bold = true).apply {
        gravity = Gravity.CENTER
        minHeight = px(44)
        minimumHeight = px(44)
        setPadding(px(4), px(6), px(4), px(6))
        background = interactiveBackground(card(surfaceElevated, 10, outlined = true), radius = 10)
        isClickable = true
        isFocusable = true
        contentDescription = desc
        setOnClickListener { onClick() }
        if (onLong != null) {
            isLongClickable = true
            setOnLongClickListener {
                onLong()
                true
            }
        }
    }
    triggerAssistantMicTap = {
        startAssistantWithPhoneMic { spoken ->
            setTextFieldWithoutTriggeringSync(spoken, alsoMarkSynced = true)
        }
    }
    triggerVoiceTap = {
        startVoiceToTv(searchMode = false) { spoken ->
            setTextFieldWithoutTriggeringSync(spoken, alsoMarkSynced = true)
        }
    }
    triggerVoiceLongPress = {
        startVoiceToTv(searchMode = true) { spoken ->
            setTextFieldWithoutTriggeringSync(spoken, alsoMarkSynced = true)
        }
    }
    val voicePill = remoteToolPill(
        "Voice",
        "Voice type to TV (long press for TV Search)",
        purple,
        onLong = { triggerVoiceLongPress() }
    ) {
        triggerVoiceTap()
    }
    val pasteClipPill = remoteToolPill("Paste", "Paste phone clipboard to device", accent) {
        val clip = getSystemService(android.content.ClipboardManager::class.java)
            ?.primaryClip?.takeIf { it.itemCount > 0 }
            ?.getItemAt(0)?.coerceToText(this)?.toString()?.trim().orEmpty()
        if (liveKeyboardSyncOn && clip.isNotEmpty() && clip.length <= 200) {
            textField.setText(clip)
            textField.setSelection(clip.length)
            report("Synced clipboard text to device.", NoticeTone.SUCCESS)
        } else {
            pastePhoneClipboardToTv()
        }
    }
    val snippetsPill = remoteToolPill("Snippets", "Open Quick Snippets & 15s Auto-Clearing TV Login Vault", orange) {
        showQuickSnippetsSheet { selectedText ->
            textField.setText(selectedText)
            textField.setSelection(selectedText.length)
        }
    }
    val fourthToolPill = if (btOnly) {
        remoteToolPill("Shortcuts", "Open PC, Mac, Phone & Smart TV Bluetooth Shortcuts", accentBright) {
            showUniversalBtKeysSheet()
        }
    } else {
        remoteToolPill("Scan TV", "Read TV Screen QR codes, URLs & 6–8 char activation codes", accentBright) {
            showTvScreenActivationSheet()
        }
    }
    adaptiveGrid(
        parent = remoteToolsRow,
        views = listOf(voicePill, pasteClipPill, snippetsPill, fourthToolPill),
        compactCols = 2,
        wideCols = 4,
        gapDp = 6,
        rowGapDp = 6,
        compactThresholdDp = 390
    )
    val remoteToolsLp = LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
        topMargin = px(8)
    }
    textCard.addView(remoteToolsRow, remoteToolsLp)
    val textHelper = text("Live Sync mirrors letters & Backspace · Tap ✕ to clear both (long-press for Select All + Delete)", 11, muted).apply {
        setPadding(0, px(5), 0, 0)
        visibility = View.GONE
    }
    textCard.addView(textHelper)
    val textCardLp = LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
        bottomMargin = px(if (currentMetrics.compact) 2 else 6)
    }
    content.addView(textCard, textCardLp)

    val fixedSections = listOf(headerBox, modes, captureBar, navRow, controlPair, textCard)

    fun applyMetrics(m: RemoteLayoutMetrics) {
        currentMetrics = m
        titleView.textSize = m.titleSizeSp.toFloat()
        subtitleView.textSize = m.subtitleSizeSp.toFloat()
        subtitleView.setPadding(0, 0, 0, px(m.headerBottomDp))
        val modeBtnMinH = px((m.modeBarHeightDp - 8).coerceAtLeast(36))
        listOfNotNull(dpadModeBtn, touchModeBtn, mouseModeBtn).forEach {
            it.minHeight = modeBtnMinH
            it.minimumHeight = modeBtnMinH
        }
        modesLp.height = BridgeActivity.WRAP
        modesLp.bottomMargin = px(m.sectionGapDp)
        modes.layoutParams = modesLp

        val chipVPad = px(if (m.compact) 6 else 8)
        captureChips.forEach {
            it.minimumHeight = px(m.captureMinHeightDp)
            it.setPadding(px(4), chipVPad, px(4), chipVPad)
        }
        captureLabels.forEach { it.textSize = m.captureLabelSp.toFloat() }
        captureBarLp.bottomMargin = px(m.padGapDp)
        captureBar.layoutParams = captureBarLp

        padLp.bottomMargin = px(m.padGapDp)
        navRowLp.bottomMargin = px(m.sectionGapDp)
        navRow.layoutParams = navRowLp
        navButtons.forEach { btn ->
            btn.minHeight = px(m.navHeightDp)
            btn.minimumHeight = px(m.navHeightDp)
        }

        val sPad = px(m.splitCardPadDp)
        splitCards.forEach { it.setPadding(sPad, sPad, sPad, sPad) }
        splitTitleViews.forEach { it.setPadding(0, 0, 0, px(if (m.compact) 5 else 7)) }
        splitButtons.forEach { btn ->
            btn.minHeight = px(m.splitBtnHeightDp)
            btn.minimumHeight = px(m.splitBtnHeightDp)
        }
        controlPairLp.bottomMargin = px(m.sectionGapDp)
        controlPair.layoutParams = controlPairLp

        val tPad = px(m.textCardPadDp)
        textCard.setPadding(px(14), tPad, px(14), tPad)
        textCardHeaderRow.setPadding(0, 0, 0, px(if (m.compact) 5 else 7))
        textHelper.visibility = if (m.showTextHelper) View.VISIBLE else View.GONE
        textCardLp.bottomMargin = px(if (m.compact) 2 else 6)
        textCard.layoutParams = textCardLp
    }

    var lastFittedW = -1
    var lastFittedH = -1

    fun fitToViewport() {
        val wPx = screenBody.width
        val hPx = screenBody.height
        if (wPx <= 0 || hPx <= 0) return
        val imeVisible = ViewCompat.getRootWindowInsets(screenBody)
            ?.isVisible(WindowInsetsCompat.Type.ime()) == true
        if (imeVisible) return
        if (wPx == lastFittedW && hPx == lastFittedH) return

        val availWDp = (wPx / density).roundToInt()
        val availHDp = (hPx / density).roundToInt()
        var metrics = computeRemoteLayoutMetrics(availWDp, availHDp)
        applyMetrics(metrics)

        fun measureFixedTotalPx(): Int {
            val wSpec = View.MeasureSpec.makeMeasureSpec(wPx, View.MeasureSpec.EXACTLY)
            val hSpec = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
            var total = content.paddingTop + content.paddingBottom
            for (section in fixedSections) {
                section.measure(wSpec, hSpec)
                val lp = section.layoutParams as LinearLayout.LayoutParams
                total += section.measuredHeight + lp.topMargin + lp.bottomMargin
            }
            return total
        }

        var remainingPx = hPx - measureFixedTotalPx() - padLp.topMargin - padLp.bottomMargin - px(2)
        if (remainingPx < px(160) && !metrics.compact) {
            metrics = computeRemoteLayoutMetrics(availWDp, 560)
            applyMetrics(metrics)
            remainingPx = hPx - measureFixedTotalPx() - padLp.topMargin - padLp.bottomMargin - px(2)
        }

        val minPadPx = px(metrics.minPadHeightDp)
        val maxPadPx = minOf(wPx - px(8), px(metrics.maxPadHeightDp)).coerceAtLeast(minPadPx)
        val targetPadPx = remainingPx.coerceIn(minPadPx, maxPadPx)

        lastFittedW = wPx
        lastFittedH = hPx
        if (padLp.height != targetPadPx) {
            padLp.height = targetPadPx
            padStage.layoutParams = padLp
            padStage.requestLayout()
        }
    }

    val hostBody = screenBody
    hostBody.addOnLayoutChangeListener { _, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom ->
        if (content.parent?.parent !== hostBody) return@addOnLayoutChangeListener
        if ((right - left) != (oldRight - oldLeft) || (bottom - top) != (oldBottom - oldTop)) {
            hostBody.post { fitToViewport() }
        }
    }
    hostBody.post { fitToViewport() }

    // Responsive Extra Remote Modes: 4-across on standard screens, 2x2 grid on narrow or large-font displays
    val extraModesStrip = column()
    fun extraModeBtn(
        label: String,
        desc: String,
        accentColor: Int,
        onClick: () -> Unit
    ) = text(label, 12, accentColor, bold = true).apply {
        gravity = Gravity.CENTER
        isSingleLine = true
        maxLines = 1
        ellipsize = android.text.TextUtils.TruncateAt.END
        setPadding(px(6), px(4), px(6), px(4))
        minHeight = px(44)
        minimumHeight = px(44)
        background = interactiveBackground(card(field, 12, outlined = true), radius = 12)
        isClickable = true
        isFocusable = true
        contentDescription = desc
        setOnClickListener { onClick() }
    }
    val familyBtn = extraModeBtn("Family", "Open Simple Big-Button Family & Guest Remote Mode", orange) {
        showSimpleFamilyRemoteSheet { sendRemoteKey(it) }
    }
    val gamepadBtn = extraModeBtn("Gamepad", "Open Virtual Gamepad Controller", accent) {
        showVirtualGamepadSheet { sendRemoteKey(it) }
    }
    val channelsBtn = extraModeBtn("Ch 0–9", "Open Live TV & IPTV Channel Keypad", green) {
        showChannelZapperSheet { sendRemoteKey(it) }
    }
    val moreModesBtn = extraModeBtn("More ▾", "More remote modes, shortcuts & device tools", ink) {
        val modeChoices = mutableListOf<Pair<String, () -> Unit>>()
        if (!btOnly) {
            modeChoices += "Universal Shortcuts (PC, Mac, Phone & Smart TV Keys)" to { showUniversalBtKeysSheet() }
        }
        val btSt = BluetoothHidController.currentStatus(this)
        if (btSt.state == BtHidConnectionState.CONNECTED && !btSt.hostAddress.isNullOrBlank()) {
            modeChoices += "Switch Bluetooth Key Profile (${btSt.activeProfile.shortLabel})" to {
                showBluetoothHostProfilePicker(btSt.hostAddress, btSt.hostName ?: btSt.hostAddress)
            }
        }
        modeChoices += listOf(
            "Picture-in-Picture (PiP) Window" to {
                sendRemoteKey(171)
                report("Sent Picture-in-Picture (KEYCODE_WINDOW).", NoticeTone.SUCCESS)
            },
            "Subtitles / Closed Captions (CC)" to { sendRemoteKey(175) },
            "Switch Audio Track" to { sendRemoteKey(222) },
            "Rewind 10 Seconds (−10s)" to { sendRemoteKey(89) },
            "Fast-Forward 10 Seconds (+10s)" to { sendRemoteKey(90) },
            "TV Ambient Clock HUD & Family Intercom" to { showTvHudAndIntercomSheet() },
            "Physical Remote Button Remapper" to { show(Panel.KEY_INSPECTOR) },
            "Switch HDMI Input Port" to { showHdmiInputSwitcherSheet() },
            "Pull TV Clipboard to Phone" to {
                pullTvClipboardToPhone { pulled ->
                    setTextFieldWithoutTriggeringSync(pulled, alsoMarkSynced = true)
                }
            }
        )
        choose("Remote Modes & Device Controls", modeChoices)
    }
    adaptiveGrid(
        parent = extraModesStrip,
        views = listOf(familyBtn, gamepadBtn, channelsBtn, moreModesBtn),
        compactCols = 2,
        wideCols = 4,
        gapDp = 7,
        rowGapDp = 7,
        compactThresholdDp = 380
    )
    content.addView(extraModesStrip, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
        topMargin = px(6)
        bottomMargin = px(12)
    })

    // Remote Macro Engine (Live Macro Recorder + 1-Tap Macros Strip)
    val macroBar = createRemoteMacroBar(macroRecorder) { refresh() }
    syncMacroUi = macroBar.syncRecordingUi
    content.addView(macroBar.root, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
        bottomMargin = px(12)
    })

    // Always-visible customizable Quick App Launch Pad + Pin to Phone Home Screen (Wi-Fi ADB)
    if (tv != null) {
        content.addView(
            sectionLabel("Quick App Launch Pad", "Manage Pins") { showManageRemotePinsSheet(tv) },
            LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(6) }
        )
        val favorites = pinnedPackages(tv).sortedBy { displayName(it).lowercase() }
        if (favorites.isEmpty()) {
            val emptyCard = row().apply {
                background = interactiveBackground(card(field, 16, outlined = true), radius = 16)
                minimumHeight = px(56)
                setPadding(px(14), px(12), px(12), px(12))
                isClickable = true
                isFocusable = true
                contentDescription = "Pin favorite TV apps to Remote Launch Pad"
                setOnClickListener { showManageRemotePinsSheet(tv) }
                val copy = column().apply {
                    addView(text("Pin your favorite TV apps", 14, ink, bold = true))
                    addView(text("1-tap launch YouTube, Netflix, SmartTube or Jellyfin · Long-press to add phone home shortcut.", 11, muted).apply {
                        setPadding(0, px(2), 0, 0)
                    })
                }
                addView(copy, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f).apply { marginEnd = px(8) })
                addView(text("+ Pin", 12, onAccent, bold = true).apply {
                    background = rounded(accentStrong, 10)
                    setPadding(px(12), px(7), px(12), px(7))
                })
            }
            content.addView(emptyCard, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(6) })
        } else {
            for (pair in favorites.chunked(2)) {
                val gridRow = row()
                pair.forEachIndexed { idx, pkg ->
                    val appTile = row().apply {
                        background = interactiveBackground(card(field, 15, outlined = true), radius = 15)
                        minimumHeight = px(54)
                        setPadding(px(10), px(9), px(10), px(9))
                        isClickable = true
                        isFocusable = true
                        isLongClickable = true
                        contentDescription = "Launch ${displayName(pkg)} on TV (long press for options)"
                        addView(appBadge(pkg), LinearLayout.LayoutParams(px(32), px(32)).apply { marginEnd = px(9) })
                        addView(text(displayName(pkg), 13, ink, bold = true).apply {
                            isSingleLine = true
                            ellipsize = android.text.TextUtils.TruncateAt.END
                        }, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f))
                        setOnClickListener {
                            if (macroRecorder.isRecording) {
                                macroRecorder.recordLaunchApp(pkg)
                                syncMacroUi?.invoke()
                            }
                            tvTask({ openApp(pkg) }) { report("Opened ${displayName(pkg)} on TV.", NoticeTone.SUCCESS) }
                        }
                        setOnLongClickListener {
                            choose(displayName(pkg), listOf(
                                "Pin to Phone Home Screen" to { pinTvAppToHomeScreen(pkg) },
                                "Remove from Remote Pad" to {
                                    setPinned(tv, pkg, false)
                                    report("Unpinned ${displayName(pkg)}.", NoticeTone.INFO)
                                    refresh()
                                }
                            ))
                            true
                        }
                    }
                    gridRow.addView(appTile, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f).apply {
                        if (idx > 0) marginStart = px(8)
                    })
                }
                if (pair.size == 1) {
                    gridRow.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f).apply { marginStart = px(8) })
                }
                content.addView(gridRow, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(8) })
            }
            content.addView(text("Tip: Long-press any pinned app to add a 1-tap shortcut to your phone home screen.", 11, dim).apply {
                setPadding(px(2), 0, px(2), px(4))
            })
        }
    } else {
        val addWifiCard = row().apply {
            background = interactiveBackground(card(field, 16, outlined = true), radius = 16)
            minimumHeight = px(56)
            setPadding(px(14), px(11), px(12), px(11))
            isClickable = true
            isFocusable = true
            contentDescription = "Connect Wi-Fi ADB for Mirror, Apps & Files"
            setOnClickListener { connectionPicker() }
            val copy = column().apply {
                addView(text("Unlock Apps, Mirror & Files", 14, ink, bold = true))
                addView(text("Connect Wi-Fi ADB anytime while keeping ~10ms Bluetooth control active.", 11, muted).apply {
                    setPadding(0, px(2), 0, 0)
                })
            }
            addView(copy, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f).apply { marginEnd = px(8) })
            addView(text("+ Wi-Fi", 12, onAccent, bold = true).apply {
                background = rounded(accentStrong, 10)
                setPadding(px(12), px(7), px(12), px(7))
            })
        }
        content.addView(addWifiCard, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(6) })
    }

    content.addView(
        sectionLabel("Media casting"),
        LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { topMargin = px(8); bottomMargin = px(8) }
    )
    tiles(content, 1,
        Tile("Instant Local Media Caster", Mark.CAST, "Stream phone videos, music & photos to TV over Wi-Fi (no upload wait)") { show(Panel.MEDIA_CAST) }
    )
}

internal fun BridgeActivity.showUniversalBtKeysSheet() {
    showSheet("Universal Keyboard & Shortcuts", icon = Mark.KEY) { popup, frame ->
        val body = column()
        val snap = BluetoothHidController.currentStatus(this)
        val activeProfile = snap.activeProfile
        val isApple = activeProfile == BtHostProfile.MAC || activeProfile == BtHostProfile.IOS
        val primaryMod = if (isApple) 0x08 else 0x01 // Left GUI (Cmd) vs Left Ctrl
        val modLabel = if (isApple) "Cmd" else "Ctrl"

        // Profile Switcher Header Card
        val hostAddr = snap.hostAddress
        if (snap.state == BtHidConnectionState.CONNECTED && !hostAddr.isNullOrBlank()) {
            val hostLabel = snap.hostName ?: hostAddr
            val profBanner = row().apply {
                background = interactiveBackground(card(tint, 14, outlined = false).apply { setStroke(px(1), accent) }, radius = 14)
                minimumHeight = px(52)
                setPadding(px(12), px(9), px(12), px(9))
                isClickable = true
                isFocusable = true
                contentDescription = "Switch Bluetooth Key Profile"
                val copy = column().apply {
                    addView(text("Connected: $hostLabel", 13, ink, bold = true))
                    val pText = if (snap.selectedProfile == BtHostProfile.AUTO) {
                        "Key Profile: Auto · ${activeProfile.label}"
                    } else {
                        "Key Profile: ${activeProfile.label}"
                    }
                    addView(text(pText, 11, accent).apply { setPadding(0, px(2), 0, 0) })
                }
                addView(copy, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f).apply { marginEnd = px(8) })
                addView(text("Switch ▾", 12, accent, bold = true))
                setOnClickListener {
                    popup.dismiss()
                    showBluetoothHostProfilePicker(hostAddr, hostLabel) { showUniversalBtKeysSheet() }
                }
            }
            body.addView(profBanner, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
                bottomMargin = px(12)
            })
        } else {
            val hintCard = outlinedCard(surfaceElevated, radius = 14, stroke = 1)
            hintCard.addView(text("Connect Bluetooth to send PC, Mac, Phone & Smart TV shortcuts.", 12, muted))
            body.addView(hintCard, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
                bottomMargin = px(10)
            })
        }

        fun sendCombo(label: String, usage: Int, modifier: Int = 0, fallbackKeyCode: Int? = null) {
            if (BluetoothHidController.trySendHidCombo(this, usage, modifier)) {
                report("Sent $label.", NoticeTone.SUCCESS)
            } else if (fallbackKeyCode != null && connection != null) {
                sendKey(fallbackKeyCode)
                report("Sent $label.", NoticeTone.SUCCESS)
            } else {
                report("Connect a Bluetooth device to send $label.", NoticeTone.INFO)
            }
        }

        fun sendConsumer(label: String, usage16: Int, fallbackKeyCode: Int? = null) {
            if (BluetoothHidController.trySendConsumerUsage(this, usage16)) {
                report("Sent $label.", NoticeTone.SUCCESS)
            } else if (fallbackKeyCode != null && connection != null) {
                sendKey(fallbackKeyCode)
                report("Sent $label.", NoticeTone.SUCCESS)
            } else {
                report("Connect a Bluetooth device to send $label.", NoticeTone.INFO)
            }
        }

        fun shortcutGrid(title: String, items: List<Pair<String, () -> Unit>>) {
            body.addView(sectionLabel(title), LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
                bottomMargin = px(6)
            })
            val grid = column()
            val btns = items.map { (lbl, fn) ->
                button(lbl) { fn() }.apply {
                    textSize = 12.5f
                    minHeight = px(46)
                    minimumHeight = px(46)
                    setPadding(px(8), px(6), px(8), px(6))
                }
            }
            adaptiveGrid(grid, btns, compactCols = 2, wideCols = 3, gapDp = 7, rowGapDp = 7, compactThresholdDp = 320)
            body.addView(grid, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
                bottomMargin = px(12)
            })
        }

        shortcutGrid(
            "Navigation & special keys",
            listOf(
                "Esc" to { sendCombo("Esc", 0x29, 0, 111) },
                "Tab" to { sendCombo("Tab", 0x2B, 0, 61) },
                "Space" to { sendCombo("Space", 0x2C, 0, 62) },
                "Delete" to { sendCombo("Delete", 0x4C, 0, 112) },
                "Page Up" to { sendCombo("Page Up", 0x4B, 0, 92) },
                "Page Down" to { sendCombo("Page Down", 0x4E, 0, 93) }
            )
        )

        shortcutGrid(
            "System & app switching (${activeProfile.shortLabel})",
            listOf(
                (if (isApple) "Cmd + Tab" else "Alt + Tab") to {
                    sendCombo(if (isApple) "Cmd+Tab" else "Alt+Tab", 0x2B, if (isApple) 0x08 else 0x04)
                },
                (if (isApple) "Spotlight" else "Win / Start") to {
                    if (isApple) sendCombo("Spotlight", 0x2C, 0x08) else sendCombo("Win/Super", 0x00, 0x08)
                },
                (if (isApple) "Mission Control" else "Show Desktop") to {
                    if (isApple) sendConsumer("Mission Control", 0x029F) else sendCombo("Win+D", 0x07, 0x08)
                }
            )
        )

        shortcutGrid(
            "Editing",
            listOf(
                "$modLabel + C (Copy)" to { sendCombo("$modLabel+C", 0x06, primaryMod) },
                "$modLabel + V (Paste)" to { sendCombo("$modLabel+V", 0x19, primaryMod) },
                "$modLabel + Z (Undo)" to { sendCombo("$modLabel+Z", 0x1D, primaryMod) },
                "$modLabel + A (All)" to { sendCombo("$modLabel+A", 0x04, primaryMod) }
            )
        )

        attachSheetBody(frame, body)
        frame.addView(button("Done") { popup.dismiss() }, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
            topMargin = px(6)
        })
    }
}

private fun BridgeActivity.showManageRemotePinsSheet(tv: TvConnection) {
    showSheet("Manage Remote App Pins", icon = Mark.APPS) { popup, frame ->
        val body = column()
        val listHost = column()
        var query = ""
        val selected = pinnedPackages(tv).toMutableSet()

        val searchInput = input("Search installed TV apps…").apply {
            setSingleLine()
            setPadding(px(14), px(11), px(14), px(11))
        }
        body.addView(searchInput, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(10) })
        body.addView(listHost, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP))
        attachSheetBody(frame, body)

        var allApps: List<InstalledPackage> = emptyList()

        fun renderList() {
            if (!popup.isShowing) return
            listHost.removeAllViews()
            val filtered = if (query.isBlank()) allApps else allApps.filter { app ->
                displayName(app.id).contains(query, ignoreCase = true) ||
                    app.id.contains(query, ignoreCase = true)
            }
            if (filtered.isEmpty()) {
                listHost.addView(text("No matching TV apps found.", 13, muted).apply {
                    setPadding(px(4), px(8), px(4), px(8))
                })
                return
            }
            filtered.take(40).forEach { app ->
                val isPinned = app.id in selected
                val item = row().apply {
                    val bg = card(if (isPinned) tint else surfaceElevated, 14, outlined = false).apply {
                        setStroke(px(1), if (isPinned) accent else edge)
                    }
                    background = interactiveBackground(bg, radius = 14)
                    minimumHeight = px(52)
                    setPadding(px(11), px(8), px(11), px(8))
                    isClickable = true
                    isFocusable = true
                    contentDescription = "${displayName(app.id)}, ${if (isPinned) "pinned" else "not pinned"}"
                    addView(appBadge(app.id), LinearLayout.LayoutParams(px(32), px(32)).apply { marginEnd = px(10) })
                    val col = column().apply {
                        addView(text(displayName(app.id), 14, ink, bold = true).apply {
                            isSingleLine = true
                            ellipsize = android.text.TextUtils.TruncateAt.END
                        })
                        addView(text(app.id, 11, muted).apply {
                            typeface = monoTypeface
                            isSingleLine = true
                            ellipsize = android.text.TextUtils.TruncateAt.END
                        })
                    }
                    addView(col, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f).apply { marginEnd = px(8) })
                    addView(text(if (isPinned) "Pinned" else "Pin", 11, if (isPinned) onAccent else accent, bold = true).apply {
                        background = if (isPinned) rounded(accentStrong, 9) else card(field, 9, outlined = true)
                        setPadding(px(10), px(5), px(10), px(5))
                    })
                    setOnClickListener {
                        val next = !isPinned
                        if (next) selected.add(app.id) else selected.remove(app.id)
                        setPinned(tv, app.id, next)
                        renderList()
                    }
                }
                listHost.addView(item, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(7) })
            }
        }

        searchInput.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                query = s?.toString().orEmpty()
                renderList()
            }
            override fun afterTextChanged(s: android.text.Editable?) = Unit
        })

        val footer = row()
        footer.addView(button("Done", emphasis = true) {
            popup.dismiss()
            refresh()
        }, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP))
        frame.addView(footer, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { topMargin = px(8) })

        listHost.addView(text("Loading installed TV apps…", 13, muted).apply {
            setPadding(px(4), px(8), px(4), px(8))
        })
        tvTask({
            val userPkgs = runCatching { userPackages() }.getOrDefault(emptySet())
            installed().filter { it.enabled }.sortedWith(
                compareByDescending<InstalledPackage> { it.id in selected }
                    .thenByDescending { it.id in userPkgs || it.id in KNOWN_TV_APP_NAMES }
                    .thenBy { displayName(it.id).lowercase() }
            )
        }) { loaded ->
            allApps = loaded
            renderList()
        }
    }
}

private data class RemoteKey(val mark: Mark?, val name: String, val code: Int, val label: String = "")

private fun BridgeActivity.keyLayout(index: Int) = LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f).apply {
    if (index > 0) marginStart = px(7)
}

private fun BridgeActivity.remoteIcon(mark: Mark, label: String, round: Boolean = false, action: () -> Unit) =
    ImageButton(this).apply {
        contentDescription = label
        setImageDrawable(BridgeIcon(mark, accent, px(21)))
        scaleType = ImageView.ScaleType.CENTER
        background = remoteKeySurface(if (round) 30 else 14)
        setOnClickListener { action() }
    }

private fun BridgeActivity.remoteKeySurface(radius: Int = 14) = RippleDrawable(
    ColorStateList.valueOf(ripple), card(tint, radius, outlined = true), null
)

private fun BridgeActivity.remoteKeyRow(parent: LinearLayout, keys: List<RemoteKey>) {
    val line = row()
    for ((index, key) in keys.withIndex()) {
        val send = { sendKey(key.code) }
        val view = if (key.label.isEmpty() && key.mark != null) remoteIcon(key.mark, key.name, action = send)
        else button(key.label, key.name, action = send).apply {
            setTextColor(accent)
            textSize = 14f
            background = remoteKeySurface()
            key.mark?.let { labelIcon(this, it) }
        }
        line.addView(view, keyLayout(index))
    }
    parent.addView(line, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(8) })
}

internal fun BridgeActivity.mirror() {
    val tv = connection ?: return
    pageHeader("Screen Mirror", "Tap, hold, or swipe the live TV frame to control your TV")
    var settings = MirrorSettingsStore.load(this)
    if (mirrorPaused == null) {
        mirrorPaused = !settings.startVideoOnOpen
    }
    var paused = mirrorPaused ?: false

    val session = MirrorSessionController(
        activity = this,
        tv = tv,
        getSettings = { settings },
        isPaused = { paused }
    )

    val liveDot = View(this).apply { background = rounded(greenStroke, 8) }
    val state = text("Live view", 12, successInk, true)
    val statePill = row().apply {
        background = card(greenBg, 20, outlined = false).apply { setStroke(px(1), greenStroke) }
        setPadding(px(11), px(6), px(12), px(6))
        addView(liveDot, LinearLayout.LayoutParams(px(7), px(7)).apply { marginEnd = px(6) })
        addView(state)
    }
    val profileBadge = text("", 11, muted).apply {
        typeface = monoTypeface
        setPadding(px(4), px(4), px(4), 0)
    }

    val mode = row().apply { gravity = Gravity.CENTER_VERTICAL }
    mode.addView(statePill, LinearLayout.LayoutParams(BridgeActivity.WRAP, BridgeActivity.WRAP))
    mode.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))

    lateinit var settingsHeaderBtn: ImageButton
    val toggle = button("Pause") {}.apply {
        minHeight = px(48)
        minimumHeight = px(48)
        textSize = 13f
        setPadding(px(16), 0, px(16), 0)
    }

    val viewport = MirrorLiveViewport(this) { start, end, interval ->
        sendInput { gesture(start.first, start.second, end.first, end.second, interval) }
    }
    val screen = viewport.touchOverlay
    viewport.background = card(0xFF0D1219.toInt(), 18, outlined = true)
    viewport.clipToOutline = true
    viewport.touchLocked = mirrorTouchLocked
    var streamMode = if (paused) MirrorStreamMode.PAUSED else MirrorStreamMode.CONNECTING
    var streamMeasuredFps = 0

    fun mirrorKeySurface(opacity: Float, active: Boolean = false): RippleDrawable {
        val alpha = (opacity.coerceIn(MirrorSettings.MIN_BG_OPACITY, MirrorSettings.MAX_BG_OPACITY) * 255f).roundToInt()
        val baseColor = if (active) accentStrong else tint
        val fill = Color.argb(alpha, Color.red(baseColor), Color.green(baseColor), Color.blue(baseColor))
        val stroke = Color.argb((alpha * 0.85f).roundToInt().coerceAtLeast(70), Color.red(edge), Color.green(edge), Color.blue(edge))
        val drawable = card(fill, 14, outlined = false).apply {
            setStroke(px(1), if (active) accent else stroke)
        }
        return RippleDrawable(ColorStateList.valueOf(ripple), drawable, null)
    }

    // Swappable control slots (topSlot above frame, bottomSlot below frame)
    val topSlot = column().apply { tag = "mirror_top_control_slot" }
    val bottomSlot = column().apply { tag = "mirror_bottom_control_slot" }
    val dpadBlock = column().apply { tag = "mirror_dpad_controls" }
    val actionBlock = column().apply { tag = "mirror_action_controls" }

    // Quick utility strip: Fullscreen | Dark Backdrop | Rotate | Lock Touch | PiP
    val utilityRow = row().apply { gravity = Gravity.CENTER_VERTICAL }
    lateinit var fullscreenUtilBtn: ImageButton
    lateinit var darkUtilBtn: ImageButton
    lateinit var rotateUtilBtn: ImageButton
    lateinit var lockUtilBtn: ImageButton
    lateinit var pipUtilBtn: ImageButton

    lateinit var syncMirrorStateUi: () -> Unit
    lateinit var rebuildMirrorControls: () -> Unit
    lateinit var restartMirrorStream: () -> Unit

    fun openMirrorSettings() {
        showMirrorSettingsSheet { updated ->
            settings = updated
            rebuildMirrorControls()
            syncMirrorStateUi()
            session.syncRemoteKeepOn()
            session.syncClipboard()
            restartMirrorStream()
            report(
                "Mirror settings saved (${updated.resolutionLimit.label} · ${updated.videoCodec.label} · ${updated.framerateLimitFps} fps · ${updated.videoBitrateMbps} Mbps).",
                NoticeTone.SUCCESS
            )
        }
    }

    settingsHeaderBtn = ImageButton(this).apply {
        contentDescription = "Mirroring Settings"
        setImageDrawable(BridgeIcon(Mark.SETTINGS, accent, px(20)))
        scaleType = ImageView.ScaleType.CENTER
        background = interactiveBackground(card(surfaceElevated, 14, outlined = true), radius = 14)
        setOnClickListener { openMirrorSettings() }
    }
    mode.addView(settingsHeaderBtn, LinearLayout.LayoutParams(px(48), px(48)).apply { marginEnd = px(8) })
    mode.addView(toggle)
    content.addView(mode, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(4) })
    content.addView(profileBadge, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(10) })

    fun buildUtilityBtn(mark: Mark, desc: String, onClick: () -> Unit): ImageButton =
        ImageButton(this).apply {
            contentDescription = desc
            setImageDrawable(BridgeIcon(mark, ink, px(20)))
            scaleType = ImageView.ScaleType.CENTER
            background = interactiveBackground(card(surfaceElevated, 14, outlined = true), radius = 14)
            setOnClickListener { onClick() }
        }

    fullscreenUtilBtn = buildUtilityBtn(Mark.FULLSCREEN, "Fullscreen Screen Mirror") {
        enterMirrorFullscreen(overlayMode = false, landscape = true)
    }
    darkUtilBtn = buildUtilityBtn(Mark.MOON, "Toggle Dark Backdrop") {
        mirrorDarkBackdrop = !mirrorDarkBackdrop
        syncMirrorStateUi()
        report(
            if (mirrorDarkBackdrop) "Dark Mirror backdrop enabled." else "Standard Mirror backdrop restored.",
            NoticeTone.INFO
        )
    }
    rotateUtilBtn = buildUtilityBtn(Mark.ROTATE_SCREEN, "Rotate Screen Mirror") {
        rotateMirrorScreen(settings.syncRemoteRotation)
    }
    lockUtilBtn = buildUtilityBtn(Mark.BLOCK, "Lock Video Touch Input") {
        mirrorTouchLocked = !mirrorTouchLocked
        screen.touchLocked = mirrorTouchLocked
        syncMirrorStateUi()
        report(
            if (mirrorTouchLocked) "Video touch input locked — use control buttons to navigate."
            else "Video touch input unlocked.",
            NoticeTone.INFO
        )
    }
    pipUtilBtn = buildUtilityBtn(Mark.PIP, "Picture-in-Picture Mode") {
        enterMirrorPictureInPicture()
    }
    listOf(fullscreenUtilBtn, darkUtilBtn, rotateUtilBtn, lockUtilBtn, pipUtilBtn).forEachIndexed { idx, btn ->
        utilityRow.addView(btn, LinearLayout.LayoutParams(0, px(48), 1f).apply {
            if (idx > 0) marginStart = px(8)
        })
    }

    // Add topSlot -> utilityRow -> MirrorLiveViewport -> bottomSlot
    content.addView(topSlot, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(8) })
    content.addView(utilityRow, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(8) })
    content.addView(viewport, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
        bottomMargin = px(8)
    })
    content.addView(bottomSlot, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(10) })

    syncMirrorStateUi = {
        state.text = if (paused) "Paused" else "Live view"
        liveDot.background = rounded(if (paused) orange else greenStroke, 8)
        statePill.background = card(if (paused) warningBg else greenBg, 20, outlined = false).apply {
            setStroke(px(1), if (paused) orange else greenStroke)
        }
        state.setTextColor(if (paused) orange else successInk)
        val label = if (paused) "Resume" else "Pause"
        toggle.text = label
        toggle.contentDescription = "$label mirror"
        screen.placeholderText = if (paused) "Stream paused · Tap Resume to start" else "Waiting for first TV frame…"
        viewport.background = card(if (mirrorDarkBackdrop) Color.BLACK else 0xFF0D1219.toInt(), 18, outlined = true)
        profileBadge.text = buildString {
            append(streamMode.label)
            if (streamMeasuredFps > 0 && !paused) append(" (${streamMeasuredFps} fps)")
            append(" · ${settings.resolutionLimit.label} · ${settings.videoCodec.label} · ${settings.framerateLimitFps} fps · ${settings.videoBitrateMbps} Mbps")
            if (settings.syncRemoteRotation) append(" · Sync Rot")
            if (settings.keepRemoteScreenOn) append(" · Stay On")
            if (settings.syncClipboard) append(" · Clip Sync")
            if (mirrorTouchLocked) append(" · Touch Lock")
        }
        fun styleUtil(btn: ImageButton, mark: Mark, active: Boolean) {
            btn.background = interactiveBackground(
                if (active) card(tint, 14, outlined = false).apply { setStroke(px(1), accent) }
                else card(surfaceElevated, 14, outlined = true),
                radius = 14
            )
            btn.setImageDrawable(BridgeIcon(mark, if (active) accent else ink, px(20)))
        }
        styleUtil(fullscreenUtilBtn, Mark.FULLSCREEN, false)
        styleUtil(darkUtilBtn, Mark.MOON, mirrorDarkBackdrop)
        styleUtil(rotateUtilBtn, Mark.ROTATE_SCREEN, settings.syncRemoteRotation)
        styleUtil(lockUtilBtn, Mark.BLOCK, mirrorTouchLocked)
        styleUtil(pipUtilBtn, Mark.PIP, false)
    }

    fun toggleVideoPaused() {
        paused = !paused
        mirrorPaused = paused
        if (paused) {
            streamMode = MirrorStreamMode.PAUSED
            streamMeasuredFps = 0
        }
        syncMirrorStateUi()
        rebuildMirrorControls()
        session.syncRemoteKeepOn()
        session.syncClipboard()
        restartMirrorStream()
    }
    toggle.setOnClickListener { toggleVideoPaused() }

    rebuildMirrorControls = {
        val scale = settings.buttonSizeScale
        val opacity = settings.buttonBgOpacity
        val btnHeightPx = px((52f * scale).roundToInt().coerceAtLeast(48))
        val iconPx = px((21f * scale).roundToInt().coerceIn(15, 28))
        val okTextSp = (14f * scale).coerceIn(11f, 19f)

        fun scaledIconBtn(mark: Mark, desc: String, active: Boolean = false, onClick: () -> Unit): ImageButton =
            ImageButton(this).apply {
                contentDescription = desc
                setImageDrawable(BridgeIcon(mark, if (active) onAccent else accent, iconPx))
                scaleType = ImageView.ScaleType.CENTER
                background = mirrorKeySurface(opacity, active = active)
                setOnClickListener { onClick() }
            }

        fun scaledLabelBtn(label: String, desc: String, onClick: () -> Unit) =
            button(label, desc, action = onClick).apply {
                setTextColor(accent)
                textSize = okTextSp
                minHeight = btnHeightPx
                minimumHeight = btnHeightPx
                setPadding(px(4), 0, px(4), 0)
                background = mirrorKeySurface(opacity)
            }

        // Build D-Pad row: ↑ ← OK → ↓
        dpadBlock.removeAllViews()
        val dpadRow = row()
        val dpadViews = listOf<View>(
            scaledIconBtn(Mark.UP, "Up") { sendKey(19) },
            scaledIconBtn(Mark.LEFT, "Left") { sendKey(21) },
            scaledLabelBtn("OK", "Select") { sendKey(23) },
            scaledIconBtn(Mark.RIGHT, "Right") { sendKey(22) },
            scaledIconBtn(Mark.DOWN, "Down") { sendKey(20) }
        )
        dpadViews.forEachIndexed { idx, v ->
            dpadRow.addView(v, LinearLayout.LayoutParams(0, btnHeightPx, 1f).apply {
                if (idx > 0) marginStart = px(8)
            })
        }
        dpadBlock.addView(dpadRow, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP))

        // Build Action row: Screenshot | Video Pause/Resume | Home | Keyboard | Back + Play/Vol strip
        actionBlock.removeAllViews()
        val primaryActionsRow = row()
        val actionViews = listOf<View>(
            scaledIconBtn(Mark.PHOTO, "Screenshot") { saveScreenshot() },
            scaledIconBtn(
                mark = if (paused) Mark.VIDEO_OFF else Mark.VIDEO,
                desc = if (paused) "Resume video stream" else "Pause video stream",
                active = paused
            ) { toggleVideoPaused() },
            scaledIconBtn(Mark.HOME, "Home on TV") { sendKey(3) },
            scaledIconBtn(Mark.KEYBOARD, "Quick TV Keyboard") { showMirrorKeyboardDialog() },
            scaledIconBtn(Mark.BACK, "Back on TV") { sendKey(4) }
        )
        actionViews.forEachIndexed { idx, v ->
            primaryActionsRow.addView(v, LinearLayout.LayoutParams(0, btnHeightPx, 1f).apply {
                if (idx > 0) marginStart = px(8)
            })
        }
        actionBlock.addView(primaryActionsRow, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
            bottomMargin = px(8)
        })

        val mediaRow = row()
        val mediaHeightPx = px((46f * scale).roundToInt().coerceAtLeast(44))
        val mediaViews = listOf<View>(
            scaledIconBtn(Mark.MINUS, "Volume down") { sendKey(25) },
            scaledIconBtn(Mark.PLAY, "Play or pause") { sendKey(85) },
            scaledIconBtn(Mark.ADD, "Volume up") { sendKey(24) }
        )
        mediaViews.forEachIndexed { idx, v ->
            mediaRow.addView(v, LinearLayout.LayoutParams(0, mediaHeightPx, 1f).apply {
                if (idx > 0) marginStart = px(8)
            })
        }
        actionBlock.addView(mediaRow, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP))

        // Place D-Pad and Action blocks into topSlot / bottomSlot based on swapButtonPositions
        topSlot.removeAllViews()
        bottomSlot.removeAllViews()
        if (settings.swapButtonPositions) {
            topSlot.addView(actionBlock, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP))
            bottomSlot.addView(dpadBlock, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP))
        } else {
            topSlot.addView(dpadBlock, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP))
            bottomSlot.addView(actionBlock, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP))
        }
    }

    // Screen Mirror Magnifier (1x / 2x / 3x) & Pixel Color / (X, Y) Coordinate Inspector
    val inspectReadout = text("Tap frame when Inspect Pixel is on to read (X, Y) & #RRGGBB", 11, muted).apply {
        typeface = monoTypeface
        setPadding(0, px(4), 0, 0)
    }
    val colorSwatch = View(this).apply {
        background = rounded(0xFF0F172A.toInt(), 6)
        visibility = View.GONE
    }
    val copyPixelBtn = textButton("Copy") {
        val sampleText = inspectReadout.text.toString()
        val cb = getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
        cb.setPrimaryClip(android.content.ClipData.newPlainText("TV Pixel Sample", sampleText))
        report("Copied pixel coordinates & color: $sampleText", NoticeTone.SUCCESS)
    }.apply {
        textSize = 11f
        minHeight = px(36)
        minimumHeight = px(36)
        visibility = View.GONE
    }
    screen.onPixelSampled = { sample ->
        colorSwatch.visibility = View.VISIBLE
        copyPixelBtn.visibility = View.VISIBLE
        colorSwatch.background = card(sample.argb, 6, outlined = true)
        inspectReadout.text = "TV (${sample.x}, ${sample.y}) · ${sample.hexRgb} · Luma ${sample.lumaPct}%"
    }

    val magCard = outlinedCard(field, radius = 16, stroke = 1).apply {
        setPadding(px(12), px(10), px(12), px(10))
    }
    val magTop = row().apply { gravity = Gravity.CENTER_VERTICAL }
    val zoomPills = mutableListOf<android.widget.Button>()
    fun syncZoomPills(activeZoom: Float) {
        val factors = listOf(1f, 2f, 3f)
        zoomPills.forEachIndexed { idx, btn ->
            val on = kotlin.math.abs(factors[idx] - activeZoom) < 0.1f
            btn.background = interactiveBackground(
                if (on) card(accentStrong, 10, outlined = false) else card(surfaceElevated, 10, outlined = true),
                radius = 10
            )
            btn.setTextColor(if (on) onAccent else ink)
        }
    }
    listOf(1f to "1×", 2f to "2×", 3f to "3×").forEachIndexed { idx, (factor, lbl) ->
        val zBtn = button(lbl, "Zoom mirror $lbl") {
            viewport.setZoomFactor(factor)
            syncZoomPills(factor)
        }.apply {
            textSize = if (resources.configuration.screenWidthDp < 360) 11f else 12f
            isSingleLine = true
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            minHeight = px(38)
            minimumHeight = px(38)
            setPadding(px(6), px(4), px(6), px(4))
        }
        zoomPills += zBtn
        magTop.addView(zBtn, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 0.72f).apply {
            if (idx > 0) marginStart = px(5)
        })
    }
    lateinit var inspectBtn: android.widget.Button
    fun syncInspectBtn() {
        val on = screen.inspectMode
        inspectBtn.text = if (on) "Inspect: ON" else "Inspect Pixel"
        inspectBtn.background = interactiveBackground(
            if (on) card(tint, 10, outlined = false).apply { setStroke(px(1), accent) }
            else card(surfaceElevated, 10, outlined = true),
            radius = 10
        )
        inspectBtn.setTextColor(if (on) accent else ink)
    }
    inspectBtn = button("Inspect Pixel", "Toggle pixel color and coordinate inspector") {
        screen.inspectMode = !screen.inspectMode
        syncInspectBtn()
        report(
            if (screen.inspectMode) "Pixel Inspector ON — tap or drag on the preview to read (X, Y) & #RRGGBB."
            else "Touch Control mode restored.",
            NoticeTone.INFO
        )
    }.apply {
        textSize = if (resources.configuration.screenWidthDp < 360) 11f else 12f
        isSingleLine = true
        maxLines = 1
        ellipsize = android.text.TextUtils.TruncateAt.END
        minHeight = px(38)
        minimumHeight = px(38)
        setPadding(px(6), px(4), px(6), px(4))
    }
    magTop.addView(inspectBtn, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1.45f).apply {
        marginStart = px(6)
    })
    syncZoomPills(1f)
    syncInspectBtn()
    magCard.addView(magTop)
    val readoutRow = row().apply {
        gravity = Gravity.CENTER_VERTICAL
        setPadding(0, px(4), 0, 0)
        addView(colorSwatch, LinearLayout.LayoutParams(px(18), px(18)).apply { marginEnd = px(8) })
        addView(inspectReadout, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f))
        addView(copyPixelBtn, LinearLayout.LayoutParams(BridgeActivity.WRAP, BridgeActivity.WRAP))
    }
    magCard.addView(readoutRow)
    content.addView(magCard, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
        bottomMargin = px(10)
    })

    // Styled Capture Action Pills (matching Remote screen)
    val stackMirrorCapture = resources.configuration.screenWidthDp < 350 || resources.configuration.fontScale > 1.2f
    val captureRow = if (stackMirrorCapture) column() else row()
    fun capturePill(
        label: String,
        dotColor: Int,
        onHold: (() -> Unit)? = null,
        action: () -> Unit
    ): Pair<LinearLayout, android.widget.TextView> {
        val labelTv = text(label, 13, ink, bold = true).apply {
            isSingleLine = true
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
        }
        val pill = row().apply {
            gravity = Gravity.CENTER
            minimumHeight = px(48)
            background = interactiveBackground(card(field, 14, outlined = true), radius = 14)
            setPadding(px(12), px(10), px(12), px(10))
            addView(View(this@mirror).apply { background = rounded(dotColor, 8) },
                LinearLayout.LayoutParams(px(8), px(8)).apply { marginEnd = px(8) })
            addView(labelTv)
            isClickable = true
            isFocusable = true
            contentDescription = label
            setOnClickListener { action() }
            if (onHold != null) {
                isLongClickable = true
                setOnLongClickListener {
                    onHold()
                    true
                }
            }
        }
        return pill to labelTv
    }
    val (shotPill, _) = capturePill("Take Screenshot", green, action = ::saveScreenshot)
    val (recPill, recPillLabel) = capturePill(
        "Record Video",
        rose,
        onHold = ::openScreenRecordSettings,
        action = ::handleScreenRecordTap
    )
    if (stackMirrorCapture) {
        captureRow.addView(shotPill, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(8) })
        captureRow.addView(recPill, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP))
    } else {
        captureRow.addView(shotPill, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f))
        captureRow.addView(recPill, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f).apply { marginStart = px(10) })
    }
    val updateMirrorRecordPill: (ScreenRecordSnapshot) -> Unit = { snap ->
        when (snap.phase) {
            ScreenRecordPhase.RECORDING -> {
                recPill.background = interactiveBackground(
                    card(dangerBg, 14, outlined = false).apply { setStroke(px(1), rose) },
                    focusFill = dangerBg,
                    radius = 14
                )
                recPillLabel.text = "Stop (${formatDurationMmSs(snap.elapsedSeconds)})"
                recPillLabel.setTextColor(dangerInk)
                recPill.contentDescription = getString(R.string.screen_record_stop)
            }
            ScreenRecordPhase.SAVING -> {
                recPill.background = interactiveBackground(
                    card(tint, 14, outlined = false).apply { setStroke(px(1), accent) },
                    radius = 14
                )
                recPillLabel.text = "Saving…"
                recPillLabel.setTextColor(accent)
                recPill.contentDescription = getString(R.string.screen_record_notif_saving)
            }
            ScreenRecordPhase.IDLE -> {
                recPill.background = interactiveBackground(card(field, 14, outlined = true), radius = 14)
                recPillLabel.text = "Record Video"
                recPillLabel.setTextColor(ink)
                recPill.contentDescription = "Record Video"
            }
        }
    }
    activeRecordUiListener = updateMirrorRecordPill
    ScreenRecordSession.addListener(updateMirrorRecordPill)
    content.addView(captureRow, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP))

    val streamEngine = MirrorLiveStreamEngine(
        scope = scope,
        tv = tv,
        viewport = viewport,
        getSettings = { settings },
        isPaused = { paused },
        onStatusChanged = { modeNow, fps ->
            streamMode = modeNow
            streamMeasuredFps = fps
            syncMirrorStateUi()
        },
        onError = { error ->
            if (isConnectionLostError(error)) {
                handleConnectionLost(tv)
            } else {
                report(error.message?.take(150) ?: "The TV stream could not be read.", NoticeTone.ERROR)
            }
        }
    )

    activeMirrorStreamStop = { streamEngine.stop() }

    // Teardown live Mirror listeners & hardware stream cleanly on detach
    viewport.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
        override fun onViewAttachedToWindow(v: View) {
            session.syncRemoteKeepOn()
            session.syncClipboard()
            if (!paused) streamEngine.start()
        }

        override fun onViewDetachedFromWindow(v: View) {
            streamEngine.stop()
            session.teardown(restoreStayOn = !isMirrorPanelActive())
        }
    })

    restartMirrorStream = {
        if (paused) streamEngine.stop() else streamEngine.start()
    }

    // Initial render
    rebuildMirrorControls()
    syncMirrorStateUi()
    session.syncRemoteKeepOn()
    session.syncClipboard()
    restartMirrorStream()
}

private class RemotePad(
    private val activity: BridgeActivity,
    private val send: (Int) -> Unit
) : View(activity) {
    private val brush = Paint(Paint.ANTI_ALIAS_FLAG)
    private var startX = 0f
    private var startY = 0f
    var touchMode = false
        set(value) { field = value; invalidate() }

    init {
        contentDescription = "Directional pad"
        isFocusable = true
        isClickable = true
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val cx = width / 2f
        val cy = height / 2f
        if (touchMode) {
            val padRect = RectF(activity.px(4).toFloat(), activity.px(4).toFloat(), width - activity.px(4).toFloat(), height - activity.px(4).toFloat())
            val r = activity.px(24).toFloat()
            brush.style = Paint.Style.FILL
            brush.color = if (activity.dark) 0xFF0C1420.toInt() else Color.WHITE
            canvas.drawRoundRect(padRect, r, r, brush)
            brush.style = Paint.Style.STROKE
            brush.strokeWidth = activity.px(2).toFloat()
            brush.color = if (activity.dark) 0xFF1E3A5F.toInt() else activity.edge
            canvas.drawRoundRect(padRect, r, r, brush)
            brush.style = Paint.Style.FILL
            brush.color = if (activity.dark) 0xFFB0DEFF.toInt() else activity.accent
            brush.textAlign = Paint.Align.CENTER
            brush.textSize = min(activity.px(15).toFloat(), (width * 0.048f).coerceAtLeast(activity.px(12).toFloat()))
            brush.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            canvas.drawText("Swipe to move · Tap to select", cx, cy + brush.textSize / 3f, brush)
            return
        }

        val radius = min(cx, cy) * 0.94f
        val innerRadius = radius * 0.91f
        val centerRadius = radius * 0.34f

        brush.style = Paint.Style.FILL
        brush.color = if (activity.dark) 0xFF0C1420.toInt() else Color.WHITE
        canvas.drawCircle(cx, cy, radius, brush)
        brush.style = Paint.Style.STROKE
        brush.strokeWidth = activity.px(2).toFloat()
        brush.color = if (activity.dark) 0xFF1E3A5F.toInt() else activity.edge
        canvas.drawCircle(cx, cy, radius, brush)

        brush.style = Paint.Style.FILL
        brush.color = if (activity.dark) 0xFF0F1926.toInt() else 0xFFF8FAFC.toInt()
        canvas.drawCircle(cx, cy, innerRadius, brush)
        brush.style = Paint.Style.STROKE
        brush.strokeWidth = activity.px(1).toFloat()
        brush.color = activity.edge
        canvas.drawCircle(cx, cy, innerRadius, brush)

        val d1 = radius * 0.65f
        val d2 = centerRadius * 1.15f
        canvas.drawLine(cx - d1, cy - d1, cx - d2, cy - d2, brush)
        canvas.drawLine(cx + d1, cy - d1, cx + d2, cy - d2, brush)
        canvas.drawLine(cx - d1, cy + d1, cx - d2, cy + d2, brush)
        canvas.drawLine(cx + d1, cy + d1, cx + d2, cy + d2, brush)

        brush.style = Paint.Style.FILL
        brush.color = if (activity.dark) 0xFFB0DEFF.toInt() else activity.accent
        val arrowDist = radius * 0.66f
        val sz = (radius * 0.088f).coerceIn(activity.px(6).toFloat(), activity.px(10).toFloat())
        fun drawTri(px0: Float, py0: Float, px1: Float, py1: Float, px2: Float, py2: Float) {
            val p = Path().apply { moveTo(px0, py0); lineTo(px1, py1); lineTo(px2, py2); close() }
            canvas.drawPath(p, brush)
        }
        drawTri(cx, cy - arrowDist - sz, cx - sz, cy - arrowDist + sz * 0.7f, cx + sz, cy - arrowDist + sz * 0.7f)
        drawTri(cx, cy + arrowDist + sz, cx - sz, cy + arrowDist - sz * 0.7f, cx + sz, cy + arrowDist - sz * 0.7f)
        drawTri(cx - arrowDist - sz, cy, cx - arrowDist + sz * 0.7f, cy - sz, cx - arrowDist + sz * 0.7f, cy + sz)
        drawTri(cx + arrowDist + sz, cy, cx + arrowDist - sz * 0.7f, cy - sz, cx + arrowDist - sz * 0.7f, cy + sz)

        brush.style = Paint.Style.FILL
        brush.color = activity.accentPill
        canvas.drawCircle(cx, cy, centerRadius, brush)
        brush.style = Paint.Style.STROKE
        brush.strokeWidth = activity.px(2).toFloat()
        brush.color = activity.accentBright
        canvas.drawCircle(cx, cy, centerRadius, brush)

        brush.style = Paint.Style.FILL
        brush.color = Color.WHITE
        brush.textAlign = Paint.Align.CENTER
        brush.typeface = Typeface.DEFAULT_BOLD
        brush.textSize = (centerRadius * 0.56f).coerceIn(activity.px(10).toFloat(), activity.px(20).toFloat())
        canvas.drawText("OK", cx, cy + brush.textSize * 0.35f, brush)
    }

    override fun performClick(): Boolean {
        super.performClick()
        send(23)
        return true
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent.requestDisallowInterceptTouchEvent(true)
                startX = event.x
                startY = event.y
            }
            MotionEvent.ACTION_UP -> {
                parent.requestDisallowInterceptTouchEvent(false)
                val x = event.x - if (touchMode) startX else width / 2f
                val y = event.y - if (touchMode) startY else height / 2f
                val middle = if (touchMode) activity.px(18).toFloat() else min(width, height) * .18f
                val code = when {
                    x * x + y * y <= middle * middle -> 23
                    kotlin.math.abs(x) > kotlin.math.abs(y) -> if (x < 0) 21 else 22
                    else -> if (y < 0) 19 else 20
                }
                if (code == 23) performClick() else send(code)
            }
            MotionEvent.ACTION_CANCEL -> parent.requestDisallowInterceptTouchEvent(false)
        }
        return true
    }
}

internal data class MirrorPixelSample(
    val x: Int,
    val y: Int,
    val argb: Int,
    val hexRgb: String,
    val lumaPct: Int
)

internal fun sampleBitmapPixelHexAndCoords(bitmap: Bitmap, normX: Float, normY: Float): MirrorPixelSample {
    val pxX = (normX.coerceIn(0f, 1f) * (bitmap.width - 1).coerceAtLeast(0)).roundToInt()
        .coerceIn(0, (bitmap.width - 1).coerceAtLeast(0))
    val pxY = (normY.coerceIn(0f, 1f) * (bitmap.height - 1).coerceAtLeast(0)).roundToInt()
        .coerceIn(0, (bitmap.height - 1).coerceAtLeast(0))
    val argb = bitmap.getPixel(pxX, pxY)
    val r = Color.red(argb)
    val g = Color.green(argb)
    val b = Color.blue(argb)
    val hex = String.format(java.util.Locale.US, "#%02X%02X%02X", r, g, b)
    val lumaPct = (((0.2126 * r + 0.7152 * g + 0.0722 * b) / 255.0) * 100.0).roundToInt().coerceIn(0, 100)
    return MirrorPixelSample(pxX, pxY, argb, hex, lumaPct)
}

internal class TouchPreview(
    private val activity: BridgeActivity,
    val send: (Pair<Int, Int>, Pair<Int, Int>, Long) -> Unit
) : View(activity) {
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    private val reticlePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val region = RectF()
    private val srcRect = android.graphics.Rect()
    private var start: Pair<Int, Int>? = null
    private var startTime = 0L
    private var zoomFactor = 1f
    private var panX = 0.5f
    private var panY = 0.5f
    private var lastTouchX = 0f
    private var lastTouchY = 0f
    private var pointerDownX = 0f
    private var pointerDownY = 0f
    private var lastInspectNormX: Float? = null
    private var lastInspectNormY: Float? = null
    var inspectMode = false
        set(value) {
            field = value
            invalidate()
        }
    var fillViewport = false
        set(value) {
            if (field != value) {
                field = value
                invalidate()
            }
        }
    var touchLocked = false
    var videoStreamActive = false
        set(value) {
            if (field != value) {
                field = value
                setBackgroundColor(if (value) Color.TRANSPARENT else 0xFF0D1219.toInt())
                invalidate()
            }
        }
    var externalBitmapProvider: (() -> Bitmap?)? = null
    var onTransformChanged: (() -> Unit)? = null
    private var externalVideoW: Int = 1920
    private var externalVideoH: Int = 1080
    var onPixelSampled: ((MirrorPixelSample) -> Unit)? = null
    var nativeWidth: Int = 0
    var nativeHeight: Int = 0
    var placeholderText: String = "Waiting for first TV frame…"
        set(value) {
            if (field != value) {
                field = value
                if (frame == null && !videoStreamActive) invalidate()
            }
        }
    var frame: Bitmap? = null
        set(value) {
            field = value
            invalidate()
        }

    fun setExternalVideoSize(w: Int, h: Int) {
        if (w > 0 && h > 0) {
            externalVideoW = w
            externalVideoH = h
            invalidate()
        }
    }

    fun currentZoomFactor(): Float = zoomFactor
    fun currentPanX(): Float = panX
    fun currentPanY(): Float = panY

    fun setDecodedFrame(decoded: DecodedMirrorFrame) {
        nativeWidth = decoded.nativeWidth
        nativeHeight = decoded.nativeHeight
        frame = decoded.bitmap
    }

    init {
        setBackgroundColor(0xFF0D1219.toInt())
        contentDescription = "Live TV preview"
        isClickable = true
    }

    fun setZoomFactor(factor: Float) {
        zoomFactor = factor.coerceIn(1f, 4f)
        if (zoomFactor <= 1.01f) {
            panX = 0.5f
            panY = 0.5f
        }
        onTransformChanged?.invoke()
        invalidate()
    }

    private fun activeSourceDims(): Pair<Int, Int>? {
        val img = frame
        if (!videoStreamActive && img != null && img.width > 0 && img.height > 0) {
            return img.width to img.height
        }
        if (videoStreamActive) {
            val w = externalVideoW.takeIf { it > 0 } ?: nativeWidth.takeIf { it > 0 } ?: 1920
            val h = externalVideoH.takeIf { it > 0 } ?: nativeHeight.takeIf { it > 0 } ?: 1080
            return w to h
        }
        return if (img != null && img.width > 0 && img.height > 0) img.width to img.height else null
    }

    private fun updateRegionFor(srcW: Int, srcH: Int) {
        if (width <= 0 || height <= 0 || srcW <= 0 || srcH <= 0) return
        val ratio = if (fillViewport) {
            maxOf(width.toFloat() / srcW, height.toFloat() / srcH)
        } else {
            min(width.toFloat() / srcW, height.toFloat() / srcH)
        }
        val drawW = srcW * ratio
        val drawH = srcH * ratio
        val left = (width - drawW) / 2f
        val top = (height - drawH) / 2f
        region.set(left, top, left + drawW, top + drawH)
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val availW = MeasureSpec.getSize(widthMeasureSpec).coerceAtLeast(activity.px(220))
        val dims = activeSourceDims()
        val aspect = if (dims != null && dims.first > 0 && dims.second > 0) {
            (dims.second.toFloat() / dims.first.toFloat()).coerceIn(0.45f, 1.25f)
        } else {
            9f / 16f
        }
        val screenHDp = activity.resources.configuration.screenHeightDp
        val maxH = (activity.px(screenHDp) * 0.44f).roundToInt().coerceIn(activity.px(140), activity.px(380))
        val targetH = (availW * aspect).roundToInt().coerceIn(activity.px(140), maxH)
        val w = resolveSize(availW, widthMeasureSpec)
        val h = if (MeasureSpec.getMode(heightMeasureSpec) == MeasureSpec.EXACTLY) {
            MeasureSpec.getSize(heightMeasureSpec)
        } else {
            resolveSize(targetH, heightMeasureSpec)
        }
        setMeasuredDimension(w, h)
    }

    override fun onDraw(canvas: Canvas) {
        if (videoStreamActive) {
            val dims = activeSourceDims() ?: return
            updateRegionFor(dims.first, dims.second)
            val ix = lastInspectNormX
            val iy = lastInspectNormY
            if (inspectMode && ix != null && iy != null) {
                val cropW = (dims.first / zoomFactor).coerceIn(1f, dims.first.toFloat())
                val cropH = (dims.second / zoomFactor).coerceIn(1f, dims.second.toFloat())
                val cx = (panX * dims.first).coerceIn(cropW / 2f, dims.first - cropW / 2f)
                val cy = (panY * dims.second).coerceIn(cropH / 2f, dims.second - cropH / 2f)
                val sLeft = cx - cropW / 2f
                val sTop = cy - cropH / 2f
                val drawX = region.left + ((ix * dims.first - sLeft) / cropW) * region.width()
                val drawY = region.top + ((iy * dims.second - sTop) / cropH) * region.height()
                if (region.contains(drawX, drawY)) {
                    reticlePaint.style = Paint.Style.STROKE
                    reticlePaint.strokeWidth = activity.px(2).toFloat()
                    reticlePaint.color = Color.WHITE
                    canvas.drawCircle(drawX, drawY, activity.px(12).toFloat(), reticlePaint)
                    reticlePaint.color = activity.accentBright
                    canvas.drawCircle(drawX, drawY, activity.px(6).toFloat(), reticlePaint)
                }
            }
            return
        }

        val image = frame
        if (image == null) {
            paint.color = 0xFF94A3B8.toInt()
            paint.textAlign = Paint.Align.CENTER
            paint.textSize = activity.px(14).toFloat()
            paint.typeface = activity.monoTypeface
            canvas.drawText(placeholderText, width / 2f, height / 2f + paint.textSize / 3f, paint)
            return
        }
        updateRegionFor(image.width, image.height)

        val cropW = (image.width / zoomFactor).roundToInt().coerceIn(1, image.width)
        val cropH = (image.height / zoomFactor).roundToInt().coerceIn(1, image.height)
        val minCx = cropW / 2f
        val maxCx = (image.width - cropW / 2f).coerceAtLeast(minCx)
        val minCy = cropH / 2f
        val maxCy = (image.height - cropH / 2f).coerceAtLeast(minCy)
        val cx = (panX * image.width).coerceIn(minCx, maxCx)
        val cy = (panY * image.height).coerceIn(minCy, maxCy)
        val sLeft = (cx - cropW / 2f).roundToInt().coerceIn(0, (image.width - cropW).coerceAtLeast(0))
        val sTop = (cy - cropH / 2f).roundToInt().coerceIn(0, (image.height - cropH).coerceAtLeast(0))
        srcRect.set(sLeft, sTop, sLeft + cropW, sTop + cropH)

        canvas.drawBitmap(image, srcRect, region, paint)

        val ix = lastInspectNormX
        val iy = lastInspectNormY
        if (inspectMode && ix != null && iy != null) {
            val drawX = region.left + ((ix * image.width - srcRect.left) / srcRect.width().coerceAtLeast(1)) * region.width()
            val drawY = region.top + ((iy * image.height - srcRect.top) / srcRect.height().coerceAtLeast(1)) * region.height()
            if (region.contains(drawX, drawY)) {
                reticlePaint.style = Paint.Style.STROKE
                reticlePaint.strokeWidth = activity.px(2).toFloat()
                reticlePaint.color = Color.WHITE
                canvas.drawCircle(drawX, drawY, activity.px(12).toFloat(), reticlePaint)
                reticlePaint.color = activity.accentBright
                canvas.drawCircle(drawX, drawY, activity.px(6).toFloat(), reticlePaint)
            }
        }
    }

    private fun normalizedInImage(x: Float, y: Float, contained: Boolean): Pair<Float, Float>? {
        val dims = activeSourceDims() ?: return null
        if (region.isEmpty) updateRegionFor(dims.first, dims.second)
        if (region.isEmpty || (contained && !region.contains(x, y))) return null
        val uView = ((x - region.left) / region.width()).coerceIn(0f, 1f)
        val vView = ((y - region.top) / region.height()).coerceIn(0f, 1f)
        val activeSrcW = (dims.first / zoomFactor).coerceIn(1f, dims.first.toFloat())
        val activeSrcH = (dims.second / zoomFactor).coerceIn(1f, dims.second.toFloat())
        val cx = (panX * dims.first).coerceIn(activeSrcW / 2f, dims.first - activeSrcW / 2f)
        val cy = (panY * dims.second).coerceIn(activeSrcH / 2f, dims.second - activeSrcH / 2f)
        val imgX = (cx - activeSrcW / 2f + uView * activeSrcW).coerceIn(0f, (dims.first - 1).coerceAtLeast(0).toFloat())
        val imgY = (cy - activeSrcH / 2f + vView * activeSrcH).coerceIn(0f, (dims.second - 1).coerceAtLeast(0).toFloat())
        return (imgX / dims.first.coerceAtLeast(1)) to (imgY / dims.second.coerceAtLeast(1))
    }

    private fun coordinates(x: Float, y: Float, contained: Boolean): Pair<Int, Int>? {
        val dims = activeSourceDims() ?: return null
        val norm = normalizedInImage(x, y, contained) ?: return null
        val targetW = if (nativeWidth > 0) nativeWidth else dims.first
        val targetH = if (nativeHeight > 0) nativeHeight else dims.second
        return (norm.first * targetW).toInt().coerceIn(0, targetW - 1) to
            (norm.second * targetH).toInt().coerceIn(0, targetH - 1)
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val sampleSource = if (videoStreamActive) externalBitmapProvider?.invoke() else frame
        if (inspectMode && sampleSource != null) {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                    parent.requestDisallowInterceptTouchEvent(true)
                    val norm = normalizedInImage(event.x, event.y, contained = true) ?: return true
                    lastInspectNormX = norm.first
                    lastInspectNormY = norm.second
                    val rawSample = if (videoStreamActive) {
                        val vx = (event.x / width.coerceAtLeast(1).toFloat()).coerceIn(0f, 1f)
                        val vy = (event.y / height.coerceAtLeast(1).toFloat()).coerceIn(0f, 1f)
                        sampleBitmapPixelHexAndCoords(sampleSource, vx, vy)
                    } else {
                        sampleBitmapPixelHexAndCoords(sampleSource, norm.first, norm.second)
                    }
                    val targetW = if (nativeWidth > 0) nativeWidth else sampleSource.width
                    val targetH = if (nativeHeight > 0) nativeHeight else sampleSource.height
                    val sample = rawSample.copy(
                        x = (norm.first * targetW).toInt().coerceIn(0, targetW - 1),
                        y = (norm.second * targetH).toInt().coerceIn(0, targetH - 1)
                    )
                    if (videoStreamActive) sampleSource.recycle()
                    onPixelSampled?.invoke(sample)
                    invalidate()
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (videoStreamActive) sampleSource.recycle()
                    parent.requestDisallowInterceptTouchEvent(false)
                    performClick()
                }
                else -> if (videoStreamActive) sampleSource.recycle()
            }
            return true
        }

        if (touchLocked) return false

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                start = coordinates(event.x, event.y, contained = true)
                if (start == null) return false
                startTime = event.eventTime
                lastTouchX = event.x
                lastTouchY = event.y
                pointerDownX = event.x
                pointerDownY = event.y
                parent.requestDisallowInterceptTouchEvent(true)
            }
            MotionEvent.ACTION_MOVE -> {
                if (zoomFactor > 1.05f && !region.isEmpty) {
                    val dx = (event.x - lastTouchX) / region.width()
                    val dy = (event.y - lastTouchY) / region.height()
                    panX = (panX - dx / zoomFactor).coerceIn(0f, 1f)
                    panY = (panY - dy / zoomFactor).coerceIn(0f, 1f)
                    lastTouchX = event.x
                    lastTouchY = event.y
                    onTransformChanged?.invoke()
                    invalidate()
                }
            }
            MotionEvent.ACTION_UP -> {
                parent.requestDisallowInterceptTouchEvent(false)
                val movedPx = kotlin.math.hypot((event.x - pointerDownX).toDouble(), (event.y - pointerDownY).toDouble())
                val a = start ?: return false
                val b = coordinates(event.x, event.y, contained = false) ?: return false
                if (zoomFactor <= 1.05f || movedPx < activity.px(12)) {
                    send(a, b, event.eventTime - startTime)
                }
                start = null
                performClick()
            }
            MotionEvent.ACTION_CANCEL -> {
                parent.requestDisallowInterceptTouchEvent(false)
                start = null
            }
        }
        return true
    }
}

internal fun BridgeActivity.saveScreenshot() {
    tvTask({
        val file = File.createTempFile("screen", ".png", cacheDir)
        try {
            file.writeBytes(screenshot())
            file
        } catch (error: Exception) {
            file.delete()
            throw error
        }
    }) { file -> saveDocument(file, "A4 TV Bridge ${System.currentTimeMillis()}.png", "image/png") }
}

internal fun BridgeActivity.saveRecording() {
    handleScreenRecordTap()
}

internal fun formatBytes(bytes: Long?): String {
    val amount = bytes ?: return "—"
    return when {
        amount >= (1L shl 30) -> String.format(java.util.Locale.getDefault(), "%.1f GB", amount / 1073741824.0)
        amount >= (1L shl 20) -> String.format(java.util.Locale.getDefault(), "%.1f MB", amount / 1048576.0)
        amount >= (1L shl 10) -> "${(amount / 1024.0).roundToInt()} KB"
        else -> "$amount B"
    }
}

/**
 * Custom [android.widget.EditText] that intercepts Backspace keystrokes from Android soft keyboards
 * (Gboard, Samsung Keyboard, SwiftKey) and hardware keyboards even when the local text field is
 * already empty, allowing live remote deletion of pre-existing text on the connected PC / TV / Phone.
 */
private class RemoteSyncEditText(
    context: android.content.Context,
    private val onEmptyBackspace: () -> Unit
) : android.widget.EditText(context) {
    override fun onCreateInputConnection(
        outAttrs: android.view.inputmethod.EditorInfo
    ): android.view.inputmethod.InputConnection? {
        val base = super.onCreateInputConnection(outAttrs) ?: return null
        return object : android.view.inputmethod.InputConnectionWrapper(base, true) {
            override fun deleteSurroundingText(beforeLength: Int, afterLength: Int): Boolean {
                if (text.isNullOrEmpty() && beforeLength > 0) {
                    onEmptyBackspace()
                    return true
                }
                return super.deleteSurroundingText(beforeLength, afterLength)
            }

            override fun sendKeyEvent(event: android.view.KeyEvent): Boolean {
                if (text.isNullOrEmpty() &&
                    event.action == android.view.KeyEvent.ACTION_DOWN &&
                    event.keyCode == android.view.KeyEvent.KEYCODE_DEL
                ) {
                    onEmptyBackspace()
                    return true
                }
                return super.sendKeyEvent(event)
            }
        }
    }

    override fun onKeyDown(keyCode: Int, event: android.view.KeyEvent): Boolean {
        if (text.isNullOrEmpty() && keyCode == android.view.KeyEvent.KEYCODE_DEL) {
            onEmptyBackspace()
            return true
        }
        return super.onKeyDown(keyCode, event)
    }
}

