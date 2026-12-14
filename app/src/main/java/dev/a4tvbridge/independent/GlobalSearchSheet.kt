package dev.a4tvbridge.independent

import android.graphics.Color
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout

internal enum class SearchResultKind(val label: String) {
    TOOL("Tools"),
    TV_APP("TV Apps"),
    ROUTINE("Macros")
}

internal data class GlobalSearchItem(
    val id: String,
    val title: String,
    val subtitle: String,
    val keywords: String,
    val kind: SearchResultKind,
    val icon: Mark,
    val packageName: String? = null,
    val onRun: () -> Unit
)

internal fun rankGlobalSearchResults(
    items: List<GlobalSearchItem>,
    query: String,
    kindFilter: SearchResultKind? = null
): List<GlobalSearchItem> {
    val pool = if (kindFilter == null) items else items.filter { it.kind == kindFilter }
    val trimmed = query.trim().lowercase()
    if (trimmed.isEmpty()) return pool
    val tokens = trimmed.split(Regex("\\s+")).filter { it.isNotBlank() }

    return pool.mapNotNull { item ->
        val titleLower = item.title.lowercase()
        val subLower = item.subtitle.lowercase()
        val keysLower = item.keywords.lowercase()
        val pkgLower = item.packageName?.lowercase().orEmpty()
        val haystack = "$titleLower $subLower $keysLower $pkgLower"
        if (!tokens.all { it in haystack }) return@mapNotNull null

        var score = 0
        if (titleLower == trimmed) score += 200
        else if (titleLower.startsWith(trimmed)) score += 120
        else if (trimmed in titleLower) score += 70

        for (tok in tokens) {
            if (titleLower.startsWith(tok)) score += 40
            else if (tok in titleLower) score += 25
            else if (tok in keysLower) score += 15
            else if (tok in subLower || tok in pkgLower) score += 10
        }
        item to score
    }.sortedWith(
        compareByDescending<Pair<GlobalSearchItem, Int>> { it.second }
            .thenBy { it.first.kind.ordinal }
            .thenBy { it.first.title.lowercase() }
    ).map { it.first }
}

