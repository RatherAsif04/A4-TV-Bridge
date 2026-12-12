package dev.a4tvbridge.independent

import android.content.Context
import android.view.Gravity
import android.widget.LinearLayout
import org.json.JSONObject

internal enum class StartupTargetMode(val id: String, val label: String) {
    NONE("none", "Disabled (Stay on Default TV Screen)"),
    LAUNCH_APP("launch_app", "Launch Preferred TV App / Launcher"),
    SWITCH_HDMI("switch_hdmi", "Switch to HDMI Input Port")
}

internal data class StartupAutoLaunchConfig(
    val mode: StartupTargetMode = StartupTargetMode.NONE,
    val targetValue: String = "",
    val targetLabel: String = "Disabled",
    val runOnEveryConnect: Boolean = true
) {
    val isActive: Boolean get() = mode != StartupTargetMode.NONE && targetValue.isNotBlank()
}

internal fun serializeStartupAutoLaunchConfig(config: StartupAutoLaunchConfig): String =
    JSONObject()
        .put("mode", config.mode.id)
        .put("targetValue", config.targetValue)
        .put("targetLabel", config.targetLabel)
        .put("runOnEveryConnect", config.runOnEveryConnect)
        .toString()

internal fun parseStartupAutoLaunchConfig(raw: String?): StartupAutoLaunchConfig {
    if (raw.isNullOrBlank()) return StartupAutoLaunchConfig()
    return runCatching {
        val obj = JSONObject(raw)
        val modeId = obj.optString("mode", "none")
        val mode = StartupTargetMode.entries.firstOrNull { it.id == modeId } ?: StartupTargetMode.NONE
        StartupAutoLaunchConfig(
            mode = mode,
            targetValue = obj.optString("targetValue", ""),
            targetLabel = obj.optString("targetLabel", "Disabled"),
            runOnEveryConnect = obj.optBoolean("runOnEveryConnect", true)
        )
    }.getOrDefault(StartupAutoLaunchConfig())
}

internal fun Context.loadStartupAutoLaunchConfig(tvSerial: String): StartupAutoLaunchConfig {
    val raw = getSharedPreferences("bridge", Context.MODE_PRIVATE)
        .getString("startup-autolaunch-$tvSerial", null)
    return parseStartupAutoLaunchConfig(raw)
}

internal fun Context.saveStartupAutoLaunchConfig(tvSerial: String, config: StartupAutoLaunchConfig) {
    getSharedPreferences("bridge", Context.MODE_PRIVATE)
        .edit()
        .putString("startup-autolaunch-$tvSerial", serializeStartupAutoLaunchConfig(config))
        .apply()
}

internal fun TvConnection.executeStartupAutoLaunch(config: StartupAutoLaunchConfig): Boolean {
    if (!config.isActive) return false
    return when (config.mode) {
        StartupTargetMode.NONE -> false
        StartupTargetMode.LAUNCH_APP -> {
            runCatching { openApp(config.targetValue) }.isSuccess
        }
        StartupTargetMode.SWITCH_HDMI -> {
            runCatching { switchHdmiInputById(config.targetValue) }.isSuccess
        }
    }
}

internal val STARTUP_PRESET_TARGETS = listOf(
    Triple(StartupTargetMode.LAUNCH_APP, "com.spocky.projengmenu", "Projectivy Launcher (Ad-Free Home)"),
    Triple(StartupTargetMode.LAUNCH_APP, "me.efesser.flauncher", "FLauncher (Open-Source Home)"),
    Triple(StartupTargetMode.LAUNCH_APP, "com.teamsmart.videomanager.tv", "SmartTube (Ad-Free YouTube)"),
    Triple(StartupTargetMode.LAUNCH_APP, "org.xbmc.kodi", "Kodi Home Theater"),
    Triple(StartupTargetMode.LAUNCH_APP, "org.jellyfin.androidtv", "Jellyfin Media Client"),
    Triple(StartupTargetMode.LAUNCH_APP, "org.videolan.vlc", "VLC Media Player")
)

