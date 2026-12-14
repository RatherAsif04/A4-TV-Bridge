package dev.a4tvbridge.independent

import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ClipDrawable
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.RippleDrawable
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

@Volatile
private var cachedCleanupCatalog: CleanupCatalog? = null

internal fun BridgeActivity.cleanupCatalog(): CleanupCatalog {
    cachedCleanupCatalog?.let { return it }
    val parsed = LinkedHashMap<String, ParsedProfile>()
    val bundled = runCatching {
        assets.open("profiles.json").bufferedReader().use { org.json.JSONObject(it.readText()) }
    }.getOrNull()
    if (bundled != null) {
        val keys = bundled.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            val list = parseProfileList(bundled.optString(key, ""))
            if (list.disabled.isNotEmpty() || list.kept.isNotEmpty()) parsed[key] = list
        }
    }

    val meta = LinkedHashMap<String, ProfileMeta>()
    val bundledMeta = runCatching {
        assets.open("profiles_meta.json").bufferedReader().use { org.json.JSONObject(it.readText()) }
    }.getOrNull()
    if (bundledMeta != null) {
        val keys = bundledMeta.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            val obj = bundledMeta.optJSONObject(key) ?: continue
            meta[key] = ProfileMeta(
                tv = obj.optString("tv", "").trim(),
                os = obj.optString("os", "").trim(),
                brand = obj.optString("brand", "").trim()
            )
        }
    }

    val catalog = CleanupCatalog(parsed, meta)
    cachedCleanupCatalog = catalog
    return catalog
}

private fun BridgeActivity.previousChanges(tv: TvConnection): Set<String> {
    val safe = tv.serial.replace(Regex("[^A-Za-z0-9._-]"), "_").take(64)
    if (safe in setOf("", ".", "..")) return emptySet()
    val journal = java.io.File(filesDir, "tvs/$safe/actions.jsonl")
    if (!journal.isFile || journal.length() > 8 * 1024 * 1024) return emptySet()
    val disabled = mutableSetOf<String>()
    journal.useLines { lines ->
        for (line in lines) {
            val row = runCatching { org.json.JSONObject(line) }.getOrNull() ?: continue
            if (row.optString("phase") != "DONE") continue
            val id = runCatching { packageId(row.optString("target")) }.getOrNull() ?: continue
            when (row.optString("op")) {
                "DISABLE" -> disabled.add(id)
                "ENABLE", "UNINSTALL", "REMOVE", "REINSTALL" -> disabled.remove(id)
            }
        }
    }
    return disabled
}

internal fun BridgeActivity.savedChanges(tv: TvConnection): Set<String> {
    val key = "restore-${tv.serial}"
    if (!preferences.contains(key)) {
        val recovered = previousChanges(tv)
        preferences.edit().putStringSet(key, recovered).apply()
        return recovered
    }
    return preferences.getStringSet(key, emptySet()).orEmpty()
}

internal fun BridgeActivity.syncedChanges(tv: TvConnection): Set<String> {
    val local = savedChanges(tv)
    val remote = runCatching { tv.readTvDisabledLog() }.getOrDefault(emptySet())
    val merged = local + remote
    if (merged.size > local.size) {
        preferences.edit().putStringSet("restore-${tv.serial}", merged).apply()
    }
    return merged
}

internal fun BridgeActivity.updateRestore(tv: TvConnection, id: String, disabled: Boolean) {
    val key = "restore-${tv.serial}"
    val changes = savedChanges(tv)
    val changed = if (disabled) changes + id else changes - id
    check(preferences.edit().putStringSet(key, changed).commit()) { "The TV change could not be saved locally." }
}

internal fun BridgeActivity.rememberDisabled(tv: TvConnection, id: String) {
    tv.togglePackage(id, false)
    updateRestore(tv, id, true)
    tv.recordTvDisabled(id, true)
}

internal fun BridgeActivity.rememberEnabled(tv: TvConnection, id: String) {
    tv.togglePackage(id, true)
    updateRestore(tv, id, false)
    tv.recordTvDisabled(id, false)
}

