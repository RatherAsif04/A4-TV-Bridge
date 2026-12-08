package dev.a4tvbridge.independent

import android.view.Gravity
import android.widget.FrameLayout
import android.widget.LinearLayout

internal fun BridgeActivity.showPowerMenuSheet() {
    val tv = connection ?: return report("Connect a TV first.", NoticeTone.ERROR)
    val tvLabel = tvTitle() ?: tv.model
    val directory = TvDirectory(this)
    val savedMac = directory.macFor(tv.address)

    showSheet("Power Menu") { popup, frame ->
        val body = column()

        val headerCard = outlinedCard(surfaceElevated, radius = 16, stroke = 1).apply {
            setPadding(px(14), px(12), px(14), px(12))
            addView(text(tvLabel, 15, ink, bold = true))
            val macSummary = savedMac?.let { "MAC saved: $it (Wake-on-LAN ready)" }
                ?: "MAC not detected yet · Tap Set MAC for Wake-on-LAN"
            addView(text("${tv.address} · $macSummary", 11, muted).apply {
                typeface = monoTypeface
                setPadding(0, px(3), 0, 0)
            })
        }
        body.addView(headerCard, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
            bottomMargin = px(12)
        })

        body.addView(text("QUICK POWER", 10, dim, bold = true).apply {
            letterSpacing = 0.08f
            setPadding(px(2), 0, 0, px(6))
        })

        fun powerRowCard(
            title: String,
            subtitle: String,
            icon: Mark,
            tintColor: Int,
            fillBg: Int = field,
            strokeColor: Int = edge,
            action: () -> Unit
        ): LinearLayout = row().apply {
            val bg = card(fillBg, 15, outlined = false).apply { setStroke(px(1), strokeColor) }
            background = interactiveBackground(bg, radius = 15)
            minimumHeight = px(58)
            setPadding(px(13), px(10), px(13), px(10))
            isClickable = true
            isFocusable = true
            contentDescription = title
            val badge = FrameLayout(this@showPowerMenuSheet).apply {
                background = card(if (dark) surfaceElevated else surface, 10, outlined = false).apply {
                    setStroke(px(1), tintColor)
                }
                addView(Glyph(this@showPowerMenuSheet, icon, tintColor, 18),
                    FrameLayout.LayoutParams(px(20), px(20), Gravity.CENTER))
            }
            addView(badge, LinearLayout.LayoutParams(px(36), px(36)).apply { marginEnd = px(12) })
            val copy = column().apply {
                addView(text(title, 15, ink, bold = true))
                addView(text(subtitle, 12, muted).apply { setPadding(0, px(2), 0, 0) })
            }
            addView(copy, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f))
            addView(text("›", 19, dim, bold = true).apply { setPadding(px(6), 0, 0, 0) })
            setOnClickListener { action() }
        }

        val quickGrid = row()
        val quickItems = listOf(
            Triple("Toggle Power", orange) {
                popup.dismiss()
                sendInput { key(26) }
                report("Sent Power toggle to $tvLabel.", NoticeTone.SUCCESS)
            },
            Triple("Sleep", accentBright) {
                popup.dismiss()
                tvTask({ putTvToSleep(SleepTimerAction.PAUSE_AND_SLEEP) }) {
                    report("Put $tvLabel to sleep.", NoticeTone.SUCCESS)
                }
            },
            Triple("Wake", green) {
                popup.dismiss()
                sendInput { key(224) }
                report("Sent Wake signal to $tvLabel.", NoticeTone.SUCCESS)
            }
        )
        quickItems.forEachIndexed { idx, (label, color, action) ->
            val chip = column().apply {
                gravity = Gravity.CENTER
                minimumHeight = px(58)
                background = interactiveBackground(card(field, 14, outlined = true), radius = 14)
                setPadding(px(8), px(10), px(8), px(10))
                isClickable = true
                isFocusable = true
                contentDescription = label
                addView(Glyph(this@showPowerMenuSheet, if (idx == 2) Mark.WAKE else Mark.POWER, color, 18),
                    LinearLayout.LayoutParams(px(20), px(20)).apply { bottomMargin = px(5) })
                addView(text(label, 12, ink, bold = true).apply {
                    gravity = Gravity.CENTER
                    maxLines = 2
                })
                setOnClickListener { action() }
            }
            quickGrid.addView(chip, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f).apply {
                if (idx > 0) marginStart = px(8)
            })
        }
        body.addView(quickGrid, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
            bottomMargin = px(10)
        })

        val sleepSnap = SleepTimerSession.snapshot
        val sleepSub = if (sleepSnap.active) {
            "Active · ${formatSleepCountdown(sleepSnap.remainingSeconds)} left"
        } else {
            "Schedule pause & sleep countdown (15m–120m)"
        }
        body.addView(
            powerRowCard("TV Sleep Timer", sleepSub, Mark.TIMER, orange) {
                popup.dismiss()
                showSleepTimerSheet()
            },
            LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(12) }
        )

        body.addView(text("RESTART & SHUTDOWN", 10, dim, bold = true).apply {
            letterSpacing = 0.08f
            setPadding(px(2), 0, 0, px(6))
        })

        body.addView(
            powerRowCard(
                "Restart TV",
                "Cleanly reboot Android TV (takes ~1–2 minutes)",
                Mark.RESTORE,
                accentBright
            ) {
                confirm("Restart $tvLabel?", "Your TV will reboot now and disconnect until it finishes starting up.") {
                    popup.dismiss()
                    tvTask({ restart() }) {
                        disconnect()
                        report("Restarting $tvLabel… Reconnect once it finishes booting.", NoticeTone.INFO)
                    }
                }
            },
            LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(8) }
        )

        body.addView(
            powerRowCard(
                "Power Off (Shutdown)",
                "Fully power down the TV instead of standby sleep",
                Mark.POWER,
                dangerInk,
                fillBg = dangerBg,
                strokeColor = rose
            ) {
                confirm(
                    "Power off $tvLabel?",
                    "This shuts the TV down completely. You may need your physical remote or Wake-on-LAN to turn it back on."
                ) {
                    popup.dismiss()
                    tvTask({ powerOff() }) {
                        disconnect()
                        report("Shutdown command sent to $tvLabel.", NoticeTone.INFO)
                    }
                }
            },
            LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(12) }
        )

        body.addView(text("ADVANCED & WAKE-ON-LAN", 10, dim, bold = true).apply {
            letterSpacing = 0.08f
            setPadding(px(2), 0, 0, px(6))
        })

        body.addView(
            powerRowCard(
                if (savedMac != null) "Send Wake-on-LAN Now" else "Set TV MAC for Wake-on-LAN",
                savedMac?.let { "Broadcast magic packet to $it" }
                    ?: "Detect from TV or enter MAC manually for Wake-on-LAN",
                Mark.WAKE,
                green
            ) {
                popup.dismiss()
                if (savedMac != null) {
                    wakeSavedTv(SavedTv(tv.address, tvLabel, savedMac))
                } else {
                    showWakeMacSheet(SavedTv(tv.address, tvLabel), sendAfterSave = false)
                }
            },
            LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(8) }
        )

        if (savedMac != null) {
            body.addView(
                powerRowCard(
                    "Edit / Re-detect TV MAC",
                    "Currently $savedMac · Update or re-read from TV",
                    Mark.SETTINGS,
                    accentBright
                ) {
                    popup.dismiss()
                    showWakeMacSheet(SavedTv(tv.address, tvLabel, savedMac), sendAfterSave = false)
                },
                LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(8) }
            )
        }

        body.addView(
            powerRowCard(
                "Reboot to Recovery",
                "Advanced: boots into Android Recovery (physical remote / USB keyboard required)",
                Mark.SETTINGS,
                purple
            ) {
                confirm(
                    "Reboot into Recovery mode?",
                    "ADB over Wi-Fi will NOT be available in Recovery. Make sure you have a physical remote or USB keyboard."
                ) {
                    popup.dismiss()
                    tvTask({ rebootToMode("recovery") }) {
                        disconnect()
                        report("Rebooting $tvLabel to Recovery mode.", NoticeTone.INFO)
                    }
                }
            },
            LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(8) }
        )

        body.addView(
            powerRowCard(
                "Reboot to Bootloader",
                "Advanced: boots into Fastboot / Bootloader mode",
                Mark.SHELL,
                muted
            ) {
                confirm(
                    "Reboot into Bootloader?",
                    "Only use this if you know how to exit Fastboot on your TV (usually requires power cycling or USB)."
                ) {
                    popup.dismiss()
                    tvTask({ rebootToMode("bootloader") }) {
                        disconnect()
                        report("Rebooting $tvLabel to Bootloader.", NoticeTone.INFO)
                    }
                }
            },
            LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(6) }
        )

        attachSheetBody(frame, body)
        frame.addView(button(getString(R.string.action_close)) { popup.dismiss() },
            LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { topMargin = px(4) })
    }
}
