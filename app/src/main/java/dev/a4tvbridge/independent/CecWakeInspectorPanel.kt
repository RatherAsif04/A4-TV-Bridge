package dev.a4tvbridge.independent

import android.view.Gravity
import android.widget.LinearLayout

internal data class CecBusDevice(
    val logicalType: String,
    val osdName: String,
    val physicalAddress: String
)

internal data class WakeLockEntry(
    val lockType: String,
    val tag: String,
    val packageName: String,
    val isBlocked: Boolean
)

internal data class CecAndWakeSnapshot(
    val lastWakeReason: String,
    val lastSleepReason: String,
    val cecMasterEnabled: Boolean,
    val cecAutoWakeEnabled: Boolean,
    val cecAutoDeviceOffEnabled: Boolean,
    val cecVolumeControlEnabled: Boolean,
    val cecBusDevices: List<CecBusDevice>,
    val activeWakeLocks: List<WakeLockEntry>,
    val blockedWakeLockPackages: Set<String>
)

internal fun parseCecAndWakeSnapshot(rawOutput: String): CecAndWakeSnapshot {
    var lastWake = "Normal Power / Remote Key"
    var lastSleep = "Idle Timeout / Remote Standby"
    var cecMaster = true
    var cecAutoWake = true
    var cecAutoOff = true
    var cecVolume = true
    val busDevices = mutableListOf<CecBusDevice>()
    val rawWakeLocks = mutableListOf<Triple<String, String, String>>()
    val blockedPkgs = linkedSetOf<String>()

    val pkgRegex = Regex("""([a-zA-Z][a-zA-Z0-9_]*(?:\.[a-zA-Z0-9_]+)+)""")
    var section = ""

    for (rawLine in rawOutput.lineSequence()) {
        val line = rawLine.trim()
        if (line.isEmpty()) continue
        when (line) {
            "__power" -> { section = "power"; continue }
            "__cec_settings" -> { section = "cec_settings"; continue }
            "__hdmi_control" -> { section = "hdmi_control"; continue }
            "__wakelock_appops" -> { section = "wakelock_appops"; continue }
        }
        when (section) {
            "power" -> {
                when {
                    line.contains("mLastWakeReason=", ignoreCase = true) ||
                        line.contains("lastWakeReason=", ignoreCase = true) -> {
                        lastWake = line.substringAfter("=").trim().ifBlank { lastWake }
                    }
                    line.contains("mLastSleepReason=", ignoreCase = true) ||
                        line.contains("lastSleepReason=", ignoreCase = true) -> {
                        lastSleep = line.substringAfter("=").trim().ifBlank { lastSleep }
                    }
                    line.contains("_WAKE_LOCK", ignoreCase = true) -> {
                        val lockType = line.substringBefore("'").trim().split(Regex("\\s+")).firstOrNull() ?: "WAKE_LOCK"
                        val tag = Regex("""'([^']+)'""").find(line)?.groupValues?.get(1) ?: "WakeLock"
                        val pkg = pkgRegex.findAll(line).lastOrNull()?.groupValues?.get(1)
                            ?: if (tag.contains('.')) tag.substringBefore(':') else "android.system"
                        rawWakeLocks.add(Triple(lockType, tag, pkg))
                    }
                }
            }
            "cec_settings" -> {
                val k = line.substringBefore('=').trim()
                val v = line.substringAfter('=', "").trim()
                val on = v != "0" && !v.equals("false", ignoreCase = true) && !v.equals("null", ignoreCase = true)
                when (k) {
                    "hdmi_control_enabled" -> cecMaster = if (v == "null" || v.isEmpty()) true else on
                    "hdmi_control_auto_wakeup_enabled" -> cecAutoWake = if (v == "null" || v.isEmpty()) true else on
                    "hdmi_control_auto_device_off_enabled" -> cecAutoOff = if (v == "null" || v.isEmpty()) true else on
                    "hdmi_control_volume_control_enabled" -> cecVolume = if (v == "null" || v.isEmpty()) true else on
                }
            }
            "hdmi_control" -> {
                if (line.contains("logical_address", ignoreCase = true) ||
                    line.contains("display_name", ignoreCase = true) ||
                    line.contains("device_type", ignoreCase = true) ||
                    line.contains("physical_address", ignoreCase = true)
                ) {
                    val rawOsd = Regex("""(?:display_name|osd_name)[:=]\s*([A-Za-z0-9 _.-]+)""", RegexOption.IGNORE_CASE)
                        .find(line)?.groupValues?.get(1)?.trim().orEmpty()
                    val osd = rawOsd
                        .replace(Regex("""\s+(?:physical_address|logical_address|device_type|vendor_id|addr)$""", RegexOption.IGNORE_CASE), "")
                        .trim()
                        .ifBlank { "HDMI-CEC Device" }
                    val phys = Regex("""(?:physical_address|addr)[:=]\s*(0x[0-9a-fA-F]+|\d+\.\d+\.\d+\.\d+)""", RegexOption.IGNORE_CASE)
                        .find(line)?.groupValues?.get(1)?.trim() ?: "HDMI Bus"
                    val type = when {
                        line.contains("audio", ignoreCase = true) || osd.contains("bar", ignoreCase = true) -> "Audio / Soundbar"
                        line.contains("playback", ignoreCase = true) -> "Playback Device"
                        line.contains("tv", ignoreCase = true) -> "TV Display"
                        else -> "CEC Device"
                    }
                    if (busDevices.none { it.osdName == osd && it.physicalAddress == phys }) {
                        busDevices.add(CecBusDevice(type, osd, phys))
                    }
                }
            }
            "wakelock_appops" -> {
                pkgRegex.find(line)?.groupValues?.get(1)?.let { blockedPkgs.add(it) }
            }
        }
    }

    val wakeLocks = rawWakeLocks.map { (type, tag, pkg) ->
        WakeLockEntry(
            lockType = type,
            tag = tag,
            packageName = pkg,
            isBlocked = pkg in blockedPkgs
        )
    }.distinctBy { "${it.packageName}:${it.tag}" }

    return CecAndWakeSnapshot(
        lastWakeReason = humanizeWakeReason(lastWake),
        lastSleepReason = humanizeWakeReason(lastSleep),
        cecMasterEnabled = cecMaster,
        cecAutoWakeEnabled = cecAutoWake,
        cecAutoDeviceOffEnabled = cecAutoOff,
        cecVolumeControlEnabled = cecVolume,
        cecBusDevices = busDevices,
        activeWakeLocks = wakeLocks,
        blockedWakeLockPackages = blockedPkgs
    )
}

