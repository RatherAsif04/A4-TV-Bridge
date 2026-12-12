package dev.a4tvbridge.independent

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import java.util.Locale
import kotlin.math.roundToInt

internal enum class MirrorResolutionLimit(val key: String, val label: String, val maxHeightPx: Int) {
    NATIVE("native", "Native", 0),
    P1080("1080p", "1080p", 1080),
    P800("800p", "800p", 800),
    P720("720p", "720p", 720),
    P540("540p", "540p", 540);

    companion object {
        fun fromKey(raw: String?): MirrorResolutionLimit =
            entries.firstOrNull { it.key.equals(raw, ignoreCase = true) } ?: P800
    }
}

internal enum class MirrorVideoCodec(val key: String, val label: String, val subtitle: String) {
    H264("h264", "h264", "Hardware ADB screenrecord · Recommended"),
    H265("h265", "h265 (H.264 fallback)", "Android TV screenrecord only outputs H.264 over ADB");

    companion object {
        fun fromKey(raw: String?): MirrorVideoCodec =
            entries.firstOrNull { it.key.equals(raw, ignoreCase = true) } ?: H264
    }
}

internal data class MirrorSettings(
    val swapButtonPositions: Boolean = false,
    val buttonSizeScale: Float = 1.00f,
    val buttonBgOpacity: Float = 0.75f,
    val startVideoOnOpen: Boolean = true,
    val keepRemoteScreenOn: Boolean = false,
    val syncClipboard: Boolean = false,
    val syncRemoteRotation: Boolean = false,
    val resolutionLimit: MirrorResolutionLimit = MirrorResolutionLimit.P800,
    val videoCodec: MirrorVideoCodec = MirrorVideoCodec.H264,
    val framerateLimitFps: Int = 30,
    val videoBitrateMbps: Int = 2
) {
    fun sanitized(): MirrorSettings = copy(
        buttonSizeScale = (buttonSizeScale.coerceIn(MIN_BUTTON_SCALE, MAX_BUTTON_SCALE) * 20f).roundToInt() / 20f,
        buttonBgOpacity = (buttonBgOpacity.coerceIn(MIN_BG_OPACITY, MAX_BG_OPACITY) * 20f).roundToInt() / 20f,
        framerateLimitFps = framerateLimitFps.coerceIn(MIN_FPS, MAX_FPS),
        videoBitrateMbps = videoBitrateMbps.coerceIn(MIN_BITRATE_MBPS, MAX_BITRATE_MBPS)
    )

    companion object {
        const val MIN_BUTTON_SCALE = 0.70f
        const val MAX_BUTTON_SCALE = 1.30f
        const val BUTTON_SCALE_STEPS = 12 // 0.70 -> 1.30 in 0.05 steps

        const val MIN_BG_OPACITY = 0.25f
        const val MAX_BG_OPACITY = 1.00f
        const val BG_OPACITY_STEPS = 15 // 0.25 -> 1.00 in 0.05 steps

        const val MIN_FPS = 5
        const val MAX_FPS = 60

        const val MIN_BITRATE_MBPS = 1
        const val MAX_BITRATE_MBPS = 16
    }
}

internal data class DecodedMirrorFrame(
    val bitmap: Bitmap,
    val nativeWidth: Int,
    val nativeHeight: Int
)

internal fun computeMirrorFrameIntervalMs(fps: Int): Long {
    val clamped = fps.coerceIn(MirrorSettings.MIN_FPS, MirrorSettings.MAX_FPS)
    return (1000L / clamped).coerceAtLeast(16L)
}

internal fun formatMirrorScale(scale: Float): String =
    String.format(Locale.US, "%.2fx", scale.coerceIn(MirrorSettings.MIN_BUTTON_SCALE, MirrorSettings.MAX_BUTTON_SCALE))

internal fun formatMirrorOpacity(opacity: Float): String =
    String.format(Locale.US, "%.2f", opacity.coerceIn(MirrorSettings.MIN_BG_OPACITY, MirrorSettings.MAX_BG_OPACITY))

