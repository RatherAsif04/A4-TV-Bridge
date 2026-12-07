package dev.a4tvbridge.independent

import android.bluetooth.BluetoothAdapter
import android.content.Intent
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal data class TvBluetoothIdentity(
    val address: String? = null,
    val name: String? = null,
    val enabled: Boolean = true
)

private val BT_MAC_REGEX = Regex("\\b([0-9A-Fa-f]{2}(?::[0-9A-Fa-f]{2}){5})\\b")

internal fun parseTvBluetoothIdentity(raw: String): TvBluetoothIdentity {
    var section = ""
    var address: String? = null
    var name: String? = null
    var enabled = true

    fun acceptMac(candidate: String?): String? {
        val match = candidate?.let { BT_MAC_REGEX.find(it)?.groupValues?.getOrNull(1) } ?: return null
        val upper = match.uppercase()
        if (upper == "02:00:00:00:00:00" || upper == "00:00:00:00:00:00" || upper == "FF:FF:FF:FF:FF:FF") {
            return null
        }
        return upper
    }

    for (line in raw.lines()) {
        val trimmed = line.trim()
        if (trimmed.isEmpty()) continue
        when (trimmed) {
            "__bt_addr", "__bt_name", "__bt_dump" -> {
                section = trimmed
                continue
            }
        }
        when (section) {
            "__bt_addr" -> {
                if (address == null) address = acceptMac(trimmed)
            }
            "__bt_name" -> {
                if (name == null && !trimmed.equals("null", ignoreCase = true) && !trimmed.startsWith("cmd:", ignoreCase = true)) {
                    name = trimmed
                }
            }
            "__bt_dump" -> {
                val lower = trimmed.lowercase()
                if (lower.startsWith("enabled:")) {
                    enabled = lower.substringAfter("enabled:").trim().startsWith("true")
                } else if (lower.startsWith("address:") && address == null) {
                    address = acceptMac(trimmed.substringAfter(":"))
                } else if (lower.startsWith("name:") && name == null) {
                    val v = trimmed.substringAfter(":").trim()
                    if (v.isNotEmpty() && !v.equals("null", ignoreCase = true)) name = v
                }
            }
        }
    }
    return TvBluetoothIdentity(address = address, name = name, enabled = enabled)
}

internal fun findMatchingPairedTvHost(
    hosts: List<BtPairedHost>,
    tvBtAddress: String?,
    tvBtName: String?,
    savedHostAddress: String?
): BtPairedHost? {
    if (hosts.isEmpty()) return null
    if (!tvBtAddress.isNullOrBlank()) {
        hosts.firstOrNull { it.address.equals(tvBtAddress, ignoreCase = true) }?.let { return it }
    }
    if (!savedHostAddress.isNullOrBlank()) {
        hosts.firstOrNull { it.address.equals(savedHostAddress, ignoreCase = true) }?.let { return it }
    }
    if (!tvBtName.isNullOrBlank()) {
        val needle = tvBtName.trim().lowercase()
        hosts.firstOrNull {
            val h = it.name.lowercase()
            h == needle || h.contains(needle) || needle.contains(h)
        }?.let { return it }
    }
    return null
}

/**
 * Interactive 1-tap setup & status sheet for Hybrid Dual Connectivity (Bluetooth HID + Wi-Fi ADB).
 * Automatically identifies the currently connected TV over ADB, offers a single-tap Connect or
 * 1-Tap Pair flow, auto-connects the instant pairing finishes, and diagnoses stale/pre-HID bonds.
 */
