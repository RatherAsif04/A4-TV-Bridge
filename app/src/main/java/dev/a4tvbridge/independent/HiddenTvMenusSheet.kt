package dev.a4tvbridge.independent

import android.view.Gravity
import android.widget.LinearLayout

internal data class HiddenTvMenuTarget(
    val id: String,
    val title: String,
    val subtitle: String,
    val intentAction: String,
    val fallbackComponent: String? = null
)

internal val HIDDEN_TV_SYSTEM_MENUS = listOf(
    HiddenTvMenuTarget(
        "bt_pair",
        "Native Bluetooth Pairing & Accessories",
        "Bypass OEM skins to pair Bluetooth remotes, controllers & headphones",
        "android.settings.BLUETOOTH_SETTINGS",
        "com.android.tv.settings/.accessories.AddAccessoryActivity"
    ),
    HiddenTvMenuTarget(
        "display_hdr",
        "Display, HDR & Resolution Modes",
        "Open native Android TV display resolution, HDR format & match frame rate settings",
        "android.settings.DISPLAY_SETTINGS",
        "com.android.tv.settings/.device.display.DisplayActivity"
    ),
    HiddenTvMenuTarget(
        "sound_earc",
        "Sound Output, eARC & Surround Formats",
        "Open native audio output, digital passthrough & Dolby/DTS format settings",
        "android.settings.SOUND_SETTINGS",
        "com.android.tv.settings/.device.sound.SoundActivity"
    ),
    HiddenTvMenuTarget(
        "dev_options",
        "Developer Options",
        "Jump straight to TV Developer Options (USB/Wireless debugging, logger buffers, GPU)",
        "android.settings.APPLICATION_DEVELOPMENT_SETTINGS",
        "com.android.tv.settings/.system.development.DevelopmentActivity"
    ),
    HiddenTvMenuTarget(
        "manage_apps",
        "Native All Apps & Permissions Manager",
        "View system & user apps, force stop, storage & special app access on TV",
        "android.settings.MANAGE_APPLICATIONS_SETTINGS",
        "com.android.tv.settings/.device.apps.AppsActivity"
    ),
    HiddenTvMenuTarget(
        "captions_a11y",
        "Closed Captions & Accessibility Menu",
        "Native Android TV captioning, TalkBack & accessibility services menu",
        "android.settings.CAPTIONING_SETTINGS",
        "com.android.tv.settings/.system.CaptionSetupActivity"
    ),
    HiddenTvMenuTarget(
        "network_wifi",
        "Native Wi-Fi, Ethernet & IP Settings",
        "Configure static IP, proxy, Ethernet & Wi-Fi networks on TV",
        "android.settings.WIFI_SETTINGS",
        "com.android.tv.settings/.connectivity.NetworkActivity"
    ),
    HiddenTvMenuTarget(
        "date_time",
        "Date, Time & Timezone Settings",
        "Native Android TV automatic time & timezone picker",
        "android.settings.DATE_SETTINGS",
        "com.android.tv.settings/.system.DateTimeActivity"
    ),
    HiddenTvMenuTarget(
        "usage_special",
        "Special App Access & Usage Access",
        "Manage Display Over Other Apps, Usage Stats & Unknown Sources on TV",
        "android.settings.USAGE_ACCESS_SETTINGS"
    ),
    HiddenTvMenuTarget(
        "device_about",
        "About TV, Firmware & System Update",
        "Open native Device Info, build number & system update screen",
        "android.settings.DEVICE_INFO_SETTINGS",
        "com.android.tv.settings/.about.AboutActivity"
    )
)

internal fun TvConnection.openHiddenTvMenu(target: HiddenTvMenuTarget) {
    val actionCmd = "am start --user 0 -a ${shellText(target.intentAction)} >/dev/null 2>&1"
    val fallbackCmd = if (target.fallbackComponent != null) {
        " || am start --user 0 -n ${shellText(target.fallbackComponent)} >/dev/null 2>&1"
    } else ""
    val rootFallback = " || am start --user 0 -a android.settings.SETTINGS >/dev/null 2>&1 || true"
    command(actionCmd + fallbackCmd + rootFallback)
}

internal fun BridgeActivity.showHiddenTvMenusSheet() {
    showSheet("Hidden TV System Menus & Settings") { popup, frame ->
        val body = column()

        val hero = outlinedCard(field, radius = 18, stroke = 1)
        hero.addView(text("Bypass OEM Skins & Restricted TV Menus", 15, bold = true))
        hero.addView(text(
            "Many TV brands (TCL, Hisense, Sony, Xiaomi, Philips, Fire TV) bury native Android TV settings. Tap any menu below to launch it directly on your TV screen.",
            12,
            muted
        ).apply { setPadding(0, px(3), 0, 0) })
        body.addView(hero, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
            bottomMargin = px(12)
        })

        HIDDEN_TV_SYSTEM_MENUS.forEach { item ->
            val card = outlinedCard(surfaceElevated, radius = 16, stroke = 1)
            val rowView = row().apply {
                gravity = Gravity.CENTER_VERTICAL
                val col = column().apply {
                    addView(text(item.title, 14, bold = true))
                    addView(text(item.subtitle, 11, muted).apply { setPadding(0, px(2), 0, 0) })
                }
                addView(col, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f).apply { marginEnd = px(8) })
                addView(button("Open on TV", emphasis = item.id == "dev_options" || item.id == "bt_pair") {
                    tvTask({ openHiddenTvMenu(item) }) {
                        report("Opened ${item.title} on TV.", NoticeTone.SUCCESS)
                    }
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
