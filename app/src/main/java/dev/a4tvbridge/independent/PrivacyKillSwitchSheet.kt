package dev.a4tvbridge.independent

import android.view.Gravity
import android.widget.LinearLayout

internal data class TvPrivacyShieldState(
    val micHardwareMuted: Boolean,
    val cameraHardwareMuted: Boolean,
    val assistantDisabled: Boolean,
    val activeAssistantComponent: String,
    val adTrackingLimited: Boolean,
    val usageDiagnosticsOptedOut: Boolean
) {
    val activeGuardsCount: Int
        get() = listOf(micHardwareMuted, cameraHardwareMuted, assistantDisabled, adTrackingLimited, usageDiagnosticsOptedOut).count { it }
}

internal fun parseTvPrivacyShieldState(rawOutput: String): TvPrivacyShieldState {
    var section = ""
    var micMuted = false
    var camMuted = false
    var assistantRaw = ""
    var voiceRaw = ""
    var limitAds = false
    var multiCb = 1

    for (rawLine in rawOutput.lineSequence()) {
        val line = rawLine.trim()
        when (line) {
            "__sensor_privacy" -> { section = "sp"; continue }
            "__assistant" -> { section = "asst"; continue }
            "__voice" -> { section = "voice"; continue }
            "__ads" -> { section = "ads"; continue }
            "__diag" -> { section = "diag"; continue }
        }
        if (line.isEmpty() || line == "null") continue

        when (section) {
            "sp" -> {
                val low = line.lowercase()
                if ((low.contains("microphone") || low.contains("sensor=1")) && (low.contains("enabled=true") || low.contains("state=1") || low.contains("muted"))) {
                    micMuted = true
                }
                if ((low.contains("camera") || low.contains("sensor=2")) && (low.contains("enabled=true") || low.contains("state=1") || low.contains("muted"))) {
                    camMuted = true
                }
            }
            "asst" -> if (assistantRaw.isEmpty()) assistantRaw = line
            "voice" -> if (voiceRaw.isEmpty()) voiceRaw = line
            "ads" -> limitAds = line == "1" || line.equals("true", true)
            "diag" -> multiCb = line.toIntOrNull() ?: 1
        }
    }

    val effectiveAsst = assistantRaw.ifBlank { voiceRaw }
    val asstOff = effectiveAsst.isBlank() || effectiveAsst == "none" || effectiveAsst == "null"

    return TvPrivacyShieldState(
        micHardwareMuted = micMuted,
        cameraHardwareMuted = camMuted,
        assistantDisabled = asstOff,
        activeAssistantComponent = effectiveAsst.ifBlank { "Disabled" },
        adTrackingLimited = limitAds,
        usageDiagnosticsOptedOut = multiCb == 0
    )
}

internal fun TvConnection.readTvPrivacyShieldState(): TvPrivacyShieldState {
    val raw = command("""
        echo "__sensor_privacy"
        dumpsys sensor_privacy 2>/dev/null | grep -iE 'sensor=|microphone|camera|enabled=|state=' | head -n 30 || true
        echo "__assistant"
        settings get secure assistant 2>/dev/null || true
        echo "__voice"
        settings get secure voice_interaction_service 2>/dev/null || true
        echo "__ads"
        settings get secure limit_ad_tracking 2>/dev/null || echo 0
        echo "__diag"
        settings get global multi_cb 2>/dev/null || echo 1
    """.trimIndent()).text
    return parseTvPrivacyShieldState(raw)
}

internal fun TvConnection.setTvHardwareSensorPrivacy(sensor: String, muted: Boolean): Boolean {
    val safeSensor = if (sensor == "camera") "camera" else "microphone"
    val verb = if (muted) "enable" else "disable"
    val res = command("cmd sensor_privacy $verb 0 $safeSensor 2>&1")
    val out = res.text
    return res.status == 0 &&
        !out.contains("Unknown", ignoreCase = true) &&
        !out.contains("Error", ignoreCase = true) &&
        !out.contains("Exception", ignoreCase = true) &&
        !out.contains("Can't find", ignoreCase = true) &&
        !out.contains("Permission", ignoreCase = true)
}

internal fun TvConnection.setTvVoiceAssistantMuted(disable: Boolean) {
    if (disable) {
        command("""
            settings put secure assistant "" 2>/dev/null || true
            settings put secure voice_interaction_service "" 2>/dev/null || true
            settings put secure assist_structure_enabled 0 2>/dev/null || true
            settings put secure assist_screenshot_enabled 0 2>/dev/null || true
        """.trimIndent())
    } else {
        command("""
            settings delete secure assistant 2>/dev/null || true
            settings delete secure voice_interaction_service 2>/dev/null || true
            settings put secure assist_structure_enabled 1 2>/dev/null || true
        """.trimIndent())
    }
}

internal fun TvConnection.setTvAdsAndTelemetryOptOut(optOut: Boolean) {
    val adFlag = if (optOut) "1" else "0"
    val diagFlag = if (optOut) "0" else "1"
    command("""
        settings put secure limit_ad_tracking $adFlag 2>/dev/null || true
        settings put global multi_cb $diagFlag 2>/dev/null || true
        settings put global upload_log_pref $diagFlag 2>/dev/null || true
    """.trimIndent())
}