internal fun BridgeActivity.care() {
    val tv = connection ?: return
    val changes = savedChanges(tv).size
    fun featureTile(
        title: String,
        icon: Mark,
        detail: String,
        feature: TvFeature,
        selected: Boolean = false,
        click: () -> Unit
    ): Tile {
        val compat = tv.compatFor(feature)
        return Tile(
            title = title,
            icon = icon,
            detail = detail,
            selected = selected,
            badge = compat.badge,
            badgeTone = compat.tone,
            click = click
        )
    }
    if (isLiteMode()) {
        val sleepSnap = SleepTimerSession.snapshot
        val sleepDetail = if (sleepSnap.active) {
            "Active · ${formatSleepCountdown(sleepSnap.remainingSeconds)} remaining"
        } else {
            "Auto-pause & sleep TV on a countdown"
        }
        pageHeader("TV Care", "Essential TV cleanup, storage, ad-blocking & comfort controls")
        content.addView(sectionLabel("Essential TV tools"),
            LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { topMargin = px(2); bottomMargin = px(8) })
        tiles(content, 1,
            featureTile("Clean Up TV", Mark.CLEAN, if (changes > 0) "$changes off · CleanYourTV ($CLEAN_YOUR_TV_LIST_COUNT lists)" else "CleanYourTV auto-scan & safety guards", TvFeature.CLEAN_UP) { show(Panel.CLEAN) },
            featureTile("Free up space", Mark.STORAGE, "Clear app caches & check storage", TvFeature.FREE_SPACE) { show(Panel.SPACE) },
            featureTile("Block Ads", Mark.SHIELD, "Private DNS ad blocking", TvFeature.BLOCK_ADS) { showDnsOptions() },
            featureTile("Restore", Mark.RESTORE, if (changes > 0) "$changes recorded" else "Undo cleanup & animation changes", TvFeature.RESTORE) { show(Panel.RESTORE) },
            featureTile("Home & Themes", Mark.HOME, "Launchers & 4 clean-room 1080p themes", TvFeature.HOME_THEMES) { show(Panel.HOME) },
            featureTile("Screensaver & Display", Mark.DISPLAY, "Aerial Views switcher, timeout, Stay Awake & HDMI-CEC", TvFeature.DISPLAY_SCREENSAVER) { show(Panel.DISPLAY) },
            featureTile("TV Sleep Timer", Mark.TIMER, sleepDetail, TvFeature.SLEEP_TIMER, selected = sleepSnap.active) { showSleepTimerSheet() },
            featureTile("Power Menu", Mark.POWER, "Sleep, Wake, Restart & Power Off", TvFeature.POWER_MENU) { showPowerMenuSheet() }
        )

        val switchCard = outlinedCard(field, radius = 18, stroke = 1)
        val switchRow = row().apply {
            val iconBox = FrameLayout(this@care).apply {
                background = card(tint, 11, outlined = false).apply { setStroke(px(1), accent) }
                addView(Glyph(this@care, Mark.TUNE, accent, 18),
                    FrameLayout.LayoutParams(px(20), px(20), Gravity.CENTER))
            }
            addView(iconBox, LinearLayout.LayoutParams(px(36), px(36)).apply { marginEnd = px(12) })
            val copy = column().apply {
                addView(text("Lite Mode Active", 15, ink, bold = true))
                addView(text("Switch to Advanced mode in Settings to unlock all 60+ power tools, diagnostics & ADB Shell.", 12, muted).apply {
                    setPadding(0, px(2), 0, 0)
                    setLineSpacing(px(2).toFloat(), 1f)
                })
            }
            addView(copy, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f))
        }
        switchCard.addView(switchRow, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(10) })
        switchCard.addView(button("Switch to Advanced Mode") {
            setAppMode(AppMode.ADVANCED)
            refresh()
            report("Switched to Advanced mode.", NoticeTone.SUCCESS)
        }, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP))
        content.addView(switchCard, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { topMargin = px(6); bottomMargin = px(14) })
        return
    }

    pageHeader("TV Care", "Clean bloatware, verify drift, block ads & restore changes")
    content.addView(sectionLabel("Cleanup, storage and backups"),
        LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { topMargin = px(2); bottomMargin = px(8) })
    tiles(content, 1,
        featureTile("Clean Up TV", Mark.CLEAN, if (changes > 0) "$changes off · CleanYourTV ($CLEAN_YOUR_TV_LIST_COUNT lists)" else "CleanYourTV auto-scan & safety guards", TvFeature.CLEAN_UP) { show(Panel.CLEAN) },
        featureTile("Check my TV", Mark.CHECK, "Detect drift, re-enabled apps & safety", TvFeature.CHECK_TV) { show(Panel.CHECK) },
        featureTile("Free up space", Mark.STORAGE, "Clear app caches & check storage", TvFeature.FREE_SPACE) { show(Panel.SPACE) },
        featureTile("Orphaned .APK, Temp & Thumbnail Junk Sweeper", Mark.CLEAN, "Scan & delete leftover APK installers, thumbnails & crash dumps on TV", TvFeature.JUNK_SWEEPER) { show(Panel.JUNK_SWEEPER) },
        featureTile("Kodi / SmartTube / Jellyfin Cache Optimizer", Mark.CLEAN, "Prune replaceable poster thumbnails & artwork caches without touching logins", TvFeature.MEDIA_CACHE_OPT) { show(Panel.MEDIA_CACHE_OPT) },
        featureTile("Restore", Mark.RESTORE, if (changes > 0) "$changes recorded" else "Undo cleanup & animation changes", TvFeature.RESTORE) { show(Panel.RESTORE) },
        featureTile("Backup & Restore", Mark.DOCUMENT, "Export apps & settings to JSON or restore after reset", TvFeature.BACKUP_RESTORE) { show(Panel.BACKUP) },
        featureTile("App Config & Profile Migrator", Mark.DOCUMENT, "Backup & clone SmartTube, Kodi, VLC & Nova settings between TVs", TvFeature.APP_MIGRATOR) { show(Panel.APP_MIGRATOR) }
    )

    val sleepSnap = SleepTimerSession.snapshot
    val sleepDetail = if (sleepSnap.active) {
        "Active · ${formatSleepCountdown(sleepSnap.remainingSeconds)} remaining"
    } else {
        "Auto-pause & sleep TV on a countdown"
    }
    val kidsLocked = isKidsModeLocked(tv.serial)
    val kidsDetail = if (kidsLocked) {
        "Active · ${loadKidsFreezePackages(tv.serial).size} app(s) frozen"
    } else {
        "Freeze selected TV apps with 1 tap & optional 4-digit PIN"
    }

    fun addCareCollapsibleCategory(
        title: String,
        subtitle: String,
        icon: Mark,
        vararg items: Tile
    ) {
        val wrapper = outlinedCard(field, radius = 18, stroke = 1).apply {
            setPadding(0, 0, 0, 0)
        }
        val body = column().apply {
            visibility = View.GONE
            setPadding(px(12), 0, px(12), px(12))
        }
        tiles(body, 1, *items)

        val chevron = text("▾", 16, accent, bold = true)
        val countPill = text("${items.size} tools", 11, accent, bold = true).apply {
            background = card(tint, 9, outlined = false)
            setPadding(px(9), px(4), px(9), px(4))
        }
        val header = row().apply {
            background = RippleDrawable(ColorStateList.valueOf(ripple), null, card(radius = 18))
            minimumHeight = px(64)
            setPadding(px(14), px(12), px(14), px(12))
            isClickable = true
            isFocusable = true
            contentDescription = "$title — ${items.size} tools"

            val iconBox = FrameLayout(this@care).apply {
                background = card(if (dark) surfaceElevated else tint, 11, outlined = false).apply {
                    setStroke(px(1), edge)
                }
                addView(Glyph(this@care, icon, accent, 18),
                    FrameLayout.LayoutParams(px(20), px(20), Gravity.CENTER))
            }
            addView(iconBox, LinearLayout.LayoutParams(px(36), px(36)).apply { marginEnd = px(12) })

            val copy = column().apply {
                addView(text(title, 15, bold = true))
                addView(text(subtitle, 12, muted).apply {
                    setPadding(0, px(2), 0, 0)
                })
            }
            addView(copy, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f).apply { marginEnd = px(8) })
            addView(countPill, LinearLayout.LayoutParams(BridgeActivity.WRAP, BridgeActivity.WRAP).apply { marginEnd = px(8) })
            addView(chevron)

            setOnClickListener {
                val expanding = body.visibility != View.VISIBLE
                body.visibility = if (expanding) View.VISIBLE else View.GONE
                chevron.text = if (expanding) "▴" else "▾"
            }
        }
        wrapper.addView(header, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP))
        wrapper.addView(body, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP))
        content.addView(wrapper, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(10) })
    }

    content.addView(sectionLabel("Specialized toolboxes · Tap to expand"),
        LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { topMargin = px(8); bottomMargin = px(8) })

    addCareCollapsibleCategory(
        "Performance, RAM & Thermal",
        "RAM/ZRAM optimizer, task manager, FPS/thermal & boot control",
        Mark.SPEED,
        featureTile("Performance & Display Tweaks", Mark.TUNE, "Trim RAM/caches, font scale, DPI & frame rate", TvFeature.PERFORMANCE_TWEAKS) { show(Panel.TWEAKS) },
        featureTile("RAM ZRAM & Low-Memory Optimizer", Mark.SPEED, "Inspect ZRAM swap pressure & optimize RAM for 1–2 GB RAM TVs", TvFeature.ZRAM_OPTIMIZER) { show(Panel.ZRAM_OPTIMIZER) },
        featureTile("Live CPU & RAM Task Manager", Mark.SPEED, "Per-app live CPU % & RAM inspector with 1-tap Force Stop & Cache Clear", TvFeature.TASK_MANAGER) { show(Panel.TASK_MANAGER) },
        featureTile("FPS, Frame-Drop & Thermal Monitor", Mark.TEMP, "Live SoC temp chart, frame jank & on-TV refresh/GPU overlays", TvFeature.THERMAL_FPS) { show(Panel.THERMAL_FPS) },
        featureTile("Auto-Start & Boot Manager", Mark.POWER, "Restrict apps from auto-starting at boot without uninstalling", TvFeature.BOOT_MANAGER) { show(Panel.BOOT_MANAGER) },
        featureTile("Per-App Doze & Standby Keep-Alive Whitelist", Mark.POWER, "Stop Android TV from killing VPNs, Tailscale, Plex or Syncthing during sleep", TvFeature.DOZE_WHITELIST) { show(Panel.DOZE_WHITELIST) },
        featureTile("Internal & USB Storage Speed Benchmark", Mark.SPEED, "Measure real sequential Write & cached Read MB/s on internal flash & USB drives", TvFeature.STORAGE_BENCHMARK) { show(Panel.STORAGE_BENCHMARK) },
        featureTile("HDMI-CEC & WakeLock Inspector", Mark.HDMI, "See why your TV turned on by itself, tune CEC wake flags & block WakeLocks", TvFeature.CEC_WAKE) { show(Panel.CEC_WAKE) }
    )

    addCareCollapsibleCategory(
        "Security, Privacy, Updates & Profiles",
        "Permission audit, mic/camera kill-switch, OTA blocker & Kids Mode",
        Mark.SHIELD,
        featureTile("TV Security & Privacy Audit", Mark.SHIELD, "Audit ADB security, SELinux & revoke risky app permissions", TvFeature.SECURITY_AUDIT) { show(Panel.SECURITY_AUDIT) },
        featureTile("Installed App Permission Matrix", Mark.SHIELD, "See which apps hold Mic, Camera, Location & Storage grants with 1-tap revoke", TvFeature.PERMISSION_MATRIX) { show(Panel.PERMISSION_MATRIX) },
        featureTile("TV Mic, Camera & Assistant Privacy Kill-Switch", Mark.SHIELD, "Mute TV microphone/camera hardware sensors & opt out of TV ad telemetry", TvFeature.PRIVACY_KILL_SWITCH) { showPrivacyKillSwitchSheet() },
        featureTile("System OTA Firmware Blocker & Guard", Mark.SHIELD, "Freeze forced OEM/Google/Fire TV OS firmware updaters before they break launchers", TvFeature.OTA_BLOCKER) { show(Panel.OTA_BLOCKER) },
        featureTile("Play Store Auto-Update Blocker & Version Freeze", Mark.LOCK, "Stop Google Play from overwriting sideloaded Kodi, SmartTube or custom APKs", TvFeature.AUTO_UPDATE_GUARD) { show(Panel.AUTO_UPDATE_GUARD) },
        featureTile("App Freeze / Kids Mode", Mark.LOCK, kidsDetail, TvFeature.KIDS_MODE, selected = kidsLocked) { show(Panel.KIDS_MODE) },
        featureTile("Multi-User & Restricted Guest Profiles", Mark.LOCK, "Create restricted Kids/Guest TV profiles & switch users over ADB", TvFeature.MULTI_USER) { show(Panel.MULTI_USER) },
        featureTile("Accessibility Service Manager & Auto-Repair", Mark.SHIELD, "Fix Projectivy / Button Mapper turning off & snapshot active accessibility services", TvFeature.ACCESSIBILITY_MGR) { show(Panel.ACCESSIBILITY_MGR) },
        featureTile("App Crash Loop Rescue & Safe-Mode Doctor", Mark.BUG, "Detect apps stuck in crash/ANR loops, fix black-screen flickers & rollback updates", TvFeature.CRASH_DOCTOR) { show(Panel.CRASH_DOCTOR) },
        featureTile("TV Notifications & Toast Suppressor", Mark.SHIELD, "Cinema Do Not Disturb mode, inspect TV banners & block pop-up toasts", TvFeature.NOTIF_DND) { show(Panel.NOTIF_DND) }
    )

    addCareCollapsibleCategory(
        "Network, Ad-Blocking & VPN",
        "Private DNS, DNS benchmark, Wi-Fi manager, VPN & traffic monitor",
        Mark.WIFI,
        featureTile("Block Ads", Mark.SHIELD, "Private DNS ad blocking", TvFeature.BLOCK_ADS) { showDnsOptions() },
        featureTile("Live DNS Speed Benchmark & Ad-Block Verifier", Mark.SHIELD, "Benchmark DNS server ping on TV, verify ad blocking & apply fastest server", TvFeature.DNS_BENCHMARK) { show(Panel.DNS_BENCHMARK) },
        featureTile("Hosts File Inspector & Custom Private DNS", Mark.SHIELD, "Inspect /system/etc/hosts & configure NextDNS or ControlD DNS-over-TLS", TvFeature.HOSTS_DOH) { show(Panel.HOSTS_DOH) },
        featureTile("TV VPN Tunnel Monitor & Kill-Switch Guard", Mark.LOCK, "Verify tun0/wg0 VPN tunnel, exit IP & open Always-On VPN settings", TvFeature.VPN_MONITOR) { show(Panel.VPN_MONITOR) },
        featureTile("TV Wi-Fi Network Manager", Mark.WIFI, "Switch saved Wi-Fi networks or join a new SSID/hotspot from phone", TvFeature.WIFI_MANAGER) { show(Panel.WIFI_MANAGER) },
        featureTile("Ethernet & Wi-Fi IP, Gateway & DNS Config", Mark.WIFI, "Inspect live IPv4/subnet/gateway/DNS config and flush TV DNS resolver cache", TvFeature.NET_IFACE_CONFIG) { show(Panel.NET_IFACE_CONFIG) },
        featureTile("Hotel / Travel Wi-Fi Captive Portal Helper", Mark.WIFI, "Open hotel captive portal web sign-in on TV & toggle portal checks", TvFeature.CAPTIVE_PORTAL) { showCaptivePortalHelperSheet() },
        featureTile("Network & Streaming Test", Mark.SPEED, "Router ping, internet latency, packet loss & 4K readiness", TvFeature.NET_DIAG) { show(Panel.NET_DIAG) },
        featureTile("Per-App Network & Bandwidth Monitor", Mark.SPEED, "Per-app RX/TX bandwidth & 1-tap background data blocker", TvFeature.NET_TRAFFIC) { show(Panel.NET_TRAFFIC) },
        featureTile("Wireless ADB Auto-Heal & Port 5555 Lock", Mark.WIFI, "Auto-recover rotated Android 11–14+ ports & persist fixed port 5555", TvFeature.ADB_AUTO_HEAL) { showAdbAutoHealSheet() }
    )

    addCareCollapsibleCategory(
        "Display, Audio & Calibration",
        "Screensaver, HDMI, 4K HDR/Widevine, Bluetooth audio & lip-sync",
        Mark.DISPLAY,
        featureTile("Screensaver & Display", Mark.DISPLAY, "Aerial Views switcher, timeout, Stay Awake & HDMI-CEC", TvFeature.DISPLAY_SCREENSAVER) { show(Panel.DISPLAY) },
        featureTile("HDMI Input Switcher", Mark.HDMI, "Jump straight to HDMI 1 / 2 / 3 / eARC ports", TvFeature.HDMI_SWITCHER) { showHdmiInputSwitcherSheet() },
        featureTile("HDMI Resolution & Refresh Rate Switcher", Mark.DISPLAY, "Switch 23.976Hz / 24Hz / 50Hz / 60Hz / 120Hz & 4K/1080p hardware display modes", TvFeature.DISPLAY_MODES) { show(Panel.DISPLAY_MODES) },
        featureTile("TV Screen Calibration, Overscan & OLED Suite", Mark.DISPLAY, "Adjust wm overscan margins & project lossless OLED uniformity / dead-pixel slides", TvFeature.SCREEN_CALIBRATION) { show(Panel.SCREEN_CALIBRATION) },
        featureTile("4K HDR & Audio Codec Inspector", Mark.DISPLAY, "Dolby Vision, HDR10+, AV1, HEVC 10-bit, Atmos & HDMI passthrough", TvFeature.CODEC_HDR) { show(Panel.CODEC_HDR) },
        featureTile("Widevine DRM (L1 / L3) & HDCP 2.2 Inspector", Mark.CHECK, "Verify Widevine L1 & HDCP 2.2 streaming certification for 4K Netflix, Prime & Disney+", TvFeature.WIDEVINE_DRM) { showWidevineDrmInspectorSheet() },
        featureTile("Night Comfort & Accessibility", Mark.DISPLAY, "Night Light warm filter, Mono Audio, balance & high-contrast", TvFeature.COMFORT_ACCESSIBILITY) { showComfortAccessibilitySheet() },
        featureTile("TV Subtitle & Closed Caption Style Customizer", Mark.DISPLAY, "Customize TV caption font size, Yellow-on-Black, drop-shadow & background", TvFeature.CAPTION_STYLE) { show(Panel.CAPTION_STYLE) },
        featureTile("Bluetooth & Audio Switcher", Mark.HEADPHONES, "Headphones/soundbar connect, Closed Captions & Late-Night Mode", TvFeature.BT_AUDIO) { showBluetoothAudioSheet() },
        featureTile("Private Listening & BT Latency Tuner", Mark.HEADPHONES, "Tune Bluetooth A2DP offload, independent earbud volume & AudioFlinger buffer delay", TvFeature.BT_LATENCY) { showBluetoothLowLatencySheet() },
        featureTile("TV Bluetooth Audio A2DP Codec Inspector", Mark.HEADPHONES, "Inspect negotiated Bluetooth audio codec (LDAC, aptX HD, AAC, SBC), kHz & bit depth", TvFeature.BT_CODEC) { showBluetoothCodecInspectorSheet() },
        featureTile("Audio Surround & Lip-Sync Settings", Mark.HEADPHONES, "Configure digital surround output & jump to TV native lip-sync / EQ settings", TvFeature.AUDIO_SYNC_EQ) { show(Panel.AUDIO_SYNC_EQ) },
        featureTile("Bluetooth Remote, Gamepad & Headphone Battery", Mark.BLUETOOTH, "Inspect live battery % for paired TV remotes, controllers & headphones", TvFeature.BT_BATTERY) { showBluetoothBatterySheet() },
        featureTile("TV Photo Frame Album Sync", Mark.PHOTO, "Sync favorite phone photos to your TV screensaver folder", TvFeature.PHOTO_FRAME) { show(Panel.PHOTO_FRAME) }
    )

    addCareCollapsibleCategory(
        "Apps, Remote, Media & System Utilities",
        "Sideloading, USB storage, remote modes, routines, clock & diagnostics",
        Mark.SETTINGS,
        featureTile("Direct TV-Side URL & APK Downloader", Mark.DOWNLOAD, "Download APKs & media directly onto TV from URLs without double Wi-Fi hop", TvFeature.TV_DOWNLOADER) { show(Panel.TV_DOWNLOADER) },
        featureTile("TV APK Extractor & Backup", Mark.DOWNLOAD, "Pull & share installed TV APKs or batch-zip backups", TvFeature.APK_EXTRACTOR) { show(Panel.APK_EXTRACTOR) },
        featureTile("Sideloaded App Force-Landscape Rotator", Mark.DISPLAY, "Force portrait phone APKs into 16:9 widescreen landscape on TV", TvFeature.FORCE_LANDSCAPE) { showForceLandscapeRotatorSheet() },
        featureTile("Picture-in-Picture (PiP) Enabler", Mark.VIDEO, "Dock video into a floating corner window & enable PiP for media apps", TvFeature.PIP_ENABLER) { show(Panel.PIP_ENABLER) },
        featureTile("Split-Screen & Freeform Multi-Window Mode", Mark.TV, "Unlock freeform multi-window & launch 2 TV apps side-by-side (e.g. Sports + Stats)", TvFeature.MULTI_WINDOW) { show(Panel.MULTI_WINDOW) },
        featureTile("USB Drive & External Storage Manager", Mark.STORAGE, "Inspect USB flash drives/SSDs, browse files & safely eject/mount", TvFeature.USB_STORAGE) { show(Panel.USB_STORAGE) },
        featureTile("Adoptable Storage & Move Apps to USB", Mark.STORAGE, "Enable Force Allow on External & migrate heavy TV apps to a USB drive", TvFeature.ADOPTABLE_STORAGE) { show(Panel.ADOPTABLE_STORAGE) },
        featureTile("1-Tap Kodi / VLC Subtitle & M3U Playlist Pusher", Mark.UPLOAD, "Push .SRT / .ASS / .VTT subtitles or .M3U playlists straight to TV media folders", TvFeature.SUBTITLE_PUSHER) { show(Panel.SUBTITLE_PLAYLIST_PUSHER) },
        featureTile("Instant Local Media Caster", Mark.CAST, "Stream phone videos, music & photos directly to TV over LAN", TvFeature.MEDIA_CAST) { show(Panel.MEDIA_CAST) },
        featureTile("LAN Media Server (SMB / NAS / Jellyfin / Plex)", Mark.CAST, "Discover home SMB/NAS/Jellyfin/Plex shares, test ping & open in VLC/Kodi", TvFeature.LAN_SERVERS) { show(Panel.LAN_SERVERS) },
        featureTile("Simple Family / Guest Remote Mode", Mark.REMOTE, "Clutter-free XL remote with Power, Volume, D-Pad & 4 favorite app tiles", TvFeature.SIMPLE_REMOTE) { showSimpleFamilyRemoteSheet { code -> sendInput { key(code) } } },
        featureTile("Touchpad · Virtual Mouse & 2-Finger Scroll", Mark.REMOTE, "On-screen cursor click, long-press & 2-finger scroll for sideloaded apps", TvFeature.VIRTUAL_MOUSE) { showVirtualMouseSheet() },
        featureTile("Virtual Gamepad Controller", Mark.GAMEPAD, "Tactile D-Pad, A/B/X/Y & L1/R1/L2/R2 controller for Moonlight & games", TvFeature.VIRTUAL_GAMEPAD) { showVirtualGamepadSheet() },
        featureTile("TV Channels, Tuner & IPTV Keypad", Mark.TV, "0–9 number pad, CH+/CH−, Guide/EPG, Last CH & Red/Green/Yellow/Blue", TvFeature.CHANNEL_ZAPPER) { showChannelZapperSheet() },
        featureTile("Physical Remote Button Remapper", Mark.KEY, "Sniff & remap physical remote keys to apps or macros over Wi-Fi ADB", TvFeature.KEY_REMAPPER) { show(Panel.KEY_INSPECTOR) },
        featureTile("TV Virtual Keyboard (IME) & Auto-Hide", Mark.KEY, "Auto-hide giant on-screen TV keyboard & switch active TV input methods", TvFeature.IME_KEYBOARD) { showImeKeyboardManagerSheet() },
        featureTile("Quick Snippets & 15s Auto-Wipe Login Vault", Mark.KEY, "Beam saved emails, IPTV URLs & masked passwords with 15s clipboard wipe", TvFeature.QUICK_SNIPPETS) { showQuickSnippetsSheet() },
        featureTile("Scan TV Screen (QR, URL & Activation Code Reader)", Mark.CAMERA, "Decode TV on-screen QR codes, URLs & 6–8 char login codes directly on phone", TvFeature.TV_SCREEN_SCAN) { showTvScreenActivationSheet() },
        featureTile("TV Ambient Clock HUD & Family Intercom Banner", Mark.TV, "Flash time/status HUD or beam household notes ('Dinner is ready!') to TV screen", TvFeature.TV_HUD_INTERCOM) { showTvHudAndIntercomSheet() },
        featureTile("On-Connect Auto-Launch Target", Mark.POWER, "Automatically launch SmartTube, Jellyfin, Kodi or a TV HDMI port when Bridge connects", TvFeature.STARTUP_AUTO_LAUNCH) { showStartupAutoLaunchSheet() },
        featureTile("TV Routines, Macros & Schedules", Mark.SCHEDULE, "1-tap multi-step shortcuts, live recorder & time automations", TvFeature.ROUTINES) { show(Panel.ROUTINES) },
        featureTile("Smart Home & LAN Webhook Triggers", Mark.SPARK, "1-tap Home Assistant, WLED & Philips Hue Movie Mode HTTP webhooks over LAN", TvFeature.SMART_HOME_WEBHOOKS) { show(Panel.SMART_HOME_WEBHOOKS) },
        featureTile("Multi-TV Switcher", Mark.TV, "Live online status, 1-tap switch, WoL & Sleep All TVs", TvFeature.MULTI_TV) { showMultiTvSwitcherSheet() },
        featureTile("Power Menu", Mark.POWER, "Sleep, Wake, Restart, Power Off, Recovery & Wake-on-LAN", TvFeature.POWER_MENU) { showPowerMenuSheet() },
        featureTile("TV Sleep Timer", Mark.TIMER, sleepDetail, TvFeature.SLEEP_TIMER, selected = sleepSnap.active) { showSleepTimerSheet() },
        featureTile("TV Clock, NTP & Timezone Fixer", Mark.TIMER, "Fix HTTPS certificate errors after power loss with 1-tap NTP & timezone sync", TvFeature.CLOCK_NTP) { show(Panel.CLOCK_NTP) },
        featureTile("Hidden TV System Menus & Native Settings", Mark.SETTINGS, "Jump straight to hidden Android TV settings blocked by stock launchers", TvFeature.HIDDEN_MENUS) { showHiddenTvMenusSheet() },
        featureTile("App Usage Dashboard", Mark.CHART, "Interactive screen time & launch frequency charts", TvFeature.APP_USAGE) { show(Panel.USAGE) },
        featureTile("TV Diagnostic Health Report Exporter", Mark.DOCUMENT, "Export a privacy-scrubbed single-page Markdown/Text TV health dossier", TvFeature.DIAGNOSTIC_REPORT) { showDiagnosticReportExporterSheet() },
        featureTile("Logcat Inspector", Mark.BUG, "Filtered TV crash, warning & app logs", TvFeature.LOGCAT) { show(Panel.LOGCAT) },
        featureTile("Device Info", Mark.INFO, "Live CPU, memory & network telemetry", TvFeature.DEVICE_INFO) { show(Panel.INFO) },
        featureTile("Home & Themes", Mark.HOME, "Launchers & 4 clean-room 1080p themes", TvFeature.HOME_THEMES) { show(Panel.HOME) }
    )
}

