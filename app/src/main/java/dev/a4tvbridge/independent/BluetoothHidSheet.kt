package dev.a4tvbridge.independent

import android.bluetooth.BluetoothAdapter
import android.content.Intent
import android.provider.Settings
import android.text.InputType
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

internal fun formatPasskeyForDisplay(passkey: String): String {
    val clean = passkey.trim()
    return if (clean.length == 6) "${clean.substring(0, 3)} ${clean.substring(3)}" else clean
}

internal fun rssiStrengthLabel(rssi: Int?): String? = when {
    rssi == null -> null
    rssi >= -58 -> "Strong signal"
    rssi >= -74 -> "Good signal"
    else -> "Nearby"
}

internal fun BridgeActivity.showBluetoothHostProfilePicker(
    hostAddress: String,
    hostName: String,
    onChanged: (() -> Unit)? = null
) {
    val current = BluetoothHidController.hostProfileFor(this, hostAddress)
    val options: List<Pair<String, () -> Unit>> = BtHostProfile.entries.map { profile ->
        val mark = if (profile == current) "✓ " else ""
        val hint = when (profile) {
            BtHostProfile.AUTO -> "Auto-maps Back, Home & Menu from device type"
            BtHostProfile.ANDROID -> "Back = AC Back · Home = Home · Android TV, Phones & Tablets"
            BtHostProfile.SMART_TV -> "Back = Esc · Home = Home · Menu = TV Menu (Samsung / LG / Apple TV)"
            BtHostProfile.PC -> "Back = Esc · Home = Win/Super · CH± = Page Up/Down · Power = Sleep"
            BtHostProfile.MAC -> "Back = Esc · Home = Spotlight · Menu = Mission Control · CH± = Page±"
            BtHostProfile.IOS -> "Back = Esc · Home = Home · Menu = App Switcher · Mic = Siri"
        }
        val action: () -> Unit = {
            BluetoothHidController.setHostProfileFor(this, hostAddress, profile)
            report("Key profile for $hostName set to ${profile.shortLabel}.", NoticeTone.SUCCESS)
            onChanged?.invoke()
        }
        "$mark${profile.label}\n$hint" to action
    }
    choose("Bluetooth Key Profile · $hostName", options)
}

/**
 * Interactive in-app setup, live device scanner, direct pairing (with PIN / 6-digit passkey UI),
 * and connection manager for Universal Bluetooth HID (TVs, PCs, Macs, Phones) + Wi-Fi ADB.
 */
