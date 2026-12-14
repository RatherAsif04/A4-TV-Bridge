package dev.a4tvbridge.independent

import android.view.Gravity
import android.widget.LinearLayout

internal data class TvAmbientHudSnapshot(
    val clockTime: String,
    val nowPlayingTitle: String,
    val nowPlayingApp: String,
    val volumePercent: Int,
    val isMuted: Boolean,
    val socTempC: String,
    val freeRamMb: Int,
    val sleepTimerRemaining: String
)

internal enum class HouseholdIntercomPreset(
    val id: String,
    val title: String,
    val message: String,
    val pauseMedia: Boolean,
    val flashVolumeDuck: Boolean
) {
    DINNER_READY("dinner", "🍽 Dinner is Ready!", "Dinner is ready! Media paused from A4 TV Bridge.", true, false),
    SOMEONE_AT_DOOR("door", "🚪 Someone is at the Door", "Someone is at the front door — please check.", true, false),
    CHECK_PHONE("phone", "📱 Please Check Your Phone", "Hey! Check your phone — trying to reach you.", false, true),
    BEDTIME_SOON("bedtime", "🌙 Bedtime in 10 Minutes", "Heads up: TV sleep time in 10 minutes.", false, false),
    VOLUME_TOO_LOUD("quiet", "🔉 Volume Lowered Automatically", "Lowering TV volume slightly for the house.", false, true)
}

internal fun formatAmbientHudBannerText(snap: TvAmbientHudSnapshot): String = buildString {
    append("🕒 ${snap.clockTime}")
    if (snap.nowPlayingTitle.isNotBlank()) {
        append("  ·  ▶ ${snap.nowPlayingTitle}")
        if (snap.nowPlayingApp.isNotBlank()) append(" (${snap.nowPlayingApp})")
    }
    append("  ·  🔊 ${if (snap.isMuted) "Muted" else "${snap.volumePercent}%"}")
    if (snap.socTempC.isNotBlank()) append("  ·  🌡 ${snap.socTempC}")
    if (snap.freeRamMb > 0) append("  ·  RAM ${snap.freeRamMb}MB free")
    if (snap.sleepTimerRemaining.isNotBlank()) append("  ·  ⏲ Sleep ${snap.sleepTimerRemaining}")
}

internal fun parseAmbientHudSnapshot(
    rawOutput: String,
    media: TvNowPlayingState,
    sleepRemainingLabel: String
): TvAmbientHudSnapshot {
    var clock = ""
    var temp = ""
    var freeMb = 0

    for (rawLine in rawOutput.lineSequence()) {
        val line = rawLine.trim()
        val k = line.substringBefore('=').trim()
        val v = line.substringAfter('=', "").trim()
        if (v.isEmpty()) continue
        when (k) {
            "clock" -> clock = v
            "temp" -> {
                val rawNum = v.toFloatOrNull()
                if (rawNum != null) {
                    val c = if (rawNum > 200f) rawNum / 1000f else rawNum
                    if (c in 15f..115f) temp = String.format(java.util.Locale.US, "%.1f°C", c)
                }
            }
            "mem_avail_kb" -> {
                val kb = v.toLongOrNull() ?: 0L
                if (kb > 0L) freeMb = (kb / 1024L).toInt()
            }
        }
    }

    return TvAmbientHudSnapshot(
        clockTime = clock.ifBlank { "Live TV" },
        nowPlayingTitle = media.title.orEmpty(),
        nowPlayingApp = media.packageName.takeIf { it.isNotBlank() }?.let(::displayName).orEmpty(),
        volumePercent = media.volumePercent,
        isMuted = media.isMuted,
        socTempC = temp,
        freeRamMb = freeMb,
        sleepTimerRemaining = sleepRemainingLabel
    )
}

internal fun TvConnection.readAmbientHudSnapshot(sleepRemainingLabel: String): TvAmbientHudSnapshot {
    val raw = command("""
        echo "clock=${'$'}(date '+%I:%M %p · %a %b %d' 2>/dev/null || date 2>/dev/null)"
        T=${'$'}(cat /sys/class/thermal/thermal_zone0/temp 2>/dev/null | head -n 1)
        echo "temp=${'$'}T"
        M=${'$'}(grep -i 'MemAvailable:' /proc/meminfo 2>/dev/null | awk '{print ${'$'}2}')
        echo "mem_avail_kb=${'$'}M"
    """.trimIndent()).text
    val media = runCatching { readNowPlayingAndVolume() }.getOrDefault(TvNowPlayingState())
    return parseAmbientHudSnapshot(raw, media, sleepRemainingLabel)
}

