package dev.a4tvbridge.independent

import android.content.Context
import android.graphics.Color
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout

internal data class BluetoothAudioState(
    val bluetoothOn: Boolean = true,
    val closedCaptionsOn: Boolean = false,
    val audioOutput: String = "TV Speakers",
    val devices: List<BluetoothDeviceInfo> = emptyList(),
    val volumeCurrent: Int = 0,
    val volumeMax: Int = 15,
    val volumePercent: Int = 0,
    val isMuted: Boolean = false
)

internal fun parseBluetoothAudioState(
    raw: String,
    devices: ConnectedDevicesSnapshot,
    media: TvNowPlayingState
): BluetoothAudioState {
    var section = ""
    var btRaw: String? = null
    var ccRaw: String? = null
    for (line in raw.lineSequence()) {
        val trimmed = line.trim()
        if (trimmed == "__bt_on" || trimmed == "__cc") {
            section = trimmed
            continue
        }
        if (trimmed.isEmpty() || trimmed == "null") continue
        when (section) {
            "__bt_on" -> if (btRaw == null) btRaw = trimmed
            "__cc" -> if (ccRaw == null) ccRaw = trimmed
        }
    }
    val btOn = when (btRaw?.lowercase()) {
        "0", "false", "off" -> false
        "1", "true", "on" -> true
        else -> devices.bluetooth.any { it.connected } || true
    }
    val ccOn = ccRaw == "1" || ccRaw.equals("true", ignoreCase = true)
    return BluetoothAudioState(
        bluetoothOn = btOn,
        closedCaptionsOn = ccOn,
        audioOutput = devices.audioOutput.ifBlank { "TV Speakers" },
        devices = devices.bluetooth,
        volumeCurrent = media.volumeCurrent,
        volumeMax = media.volumeMax,
        volumePercent = media.volumePercent,
        isMuted = media.isMuted
    )
}

internal fun Context.isLateNightAudioActive(serial: String): Boolean =
    getSharedPreferences("bridge", Context.MODE_PRIVATE).getBoolean("late-night-active-$serial", false)

internal fun Context.saveLateNightAudioBaseline(serial: String, active: Boolean, prevVolumePercent: Int, prevCaptionsOn: Boolean) {
    getSharedPreferences("bridge", Context.MODE_PRIVATE).edit()
        .putBoolean("late-night-active-$serial", active)
        .putInt("late-night-prev-vol-$serial", prevVolumePercent.coerceIn(0, 100))
        .putBoolean("late-night-prev-cc-$serial", prevCaptionsOn)
        .apply()
}

internal fun Context.loadLateNightAudioBaseline(serial: String): Pair<Int, Boolean> {
    val prefs = getSharedPreferences("bridge", Context.MODE_PRIVATE)
    return prefs.getInt("late-night-prev-vol-$serial", 40).coerceIn(0, 100) to
        prefs.getBoolean("late-night-prev-cc-$serial", false)
}