internal fun decodeMirrorFrame(bytes: ByteArray, limit: MirrorResolutionLimit): DecodedMirrorFrame? {
    if (bytes.isEmpty()) return null
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    val nativeW = bounds.outWidth
    val nativeH = bounds.outHeight

    var sampleSize = 1
    if (limit.maxHeightPx > 0 && nativeH > limit.maxHeightPx) {
        while ((nativeH / (sampleSize * 2)) >= limit.maxHeightPx) {
            sampleSize *= 2
        }
    }

    val decodeOpts = BitmapFactory.Options().apply {
        inPreferredConfig = Bitmap.Config.RGB_565
        inSampleSize = sampleSize
    }
    val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, decodeOpts) ?: return null
    val resolvedNativeW = if (nativeW > 0) nativeW else decoded.width
    val resolvedNativeH = if (nativeH > 0) nativeH else decoded.height

    val finalBitmap = if (limit.maxHeightPx > 0 && decoded.height > limit.maxHeightPx && decoded.height > 0) {
        val ratio = limit.maxHeightPx.toFloat() / decoded.height.toFloat()
        val targetW = (decoded.width * ratio).roundToInt().coerceAtLeast(1)
        val targetH = limit.maxHeightPx.coerceAtLeast(1)
        val scaled = Bitmap.createScaledBitmap(decoded, targetW, targetH, true)
        if (scaled !== decoded) decoded.recycle()
        scaled
    } else {
        decoded
    }

    return DecodedMirrorFrame(
        bitmap = finalBitmap,
        nativeWidth = resolvedNativeW,
        nativeHeight = resolvedNativeH
    )
}

internal object MirrorSettingsStore {
    private const val PREFS = "bridge"
    private const val KEY_SWAP_BUTTONS = "mirror_swap_buttons"
    private const val KEY_BUTTON_SIZE = "mirror_button_size_scale"
    private const val KEY_BUTTON_OPACITY = "mirror_button_bg_opacity"
    private const val KEY_START_VIDEO = "mirror_start_video_on_open"
    private const val KEY_KEEP_REMOTE_ON = "mirror_keep_remote_screen_on"
    private const val KEY_SYNC_CLIPBOARD = "mirror_sync_clipboard"
    private const val KEY_SYNC_ROTATION = "mirror_sync_remote_rotation"
    private const val KEY_RES_LIMIT = "mirror_resolution_limit"
    private const val KEY_VIDEO_CODEC = "mirror_video_codec"
    private const val KEY_FPS_LIMIT = "mirror_framerate_limit_fps"
    private const val KEY_BITRATE_MBPS = "mirror_video_bitrate_mbps"

    fun load(context: Context): MirrorSettings {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val defaults = MirrorSettings()
        return MirrorSettings(
            swapButtonPositions = prefs.getBoolean(KEY_SWAP_BUTTONS, defaults.swapButtonPositions),
            buttonSizeScale = prefs.getFloat(KEY_BUTTON_SIZE, defaults.buttonSizeScale),
            buttonBgOpacity = prefs.getFloat(KEY_BUTTON_OPACITY, defaults.buttonBgOpacity),
            startVideoOnOpen = prefs.getBoolean(KEY_START_VIDEO, defaults.startVideoOnOpen),
            keepRemoteScreenOn = prefs.getBoolean(KEY_KEEP_REMOTE_ON, defaults.keepRemoteScreenOn),
            syncClipboard = prefs.getBoolean(KEY_SYNC_CLIPBOARD, defaults.syncClipboard),
            syncRemoteRotation = prefs.getBoolean(KEY_SYNC_ROTATION, defaults.syncRemoteRotation),
            resolutionLimit = MirrorResolutionLimit.fromKey(prefs.getString(KEY_RES_LIMIT, defaults.resolutionLimit.key)),
            videoCodec = MirrorVideoCodec.fromKey(prefs.getString(KEY_VIDEO_CODEC, defaults.videoCodec.key)),
            framerateLimitFps = prefs.getInt(KEY_FPS_LIMIT, defaults.framerateLimitFps),
            videoBitrateMbps = prefs.getInt(KEY_BITRATE_MBPS, defaults.videoBitrateMbps)
        ).sanitized()
    }

    fun save(context: Context, settings: MirrorSettings): MirrorSettings {
        val clean = settings.sanitized()
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putBoolean(KEY_SWAP_BUTTONS, clean.swapButtonPositions)
            .putFloat(KEY_BUTTON_SIZE, clean.buttonSizeScale)
            .putFloat(KEY_BUTTON_OPACITY, clean.buttonBgOpacity)
            .putBoolean(KEY_START_VIDEO, clean.startVideoOnOpen)
            .putBoolean(KEY_KEEP_REMOTE_ON, clean.keepRemoteScreenOn)
            .putBoolean(KEY_SYNC_CLIPBOARD, clean.syncClipboard)
            .putBoolean(KEY_SYNC_ROTATION, clean.syncRemoteRotation)
            .putString(KEY_RES_LIMIT, clean.resolutionLimit.key)
            .putString(KEY_VIDEO_CODEC, clean.videoCodec.key)
            .putInt(KEY_FPS_LIMIT, clean.framerateLimitFps)
            .putInt(KEY_BITRATE_MBPS, clean.videoBitrateMbps)
            .apply()
        return clean
    }

