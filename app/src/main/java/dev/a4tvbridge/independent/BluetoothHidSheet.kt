package dev.a4tvbridge.independent

import android.bluetooth.BluetoothAdapter
import android.content.Intent
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout

/**
 * Interactive setup & status sheet for Hybrid Dual Connectivity (Bluetooth HID + Wi-Fi ADB).
 * Lets the user pair their phone with their TV as a native Bluetooth Remote/Keyboard/Mouse
 * for ~8–15ms input latency while keeping Wi-Fi ADB for Apps, Files, Care, Mirror & Shell.
 */
internal fun BridgeActivity.showBluetoothHidSheet() {
    showSheet("Dual Connectivity (BT + Wi-Fi)", icon = Mark.WIFI) { popup, frame ->
        val body = column()

        // 1. Live Connection Status Banner
        val statusCard = column().apply {
            setPadding(px(14), px(12), px(14), px(12))
        }
        val statusTopRow = row()
        val statusDot = View(this).apply { background = rounded(muted, 6) }
        val statusTitle = text("Checking Bluetooth HID…", 15, ink, bold = true)
        statusTopRow.addView(statusDot, LinearLayout.LayoutParams(px(10), px(10)).apply { marginEnd = px(8) })
        statusTopRow.addView(statusTitle, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f))
        val statusSubtitle = text("", 12, muted).apply {
            setPadding(0, px(4), 0, 0)
            setLineSpacing(px(2).toFloat(), 1f)
        }
        statusCard.addView(statusTopRow)
        statusCard.addView(statusSubtitle)
        body.addView(statusCard, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
            bottomMargin = px(10)
        })

        // 2. Hybrid Dual Mode On/Off Toggle Card
        val toggleCard = row().apply {
            minimumHeight = px(62)
            setPadding(px(14), px(11), px(14), px(11))
            isClickable = true
            isFocusable = true
            contentDescription = "Toggle Hybrid Dual Connectivity mode"
        }
        val toggleCopy = column().apply {
            addView(text("Route Remote, Keyboard & Mouse over BT HID", 14, ink, bold = true))
            addView(text("Ultra-low latency (~8–15ms) + native TV mouse cursor. Apps, Files, Mirror & Shell stay on Wi-Fi ADB.", 11, muted).apply {
                setPadding(0, px(3), 0, 0)
                setLineSpacing(px(2).toFloat(), 1f)
            })
        }
        val togglePill = text("On", 12, onAccent, bold = true).apply {
            gravity = Gravity.CENTER
            minHeight = px(32)
            setPadding(px(12), px(5), px(12), px(5))
        }
        toggleCard.addView(toggleCopy, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f).apply { marginEnd = px(10) })
        toggleCard.addView(togglePill, LinearLayout.LayoutParams(BridgeActivity.WRAP, BridgeActivity.WRAP))
        body.addView(toggleCard, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
            bottomMargin = px(10)
        })

        // 3. Permission / Enable Bluetooth Action Slot (shown only when needed)
        val permissionSlot = column()
        body.addView(permissionSlot, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP))

        // 4. Pairing Helper Buttons
        val pairHeader = sectionLabel("1. Pair phone with TV (first time)")
        body.addView(pairHeader, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
            topMargin = px(2)
            bottomMargin = px(6)
        })
        val pairGridHost = column()
        val pairButtons = mutableListOf<android.widget.Button>()
        pairButtons += button("Make Phone Discoverable", emphasis = true) {
            if (!BluetoothHidController.hasConnectPermission(this) || !BluetoothHidController.hasAdvertisePermission(this)) {
                requestBluetoothHidPermissions { granted ->
                    if (granted) {
                        BluetoothHidController.ensureInitialized(this, autoConnectSaved = false)
                        requestBluetoothDiscoverable()
                    } else {
                        report("Bluetooth permission is required to make the phone discoverable.", NoticeTone.ERROR)
                    }
                }
            } else {
                BluetoothHidController.ensureInitialized(this, autoConnectSaved = false)
                requestBluetoothDiscoverable()
            }
        }
        if (connection != null) {
            pairButtons += button("Open TV BT Settings") {
                tvTask({
                    command("am start -a android.settings.BLUETOOTH_SETTINGS 2>/dev/null || am start -a com.android.tv.settings.ACTION_CONNECT_ACCESSORY 2>/dev/null || true")
                }) {
                    report("Opened Bluetooth settings on TV — choose \"Add accessory\" and pick this phone.", NoticeTone.SUCCESS)
                }
            }
        }
        pairButtons += button("Phone BT Settings") {
            runCatching { startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS)) }
                .onFailure { report("Could not open Bluetooth settings on this device.", NoticeTone.ERROR) }
        }
        adaptiveGrid(
            parent = pairGridHost,
            views = pairButtons,
            compactCols = 1,
            wideCols = if (pairButtons.size >= 2) 2 else 1,
            gapDp = 8,
            rowGapDp = 8,
            compactThresholdDp = 380
        )
        body.addView(pairGridHost, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
            bottomMargin = px(10)
        })

        // 5. Paired Devices List
        val pairedHeaderRow = row().apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(sectionLabel("2. Connect paired TV"), LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f))
        }
        val devicesListHost = column()
        lateinit var renderAll: (BtHidStatusSnapshot) -> Unit

        val refreshListBtn = textButton("Refresh") {
            BluetoothHidController.ensureInitialized(this, autoConnectSaved = false)
            renderAll(BluetoothHidController.currentStatus(this))
        }.apply {
            textSize = 12f
            minHeight = px(36)
            minimumHeight = px(36)
        }
        pairedHeaderRow.addView(refreshListBtn, LinearLayout.LayoutParams(BridgeActivity.WRAP, BridgeActivity.WRAP))
        body.addView(pairedHeaderRow, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
            bottomMargin = px(6)
        })
        body.addView(devicesListHost, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
            bottomMargin = px(10)
        })

        // 6. Pro Tip Card (5 GHz Wi-Fi + BT HID)
        val tipCard = outlinedCard(surfaceElevated, radius = 14, stroke = 1)
        tipCard.addView(text("Latency Tip · Best Setup", 12, accent, bold = true))
        tipCard.addView(
            text(
                "For the lowest latency (~8–15ms), keep your TV on 5 GHz Wi-Fi (or Ethernet) while Bluetooth HID is active. This avoids 2.4 GHz radio overlap and gives Air Mouse a native hardware TV cursor on every TV.",
                11,
                muted
            ).apply {
                setPadding(0, px(4), 0, 0)
                setLineSpacing(px(2).toFloat(), 1f)
            }
        )
        body.addView(tipCard, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
            bottomMargin = px(6)
        })

        renderAll = { snap ->
            val enabled = BluetoothHidController.isDualModeEnabled(this)
            val wifiOnline = connection != null

            // Sync toggle card
            toggleCard.background = interactiveBackground(
                card(if (enabled) tint else field, 16, outlined = false).apply {
                    setStroke(px(1), if (enabled) accent else edge)
                },
                radius = 16
            )
            togglePill.text = if (enabled) "On" else "Off"
            togglePill.setTextColor(if (enabled) onAccent else muted)
            togglePill.background = if (enabled) rounded(accentStrong, 10) else card(surfaceElevated, 10, outlined = true)

            // Sync status banner
            val (dotColor, bgColor, strokeColor, titleStr, subStr) = when {
                snap.state == BtHidConnectionState.UNSUPPORTED -> {
                    StatusStyle(
                        rose, dangerBg, rose,
                        "Bluetooth HID Requires Android 9+",
                        "This phone does not support Android Bluetooth HID Device mode. Wi-Fi ADB remains active."
                    )
                }
                !enabled -> {
                    StatusStyle(
                        muted, surfaceElevated, edge,
                        "Dual Mode Paused · Wi-Fi ADB Only",
                        "Turn on Hybrid Dual Mode above to route Remote, Keyboard & Air Mouse over Bluetooth HID."
                    )
                }
                snap.state == BtHidConnectionState.PERMISSION_NEEDED -> {
                    StatusStyle(
                        orange, warningBg, orange,
                        "Bluetooth Permission Needed",
                        "Grant Bluetooth permission so A4 TV Bridge can connect to your paired TV as a fast HID remote."
                    )
                }
                snap.state == BtHidConnectionState.BLUETOOTH_OFF -> {
                    StatusStyle(
                        orange, warningBg, orange,
                        "Bluetooth Is Turned Off",
                        "Turn on Bluetooth on this phone to enable low-latency Dual Connectivity."
                    )
                }
                snap.state == BtHidConnectionState.CONNECTED -> {
                    val hostLabel = snap.hostName ?: snap.hostAddress ?: "Paired TV"
                    StatusStyle(
                        green, greenBg, greenStroke,
                        if (wifiOnline) "Dual Mode Active · BT HID + Wi-Fi ADB" else "Bluetooth HID Active ($hostLabel)",
                        if (wifiOnline) "Fast BT HID connected to $hostLabel (~8–15ms). Apps, Files, Mirror & Shell are live on Wi-Fi."
                        else "Remote & Mouse connected to $hostLabel over Bluetooth. Connect Wi-Fi ADB for Apps, Files & Mirror."
                    )
                }
                snap.state == BtHidConnectionState.CONNECTING -> {
                    StatusStyle(
                        accent, tint, accent,
                        "Connecting to Bluetooth TV…",
                        "Establishing low-latency HID link (${snap.hostAddress ?: "paired device"})."
                    )
                }
                else -> {
                    StatusStyle(
                        accent, tint, accent,
                        if (wifiOnline) "Ready to Connect BT HID · Wi-Fi ADB Live" else "Ready to Pair TV over Bluetooth",
                        "Pair your phone in TV Bluetooth settings, then tap Connect below for instant ~10ms input."
                    )
                }
            }
            statusDot.background = rounded(dotColor, 6)
            statusCard.background = card(bgColor, 16, outlined = false).apply {
                setStroke(px(1), strokeColor)
            }
            statusTitle.text = titleStr
            statusSubtitle.text = subStr

            // Sync permission/enable button slot
            permissionSlot.removeAllViews()
            if (snap.state == BtHidConnectionState.PERMISSION_NEEDED) {
                val grantBtn = button("Grant Bluetooth Permission", emphasis = true) {
                    requestBluetoothHidPermissions { granted ->
                        if (granted) {
                            BluetoothHidController.ensureInitialized(this, autoConnectSaved = true)
                            report("Bluetooth permission granted.", NoticeTone.SUCCESS)
                        } else {
                            report("Bluetooth permission denied — continuing over Wi-Fi ADB.", NoticeTone.INFO)
                        }
                        renderAll(BluetoothHidController.currentStatus(this))
                    }
                }
                permissionSlot.addView(grantBtn, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
                    bottomMargin = px(10)
                })
            } else if (snap.state == BtHidConnectionState.BLUETOOTH_OFF) {
                val enableBtBtn = button("Turn On Bluetooth", emphasis = true) {
                    runCatching { startActivity(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE)) }
                        .onFailure {
                            runCatching { startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS)) }
                        }
                }
                permissionSlot.addView(enableBtBtn, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
                    bottomMargin = px(10)
                })
            }

            // Sync paired hosts list
            devicesListHost.removeAllViews()
            if (!BluetoothHidController.isSupported()) {
                devicesListHost.addView(text("Not available on this Android version.", 12, muted))
            } else if (!BluetoothHidController.hasConnectPermission(this)) {
                devicesListHost.addView(
                    text("Grant Bluetooth permission above to list your paired TVs.", 12, muted).apply {
                        setPadding(px(4), px(4), px(4), px(4))
                    }
                )
            } else {
                val hosts = BluetoothHidController.pairedHosts(this)
                val savedAddr = BluetoothHidController.savedHostAddress(this)
                if (hosts.isEmpty()) {
                    val emptyCard = outlinedCard(surfaceElevated, radius = 14, stroke = 1)
                    emptyCard.addView(text("No paired Bluetooth devices found yet.", 13, ink, bold = true))
                    emptyCard.addView(
                        text(
                            "Tap \"Make Phone Discoverable\" above, then on your TV open Settings → Remotes & Accessories → Pair accessory and select this phone.",
                            12,
                            muted
                        ).apply {
                            setPadding(0, px(4), 0, 0)
                            setLineSpacing(px(2).toFloat(), 1f)
                        }
                    )
                    devicesListHost.addView(emptyCard, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP))
                } else {
                    // Put connected or last-used TV at the top
                    val ordered = hosts.sortedWith(
                        compareByDescending<BtPairedHost> { it.address == snap.hostAddress }
                            .thenByDescending { it.address == savedAddr }
                            .thenBy { it.name.lowercase() }
                    )
                    ordered.forEachIndexed { idx, host ->
                        val isConnected = snap.state == BtHidConnectionState.CONNECTED && snap.hostAddress == host.address
                        val isConnecting = snap.state == BtHidConnectionState.CONNECTING && snap.hostAddress == host.address
                        val isSaved = savedAddr == host.address

                        val itemRow = row().apply {
                            background = card(if (isConnected) greenBg else field, 14, outlined = false).apply {
                                setStroke(px(1), if (isConnected) greenStroke else edge)
                            }
                            minimumHeight = px(56)
                            setPadding(px(12), px(9), px(10), px(9))
                        }
                        val iconBadge = FrameLayout(this).apply {
                            background = card(if (isConnected) greenBg else tint, 10, outlined = false).apply {
                                setStroke(px(1), if (isConnected) greenStroke else accent)
                            }
                            addView(
                                Glyph(this@showBluetoothHidSheet, Mark.TV, if (isConnected) green else accent, 16),
                                FrameLayout.LayoutParams(px(18), px(18), Gravity.CENTER)
                            )
                        }
                        itemRow.addView(iconBadge, LinearLayout.LayoutParams(px(34), px(34)).apply { marginEnd = px(10) })

                        val metaCol = column().apply {
                            addView(text(host.name, 14, ink, bold = true).apply {
                                isSingleLine = true
                                ellipsize = android.text.TextUtils.TruncateAt.END
                            })
                            val sub = when {
                                isConnected -> "Connected · BT HID Active"
                                isConnecting -> "Connecting…"
                                isSaved -> "${host.address} · Last TV"
                                else -> host.address
                            }
                            addView(text(sub, 11, if (isConnected) green else muted).apply {
                                typeface = monoTypeface
                                setPadding(0, px(2), 0, 0)
                                isSingleLine = true
                                ellipsize = android.text.TextUtils.TruncateAt.END
                            })
                        }
                        itemRow.addView(metaCol, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f).apply { marginEnd = px(8) })

                        val actionPill = text(
                            when {
                                isConnected -> "Disconnect"
                                isConnecting -> "…"
                                else -> "Connect"
                            },
                            12,
                            when {
                                isConnected -> dangerInk
                                isConnecting -> muted
                                else -> onAccent
                            },
                            bold = true
                        ).apply {
                            background = interactiveBackground(
                                when {
                                    isConnected -> card(dangerBg, 10, outlined = false).apply { setStroke(px(1), rose) }
                                    isConnecting -> card(surfaceElevated, 10, outlined = true)
                                    else -> card(accentStrong, 10, outlined = false)
                                },
                                radius = 10
                            )
                            gravity = Gravity.CENTER
                            minHeight = px(40)
                            minimumHeight = px(40)
                            setPadding(px(12), px(6), px(12), px(6))
                            isClickable = !isConnecting
                            isFocusable = !isConnecting
                            contentDescription = if (isConnected) "Disconnect Bluetooth HID from ${host.name}" else "Connect Bluetooth HID to ${host.name}"
                            setOnClickListener {
                                if (isConnected) {
                                    BluetoothHidController.disconnectHost()
                                    report("Disconnected Bluetooth HID from ${host.name}.", NoticeTone.INFO)
                                } else {
                                    if (!BluetoothHidController.isDualModeEnabled(this@showBluetoothHidSheet)) {
                                        BluetoothHidController.setDualModeEnabled(this@showBluetoothHidSheet, true)
                                    }
                                    val started = BluetoothHidController.connectByAddress(this@showBluetoothHidSheet, host.address)
                                    if (started) {
                                        report("Connecting Bluetooth HID to ${host.name}…", NoticeTone.WORKING)
                                    } else {
                                        report("Could not start Bluetooth connection to ${host.name}. Make sure it is paired as an accessory.", NoticeTone.ERROR)
                                    }
                                }
                            }
                        }
                        itemRow.addView(actionPill, LinearLayout.LayoutParams(BridgeActivity.WRAP, BridgeActivity.WRAP))
                        devicesListHost.addView(itemRow, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
                            if (idx < ordered.lastIndex) bottomMargin = px(7)
                        })
                    }
                }
            }
        }

        toggleCard.setOnClickListener {
            val next = !BluetoothHidController.isDualModeEnabled(this)
            BluetoothHidController.setDualModeEnabled(this, next)
            report(
                if (next) "Hybrid Dual Connectivity enabled." else "Hybrid Dual Connectivity paused (Wi-Fi ADB only).",
                NoticeTone.INFO
            )
            renderAll(BluetoothHidController.currentStatus(this))
        }

        val statusListener: (BtHidStatusSnapshot) -> Unit = { nextSnap ->
            runOnUiThread {
                if (popup.isShowing && !isFinishing && !isDestroyed) {
                    renderAll(nextSnap)
                }
            }
        }

        // Kick off profile initialization if permission is already granted
        if (BluetoothHidController.hasConnectPermission(this)) {
            BluetoothHidController.ensureInitialized(this, autoConnectSaved = false)
        }
        BluetoothHidController.addListener(statusListener)
        renderAll(BluetoothHidController.currentStatus(this))

        popup.setOnDismissListener {
            BluetoothHidController.removeListener(statusListener)
        }

        attachSheetBody(frame, body)
        frame.addView(button("Done") { popup.dismiss() }, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
            topMargin = px(8)
        })
    }
}

private data class StatusStyle(
    val dotColor: Int,
    val bgColor: Int,
    val strokeColor: Int,
    val title: String,
    val subtitle: String
)