internal fun TvConnection.beamOnTvOverlayBanner(
    title: String,
    message: String,
    pauseMedia: Boolean = false,
    duckVolume: Boolean = false
): Boolean {
    val cleanTitle = title.trim().ifBlank { "A4 TV Bridge" }
    val cleanMsg = message.trim()
    require(cleanMsg.isNotEmpty()) { "Enter a message to display on the TV screen." }

    val script = buildString {
        if (pauseMedia) {
            // KEYCODE_MEDIA_PAUSE = 127
            appendLine("input keyevent 127 2>/dev/null || true")
        }
        if (duckVolume) {
            // Step volume down 3 notches so headphone/room viewer notices
            appendLine("input keyevent 25 2>/dev/null; input keyevent 25 2>/dev/null; input keyevent 25 2>/dev/null || true")
        }
        // Native Android cmd notification post (note: some Android TV Leanback builds suppress heads-up over fullscreen video)
        appendLine("if cmd notification post -S bigtext -t ${shellText(cleanTitle)} 'a4_tv_hud' ${shellText(cleanMsg)} >/dev/null 2>&1 || cmd notification post -t ${shellText(cleanTitle)} 'a4_tv_hud' ${shellText(cleanMsg)} >/dev/null 2>&1; then echo HUD_BEAMED_OK; else echo HUD_BLOCKED; fi")
    }
    val out = command(script).text
    return out.contains("HUD_BEAMED_OK")
}