internal fun BridgeActivity.showPrivacyKillSwitchSheet() {
    showSheet("TV Mic, Camera & Assistant Privacy Shield") { popup, frame ->
        val body = column()
        capabilityBanner(TvFeature.PRIVACY_KILL_SWITCH)?.let { banner ->
            body.addView(banner, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(12) })
        }
        val host = column()
        host.addView(text("Reading TV hardware sensor privacy, Assistant & telemetry status…", 13, muted).apply {
            setPadding(px(4), px(6), px(4), px(6))
        })
        body.addView(host)

        fun loadPrivacy() {
            tvTask({ readTvPrivacyShieldState() }) { state ->
                if (!popup.isShowing) return@tvTask
                host.removeAllViews()

                val hero = outlinedCard(if (state.activeGuardsCount >= 3) greenBg else field, radius = 18, stroke = 1)
                hero.addView(text("Living-Room Privacy Shield (${state.activeGuardsCount}/5 Active)", 15, bold = true))
                hero.addView(text(
                    "Block far-field TV microphones, USB webcams, 'Hey Google' hotword listening & usage/ad telemetry at the Android OS level.",
                    12,
                    muted
                ).apply { setPadding(0, px(3), 0, px(10)) })

                hero.addView(button("1-Tap Full Living-Room Privacy Lockdown", emphasis = true) {
                    tvTask({
                        val micOk = setTvHardwareSensorPrivacy("microphone", true)
                        val camOk = setTvHardwareSensorPrivacy("camera", true)
                        setTvVoiceAssistantMuted(true)
                        setTvAdsAndTelemetryOptOut(true)
                        micOk && camOk
                    }) { hwOk ->
                        report(
                            if (hwOk) "Activated Full TV Privacy Lockdown (Mic, Camera, Assistant & Telemetry muted)."
                            else "Muted Assistant & Telemetry. Hardware Mic/Cam sensor_privacy requires Android TV 12+.",
                            if (hwOk) NoticeTone.SUCCESS else NoticeTone.INFO
                        )
                        loadPrivacy()
                    }
                })
                host.addView(hero, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(12) })

                fun toggleCard(title: String, subtitle: String, active: Boolean, onLabel: String, offLabel: String, onTap: () -> Unit) {
                    val card = outlinedCard(if (active) greenBg else field, radius = 15, stroke = 1)
                    val r = row().apply { gravity = Gravity.CENTER_VERTICAL }
                    val col = column().apply {
                        addView(text(title, 14, ink, bold = true))
                        addView(text(subtitle, 11, if (active) successInk else muted).apply { setPadding(0, px(2), 0, 0) })
                    }
                    r.addView(col, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f).apply { marginEnd = px(8) })
                    r.addView(button(if (active) onLabel else offLabel, emphasis = !active) { onTap() })
                    card.addView(r)
                    host.addView(card, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(8) })
                }

                toggleCard(
                    "Hardware Microphone Kill-Switch",
                    if (state.micHardwareMuted) "Muted at OS sensor level (Android 12+)" else "TV / remote mic listening allowed",
                    state.micHardwareMuted,
                    "Unmute Mic",
                    "Mute Mic"
                ) {
                    val next = !state.micHardwareMuted
                    tvTask({ setTvHardwareSensorPrivacy("microphone", next) }) { ok ->
                        report(
                            if (ok) (if (next) "Muted TV microphone sensor." else "Re-enabled TV microphone sensor.")
                            else "OS hardware mic kill-switch ('cmd sensor_privacy') requires Android TV 12+ and supported firmware.",
                            if (ok) NoticeTone.SUCCESS else NoticeTone.INFO
                        )
                        loadPrivacy()
                    }
                }

                toggleCard(
                    "Hardware Camera Kill-Switch",
                    if (state.cameraHardwareMuted) "USB/built-in TV camera blocked at OS level" else "Camera access allowed",
                    state.cameraHardwareMuted,
                    "Allow Cam",
                    "Block Cam"
                ) {
                    val next = !state.cameraHardwareMuted
                    tvTask({ setTvHardwareSensorPrivacy("camera", next) }) { ok ->
                        report(
                            if (ok) (if (next) "Blocked TV camera sensor." else "Re-enabled TV camera sensor.")
                            else "OS hardware camera kill-switch ('cmd sensor_privacy') requires Android TV 12+ and supported firmware.",
                            if (ok) NoticeTone.SUCCESS else NoticeTone.INFO
                        )
                        loadPrivacy()
                    }
                }

                toggleCard(
                    "Voice Assistant & Hotword Listener",
                    if (state.assistantDisabled) "Assistant service & screen context disabled" else "Active: ${state.activeAssistantComponent}",
                    state.assistantDisabled,
                    "Restore",
                    "Disable"
                ) {
                    val next = !state.assistantDisabled
                    tvTask({ setTvVoiceAssistantMuted(next) }) {
                        report(if (next) "Disabled TV Voice Assistant & hotword listening." else "Restored default TV Voice Assistant.", NoticeTone.SUCCESS)
                        loadPrivacy()
                    }
                }

                toggleCard(
                    "Ad Tracking & Usage Diagnostics Opt-Out",
                    if (state.adTrackingLimited && state.usageDiagnosticsOptedOut) "Ad personalization & crash upload opted out"
                    else "Allowing Google/OEM usage analytics",
                    state.adTrackingLimited && state.usageDiagnosticsOptedOut,
                    "Restore",
                    "Opt Out"
                ) {
                    val next = !(state.adTrackingLimited && state.usageDiagnosticsOptedOut)
                    tvTask({ setTvAdsAndTelemetryOptOut(next) }) {
                        report(if (next) "Opted out of TV ad tracking & usage diagnostics." else "Restored default telemetry settings.", NoticeTone.SUCCESS)
                        loadPrivacy()
                    }
                }
            }
        }

        attachSheetBody(frame, body)
        frame.addView(button("Close") { popup.dismiss() },
            LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { topMargin = px(8) })
        loadPrivacy()
    }
}