    fun reset(context: Context): MirrorSettings = save(context, MirrorSettings())
}

internal fun BridgeActivity.showMirrorSettingsSheet(
    onSaved: (MirrorSettings) -> Unit
) {
    var draft = MirrorSettingsStore.load(this)

    showSheet("Mirroring Settings", icon = Mark.SETTINGS) { popup, frame ->
        val body = column()

        fun sectionTitle(label: String): TextView = text(label, 12, accent, bold = true).apply {
            letterSpacing = 0.08f
            setPadding(px(2), px(6), px(2), px(8))
        }

        fun buildSwitchRow(
            title: String,
            subtitle: String,
            getVal: () -> Boolean,
            setVal: (Boolean) -> Unit
        ): Pair<LinearLayout, () -> Unit> {
            val pillText = text("", 11, Color.WHITE, bold = true)
            val rowView = row().apply {
                minimumHeight = px(56)
                setPadding(px(12), px(10), px(12), px(10))
                isClickable = true
                isFocusable = true
                contentDescription = title
                val textCol = column().apply {
                    addView(text(title, 14, ink, bold = true))
                    addView(text(subtitle, 12, muted).apply { setPadding(0, px(2), 0, 0) })
                }
                addView(textCol, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f).apply { marginEnd = px(10) })
                addView(pillText)
            }
            fun sync() {
                val on = getVal()
                rowView.background = interactiveBackground(
                    card(if (on) tint else surfaceElevated, 14, outlined = !on).apply {
                        if (on) setStroke(px(1), accent)
                    },
                    radius = 14
                )
                pillText.text = if (on) "ON" else "OFF"
                pillText.setTextColor(if (on) onAccent else muted)
                pillText.background = if (on) rounded(accentStrong, 10) else card(field, 10, outlined = true)
                pillText.setPadding(px(11), px(5), px(11), px(5))
            }
            rowView.setOnClickListener {
                setVal(!getVal())
                sync()
            }
            sync()
            return rowView to ::sync
        }

        fun buildSliderBlock(
            title: String,
            maxProgress: Int,
            getProgress: () -> Int,
            formatValue: (Int) -> String,
            onProgressChanged: (Int) -> Unit
        ): Pair<LinearLayout, () -> Unit> {
            val valueTv = text("", 13, accent, bold = true).apply {
                typeface = monoTypeface
            }
            val seekBar = SeekBar(this).apply {
                max = maxProgress
                progressTintList = ColorStateList.valueOf(accentStrong)
                thumbTintList = ColorStateList.valueOf(accentStrong)
                contentDescription = title
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(bar: SeekBar?, value: Int, fromUser: Boolean) {
                        valueTv.text = formatValue(value)
                        if (fromUser) onProgressChanged(value)
                    }
                    override fun onStartTrackingTouch(bar: SeekBar?) {}
                    override fun onStopTrackingTouch(bar: SeekBar?) {}
                })
            }
            val block = outlinedCard(surfaceElevated, radius = 14, stroke = 1).apply {
                setPadding(px(12), px(10), px(12), px(8))
                val headerRow = row().apply {
                    gravity = Gravity.CENTER_VERTICAL
                    addView(text(title, 14, ink, bold = true), LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f))
                    addView(valueTv)
                }
                addView(headerRow, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
                    bottomMargin = px(4)
                })
                addView(seekBar, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP))
            }
            fun sync() {
                val p = getProgress().coerceIn(0, maxProgress)
                seekBar.progress = p
                valueTv.text = formatValue(p)
            }
            sync()
            return block to ::sync
        }

        fun buildPickerRow(
            title: String,
            getValueLabel: () -> String,
            onOpenPicker: () -> Unit
        ): Pair<LinearLayout, () -> Unit> {
            val valTv = text("", 12, muted).apply { setPadding(0, px(2), 0, 0) }
            val container = row().apply {
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = px(56)
                background = interactiveBackground(card(surfaceElevated, 14, outlined = true), radius = 14)
                setPadding(px(14), px(10), px(12), px(10))
                isClickable = true
                isFocusable = true
                contentDescription = title
                val col = column().apply {
                    addView(text(title, 14, ink, bold = true))
                    addView(valTv)
                }
                addView(col, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f).apply { marginEnd = px(8) })
                addView(Glyph(this@showMirrorSettingsSheet, Mark.RIGHT, muted, 18), LinearLayout.LayoutParams(px(22), px(22)))
                setOnClickListener { onOpenPicker() }
            }
            fun sync() {
                valTv.text = getValueLabel()
            }
            sync()
            return container to ::sync
        }

        val syncers = mutableListOf<() -> Unit>()
        fun addSync(item: Pair<LinearLayout, () -> Unit>, bottomDp: Int = 8) {
            body.addView(item.first, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
                bottomMargin = px(bottomDp)
            })
            syncers += item.second
        }

        // ── SECTION 1: CONTROL BUTTONS ──
        body.addView(sectionTitle("CONTROL BUTTONS"))
        addSync(
            buildSwitchRow(
                title = "Swap button positions",
                subtitle = "Swaps the navigation (D-pad) and action buttons between the left/top and right/bottom side of the screen.",
                getVal = { draft.swapButtonPositions },
                setVal = { draft = draft.copy(swapButtonPositions = it) }
            )
        )
        addSync(
            buildSliderBlock(
                title = "Button size",
                maxProgress = MirrorSettings.BUTTON_SCALE_STEPS,
                getProgress = {
                    ((draft.buttonSizeScale - MirrorSettings.MIN_BUTTON_SCALE) / 0.05f).roundToInt()
                },
                formatValue = { p -> formatMirrorScale(MirrorSettings.MIN_BUTTON_SCALE + p * 0.05f) },
                onProgressChanged = { p ->
                    draft = draft.copy(buttonSizeScale = MirrorSettings.MIN_BUTTON_SCALE + p * 0.05f)
                }
            )
        )
        addSync(
            buildSliderBlock(
                title = "Button background opacity",
                maxProgress = MirrorSettings.BG_OPACITY_STEPS,
                getProgress = {
                    ((draft.buttonBgOpacity - MirrorSettings.MIN_BG_OPACITY) / 0.05f).roundToInt()
                },
                formatValue = { p -> formatMirrorOpacity(MirrorSettings.MIN_BG_OPACITY + p * 0.05f) },
                onProgressChanged = { p ->
                    draft = draft.copy(buttonBgOpacity = MirrorSettings.MIN_BG_OPACITY + p * 0.05f)
                }
            ),
            bottomDp = 12
        )

        // ── SECTION 2: VIDEO SETTINGS ──
        body.addView(sectionTitle("VIDEO SETTINGS"))
        addSync(
            buildSwitchRow(
                title = "Start video on open",
                subtitle = "Automatically start the video stream when opening the screen mirror.",
                getVal = { draft.startVideoOnOpen },
                setVal = { draft = draft.copy(startVideoOnOpen = it) }
            )
        )
        addSync(
            buildSwitchRow(
                title = "Keep remote screen on",
                subtitle = "Prevents the remote device from going to sleep while streaming",
                getVal = { draft.keepRemoteScreenOn },
                setVal = { draft = draft.copy(keepRemoteScreenOn = it) }
            )
        )
        addSync(
            buildSwitchRow(
                title = "Synchronize Clipboard",
                subtitle = "Automatically synchronize the clipboard between both devices while streaming",
                getVal = { draft.syncClipboard },
                setVal = { draft = draft.copy(syncClipboard = it) }
            )
        )
        addSync(
            buildSwitchRow(
                title = "Synchronize Remote Rotation",
                subtitle = "Change the function of the rotation button to rotate the remote screen and synchronize that rotation with the local device.",
                getVal = { draft.syncRemoteRotation },
                setVal = { draft = draft.copy(syncRemoteRotation = it) }
            )
        )

        lateinit var syncResRow: () -> Unit
        val resPair = buildPickerRow(
            title = "Resolution Limit",
            getValueLabel = { draft.resolutionLimit.label }
        ) {
            showSheet("Resolution Limit", icon = Mark.DISPLAY) { pickDialog, pickFrame ->
                val list = column()
                for (opt in MirrorResolutionLimit.entries) {
                    val selected = opt == draft.resolutionLimit
                    val item = row().apply {
                        gravity = Gravity.CENTER_VERTICAL
                        minimumHeight = px(52)
                        background = interactiveBackground(
                            card(if (selected) tint else surfaceElevated, 14, outlined = !selected).apply {
                                if (selected) setStroke(px(1), accent)
                            },
                            radius = 14
                        )
                        setPadding(px(14), px(10), px(14), px(10))
                        isClickable = true
                        isFocusable = true
                        val desc = if (opt == MirrorResolutionLimit.NATIVE) "Full TV frame resolution" else "Downscale preview up to ${opt.label}"
                        val c = column().apply {
                            addView(text(opt.label, 14, if (selected) accent else ink, bold = true))
                            addView(text(desc, 11, muted))
                        }
                        addView(c, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f))
                        if (selected) {
                            addView(Glyph(this@showMirrorSettingsSheet, Mark.CHECK, accent, 18), LinearLayout.LayoutParams(px(20), px(20)))
                        }
                        setOnClickListener {
                            draft = draft.copy(resolutionLimit = opt)
                            syncResRow()
                            pickDialog.dismiss()
                        }
                    }
                    list.addView(item, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
                        bottomMargin = px(8)
                    })
                }
                attachSheetBody(pickFrame, list)
            }
        }
        syncResRow = resPair.second
        addSync(resPair)

        lateinit var syncCodecRow: () -> Unit
        val codecPair = buildPickerRow(
            title = "Video Codec",
            getValueLabel = { if (draft.videoCodec == MirrorVideoCodec.H265) "h264" else draft.videoCodec.label }
        ) {
            showSheet("Video Codec", icon = Mark.VIDEO) { pickDialog, pickFrame ->
                val list = column()
                for (opt in MirrorVideoCodec.entries) {
                    val isH265 = opt == MirrorVideoCodec.H265
                    val selected = !isH265 && (opt == draft.videoCodec || draft.videoCodec == MirrorVideoCodec.H265)
                    val item = row().apply {
                        gravity = Gravity.CENTER_VERTICAL
                        minimumHeight = px(56)
                        background = interactiveBackground(
                            card(if (selected) tint else surfaceElevated, 14, outlined = !selected).apply {
                                if (selected) setStroke(px(1), accent)
                            },
                            radius = 14
                        )
                        setPadding(px(14), px(10), px(14), px(10))
                        isClickable = true
                        isFocusable = true
                        alpha = if (isH265) 0.72f else 1f
                        val c = column().apply {
                            val titleLine = row().apply {
                                gravity = Gravity.CENTER_VERTICAL
                                addView(text(opt.label, 14, if (selected) accent else ink, bold = true))
                                if (isH265) {
                                    addView(
                                        compatPill("ADB H.264 Only", CompatTone.UNSUPPORTED),
                                        LinearLayout.LayoutParams(BridgeActivity.WRAP, BridgeActivity.WRAP).apply { marginStart = px(8) }
                                    )
                                }
                            }
                            addView(titleLine)
                            addView(text(opt.subtitle, 11, muted).apply { setPadding(0, px(2), 0, 0) })
                        }
                        addView(c, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f))
                        if (selected) {
                            addView(Glyph(this@showMirrorSettingsSheet, Mark.CHECK, accent, 18), LinearLayout.LayoutParams(px(20), px(20)))
                        }
                        setOnClickListener {
                            if (isH265) {
                                report("Android TV's built-in screenrecord only encodes H.264 over ADB. Keeping H.264.", NoticeTone.INFO)
                                draft = draft.copy(videoCodec = MirrorVideoCodec.H264)
                            } else {
                                draft = draft.copy(videoCodec = opt)
                            }
                            syncCodecRow()
                            pickDialog.dismiss()
                        }
                    }
                    list.addView(item, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
                        bottomMargin = px(8)
                    })
                }
                attachSheetBody(pickFrame, list)
            }
        }
        syncCodecRow = codecPair.second
        addSync(codecPair)

        addSync(
            buildSliderBlock(
                title = "Framerate Limit",
                maxProgress = MirrorSettings.MAX_FPS - MirrorSettings.MIN_FPS,
                getProgress = { draft.framerateLimitFps - MirrorSettings.MIN_FPS },
                formatValue = { p -> "${MirrorSettings.MIN_FPS + p} fps" },
                onProgressChanged = { p ->
                    draft = draft.copy(framerateLimitFps = MirrorSettings.MIN_FPS + p)
                }
            )
        )
        addSync(
            buildSliderBlock(
                title = "Video Bitrate",
                maxProgress = MirrorSettings.MAX_BITRATE_MBPS - MirrorSettings.MIN_BITRATE_MBPS,
                getProgress = { draft.videoBitrateMbps - MirrorSettings.MIN_BITRATE_MBPS },
                formatValue = { p -> "${MirrorSettings.MIN_BITRATE_MBPS + p} Mbps" },
                onProgressChanged = { p ->
                    draft = draft.copy(videoBitrateMbps = MirrorSettings.MIN_BITRATE_MBPS + p)
                }
            ),
            bottomDp = 6
        )

        attachSheetBody(frame, body)

        // Sticky Footer Bar: Reset to defaults | Cancel | Save
        val divider = View(this).apply { setBackgroundColor(edge) }
        frame.addView(divider, LinearLayout.LayoutParams(BridgeActivity.MATCH, px(1)).apply {
            topMargin = px(8)
            bottomMargin = px(10)
        })

        val footer = row().apply { gravity = Gravity.CENTER_VERTICAL }
        val resetBtn = FrameLayout(this).apply {
            background = interactiveBackground(card(surfaceElevated, 12, outlined = true), radius = 12)
            isClickable = true
            isFocusable = true
            contentDescription = "Reset Mirroring Settings to defaults"
            addView(Glyph(this@showMirrorSettingsSheet, Mark.RESTORE, ink, 20), FrameLayout.LayoutParams(px(22), px(22), Gravity.CENTER))
            setOnClickListener {
                draft = MirrorSettings()
                syncers.forEach { it() }
                report("Mirroring Settings reset to defaults. Tap Save to apply.", NoticeTone.INFO)
            }
        }
        val cancelBtn = textButton("Cancel") {
            popup.dismiss()
        }.apply {
            minHeight = px(48)
            minimumHeight = px(48)
            setPadding(px(14), 0, px(14), 0)
        }
        val saveBtn = button("Save", emphasis = true) {
            val saved = MirrorSettingsStore.save(this, draft)
            popup.dismiss()
            onSaved(saved)
        }.apply {
            minHeight = px(48)
            minimumHeight = px(48)
            setPadding(px(20), 0, px(20), 0)
        }
        footer.addView(resetBtn, LinearLayout.LayoutParams(px(48), px(48)))
        footer.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
        footer.addView(cancelBtn, LinearLayout.LayoutParams(BridgeActivity.WRAP, px(48)).apply { marginEnd = px(8) })
        footer.addView(saveBtn, LinearLayout.LayoutParams(BridgeActivity.WRAP, px(48)))
        frame.addView(footer, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP))
    }
}