internal fun BridgeActivity.buildGlobalSearchCatalog(onDismiss: () -> Unit): List<GlobalSearchItem> {
    val connected = connection != null
    fun go(requiresTv: Boolean = true, action: () -> Unit): () -> Unit = {
        onDismiss()
        if (requiresTv && connection == null) connectionPicker() else action()
    }

    val tools = listOf(
        GlobalSearchItem(
            "tool_remote", "Remote Control & Macro Engine",
            "D-Pad, Touchpad, Voice typing, -10s/+10s, live macro recorder",
            "remote dpad touchpad keyboard voice macro record rewind subtitles audio pins",
            SearchResultKind.TOOL, Mark.REMOTE, onRun = go { show(Panel.REMOTE) }
        ),
        GlobalSearchItem(
            "tool_dual_bt_hid", "Dual Connectivity (BT HID + Wi-Fi)",
            "Pair TV over Bluetooth HID for ~10ms Remote, Keyboard & native Air Mouse cursor alongside Wi-Fi ADB",
            "dual connectivity bluetooth hid fast low latency lag wifi remote mouse cursor pair accessory",
            SearchResultKind.TOOL, Mark.WIFI, onRun = go(requiresTv = false) { showBluetoothHidSheet() }
        ),
        GlobalSearchItem(
            "tool_home_widgets", "Home Screen Widgets (Full Remote & More)",
            "Pin 4 resizable home screen widgets: Full Remote, Quick Bar, Mini D-Pad & Media Tools",
            "widget widgets home screen resizable full remote dpad quick bar media pin launcher shortcut",
            SearchResultKind.TOOL, Mark.APPS, onRun = go(requiresTv = false) { showHomeWidgetsSheet() }
        ),
        GlobalSearchItem(
            "tool_mirror", "Screen Mirror",
            "Live TV preview with tap, hold & swipe control",
            "mirror cast preview touch screen view",
            SearchResultKind.TOOL, Mark.MIRROR, onRun = go { show(Panel.MIRROR) }
        ),
        GlobalSearchItem(
            "tool_bt_audio", "Bluetooth & Audio Switcher",
            "Headphones/soundbar connect, Closed Captions & Late-Night Mode",
            "bluetooth audio headphones earbuds soundbar speakers captions subtitles late night volume",
            SearchResultKind.TOOL, Mark.HEADPHONES, onRun = go { showBluetoothAudioSheet() }
        ),
        GlobalSearchItem(
            "tool_tweaks", "Performance & Display Tweaks",
            "Trim RAM/caches, background process limit, font scale, DPI & frame rate",
            "performance speed ram cache trim lag slow dpi density font scale refresh frame rate animation",
            SearchResultKind.TOOL, Mark.TUNE, onRun = go { show(Panel.TWEAKS) }
        ),
        GlobalSearchItem(
            "tool_kids", "App Freeze / Kids Mode",
            "Hide & lock selected TV apps with optional 4-digit PIN",
            "kids parental lock freeze hide pin password protect block apps",
            SearchResultKind.TOOL, Mark.LOCK, onRun = go { show(Panel.KIDS_MODE) }
        ),
        GlobalSearchItem(
            "tool_net_diag", "Network & Streaming Test",
            "Router ping, internet latency, packet loss, DNS & 4K HDR readiness",
            "network ping speed latency packet loss wifi dns streaming 4k buffering test diagnostics",
            SearchResultKind.TOOL, Mark.SPEED, onRun = go { show(Panel.NET_DIAG) }
        ),
        GlobalSearchItem(
            "tool_usage", "App Usage Dashboard",
            "Interactive screen time, launch frequency & scatter charts",
            "usage stats analytics screen time charts donut bar launches history",
            SearchResultKind.TOOL, Mark.CHART, onRun = go { show(Panel.USAGE) }
        ),
        GlobalSearchItem(
            "tool_multi_tv", "Multi-TV Switcher & Room Actions",
            "Switch saved TVs, Wake-on-LAN & Sleep All Online TVs",
            "switch tv multi room wake wol sleep all devices connect disconnect",
            SearchResultKind.TOOL, Mark.TV, onRun = go(requiresTv = false) { showMultiTvSwitcherSheet() }
        ),
        GlobalSearchItem(
            "tool_power", "Power Menu",
            "Sleep, Wake, Restart, Power Off, Recovery & Wake-on-LAN",
            "power sleep wake restart reboot shutdown off recovery bootloader wol",
            SearchResultKind.TOOL, Mark.POWER, onRun = go { showPowerMenuSheet() }
        ),
        GlobalSearchItem(
            "tool_hdmi", "HDMI Input Switcher",
            "Jump directly to HDMI 1 / 2 / 3 / eARC ports",
            "hdmi input port switch source earc arc ps5 console",
            SearchResultKind.TOOL, Mark.HDMI, onRun = go { showHdmiInputSwitcherSheet() }
        ),
        GlobalSearchItem(
            "tool_cleanup", "Clean Up TV",
            "CleanYourTV debloat profiles ($CLEAN_YOUR_TV_LIST_COUNT lists) with safety guards",
            "clean debloat bloatware disable ads speed up",
            SearchResultKind.TOOL, Mark.CLEAN, onRun = go { show(Panel.CLEAN) }
        ),
        GlobalSearchItem(
            "tool_check", "Check my TV",
            "Verify drift, launcher lock & post-reboot persistence",
            "check drift verify health reboot launcher guard",
            SearchResultKind.TOOL, Mark.CHECK, onRun = go { show(Panel.CHECK) }
        ),
        GlobalSearchItem(
            "tool_apps", "Installed Apps & Sideload",
            "Manage TV apps, batch uninstall, categories & permissions",
            "apps packages uninstall sideload apk manage",
            SearchResultKind.TOOL, Mark.APPS, onRun = go { show(Panel.APPS) }
        ),
        GlobalSearchItem(
            "tool_install", "1-Click Verified Apps",
            "Install SmartTube, Jellyfin, Kodi, VLC, FLauncher, Tubular, Moonlight, Nova, LocalSend",
            "install download smarttube youtube jellyfin kodi aerial views moonlight nova vlc videolan flauncher tubular newpipe localsend",
            SearchResultKind.TOOL, Mark.DOWNLOAD, onRun = go { show(Panel.INSTALL) }
        ),
        GlobalSearchItem(
            "tool_files", "File Manager",
            "Browse TV /sdcard storage, downloads & folders",
            "files folder sdcard storage browse download",
            SearchResultKind.TOOL, Mark.FOLDER, onRun = go { show(Panel.FILES) }
        ),
        GlobalSearchItem(
            "tool_send", "Send Files to TV",
            "Push APKs, movies & photos from phone to TV over Wi-Fi",
            "send upload push apk transfer files media",
            SearchResultKind.TOOL, Mark.UPLOAD, onRun = go { show(Panel.SEND) }
        ),
        GlobalSearchItem(
            "tool_space", "Free up space",
            "Largest TV apps, /sdcard folder breakdown & cache cleaner",
            "storage space disk cache full largest apps",
            SearchResultKind.TOOL, Mark.STORAGE, onRun = go { show(Panel.SPACE) }
        ),
        GlobalSearchItem(
            "tool_dns", "Block Ads (Private DNS)",
            "Configure AdGuard, Mullvad, Control D or NextDNS on TV",
            "dns adblock block ads adguard cloudflare mullvad nextdns",
            SearchResultKind.TOOL, Mark.SHIELD, onRun = go { showDnsOptions() }
        ),
        GlobalSearchItem(
            "tool_display", "Screensaver & Display",
            "Aerial Views switcher, timeout, Stay Awake & HDMI-CEC",
            "screensaver daydream aerial views timeout stay awake cec display",
            SearchResultKind.TOOL, Mark.DISPLAY, onRun = go { show(Panel.DISPLAY) }
        ),
        GlobalSearchItem(
            "tool_routines", "TV Routines & Macros",
            "Create, record & run 1-tap multi-step TV shortcuts",
            "routines macros automation shortcuts movie night hdmi",
            SearchResultKind.TOOL, Mark.SPARK, onRun = go { show(Panel.ROUTINES) }
        ),
        GlobalSearchItem(
            "tool_sleep", "TV Sleep Timer",
            "Auto-pause & sleep TV after 15m / 30m / 60m countdown",
            "sleep timer countdown bedtime auto off",
            SearchResultKind.TOOL, Mark.TIMER, onRun = go { showSleepTimerSheet() }
        ),
        GlobalSearchItem(
            "tool_open_link", "Open Link on TV",
            "Send YouTube (SmartTube) or web URLs straight to TV",
            "link url youtube share stream browser",
            SearchResultKind.TOOL, Mark.LINK, onRun = go { openLinkOnTvSheet() }
        ),
        GlobalSearchItem(
            "tool_backup", "Backup & Restore Setup",
            "Export apps & settings to JSON or restore after TV reset",
            "backup restore export json reset migrate",
            SearchResultKind.TOOL, Mark.DOCUMENT, onRun = go { show(Panel.BACKUP) }
        ),
        GlobalSearchItem(
            "tool_home", "Home & Themes",
            "Change default launcher & apply clean-room 1080p themes",
            "home launcher theme wallpaper projectivy",
            SearchResultKind.TOOL, Mark.HOME, onRun = go { show(Panel.HOME) }
        ),
        GlobalSearchItem(
            "tool_info", "Device Info & Live Telemetry",
            "Live CPU, memory, processes, Wi-Fi & connected devices",
            "info cpu memory ram processes network specs telemetry",
            SearchResultKind.TOOL, Mark.INFO, onRun = go { show(Panel.INFO) }
        ),
        GlobalSearchItem(
            "tool_shell", "ADB Shell / Terminal",
            "Run custom ADB shell commands directly on TV",
            "shell terminal adb command cli",
            SearchResultKind.TOOL, Mark.SHELL, onRun = go { show(Panel.SHELL) }
        ),
        GlobalSearchItem(
            "tool_logcat", "Logcat Inspector",
            "Filter live TV crashes, warnings & app logs",
            "logcat logs debug crash error bug",
            SearchResultKind.TOOL, Mark.BUG, onRun = go { show(Panel.LOGCAT) }
        ),
        GlobalSearchItem(
            "tool_screenshot", "Take TV Screenshot",
            "Capture a crisp PNG screenshot from your TV",
            "screenshot capture photo png screen",
            SearchResultKind.TOOL, Mark.CAMERA, onRun = go { saveScreenshot() }
        ),
        GlobalSearchItem(
            "tool_record", "Record TV Screen (MP4)",
            "Start or stop MP4 screen recording on TV",
            "record video mp4 capture screen",
            SearchResultKind.TOOL, Mark.VIDEO, onRun = go { handleScreenRecordTap() }
        ),
        GlobalSearchItem(
            "tool_appearance", "App Settings (Theme & Phone App Backup / Restore)",
            "Light / Dark mode, Material You colors & phone app settings backup/restore",
            "appearance theme dark light color settings phone app backup restore export import json",
            SearchResultKind.TOOL, Mark.SETTINGS, onRun = go(requiresTv = false) { show(Panel.APPEARANCE) }
        ),
        GlobalSearchItem(
            "tool_media_cast", "Instant Local Media Caster",
            "Stream phone videos, music & photos directly to TV over Wi-Fi",
            "cast stream local video movie photo music http server nova vlc kodi dlna",
            SearchResultKind.TOOL, Mark.CAST, onRun = go { show(Panel.MEDIA_CAST) }
        ),
        GlobalSearchItem(
            "tool_apk_extract", "TV APK Extractor & Backup",
            "Pull installed APKs & split bundles from TV to save or share",
            "extract pull apk backup export split share transfer",
            SearchResultKind.TOOL, Mark.DOWNLOAD, onRun = go { show(Panel.APK_EXTRACTOR) }
        ),
        GlobalSearchItem(
            "tool_boot_mgr", "Auto-Start & Boot Manager",
            "Restrict apps from auto-launching on TV boot or running in background",
            "boot autostart startup background appops restrict ram",
            SearchResultKind.TOOL, Mark.POWER, onRun = go { show(Panel.BOOT_MANAGER) }
        ),
        GlobalSearchItem(
            "tool_thermal_fps", "FPS, Frame-Drop & Thermal Monitor",
            "Live TV SoC temperature chart, jank stats & refresh/GPU overlays",
            "fps thermal temperature heat overheat throttle jank frame drop hud overlay gpu hz",
            SearchResultKind.TOOL, Mark.TEMP, onRun = go { show(Panel.THERMAL_FPS) }
        ),
        GlobalSearchItem(
            "tool_wifi_mgr", "TV Wi-Fi Network Manager",
            "View saved Wi-Fi networks, forget stale SSIDs & join hotspot from phone",
            "wifi ssid hotspot password wireless network 5ghz 2.4ghz forget join",
            SearchResultKind.TOOL, Mark.WIFI, onRun = go { show(Panel.WIFI_MANAGER) }
        ),
        GlobalSearchItem(
            "tool_sec_audit", "TV Security & Privacy Audit",
            "Audit ADB security, SELinux, accessibility & revoke risky permissions",
            "security privacy audit microphone camera overlay unknown sources selinux revoke permissions",
            SearchResultKind.TOOL, Mark.SHIELD, onRun = go { show(Panel.SECURITY_AUDIT) }
        ),
        GlobalSearchItem(
            "tool_key_inspect", "Physical Remote Button Remapper",
            "Intercept Netflix/Prime/Disney+ remote buttons & remap to SmartTube, VLC or macros",
            "key sniffer inspector button remap remapper scancode keycode getevent netflix prime physical remote",
            SearchResultKind.TOOL, Mark.KEY, onRun = go { show(Panel.KEY_INSPECTOR) }
        ),
        GlobalSearchItem(
            "tool_comfort", "Night Comfort & Accessibility",
            "Night Light warm filter, Mono Audio, audio balance & high-contrast text",
            "night light warm blue filter mono audio balance accessibility contrast grayscale colorblind",
            SearchResultKind.TOOL, Mark.DISPLAY, onRun = go { showComfortAccessibilitySheet() }
        ),
        GlobalSearchItem(
            "tool_photo_frame", "TV Photo Frame Album Sync",
            "Sync favorite phone photos to TV screensaver folder",
            "photo frame gallery album pictures screensaver aerial sync wallpaper",
            SearchResultKind.TOOL, Mark.PHOTO, onRun = go { show(Panel.PHOTO_FRAME) }
        ),
        GlobalSearchItem(
            "tool_schedules", "Scheduled TV Routines",
            "Time-based TV routine automations with optional Wake-on-LAN",
            "schedule automation timer daily alarm cron morning bedtime routine",
            SearchResultKind.TOOL, Mark.SCHEDULE, onRun = go { show(Panel.ROUTINES) }
        ),
        GlobalSearchItem(
            "tool_usb_storage", "USB Drive & External Storage Manager",
            "Inspect connected USB flash drives/SSDs, browse files & safely eject/mount",
            "usb flash drive external storage ssd hdd sdcard mount unmount eject exfat ntfs",
            SearchResultKind.TOOL, Mark.STORAGE, onRun = go { show(Panel.USB_STORAGE) }
        ),
        GlobalSearchItem(
            "tool_codec_hdr", "4K HDR & Audio Codec Inspector",
            "Check Dolby Vision, HDR10+, AV1, HEVC 10-bit, Dolby Atmos & HDMI passthrough",
            "codec hdr dolby vision hdr10+ hlg av1 hevc vp9 atmos eac3 dts surround passthrough",
            SearchResultKind.TOOL, Mark.DISPLAY, onRun = go { show(Panel.CODEC_HDR) }
        ),
        GlobalSearchItem(
            "tool_net_traffic", "Per-App Network & Bandwidth Monitor",
            "Inspect per-app downloaded/uploaded MB & block background data in 1 tap",
            "bandwidth traffic data usage netstats background data saver firewall block network",
            SearchResultKind.TOOL, Mark.SPEED, onRun = go { show(Panel.NET_TRAFFIC) }
        ),
        GlobalSearchItem(
            "tool_gamepad", "Virtual Gamepad Controller",
            "Tactile D-Pad, A/B/X/Y & L1/R1/L2/R2 controller for Moonlight & TV games",
            "gamepad controller joystick abxy triggers moonlight gaming retroarch",
            SearchResultKind.TOOL, Mark.GAMEPAD, onRun = go { showVirtualGamepadSheet() }
        ),
        GlobalSearchItem(
            "tool_channels", "TV Channels, Tuner & IPTV Keypad",
            "0–9 numeric keypad, CH+/CH−, Guide/EPG, Last Channel & teletext color keys",
            "channel keypad numbers tuner ota iptv tivimate epg guide teletext",
            SearchResultKind.TOOL, Mark.TV, onRun = go { showChannelZapperSheet() }
        ),
        GlobalSearchItem(
            "tool_notif_dnd", "TV Notifications & Toast Suppressor",
            "Cinema Do Not Disturb mode, inspect TV notifications & block pop-up toasts",
            "notifications dnd do not disturb toast banner pop-up silence mute cinema",
            SearchResultKind.TOOL, Mark.SHIELD, onRun = go { show(Panel.NOTIF_DND) }
        ),
        GlobalSearchItem(
            "tool_clock_ntp", "TV Clock, NTP & Timezone Fixer",
            "Fix HTTPS/TLS certificate errors after power outage with 1-tap NTP & timezone sync",
            "clock time ntp date timezone sync certificate ssl https drift cloudflare",
            SearchResultKind.TOOL, Mark.TIMER, onRun = go { show(Panel.CLOCK_NTP) }
        ),
        GlobalSearchItem(
            "tool_pip", "Picture-in-Picture (PiP) Enabler",
            "Trigger floating corner video window & enable PiP across TV media apps",
            "pip picture in picture floating window corner video background playback",
            SearchResultKind.TOOL, Mark.VIDEO, onRun = go { show(Panel.PIP_ENABLER) }
        ),
        GlobalSearchItem(
            "tool_air_mouse", "Air Mouse · Gyroscope Laser Pointer",
            "Point your phone in the air using the Gyroscope IMU to move the TV cursor & click",
            "air mouse gyroscope imu laser pointer magic remote cursor motion tilt",
            SearchResultKind.TOOL, Mark.REMOTE, onRun = go { showAirMouseSheet() }
        ),
        GlobalSearchItem(
            "tool_virtual_mouse", "Touchpad · Virtual Mouse & 2-Finger Scroll",
            "On-screen cursor click, long-press & 2-finger scroll for sideloaded phone apps",
            "touchpad trackpad virtual mouse cursor airmouse pointer click tap scroll two finger browser sideloaded",
            SearchResultKind.TOOL, Mark.REMOTE, onRun = go { showVirtualMouseSheet() }
        ),
        GlobalSearchItem(
            "tool_adb_autoheal", "Wireless ADB Auto-Heal & Port 5555 Recovery",
            "Recover rotated Android 11–14+ Wireless Debugging ports & lock port 5555",
            "autoheal auto heal port 5555 dynamic port recovery wireless debugging reconnect mdns",
            SearchResultKind.TOOL, Mark.WIFI, onRun = go(requiresTv = false) { showAdbAutoHealSheet() }
        ),
        GlobalSearchItem(
            "tool_task_manager", "Live CPU & RAM Task Manager",
            "Real-time per-app CPU % & RAM process inspector with Force Stop & Cache Clear",
            "task manager processes top cpu ram memory usage hog kill force stop lag",
            SearchResultKind.TOOL, Mark.SPEED, onRun = go { show(Panel.TASK_MANAGER) }
        ),
        GlobalSearchItem(
            "tool_cec_wake", "HDMI-CEC & WakeLock Standby Inspector",
            "Find out why your TV turned on by itself, tune CEC wake flags & block WakeLocks",
            "cec hdmi wake reason turned on by itself phantom wakeup wakelock standby drain sleep",
            SearchResultKind.TOOL, Mark.HDMI, onRun = go { show(Panel.CEC_WAKE) }
        ),
        GlobalSearchItem(
            "tool_screen_cal", "TV Screen Calibration, Overscan & OLED Suite",
            "Adjust wm overscan margins & project lossless OLED uniformity / dead-pixel test slides",
            "calibration overscan margins crop border oled burn-in uniformity dead pixel gray 5% color bars",
            SearchResultKind.TOOL, Mark.DISPLAY, onRun = go { show(Panel.SCREEN_CALIBRATION) }
        ),
        GlobalSearchItem(
            "tool_dns_bench", "Live DNS Speed Benchmark & Ad-Block Verifier",
            "Benchmark DNS latency on TV, verify ad-domain blocking & apply fastest server",
            "dns benchmark latency speed test adblock verify adguard cloudflare quad9 mullvad controld",
            SearchResultKind.TOOL, Mark.SHIELD, onRun = go { show(Panel.DNS_BENCHMARK) }
        ),
        GlobalSearchItem(
            "tool_lan_servers", "LAN Media Server (SMB / NAS / Jellyfin / Plex) Scanner",
            "Discover local SMB, NAS, DLNA, Jellyfin & Plex servers and test TV LAN speed",
            "smb nas dlna upnp jellyfin plex synology media server share windows folder lan speed",
            SearchResultKind.TOOL, Mark.CAST, onRun = go { show(Panel.LAN_SERVERS) }
        ),
        GlobalSearchItem(
            "tool_app_migrator", "App Config & Profile Migrator",
            "Snapshot and clone SmartTube, Kodi, VLC & Nova settings between TVs",
            "migrator profile config settings backup clone smarttube kodi vlc nova android data",
            SearchResultKind.TOOL, Mark.DOCUMENT, onRun = go { show(Panel.APP_MIGRATOR) }
        ),
        GlobalSearchItem(
            "tool_quick_snippets", "Quick Snippets & 15s Auto-Wipe TV Login Vault",
            "Beam saved emails, IPTV M3U URLs & masked passwords with 15s clipboard auto-wipe",
            "snippets password login vault email iptv m3u clipboard auto wipe type keyboard",
            SearchResultKind.TOOL, Mark.KEY, onRun = go(requiresTv = false) { showQuickSnippetsSheet() }
        ),
        GlobalSearchItem(
            "tool_tv_screen_qr", "Scan TV Screen (QR, URL & Activation Code Reader)",
            "Capture TV screen to decode QR codes, URLs & 6–8 character login/activation codes",
            "scan tv screen qr code barcode activation code url login pair sign in",
            SearchResultKind.TOOL, Mark.CAMERA, onRun = go { showTvScreenActivationSheet() }
        ),
        GlobalSearchItem(
            "tool_bt_battery", "Bluetooth Remote & Accessory Battery Monitor",
            "Check live battery percentage for paired TV remotes, game controllers & earbuds",
            "bluetooth battery level remote controller gamepad headphones earbuds percentage low battery",
            SearchResultKind.TOOL, Mark.BLUETOOTH, onRun = go { showBluetoothBatterySheet() }
        ),
        GlobalSearchItem(
            "tool_caption_style", "TV Subtitle & Closed Caption Style Customizer",
            "Customize TV subtitle font scale (50%–200%), Yellow-on-Black, edge drop-shadow & opacity",
            "subtitles closed captions cc font size scale yellow black style contrast accessibility",
            SearchResultKind.TOOL, Mark.DISPLAY, onRun = go { show(Panel.CAPTION_STYLE) }
        ),
        GlobalSearchItem(
            "tool_audio_sync_eq", "HDMI / Bluetooth Audio Lip-Sync & Dialog Enhancer EQ",
            "Adjust TV audio delay (-200ms to +500ms), run flash/beep sync test & apply Dialog/Cinema EQ",
            "audio delay lip sync offset latency equalizer eq surround dialog enhancer bass night earc",
            SearchResultKind.TOOL, Mark.HEADPHONES, onRun = go { show(Panel.AUDIO_SYNC_EQ) }
        ),
        GlobalSearchItem(
            "tool_hidden_menus", "Hidden TV System Menus & Native Settings Deep-Linker",
            "Open hidden native Android TV settings panels blocked by stock Google/Fire TV launchers",
            "hidden settings native menu developer options accessibility apps display sound about",
            SearchResultKind.TOOL, Mark.SETTINGS, onRun = go { showHiddenTvMenusSheet() }
        ),
        GlobalSearchItem(
            "tool_tv_downloader", "Direct TV-Side URL & APK Downloader",
            "Download APKs & media files directly onto TV from URLs without double Wi-Fi hop",
            "direct downloader url wget curl apk download sideload install tv storage",
            SearchResultKind.TOOL, Mark.DOWNLOAD, onRun = go { show(Panel.TV_DOWNLOADER) }
        ),
        GlobalSearchItem(
            "tool_junk_sweeper", "Orphaned .APK, Temp File & Thumbnail Junk Sweeper",
            "Scan and delete leftover .apk installers, thumbnail caches & partial downloads on TV",
            "junk sweeper cleaner orphaned apk temp files thumbnails trash free disk storage",
            SearchResultKind.TOOL, Mark.CLEAN, onRun = go { show(Panel.JUNK_SWEEPER) }
        ),
        GlobalSearchItem(
            "tool_startup_target", "Startup / Boot Auto-Launch Target (\"Always Wake Into…\")",
            "Automatically launch SmartTube, Jellyfin, Kodi or HDMI 1–4 when waking or connecting to TV",
            "startup boot wake auto launch target always open app hdmi default home",
            SearchResultKind.TOOL, Mark.POWER, onRun = go { showStartupAutoLaunchSheet() }
        ),
        GlobalSearchItem(
            "tool_family_remote", "Simple Family / Guest Remote Mode (Big-Button View)",
            "High-contrast XL remote with Power, Volume, D-Pad & 4 favorite app tiles",
            "simple family guest senior kids big button xl remote easy view",
            SearchResultKind.TOOL, Mark.REMOTE, onRun = go { showSimpleFamilyRemoteSheet { code -> sendKey(code) } }
        ),
        GlobalSearchItem(
            "tool_adoptable_usb", "Adoptable Storage & Move Apps to USB Manager",
            "Enable Force Allow on External and migrate heavy TV apps to a USB flash drive or SSD",
            "adoptable storage move apps to usb external expand disk partition force_allow_on_external",
            SearchResultKind.TOOL, Mark.STORAGE, onRun = go { show(Panel.ADOPTABLE_STORAGE) }
        ),
        GlobalSearchItem(
            "tool_crash_doctor", "App Crash Loop Rescue & Safe-Mode Doctor",
            "Detect apps stuck in crash/ANR loops, break black-screen flickers & rollback bad updates",
            "crash loop rescue safe mode doctor anr freeze optimizing storage black screen rollback",
            SearchResultKind.TOOL, Mark.BUG, onRun = go { show(Panel.CRASH_DOCTOR) }
        ),
        GlobalSearchItem(
            "tool_hud_intercom", "TV Ambient Clock HUD & Family Intercom Banner",
            "Flash time/now-playing HUD or beam household messages ('Dinner is ready!') onto TV screen",
            "ambient clock hud overlay family intercom message banner note dinner ready on screen",
            SearchResultKind.TOOL, Mark.TV, onRun = go { showTvHudAndIntercomSheet() }
        ),
        GlobalSearchItem(
            "tool_force_landscape", "Sideloaded App Force-Landscape Rotator",
            "Force portrait mobile APKs into 16:9 widescreen landscape on your TV",
            "rotate rotation landscape portrait sideways pillarbox widescreen orientation sideloaded",
            SearchResultKind.TOOL, Mark.DISPLAY, onRun = go { showForceLandscapeRotatorSheet() }
        ),
        GlobalSearchItem(
            "tool_autoupdate_guard", "Play Store Auto-Update Blocker & App Version Freeze",
            "Prevent Google Play from silently overwriting sideloaded Kodi, SmartTube or custom APKs",
            "play store auto update blocker version freeze protect sideloaded installer vending",
            SearchResultKind.TOOL, Mark.LOCK, onRun = go { show(Panel.AUTO_UPDATE_GUARD) }
        ),
        GlobalSearchItem(
            "tool_bt_a2dp_codec", "TV Bluetooth Audio A2DP Codec & Quality Inspector",
            "Check active Bluetooth audio codec (LDAC, aptX HD, AAC, SBC), sample rate & bit depth",
            "a2dp bluetooth codec ldac aptx aac sbc sample rate khz bitrate audio quality",
            SearchResultKind.TOOL, Mark.HEADPHONES, onRun = go { showBluetoothCodecInspectorSheet() }
        ),
        GlobalSearchItem(
            "tool_sub_playlist_push", "1-Tap Kodi / VLC Subtitle & M3U Playlist Pusher",
            "Push external .SRT / .ASS / .VTT subtitles or .M3U IPTV playlists directly to TV folders",
            "srt ass vtt subtitle m3u m3u8 playlist pusher dropzone kodi vlc nova tivimate",
            SearchResultKind.TOOL, Mark.UPLOAD, onRun = go { show(Panel.SUBTITLE_PLAYLIST_PUSHER) }
        ),
        GlobalSearchItem(
            "tool_diag_exporter", "TV Diagnostic Health Report Exporter",
            "Export a single-page privacy-scrubbed Markdown / Text TV health summary",
            "diagnostic health report exporter dossier markdown summary redact share support",
            SearchResultKind.TOOL, Mark.DOCUMENT, onRun = go { showDiagnosticReportExporterSheet() }
        ),
        GlobalSearchItem(
            "tool_a11y_mgr", "Accessibility Service Manager & Auto-Repair",
            "Fix Projectivy Launcher, Button Mapper & tvQuickActions turning off after reboot",
            "accessibility service auto repair projectivy button mapper tvquickactions turned off reboot snapshot",
            SearchResultKind.TOOL, Mark.SHIELD, onRun = go { show(Panel.ACCESSIBILITY_MGR) }
        ),
        GlobalSearchItem(
            "tool_vpn_monitor", "TV VPN Tunnel Monitor & Kill-Switch Guard",
            "Check active tun0/wg0 VPN tunnel, exit IP & enforce Always-On VPN lockdown",
            "vpn tunnel wireguard openvpn tailscale mullvad proton nord exit ip killswitch always on lockdown",
            SearchResultKind.TOOL, Mark.LOCK, onRun = go { show(Panel.VPN_MONITOR) }
        ),
        GlobalSearchItem(
            "tool_widevine_drm", "Widevine DRM (L1 / L3) & HDCP 2.2 Inspector",
            "Verify Widevine L1/L3 security level & HDCP 2.2 for 4K Netflix, Disney+ & Prime",
            "widevine drm l1 l3 hdcp 2.2 4k 480p sd netflix disney prime certification streaming quality",
            SearchResultKind.TOOL, Mark.CHECK, onRun = go { showWidevineDrmInspectorSheet() }
        ),
        GlobalSearchItem(
            "tool_display_modes", "HDMI Resolution & Refresh Rate Switcher",
            "Switch 4K/1080p & 23.976Hz / 24Hz / 50Hz / 60Hz / 120Hz hardware display modes",
            "hdmi resolution refresh rate hz 24hz 23.976 50hz 60hz 120hz judder cinema framerate mode switcher",
            SearchResultKind.TOOL, Mark.DISPLAY, onRun = go { show(Panel.DISPLAY_MODES) }
        ),
        GlobalSearchItem(
            "tool_doze_whitelist", "Per-App Doze & Standby Keep-Alive Whitelist",
            "Stop Android TV from killing VPNs, Tailscale, Plex, Syncthing or Kodi in standby",
            "doze standby whitelist keep alive battery optimization background killed tailscale plex syncthing",
            SearchResultKind.TOOL, Mark.POWER, onRun = go { show(Panel.DOZE_WHITELIST) }
        ),
        GlobalSearchItem(
            "tool_ime_keyboard", "TV Virtual Keyboard (IME) & Auto-Hide",
            "Auto-hide giant on-screen TV keyboard & switch between Gboard, Leanback & ADB IME",
            "ime virtual keyboard on screen auto hide dismiss gboard leanback input method",
            SearchResultKind.TOOL, Mark.KEY, onRun = go { showImeKeyboardManagerSheet() }
        ),
        GlobalSearchItem(
            "tool_privacy_killswitch", "TV Mic, Camera & Assistant Privacy Kill-Switch",
            "Disable TV microphone/camera hardware sensors, mute voice assistant & opt out of ads",
            "privacy killswitch microphone mic camera sensor mute voice assistant hey google telemetry opt out",
            SearchResultKind.TOOL, Mark.SHIELD, onRun = go { showPrivacyKillSwitchSheet() }
        ),
        GlobalSearchItem(
            "tool_storage_bench", "Internal & USB Storage Speed Benchmark",
            "Measure real sequential Read/Write MB/s on TV internal flash & USB flash drives",
            "storage benchmark speed test read write mb/s usb flash ssd drive throughput dd",
            SearchResultKind.TOOL, Mark.SPEED, onRun = go { show(Panel.STORAGE_BENCHMARK) }
        ),
        GlobalSearchItem(
            "tool_multi_window", "Split-Screen & Freeform Multi-Window Mode",
            "Enable freeform multi-window & launch 2 TV apps side-by-side on one screen",
            "split screen multi window freeform side by side two apps dual multitasking",
            SearchResultKind.TOOL, Mark.TV, onRun = go { show(Panel.MULTI_WINDOW) }
        ),
        GlobalSearchItem(
            "tool_smart_webhooks", "Smart Home & LAN Webhook Triggers",
            "Fire Home Assistant, WLED, Philips Hue or custom LAN HTTP scenes in 1 tap",
            "smart home webhook home assistant hass wled hue lights movie scene lan http trigger",
            SearchResultKind.TOOL, Mark.SPARK, onRun = go(requiresTv = false) { show(Panel.SMART_HOME_WEBHOOKS) }
        ),
        GlobalSearchItem(
            "tool_ota_blocker", "System OTA Firmware Blocker & Guard",
            "Freeze forced Android TV / Fire TV OS firmware updaters safely",
            "ota firmware system update blocker forced upgrade prevent",
            SearchResultKind.TOOL, Mark.SHIELD, onRun = go { show(Panel.OTA_BLOCKER) }
        ),
        GlobalSearchItem(
            "tool_bt_latency", "Private Listening & BT Latency Tuner",
            "Toggle Bluetooth A2DP offload, independent earbud volume & AudioFlinger buffer",
            "private listening bluetooth low latency a2dp offload earbuds buffer jitter",
            SearchResultKind.TOOL, Mark.HEADPHONES, onRun = go { showBluetoothLowLatencySheet() }
        ),
        GlobalSearchItem(
            "tool_hosts_doh", "Hosts File Inspector & Custom Private DNS",
            "Inspect /etc/hosts entries & apply NextDNS or ControlD DNS-over-TLS",
            "hosts file nextdns controld dot custom private dns tracker inspector",
            SearchResultKind.TOOL, Mark.SHIELD, onRun = go { show(Panel.HOSTS_DOH) }
        ),
        GlobalSearchItem(
            "tool_multi_user", "Multi-User & Restricted Guest Profiles",
            "Create restricted Kids or Guest profiles and switch TV users",
            "multi user guest restricted profile switch create remove account",
            SearchResultKind.TOOL, Mark.LOCK, onRun = go { show(Panel.MULTI_USER) }
        ),
        GlobalSearchItem(
            "tool_zram_opt", "RAM ZRAM & Low-Memory Optimizer",
            "Inspect ZRAM swap, swappiness & background caps on 1–2 GB RAM TVs",
            "zram swap low memory lmk killer swappiness ram optimizer 1gb 2gb",
            SearchResultKind.TOOL, Mark.SPEED, onRun = go { show(Panel.ZRAM_OPTIMIZER) }
        ),
        GlobalSearchItem(
            "tool_mirror_inspect", "Screen Mirror Magnifier & Pixel Color Inspector",
            "Zoom live TV mirror 2x/3x and read pixel #RRGGBB hex & (X, Y) coordinates",
            "magnifier zoom pixel color hex rgb coordinate crosshair screen mirror",
            SearchResultKind.TOOL, Mark.DISPLAY, onRun = go { show(Panel.MIRROR) }
        ),
        GlobalSearchItem(
            "tool_media_cache_opt", "Kodi / SmartTube / Jellyfin Cache Optimizer",
            "Safely clean poster artwork & video thumbnail caches without data loss",
            "kodi smarttube jellyfin plex artwork thumbnail cache cleaner optimize",
            SearchResultKind.TOOL, Mark.CLEAN, onRun = go { show(Panel.MEDIA_CACHE_OPT) }
        ),
        GlobalSearchItem(
            "tool_net_iface", "Ethernet & Wi-Fi IP, Gateway & DNS Config",
            "Inspect IPv4 subnet, router gateway, MAC & DNS and flush resolver cache",
            "ethernet ipv4 subnet gateway mac resolver dns flush interface network",
            SearchResultKind.TOOL, Mark.WIFI, onRun = go { show(Panel.NET_IFACE_CONFIG) }
        ),
        GlobalSearchItem(
            "tool_perm_matrix", "Installed App Permission Matrix",
            "Audit apps holding Microphone, Camera, Location & Storage grants with 1-tap revoke",
            "permission matrix microphone camera location storage revoke privacy matrix",
            SearchResultKind.TOOL, Mark.SHIELD, onRun = go { show(Panel.PERMISSION_MATRIX) }
        ),
        GlobalSearchItem(
            "tool_captive_portal", "Hotel / Travel Wi-Fi Captive Portal Helper",
            "Launch hotel Wi-Fi portal login on TV or disable offline portal checks",
            "hotel travel wifi captive portal sign in neverssl login helper",
            SearchResultKind.TOOL, Mark.WIFI, onRun = go { showCaptivePortalHelperSheet() }
        ),
        GlobalSearchItem(
            "tool_guide", "ADB Debugging Setup Guide",
            "4-step guide for Google TV, Android TV, Fire TV & Xiaomi",
            "adb guide help setup debugging pair",
            SearchResultKind.TOOL, Mark.INFO, onRun = go(requiresTv = false) { show(Panel.ADB_GUIDE) }
        )
    )

    val routines = if (connected) {
        loadTvRoutines().map { r ->
            GlobalSearchItem(
                id = "routine_${r.id}",
                title = r.name,
                subtitle = "Run Macro · ${r.steps.size} step(s)",
                keywords = "macro routine ${r.subtitle}",
                kind = SearchResultKind.ROUTINE,
                icon = Mark.SPARK,
                onRun = go { runTvRoutine(r) }
            )
        }
    } else emptyList()

    return tools + routines
}