internal fun BridgeActivity.showBluetoothHidSheet() {
    showSheet("Bluetooth Remote & Dual Mode", icon = Mark.BLUETOOTH) { popup, frame ->
        val body = column()
        var showOtherPaired = false
        var showOtherNearby = false
        var lastPairingRenderKey: String? = null
        var latestHidSnap = BluetoothHidController.currentStatus(this)
        var latestDiscoverySnap = BluetoothHidController.currentDiscoverySnapshot()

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
        val hidProfilePill = text("", 11, muted, bold = true).apply {
            setPadding(px(9), px(4), px(9), px(4))
            visibility = View.GONE
        }
        statusCard.addView(statusTopRow)
        statusCard.addView(statusSubtitle)
        statusCard.addView(hidProfilePill, LinearLayout.LayoutParams(BridgeActivity.WRAP, BridgeActivity.WRAP).apply {
            topMargin = px(8)
        })
        body.addView(statusCard, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
            bottomMargin = px(10)
        })

        // 2. Live Pairing & PIN / 6-Digit Passkey Card (shown while bonding directly in-app)
        val pairingSlot = column()
        body.addView(pairingSlot, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP))

        // 3. Dynamic Hero 1-Tap Action / Permission / Error Recovery Slot
        val heroSlot = column()
        body.addView(heroSlot, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP))

        // 4. Hybrid Dual Mode On/Off Toggle Card
        val toggleCard = row().apply {
            minimumHeight = px(62)
            setPadding(px(14), px(11), px(14), px(11))
            isClickable = true
            isFocusable = true
            contentDescription = "Toggle Hybrid Dual Connectivity mode"
        }
        val toggleCopy = column().apply {
            addView(text("Route Remote, Keyboard & Mouse over BT HID", 14, ink, bold = true))
            addView(text("Works with any Bluetooth TV, PC, Mac, Phone or Tablet (~10ms) + native mouse cursor. Apps, Files & Mirror stay on Wi-Fi ADB.", 11, muted).apply {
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

        lateinit var renderAll: () -> Unit

        // Helper: Start or stop live nearby Bluetooth device scan
        fun triggerNearbyScan() {
            if (BluetoothHidController.currentDiscoverySnapshot().scanning) {
                BluetoothHidController.stopDiscovery(this)
                renderAll()
                return
            }
            fun runScan() {
                val tv = connection
                if (tv != null) {
                    scope.launch(Dispatchers.IO) {
                        runCatching { tv.ensureBluetoothEnabledAndOpenPairing(openAccessoryScreen = false) }
                    }
                }
                val started = BluetoothHidController.startDiscovery(this)
                if (started) {
                    report("Scanning for available Bluetooth devices nearby…", NoticeTone.WORKING)
                } else {
                    report("Could not start Bluetooth scan. Make sure Bluetooth is turned on.", NoticeTone.ERROR)
                }
                renderAll()
            }

            if (!BluetoothHidController.hasScanPermission(this) || !BluetoothHidController.hasConnectPermission(this)) {
                requestBluetoothScanPermissions { granted ->
                    if (granted) {
                        runScan()
                    } else {
                        report("Nearby Bluetooth scan permission is required to list available devices.", NoticeTone.INFO)
                        renderAll()
                    }
                }
            } else {
                runScan()
            }
        }

        // Helper: Initiate direct in-app pairing (createBond) + automatic HID connect once bonded
        fun pairDeviceDirectly(address: String, displayName: String) {
            fun startBond() {
                val tv = connection
                if (tv != null) {
                    scope.launch(Dispatchers.IO) {
                        runCatching { tv.ensureBluetoothEnabledAndOpenPairing(openAccessoryScreen = false) }
                    }
                }
                val started = BluetoothHidController.pairAndConnectDevice(this, address, displayName)
                if (started) {
                    report("Pairing directly with $displayName… Accept the Pair prompt on your phone & TV.", NoticeTone.WORKING)
                } else {
                    report("Could not start direct pairing with $displayName. Try Guided TV Pair below.", NoticeTone.ERROR)
                }
                renderAll()
            }

            if (!BluetoothHidController.hasConnectPermission(this)) {
                requestBluetoothHidPermissions { granted ->
                    if (granted) startBond()
                    else report("Bluetooth permission is required to pair directly.", NoticeTone.INFO)
                    renderAll()
                }
            } else {
                startBond()
            }
        }

        // Helper: 1-Tap Seamless Connect to an already paired TV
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

        // Helper: Guided Pairing flow (registers HID profile, holds foreground service, makes phone discoverable)
        fun launchGuidedPairFlow(isRepair: Boolean = false) {
            fun runPairSteps() {
                BluetoothHidController.clearError()
                BluetoothHidController.clearDiscoveryNote()
                BluetoothHidController.stopDiscovery(this)
                BluetoothHidController.enterPairingWindow(150_000L)
                TvConnectionService.keepBluetoothHidAlive(
                    this,
                    "Bluetooth HID Ready for Pairing",
                    "Keep open and add this phone on your Windows PC, Mac, TV or Phone"
                )
                val tv = connection
                if (tv != null) {
                    scope.launch(Dispatchers.IO) {
                        runCatching { tv.ensureBluetoothEnabledAndOpenPairing(openAccessoryScreen = true) }
                    }
                }
                BluetoothHidController.ensureRegisteredThen(this, timeoutMs = 2_400L) { registered ->
                    if (isFinishing || isDestroyed) return@ensureRegisteredThen
                    if (!registered) {
                        report(
                            "Android Bluetooth HID profile is not active yet. Close any other Bluetooth remote app, tap Reset HID Profile, and try again.",
                            NoticeTone.ERROR
                        )
                        latestHidSnap = BluetoothHidController.currentStatus(this)
                        renderAll()
                        return@ensureRegisteredThen
                    }
                    requestBluetoothDiscoverable()
                    report(
                        if (isRepair) {
                            "Remove this phone from Windows/TV Bluetooth first (and unpair the PC in Phone BT Settings), then add this phone fresh while keeping this screen open."
                        } else if (tv != null) {
                            "HID Keyboard & Mouse active — select this phone on your TV, Windows PC, Mac, or Phone to pair & connect."
                        } else {
                            "HID Keyboard & Mouse active & discoverable — on Windows 11 go to Settings › Bluetooth & devices › Add device › Bluetooth and pick this phone."
                        },
                        NoticeTone.INFO
                    )
                    latestHidSnap = BluetoothHidController.currentStatus(this)
                    renderAll()
                }
            }

            if (!BluetoothHidController.hasConnectPermission(this) || !BluetoothHidController.hasAdvertisePermission(this)) {
                requestBluetoothHidPermissions { granted ->
                    if (granted) {
                        runPairSteps()
                    } else {
                        report("Bluetooth permission is required to pair your phone as a TV remote.", NoticeTone.ERROR)
                    }
                    renderAll()
                }
            } else {
                runPairSteps()
            }
        }

        // 5 & 6. Dynamic Sections Host (puts Available Nearby Devices on top while scanning or before a TV is paired)
        val deviceSectionsHost = column()
        body.addView(deviceSectionsHost, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP))

        val pairedSection = column()
        val pairedHeaderRow = row().apply {
            gravity = Gravity.CENTER_VERTICAL
        }
        val pairedSectionTitle = text("PAIRED TVS", 11, dim, bold = true).apply {
            letterSpacing = 0.08f
        }
        pairedHeaderRow.addView(pairedSectionTitle, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f))
        val devicesListHost = column()
        val refreshListBtn = textButton("Refresh") {
            BluetoothHidController.clearError()
            BluetoothHidController.ensureInitialized(this, autoConnectSaved = false)
            latestHidSnap = BluetoothHidController.currentStatus(this)
            renderAll()
        }.apply {
            textSize = 12f
            minHeight = px(36)
            minimumHeight = px(36)
        }
        pairedHeaderRow.addView(refreshListBtn, LinearLayout.LayoutParams(BridgeActivity.WRAP, BridgeActivity.WRAP))
        pairedSection.addView(pairedHeaderRow, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
            bottomMargin = px(6)
        })
        pairedSection.addView(devicesListHost, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
            bottomMargin = px(10)
        })

        val nearbySection = column()
        val nearbyHeaderRow = row().apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(sectionLabel("Available nearby devices"), LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f))
        }
        val scanActionBtn = textButton("Scan") {
            triggerNearbyScan()
        }.apply {
            textSize = 12f
            minHeight = px(36)
            minimumHeight = px(36)
            contentDescription = "Scan for available Bluetooth devices nearby"
        }
        nearbyHeaderRow.addView(scanActionBtn, LinearLayout.LayoutParams(BridgeActivity.WRAP, BridgeActivity.WRAP))
        nearbySection.addView(nearbyHeaderRow, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
            bottomMargin = px(6)
        })
        val nearbyListHost = column()
        nearbySection.addView(nearbyListHost, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
            bottomMargin = px(10)
        })

        var lastNearbyFirst: Boolean? = null

        // 7. Pairing Shortcuts (Discoverable mode for PC, Mac, iPhone, Samsung/LG/Android TV)
        val manualHeader = sectionLabel("Pairing shortcuts (TV, PC, Mac & Phone)")
        body.addView(manualHeader, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
            topMargin = px(2)
            bottomMargin = px(6)
        })
        val pairGridHost = column()
        val pairButtons = mutableListOf<android.widget.Button>()
        pairButtons += button("Make Phone Discoverable") { launchGuidedPairFlow(isRepair = false) }
        if (connection != null) {
            pairButtons += button("Open TV BT Settings") {
                tvTask({ ensureBluetoothEnabledAndOpenPairing(openAccessoryScreen = true) }) { opened ->
                    if (opened) {
                        report("Opened Bluetooth settings on TV — choose \"Add accessory\" / Pair and pick this phone.", NoticeTone.SUCCESS)
                    } else {
                        report("This TV ROM blocked remote Bluetooth settings launch — open Settings › Remotes & Accessories on your TV.", NoticeTone.INFO)
                    }
                }
            }
        }
        pairButtons += button("Phone BT Settings") {
            runCatching { startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS)) }
                .onFailure { report("Could not open Bluetooth settings on this device.", NoticeTone.ERROR) }
        }
        pairButtons += button("Reset HID Profile") {
            report("Resetting Android Bluetooth HID Keyboard & Mouse profile…", NoticeTone.WORKING)
            BluetoothHidController.resetHidProfile(this) { ok ->
                if (isFinishing || isDestroyed) return@resetHidProfile
                report(
                    if (ok) "Bluetooth HID Keyboard & Mouse profile is active and ready."
                    else "Could not activate HID profile. Close any other Bluetooth remote app and try again.",
                    if (ok) NoticeTone.SUCCESS else NoticeTone.ERROR
                )
                latestHidSnap = BluetoothHidController.currentStatus(this)
                renderAll()
            }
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

        // 8. Universal Compatibility & Windows 11 PC Pairing Tip Card
        val tipCard = outlinedCard(surfaceElevated, radius = 14, stroke = 1)
        tipCard.addView(text("Windows 11 PC, Mac, TV & Phone Pairing Guide", 12, accent, bold = true))
        tipCard.addView(
            text(
                "For Windows 11: 1) If you ever saw \"Unknown device\" or \"Connection failed\", remove this phone from Windows Bluetooth (and in Device Manager › View › Show hidden devices › Bluetooth), and unpair the PC in Phone BT Settings. 2) Confirm \"HID Profile: Active\" above, tap Make Phone Discoverable, keep this app open, and pair from Windows (Settings › Bluetooth & devices › Add device › Bluetooth).",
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

        renderAll = {
            val snap = latestHidSnap
            val disc = latestDiscoverySnap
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
            val isPairingNow = disc.pairingAddress != null || disc.pairingPrompt != null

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
                        "Grant Bluetooth permission so A4 TV Bridge can scan, pair, and connect directly as a fast TV remote."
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
                    val hostLabel = snap.hostName ?: snap.hostAddress ?: "Paired Device"
                    val profLabel = if (snap.selectedProfile == BtHostProfile.AUTO) {
                        "Auto · ${snap.activeProfile.shortLabel}"
                    } else {
                        snap.activeProfile.shortLabel
                    }
                    StatusStyle(
                        green, greenBg, greenStroke,
                        if (wifiOnline) "Dual Mode Active · BT HID + Wi-Fi ADB" else "Bluetooth Remote Active ($hostLabel)",
                        if (wifiOnline) "Fast BT HID connected to $hostLabel ($profLabel, ~10ms). Apps, Files, Mirror & Shell are live on Wi-Fi."
                        else "Universal Remote, Air Mouse & Keyboard live on $hostLabel ($profLabel). Works on any TV, PC, Mac or Phone."
                    )
                }
                isPairingNow -> {
                    val pName = disc.pairingPrompt?.deviceName ?: disc.pairingName ?: "Bluetooth Device"
                    StatusStyle(
                        accent, tint, accent,
                        "Pairing with $pName…",
                        "Confirm the pairing prompt or PIN below. A4 TV Bridge will connect automatically once paired."
                    )
                }
                snap.state == BtHidConnectionState.CONNECTING -> {
                    StatusStyle(
                        accent, tint, accent,
                        "Connecting to Bluetooth Device…",
                        "Establishing low-latency HID link (${snap.hostAddress ?: "paired device"}). Auto-retrying if needed…"
                    )
                }
                else -> {
                    StatusStyle(
                        accent, tint, accent,
                        if (wifiOnline) "Ready to Connect BT HID · Wi-Fi ADB Live" else "Ready to Pair Any Bluetooth Device",
                        when {
                            matchedTv != null -> "Tap Connect below to link ${matchedTv.name} for ~10ms input."
                            !tvBtInfo?.address.isNullOrBlank() -> "Detected your Wi-Fi TV’s Bluetooth address — tap Pair & Connect Directly below."
                            else -> "Scan Available Nearby Devices below to pair any TV, PC, Mac, Phone, or Tablet."
                        }
                    )
                }
            }
            statusDot.background = rounded(dotColor, 6)
            statusCard.background = card(bgColor, 16, outlined = false).apply {
                setStroke(px(1), strokeColor)
            }
            statusTitle.text = titleStr
            statusSubtitle.text = subStr
            val showHidBadge = enabled &&
                snap.state != BtHidConnectionState.UNSUPPORTED &&
                snap.state != BtHidConnectionState.PERMISSION_NEEDED &&
                snap.state != BtHidConnectionState.BLUETOOTH_OFF
            hidProfilePill.visibility = if (showHidBadge) View.VISIBLE else View.GONE
            if (showHidBadge) {
                if (snap.registered) {
                    hidProfilePill.text = "HID Keyboard & Mouse Profile: Active ✓"
                    hidProfilePill.setTextColor(green)
                    hidProfilePill.background = card(greenBg, 9, outlined = false).apply {
                        setStroke(px(1), greenStroke)
                    }
                } else {
                    hidProfilePill.text = "HID Keyboard & Mouse Profile: Initializing…"
                    hidProfilePill.setTextColor(orange)
                    hidProfilePill.background = card(warningBg, 9, outlined = false).apply {
                        setStroke(px(1), orange)
                    }
                }
            }

            // Sync Live Pairing / PIN / 6-Digit Passkey Card (only rebuild when pairing key changes so PIN EditText keeps focus)
            val prompt = disc.pairingPrompt
            val pairingKey = if (!isPairingNow) {
                null
            } else {
                "${disc.pairingAddress.orEmpty()}|${prompt?.variant?.name.orEmpty()}|${prompt?.passkey.orEmpty()}|${disc.pairingName.orEmpty()}"
            }
            if (pairingKey != lastPairingRenderKey) {
                lastPairingRenderKey = pairingKey
                pairingSlot.removeAllViews()
                if (isPairingNow) {
                    val targetName = prompt?.deviceName ?: disc.pairingName ?: disc.pairingAddress ?: "Bluetooth Device"
                    val targetAddr = prompt?.deviceAddress ?: disc.pairingAddress.orEmpty()
                    val pairCard = column().apply {
                        background = card(tint, 16, outlined = false).apply {
                            setStroke(px(1), accent)
                        }
                        setPadding(px(14), px(12), px(14), px(12))
                    }
                    val headRow = row().apply { gravity = Gravity.CENTER_VERTICAL }
                    headRow.addView(
                        text("Pairing with $targetName", 14, ink, bold = true),
                        LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f)
                    )
                    headRow.addView(
                        textButton("Cancel") {
                            BluetoothHidController.cancelActivePairing()
                        }.apply {
                            textSize = 12f
                            minHeight = px(32)
                            minimumHeight = px(32)
                        }
                    )
                    pairCard.addView(headRow)

                    when (prompt?.variant) {
                        BtPairingVariant.PIN_INPUT -> {
                            pairCard.addView(
                                text("This device requires a Bluetooth PIN. Enter the PIN shown on your TV or tap a common PIN below:", 12, muted).apply {
                                    setPadding(0, px(4), 0, px(8))
                                    setLineSpacing(px(2).toFloat(), 1f)
                                }
                            )
                            val pinField = input("Enter Pairing PIN (e.g. 0000 or 1234)").apply {
                                inputType = InputType.TYPE_CLASS_NUMBER
                                isSingleLine = true
                                setPadding(px(12), px(10), px(12), px(10))
                                contentDescription = "Bluetooth pairing PIN input"
                            }
                            pairCard.addView(pinField, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
                                bottomMargin = px(8)
                            })
                            val quickPinRow = row().apply { gravity = Gravity.CENTER_VERTICAL }
                            listOf("0000", "1234").forEach { preset ->
                                val chip = text(preset, 12, accent, bold = true).apply {
                                    background = interactiveBackground(card(surfaceElevated, 10, outlined = true), 10)
                                    setPadding(px(12), px(7), px(12), px(7))
                                    isClickable = true
                                    isFocusable = true
                                    contentDescription = "Fill PIN $preset"
                                    setOnClickListener {
                                        pinField.setText(preset)
                                        pinField.setSelection(preset.length)
                                    }
                                }
                                quickPinRow.addView(chip, LinearLayout.LayoutParams(BridgeActivity.WRAP, BridgeActivity.WRAP).apply {
                                    marginEnd = px(8)
                                })
                            }
                            val sendPinBtn = button("Send PIN", emphasis = true) {
                                val entered = pinField.text?.toString()?.trim().orEmpty()
                                if (entered.isEmpty()) {
                                    report("Enter the pairing PIN first.", NoticeTone.INFO)
                                } else {
                                    val sent = BluetoothHidController.submitPairingPin(this, targetAddr, entered)
                                    if (sent) {
                                        report("Sent PIN to $targetName…", NoticeTone.WORKING)
                                    } else {
                                        report("Could not send PIN to $targetName.", NoticeTone.ERROR)
                                    }
                                }
                            }
                            quickPinRow.addView(sendPinBtn, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f))
                            pairCard.addView(quickPinRow, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP))
                        }
                        BtPairingVariant.PASSKEY_CONFIRMATION, BtPairingVariant.DISPLAY_PASSKEY -> {
                            val code = prompt.passkey
                            if (!code.isNullOrBlank()) {
                                val codeBox = column().apply {
                                    background = card(surfaceElevated, 12, outlined = true)
                                    gravity = Gravity.CENTER_HORIZONTAL
                                    setPadding(px(12), px(10), px(12), px(10))
                                }
                                codeBox.addView(text("PAIRING CODE", 10, muted, bold = true))
                                codeBox.addView(text(formatPasskeyForDisplay(code), 24, accent, bold = true).apply {
                                    typeface = monoTypeface
                                    setPadding(0, px(2), 0, 0)
                                })
                                pairCard.addView(codeBox, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
                                    topMargin = px(8)
                                    bottomMargin = px(8)
                                })
                            }
                            val note = if (prompt.variant == BtPairingVariant.DISPLAY_PASSKEY) {
                                "Type this code on your TV if prompted, then confirm Pair. A4 TV Bridge will connect automatically."
                            } else {
                                "Confirm this code matches your TV, then tap Pair on Android's system popup and on your TV. A4 TV Bridge auto-connects right after."
                            }
                            pairCard.addView(text(note, 12, muted).apply {
                                setPadding(0, px(2), 0, 0)
                                setLineSpacing(px(2).toFloat(), 1f)
                            })
                        }
                        else -> {
                            pairCard.addView(
                                text(
                                    "Waiting for Bluetooth pairing confirmation… Tap Pair on Android's system popup (and confirm on your TV if shown). A4 TV Bridge will auto-connect the instant pairing completes.",
                                    12,
                                    muted
                                ).apply {
                                    setPadding(0, px(4), 0, 0)
                                    setLineSpacing(px(2).toFloat(), 1f)
                                }
                            )
                        }
                    }

                    pairingSlot.addView(pairCard, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
                        bottomMargin = px(10)
                    })
                }
            }

            // Sync Hero 1-Tap Action / Profile / Permission / Error Recovery slot
            heroSlot.removeAllViews()
            if (snap.state == BtHidConnectionState.CONNECTED) {
                if (connection == null) {
                    val openBtRemoteBtn = button("Open Bluetooth Remote & Air Mouse", emphasis = true) {
                        popup.dismiss()
                        show(Panel.REMOTE)
                    }
                    heroSlot.addView(openBtRemoteBtn, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
                        bottomMargin = px(8)
                    })
                }
                val hostAddr = snap.hostAddress
                if (!hostAddr.isNullOrBlank()) {
                    val hostLabel = snap.hostName ?: hostAddr
                    val profileDesc = if (snap.selectedProfile == BtHostProfile.AUTO) {
                        "Auto · ${snap.activeProfile.label}"
                    } else {
                        snap.activeProfile.label
                    }
                    val profileCard = row().apply {
                        background = interactiveBackground(card(surfaceElevated, 14, outlined = true), radius = 14)
                        minimumHeight = px(54)
                        setPadding(px(12), px(9), px(12), px(9))
                        isClickable = true
                        isFocusable = true
                        contentDescription = "Change Bluetooth Key Profile for $hostLabel"
                        val pCopy = column().apply {
                            addView(text("Device Key Profile", 13, ink, bold = true))
                            addView(text(profileDesc, 11, accent).apply {
                                setPadding(0, px(2), 0, 0)
                                isSingleLine = true
                                ellipsize = android.text.TextUtils.TruncateAt.END
                            })
                        }
                        addView(pCopy, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f).apply { marginEnd = px(8) })
                        addView(text("Switch ▾", 12, accent, bold = true).apply {
                            background = card(tint, 9, outlined = false).apply { setStroke(px(1), accent) }
                            setPadding(px(10), px(5), px(10), px(5))
                        })
                        setOnClickListener {
                            showBluetoothHostProfilePicker(hostAddr, hostLabel) {
                                latestHidSnap = BluetoothHidController.currentStatus(this@showBluetoothHidSheet)
                                renderAll()
                            }
                        }
                    }
                    heroSlot.addView(profileCard, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
                        bottomMargin = px(10)
                    })
                }
            } else if (snap.state == BtHidConnectionState.PERMISSION_NEEDED) {
                val grantBtn = button("Grant Bluetooth Permission", emphasis = true) {
                    requestBluetoothHidPermissions { granted ->
                        if (granted) {
                            BluetoothHidController.ensureInitialized(this, autoConnectSaved = true)
                            report("Bluetooth permission granted.", NoticeTone.SUCCESS)
                        } else {
                            report("Bluetooth permission denied — continuing over Wi-Fi ADB.", NoticeTone.INFO)
                        }
                        latestHidSnap = BluetoothHidController.currentStatus(this)
                        renderAll()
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
            } else if (enabled && snap.state == BtHidConnectionState.READY && !isPairingNow) {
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
                } else if (!tvBtInfo?.address.isNullOrBlank()) {
                    val tvLabel = tvBtInfo.name ?: tvTitle() ?: connection?.model ?: "Connected TV"
                    val directPairBtn = button("Pair & Connect $tvLabel Directly", emphasis = true) {
                        pairDeviceDirectly(tvBtInfo.address, tvLabel)
                    }
                    heroSlot.addView(directPairBtn, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
                        bottomMargin = px(10)
                    })
                } else {
                    val scanHeroBtn = button(
                        if (disc.scanning) "Stop Scanning Nearby Devices" else "Scan Available Bluetooth Devices",
                        emphasis = true
                    ) {
                        triggerNearbyScan()
                    }
                    heroSlot.addView(scanHeroBtn, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
                        bottomMargin = px(10)
                    })
                }
            }

            // Order sections so Available Nearby Devices is immediately visible when scanning or when no host is paired yet
            val controllablePaired = hosts.filter { host ->
                host.address.equals(snap.hostAddress, ignoreCase = true) ||
                    (matchedTv != null && host.address.equals(matchedTv.address, ignoreCase = true)) ||
                    host.address.equals(savedAddr, ignoreCase = true) ||
                    !isLikelyAudioOnlyBluetoothDevice(host.name, host.majorClass)
            }
            val hasControllablePaired = snap.state == BtHidConnectionState.CONNECTED || controllablePaired.isNotEmpty()
            pairedSectionTitle.text = "PAIRED DEVICES (TV, PC & PHONE)"
            val showNearbyFirst = disc.scanning || disc.devices.isNotEmpty() || !hasControllablePaired
            if (lastNearbyFirst != showNearbyFirst) {
                lastNearbyFirst = showNearbyFirst
                deviceSectionsHost.removeAllViews()
                if (showNearbyFirst) {
                    deviceSectionsHost.addView(nearbySection, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP))
                    deviceSectionsHost.addView(pairedSection, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP))
                } else {
                    deviceSectionsHost.addView(pairedSection, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP))
                    deviceSectionsHost.addView(nearbySection, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP))
                }
            }

            // Sync Paired Devices list (TVs, PCs, Macs, Phones, Tablets all first-class)
            devicesListHost.removeAllViews()
            if (!BluetoothHidController.isSupported()) {
                devicesListHost.addView(text("Not available on this Android version.", 12, muted))
            } else if (!BluetoothHidController.hasConnectPermission(this)) {
                devicesListHost.addView(
                    text("Grant Bluetooth permission above to list your paired devices.", 12, muted).apply {
                        setPadding(px(4), px(4), px(4), px(4))
                    }
                )
            } else if (hosts.isEmpty()) {
                val emptyCard = outlinedCard(surfaceElevated, radius = 14, stroke = 1)
                emptyCard.addView(text("No paired Bluetooth devices yet.", 13, ink, bold = true))
                emptyCard.addView(
                    text(
                        "Tap Scan in Available Nearby Devices to pair any TV, PC, Mac, Phone, or Tablet directly inside this app.",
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
                        .thenByDescending { !isLikelyAudioOnlyBluetoothDevice(it.name, it.majorClass) }
                        .thenByDescending { it.category == BtDeviceCategory.TV }
                        .thenByDescending { it.category == BtDeviceCategory.PC || it.category == BtDeviceCategory.MAC }
                        .thenByDescending { it.category == BtDeviceCategory.PHONE_TABLET }
                        .thenBy { it.name.lowercase() }
                )

                val primaryHosts = ordered.filter { host ->
                    host.address.equals(snap.hostAddress, ignoreCase = true) ||
                        (matchedTv != null && host.address.equals(matchedTv.address, ignoreCase = true)) ||
                        host.address.equals(savedAddr, ignoreCase = true) ||
                        !isLikelyAudioOnlyBluetoothDevice(host.name, host.majorClass)
                }.ifEmpty { ordered.take(4) }

                val otherHosts = ordered.filterNot { h -> primaryHosts.any { it.address == h.address } }

                fun addHostRow(host: BtPairedHost, addBottomGap: Boolean) {
                    val isConnected = snap.state == BtHidConnectionState.CONNECTED && snap.hostAddress.equals(host.address, ignoreCase = true)
                    val isConnecting = snap.state == BtHidConnectionState.CONNECTING && snap.hostAddress.equals(host.address, ignoreCase = true)
                    val isThisTv = !tvBtInfo?.address.isNullOrBlank() && host.address.equals(tvBtInfo.address, ignoreCase = true)
                    val isSaved = savedAddr.equals(host.address, ignoreCase = true)
                    val hostGlyph = if (host.category == BtDeviceCategory.TV || isThisTv) Mark.TV else Mark.BLUETOOTH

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
                            Glyph(this@showBluetoothHidSheet, hostGlyph, if (isConnected) green else accent, 16),
                            FrameLayout.LayoutParams(px(18), px(18), Gravity.CENTER)
                        )
                    }
                    itemRow.addView(iconBadge, LinearLayout.LayoutParams(px(34), px(34)).apply { marginEnd = px(10) })

                    val metaCol = column().apply {
                        addView(text(host.name, 14, ink, bold = true).apply {
                            isSingleLine = true
                            ellipsize = android.text.TextUtils.TruncateAt.END
                        })
                        val typeTag = if (host.category != BtDeviceCategory.OTHER) " · ${host.category.badge}" else ""
                        val sub = when {
                            isConnected -> "Connected · ${snap.activeProfile.shortLabel} Profile"
                            isConnecting -> "Connecting…"
                            isThisTv -> "${host.address} · This TV"
                            isSaved -> "${host.address}$typeTag · Last Used"
                            else -> "${host.address}$typeTag"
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
                                remoteSyncedText = ""
                                remoteSyncedHostKey = ""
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
                        if (showOtherPaired) "Hide audio & other paired devices (${otherHosts.size}) ▴"
                        else "Audio & other paired devices (${otherHosts.size}) ▾"
                    ) {
                        showOtherPaired = !showOtherPaired
                        renderAll()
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

            // Sync Available Nearby Bluetooth Devices Section
            scanActionBtn.text = if (disc.scanning) "Stop" else "Scan"
            scanActionBtn.isEnabled = BluetoothHidController.isSupported() &&
                snap.state != BtHidConnectionState.BLUETOOTH_OFF &&
                snap.state != BtHidConnectionState.UNSUPPORTED
            nearbyListHost.removeAllViews()

            if (!BluetoothHidController.isSupported() || snap.state == BtHidConnectionState.BLUETOOTH_OFF) {
                nearbyListHost.addView(
                    text("Turn on Bluetooth above to scan and pair nearby devices directly.", 12, muted).apply {
                        setPadding(px(4), px(2), px(4), px(2))
                    }
                )
            } else if (!BluetoothHidController.hasScanPermission(this) || !BluetoothHidController.hasConnectPermission(this)) {
                val permCard = outlinedCard(surfaceElevated, radius = 14, stroke = 1)
                permCard.addView(text("Pair First-Time TVs Directly In-App", 13, ink, bold = true))
                permCard.addView(
                    text("Allow nearby Bluetooth scanning to list available TVs and pair without opening Phone Settings.", 12, muted).apply {
                        setPadding(0, px(4), 0, px(10))
                        setLineSpacing(px(2).toFloat(), 1f)
                    }
                )
                permCard.addView(button("Scan Nearby Bluetooth Devices") { triggerNearbyScan() })
                nearbyListHost.addView(permCard, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP))
            } else {
                if (disc.scanning) {
                    val scanBanner = row().apply {
                        background = card(tint, 12, outlined = false).apply { setStroke(px(1), accent) }
                        setPadding(px(12), px(9), px(12), px(9))
                        gravity = Gravity.CENTER_VERTICAL
                    }
                    scanBanner.addView(
                        text("Scanning nearby Bluetooth devices…", 12, accent, bold = true),
                        LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f)
                    )
                    scanBanner.addView(
                        text("${disc.devices.size} found", 11, muted).apply { typeface = monoTypeface }
                    )
                    nearbyListHost.addView(scanBanner, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
                        bottomMargin = px(8)
                    })
                }

                if (!disc.statusNote.isNullOrBlank()) {
                    val noteCard = outlinedCard(surfaceElevated, radius = 12, stroke = 1)
                    noteCard.addView(text(disc.statusNote, 12, muted).apply {
                        setLineSpacing(px(2).toFloat(), 1f)
                    })
                    if (!disc.scanning && BluetoothHidController.isLocationOffForScan(this)) {
                        noteCard.addView(
                            button("Turn On Location") {
                                runCatching { startActivity(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)) }
                                    .onFailure { report("Open your phone's quick settings to turn on Location.", NoticeTone.INFO) }
                            },
                            LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
                                topMargin = px(8)
                            }
                        )
                    }
                    nearbyListHost.addView(noteCard, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
                        bottomMargin = px(8)
                    })
                }

                val pairedAddrs = hosts.map { it.address.uppercase() }.toSet()
                val unpairedFound = sortDiscoveredBluetoothDevices(
                    devices = disc.devices.filterNot { it.address.uppercase() in pairedAddrs },
                    tvBtAddress = tvBtInfo?.address,
                    tvBtName = tvBtInfo?.name ?: tvTitle() ?: connection?.model
                )

                if (unpairedFound.isEmpty() && !disc.scanning) {
                    val idleCard = outlinedCard(surfaceElevated, radius = 14, stroke = 1)
                    idleCard.addView(
                        text(
                            "Tap Scan to discover nearby TVs, PCs, Macs, Phones, or Tablets and pair directly here. Keep the target device’s Bluetooth settings screen open so it is discoverable.",
                            12,
                            muted
                        ).apply {
                            setLineSpacing(px(2).toFloat(), 1f)
                        }
                    )
                    nearbyListHost.addView(idleCard, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP))
                } else if (unpairedFound.isNotEmpty()) {
                    val primaryNearby = unpairedFound.filter { dev ->
                        (!tvBtInfo?.address.isNullOrBlank() && dev.address.equals(tvBtInfo.address, ignoreCase = true)) ||
                            dev.isTvLikely ||
                            dev.category != BtDeviceCategory.OTHER ||
                            !dev.name.equals(dev.address, ignoreCase = true)
                    }.take(10).ifEmpty { unpairedFound.take(4) }

                    val otherNearby = unpairedFound.filterNot { d -> primaryNearby.any { it.address == d.address } }

                    fun addNearbyRow(dev: BtDiscoveredDevice, addBottomGap: Boolean) {
                        val isThisTv = !tvBtInfo?.address.isNullOrBlank() && dev.address.equals(tvBtInfo.address, ignoreCase = true)
                        val isBondingThis = disc.pairingAddress.equals(dev.address, ignoreCase = true)

                        val itemRow = row().apply {
                            background = card(if (isThisTv || isBondingThis) tint else field, 14, outlined = false).apply {
                                setStroke(px(1), if (isThisTv || isBondingThis) accent else edge)
                            }
                            minimumHeight = px(56)
                            setPadding(px(12), px(9), px(10), px(9))
                        }
                        val iconBadge = FrameLayout(this).apply {
                            background = card(tint, 10, outlined = false).apply {
                                setStroke(px(1), accent)
                            }
                            addView(
                                Glyph(this@showBluetoothHidSheet, if (dev.isTvLikely || isThisTv || dev.category == BtDeviceCategory.TV) Mark.TV else Mark.BLUETOOTH, accent, 16),
                                FrameLayout.LayoutParams(px(18), px(18), Gravity.CENTER)
                            )
                        }
                        itemRow.addView(iconBadge, LinearLayout.LayoutParams(px(34), px(34)).apply { marginEnd = px(10) })

                        val metaCol = column().apply {
                            addView(text(dev.name, 14, ink, bold = true).apply {
                                isSingleLine = true
                                ellipsize = android.text.TextUtils.TruncateAt.END
                            })
                            val strength = rssiStrengthLabel(dev.rssi)
                            val catLabel = when {
                                isThisTv -> "This TV"
                                dev.category != BtDeviceCategory.OTHER -> dev.category.badge
                                dev.isTvLikely -> "TV"
                                else -> null
                            }
                            val sub = buildString {
                                append(dev.address)
                                when {
                                    isBondingThis -> append(" · Pairing…")
                                    catLabel != null && strength != null -> append(" · $catLabel · $strength")
                                    catLabel != null -> append(" · $catLabel")
                                    strength != null -> append(" · $strength")
                                }
                            }
                            addView(text(sub, 11, if (isThisTv || isBondingThis) accent else muted).apply {
                                typeface = monoTypeface
                                setPadding(0, px(2), 0, 0)
                                isSingleLine = true
                                ellipsize = android.text.TextUtils.TruncateAt.END
                            })
                        }
                        itemRow.addView(metaCol, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f).apply { marginEnd = px(8) })

                        val pairPill = text(
                            if (isBondingThis) "Pairing…" else "Pair",
                            12,
                            if (isBondingThis) muted else onAccent,
                            bold = true
                        ).apply {
                            background = interactiveBackground(
                                if (isBondingThis) card(surfaceElevated, 10, outlined = true) else card(accentStrong, 10, outlined = false),
                                radius = 10
                            )
                            gravity = Gravity.CENTER
                            minHeight = px(40)
                            minimumHeight = px(40)
                            setPadding(px(12), px(6), px(12), px(6))
                            isClickable = !isBondingThis
                            isFocusable = !isBondingThis
                            contentDescription = "Pair and connect Bluetooth HID to ${dev.name}"
                            setOnClickListener {
                                if (dev.category == BtDeviceCategory.PC || dev.category == BtDeviceCategory.MAC) {
                                    val pairFromPc: () -> Unit = { launchGuidedPairFlow(isRepair = false) }
                                    val pairDirect: () -> Unit = { pairDeviceDirectly(dev.address, dev.name) }
                                    choose(
                                        "Pair with ${dev.name}",
                                        listOf(
                                            "Pair from Windows / Mac (Recommended)\nMakes this phone discoverable as a Bluetooth Keyboard & Mouse so you add it cleanly from PC/Mac Bluetooth Settings" to pairFromPc,
                                            "Direct Pair from Phone\nInitiates pairing directly from this phone to ${dev.name}" to pairDirect
                                        )
                                    )
                                } else {
                                    pairDeviceDirectly(dev.address, dev.name)
                                }
                            }
                        }
                        itemRow.addView(pairPill, LinearLayout.LayoutParams(BridgeActivity.WRAP, BridgeActivity.WRAP))
                        nearbyListHost.addView(itemRow, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
                            if (addBottomGap) bottomMargin = px(7)
                        })
                    }

                    primaryNearby.forEachIndexed { idx, dev ->
                        addNearbyRow(dev, addBottomGap = idx < primaryNearby.lastIndex || otherNearby.isNotEmpty())
                    }

                    if (otherNearby.isNotEmpty()) {
                        val toggleNearby = textButton(
                            if (showOtherNearby) "Hide other nearby devices (${otherNearby.size}) ▴"
                            else "Other nearby devices (${otherNearby.size}) ▾"
                        ) {
                            showOtherNearby = !showOtherNearby
                            renderAll()
                        }.apply {
                            textSize = 12f
                            setTextColor(muted)
                            contentDescription = "Toggle other nearby Bluetooth devices"
                        }
                        nearbyListHost.addView(toggleNearby, LinearLayout.LayoutParams(BridgeActivity.WRAP, BridgeActivity.WRAP).apply {
                            bottomMargin = if (showOtherNearby) px(6) else 0
                        })
                        if (showOtherNearby) {
                            otherNearby.forEachIndexed { idx, dev ->
                                addNearbyRow(dev, addBottomGap = idx < otherNearby.lastIndex)
                            }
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
            latestHidSnap = BluetoothHidController.currentStatus(this)
            renderAll()
        }

        val statusListener: (BtHidStatusSnapshot) -> Unit = { nextSnap ->
            runOnUiThread {
                latestHidSnap = nextSnap
                if (popup.isShowing && !isFinishing && !isDestroyed) {
                    renderAll()
                }
            }
        }

        val discoveryListener: (BtDiscoverySnapshot) -> Unit = { nextDisc ->
            runOnUiThread {
                latestDiscoverySnap = nextDisc
                if (popup.isShowing && !isFinishing && !isDestroyed) {
                    renderAll()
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
                        renderAll()
                    }
                }
            }
        }
        BluetoothHidController.addListener(statusListener)
        BluetoothHidController.addDiscoveryListener(discoveryListener)
        renderAll()

        popup.setOnDismissListener {
            BluetoothHidController.removeListener(statusListener)
            BluetoothHidController.removeDiscoveryListener(discoveryListener)
            BluetoothHidController.stopDiscovery(this)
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