internal fun BridgeActivity.showBluetoothHidSheet() {
    showSheet("Dual Connectivity (BT + Wi-Fi)", icon = Mark.WIFI) { popup, frame ->
        val body = column()
        var showOtherPaired = false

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

        // 2. Dynamic Hero Action / Error Recovery Slot (1-Tap Connect, 1-Tap Pair, or Re-Pair Recovery)
        val heroSlot = column()
        body.addView(heroSlot, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP))

        // 3. Hybrid Dual Mode On/Off Toggle Card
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

        // 4. Paired TVs List (Matched TV & TV-like devices first, unrelated accessories collapsed)
        val pairedHeaderRow = row().apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(sectionLabel("Paired TVs"), LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f))
        }
        val devicesListHost = column()
        lateinit var renderAll: (BtHidStatusSnapshot) -> Unit

        val refreshListBtn = textButton("Refresh") {
            BluetoothHidController.clearError()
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

        // Helper: 1-Tap Seamless Connect to a paired TV (ensures TV BT is awake over ADB first)
        fun connectToHostSeamlessly(host: BtPairedHost) {
            if (!BluetoothHidController.isDualModeEnabled(this)) {
                BluetoothHidController.setDualModeEnabled(this, true)
            }
            val tv = connection
            if (tv != null) {
                scope.launch(Dispatchers.IO) {
                    runCatching { tv.ensureBluetoothEnabledAndOpenPairing(openAccessoryScreen = false) }
                }
            }
            val started = BluetoothHidController.connectByAddress(this, host.address, resetRetry = true)
            if (started) {
                report("Connecting Bluetooth Fast to ${host.name}…", NoticeTone.WORKING)
            } else {
                report("Could not start Bluetooth link to ${host.name}. Try Re-Pair as HID Remote below.", NoticeTone.ERROR)
            }
        }

        // Helper: 1-Tap Guided Pair (registers HID profile -> opens TV Add Accessory -> makes phone discoverable)
        fun launchGuidedPairFlow(isRepair: Boolean = false) {
            fun runPairSteps() {
                BluetoothHidController.clearError()
                BluetoothHidController.ensureInitialized(this, autoConnectSaved = false)
                val tv = connection
                if (tv != null) {
                    scope.launch(Dispatchers.IO) {
                        runCatching { tv.ensureBluetoothEnabledAndOpenPairing(openAccessoryScreen = true) }
                    }
                }
                requestBluetoothDiscoverable()
                report(
                    if (isRepair) {
                        "In TV Bluetooth settings, Forget this phone first, then Pair it again — A4 TV Bridge will auto-connect as a Remote & Mouse."
                    } else if (tv != null) {
                        "Opened TV Bluetooth pairing & made phone discoverable — select this phone on your TV to auto-connect."
                    } else {
                        "Phone is now discoverable as a Bluetooth Remote — pair it from your TV's Bluetooth settings to auto-connect."
                    },
                    NoticeTone.INFO
                )
            }

            if (!BluetoothHidController.hasConnectPermission(this) || !BluetoothHidController.hasAdvertisePermission(this)) {
                requestBluetoothHidPermissions { granted ->
                    if (granted) {
                        runPairSteps()
                    } else {
                        report("Bluetooth permission is required to pair your phone as a TV remote.", NoticeTone.ERROR)
                    }
                    renderAll(BluetoothHidController.currentStatus(this))
                }
            } else {
                runPairSteps()
            }
        }

        // 5. Manual Pairing Shortcuts
        val manualHeader = sectionLabel("Pairing shortcuts")
        body.addView(manualHeader, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
            topMargin = px(2)
            bottomMargin = px(6)
        })
        val pairGridHost = column()
        val pairButtons = mutableListOf<android.widget.Button>()
        pairButtons += button("Make Discoverable") { launchGuidedPairFlow(isRepair = false) }
        if (connection != null) {
            pairButtons += button("Open TV BT Settings") {
                tvTask({ ensureBluetoothEnabledAndOpenPairing(openAccessoryScreen = true) }) {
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
            compactThresholdDp = 360
        )
        body.addView(pairGridHost, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
            bottomMargin = px(10)
        })

        // 6. Pro Tip Card (5 GHz Wi-Fi + BT HID)
        val tipCard = outlinedCard(surfaceElevated, radius = 14, stroke = 1)
        tipCard.addView(text("Latency Tip · Best Setup", 12, accent, bold = true))
        tipCard.addView(
            text(
                "Pair once while A4 TV Bridge is open so your TV detects this phone as a Remote & Mouse. After pairing, A4 TV Bridge auto-connects Bluetooth Fast (~8–15ms) whenever you open the app.",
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
            val tvBtInfo = connectedTvBtIdentity
            val hosts = if (BluetoothHidController.isSupported() && BluetoothHidController.hasConnectPermission(this)) {
                BluetoothHidController.pairedHosts(this)
            } else {
                emptyList()
            }
            val savedAddr = BluetoothHidController.savedHostAddress(this)
            val matchedTv = findMatchingPairedTvHost(
                hosts = hosts,
                tvBtAddress = tvBtInfo?.address,
                tvBtName = tvBtInfo?.name ?: tvTitle() ?: connection?.model,
                savedHostAddress = savedAddr
            )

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
                        "Turn on Hybrid Dual Mode below to route Remote, Keyboard & Air Mouse over Bluetooth HID."
                    )
                }
                snap.state == BtHidConnectionState.PERMISSION_NEEDED -> {
                    StatusStyle(
                        orange, warningBg, orange,
                        "Bluetooth Permission Needed",
                        "Grant Bluetooth permission so A4 TV Bridge can connect seamlessly as a fast TV remote."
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
                        "Establishing low-latency HID link (${snap.hostAddress ?: "paired TV"}). Auto-retrying if needed…"
                    )
                }
                else -> {
                    StatusStyle(
                        accent, tint, accent,
                        if (wifiOnline) "Ready to Connect BT HID · Wi-Fi ADB Live" else "Ready to Pair TV over Bluetooth",
                        if (matchedTv != null) "Tap the 1-tap connect button below to link ${matchedTv.name} for ~10ms input."
                        else "Tap 1-Tap Pair below — your TV will open pairing and auto-connect right after."
                    )
                }
            }
            statusDot.background = rounded(dotColor, 6)
            statusCard.background = card(bgColor, 16, outlined = false).apply {
                setStroke(px(1), strokeColor)
            }
            statusTitle.text = titleStr
            statusSubtitle.text = subStr

            // Sync Hero 1-Tap Action / Permission / Error Recovery slot
            heroSlot.removeAllViews()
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
                heroSlot.addView(grantBtn, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
                    bottomMargin = px(10)
                })
            } else if (snap.state == BtHidConnectionState.BLUETOOTH_OFF) {
                val enableBtBtn = button("Turn On Bluetooth", emphasis = true) {
                    runCatching { startActivity(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE)) }
                        .onFailure {
                            runCatching { startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS)) }
                        }
                }
                heroSlot.addView(enableBtBtn, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
                    bottomMargin = px(10)
                })
            } else if (enabled && snap.state == BtHidConnectionState.READY) {
                if (!snap.lastError.isNullOrBlank()) {
                    val errCard = outlinedCard(warningBg, radius = 14, stroke = 1).apply {
                        background = card(warningBg, 14, outlined = false).apply { setStroke(px(1), orange) }
                    }
                    errCard.addView(text("Bluetooth Link Didn’t Complete", 13, ink, bold = true))
                    errCard.addView(text(snap.lastError, 12, muted).apply {
                        setPadding(0, px(4), 0, px(10))
                        setLineSpacing(px(2).toFloat(), 1f)
                    })
                    val recoveryBtns = mutableListOf<android.widget.Button>()
                    if (snap.needsRepairHint) {
                        recoveryBtns += button("Re-Pair as HID Remote", emphasis = true) {
                            launchGuidedPairFlow(isRepair = true)
                        }
                    }
                    if (matchedTv != null) {
                        recoveryBtns += button("Retry Connect") {
                            connectToHostSeamlessly(matchedTv)
                        }
                    }
                    if (recoveryBtns.isNotEmpty()) {
                        val grid = column()
                        adaptiveGrid(grid, recoveryBtns, compactCols = 1, wideCols = 2, gapDp = 8, rowGapDp = 8, compactThresholdDp = 360)
                        errCard.addView(grid)
                    }
                    heroSlot.addView(errCard, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
                        bottomMargin = px(10)
                    })
                } else if (matchedTv != null) {
                    val oneTapConnect = button("Connect to ${matchedTv.name} (BT Fast)", emphasis = true) {
                        connectToHostSeamlessly(matchedTv)
                    }
                    heroSlot.addView(oneTapConnect, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
                        bottomMargin = px(10)
                    })
                } else {
                    val tvLabel = tvTitle() ?: connection?.model ?: "Your TV"
                    val oneTapPair = button("1-Tap Pair with $tvLabel", emphasis = true) {
                        launchGuidedPairFlow(isRepair = false)
                    }
                    heroSlot.addView(oneTapPair, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
                        bottomMargin = px(10)
                    })
                }
            }

            // Sync paired TVs list (prioritizing matched TV, saved TV & TV-named devices)
            devicesListHost.removeAllViews()
            if (!BluetoothHidController.isSupported()) {
                devicesListHost.addView(text("Not available on this Android version.", 12, muted))
            } else if (!BluetoothHidController.hasConnectPermission(this)) {
                devicesListHost.addView(
                    text("Grant Bluetooth permission above to list your paired TVs.", 12, muted).apply {
                        setPadding(px(4), px(4), px(4), px(4))
                    }
                )
            } else if (hosts.isEmpty()) {
                val emptyCard = outlinedCard(surfaceElevated, radius = 14, stroke = 1)
                emptyCard.addView(text("No paired Bluetooth devices yet.", 13, ink, bold = true))
                emptyCard.addView(
                    text(
                        "Tap \"1-Tap Pair\" above — A4 TV Bridge opens TV Bluetooth pairing and auto-connects the moment you confirm.",
                        12,
                        muted
                    ).apply {
                        setPadding(0, px(4), 0, 0)
                        setLineSpacing(px(2).toFloat(), 1f)
                    }
                )
                devicesListHost.addView(emptyCard, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP))
            } else {
                val ordered = hosts.sortedWith(
                    compareByDescending<BtPairedHost> { it.address.equals(snap.hostAddress, ignoreCase = true) }
                        .thenByDescending { matchedTv != null && it.address.equals(matchedTv.address, ignoreCase = true) }
                        .thenByDescending { it.address.equals(savedAddr, ignoreCase = true) }
                        .thenByDescending { isLikelyTvBluetoothName(it.name) }
                        .thenBy { it.name.lowercase() }
                )

                val primaryHosts = ordered.filter { host ->
                    host.address.equals(snap.hostAddress, ignoreCase = true) ||
                        (matchedTv != null && host.address.equals(matchedTv.address, ignoreCase = true)) ||
                        host.address.equals(savedAddr, ignoreCase = true) ||
                        isLikelyTvBluetoothName(host.name)
                }.ifEmpty { ordered.take(3) }

                val otherHosts = ordered.filterNot { h -> primaryHosts.any { it.address == h.address } }

                fun addHostRow(host: BtPairedHost, addBottomGap: Boolean) {
                    val isConnected = snap.state == BtHidConnectionState.CONNECTED && snap.hostAddress.equals(host.address, ignoreCase = true)
                    val isConnecting = snap.state == BtHidConnectionState.CONNECTING && snap.hostAddress.equals(host.address, ignoreCase = true)
                    val isThisTv = !tvBtInfo?.address.isNullOrBlank() && host.address.equals(tvBtInfo.address, ignoreCase = true)
                    val isSaved = savedAddr.equals(host.address, ignoreCase = true)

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
                            isThisTv -> "${host.address} · This TV"
                            isSaved -> "${host.address} · Last TV"
                            else -> host.address
                        }
                        addView(text(sub, 11, if (isConnected) green else if (isThisTv) accent else muted).apply {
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
                                connectToHostSeamlessly(host)
                            }
                        }
                    }
                    itemRow.addView(actionPill, LinearLayout.LayoutParams(BridgeActivity.WRAP, BridgeActivity.WRAP))
                    devicesListHost.addView(itemRow, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
                        if (addBottomGap) bottomMargin = px(7)
                    })
                }

                primaryHosts.forEachIndexed { idx, host ->
                    addHostRow(host, addBottomGap = idx < primaryHosts.lastIndex || otherHosts.isNotEmpty())
                }

                if (otherHosts.isNotEmpty()) {
                    val toggleOthers = textButton(
                        if (showOtherPaired) "Hide other paired devices (${otherHosts.size}) ▴"
                        else "Other paired devices (${otherHosts.size}) ▾"
                    ) {
                        showOtherPaired = !showOtherPaired
                        renderAll(BluetoothHidController.currentStatus(this))
                    }.apply {
                        textSize = 12f
                        setTextColor(muted)
                        contentDescription = "Toggle other paired Bluetooth devices"
                    }
                    devicesListHost.addView(toggleOthers, LinearLayout.LayoutParams(BridgeActivity.WRAP, BridgeActivity.WRAP).apply {
                        bottomMargin = if (showOtherPaired) px(6) else 0
                    })
                    if (showOtherPaired) {
                        otherHosts.forEachIndexed { idx, host ->
                            addHostRow(host, addBottomGap = idx < otherHosts.lastIndex)
                        }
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

        // Kick off profile initialization & background TV BT MAC detection
        if (BluetoothHidController.hasConnectPermission(this)) {
            BluetoothHidController.ensureInitialized(this, autoConnectSaved = false)
        }
        val activeTv = connection
        if (activeTv != null && connectedTvBtIdentity == null) {
            scope.launch(Dispatchers.IO) {
                val info = runCatching { activeTv.readBluetoothIdentity() }.getOrNull() ?: return@launch
                connectedTvBtIdentity = info
                withContext(Dispatchers.Main) {
                    if (popup.isShowing && !isFinishing && !isDestroyed) {
                        renderAll(BluetoothHidController.currentStatus(this@showBluetoothHidSheet))
                    }
                }
            }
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