internal fun BridgeActivity.showGlobalSearchSheet(initialQuery: String = "") {
    val tv = connection
    showSheet("Search A4 TV Bridge", icon = Mark.SEARCH) { popup, frame ->
        val body = column()
        val baseItems = buildGlobalSearchCatalog { popup.dismiss() }
        var tvAppItems: List<GlobalSearchItem> = emptyList()
        var loadingApps = tv != null
        var query = initialQuery
        var activeFilter: SearchResultKind? = null

        // Search input + Clear button
        val inputRow = row().apply {
            background = inputBackground(surfaceElevated, 14)
            setPadding(px(12), px(2), px(6), px(2))
        }
        inputRow.addView(Glyph(this, Mark.SEARCH, muted, 18),
            LinearLayout.LayoutParams(px(20), px(20)).apply { marginEnd = px(8) })

        val searchBox = input("Search tools, TV apps, macros, settings…").apply {
            setSingleLine()
            setText(initialQuery)
            setSelection(text.length)
            background = null
            textSize = 14f
            setPadding(0, px(11), 0, px(11))
            contentDescription = "Global search input"
        }
        val clearBtn = text("✕", 14, muted, bold = true).apply {
            gravity = Gravity.CENTER
            minWidth = px(40)
            minHeight = px(40)
            visibility = if (initialQuery.isEmpty()) View.GONE else View.VISIBLE
            isClickable = true
            isFocusable = true
            contentDescription = "Clear search"
            setOnClickListener { searchBox.setText("") }
        }
        inputRow.addView(searchBox, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f))
        inputRow.addView(clearBtn)
        body.addView(inputRow, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(10) })

        // Filter Chips Row (All | Tools | TV Apps | Macros)
        val filterRow = row()
        val filterOptions = listOf<Pair<String, SearchResultKind?>>(
            "All" to null,
            "Tools" to SearchResultKind.TOOL,
            "TV Apps" to SearchResultKind.TV_APP,
            "Macros" to SearchResultKind.ROUTINE
        )
        val filterViews = mutableListOf<android.widget.TextView>()
        val resultsHost = column()

        fun renderResults() {
            if (!popup.isShowing) return
            resultsHost.removeAllViews()
            clearBtn.visibility = if (query.isEmpty()) View.GONE else View.VISIBLE

            val combined = baseItems + tvAppItems
            val matches = rankGlobalSearchResults(combined, query, activeFilter)

            if (tv != null && query.trim().length >= 2) {
                val q = query.trim()
                val tvSearchRow = row().apply {
                    background = interactiveBackground(
                        card(tint, 14, outlined = false).apply { setStroke(px(1), accent) },
                        radius = 14
                    )
                    minimumHeight = px(52)
                    setPadding(px(12), px(9), px(12), px(9))
                    isClickable = true
                    isFocusable = true
                    contentDescription = "Search \"$q\" directly on TV"
                    addView(Glyph(this@showGlobalSearchSheet, Mark.TV, accent, 18),
                        LinearLayout.LayoutParams(px(22), px(22)).apply { marginEnd = px(10) })
                    val col = column().apply {
                        addView(text("Search \"$q\" on TV", 14, accent, bold = true).apply {
                            isSingleLine = true
                            ellipsize = android.text.TextUtils.TruncateAt.END
                        })
                        addView(text("Opens TV Search & types this query on ${tvTitle() ?: tv.model}", 11, muted))
                    }
                    addView(col, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f))
                    setOnClickListener {
                        popup.dismiss()
                        tvTask({
                            key(84) // KEYCODE_SEARCH
                            Thread.sleep(450)
                            pasteClipboardText(q)
                            key(66) // KEYCODE_ENTER
                        }) {
                            report("Searched \"$q\" on TV.", NoticeTone.SUCCESS)
                        }
                    }
                }
                resultsHost.addView(tvSearchRow, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
                    bottomMargin = px(10)
                })
            }

            if (activeFilter == SearchResultKind.TV_APP && loadingApps) {
                resultsHost.addView(text("Loading installed TV apps…", 13, muted).apply {
                    setPadding(px(4), px(8), px(4), px(8))
                })
                return
            }

            if (matches.isEmpty()) {
                resultsHost.addView(text("No matching tools, TV apps, or macros found.", 13, muted).apply {
                    background = card(surfaceElevated, 14, outlined = true)
                    setPadding(px(14), px(12), px(14), px(12))
                })
                return
            }

            val visible = matches.take(28)
            visible.forEach { item ->
                val rowView = row().apply {
                    background = interactiveBackground(card(surfaceElevated, 14, outlined = true), radius = 14)
                    minimumHeight = px(56)
                    setPadding(px(12), px(9), px(12), px(9))
                    isClickable = true
                    isFocusable = true
                    contentDescription = "${item.title}, ${item.kind.label}"
                    setOnClickListener { item.onRun() }
                }

                if (item.packageName != null) {
                    rowView.addView(appBadge(item.packageName), LinearLayout.LayoutParams(px(34), px(34)).apply { marginEnd = px(10) })
                } else {
                    val badge = FrameLayout(this).apply {
                        background = rounded(tint, 10)
                        addView(Glyph(this@showGlobalSearchSheet, item.icon, accent, 17),
                            FrameLayout.LayoutParams(px(19), px(19), Gravity.CENTER))
                    }
                    rowView.addView(badge, LinearLayout.LayoutParams(px(34), px(34)).apply { marginEnd = px(10) })
                }

                val col = column().apply {
                    addView(text(item.title, 14, ink, bold = true).apply {
                        isSingleLine = true
                        ellipsize = android.text.TextUtils.TruncateAt.END
                    })
                    addView(text(item.subtitle, 11, muted).apply {
                        setPadding(0, px(2), 0, 0)
                        isSingleLine = true
                        ellipsize = android.text.TextUtils.TruncateAt.END
                    })
                    val compat = if (tv != null && item.kind == SearchResultKind.TOOL) {
                        featureForSearchId(item.id)?.let(tv::compatFor)
                    } else null
                    val badgeText = compat?.badge?.takeIf { it.isNotBlank() }
                    if (badgeText != null) {
                        addView(compatPill(badgeText, compat.tone), LinearLayout.LayoutParams(BridgeActivity.WRAP, BridgeActivity.WRAP).apply {
                            topMargin = px(4)
                        })
                    }
                }
                rowView.addView(col, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f).apply { marginEnd = px(8) })

                if (item.kind == SearchResultKind.TOOL || item.kind == SearchResultKind.ROUTINE) {
                    val isFav = isFavouriteFeature(item.id)
                    val starBox = FrameLayout(this).apply {
                        background = interactiveBackground(
                            card(if (isFav) warningBg else field, 10, outlined = true).apply {
                                if (isFav) setStroke(px(1), orange)
                            },
                            radius = 10
                        )
                        isClickable = true
                        isFocusable = true
                        contentDescription = if (isFav) "Remove ${item.title} from Favourites" else "Add ${item.title} to Favourites"
                        addView(
                            Glyph(this@showGlobalSearchSheet, Mark.STAR, if (isFav) orange else muted, 15),
                            FrameLayout.LayoutParams(px(16), px(16), Gravity.CENTER)
                        )
                        setOnClickListener {
                            val nowFav = toggleFavouriteFeature(item.id)
                            report(
                                if (nowFav) "Added \"${item.title}\" to Favourites." else "Removed \"${item.title}\" from Favourites.",
                                NoticeTone.SUCCESS
                            )
                            renderResults()
                        }
                    }
                    rowView.addView(starBox, LinearLayout.LayoutParams(px(32), px(32)).apply { marginEnd = px(8) })
                }

                val pillColor = when (item.kind) {
                    SearchResultKind.TOOL -> accent
                    SearchResultKind.TV_APP -> green
                    SearchResultKind.ROUTINE -> purple
                }
                val actionLabel = when (item.kind) {
                    SearchResultKind.TV_APP -> "Open"
                    SearchResultKind.ROUTINE -> "Run"
                    SearchResultKind.TOOL -> "›"
                }
                rowView.addView(text(actionLabel, if (actionLabel == "›") 18 else 11, pillColor, bold = true).apply {
                    if (actionLabel != "›") {
                        background = card(field, 9, outlined = true)
                        setPadding(px(9), px(4), px(9), px(4))
                    }
                })
                resultsHost.addView(rowView, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
                    bottomMargin = px(7)
                })
            }
        }

        fun syncFilters() {
            filterOptions.forEachIndexed { idx, (_, kind) ->
                val active = activeFilter == kind
                val v = filterViews[idx]
                v.setTextColor(if (active) Color.WHITE else muted)
                v.background = interactiveBackground(
                    if (active) card(accentStrong, 10, outlined = false) else card(surfaceElevated, 10, outlined = true),
                    radius = 10
                )
            }
            renderResults()
        }

        filterOptions.forEachIndexed { idx, (label, kind) ->
            val chip = text(label, 12, muted, bold = true).apply {
                gravity = Gravity.CENTER
                minHeight = px(38)
                minimumHeight = px(38)
                setPadding(px(6), px(6), px(6), px(6))
                isClickable = true
                isFocusable = true
                setOnClickListener {
                    activeFilter = kind
                    syncFilters()
                }
            }
            filterViews += chip
            filterRow.addView(chip, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f).apply {
                if (idx > 0) marginStart = px(6)
            })
        }
        body.addView(filterRow, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(10) })
        body.addView(resultsHost, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP))
        attachSheetBody(frame, body)

        searchBox.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                query = s?.toString().orEmpty()
                renderResults()
            }
            override fun afterTextChanged(s: Editable?) = Unit
        })

        syncFilters()
        searchBox.post { searchBox.requestFocus() }

        // Load connected TV apps asynchronously so users can launch any TV app straight from search
        if (tv != null) {
            tvTask({
                val userPkgs = runCatching { userPackages() }.getOrDefault(emptySet())
                installed().filter { it.enabled }.sortedWith(
                    compareByDescending<InstalledPackage> { it.id in userPkgs || it.id in KNOWN_TV_APP_NAMES }
                        .thenBy { displayName(it.id).lowercase() }
                )
            }) { apps ->
                loadingApps = false
                tvAppItems = apps.map { app ->
                    GlobalSearchItem(
                        id = "app_${app.id}",
                        title = displayName(app.id),
                        subtitle = "Launch on TV · ${app.id}",
                        keywords = "app open launch ${app.id}",
                        kind = SearchResultKind.TV_APP,
                        icon = Mark.APPS,
                        packageName = app.id,
                        onRun = {
                            popup.dismiss()
                            tvTask({ openApp(app.id) }) {
                                report("Opened ${displayName(app.id)} on TV.", NoticeTone.SUCCESS)
                            }
                        }
                    )
                }
                renderResults()
            }
        }
    }
}

