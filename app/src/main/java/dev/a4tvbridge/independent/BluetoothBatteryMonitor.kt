package dev.a4tvbridge.independent

import android.view.Gravity
import android.widget.LinearLayout

internal data class BluetoothBatteryItem(
    val name: String,
    val address: String,
    val deviceType: String,
    val batteryPercent: Int
) {
    val isLowBattery: Boolean get() = batteryPercent in 0..20
}

internal fun parseBluetoothBatteryLevels(rawOutput: String): List<BluetoothBatteryItem> {
    val results = linkedMapOf<String, BluetoothBatteryItem>()
    val macRegex = Regex("""([0-9A-Fa-f]{2}(?::[0-9A-Fa-f]{2}){5})""")
    val pctRegex = Regex("""(?:Battery(?:\s+Level)?|batteryPercent|mBatteryLevel|capacity)\s*[:=]\s*(\d{1,3})%?""", RegexOption.IGNORE_CASE)

    var lastMac = ""
    var lastName = ""

    for (rawLine in rawOutput.lineSequence()) {
        val line = rawLine.trim()
        if (line.isEmpty()) continue

        val macMatch = macRegex.find(line)
        if (macMatch != null) {
            lastMac = macMatch.groupValues[1].uppercase()
            val afterMac = line.substringAfter(macMatch.value).trim(' ', '(', ')', '-', ':')
            val beforeMac = line.substringBefore(macMatch.value).trim(' ', '(', ')', '-', ':')
            val candidateName = when {
                afterMac.isNotBlank() && !afterMac.contains('=') -> afterMac
                beforeMac.isNotBlank() && !beforeMac.contains('=') -> beforeMac
                else -> lastName
            }
            if (candidateName.isNotBlank()) lastName = candidateName
        }

        val nameAttr = Regex("""(?:name|DeviceName|mName)\s*[:=]\s*([A-Za-z0-9 _+.-]{2,48})""", RegexOption.IGNORE_CASE).find(line)
        if (nameAttr != null) {
            lastName = nameAttr.groupValues[1].trim()
        }

        val pctMatch = pctRegex.find(line)
        if (pctMatch != null) {
            val pct = pctMatch.groupValues[1].toIntOrNull() ?: continue
            if (pct !in 1..100) continue
            val key = lastMac.ifBlank { lastName.ifBlank { "BT-${results.size + 1}" } }
            val resolvedName = lastName.ifBlank {
                when {
                    line.contains("remote", true) -> "TV Voice Remote"
                    line.contains("controller", true) || line.contains("gamepad", true) -> "Wireless Controller"
                    else -> "Bluetooth Accessory ($key)"
                }
            }
            val kind = classifyAccessoryType(resolvedName)
            results[key] = BluetoothBatteryItem(
                name = resolvedName,
                address = lastMac.ifBlank { "Bluetooth GATT" },
                deviceType = kind,
                batteryPercent = pct
            )
        }
    }

    return results.values.sortedBy { it.batteryPercent }
}

private fun classifyAccessoryType(name: String): String {
    val lower = name.lowercase()
    return when {
        lower.contains("remote") || lower.contains("rc") || lower.contains("voice") -> "TV Remote Control"
        lower.contains("controller") || lower.contains("gamepad") || lower.contains("xbox") ||
            lower.contains("dualshock") || lower.contains("dualsense") || lower.contains("8bitdo") -> "Gamepad / Controller"
        lower.contains("airpods") || lower.contains("buds") || lower.contains("xm") ||
            lower.contains("bose") || lower.contains("headphone") || lower.contains("soundbar") -> "Audio / Headphones"
        else -> "Bluetooth Accessory"
    }
}

internal fun TvConnection.readBluetoothBatteryLevels(): List<BluetoothBatteryItem> {
    val raw = command("""
        dumpsys bluetooth_manager 2>/dev/null | grep -iE 'Bonded devices -|([0-9A-Fa-f]{2}:){5}[0-9A-Fa-f]{2}|battery|mBatteryLevel|DeviceName' | head -n 90 || true
        for p in /sys/class/power_supply/*; do
            if [ -f "${'$'}p/capacity" ]; then
                echo "DeviceName=${'$'}(basename "${'$'}p") capacity=${'$'}(cat "${'$'}p/capacity" 2>/dev/null)"
            fi
        done
    """.trimIndent()).text
    return parseBluetoothBatteryLevels(raw)
}