internal fun BridgeActivity.showBluetoothAudioSheet() {
    val tv = connection ?: return
    showSheet("Bluetooth & Audio", icon = Mark.HEADPHONES) { popup, frame ->
        val body = column()
        val statusHost = column()
        body.addView(statusHost, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP))
        attachSheetBody(frame, body)

        fun renderLoading() {
            statusHost.removeAllViews()
            statusHost.addView(text("Reading TV Bluetooth & audio state…", 13, muted).apply {
                background = card(surfaceElevated, 14, outlined = true)
                setPadding(px(14), px(12), px(14), px(12))
            }, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(10) })
        }

        fun refreshState() {
            if (!popup.isShowing) return
            renderLoading()
            tvTask({ readBluetoothAudioState() }) { state ->
                if (!popup.isShowing) return@tvTask
                statusHost.removeAllViews()

                val lateNightOn = isLateNightAudioActive(tv.serial)

                // 1. Active Audio Output & Volume Summary Banner
                val outputCard = row().apply {
                    background = card(tint, 16, outlined = false).apply {
                        setStroke(px(1), if (dark) accentBright else edge)
                    }
                    setPadding(px(14), px(12), px(12), px(12))
                }
                val audioMark = when {
                    state.audioOutput.contains("Bluetooth", true) || state.audioOutput.contains("Headphone", true) -> Mark.HEADPHONES
                    state.audioOutput.contains("HDMI", true) -> Mark.HDMI
                    else -> Mark.SPEAKER
                }
                val outIcon = FrameLayout(this).apply {
                    background = rounded(field, 11)
                    addView(Glyph(this@showBluetoothAudioSheet, audioMark, accent, 18),
                        FrameLayout.LayoutParams(px(20), px(20), Gravity.CENTER))
                }
                outputCard.addView(outIcon, LinearLayout.LayoutParams(px(36), px(36)).apply { marginEnd = px(10) })
                val outCopy = column().apply {
                    addView(text("ACTIVE OUTPUT", 10, accent, bold = true).apply { letterSpacing = 0.08f })
                    addView(text(state.audioOutput, 15, ink, bold = true).apply { setPadding(0, px(2), 0, 0) })
                }
                outputCard.addView(outCopy, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f).apply { marginEnd = px(8) })
                val volLabel = if (state.isMuted) "Muted" else "Vol ${state.volumePercent}%"
                val mutePill = text(volLabel, 11, if (state.isMuted) dangerInk else accent, bold = true).apply {
                    typeface = monoTypeface
                    gravity = Gravity.CENTER
                    minHeight = px(40)
                    minimumHeight = px(40)
                    background = interactiveBackground(
                        card(if (state.isMuted) dangerBg else field, 11, outlined = true),
                        radius = 11
                    )
                    setPadding(px(10), px(6), px(10), px(6))
                    isClickable = true
                    isFocusable = true
                    contentDescription = "Toggle TV mute"
                    setOnClickListener {
                        tvTask({ key(164) }) {
                            report("Toggled TV mute.", NoticeTone.SUCCESS)
                            refreshState()
                        }
                    }
                }
                outputCard.addView(mutePill)
                statusHost.addView(outputCard, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
                    bottomMargin = px(12)
                })

                // 2. Quick Audio Presets & Toggles
                fun toggleRow(
                    title: String,
                    subtitle: String,
                    enabled: Boolean,
                    pillOn: String = "On",
                    pillOff: String = "Off",
                    accentColor: Int = accentStrong,
                    onClick: () -> Unit
                ) {
                    val item = row().apply {
                        val bg = card(if (enabled) tint else surfaceElevated, 15, outlined = !enabled).apply {
                            if (enabled) setStroke(px(1), accent)
                        }
                        background = interactiveBackground(bg, radius = 15)
                        minimumHeight = px(60)
                        setPadding(px(13), px(10), px(12), px(10))
                        isClickable = true
                        isFocusable = true
                        contentDescription = title
                        setOnClickListener { onClick() }
                    }
                    val copy = column().apply {
                        addView(text(title, 14, ink, bold = true))
                        addView(text(subtitle, 11, muted).apply { setPadding(0, px(2), 0, 0) })
                    }
                    item.addView(copy, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f).apply { marginEnd = px(8) })
                    item.addView(text(if (enabled) pillOn else pillOff, 11, if (enabled) Color.WHITE else muted, bold = true).apply {
                        background = if (enabled) rounded(accentColor, 10) else card(field, 10, outlined = true)
                        setPadding(px(11), px(6), px(11), px(6))
                    })
                    statusHost.addView(item, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
                        bottomMargin = px(8)
                    })
                }

                val (savedPrevVol, _) = loadLateNightAudioBaseline(tv.serial)
                toggleRow(
                    title = "Late-Night Audio Preset",
                    subtitle = if (lateNightOn) "Active (15% vol + captions) · Tap to restore $savedPrevVol% vol"
                    else "Drops TV volume to 15% & turns Closed Captions ON",
                    enabled = lateNightOn,
                    pillOn = "Active",
                    pillOff = "Enable",
                    accentColor = purple
                ) {
                    if (!lateNightOn) {
                        val prevVol = state.volumePercent.coerceIn(5, 100)
                        val prevCc = state.closedCaptionsOn
                        tvTask({
                            setMediaVolumePercent(15)
                            runCatching { setClosedCaptionsEnabled(true) }
                        }) {
                            saveLateNightAudioBaseline(tv.serial, active = true, prevVolumePercent = prevVol, prevCaptionsOn = prevCc)
                            report("Late-Night Mode enabled (15% volume + captions).", NoticeTone.SUCCESS)
                            refreshState()
                        }
                    } else {
                        val (restoreVol, restoreCc) = loadLateNightAudioBaseline(tv.serial)
                        tvTask({
                            setMediaVolumePercent(restoreVol)
                            runCatching { setClosedCaptionsEnabled(restoreCc) }
                        }) {
                            saveLateNightAudioBaseline(tv.serial, active = false, prevVolumePercent = restoreVol, prevCaptionsOn = restoreCc)
                            report("Restored TV volume to $restoreVol%.", NoticeTone.SUCCESS)
                            refreshState()
                        }
                    }
                }

                toggleRow(
                    title = "Closed Captions (System)",
                    subtitle = "Toggle Android TV accessibility subtitles",
                    enabled = state.closedCaptionsOn
                ) {
                    val next = !state.closedCaptionsOn
                    tvTask({ setClosedCaptionsEnabled(next) }) {
                        report(if (next) "Closed Captions turned on." else "Closed Captions turned off.", NoticeTone.SUCCESS)
                        refreshState()
                    }
                }

                toggleRow(
                    title = "TV Bluetooth Radio",
                    subtitle = if (state.bluetoothOn) "Adapter enabled on TV" else "Adapter turned off",
                    enabled = state.bluetoothOn
                ) {
                    val next = !state.bluetoothOn
                    tvTask({ setBluetoothAdapterEnabled(next) }) {
                        report(if (next) "TV Bluetooth enabled." else "TV Bluetooth disabled.", NoticeTone.SUCCESS)
                        refreshState()
                    }
                }

                // 2b. Audio Sync, Latency Tuner, Dialog EQ, Caption Styler & Accessory Battery Strip
                val audioToolsHost = column()
                fun audioToolBtn(label: String, tintColor: Int, onClick: () -> Unit) =
                    text(label, 11, tintColor, bold = true).apply {
                        gravity = Gravity.CENTER
                        minHeight = px(42)
                        minimumHeight = px(42)
                        background = interactiveBackground(card(surfaceElevated, 12, outlined = true), radius = 12)
                        setPadding(px(6), px(6), px(6), px(6))
                        isClickable = true
                        isFocusable = true
                        contentDescription = label
                        setOnClickListener { onClick() }
                    }
                val batteryBtn = audioToolBtn("BT Battery", accentBright) {
                    popup.dismiss()
                    showBluetoothBatterySheet()
                }
                val codecBtn = audioToolBtn("A2DP Codec", green) {
                    popup.dismiss()
                    showBluetoothCodecInspectorSheet()
                }
                val latencyBtn = audioToolBtn("BT Latency", orange) {
                    popup.dismiss()
                    showBluetoothLowLatencySheet()
                }
                val lipSyncBtn = audioToolBtn("Lip-Sync & EQ", accent) {
                    popup.dismiss()
                    show(Panel.AUDIO_SYNC_EQ)
                }
                val captionStyleBtn = audioToolBtn("Caption Style", purple) {
                    popup.dismiss()
                    show(Panel.CAPTION_STYLE)
                }
                adaptiveGrid(
                    parent = audioToolsHost,
                    views = listOf(batteryBtn, codecBtn, latencyBtn, lipSyncBtn, captionStyleBtn),
                    compactCols = 3,
                    wideCols = 5,
                    gapDp = 6,
                    rowGapDp = 6,
                    compactThresholdDp = 440
                )
                statusHost.addView(audioToolsHost, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
                    topMargin = px(2)
                    bottomMargin = px(8)
                })

                // 3. Paired Bluetooth Devices List
                statusHost.addView(
                    sectionLabel("Paired Bluetooth devices", "CC Key") {
                        sendInput { key(175) }
                        report("Sent Closed Captions remote key to TV.", NoticeTone.INFO)
                    },
                    LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
                        topMargin = px(4)
                        bottomMargin = px(6)
                    }
                )

                if (state.devices.isEmpty()) {
                    statusHost.addView(text(
                        "No paired Bluetooth headphones, soundbars, or accessories were reported. Pair a device in TV Bluetooth Settings first.",
                        12,
                        muted
                    ).apply {
                        background = card(surfaceElevated, 14, outlined = true)
                        setLineSpacing(px(3).toFloat(), 1f)
                        setPadding(px(13), px(11), px(13), px(11))
                    }, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(10) })
                } else {
                    state.devices.forEach { dev ->
                        val devRow = row().apply {
                            val bg = card(if (dev.connected) greenBg else surfaceElevated, 15, outlined = false).apply {
                                setStroke(px(1), if (dev.connected) greenStroke else edge)
                            }
                            background = bg
                            minimumHeight = px(58)
                            setPadding(px(12), px(9), px(10), px(9))
                        }
                        val mark = when (dev.kind) {
                            BluetoothDeviceKind.AUDIO -> Mark.HEADPHONES
                            BluetoothDeviceKind.SPEAKER -> Mark.SPEAKER
                            BluetoothDeviceKind.REMOTE -> Mark.REMOTE
                            BluetoothDeviceKind.GAMEPAD -> Mark.GAMEPAD
                            BluetoothDeviceKind.KEYBOARD -> Mark.KEYBOARD
                            else -> Mark.BLUETOOTH
                        }
                        val iconBox = FrameLayout(this).apply {
                            background = rounded(if (dev.connected) field else tint, 10)
                            addView(Glyph(this@showBluetoothAudioSheet, mark, if (dev.connected) successInk else accent, 18),
                                FrameLayout.LayoutParams(px(20), px(20), Gravity.CENTER))
                        }
                        devRow.addView(iconBox, LinearLayout.LayoutParams(px(36), px(36)).apply { marginEnd = px(10) })

                        val infoCol = column().apply {
                            addView(text(dev.name, 14, ink, bold = true).apply {
                                isSingleLine = true
                                ellipsize = android.text.TextUtils.TruncateAt.END
                            })
                            val meta = buildString {
                                append(if (dev.connected) "Connected" else "Paired")
                                if (dev.kind != BluetoothDeviceKind.GENERIC) append(" · ${dev.kind.label}")
                            }
                            addView(text(meta, 11, if (dev.connected) successInk else muted).apply {
                                setPadding(0, px(2), 0, 0)
                            })
                        }
                        devRow.addView(infoCol, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f).apply { marginEnd = px(8) })

                        val actionLabel = if (dev.connected) "Disconnect" else "Connect"
                        val actionBtn = text(actionLabel, 11, if (dev.connected) dangerInk else onAccent, bold = true).apply {
                            gravity = Gravity.CENTER
                            minHeight = px(40)
                            minimumHeight = px(40)
                            background = interactiveBackground(
                                if (dev.connected) card(dangerBg, 10, outlined = false).apply { setStroke(px(1), dangerInk) }
                                else card(accentStrong, 10, outlined = false),
                                radius = 10
                            )
                            setPadding(px(11), px(6), px(11), px(6))
                            isClickable = true
                            isFocusable = true
                            contentDescription = "$actionLabel ${dev.name}"
                            setOnClickListener {
                                val targetConnect = !dev.connected
                                tvTask({ toggleBluetoothDeviceConnection(dev.address, targetConnect) }) { directOk ->
                                    if (directOk) {
                                        report(
                                            if (targetConnect) "Connecting ${dev.name}…" else "Disconnected ${dev.name}.",
                                            NoticeTone.SUCCESS
                                        )
                                        refreshState()
                                    } else {
                                        report(
                                            "Opened TV Bluetooth Settings — select ${dev.name} on TV to complete.",
                                            NoticeTone.INFO
                                        )
                                    }
                                }
                            }
                        }
                        devRow.addView(actionBtn)
                        statusHost.addView(devRow, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
                            bottomMargin = px(8)
                        })
                    }
                }
            }
        }

        // Fixed footer buttons
        val footer = row()
        footer.addView(button("TV BT Settings") {
            tvTask({ openTvBluetoothSettings() }) {
                report("Opened Bluetooth Settings on TV.", NoticeTone.SUCCESS)
            }
        }, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1.3f))
        footer.addView(button("Refresh", emphasis = true) {
            refreshState()
        }, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f).apply { marginStart = px(10) })
        frame.addView(footer, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { topMargin = px(8) })

        refreshState()
    }
}