internal fun BridgeActivity.showTvHudAndIntercomSheet() {
    val tv = connection ?: return
    showSheet("TV Clock HUD & Family Intercom Banner") { popup, frame ->
        val body = column()
        capabilityBanner(TvFeature.TV_HUD_INTERCOM)?.let { banner ->
            body.addView(banner, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(12) })
        }

        // 1. Live TV Ambient Clock, Now Playing & Thermal HUD Section
        val hudCard = outlinedCard(field, radius = 18, stroke = 1)
        hudCard.addView(text("TV Ambient Clock, Now-Playing & Status HUD", 15, bold = true))
        hudCard.addView(text(
            "Flash the current time, active media track, TV volume, SoC temperature & sleep timer countdown onto the TV screen.",
            12,
            muted
        ).apply { setPadding(0, px(3), 0, px(8)) })

        val hudPreview = text("Reading live TV clock & status…", 12, accent, bold = true).apply {
            background = card(surfaceElevated, 12, outlined = true)
            setPadding(px(12), px(10), px(12), px(10))
        }
        hudCard.addView(hudPreview, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
            bottomMargin = px(10)
        })

        var latestSnap: TvAmbientHudSnapshot? = null
        fun refreshHudPreview() {
            val sleepSnap = SleepTimerSession.snapshot
            val sleepLabel = if (sleepSnap.active) formatSleepCountdown(sleepSnap.remainingSeconds) else ""
            tvTask({ readAmbientHudSnapshot(sleepLabel) }) { snap ->
                if (!popup.isShowing) return@tvTask
                latestSnap = snap
                hudPreview.text = formatAmbientHudBannerText(snap)
            }
        }

        hudCard.addView(button("Flash Clock & Status HUD on TV Screen", emphasis = true) {
            val sleepSnap = SleepTimerSession.snapshot
            val sleepLabel = if (sleepSnap.active) formatSleepCountdown(sleepSnap.remainingSeconds) else ""
            tvTask({
                val snap = latestSnap ?: readAmbientHudSnapshot(sleepLabel)
                val hudLine = formatAmbientHudBannerText(snap)
                val posted = beamOnTvOverlayBanner("TV Status · ${snap.clockTime}", hudLine, pauseMedia = false, duckVolume = false)
                snap to posted
            }) { (snap, posted) ->
                latestSnap = snap
                hudPreview.text = formatAmbientHudBannerText(snap)
                report(
                    if (posted) "Posted HUD notification to TV (note: some Android TV builds hide banners during fullscreen playback)."
                    else "This Android TV ROM does not support 'cmd notification post' over ADB.",
                    if (posted) NoticeTone.INFO else NoticeTone.ERROR
                )
            }
        })
        body.addView(hudCard, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
            bottomMargin = px(14)
        })

        // 2. Family / Household Message & Intercom Banner ("Send Note to TV Screen")
        body.addView(sectionLabel("Family Intercom · Send Note to TV Screen"),
            LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(6) })

        val customCard = outlinedCard(field, radius = 16, stroke = 1)
        val noteInput = input("Type message to show on TV (e.g. Dinner is ready!)…").apply {
            setSingleLine()
            setPadding(px(12), px(11), px(12), px(11))
        }
        customCard.addView(noteInput, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
            bottomMargin = px(8)
        })

        var pauseOnSend = true
        val pauseToggle = text("✓ Auto-Pause TV Media When Sending Note", 12, successInk, bold = true).apply {
            background = card(greenBg, 10, outlined = true)
            setPadding(px(12), px(8), px(12), px(8))
            isClickable = true
            isFocusable = true
            setOnClickListener {
                pauseOnSend = !pauseOnSend
                text = if (pauseOnSend) "✓ Auto-Pause TV Media When Sending Note" else "Auto-Pause TV Media: Off (Banner Only)"
                setTextColor(if (pauseOnSend) successInk else muted)
                background = card(if (pauseOnSend) greenBg else surfaceElevated, 10, outlined = true)
            }
        }
        customCard.addView(pauseToggle, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
            bottomMargin = px(10)
        })

        customCard.addView(button("Beam Custom Message to TV Screen", emphasis = true) {
            val msg = noteInput.text.toString().trim()
            if (msg.isEmpty()) {
                report("Type a message to display on the TV first.", NoticeTone.ERROR)
                return@button
            }
            tvTask({
                beamOnTvOverlayBanner("Message from Household", msg, pauseMedia = pauseOnSend, duckVolume = false)
            }) { posted ->
                noteInput.setText("")
                report(
                    if (posted) "Sent message to TV: \"$msg\" (note: fullscreen TV apps may hide system banners)."
                    else if (pauseOnSend) "Paused TV playback, but this TV ROM blocked 'cmd notification post' banners."
                    else "This Android TV ROM does not support 'cmd notification post' banners over ADB.",
                    if (posted) NoticeTone.INFO else NoticeTone.ERROR
                )
            }
        })
        body.addView(customCard, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
            bottomMargin = px(12)
        })

        // 3. 1-Tap Household Intercom Presets
        body.addView(sectionLabel("1-Tap Household Intercom Presets"),
            LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(6) })

        for (preset in HouseholdIntercomPreset.entries) {
            val rowCard = outlinedCard(field, radius = 15, stroke = 1)
            val r = row().apply { gravity = Gravity.CENTER_VERTICAL }
            val col = column().apply {
                addView(text(preset.title, 14, ink, bold = true))
                val behavior = when {
                    preset.pauseMedia -> "Pauses playback + posts TV notification"
                    preset.flashVolumeDuck -> "Lowers TV volume + posts TV notification"
                    else -> "Posts TV notification banner (ROM-dependent)"
                }
                addView(text(behavior, 11, muted).apply { setPadding(0, px(2), 0, 0) })
            }
            r.addView(col, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f).apply { marginEnd = px(8) })
            r.addView(button("Send") {
                tvTask({
                    beamOnTvOverlayBanner(preset.title, preset.message, preset.pauseMedia, preset.flashVolumeDuck)
                }) { posted ->
                    report(
                        if (posted) "Sent \"${preset.title}\" to TV."
                        else "Media/volume action ran, but this TV ROM blocked notification banners over ADB.",
                        if (posted) NoticeTone.INFO else NoticeTone.ERROR
                    )
                }
            })
            rowCard.addView(r)
            body.addView(rowCard, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
                bottomMargin = px(8)
            })
        }

        attachSheetBody(frame, body)
        frame.addView(button("Close") { popup.dismiss() },
            LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { topMargin = px(8) })

        refreshHudPreview()
    }
}