internal fun BridgeActivity.showMirrorKeyboardDialog() {
    showSheet("Quick TV Keyboard", icon = Mark.KEYBOARD) { popup, frame ->
        val body = column()
        body.addView(text("Type text below to send directly to the focused field on your TV.", 12, muted).apply {
            setPadding(0, 0, 0, px(10))
        })
        val input = EditText(this).apply {
            hint = "Enter text for TV…"
            setTextColor(ink)
            setHintTextColor(dim)
            textSize = 15f
            background = card(surfaceElevated, 14, outlined = true)
            setPadding(px(14), px(12), px(14), px(12))
            minHeight = px(52)
            isSingleLine = true
            contentDescription = "Quick TV text input"
        }
        body.addView(input, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
            bottomMargin = px(12)
        })
        val actions = row()
        val sendEnterBtn = button("Send + Enter") {
            val txt = input.text?.toString().orEmpty()
            if (txt.isNotEmpty()) {
                sendInput {
                    sendText(txt)
                    key(66)
                }
                input.setText("")
            }
            popup.dismiss()
        }.apply {
            minHeight = px(48)
            minimumHeight = px(48)
        }
        val sendBtn = button("Send Text", emphasis = true) {
            val txt = input.text?.toString().orEmpty()
            if (txt.isNotEmpty()) {
                sendInput { sendText(txt) }
                input.setText("")
            }
            popup.dismiss()
        }.apply {
            minHeight = px(48)
            minimumHeight = px(48)
        }
        actions.addView(sendEnterBtn, LinearLayout.LayoutParams(0, px(48), 1f).apply { marginEnd = px(8) })
        actions.addView(sendBtn, LinearLayout.LayoutParams(0, px(48), 1f))
        body.addView(actions)
        attachSheetBody(frame, body)
    }
}