internal fun BridgeActivity.showStartupAutoLaunchSheet() {
    val tv = connection ?: return
    showSheet("On-Connect Auto-Launch Target") { popup, frame ->
        val body = column()
        capabilityBanner(TvFeature.STARTUP_AUTO_LAUNCH)?.let { banner ->
            body.addView(banner, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(12) })
        }
        val current = loadStartupAutoLaunchConfig(tv.serial)

        val hero = outlinedCard(field, radius = 18, stroke = 1)
        val top = row().apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(text("Auto-Launch When Bridge Connects", 15, bold = true),
                LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f))
            val tone = if (current.isActive) successInk else muted
            addView(text(if (current.isActive) "ACTIVE" else "OFF", 10, tone, bold = true).apply {
                background = card(if (current.isActive) greenBg else surfaceElevated, 8, outlined = !current.isActive)
                setPadding(px(9), px(4), px(9), px(4))
            })
        }
        hero.addView(top)
        val statusText = if (current.isActive) {
            "Current Target: ${current.targetLabel} (${current.targetValue})\nRuns automatically whenever A4 TV Bridge connects to this TV over Wi-Fi (physical IR power-on requires a TV-side launcher)."
        } else {
            "No auto-launch target set. Pick a launcher, app, or real TV HDMI port below — it will launch automatically whenever A4 TV Bridge connects to this TV."
        }
        hero.addView(text(statusText, 12, if (current.isActive) accent else muted, bold = current.isActive).apply {
            setPadding(0, px(4), 0, px(10))
            setLineSpacing(px(2).toFloat(), 1f)
        })

        if (current.isActive) {
            val heroBtns = column()
            val testBtn = button("Test Launch Now", emphasis = true) {
                tvTask({ executeStartupAutoLaunch(current) }) { ok ->
                    if (ok) {
                        report("Launched target: ${current.targetLabel}.", NoticeTone.SUCCESS)
                    } else {
                        report("Could not launch ${current.targetLabel} — confirm the app or HDMI input exists on this TV.", NoticeTone.ERROR)
                    }
                }
            }
            val disableBtn = button("Disable") {
                saveStartupAutoLaunchConfig(tv.serial, StartupAutoLaunchConfig())
                report("Disabled on-connect auto-launch target.", NoticeTone.INFO)
                popup.dismiss()
                showStartupAutoLaunchSheet()
            }
            adaptiveGrid(heroBtns, listOf(testBtn, disableBtn), compactCols = 1, wideCols = 2, gapDp = 8, rowGapDp = 8, compactThresholdDp = 340)
            hero.addView(heroBtns)
        }
        body.addView(hero, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
            bottomMargin = px(12)
        })

        fun addTargetCard(host: LinearLayout, mode: StartupTargetMode, targetVal: String, label: String) {
            val selected = current.mode == mode && current.targetValue == targetVal
            val card = outlinedCard(surfaceElevated, radius = 16, stroke = 1)
            val rowView = row().apply {
                gravity = Gravity.CENTER_VERTICAL
                val col = column().apply {
                    addView(text(label, 14, bold = true))
                    addView(text("${mode.label} · $targetVal", 11, muted).apply {
                        typeface = monoTypeface
                        setPadding(0, px(2), 0, 0)
                    })
                }
                addView(col, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f).apply { marginEnd = px(8) })
                addView(button(if (selected) "Selected" else "Set Target", emphasis = !selected) {
                    val next = StartupAutoLaunchConfig(
                        mode = mode,
                        targetValue = targetVal,
                        targetLabel = label,
                        runOnEveryConnect = true
                    )
                    saveStartupAutoLaunchConfig(tv.serial, next)
                    report("Auto-launch target set to $label.", NoticeTone.SUCCESS)
                    popup.dismiss()
                    showStartupAutoLaunchSheet()
                }, LinearLayout.LayoutParams(BridgeActivity.WRAP, BridgeActivity.WRAP))
            }
            card.addView(rowView)
            host.addView(card, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
                bottomMargin = px(8)
            })
        }

        body.addView(sectionLabel("App & Launcher Targets"),
            LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(6) })

        STARTUP_PRESET_TARGETS.forEach { (mode, targetVal, label) ->
            addTargetCard(body, mode, targetVal, label)
        }

        body.addView(sectionLabel("Detected TV HDMI Inputs"),
            LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { topMargin = px(6); bottomMargin = px(6) })
        val hdmiHost = column().apply {
            addView(text("Scanning real HDMI input IDs from TV…", 12, muted).apply {
                background = card(surfaceElevated, 14, outlined = true)
                setPadding(px(12), px(10), px(12), px(10))
            })
        }
        body.addView(hdmiHost, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
            bottomMargin = px(8)
        })

        attachSheetBody(frame, body)
        frame.addView(button("Close") { popup.dismiss() }, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
            topMargin = px(6)
        })

        tvTask({ readHdmiInputs() }) { inputs ->
            hdmiHost.removeAllViews()
            if (inputs.isEmpty()) {
                hdmiHost.addView(text(
                    "No direct TV HDMI input IDs were exposed by this TV firmware (common on streaming sticks without HDMI-in ports).",
                    12,
                    muted
                ).apply {
                    background = card(surfaceElevated, 14, outlined = true)
                    setPadding(px(12), px(10), px(12), px(10))
                })
            } else {
                inputs.forEach { input ->
                    addTargetCard(hdmiHost, StartupTargetMode.SWITCH_HDMI, input.id, input.label)
                }
            }
            frame.requestLayout()
        }
    }
}