internal fun BridgeActivity.recordSystemRemoval(tv: TvConnection, id: String, removed: Boolean) {
    val key = "restore-system-${tv.serial}"
    val saved = preferences.getStringSet(key, emptySet()).orEmpty()
    check(preferences.edit().putStringSet(key, if (removed) saved + id else saved - id).commit()) {
        "The TV change could not be saved locally."
    }
}

internal fun BridgeActivity.restoreApps() {
    val tv = connection ?: return
    val owner = content
    val animBackupKey = "anim-before-${tv.serial}"
    pageHeader("Restore", "Undo Clean Up TV changes: turn disabled apps back on and restore animation scales")
    val topActions = column()
    content.addView(topActions)
    val list = column()
    content.addView(list)

    val savedAnim = preferences.getString(animBackupKey, null)
    if (!savedAnim.isNullOrBlank()) {
        topActions.addView(button("Restore original TV animation scales") {
            confirm("Restore animation scales?", "Puts window, transition, and animator scales back to their pre-cleanup values.") {
                val values = savedAnim.split(',')
                if (values.size == 3) {
                    tvTask({
                        writeAnimationScales(values)
                        preferences.edit().remove(animBackupKey).apply()
                    }) {
                        report("Original animation scales restored.")
                        refresh()
                    }
                }
            }
        }, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(10) })
    }

    val removed = preferences.getStringSet("restore-system-${tv.serial}", emptySet()).orEmpty()
    for (id in removed.sorted()) {
        tiles(list, 1, Tile(displayName(id), Mark.RESTORE, "$id · Reinstall system app") {
            confirm("Reinstall app?", id) {
                tvTask({ reinstallSystemApp(id); recordSystemRemoval(this, id, false) }) { refresh() }
            }
        })
    }
    tvTask({
        val remembered = syncedChanges(this)
        installed().filter { !it.enabled && it.id in remembered }
    }) { disabled ->
        if (content !== owner) return@tvTask
        if (disabled.size >= 2) {
            topActions.addView(button("Turn all ${disabled.size} apps back on", emphasis = true) {
                confirm("Restore all ${disabled.size} apps?", "Turns every recorded disabled app back on for this TV.") {
                    runBatchToggle(tv, disabled.map { CleanupItem(it.id, "") }, enable = true, host = list) { done, skipped, _ ->
                        val summary = if (skipped.isEmpty()) "Restored ${done.size} app(s)."
                        else "Restored ${done.size} app(s), ${skipped.size} could not be restored."
                        report(summary)
                        refresh()
                    }
                }
            }, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(12) })
        }
        if (disabled.isEmpty() && removed.isEmpty() && savedAnim.isNullOrBlank()) {
            list.addView(inlineStatusCard("No recorded apps are currently disabled."),
                LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(8) })
            return@tvTask
        }
        for (app in disabled) {
            list.addView(appActionRow(app.id, app.id, "Turn back on", selected = false) {
                confirm("Restore this app?", app.id) {
                    tvTask({ rememberEnabled(this, app.id) }) {
                        report("${displayName(app.id)} restored.")
                        refresh()
                    }
                }
            }, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(8) })
        }
    }
}