internal fun BridgeActivity.showBluetoothBatterySheet() {
    showSheet("Bluetooth Remote, Gamepad & Audio Battery") { popup, frame ->
        val body = column()
        val host = column()
        host.addView(text("Reading Bluetooth GATT battery telemetry from TV…", 13, muted).apply {
            setPadding(px(4), px(6), px(4), px(6))
        })
        body.addView(host)

        fun loadBatteries() {
            tvTask({
                val batteries = readBluetoothBatteryLevels()
                val connected = runCatching { connectedDevices() }.getOrNull()
                batteries to connected
            }) { (batteries, connected) ->
                if (!popup.isShowing) return@tvTask
                host.removeAllViews()

                val lowCount = batteries.count { it.isLowBattery }
                val hero = outlinedCard(field, radius = 18, stroke = 1)
                val top = row().apply {
                    gravity = Gravity.CENTER_VERTICAL
                    addView(text("Accessory Battery Monitor", 15, bold = true),
                        LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f))
                    val statusLabel = when {
                        batteries.isEmpty() -> "NO GATT BATTERY"
                        lowCount > 0 -> "$lowCount LOW BATTERY"
                        else -> "ALL HEALTHY"
                    }
                    val statusColor = if (lowCount > 0) orange else successInk
                    val statusBg = if (lowCount > 0) warningBg else greenBg
                    addView(text(statusLabel, 10, statusColor, bold = true).apply {
                        background = card(statusBg, 8, outlined = false)
                        setPadding(px(9), px(4), px(9), px(4))
                    })
                }
                hero.addView(top)
                hero.addView(text(
                    "Monitors battery levels reported over Bluetooth GATT & HID power supplies for your TV voice remote, gamepads, and headphones.",
                    12,
                    muted
                ).apply { setPadding(0, px(4), 0, px(10)) })
                hero.addView(button("Refresh Battery Levels") { loadBatteries() })
                host.addView(hero, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
                    bottomMargin = px(12)
                })

                if (batteries.isEmpty()) {
                    val fallbackDevices = connected?.bluetooth.orEmpty()
                    if (fallbackDevices.isEmpty()) {
                        host.addView(outlinedCard(surfaceElevated, radius = 14, stroke = 1).apply {
                            addView(text("No paired Bluetooth accessories reported battery percentage right now. Wake your remote or controller and tap Refresh.", 12, muted))
                        })
                    } else {
                        host.addView(sectionLabel("Paired Bluetooth Accessories (${fallbackDevices.size})"),
                            LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(6) })
                        fallbackDevices.forEach { dev ->
                            val card = outlinedCard(surfaceElevated, radius = 16, stroke = 1)
                            val rowView = row().apply {
                                gravity = Gravity.CENTER_VERTICAL
                                val col = column().apply {
                                    addView(text(dev.name, 14, bold = true))
                                    addView(text("${dev.address} · ${if (dev.connected) "Connected" else "Paired (Standby)"}", 11, muted).apply {
                                        typeface = monoTypeface
                                        setPadding(0, px(2), 0, 0)
                                    })
                                }
                                addView(col, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f))
                                addView(text(if (dev.connected) "ACTIVE" else "STANDBY", 10, if (dev.connected) successInk else muted, bold = true).apply {
                                    background = card(if (dev.connected) greenBg else field, 8, outlined = false)
                                    setPadding(px(8), px(3), px(8), px(3))
                                })
                            }
                            card.addView(rowView)
                            host.addView(card, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
                                bottomMargin = px(8)
                            })
                        }
                    }
                } else {
                    host.addView(sectionLabel("Live Accessory Battery Levels (${batteries.size})"),
                        LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(6) })
                    batteries.forEach { item ->
                        val card = outlinedCard(surfaceElevated, radius = 16, stroke = 1)
                        val rowView = row().apply {
                            gravity = Gravity.CENTER_VERTICAL
                            val col = column().apply {
                                addView(text(item.name, 15, bold = true))
                                addView(text("${item.deviceType} · ${item.address}", 11, muted).apply {
                                    typeface = monoTypeface
                                    setPadding(0, px(2), 0, 0)
                                })
                            }
                            addView(col, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f).apply { marginEnd = px(8) })
                            val badgeTone = when {
                                item.batteryPercent <= 20 -> dangerInk
                                item.batteryPercent <= 40 -> orange
                                else -> successInk
                            }
                            val badgeBg = when {
                                item.batteryPercent <= 20 -> dangerBg
                                item.batteryPercent <= 40 -> warningBg
                                else -> greenBg
                            }
                            addView(text("${item.batteryPercent}%", 14, badgeTone, bold = true).apply {
                                typeface = monoTypeface
                                background = card(badgeBg, 10, outlined = false)
                                setPadding(px(12), px(6), px(12), px(6))
                            })
                        }
                        card.addView(rowView)
                        host.addView(card, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
                            bottomMargin = px(8)
                        })
                    }
                }
            }
        }

        attachSheetBody(frame, body)
        frame.addView(button("Close") { popup.dismiss() }, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
            topMargin = px(6)
        })
        loadBatteries()
    }
}