private const val PREF_FAVOURITE_FEATURES = "home_favourite_feature_ids"

internal fun BridgeActivity.loadFavouriteFeatureIds(): List<String> {
    val raw = preferences.getString(PREF_FAVOURITE_FEATURES, "").orEmpty()
    if (raw.isBlank()) return emptyList()
    return raw.split(",").map { it.trim() }.filter { it.isNotEmpty() }.distinct()
}

internal fun BridgeActivity.saveFavouriteFeatureIds(ids: List<String>) {
    val normalized = ids.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
    preferences.edit().putString(PREF_FAVOURITE_FEATURES, normalized.joinToString(",")).apply()
}

internal fun BridgeActivity.isFavouriteFeature(id: String): Boolean {
    return id in loadFavouriteFeatureIds()
}

internal fun BridgeActivity.toggleFavouriteFeature(id: String): Boolean {
    val current = loadFavouriteFeatureIds().toMutableList()
    val added = if (id in current) {
        current.remove(id)
        false
    } else {
        current.add(id)
        true
    }
    saveFavouriteFeatureIds(current)
    return added
}

internal fun BridgeActivity.resolveFavouriteFeatures(onDismiss: () -> Unit = {}): List<GlobalSearchItem> {
    val catalogById = buildGlobalSearchCatalog(onDismiss).associateBy { it.id }
    return loadFavouriteFeatureIds().mapNotNull { catalogById[it] }
}