private fun BridgeActivity.inlineStatusCard(value: String): TextView = text(value, 15).apply {
    background = card(field, corner, outlined = true)
    setPadding(px(15), px(15), px(15), px(15))
}

private fun BridgeActivity.roundedProgress(): ProgressBar =
    ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
        max = 100
        progress = 0
        progressDrawable = LayerDrawable(arrayOf(
            card(edge, 6, outlined = false),
            ClipDrawable(card(accent, 6, outlined = false), Gravity.START, ClipDrawable.HORIZONTAL)
        )).apply {
            setId(0, android.R.id.background)
            setId(1, android.R.id.progress)
        }
    }

private fun BridgeActivity.appActionRow(
    pkgId: String,
    subtitle: String,
    badgeLabel: String,
    selected: Boolean,
    onClick: () -> Unit
): View = row().apply {
    val bg = card(if (selected) tint else field, 16, outlined = true).apply {
        if (selected) setStroke(px(1), if (dark) 0xFF1E3A5F.toInt() else accent)
    }
    background = RippleDrawable(ColorStateList.valueOf(ripple), bg, null)
    setPadding(px(12), px(11), px(12), px(11))
    addView(appBadge(pkgId), LinearLayout.LayoutParams(px(36), px(36)))
    val copy = column().apply {
        addView(text(displayName(pkgId), 15, bold = true))
        if (subtitle.isNotBlank()) {
            addView(text(subtitle, 12, muted).apply { setPadding(0, px(2), 0, 0) })
        }
    }
    addView(copy, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f).apply { marginStart = px(10); marginEnd = px(8) })
    if (badgeLabel.isNotBlank()) {
        addView(text(badgeLabel, 11, if (selected) accent else muted, bold = true).apply {
            background = card(if (selected) surface else field, 9, outlined = true)
            setPadding(px(9), px(4), px(9), px(4))
        })
    }
    isClickable = true
    isFocusable = true
    contentDescription = displayName(pkgId)
    setOnClickListener { onClick() }
}

private fun BridgeActivity.cleanupCheckRow(
    item: CleanupItem,
    totalLists: Int,
    checked: Boolean,
    onClick: () -> Unit
): View = row().apply {
    val rowBg = card(field, 16, outlined = false).apply {
        setStroke(px(1), if (checked) accent else edge)
    }
    background = interactiveBackground(rowBg, radius = 16)
    minimumHeight = px(56)
    setPadding(px(13), px(12), px(13), px(12))

    // Rounded checkbox matching 03-cleanup-tv.png
    val checkbox = FrameLayout(this@cleanupCheckRow).apply {
        background = if (checked) {
            card(accentStrong, 7, outlined = false).apply { setStroke(px(1), accent) }
        } else {
            card(Color.TRANSPARENT, 7, outlined = false).apply { setStroke(px(2), dim) }
        }
        if (checked) {
            addView(text("✓", 14, Color.WHITE, bold = true), FrameLayout.LayoutParams(BridgeActivity.WRAP, BridgeActivity.WRAP, Gravity.CENTER))
        }
    }
    addView(checkbox, LinearLayout.LayoutParams(px(24), px(24)))

    val tallyText = when {
        item.disabledCount > 0 && totalLists > 0 -> {
            val totalVotes = (item.disabledCount + item.keptCount).coerceAtLeast(item.disabledCount)
            val pct = ((item.disabledCount * 100) / totalVotes.coerceAtLeast(1)).coerceIn(1, 100)
            "$pct% off · ${item.disabledCount} TVs" + if (item.note.isNotBlank()) " · ${item.note}" else ""
        }
        item.note.isNotBlank() -> item.note
        else -> "CleanYourTV recommended"
    }

    val copy = column().apply {
        addView(text(displayName(item.id), 15, bold = true))
        addView(text(item.id, 11, dim).apply {
            typeface = monoTypeface
            setPadding(0, px(2), 0, 0)
            isSingleLine = true
            ellipsize = android.text.TextUtils.TruncateAt.END
        })
        addView(text(tallyText, 11, if (checked) accent else dim, bold = true).apply {
            setPadding(0, px(3), 0, 0)
            maxLines = 2
            ellipsize = android.text.TextUtils.TruncateAt.END
        })
    }
    addView(copy, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f).apply { marginStart = px(12) })
    isClickable = true
    isFocusable = true
    contentDescription = "${displayName(item.id)}, ${if (checked) "selected" else "not selected"}"
    setOnClickListener { onClick() }
}

private fun formatItemSubtitle(item: CleanupItem, totalLists: Int): String {
    val tally = when {
        item.disabledCount > 0 && item.keptCount > 0 && totalLists > 0 ->
            "Disabled in ${item.disabledCount}/$totalLists CleanYourTV lists · kept in ${item.keptCount}"
        item.disabledCount > 0 && totalLists > 0 ->
            "Disabled in ${item.disabledCount}/$totalLists CleanYourTV lists"
        else -> ""
    }
    return listOf(item.id, tally, item.note).filter(String::isNotBlank).joinToString("\n")
}

private fun BridgeActivity.runBatchToggle(
    tv: TvConnection,
    items: List<CleanupItem>,
    enable: Boolean,
    host: LinearLayout,
    onComplete: (List<CleanupItem>, List<String>, Boolean) -> Unit
) {
    val owner = content
    host.removeAllViews()
    val progressCard = outlinedCard()
    val title = text(if (enable) "Restoring apps…" else "Applying CleanYourTV cleanup…", 18, bold = true)
    val detail = text("Running CleanYourTV safety checks…", 14, muted).apply { setPadding(0, px(6), 0, px(10)) }
    val bar = roundedProgress()
    progressCard.addView(title)
    progressCard.addView(detail)
    progressCard.addView(bar, LinearLayout.LayoutParams(BridgeActivity.MATCH, px(8)))
    host.addView(progressCard, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(10) })

    launchSheetTask {
        val attempted = mutableListOf<CleanupItem>()
        val skipped = mutableListOf<String>()
        val protection = if (!enable) {
            withContext(Dispatchers.IO) { runCatching { tv.cleanupProtection() }.getOrDefault(CleanupProtection()) }
        } else null
        val plannedIds = items.mapTo(HashSet()) { it.id }

        for ((index, item) in items.withIndex()) {
            if (content !== owner || connection !== tv) return@launchSheetTask
            val step = index + 1
            detail.text = "${if (enable) "Turning on" else "Turning off"} $step of ${items.size}\n${displayName(item.id)} (${item.id})"
            bar.progress = ((index * 100) / items.size.coerceAtLeast(1)).coerceIn(0, 100)

            val reason = if (!enable) protection?.blockReason(item.id, plannedIds) else null
            if (reason != null) {
                skipped += "${displayName(item.id)} — $reason"
                continue
            }

            val outcome = try {
                withContext(Dispatchers.IO) {
                    if (enable) rememberEnabled(tv, item.id) else rememberDisabled(tv, item.id)
                }
                null
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                "${displayName(item.id)} — TV refused to ${if (enable) "turn on" else "turn off"}, left as it was."
            }

            if (outcome == null) attempted += item else skipped += outcome
            bar.progress = ((step * 100) / items.size.coerceAtLeast(1)).coerceIn(0, 100)
        }

        // CleanYourTV post-run readback verification (`pm list packages -e --user 0`)
        val verified = if (!enable && attempted.isNotEmpty() && content === owner && connection === tv) {
            detail.text = "Verifying disabled packages on the TV…"
            val stillEnabled = withContext(Dispatchers.IO) {
                runCatching { tv.enabledPackages() }.getOrDefault(emptySet())
            }
            val confirmed = mutableListOf<CleanupItem>()
            for (item in attempted) {
                if (item.id in stillEnabled) {
                    skipped += "${displayName(item.id)} — still enabled after readback (firmware did not hold change)."
                } else {
                    confirmed += item
                }
            }
            confirmed
        } else {
            attempted
        }

        if (content === owner && connection === tv) {
            onComplete(verified, skipped, protection?.adbInsecureWarning == true)
        }
    }
}

private data class TvCheckReport(
    val match: ProfileMatch,
    val protection: CleanupProtection,
    val stillOff: List<InstalledPackage>,
    val cameBack: List<InstalledPackage>,
    val remainingBloat: List<CleanupItem>,
    val activeHome: String?,
    val preferredHome: String?,
    val dnsMode: String,
    val dnsHost: String,
    val animationScales: List<String>,
    val reading: DeviceReading?
) {
    val homeReverted: Boolean
        get() = !preferredHome.isNullOrBlank() &&
            !activeHome.isNullOrBlank() &&
            isRealLauncherComponent(preferredHome) &&
            activeHome != preferredHome &&
            activeHome.substringBefore('/') != preferredHome.substringBefore('/')
}

private data class StatTile(
    val label: String,
    val value: String,
    val sub: String,
    val subColor: Int,
    val onClick: () -> Unit
)