internal fun humanizeWakeReason(raw: String): String {
    val clean = raw.trim()
    return when {
        clean.contains("HDMI", ignoreCase = true) -> "HDMI-CEC Signal ($clean)"
        clean.contains("APPLICATION", ignoreCase = true) -> "Background TV App ($clean)"
        clean.contains("POWER", ignoreCase = true) -> "Physical Power Button ($clean)"
        clean.contains("WAKE_KEY", ignoreCase = true) -> "Remote Control Wake Key ($clean)"
        clean.contains("TIMEOUT", ignoreCase = true) -> "Screen Idle Timeout ($clean)"
        else -> clean
    }
}

internal fun TvConnection.readCecAndWakeSnapshot(): CecAndWakeSnapshot {
    val raw = command("""
        echo __power
        dumpsys power 2>/dev/null | grep -iE 'LastWakeReason|LastSleepReason|_WAKE_LOCK' | head -n 55 || true
        echo __cec_settings
        echo "hdmi_control_enabled=$(settings get global hdmi_control_enabled 2>/dev/null)"
        echo "hdmi_control_auto_wakeup_enabled=$(settings get global hdmi_control_auto_wakeup_enabled 2>/dev/null)"
        echo "hdmi_control_auto_device_off_enabled=$(settings get global hdmi_control_auto_device_off_enabled 2>/dev/null)"
        echo "hdmi_control_volume_control_enabled=$(settings get global hdmi_control_volume_control_enabled 2>/dev/null)"
        echo __hdmi_control
        dumpsys hdmi_control 2>/dev/null | grep -iE 'display_name|osd_name|physical_address|device_type' | head -n 30 || true
        echo __wakelock_appops
        appops query-op WAKE_LOCK ignore 2>/dev/null || true
        appops query-op WAKE_LOCK deny 2>/dev/null || true
    """.trimIndent()).text
    return parseCecAndWakeSnapshot(raw)
}

