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
    Triple(StartupTargetMode.LAUNCH_APP, "org.videolan.vlc", "VLC Media Player"),
    Triple(StartupTargetMode.SWITCH_HDMI, "HDMI1", "HDMI 1 Input"),
    Triple(StartupTargetMode.SWITCH_HDMI, "HDMI2", "HDMI 2 Input"),
    Triple(StartupTargetMode.SWITCH_HDMI, "HDMI3", "HDMI 3 Input")
)

internal fun BridgeActivity.showStartupAutoLaunchSheet() {
    val tv = connection ?: return
    showSheet("Startup & Wake Auto-Launch Target") { popup, frame ->
        val body = column()
        val current = loadStartupAutoLaunchConfig(tv.serial)

        val hero = outlinedCard(field, radius = 18, stroke = 1)
        val top = row().apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(text("Always Wake / Connect Into…", 15, bold = true),
                LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f))
            val tone = if (current.isActive) successInk else muted
            addView(text(if (current.isActive) "ACTIVE" else "OFF", 10, tone, bold = true).apply {
                background = card(if (current.isActive) greenBg else surfaceElevated, 8, outlined = !current.isActive)
                setPadding(px(9), px(4), px(9), px(4))
            })
        }
        hero.addView(top)
        val statusText = if (current.isActive) {
            "Current Target: ${current.targetLabel} (${current.targetValue})"
        } else {
            "No startup auto-launch target set. Pick a launcher, app, or HDMI input below so your TV skips stock home-screen ads on wake."
        }
        hero.addView(text(statusText, 12, if (current.isActive) accent else muted, bold = current.isActive).apply {
            setPadding(0, px(4), 0, px(10))
        })

        if (current.isActive) {
            val heroBtns = column()
            val testBtn = button("Test Launch Now", emphasis = true) {
                tvTask({ executeStartupAutoLaunch(current) }) {
                    report("Launched startup target: ${current.targetLabel}.", NoticeTone.SUCCESS)
                }
            }
            val disableBtn = button("Disable") {
                saveStartupAutoLaunchConfig(tv.serial, StartupAutoLaunchConfig())
                report("Disabled startup auto-launch target.", NoticeTone.INFO)
                popup.dismiss()
                showStartupAutoLaunchSheet()
            }
            adaptiveGrid(heroBtns, listOf(testBtn, disableBtn), compactCols = 1, wideCols = 2, gapDp = 8, rowGapDp = 8, compactThresholdDp = 340)
            hero.addView(heroBtns)
        }
        body.addView(hero, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
            bottomMargin = px(12)
        })

        body.addView(sectionLabel("1-Tap Wake & Connect Targets"),
            LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(6) })

        STARTUP_PRESET_TARGETS.forEach { (mode, targetVal, label) ->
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
                    report("Startup auto-launch set to $label.", NoticeTone.SUCCESS)
                    popup.dismiss()
                    showStartupAutoLaunchSheet()
                }, LinearLayout.LayoutParams(BridgeActivity.WRAP, BridgeActivity.WRAP))
            }
            card.addView(rowView)
            body.addView(card, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
                bottomMargin = px(8)
            })
        }

        attachSheetBody(frame, body)
        frame.addView(button("Close") { popup.dismiss() }, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
            topMargin = px(6)
        })
    }
}