internal fun BridgeActivity.showManageFavouritesSheet(onUpdated: () -> Unit = { refresh() }) {
    showSheet("Favourites · Pin Features", icon = Mark.STAR) { popup, frame ->
        val body = column()
        body.addView(text("Star any individual feature to pin it to your Home screen for 1-tap access.", 13, muted).apply {
            setPadding(0, 0, 0, px(10))
        })

        val allFeatures = buildGlobalSearchCatalog(onDismiss = { popup.dismiss() })
        var query = ""
        var showOnlyStarred = false

        val searchBox = input("Search any feature to add to Favourites…").apply {
            setSingleLine(true)
        }
        body.addView(searchBox, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
            bottomMargin = px(10)
        })

        val filterRow = row()
        val allTab = text("All Features (${allFeatures.size})", 12, Color.WHITE, bold = true).apply {
            gravity = Gravity.CENTER
            minHeight = px(38)
            minimumHeight = px(38)
            setPadding(px(10), px(6), px(10), px(6))
            isClickable = true
            isFocusable = true
        }
        val starredTab = text("Starred (0)", 12, muted, bold = true).apply {
            gravity = Gravity.CENTER
            minHeight = px(38)
            minimumHeight = px(38)
            setPadding(px(10), px(6), px(10), px(6))
            isClickable = true
            isFocusable = true
        }
        filterRow.addView(allTab, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f))
        filterRow.addView(starredTab, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f).apply { marginStart = px(8) })
        body.addView(filterRow, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
            bottomMargin = px(10)
        })

        val listHost = column()
        body.addView(listHost, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP))

        fun syncTabs(starredCount: Int) {
            starredTab.text = "Starred ($starredCount)"
            allTab.setTextColor(if (!showOnlyStarred) Color.WHITE else muted)
            allTab.background = interactiveBackground(
                if (!showOnlyStarred) card(accentStrong, 10, outlined = false) else card(surfaceElevated, 10, outlined = true),
                radius = 10
            )
            starredTab.setTextColor(if (showOnlyStarred) Color.WHITE else muted)
            starredTab.background = interactiveBackground(
                if (showOnlyStarred) card(accentStrong, 10, outlined = false) else card(surfaceElevated, 10, outlined = true),
                radius = 10
            )
        }

        fun renderFeatures() {
            listHost.removeAllViews()
            val starredIds = loadFavouriteFeatureIds()
            val starredSet = starredIds.toSet()
            syncTabs(starredSet.size)

            val q = query.trim().lowercase()
            val filtered = allFeatures.filter { item ->
                if (showOnlyStarred && item.id !in starredSet) return@filter false
                if (q.isEmpty()) return@filter true
                item.title.lowercase().contains(q) ||
                    item.subtitle.lowercase().contains(q) ||
                    item.keywords.lowercase().contains(q)
            }.sortedWith(
                compareByDescending<GlobalSearchItem> { it.id in starredSet }
                    .thenBy { if (it.id in starredSet) starredIds.indexOf(it.id) else Int.MAX_VALUE }
            )

            if (filtered.isEmpty()) {
                val emptyMsg = if (showOnlyStarred) {
                    "No features starred yet. Switch to \"All Features\" and tap + Star on any tool you want on your Home screen."
                } else {
                    "No matching features found for \"$query\"."
                }
                listHost.addView(text(emptyMsg, 13, muted).apply {
                    background = card(surfaceElevated, 14, outlined = true)
                    setPadding(px(14), px(12), px(14), px(12))
                })
                return
            }

            filtered.forEach { item ->
                val isFav = item.id in starredSet
                val rowView = row().apply {
                    background = interactiveBackground(
                        card(surfaceElevated, 14, outlined = true).apply {
                            if (isFav) setStroke(px(1), orange)
                        },
                        radius = 14
                    )
                    minimumHeight = px(58)
                    setPadding(px(12), px(9), px(12), px(9))
                    isClickable = true
                    isFocusable = true
                    contentDescription = "${item.title}, ${if (isFav) "Starred in Favourites" else "Tap to add to Favourites"}"
                }

                val badge = FrameLayout(this).apply {
                    background = rounded(if (isFav) warningBg else tint, 10)
                    addView(
                        Glyph(this@showManageFavouritesSheet, item.icon, if (isFav) orange else accent, 17),
                        FrameLayout.LayoutParams(px(19), px(19), Gravity.CENTER)
                    )
                }
                rowView.addView(badge, LinearLayout.LayoutParams(px(36), px(36)).apply { marginEnd = px(10) })

                val col = column().apply {
                    addView(text(item.title, 14, ink, bold = true).apply {
                        isSingleLine = true
                        ellipsize = android.text.TextUtils.TruncateAt.END
                    })
                    addView(text(item.subtitle, 11, muted).apply {
                        setPadding(0, px(2), 0, 0)
                        isSingleLine = true
                        ellipsize = android.text.TextUtils.TruncateAt.END
                    })
                }
                rowView.addView(col, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f).apply { marginEnd = px(8) })

                val starBtn = row().apply {
                    gravity = Gravity.CENTER
                    background = card(if (isFav) warningBg else field, 10, outlined = true).apply {
                        setStroke(px(1), if (isFav) orange else edge)
                    }
                    minimumHeight = px(34)
                    setPadding(px(10), px(5), px(10), px(5))
                    addView(
                        Glyph(this@showManageFavouritesSheet, Mark.STAR, if (isFav) orange else muted, 14),
                        LinearLayout.LayoutParams(px(14), px(14)).apply { marginEnd = px(5) }
                    )
                    addView(text(if (isFav) "Starred" else "+ Star", 11, if (isFav) orange else ink, bold = true))
                }
                rowView.addView(starBtn)

                rowView.setOnClickListener {
                    toggleFavouriteFeature(item.id)
                    renderFeatures()
                    onUpdated()
                }

                listHost.addView(rowView, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
                    bottomMargin = px(7)
                })
            }
        }

        allTab.setOnClickListener {
            showOnlyStarred = false
            renderFeatures()
        }
        starredTab.setOnClickListener {
            showOnlyStarred = true
            renderFeatures()
        }

        searchBox.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                query = s?.toString().orEmpty()
                renderFeatures()
            }
            override fun afterTextChanged(s: Editable?) = Unit
        })

        attachSheetBody(frame, body)
        renderFeatures()
    }
}