internal fun TvConnection.setCecFlag(settingKey: String, enabled: Boolean) {
    require(
        settingKey in setOf(
            "hdmi_control_enabled",
            "hdmi_control_auto_wakeup_enabled",
            "hdmi_control_auto_device_off_enabled",
            "hdmi_control_volume_control_enabled"
        )
    ) { "Unsupported HDMI-CEC setting key." }
    command("settings put global $settingKey ${if (enabled) 1 else 0}")
}

internal fun TvConnection.setPackageWakeLockBlocked(packageName: String, blocked: Boolean) {
    val id = packageId(packageName)
    val mode = if (blocked) "ignore" else "allow"
    command("appops set $id WAKE_LOCK $mode")
}

internal fun BridgeActivity.cecWakeInspectorPage() {
    val owner = content
    enablePullToRefresh { refresh() }
    pageHeader(
        "HDMI-CEC & WakeLock Inspector",
        "Find out why your TV turned on by itself, tune HDMI-CEC wake/sleep flags & block standby-draining WakeLocks"
    )

    val host = column()
    host.addView(text("Inspecting HDMI-CEC bus, wake history & active WakeLocks…", 13, muted).apply {
        setPadding(px(4), px(6), px(4), px(6))
    })
    content.addView(host)

    fun loadState() {
        tvTask({ readCecAndWakeSnapshot() }) { snap ->
            if (content !== owner) return@tvTask
            host.removeAllViews()

            // 1. "Why Did My TV Turn On?" Hero Card
            val hero = outlinedCard(field, radius = 18, stroke = 1)
            hero.addView(text("Why Did My TV Wake Up?", 16, bold = true))
            hero.addView(text("Last Wake Reason: ${snap.lastWakeReason}", 13, accent, bold = true).apply {
                setPadding(0, px(6), 0, px(2))
            })
            hero.addView(text("Last Sleep Reason: ${snap.lastSleepReason}", 12, muted).apply {
                setPadding(0, 0, 0, px(10))
            })
            hero.addView(text(
                "Tip: If your TV turns on randomly at night, disable \"CEC Auto-Wake TV\" below or block rogue app WakeLocks.",
                11,
                muted
            ))
            host.addView(hero, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
                bottomMargin = px(12)
            })

            // 2. Granular HDMI-CEC Controls
            host.addView(sectionLabel("HDMI-CEC Power & Audio Rules"),
                LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(6) })

            val cecToggles = listOf(
                Triple(
                    "HDMI-CEC Master Control",
                    "Allow HDMI devices & soundbars to communicate with the TV",
                    "hdmi_control_enabled" to snap.cecMasterEnabled
                ),
                Triple(
                    "CEC Auto-Wake TV (One-Touch Play)",
                    "Turn OFF to stop consoles/boxes from waking the TV by themselves",
                    "hdmi_control_auto_wakeup_enabled" to snap.cecAutoWakeEnabled
                ),
                Triple(
                    "CEC Auto-Standby Linked Devices",
                    "Put HDMI devices & soundbars to sleep when the TV turns off",
                    "hdmi_control_auto_device_off_enabled" to snap.cecAutoDeviceOffEnabled
                ),
                Triple(
                    "CEC Soundbar / AVR Volume Control",
                    "Forward TV remote volume keys over HDMI-CEC / eARC",
                    "hdmi_control_volume_control_enabled" to snap.cecVolumeControlEnabled
                )
            )

            cecToggles.forEach { (title, desc, pair) ->
                val (key, enabled) = pair
                val card = outlinedCard(surfaceElevated, radius = 16, stroke = 1)
                val rowView = row().apply {
                    gravity = Gravity.CENTER_VERTICAL
                    val col = column().apply {
                        addView(text(title, 14, bold = true))
                        addView(text(desc, 11, muted).apply { setPadding(0, px(2), 0, 0) })
                    }
                    addView(col, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f).apply { marginEnd = px(8) })
                    addView(button(if (enabled) "ON" else "OFF", emphasis = enabled) {
                        tvTask({ setCecFlag(key, !enabled) }) {
                            report("$title set to ${if (!enabled) "ON" else "OFF"}.", NoticeTone.SUCCESS)
                            loadState()
                        }
                    }, LinearLayout.LayoutParams(BridgeActivity.WRAP, BridgeActivity.WRAP))
                }
                card.addView(rowView)
                host.addView(card, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
                    bottomMargin = px(8)
                })
            }

            // 3. Connected HDMI-CEC Bus Devices
            if (snap.cecBusDevices.isNotEmpty()) {
                host.addView(sectionLabel("Detected HDMI-CEC Bus Devices (${snap.cecBusDevices.size})"),
                    LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { topMargin = px(6); bottomMargin = px(6) })
                snap.cecBusDevices.forEach { dev ->
                    val devCard = outlinedCard(surfaceElevated, radius = 14, stroke = 1)
                    devCard.addView(text("${dev.osdName} · ${dev.logicalType}", 14, bold = true))
                    devCard.addView(text("Physical Bus Address: ${dev.physicalAddress}", 11, muted).apply {
                        typeface = monoTypeface
                        setPadding(0, px(2), 0, 0)
                    })
                    host.addView(devCard, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
                        bottomMargin = px(6)
                    })
                }
            }

            // 4. WakeLock & Standby Drain Blocker
            host.addView(sectionLabel("WakeLock & Standby Drain Blocker (${snap.activeWakeLocks.size} active)"),
                LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { topMargin = px(8); bottomMargin = px(6) })

            if (snap.activeWakeLocks.isEmpty()) {
                host.addView(outlinedCard(surfaceElevated, radius = 14, stroke = 1).apply {
                    addView(text("No active CPU or Screen WakeLocks holding the TV awake right now.", 12, muted))
                })
            } else {
                snap.activeWakeLocks.forEach { wl ->
                    val card = outlinedCard(surfaceElevated, radius = 16, stroke = 1)
                    val top = row().apply {
                        gravity = Gravity.CENTER_VERTICAL
                        addView(text(displayName(wl.packageName), 14, bold = true),
                            LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f))
                        val statusText = if (wl.isBlocked) "BLOCKED" else wl.lockType
                        val statusTone = if (wl.isBlocked) successInk else orange
                        addView(text(statusText, 10, statusTone, bold = true).apply {
                            background = card(if (wl.isBlocked) greenBg else warningBg, 8, outlined = false)
                            setPadding(px(8), px(3), px(8), px(3))
                        })
                    }
                    card.addView(top)
                    card.addView(text("${wl.packageName} · Tag: ${wl.tag}", 11, muted).apply {
                        typeface = monoTypeface
                        setPadding(0, px(3), 0, px(8))
                    })

                    val isCore = wl.packageName == "android.system" || isCoreProtectedPackage(wl.packageName)
                    val btnLabel = when {
                        isCore -> "System Core WakeLock"
                        wl.isBlocked -> "Allow WakeLock"
                        else -> "Block Standby WakeLock"
                    }
                    card.addView(button(btnLabel, emphasis = !wl.isBlocked && !isCore) {
                        if (isCore) {
                            report("Core Android TV system WakeLocks are protected.", NoticeTone.INFO)
                            return@button
                        }
                        val nextBlocked = !wl.isBlocked
                        tvTask({ setPackageWakeLockBlocked(wl.packageName, nextBlocked) }) {
                            report(
                                if (nextBlocked) "Blocked WakeLock for ${displayName(wl.packageName)}."
                                else "Allowed WakeLock for ${displayName(wl.packageName)}.",
                                NoticeTone.SUCCESS
                            )
                            loadState()
                        }
                    })
                    host.addView(card, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
                        bottomMargin = px(8)
                    })
                }
            }
        }
    }

    loadState()
}