internal fun BridgeActivity.checkTv() {
    val tv = connection ?: return
    val owner = content

    // Header matching 04-check-my-tv.png
    pageHeader("Check my TV", "Automatic drift check, launcher guard & reboot verify")

    val body = column()
    content.addView(body)

    fun runCheck() {
        val activeTv = connection ?: return
        body.removeAllViews()
        body.addView(inlineStatusCard("Checking your TV against CleanYourTV rules…"),
            LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(8) })

        tvTask({
            val installedList = installed()
            val installedById = installedList.associateBy(InstalledPackage::id)
            val remembered = syncedChanges(this)
            val protection = cleanupProtection()
            val catalog = cleanupCatalog()
            val savedProfile = preferences.getString("profile-$serial", null)
            val match = autoMatchCleanup(identity, installedById.keys, catalog, savedProfile)

            val (cameBack, stillOff) = remembered
                .mapNotNull { installedById[it] }
                .sortedBy(InstalledPackage::id)
                .partition(InstalledPackage::enabled)

            val cameBackIds = cameBack.mapTo(HashSet()) { it.id }
            val plannedIds = match.items.mapTo(HashSet()) { it.id }
            val remaining = match.items.filter { item ->
                val state = installedById[item.id]
                state != null && state.enabled && item.id !in cameBackIds &&
                    !protection.isProtected(item.id, plannedIds)
            }

            val activeHome = runCatching { activeHomeActivity() }.getOrNull()
            val preferredHome = preferences.getString("preferred-home-$serial", null)
            val dns = runCatching { readDns() }.getOrDefault(listOf("", ""))
            val anims = runCatching { readAnimationScales() }.getOrDefault(listOf("1.0", "1.0", "1.0"))
            val reading = runCatching { details() }.getOrNull()

            TvCheckReport(
                match = match,
                protection = protection,
                stillOff = stillOff,
                cameBack = cameBack,
                remainingBloat = remaining,
                activeHome = activeHome,
                preferredHome = preferredHome,
                dnsMode = dns.getOrElse(0) { "" },
                dnsHost = dns.getOrElse(1) { "" },
                animationScales = anims,
                reading = reading
            )
        }) { checkReport ->
            if (content !== owner || connection !== activeTv) return@tvTask
            body.removeAllViews()

            val issues = mutableListOf<String>()
            if (checkReport.cameBack.isNotEmpty()) {
                issues += "• ${checkReport.cameBack.size} cleaned app(s) turned back on (drift detected)"
            }
            if (checkReport.remainingBloat.isNotEmpty()) {
                val label = if (checkReport.stillOff.isNotEmpty()) "new CleanYourTV app(s) available"
                else "CleanYourTV bloatware app(s) ready to turn off"
                issues += "• ${checkReport.remainingBloat.size} $label"
            }
            if (checkReport.homeReverted) {
                val currentName = displayName(checkReport.activeHome!!.substringBefore('/'))
                issues += "• Home screen reverted to $currentName"
            }
            val clean = issues.isEmpty()

            // 1. Emerald Verdict Hero Card (matches 04-check-my-tv.png)
            val verdictFill = if (clean) greenBg else warningBg
            val verdictStroke = if (clean) greenStroke else orange
            val verdictCard = column().apply {
                background = card(verdictFill, 20, outlined = false).apply { setStroke(px(2), verdictStroke) }
                setPadding(px(16), px(16), px(16), px(14))
            }
            val heroTop = row()
            val circleIcon = FrameLayout(this).apply {
                background = rounded(if (clean) greenStroke else orange, 50)
                addView(text(if (clean) "✓" else "!", 22, Color.WHITE, bold = true),
                    FrameLayout.LayoutParams(BridgeActivity.WRAP, BridgeActivity.WRAP, Gravity.CENTER))
            }
            heroTop.addView(circleIcon, LinearLayout.LayoutParams(px(46), px(46)).apply { marginEnd = px(14) })
            val heroCopy = column()
            val headline = if (clean) "Your TV looks clean" else "TV drift detected"
            val subtext = when {
                clean && checkReport.stillOff.isNotEmpty() -> "All ${checkReport.stillOff.size} cleaned apps stayed disabled"
                clean -> "No active bloatware from your matched CleanYourTV list"
                else -> issues.joinToString("\n")
            }
            heroCopy.addView(text(headline, 20, if (clean && dark) 0xFFECFDF5.toInt() else ink, bold = true))
            heroCopy.addView(text(subtext, 13, if (clean && dark) 0xFFA7F3D0.toInt() else muted).apply {
                setPadding(0, px(3), 0, 0)
            })
            heroTop.addView(heroCopy, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f))
            verdictCard.addView(heroTop)

            val heroDiv = View(this).apply {
                setBackgroundColor(if (clean) (if (dark) 0xFF065F46.toInt() else 0xFFA7F3D0.toInt()) else edge)
            }
            verdictCard.addView(heroDiv, LinearLayout.LayoutParams(BridgeActivity.MATCH, px(1)).apply { topMargin = px(14); bottomMargin = px(10) })
            verdictCard.addView(text("Last verified: Just now · Live pm readback passed", 11, if (clean) successInk else orange).apply {
                typeface = monoTypeface
            })
            body.addView(verdictCard, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(14) })

            // One-tap fixes when drift exists
            val batchHost = column()
            body.addView(batchHost)

            if (checkReport.cameBack.isNotEmpty()) {
                body.addView(button("Turn off ${checkReport.cameBack.size} drifted app(s) again", emphasis = true) {
                    runBatchToggle(activeTv, checkReport.cameBack.map { CleanupItem(it.id, "") }, enable = false, host = batchHost) { done, skipped, _ ->
                        report(
                            if (skipped.isEmpty()) "Turned off ${done.size} app(s) again."
                            else "Turned off ${done.size} app(s); ${skipped.size} kept on."
                        )
                        runCheck()
                    }
                }, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(8) })
            }

            if (checkReport.homeReverted && checkReport.preferredHome != null) {
                val targetHome = checkReport.preferredHome
                val targetName = displayName(targetHome.substringBefore('/'))
                body.addView(button("Put my home screen back ($targetName)", emphasis = checkReport.cameBack.isEmpty()) {
                    tvTask({ setHomeActivity(targetHome) }) { applied ->
                        report(
                            if (applied) "Home screen restored to $targetName."
                            else "Opened Home Settings on TV to confirm $targetName."
                        )
                        runCheck()
                    }
                }, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(8) })
            }

            if (checkReport.remainingBloat.isNotEmpty()) {
                val ctaLabel = if (checkReport.stillOff.isNotEmpty())
                    "Review ${checkReport.remainingBloat.size} new app(s)"
                else
                    "Clean Up TV (${checkReport.remainingBloat.size} apps)"
                body.addView(button(ctaLabel, emphasis = checkReport.cameBack.isEmpty() && !checkReport.homeReverted) {
                    show(Panel.CLEAN)
                }, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(12) })
            }

            // 2. 2x2 Status Overview Metric Grid (matches 04-check-my-tv.png)
            val totalCleaned = checkReport.stillOff.size + checkReport.cameBack.size
            val activeHomeName = checkReport.activeHome?.substringBefore('/')?.let(::displayName) ?: "Default"
            val animVal = checkReport.animationScales.firstOrNull()?.ifBlank { "1.0" } ?: "1.0"
            val adbSafe = !checkReport.protection.adbInsecureWarning
            val adbRaw = checkReport.protection.adbSecureRaw?.takeIf { it.isNotBlank() } ?: if (adbSafe) "1" else "0"

            val statTiles = listOf(
                StatTile(
                    "Cleaned Apps",
                    if (totalCleaned > 0) "${checkReport.stillOff.size} / $totalCleaned Off" else "0 Recorded",
                    if (checkReport.cameBack.isEmpty()) "0 re-enabled by OTA" else "${checkReport.cameBack.size} came back",
                    if (checkReport.cameBack.isEmpty()) green else orange
                ) { show(Panel.RESTORE) },
                StatTile(
                    "Home Launcher",
                    activeHomeName,
                    if (checkReport.homeReverted) "Reverted after reboot" else "Active default home",
                    if (checkReport.homeReverted) orange else accent
                ) { show(Panel.HOME) },
                StatTile(
                    "Animation Speed",
                    "${animVal}x Scale",
                    "Window & transition",
                    purple
                ) { show(Panel.CLEAN) },
                StatTile(
                    "ADB Security",
                    if (adbSafe) "Authorized" else "Open ADB",
                    "ro.adb.secure = $adbRaw",
                    if (adbSafe) green else orange
                ) { show(Panel.INFO) }
            )
            for (pair in statTiles.chunked(2)) {
                val r = row()
                pair.forEachIndexed { idx, st ->
                    val box = outlinedCard(field, radius = 16, stroke = 1).apply {
                        setPadding(px(14), px(12), px(12), px(12))
                        addView(text(st.label, 12, muted, true))
                        addView(text(st.value, 18, bold = true).apply {
                            setPadding(0, px(6), 0, 0)
                            isSingleLine = true
                            ellipsize = android.text.TextUtils.TruncateAt.END
                        })
                        addView(text(st.sub, 11, st.subColor).apply {
                            setPadding(0, px(5), 0, 0)
                            isSingleLine = true
                            ellipsize = android.text.TextUtils.TruncateAt.END
                        })
                        isClickable = true
                        isFocusable = true
                        setOnClickListener { st.onClick() }
                    }
                    r.addView(box, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f).apply {
                        if (idx > 0) marginStart = px(10)
                    })
                }
                body.addView(r, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(10) })
            }

            // 3. SYSTEM HEALTH CHECKS grouped card with PASS / WARN / SAFE badges (matches 04-check-my-tv.png)
            body.addView(sectionLabel("System health checks"),
                LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { topMargin = px(4); bottomMargin = px(8) })

            val checksCard = outlinedCard(field, radius = 18, stroke = 1).apply {
                setPadding(px(16), px(6), px(16), px(6))
            }
            val dnsOn = checkReport.dnsMode.equals("hostname", true) && checkReport.dnsHost.isNotBlank()
            val checkRows = listOf(
                Triple(
                    "CleanYourTV disabled packages",
                    if (checkReport.cameBack.isEmpty()) "${checkReport.stillOff.size} verified disabled for user 0" else "${checkReport.cameBack.size} package(s) re-enabled",
                    (if (checkReport.cameBack.isEmpty()) "PASS" to greenStroke else "DRIFT" to orange)
                ),
                Triple(
                    "Preferred Home Launcher lock",
                    checkReport.activeHome?.substringBefore('/')?.let { "$it active" } ?: "Default TV home active",
                    (if (!checkReport.homeReverted) "PASS" to greenStroke else "WARN" to orange)
                ),
                Triple(
                    "Private DNS Ad Blocking",
                    if (dnsOn) "${checkReport.dnsHost} active" else "Not configured · Tap Block Ads",
                    (if (dnsOn) "PASS" to greenStroke else "OFF" to dim)
                ),
                Triple(
                    "Unauthenticated ADB Check",
                    if (adbSafe) "ro.adb.secure=$adbRaw (safe)" else "ro.adb.secure=0 · Turn off ADB when done",
                    (if (adbSafe) "SAFE" to accent else "WARN" to orange)
                )
            )
            checkRows.forEachIndexed { idx, (title, sub, badge) ->
                val (badgeLabel, badgeCol) = badge
                val itemRow = row().apply { setPadding(0, px(10), 0, px(10)) }
                val col = column().apply {
                    addView(text(title, 14, bold = true))
                    addView(text(sub, 12, muted).apply { setPadding(0, px(2), 0, 0) })
                }
                itemRow.addView(col, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f).apply { marginEnd = px(8) })
                val badgeBgColor = when (badgeCol) {
                    greenStroke -> greenBg
                    accent -> tint
                    orange -> warningBg
                    else -> surface
                }
                itemRow.addView(text(badgeLabel, 10, badgeCol, bold = true).apply {
                    background = card(badgeBgColor, 8, outlined = false).apply { setStroke(px(1), badgeCol) }
                    setPadding(px(10), px(5), px(10), px(5))
                })
                checksCard.addView(itemRow, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP))
                if (idx < checkRows.lastIndex) checksCard.addView(rule())
            }
            body.addView(checksCard, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(12) })

            // Re-enabled apps detail list if any drifted
            if (checkReport.cameBack.isNotEmpty()) {
                body.addView(sectionLabel("Turned back on after restart or update"),
                    LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(8) })
                for (app in checkReport.cameBack) {
                    body.addView(appActionRow(app.id, app.id, "Turn off", selected = true) {
                        tvTask({
                            val block = cleanupProtection().blockReason(app.id, setOf(app.id))
                            check(block == null) { block ?: "Protected TV component." }
                            rememberDisabled(this, app.id)
                        }) {
                            report("${displayName(app.id)} turned off.")
                            runCheck()
                        }
                    }, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(8) })
                }
            }

            // 4. Post-Reboot Persistence Test Card (matches 04-check-my-tv.png)
            val rebootCard = outlinedCard(field, radius = 18, stroke = 1)
            rebootCard.addView(text("Post-Reboot Persistence Test", 15, bold = true))
            rebootCard.addView(text("Reboots TV, waits for port 5555 reconnect & re-checks apps.", 12, muted).apply {
                setPadding(0, px(4), 0, px(12))
            })
            val actionRow = row()
            actionRow.addView(button("Check again") { runCheck() },
                LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f))
            actionRow.addView(button("Restart TV & verify", emphasis = true) {
                confirm(
                    "Restart TV to verify?",
                    "Restarting checks that everything stays off after a reboot. It takes about 2 minutes."
                ) {
                    startRebootVerification(activeTv, body, ::runCheck)
                }
            }, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f).apply { marginStart = px(10) })
            rebootCard.addView(actionRow)
            body.addView(rebootCard, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP))
        }
    }

    runCheck()
}