private const val PREF_QUICK_ACTION_FEATURES = "home_quick_action_feature_ids"

internal val DEFAULT_QUICK_ACTION_FEATURE_IDS = listOf(
    "tool_cleanup",
    "tool_check",
    "tool_install",
    "tool_home",
    "tool_space",
    "tool_dns",
    "tool_usage",
    "tool_backup"
)

internal fun BridgeActivity.loadQuickActionFeatureIds(): List<String> {
    if (!preferences.contains(PREF_QUICK_ACTION_FEATURES)) {
        return DEFAULT_QUICK_ACTION_FEATURE_IDS
    }
    val raw = preferences.getString(PREF_QUICK_ACTION_FEATURES, "").orEmpty()
    if (raw.isBlank()) return emptyList()
    return raw.split(",").map { it.trim() }.filter { it.isNotEmpty() }.distinct()
}

internal fun BridgeActivity.saveQuickActionFeatureIds(ids: List<String>) {
    val normalized = ids.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
    preferences.edit().putString(PREF_QUICK_ACTION_FEATURES, normalized.joinToString(",")).apply()
}

internal fun BridgeActivity.isQuickActionFeature(id: String): Boolean {
    return id in loadQuickActionFeatureIds()
}

internal fun BridgeActivity.toggleQuickActionFeature(id: String): Boolean {
    val current = loadQuickActionFeatureIds().toMutableList()
    val added = if (id in current) {
        current.remove(id)
        false
    } else {
        current.add(id)
        true
    }
    saveQuickActionFeatureIds(current)
    return added
}