private fun BridgeActivity.startRebootVerification(
    tv: TvConnection,
    host: LinearLayout,
    onReconnected: () -> Unit
) {
    val owner = content
    val address = tv.address
    val autoReconnect = address.port == 5555

    tvTask({ restart() }) {
        if (!autoReconnect) {
            disconnect()
            report("TV is restarting. Reconnect once it finishes booting, then open Check my TV.")
            return@tvTask
        }
        replaceConnection(null)
        host.removeAllViews()
        val waitCard = outlinedCard()
        val title = text("Restarting TV…", 19, bold = true)
        val status = text(
            "Restarting checks that everything stays off after a reboot. Waiting for $address to come back online…",
            14,
            muted
        ).apply { setPadding(0, px(6), 0, px(12)) }
        val bar = roundedProgress().apply { isIndeterminate = true }
        waitCard.addView(title)
        waitCard.addView(status)
        waitCard.addView(bar, LinearLayout.LayoutParams(BridgeActivity.MATCH, px(8)))
        host.addView(waitCard, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(12) })

        var cancelled = false
        host.addView(button("Cancel and disconnect") {
            cancelled = true
            disconnect()
        }, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP))

        launchSheetTask {
            for (remaining in 22 downTo 1) {
                if (cancelled || content !== owner) return@launchSheetTask
                status.text = "TV is rebooting… Reconnecting automatically in ${remaining}s."
                delay(1000)
            }
            for (attempt in 1..24) {
                if (cancelled || content !== owner) return@launchSheetTask
                status.text = "Reconnecting to $address (attempt $attempt of 24)…"
                val reconnected = try {
                    withContext(Dispatchers.IO) { TvConnection.connect(address) }
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (_: Exception) {
                    null
                }
                if (reconnected != null) {
                    if (cancelled || content !== owner) {
                        withContext(Dispatchers.IO) { runCatching { reconnected.close() } }
                        return@launchSheetTask
                    }
                    replaceConnection(reconnected)
                    report("Reconnected after reboot. Verifying your TV…")
                    onReconnected()
                    return@launchSheetTask
                }
                delay(5000)
            }
            if (!cancelled && content === owner) {
                disconnect()
                report("TV took longer than expected to boot. Reconnect manually and open Check my TV.")
            }
        }
    }
}

internal fun BridgeActivity.freeSpace() {
    val owner = content
    pageHeader("Free up space", "Inspect TV storage, largest apps & /sdcard folders, and trim caches")

    val pctPill = text("—%", 11, accent, bold = true).apply {
        background = rounded(tint, 10)
        setPadding(px(10), px(4), px(10), px(4))
    }
    val headline = text("Reading TV storage…", 20, bold = true)
    val subline = text("Checking /data partition capacity", 12, muted).apply {
        typeface = monoTypeface
        setPadding(0, px(3), 0, 0)
    }
    val storageBar = roundedProgress()

    val storageCard = outlinedCard(field, radius = 20, stroke = 1).apply {
        val topRow = row()
        topRow.addView(text("TV STORAGE OVERVIEW", 11, dim, bold = true).apply { letterSpacing = 0.08f },
            LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f))
        topRow.addView(pctPill)
        addView(topRow, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(8) })
        addView(headline)
        addView(subline)
        addView(storageBar, LinearLayout.LayoutParams(BridgeActivity.MATCH, px(9)).apply { topMargin = px(12) })
    }
    content.addView(storageCard, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(12) })

    val breakdownHost = column()

    fun measure() {
        tvTask({
            val reading = details()
            val breakdown = runCatching { readStorageBreakdown() }.getOrDefault(TvStorageBreakdown())
            val installedMap = runCatching { installed().associateBy(InstalledPackage::id) }.getOrDefault(emptyMap())
            Triple(reading, breakdown, installedMap)
        }) { (reading, breakdown, installedMap) ->
            if (content !== owner) return@tvTask
            val free = reading.diskFree
            val total = reading.diskTotal
            val used = if (free != null && total != null) (total - free).coerceAtLeast(0L) else null
            val pct = reading.diskUsage ?: 0
            headline.text = "${formatBytes(free)} available"
            subline.text = "${formatBytes(used)} used  ·  ${formatBytes(total)} total"
            pctPill.text = "$pct% used"
            storageBar.progress = pct.coerceIn(0, 100)

            breakdownHost.removeAllViews()

            // Largest TV Apps Breakdown
            if (breakdown.apps.isNotEmpty()) {
                breakdownHost.addView(sectionLabel("Largest TV apps", "All Apps") { show(Panel.APPS) },
                    LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { topMargin = px(4); bottomMargin = px(6) })
                val topApps = breakdown.apps.take(12)
                val maxBytes = topApps.first().totalBytes.coerceAtLeast(1L)
                val appsCard = outlinedCard(field, radius = 18, stroke = 1).apply {
                    setPadding(px(14), px(6), px(14), px(6))
                }
                topApps.forEachIndexed { idx, entry ->
                    val pkgObj = installedMap[entry.packageName]
                    val itemBox = column().apply {
                        background = RippleDrawable(ColorStateList.valueOf(ripple), null, card(radius = 12))
                        setPadding(0, px(10), 0, px(10))
                        isClickable = true
                        isFocusable = true
                        contentDescription = "${displayName(entry.packageName)}, ${formatBytes(entry.totalBytes)}"
                        val top = row()
                        top.addView(appBadge(entry.packageName), LinearLayout.LayoutParams(px(34), px(34)).apply { marginEnd = px(10) })
                        val info = column().apply {
                            addView(text(displayName(entry.packageName), 14, ink, bold = true).apply {
                                isSingleLine = true
                                ellipsize = android.text.TextUtils.TruncateAt.END
                            })
                            val split = "App ${formatBytes(entry.appBytes)} · Data ${formatBytes(entry.dataBytes)} · Cache ${formatBytes(entry.cacheBytes)}"
                            addView(text(split, 11, muted).apply {
                                setPadding(0, px(2), 0, 0)
                                isSingleLine = true
                                ellipsize = android.text.TextUtils.TruncateAt.END
                            })
                        }
                        top.addView(info, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f).apply { marginEnd = px(8) })
                        top.addView(text(formatBytes(entry.totalBytes), 12, accent, bold = true).apply {
                            typeface = monoTypeface
                        })
                        addView(top)
                        val usageBar = roundedProgress().apply {
                            progress = ((entry.totalBytes * 100L) / maxBytes).toInt().coerceIn(3, 100)
                        }
                        addView(usageBar, LinearLayout.LayoutParams(BridgeActivity.MATCH, px(5)).apply { topMargin = px(7) })
                        setOnClickListener {
                            if (pkgObj != null) {
                                packageOptions(pkgObj)
                            } else {
                                show(Panel.APPS)
                            }
                        }
                    }
                    appsCard.addView(itemBox, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP))
                    if (idx < topApps.lastIndex) appsCard.addView(rule())
                }
                breakdownHost.addView(appsCard, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
                    bottomMargin = px(12)
                })
            }

            // Largest /sdcard Folders Breakdown
            if (breakdown.folders.isNotEmpty()) {
                breakdownHost.addView(sectionLabel("Largest /sdcard folders", "Files") { show(Panel.FILES) },
                    LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { topMargin = px(2); bottomMargin = px(6) })
                val topFolders = breakdown.folders.take(8)
                val foldersCard = outlinedCard(field, radius = 18, stroke = 1).apply {
                    setPadding(px(14), px(4), px(14), px(4))
                }
                topFolders.forEachIndexed { idx, folderEntry ->
                    val fRow = row().apply {
                        background = RippleDrawable(ColorStateList.valueOf(ripple), null, card(radius = 12))
                        minimumHeight = px(52)
                        setPadding(0, px(9), 0, px(9))
                        isClickable = true
                        isFocusable = true
                        contentDescription = "Open ${folderEntry.name} folder, ${formatBytes(folderEntry.bytes)}"
                        addView(Glyph(this@freeSpace, Mark.FOLDER, orange, 18),
                            LinearLayout.LayoutParams(px(22), px(22)).apply { marginEnd = px(10) })
                        val fCopy = column().apply {
                            addView(text(folderEntry.name, 14, ink, bold = true))
                            addView(text(folderEntry.path, 11, muted).apply {
                                typeface = monoTypeface
                                setPadding(0, px(2), 0, 0)
                            })
                        }
                        addView(fCopy, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f).apply { marginEnd = px(8) })
                        addView(text(formatBytes(folderEntry.bytes), 12, orange, bold = true).apply {
                            typeface = monoTypeface
                        })
                        setOnClickListener {
                            folders.clear()
                            folders.add(TvPath.root)
                            runCatching { TvPath.folder(folderEntry.path) }.getOrNull()?.let { valid ->
                                if (valid != TvPath.root) folders.add(valid)
                            }
                            show(Panel.FILES)
                        }
                    }
                    foldersCard.addView(fRow, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP))
                    if (idx < topFolders.lastIndex) foldersCard.addView(rule())
                }
                breakdownHost.addView(foldersCard, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
                    bottomMargin = px(12)
                })
            }
        }
    }

    addButton("Clear app caches", emphasis = true) {
        confirm("Ask Android to trim caches?", "Android chooses which cached files to clear.") {
            tvTask({ command("pm trim-caches 999G") }) { result ->
                if (result.status == 0) {
                    report("Cache trim completed.", NoticeTone.SUCCESS)
                    measure()
                } else {
                    commandStatus(result, "Cache request sent to Android.")
                }
            }
        }
    }

    content.addView(breakdownHost, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP))

    addCollapsibleToolbox(
        content,
        "Advanced Storage, Cache & USB Tools",
        "Junk sweeper, media cache optimizer, USB drives & speed test",
        Mark.STORAGE,
        columns = 1,
        Tile("Orphaned .APK, Temp & Thumbnail Junk Sweeper", Mark.CLEAN, "Scan & delete leftover APK installers, thumbnails & crash dumps on TV") { show(Panel.JUNK_SWEEPER) },
        Tile("Kodi / SmartTube / Jellyfin Cache Optimizer", Mark.CLEAN, "Prune replaceable poster thumbnails & artwork caches without touching logins") { show(Panel.MEDIA_CACHE_OPT) },
        Tile("USB Drive & External Storage Manager", Mark.STORAGE, "Inspect USB flash drives/SSDs, browse files & safely eject/mount") { show(Panel.USB_STORAGE) },
        Tile("Adoptable Storage & Move Apps to USB", Mark.STORAGE, "Enable Force Allow on External & migrate heavy TV apps to a USB drive") { show(Panel.ADOPTABLE_STORAGE) },
        Tile("Internal & USB Storage Speed Benchmark", Mark.SPEED, "Measure real sequential Read/Write MB/s on internal flash & attached USB drives") { show(Panel.STORAGE_BENCHMARK) },
        Tile("Manage installed apps", Mark.APPS, "Uninstall or disable large TV apps") { show(Panel.APPS) },
        Tile("Browse TV files", Mark.FOLDER, "Remove old APKs, recordings & downloads") { show(Panel.FILES) }
    )
    measure()
}