internal fun BridgeActivity.showManageQuickActionsSheet(onUpdated: () -> Unit = { refresh() }) {
    showSheet("Quick Actions · Add / Remove", icon = Mark.SPARK) { popup, frame ->
        val body = column()
        body.addView(text("Choose which features appear in your Quick Actions grid on the Home screen. \"About & Updates\" is always shown last.", 13, muted).apply {
            setPadding(0, 0, 0, px(10))
        })

        val allFeatures = buildGlobalSearchCatalog(onDismiss = { popup.dismiss() })
        var query = ""
        var showOnlySelected = false

        val searchBox = input("Search any feature to add or remove…").apply {
            setSingleLine(true)
        }
        body.addView(searchBox, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
            bottomMargin = px(10)
        })

        val filterRow = row()
        val allTab = text("All Features (${allFeatures.size})", 12, Color.WHITE, bold = true).apply {
            gravity = Gravity.CENTER
            minHeight = px(38)
            minimumHeight = px(38)
            setPadding(px(10), px(6), px(10), px(6))
            isClickable = true
            isFocusable = true
        }
        val selectedTab = text("Added (0)", 12, muted, bold = true).apply {
            gravity = Gravity.CENTER
            minHeight = px(38)
            minimumHeight = px(38)
            setPadding(px(10), px(6), px(10), px(6))
            isClickable = true
            isFocusable = true
        }
        val resetBtn = text("Reset Default", 12, accent, bold = true).apply {
            gravity = Gravity.CENTER
            minHeight = px(38)
            minimumHeight = px(38)
            background = interactiveBackground(card(surfaceElevated, 10, outlined = true), radius = 10)
            setPadding(px(10), px(6), px(10), px(6))
            isClickable = true
            isFocusable = true
        }
        filterRow.addView(allTab, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f))
        filterRow.addView(selectedTab, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f).apply { marginStart = px(8) })
        filterRow.addView(resetBtn, LinearLayout.LayoutParams(BridgeActivity.WRAP, BridgeActivity.WRAP).apply { marginStart = px(8) })
        body.addView(filterRow, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
            bottomMargin = px(10)
        })

        val listHost = column()
        body.addView(listHost, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP))

        fun syncTabs(selectedCount: Int) {
            selectedTab.text = "Added ($selectedCount)"
            allTab.setTextColor(if (!showOnlySelected) Color.WHITE else muted)
            allTab.background = interactiveBackground(
                if (!showOnlySelected) card(accentStrong, 10, outlined = false) else card(surfaceElevated, 10, outlined = true),
                radius = 10
            )
            selectedTab.setTextColor(if (showOnlySelected) Color.WHITE else muted)
            selectedTab.background = interactiveBackground(
                if (showOnlySelected) card(accentStrong, 10, outlined = false) else card(surfaceElevated, 10, outlined = true),
                radius = 10
            )
        }

        fun renderFeatures() {
            listHost.removeAllViews()
            val selectedIds = loadQuickActionFeatureIds()
            val selectedSet = selectedIds.toSet()
            syncTabs(selectedSet.size)

            val q = query.trim().lowercase()
            val filtered = allFeatures.filter { item ->
                if (showOnlySelected && item.id !in selectedSet) return@filter false
                if (q.isEmpty()) return@filter true
                item.title.lowercase().contains(q) ||
                    item.subtitle.lowercase().contains(q) ||
                    item.keywords.lowercase().contains(q)
            }.sortedWith(
                compareByDescending<GlobalSearchItem> { it.id in selectedSet }
                    .thenBy { if (it.id in selectedSet) selectedIds.indexOf(it.id) else Int.MAX_VALUE }
            )

            if (filtered.isEmpty()) {
                val emptyMsg = if (showOnlySelected) {
                    "No editable Quick Actions selected. Switch to \"All Features\" to add tools, or tap \"Reset Default\"."
                } else {
                    "No matching features found for \"$query\"."
                }
                listHost.addView(text(emptyMsg, 13, muted).apply {
                    background = card(surfaceElevated, 14, outlined = true)
                    setPadding(px(14), px(12), px(14), px(12))
                })
                return
            }

            filtered.forEach { item ->
                val isSelected = item.id in selectedSet
                val rowView = row().apply {
                    background = interactiveBackground(
                        card(surfaceElevated, 14, outlined = true).apply {
                            if (isSelected) setStroke(px(1), accent)
                        },
                        radius = 14
                    )
                    minimumHeight = px(58)
                    setPadding(px(12), px(9), px(12), px(9))
                    isClickable = true
                    isFocusable = true
                    contentDescription = "${item.title}, ${if (isSelected) "Added to Quick Actions" else "Tap to add to Quick Actions"}"
                }

                val badge = FrameLayout(this).apply {
                    background = rounded(tint, 10)
                    addView(
                        Glyph(this@showManageQuickActionsSheet, item.icon, accent, 17),
                        FrameLayout.LayoutParams(px(19), px(19), Gravity.CENTER)
                    )
                }
                rowView.addView(badge, LinearLayout.LayoutParams(px(36), px(36)).apply { marginEnd = px(10) })

                val col = column().apply {
                    addView(text(item.title, 14, ink, bold = true).apply {
                        isSingleLine = true
                        ellipsize = android.text.TextUtils.TruncateAt.END
                    })
                    addView(text(item.subtitle, 11, muted).apply {
                        setPadding(0, px(2), 0, 0)
                        isSingleLine = true
                        ellipsize = android.text.TextUtils.TruncateAt.END
                    })
                    val compat = connection?.let { activeTv ->
                        if (item.kind == SearchResultKind.TOOL) featureForSearchId(item.id)?.let(activeTv::compatFor) else null
                    }
                    val badgeText = compat?.badge?.takeIf { it.isNotBlank() }
                    if (badgeText != null) {
                        addView(compatPill(badgeText, compat.tone), LinearLayout.LayoutParams(BridgeActivity.WRAP, BridgeActivity.WRAP).apply {
                            topMargin = px(4)
                        })
                    }
                }
                rowView.addView(col, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f).apply { marginEnd = px(8) })

                val toggleBtn = row().apply {
                    gravity = Gravity.CENTER
                    background = card(if (isSelected) dangerBg else tint, 10, outlined = true).apply {
                        setStroke(px(1), if (isSelected) rose else accent)
                    }
                    minimumHeight = px(34)
                    setPadding(px(10), px(5), px(10), px(5))
                    addView(text(if (isSelected) "Remove" else "+ Add", 11, if (isSelected) dangerInk else accent, bold = true))
                }
                rowView.addView(toggleBtn)

                rowView.setOnClickListener {
                    toggleQuickActionFeature(item.id)
                    renderFeatures()
                    onUpdated()
                }

                listHost.addView(rowView, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
                    bottomMargin = px(7)
                })
            }

            // Locked footer card reminding that About & Updates is always visible last
            val lockedRow = row().apply {
                background = card(field, 14, outlined = true)
                minimumHeight = px(54)
                setPadding(px(12), px(9), px(12), px(9))
                val badge = FrameLayout(this@showManageQuickActionsSheet).apply {
                    background = rounded(tint, 10)
                    addView(
                        Glyph(this@showManageQuickActionsSheet, Mark.INFO, accentBright, 17),
                        FrameLayout.LayoutParams(px(19), px(19), Gravity.CENTER)
                    )
                }
                addView(badge, LinearLayout.LayoutParams(px(36), px(36)).apply { marginEnd = px(10) })
                val col = column().apply {
                    addView(text("About & Updates", 14, ink, bold = true))
                    addView(text("Always visible last · Pinned system card", 11, muted).apply {
                        setPadding(0, px(2), 0, 0)
                    })
                }
                addView(col, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f).apply { marginEnd = px(8) })
                addView(text("Locked", 11, dim, bold = true).apply {
                    background = card(surfaceElevated, 9, outlined = true)
                    setPadding(px(9), px(4), px(9), px(4))
                })
            }
            listHost.addView(lockedRow, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
                topMargin = px(4)
            })
        }

        allTab.setOnClickListener {
            showOnlySelected = false
            renderFeatures()
        }
        selectedTab.setOnClickListener {
            showOnlySelected = true
            renderFeatures()
        }
        resetBtn.setOnClickListener {
            saveQuickActionFeatureIds(DEFAULT_QUICK_ACTION_FEATURE_IDS)
            renderFeatures()
            onUpdated()
            report("Restored default Quick Actions.", NoticeTone.SUCCESS)
        }

        searchBox.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                query = s?.toString().orEmpty()
                renderFeatures()
            }
            override fun afterTextChanged(s: Editable?) = Unit
        })

        attachSheetBody(frame, body)
        renderFeatures()
    }
}