private data class ProtectedCandidate(val item: CleanupItem, val reason: String)

private data class CleanupScanResult(
    val match: ProfileMatch,
    val catalog: CleanupCatalog,
    val protection: CleanupProtection,
    val enabledItems: List<CleanupItem>,
    val alreadyOffItems: List<CleanupItem>,
    val protectedItems: List<ProtectedCandidate>,
    val animationScales: List<String>,
    val privacyFindings: List<CleanYourTvPrivacyFinding> = emptyList()
)

internal fun BridgeActivity.cleanup() {
    val tv = connection ?: return
    val owner = content
    val choiceKey = "profile-${tv.serial}"
    val animBackupKey = "anim-before-${tv.serial}"

    // Header matching 03-cleanup-tv.png
    pageHeader("Clean Up TV", "Powered by CleanYourTV · $CLEAN_YOUR_TV_LIST_COUNT community device lists")

    val body = column()
    content.addView(body)

    fun openProfilePicker(catalog: CleanupCatalog, currentName: String?, onPicked: () -> Unit) {
        val allNames = catalog.profiles.keys.sorted()
        showSheet("Choose CleanYourTV profile (${allNames.size})") { sheet, area ->
            area.addView(button("Auto-detect my TV", emphasis = currentName == null) {
                preferences.edit().remove(choiceKey).apply()
                sheet.dismiss()
                onPicked()
            }, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(10) })

            val filter = input("Search brand, model, or codename…").apply {
                setSingleLine()
                setPadding(px(12), px(10), px(12), px(10))
                backgroundTintList = null
                background = card(surface, 12, outlined = true)
            }
            area.addView(filter, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(10) })

            val results = column()
            fun renderMatches(query: String) {
                results.removeAllViews()
                val q = query.trim().lowercase()
                val shown = if (q.isEmpty()) {
                    allNames.take(60)
                } else {
                    allNames.filter { slug ->
                        val info = catalog.meta[slug]
                        q in slug.lowercase() ||
                            (info != null && (q in info.tv.lowercase() || q in info.brand.lowercase() || q in info.os.lowercase()))
                    }.take(80)
                }
                if (shown.isEmpty()) {
                    results.addView(text("No CleanYourTV profiles match \"$query\".", 14, muted).apply { setPadding(0, px(8), 0, px(8)) })
                    area.requestLayout()
                    return
                }
                for (name in shown) {
                    val info = catalog.meta[name]
                    val label = info?.tv?.takeIf { it.isNotBlank() }?.let { "$it\n$name" } ?: name
                    val isCurrent = name == currentName
                    results.addView(button(label, emphasis = isCurrent) {
                        preferences.edit().putString(choiceKey, name).apply()
                        sheet.dismiss()
                        onPicked()
                    }, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(6) })
                }
                area.requestLayout()
            }

            renderMatches("")
            attachSheetBody(area, results)

            filter.addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = renderMatches(s.toString())
                override fun afterTextChanged(s: Editable?) = Unit
            })
        }
    }

    fun scan() {
        val activeTv = connection ?: return
        body.removeAllViews()
        body.addView(inlineStatusCard("Scanning ${activeTv.model} with CleanYourTV ($CLEAN_YOUR_TV_LIST_COUNT lists + safety guards)…"),
            LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(8) })

        tvTask({
            val catalog = cleanupCatalog()
            val installedList = installed()
            val byId = installedList.associateBy(InstalledPackage::id)
            val protection = cleanupProtection()
            val savedProfile = preferences.getString(choiceKey, null)
            val match = autoMatchCleanup(identity, byId.keys, catalog, savedProfile)
            val animScales = runCatching { readAnimationScales() }.getOrDefault(listOf("1.0", "1.0", "1.0"))

            val enabled = mutableListOf<CleanupItem>()
            val alreadyOff = mutableListOf<CleanupItem>()
            val guarded = mutableListOf<ProtectedCandidate>()
            val plannedIds = match.items.mapTo(HashSet()) { it.id }

            for (item in match.items) {
                val state = byId[item.id] ?: continue
                if (state.enabled) {
                    val block = protection.blockReason(item.id, plannedIds)
                    if (block != null) guarded += ProtectedCandidate(item, block)
                    else enabled += item
                } else {
                    alreadyOff += item
                }
            }
            val privacyFindings = auditCleanYourTvPrivacy(byId)
            CleanupScanResult(
                match = match,
                catalog = catalog,
                protection = protection,
                enabledItems = enabled,
                alreadyOffItems = alreadyOff,
                protectedItems = guarded,
                animationScales = animScales,
                privacyFindings = privacyFindings
            )
        }) { scanResult ->
            if (content !== owner || connection !== activeTv) return@tvTask
            body.removeAllViews()

            // 1. Auto-Matched Profile Banner (matches 03-cleanup-tv.png)
            val profileBanner = column().apply {
                background = card(tint, 20, outlined = false).apply { setStroke(px(1), accent) }
                setPadding(px(16), px(12), px(16), px(14))
            }
            val bannerTop = row()
            val badgeLabel = when (scanResult.match.kind) {
                ProfileMatchKind.EXACT_MODEL -> "AUTO-MATCHED"
                ProfileMatchKind.BRAND_MATCH -> "CLOSEST MATCH"
                ProfileMatchKind.MANUAL -> "SELECTED LIST"
                ProfileMatchKind.AUTO_DETECTED -> "AUTO-DETECTED"
            }
            bannerTop.addView(text(badgeLabel, 10, accentBright, bold = true).apply {
                background = rounded(if (dark) 0xFF0C4A6E.toInt() else Color.WHITE, 9)
                setPadding(px(10), px(4), px(10), px(4))
                letterSpacing = 0.05f
            })
            bannerTop.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
            bannerTop.addView(textButton("Change list  ›", "Change CleanYourTV list") {
                openProfilePicker(scanResult.catalog, scanResult.match.profileName, ::scan)
            }.apply {
                textSize = 12f
                minHeight = px(48)
                minimumHeight = px(48)
                setPadding(px(10), 0, px(4), 0)
            })
            profileBanner.addView(bannerTop)

            val tvTitle = scanResult.match.profileTitle ?: scanResult.match.profileName ?: activeTv.model
            profileBanner.addView(text(tvTitle, 17, bold = true).apply { setPadding(0, px(4), 0, 0) })
            val summarySub = buildString {
                append(scanResult.match.profileName?.let { "Matched via tv.json · " } ?: "CleanYourTV consensus · ")
                if (scanResult.enabledItems.isNotEmpty()) append("${scanResult.enabledItems.size} active bloatware apps found")
                else append("Your TV looks clean")
                if (scanResult.alreadyOffItems.isNotEmpty()) append(" · ${scanResult.alreadyOffItems.size} off")
            }
            profileBanner.addView(text(summarySub, 12, if (dark) 0xFFCBD5E1.toInt() else muted).apply {
                setPadding(0, px(4), 0, 0)
            })
            body.addView(profileBanner, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(12) })

            // 2. UI Animation Speedup Card (matches 03-cleanup-tv.png)
            val currentAnim = scanResult.animationScales.firstOrNull()?.trim() ?: "1.0"
            val isZero = currentAnim == "0" || currentAnim == "0.0"
            val isHalf = currentAnim == "0.5"
            val isNormal = !isZero && !isHalf

            val animCard = outlinedCard(field, radius = 18, stroke = 1)
            val animHeader = row()
            animHeader.addView(text("UI Animation Speedup", 15, bold = true), LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f))
            animHeader.addView(text("Undoable in Restore", 11, muted))
            animCard.addView(animHeader, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(10) })

            val animHost = column()
            fun animChip(label: String, active: Boolean, onPick: () -> Unit) = button(label) { onPick() }.apply {
                textSize = 12f
                minHeight = px(48)
                minimumHeight = px(48)
                setPadding(px(6), px(8), px(6), px(8))
                setTextColor(if (active) Color.WHITE else muted)
                background = interactiveBackground(
                    if (active) card(accentPill, 12, outlined = false).apply {
                        if (dark) setStroke(px(1), accent)
                    } else card(surfaceElevated, 12, outlined = true),
                    radius = 12
                )
            }
            adaptiveGrid(
                parent = animHost,
                views = listOf(
                    animChip("1.0x Normal", isNormal) {
                        tvTask({
                            writeAnimationScales(listOf("1.0", "1.0", "1.0"))
                            preferences.edit().remove(animBackupKey).apply()
                        }) { report("TV animations reset to 1.0x.", NoticeTone.SUCCESS); scan() }
                    },
                    animChip("0.5x Snappy", isHalf) {
                        tvTask({
                            if (!preferences.contains(animBackupKey)) {
                                preferences.edit().putString(animBackupKey, readAnimationScales().joinToString(",")).apply()
                            }
                            writeAnimationScales(listOf("0.5", "0.5", "0.5"))
                        }) { report("TV animations set to 0.5x.", NoticeTone.SUCCESS); scan() }
                    },
                    animChip("0x Instant", isZero) {
                        tvTask({
                            if (!preferences.contains(animBackupKey)) {
                                preferences.edit().putString(animBackupKey, readAnimationScales().joinToString(",")).apply()
                            }
                            writeAnimationScales(listOf("0", "0", "0"))
                        }) { report("TV animations turned off.", NoticeTone.SUCCESS); scan() }
                    }
                ),
                compactCols = 2,
                wideCols = 3,
                gapDp = 8,
                rowGapDp = 6,
                compactThresholdDp = 380
            )
            animCard.addView(animHost)
            body.addView(animCard, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(12) })

            // 3. SAFETY GUARDS ACTIVE Emerald Card (matches 03-cleanup-tv.png)
            val guardBanner = column().apply {
                background = card(greenBg, 18, outlined = false).apply { setStroke(px(1), greenStroke) }
                setPadding(px(16), px(13), px(16), px(13))
            }
            val guardedSuffix = if (scanResult.protectedItems.isNotEmpty()) " (${scanResult.protectedItems.size} PROTECTED)" else ""
            guardBanner.addView(text("SAFETY GUARDS ACTIVE$guardedSuffix", 11, successInk, bold = true).apply {
                letterSpacing = 0.06f
            })
            guardBanner.addView(text("Boot-loop & lock-out packages automatically skipped:", 12, if (dark) 0xFFD1FAE5.toInt() else ink).apply {
                setPadding(0, px(4), 0, 0)
            })
            guardBanner.addView(text("Home launcher · HDMI/AV inputs · setupwraith · SystemUI", 11, successInk).apply {
                typeface = monoTypeface
                setPadding(0, px(4), 0, 0)
            })
            if (scanResult.protectedItems.isNotEmpty()) {
                val guardedList = scanResult.protectedItems.joinToString("\n") { (item, reason) ->
                    "• ${displayName(item.id)}: $reason"
                }
                guardBanner.addView(text(guardedList, 11, muted).apply { setPadding(0, px(6), 0, 0) })
            }
            body.addView(guardBanner, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(14) })

            // 4. RECOMMENDED TO TURN OFF checkbox list + 1-Tap Verify CTA (matches 03-cleanup-tv.png)
            if (scanResult.enabledItems.isEmpty()) {
                val cleanActions = row()
                cleanActions.addView(button("Check my TV", emphasis = true) { show(Panel.CHECK) },
                    LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f))
                cleanActions.addView(button("Restore apps") { show(Panel.RESTORE) },
                    LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f).apply { marginStart = px(8) })
                body.addView(cleanActions, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(14) })
            } else {
                val selectedIds = scanResult.enabledItems.mapTo(LinkedHashSet()) { it.id }
                val headerText = text("", 11, dim, bold = true).apply { letterSpacing = 0.07f }
                val primaryBtn = button("", emphasis = true) {}
                val listContainer = column()

                fun updateCounts() {
                    val count = selectedIds.size
                    headerText.text = "RECOMMENDED TO TURN OFF ($count SELECTED)"
                    primaryBtn.text = when (count) {
                        0 -> "Select apps above to turn off"
                        1 -> "Turn off 1 selected app & verify"
                        else -> "Turn off $count selected apps & verify"
                    }
                    primaryBtn.isEnabled = count > 0
                    primaryBtn.alpha = if (count > 0) 1f else 0.55f
                }

                fun renderSelectableRows() {
                    listContainer.removeAllViews()
                    for (item in scanResult.enabledItems) {
                        val checked = item.id in selectedIds
                        listContainer.addView(
                            cleanupCheckRow(item, scanResult.match.totalLists, checked) {
                                if (item.id in selectedIds) selectedIds.remove(item.id) else selectedIds.add(item.id)
                                updateCounts()
                                renderSelectableRows()
                            },
                            LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(8) }
                        )
                    }
                }

                val listHeader = row()
                listHeader.addView(headerText, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f))
                listHeader.addView(textButton("All") {
                    selectedIds.clear()
                    scanResult.enabledItems.forEach { selectedIds.add(it.id) }
                    updateCounts()
                    renderSelectableRows()
                }.apply {
                    textSize = 12f
                    minHeight = px(48)
                    minimumHeight = px(48)
                    setPadding(px(10), 0, px(10), 0)
                })
                listHeader.addView(textButton("None") {
                    selectedIds.clear()
                    updateCounts()
                    renderSelectableRows()
                }.apply {
                    textSize = 12f
                    minHeight = px(48)
                    minimumHeight = px(48)
                    setPadding(px(10), 0, px(6), 0)
                }, LinearLayout.LayoutParams(BridgeActivity.WRAP, BridgeActivity.WRAP).apply { marginStart = px(4) })
                body.addView(listHeader, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(4) })

                primaryBtn.setOnClickListener {
                    val chosen = scanResult.enabledItems.filter { it.id in selectedIds }
                    if (chosen.isEmpty()) return@setOnClickListener
                    val countLabel = if (chosen.size == 1) "1 app" else "${chosen.size} apps"
                    confirm(
                        "Turn off $countLabel?",
                        "CleanYourTV safety guards protect boot, Wi-Fi, Home, HDMI inputs, and Settings. You can undo anytime in Restore."
                    ) {
                        runBatchToggle(activeTv, chosen, enable = false, host = body) { turnedOff, skipped, adbWarn ->
                            body.removeAllViews()
                            val doneCard = column().apply {
                                background = card(greenBg, 20, outlined = false).apply { setStroke(px(1), greenStroke) }
                                setPadding(px(16), px(15), px(16), px(15))
                            }
                            doneCard.addView(text("Cleanup complete", 20, bold = true))
                            doneCard.addView(text(
                                "Verified ${turnedOff.size} app(s) turned off." +
                                    if (skipped.isNotEmpty()) "\n${skipped.size} app(s) were kept on." else "",
                                14,
                                ink
                            ).apply { setPadding(0, px(6), 0, 0) })
                            body.addView(doneCard, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(12) })

                            if (adbWarn) {
                                val warnCard = outlinedCard()
                                warnCard.addView(text("Security tip: turn off ADB debugging when done", 15, orange, bold = true))
                                warnCard.addView(text(
                                    "This TV reports ro.adb.secure=0 (port 5555 accepts commands without an Allow prompt). Turn off USB/Network/Wireless debugging on the TV and restart it once finished.",
                                    13,
                                    muted
                                ).apply { setPadding(0, px(4), 0, 0) })
                                body.addView(warnCard, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(12) })
                            }

                            if (skipped.isNotEmpty()) {
                                val skippedCard = outlinedCard()
                                skippedCard.addView(text("Kept on / left unchanged", 15, bold = true))
                                skippedCard.addView(text(skipped.joinToString("\n"), 13, muted).apply {
                                    setPadding(0, px(6), 0, 0)
                                })
                                body.addView(skippedCard, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(12) })
                            }

                            body.addView(button("Check my TV", emphasis = true) { show(Panel.CHECK) },
                                LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(8) })
                            body.addView(button("Back to Clean Up TV") { scan() },
                                LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP))
                            report("Cleaned by A4 TV Bridge")
                        }
                    }
                }

                updateCounts()
                renderSelectableRows()
                body.addView(listContainer)
                body.addView(primaryBtn, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { topMargin = px(6); bottomMargin = px(12) })
            }

            if (scanResult.privacyFindings.isNotEmpty()) {
                val activeTrackers = scanResult.privacyFindings.filter {
                    it.enabled && it.entry.category != CleanYourTvPrivacyCategory.VOICE
                }
                val activeAll = scanResult.privacyFindings.count { it.enabled }
                val privacyCard = outlinedCard(field, radius = 18, stroke = 1)
                val pHeader = row().apply {
                    gravity = Gravity.CENTER_VERTICAL
                    addView(text("ACR & Telemetry Privacy Audit", 15, bold = true), LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f))
                    val pillTone = if (activeTrackers.isEmpty()) CompatTone.READY else CompatTone.PARTIAL
                    val pillText = if (activeTrackers.isEmpty()) "Clean" else "${activeTrackers.size} Active"
                    addView(compatPill(pillText, pillTone))
                }
                privacyCard.addView(pHeader)
                privacyCard.addView(
                    text(
                        "CleanYourTV privacy scan found ${scanResult.privacyFindings.size} known ACR/telemetry/voice component(s) ($activeAll currently on). Tap any entry to toggle; all changes are undoable in Restore.",
                        12,
                        muted
                    ).apply {
                        setPadding(0, px(4), 0, px(10))
                        setLineSpacing(px(2).toFloat(), 1f)
                    }
                )
                if (activeTrackers.isNotEmpty()) {
                    privacyCard.addView(
                        button("Turn off ${activeTrackers.size} active ACR & telemetry tracker(s)", emphasis = true) {
                            val trackerItems = activeTrackers.map { CleanupItem(it.entry.packageId, it.entry.note) }
                            confirm(
                                "Turn off ${trackerItems.size} ACR/telemetry package(s)?",
                                "Voice assistants are left untouched. CleanYourTV safety guards apply and you can undo anytime in Restore."
                            ) {
                                runBatchToggle(activeTv, trackerItems, enable = false, host = body) { turnedOff, skipped, _ ->
                                    report(
                                        "Turned off ${turnedOff.size} tracker(s)" + if (skipped.isNotEmpty()) " (${skipped.size} kept on)." else ".",
                                        NoticeTone.SUCCESS
                                    )
                                    scan()
                                }
                            }
                        },
                        LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(10) }
                    )
                }
                for (finding in scanResult.privacyFindings) {
                    val entry = finding.entry
                    val subtitle = "${entry.category.label} · ${entry.note}"
                    privacyCard.addView(
                        appActionRow(entry.packageId, subtitle, if (finding.enabled) "On" else "Off", selected = finding.enabled) {
                            if (finding.enabled) {
                                val extraNote = if (entry.category == CleanYourTvPrivacyCategory.VOICE) {
                                    "\n\nNote: Disabling a voice assistant will stop the remote's microphone button from working until turned back on."
                                } else ""
                                confirm("Turn off ${displayName(entry.packageId)}?", "${entry.packageId}\n\n${entry.note}$extraNote") {
                                    tvTask({ rememberDisabled(this, entry.packageId) }) {
                                        report("${displayName(entry.packageId)} turned off.", NoticeTone.SUCCESS)
                                        scan()
                                    }
                                }
                            } else {
                                confirm("Turn back on?", "${entry.packageId}\n\nRestore this package for the current TV user.") {
                                    tvTask({ rememberEnabled(this, entry.packageId) }) {
                                        report("${displayName(entry.packageId)} restored.", NoticeTone.SUCCESS)
                                        scan()
                                    }
                                }
                            }
                        },
                        LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(6) }
                    )
                }
                body.addView(privacyCard, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
                    topMargin = px(4)
                    bottomMargin = px(14)
                })
            }

            if (scanResult.alreadyOffItems.isNotEmpty()) {
                body.addView(sectionLabel("Already off (${scanResult.alreadyOffItems.size})"),
                    LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { topMargin = px(6); bottomMargin = px(8) })
                for (item in scanResult.alreadyOffItems) {
                    val subtitle = formatItemSubtitle(item, scanResult.match.totalLists)
                    body.addView(
                        appActionRow(item.id, subtitle, "Off", selected = false) {
                            confirm("Turn back on?", "${item.id}\n\nTurn this app back on for the current TV user.") {
                                tvTask({ rememberEnabled(this, item.id) }) {
                                    report("${displayName(item.id)} restored.")
                                    scan()
                                }
                            }
                        },
                        LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(8) }
                    )
                }
            }
        }
    }

    scan()
}
