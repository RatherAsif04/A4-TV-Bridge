package dev.a4tvbridge.independent

import android.graphics.Color
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView

internal enum class CompatTone {
    READY,
    INFO,
    PARTIAL,
    ROOT_ONLY,
    UNSUPPORTED
}

internal data class FeatureCompat(
    val badge: String? = null,
    val tone: CompatTone = CompatTone.READY,
    val reason: String? = null
) {
    val isReady: Boolean get() = tone == CompatTone.READY
}

internal data class TvCapabilities(
    val probed: Boolean = false,
    val sdkInt: Int = 0,
    val isAdbRoot: Boolean = false,
    val hasSu: Boolean = false,
    val hasCurlOrWget: Boolean = false,
    val hasScreenrecord: Boolean = true,
    val hasSensorPrivacy: Boolean = false,
    val hasDisplayCmd: Boolean = false,
    val maxUsers: Int = 1,
    val hasAdoptable: Boolean = false,
    val usbDiskCount: Int = 0,
    val hasFreeform: Boolean = false,
    val hasPip: Boolean = true,
    val hasBluetooth: Boolean = true,
    val hasHdmiCec: Boolean = true,
    val hasGetevent: Boolean = true,
    val hasPlayStore: Boolean = true,
    val hasZram: Boolean = true,
    val hasWifiCmd: Boolean = false,
    val selinuxEnforcing: Boolean = true
) {
    val isRooted: Boolean get() = isAdbRoot || hasSu

    fun summaryChips(): List<Pair<String, CompatTone>> = buildList {
        if (sdkInt > 0) add("API $sdkInt" to CompatTone.INFO)
        if (isRooted) {
            add((if (isAdbRoot) "ADB Root" else "Root (su)") to CompatTone.READY)
        } else {
            add("Non-Root ADB" to CompatTone.INFO)
        }
        if (hasBluetooth) add("BT" to CompatTone.READY) else add("No BT" to CompatTone.UNSUPPORTED)
        if (hasHdmiCec) add("CEC" to CompatTone.READY)
        if (usbDiskCount > 0) add("${usbDiskCount} USB" to CompatTone.READY)
        if (hasPip) add("PiP" to CompatTone.READY)
        if (hasSensorPrivacy) add("Sensor Guard" to CompatTone.READY)
    }

    companion object {
        val UNKNOWN = TvCapabilities(probed = false)
    }
}

internal const val TV_CAPABILITY_PROBE_COMMAND =
    "echo __cap_start__; " +
        "echo sdk=\$(getprop ro.build.version.sdk 2>/dev/null); " +
        "echo uid=\$(id -u 2>/dev/null); " +
        "if [ \"\$(id -u 2>/dev/null)\" = \"0\" ]; then echo su=1; " +
        "elif command -v su >/dev/null 2>&1; then " +
        "if command -v timeout >/dev/null 2>&1; then echo su=\$(timeout 1 su -c id 2>/dev/null | grep -c 'uid=0'); " +
        "else echo su=0; fi; " +
        "else echo su=0; fi; " +
        "if command -v curl >/dev/null 2>&1 || command -v wget >/dev/null 2>&1 || toybox wget --help >/dev/null 2>&1; then echo curl=1; else echo curl=0; fi; " +
        "if command -v screenrecord >/dev/null 2>&1; then echo screenrecord=1; else echo screenrecord=0; fi; " +
        "if cmd -l 2>/dev/null | grep -qx 'sensor_privacy'; then echo sensor_privacy=1; else echo sensor_privacy=0; fi; " +
        "if cmd display help 2>&1 | grep -qE 'set-user-preferred-display-mode|get-displays'; then echo display_cmd=1; else echo display_cmd=0; fi; " +
        "echo max_users=\$(pm get-max-users 2>/dev/null | tr -dc '0-9'); " +
        "echo adoptable=\$(sm has-adoptable 2>/dev/null); " +
        "echo usb_disks=\$(sm list-disks 2>/dev/null | grep -c 'disk:'); " +
        "F=\$(pm list features 2>/dev/null); " +
        "echo \"\$F\" | grep -q 'freeform_window_management' && echo freeform=1 || echo freeform=0; " +
        "echo \"\$F\" | grep -q 'picture_in_picture' && echo pip=1 || echo pip=0; " +
        "echo \"\$F\" | grep -q 'android.hardware.bluetooth' && echo bt=1 || echo bt=0; " +
        "echo \"\$F\" | grep -q 'android.hardware.hdmi.cec' && echo hdmi_cec=1 || echo hdmi_cec=0; " +
        "if command -v getevent >/dev/null 2>&1; then echo getevent=1; else echo getevent=0; fi; " +
        "if pm path com.android.vending >/dev/null 2>&1; then echo play_store=1; else echo play_store=0; fi; " +
        "if [ -e /sys/block/zram0/disksize ]; then echo zram=1; else echo zram=0; fi; " +
        "if cmd wifi help 2>&1 | grep -qE 'connect-network|list-networks'; then echo wifi_cmd=1; else echo wifi_cmd=0; fi; " +
        "echo selinux=\$(getenforce 2>/dev/null); " +
        "echo __cap_end__"

internal fun inferSdkFromAndroidVersion(version: String): Int {
    val major = version.trim().substringBefore('.').toIntOrNull() ?: return 0
    return when (major) {
        7 -> 25
        8 -> 26
        9 -> 28
        10 -> 29
        11 -> 30
        12 -> 31
        13 -> 33
        14 -> 34
        15 -> 35
        16 -> 36
        else -> 0
    }
}

internal fun parseTvCapabilities(raw: String, fallbackAndroidVersion: String = ""): TvCapabilities {
    val map = mutableMapOf<String, String>()
    var inside = !raw.contains("__cap_start__")
    for (line in raw.lineSequence()) {
        val t = line.trim()
        if (t == "__cap_start__") {
            inside = true
            continue
        }
        if (t == "__cap_end__") break
        if (!inside || !t.contains('=')) continue
        val k = t.substringBefore('=').trim()
        val v = t.substringAfter('=').trim()
        map[k] = v
    }
    if (map.isEmpty()) {
        val fallbackSdk = inferSdkFromAndroidVersion(fallbackAndroidVersion)
        return TvCapabilities(probed = fallbackSdk > 0, sdkInt = fallbackSdk)
    }

    fun flag(key: String, default: Boolean): Boolean {
        val v = map[key]?.lowercase() ?: return default
        return when {
            v == "1" || v == "true" || v == "yes" -> true
            v == "0" || v == "false" || v == "no" -> false
            else -> (v.toIntOrNull() ?: 0) > 0
        }
    }

    val sdk = map["sdk"]?.toIntOrNull()?.takeIf { it in 19..50 }
        ?: inferSdkFromAndroidVersion(fallbackAndroidVersion)
    val uid = map["uid"]?.toIntOrNull()
    val adbRoot = uid == 0
    val suAvail = !adbRoot && flag("su", false)
    val maxUsers = map["max_users"]?.toIntOrNull()?.coerceIn(1, 32) ?: 1
    val usbCount = map["usb_disks"]?.toIntOrNull()?.coerceAtLeast(0) ?: 0
    val selinux = map["selinux"]?.lowercase().orEmpty()

    return TvCapabilities(
        probed = true,
        sdkInt = sdk,
        isAdbRoot = adbRoot,
        hasSu = suAvail,
        hasCurlOrWget = flag("curl", false),
        hasScreenrecord = flag("screenrecord", true),
        hasSensorPrivacy = flag("sensor_privacy", sdk >= 31),
        hasDisplayCmd = flag("display_cmd", sdk >= 33),
        maxUsers = maxUsers,
        hasAdoptable = flag("adoptable", false),
        usbDiskCount = usbCount,
        hasFreeform = flag("freeform", false),
        hasPip = flag("pip", true),
        hasBluetooth = flag("bt", true),
        hasHdmiCec = flag("hdmi_cec", true),
        hasGetevent = flag("getevent", true),
        hasPlayStore = flag("play_store", true),
        hasZram = flag("zram", true),
        hasWifiCmd = flag("wifi_cmd", sdk >= 30),
        selinuxEnforcing = !selinux.contains("permissive") && !selinux.contains("disabled")
    )
}

internal enum class TvFeature(val label: String, val category: String) {
    // Core Control & Mirror
    REMOTE_CONTROL("Remote Control & Macro Engine", "Control & Mirror"),
    DUAL_BT_HID("Dual Connectivity (BT HID + Wi-Fi)", "Control & Mirror"),
    SCREEN_MIRROR("Screen Mirror (Live H.264)", "Control & Mirror"),
    SCREEN_RECORD("Screen Recorder (MP4)", "Control & Mirror"),
    SCREENSHOT("TV Screenshot", "Control & Mirror"),
    SIMPLE_REMOTE("Simple Family / Guest Remote", "Control & Mirror"),
    VIRTUAL_MOUSE("Touchpad & Virtual Mouse", "Control & Mirror"),
    VIRTUAL_GAMEPAD("Virtual Gamepad Controller", "Control & Mirror"),
    CHANNEL_ZAPPER("TV Channels & Tuner Keypad", "Control & Mirror"),
    KEY_REMAPPER("Physical Remote Button Remapper", "Control & Mirror"),
    IME_KEYBOARD("TV Virtual Keyboard (IME)", "Control & Mirror"),
    QUICK_SNIPPETS("Quick Snippets & Login Vault", "Control & Mirror"),
    TV_SCREEN_SCAN("Scan TV Screen (QR & Codes)", "Control & Mirror"),
    TV_HUD_INTERCOM("TV Ambient Clock HUD & Intercom", "Control & Mirror"),
    STARTUP_AUTO_LAUNCH("On-Connect Auto-Launch Target", "Control & Mirror"),
    ROUTINES("TV Routines, Macros & Schedules", "Control & Mirror"),
    SMART_HOME_WEBHOOKS("Smart Home & LAN Webhooks", "Control & Mirror"),
    SLEEP_TIMER("TV Sleep Timer", "Control & Mirror"),
    POWER_MENU("Power Menu & Wake-on-LAN", "Control & Mirror"),
    MULTI_TV("Multi-TV Switcher", "Control & Mirror"),

    // Cleanup, Storage & Backups
    CLEAN_UP("Clean Up TV (CleanYourTV)", "Cleanup & Storage"),
    CHECK_TV("Check my TV (Drift Guard)", "Cleanup & Storage"),
    FREE_SPACE("Free up space", "Cleanup & Storage"),
    JUNK_SWEEPER("Orphaned APK & Junk Sweeper", "Cleanup & Storage"),
    MEDIA_CACHE_OPT("Kodi / SmartTube / Jellyfin Cache", "Cleanup & Storage"),
    RESTORE("Restore Disabled Apps", "Cleanup & Storage"),
    BACKUP_RESTORE("Backup & Restore Setup", "Cleanup & Storage"),
    APP_MIGRATOR("App Config & Profile Migrator", "Cleanup & Storage"),
    USB_STORAGE("USB Drive & External Storage", "Cleanup & Storage"),
    ADOPTABLE_STORAGE("Adoptable Storage (USB Apps)", "Cleanup & Storage"),

    // Performance, RAM & Thermal
    PERFORMANCE_TWEAKS("Performance & Display Tweaks", "Performance & Thermal"),
    ZRAM_OPTIMIZER("RAM ZRAM & Low-Memory Optimizer", "Performance & Thermal"),
    TASK_MANAGER("Live CPU & RAM Task Manager", "Performance & Thermal"),
    THERMAL_FPS("FPS, Frame-Drop & Thermal Monitor", "Performance & Thermal"),
    BOOT_MANAGER("Auto-Start & Boot Manager", "Performance & Thermal"),
    DOZE_WHITELIST("Doze & Standby Keep-Alive", "Performance & Thermal"),
    STORAGE_BENCHMARK("Storage Speed Benchmark", "Performance & Thermal"),
    CEC_WAKE("HDMI-CEC & WakeLock Inspector", "Performance & Thermal"),

    // Security, Privacy, Updates & Profiles
    SECURITY_AUDIT("TV Security & Privacy Audit", "Security & Profiles"),
    PERMISSION_MATRIX("App Permission Matrix", "Security & Profiles"),
    PRIVACY_KILL_SWITCH("Mic, Camera & Privacy Kill-Switch", "Security & Profiles"),
    OTA_BLOCKER("System OTA Firmware Blocker", "Security & Profiles"),
    AUTO_UPDATE_GUARD("Play Store Blocker & Version Freeze", "Security & Profiles"),
    KIDS_MODE("App Freeze / Kids Mode", "Security & Profiles"),
    MULTI_USER("Multi-User & Guest Profiles", "Security & Profiles"),
    ACCESSIBILITY_MGR("Accessibility Service Manager", "Security & Profiles"),
    CRASH_DOCTOR("Crash Loop Rescue Doctor", "Security & Profiles"),
    NOTIF_DND("TV Notifications & Cinema DND", "Security & Profiles"),

    // Network, Ad-Blocking & VPN
    BLOCK_ADS("Block Ads (Private DNS)", "Network & VPN"),
    DNS_BENCHMARK("DNS Speed Benchmark & Verifier", "Network & VPN"),
    HOSTS_DOH("Hosts Inspector & Custom Private DNS", "Network & VPN"),
    VPN_MONITOR("VPN Tunnel Monitor & Kill-Switch", "Network & VPN"),
    WIFI_MANAGER("TV Wi-Fi Network Manager", "Network & VPN"),
    NET_IFACE_CONFIG("IP, Gateway & DNS Cache Flush", "Network & VPN"),
    CAPTIVE_PORTAL("Hotel Wi-Fi Captive Portal Helper", "Network & VPN"),
    NET_DIAG("Network & Streaming Test", "Network & VPN"),
    NET_TRAFFIC("Per-App Bandwidth Monitor", "Network & VPN"),
    ADB_AUTO_HEAL("Wireless ADB Auto-Heal & Port 5555", "Network & VPN"),

    // Display, Audio & Calibration
    DISPLAY_SCREENSAVER("Screensaver & Display", "Display & Audio"),
    HDMI_SWITCHER("HDMI Input Switcher", "Display & Audio"),
    DISPLAY_MODES("Resolution & Refresh Rate Switcher", "Display & Audio"),
    SCREEN_CALIBRATION("Screen Calibration & Overscan", "Display & Audio"),
    CODEC_HDR("4K HDR & Audio Codec Inspector", "Display & Audio"),
    WIDEVINE_DRM("Widevine DRM & HDCP Inspector", "Display & Audio"),
    COMFORT_ACCESSIBILITY("Night Comfort & Accessibility", "Display & Audio"),
    CAPTION_STYLE("Subtitle & Closed Caption Style", "Display & Audio"),
    BT_AUDIO("Bluetooth & Audio Switcher", "Display & Audio"),
    BT_LATENCY("Private Listening & BT Latency", "Display & Audio"),
    BT_CODEC("Bluetooth A2DP Codec Inspector", "Display & Audio"),
    AUDIO_SYNC_EQ("Audio Surround & Lip-Sync Settings", "Display & Audio"),
    BT_BATTERY("Bluetooth Device Battery Monitor", "Display & Audio"),
    PHOTO_FRAME("TV Photo Frame Album Sync", "Display & Audio"),

    // Apps, Media & System
    INSTALLED_APPS("Installed Apps & Sideload", "Apps & System"),
    VERIFIED_APPS("1-Click Verified Apps", "Apps & System"),
    FILE_MANAGER("File Manager", "Apps & System"),
    SEND_FILES("Send Files to TV", "Apps & System"),
    TV_DOWNLOADER("Direct TV URL & APK Downloader", "Apps & System"),
    APK_EXTRACTOR("TV APK Extractor & Backup", "Apps & System"),
    FORCE_LANDSCAPE("Force-Landscape Rotator", "Apps & System"),
    PIP_ENABLER("Picture-in-Picture (PiP) Enabler", "Apps & System"),
    MULTI_WINDOW("Split-Screen & Freeform Window", "Apps & System"),
    SUBTITLE_PUSHER("Subtitle & M3U Playlist Pusher", "Apps & System"),
    MEDIA_CAST("Instant Local Media Caster", "Apps & System"),
    LAN_SERVERS("LAN Media Server (SMB/NAS/Plex)", "Apps & System"),
    CLOCK_NTP("TV Clock, NTP & Timezone Fixer", "Apps & System"),
    HIDDEN_MENUS("Hidden TV System Menus", "Apps & System"),
    APP_USAGE("App Usage Dashboard", "Apps & System"),
    DIAGNOSTIC_REPORT("Diagnostic Health Report Exporter", "Apps & System"),
    LOGCAT("Logcat Inspector", "Apps & System"),
    DEVICE_INFO("Device Info & Telemetry", "Apps & System"),
    HOME_THEMES("Home & Themes", "Apps & System"),
    ADB_SHELL("ADB Shell / Terminal", "Apps & System");

    fun evaluate(cap: TvCapabilities): FeatureCompat {
        if (!cap.probed) {
            return when (this) {
                AUDIO_SYNC_EQ -> FeatureCompat(
                    badge = "TV Settings",
                    tone = CompatTone.PARTIAL,
                    reason = "Surround output mode works over ADB; hardware lip-sync (ms) and vendor DRC/EQ require TV Native Sound Settings."
                )
                KEY_REMAPPER -> FeatureCompat(
                    badge = "While Connected",
                    tone = CompatTone.INFO,
                    reason = "Live physical button remapping runs while A4 TV Bridge stays connected over Wi-Fi ADB."
                )
                STARTUP_AUTO_LAUNCH -> FeatureCompat(
                    badge = "While Connected",
                    tone = CompatTone.INFO,
                    reason = "Triggers automatically when A4 TV Bridge connects to this TV (IR power-on requires a TV-side launcher)."
                )
                TV_HUD_INTERCOM -> FeatureCompat(
                    badge = "Menu / Home Only",
                    tone = CompatTone.INFO,
                    reason = "Android TV hides notification banners during fullscreen video playback; works on Home & menus."
                )
                else -> FeatureCompat()
            }
        }

        val sdk = cap.sdkInt
        return when (this) {
            SCREEN_MIRROR, SCREEN_RECORD -> {
                if (!cap.hasScreenrecord) FeatureCompat(
                    badge = "No screenrecord",
                    tone = CompatTone.UNSUPPORTED,
                    reason = "This TV firmware does not include the Android screenrecord binary."
                ) else FeatureCompat()
            }

            DUAL_BT_HID, BT_AUDIO, BT_CODEC, BT_BATTERY -> {
                if (!cap.hasBluetooth) FeatureCompat(
                    badge = "No Bluetooth",
                    tone = CompatTone.UNSUPPORTED,
                    reason = "This TV did not report Bluetooth hardware support."
                ) else FeatureCompat()
            }

            BT_LATENCY -> when {
                !cap.hasBluetooth -> FeatureCompat(
                    badge = "No Bluetooth",
                    tone = CompatTone.UNSUPPORTED,
                    reason = "This TV did not report Bluetooth hardware support."
                )
                cap.isRooted -> FeatureCompat()
                else -> FeatureCompat(
                    badge = "Root Only",
                    tone = CompatTone.ROOT_ONLY,
                    reason = "Writing persist.bluetooth.* offload/volume properties is blocked by SELinux on non-rooted TVs. Use TV Developer Options instead."
                )
            }

            AUDIO_SYNC_EQ -> FeatureCompat(
                badge = "TV Settings",
                tone = CompatTone.PARTIAL,
                reason = "Digital surround output mode works over ADB; hardware lip-sync (ms) and vendor DRC/Dialog EQ are controlled inside TV Sound Settings."
            )

            HDMI_SWITCHER -> {
                if (!cap.hasHdmiCec) FeatureCompat(
                    badge = "Input Menu",
                    tone = CompatTone.INFO,
                    reason = "Direct HDMI-CEC feature flag not reported; if direct ports aren't exposed, use Open TV Input Menu."
                ) else FeatureCompat()
            }

            CEC_WAKE -> {
                if (!cap.hasHdmiCec) FeatureCompat(
                    badge = "No HDMI-CEC",
                    tone = CompatTone.PARTIAL,
                    reason = "WakeLock inspector works normally, but this TV did not report HDMI-CEC hardware support."
                ) else FeatureCompat()
            }

            DISPLAY_MODES -> {
                if (cap.hasDisplayCmd || sdk >= 33) FeatureCompat()
                else FeatureCompat(
                    badge = "Android 13+ / Settings",
                    tone = CompatTone.PARTIAL,
                    reason = "Direct ADB display-mode switching requires Android TV 13+ (detected API $sdk). Match Content Frame Rate and TV Display Settings shortcut remain available."
                )
            }

            SCREEN_CALIBRATION -> {
                if (sdk in 1..29) FeatureCompat()
                else FeatureCompat(
                    badge = "Overscan: ≤Android 10",
                    tone = CompatTone.PARTIAL,
                    reason = "OLED calibration slides work on all TVs, but Google removed wm overscan in Android 11+ (detected API $sdk). Use TV Display Settings for screen position."
                )
            }

            ZRAM_OPTIMIZER -> {
                if (!cap.hasZram) FeatureCompat(
                    badge = "No ZRAM",
                    tone = CompatTone.PARTIAL,
                    reason = "This TV kernel does not expose /sys/block/zram0. RAM cleanup and cache trim still work."
                ) else FeatureCompat(
                    badge = "Dev Options Limit",
                    tone = CompatTone.INFO,
                    reason = "ZRAM stats, background app kill, and cache trim work over ADB; setting a permanent process limit requires TV Developer Options."
                )
            }

            STORAGE_BENCHMARK -> {
                if (cap.isRooted) FeatureCompat()
                else FeatureCompat(
                    badge = "Cached Read",
                    tone = CompatTone.INFO,
                    reason = "Sequential Write measures true flash/USB speed; uncached Read requires Root to drop Linux page cache."
                )
            }

            PRIVACY_KILL_SWITCH -> when {
                cap.hasSensorPrivacy && sdk >= 31 -> FeatureCompat()
                sdk in 1..30 -> FeatureCompat(
                    badge = "Android 12+ Only",
                    tone = CompatTone.UNSUPPORTED,
                    reason = "Hardware Mic/Camera sensor privacy controls require Android TV 12+ (detected API $sdk). Ad-telemetry opt-out still works."
                )
                else -> FeatureCompat(
                    badge = "ROM Locked",
                    tone = CompatTone.UNSUPPORTED,
                    reason = "This TV ROM does not expose the sensor_privacy system service. Ad-telemetry opt-out still works."
                )
            }

            AUTO_UPDATE_GUARD -> when {
                !cap.hasPlayStore -> FeatureCompat(
                    badge = "No Play Store",
                    tone = CompatTone.UNSUPPORTED,
                    reason = "Google Play Store (com.android.vending) was not found on this TV."
                )
                cap.isRooted || sdk in 1..29 -> FeatureCompat()
                else -> FeatureCompat(
                    badge = "Freeze: Root / ≤10",
                    tone = CompatTone.PARTIAL,
                    reason = "Global Play Store background blocker works, but per-app version freeze (pm set-installer) requires Root or Android 10 and older."
                )
            }

            MULTI_USER -> when {
                cap.maxUsers > 1 -> FeatureCompat()
                else -> FeatureCompat(
                    badge = "Single-User ROM",
                    tone = CompatTone.UNSUPPORTED,
                    reason = "This TV firmware reports max-users=1, so secondary profiles are disabled by the manufacturer."
                )
            }

            NOTIF_DND -> {
                if (cap.isRooted) FeatureCompat()
                else FeatureCompat(
                    badge = "Clear: Root Only",
                    tone = CompatTone.PARTIAL,
                    reason = "Cinema Do Not Disturb works on all TVs; clearing other apps' notification banners requires Root."
                )
            }

            BLOCK_ADS, DNS_BENCHMARK -> {
                if (sdk in 1..27) FeatureCompat(
                    badge = "Android 9+ Only",
                    tone = CompatTone.UNSUPPORTED,
                    reason = "Private DNS (DNS-over-TLS) requires Android TV 9+ (detected API $sdk)."
                ) else FeatureCompat()
            }

            HOSTS_DOH -> when {
                sdk in 1..27 -> FeatureCompat(
                    badge = "Android 9+ Only",
                    tone = CompatTone.UNSUPPORTED,
                    reason = "Private DNS requires Android TV 9+ (detected API $sdk). Hosts file reading still works."
                )
                !cap.isRooted -> FeatureCompat(
                    badge = "Hosts Edit: Root",
                    tone = CompatTone.INFO,
                    reason = "Private DNS (NextDNS/ControlD) and read-only hosts inspection work; editing /system/etc/hosts requires Root."
                )
                else -> FeatureCompat()
            }

            VPN_MONITOR -> when {
                !cap.hasCurlOrWget && !cap.isRooted && sdk >= 28 -> FeatureCompat(
                    badge = "No curl · TV Settings",
                    tone = CompatTone.PARTIAL,
                    reason = "Tunnel detection works, but this TV lacks curl/wget for exit IP lookup and Android 9+ enforces Always-On VPN via TV Settings."
                )
                !cap.hasCurlOrWget -> FeatureCompat(
                    badge = "No curl/wget",
                    tone = CompatTone.PARTIAL,
                    reason = "VPN tunnel status works, but this TV ROM lacks curl/wget to look up the public exit IP."
                )
                !cap.isRooted && sdk >= 28 -> FeatureCompat(
                    badge = "Always-On: Settings",
                    tone = CompatTone.PARTIAL,
                    reason = "Tunnel and exit IP monitoring work; Android 9+ requires configuring Always-On VPN inside TV VPN Settings."
                )
                else -> FeatureCompat()
            }

            WIFI_MANAGER -> {
                if (cap.hasWifiCmd || sdk >= 30) FeatureCompat()
                else FeatureCompat(
                    badge = "Android 11+ / Settings",
                    tone = CompatTone.PARTIAL,
                    reason = "Direct ADB Wi-Fi network switching requires Android TV 11+ (detected API $sdk). TV Wi-Fi Settings shortcut works on all versions."
                )
            }

            NET_IFACE_CONFIG -> {
                if (cap.isRooted) FeatureCompat()
                else FeatureCompat(
                    badge = "Flush: Root Only",
                    tone = CompatTone.PARTIAL,
                    reason = "IPv4/Gateway/DNS inspection works on all TVs; flushing Android's native DNS resolver (ndc) requires Root."
                )
            }

            ADB_AUTO_HEAL -> {
                if (cap.isRooted) FeatureCompat()
                else FeatureCompat(
                    badge = "Port Lock: Root",
                    tone = CompatTone.PARTIAL,
                    reason = "Automatic port discovery works on all TVs; locking permanent port 5555 across reboots requires Root on Android TV 11+."
                )
            }

            PIP_ENABLER -> {
                if (!cap.hasPip) FeatureCompat(
                    badge = "ROM No PiP",
                    tone = CompatTone.UNSUPPORTED,
                    reason = "This TV firmware did not report android.software.picture_in_picture support."
                ) else FeatureCompat()
            }

            MULTI_WINDOW -> {
                if (cap.hasFreeform) FeatureCompat()
                else FeatureCompat(
                    badge = "ROM Dependent",
                    tone = CompatTone.PARTIAL,
                    reason = "Freeform multi-window is not advertised by this TV firmware and may still open apps fullscreen."
                )
            }

            USB_STORAGE -> {
                if (cap.usbDiskCount > 0) FeatureCompat()
                else FeatureCompat(
                    badge = "No USB Drive",
                    tone = CompatTone.INFO,
                    reason = "No external USB drive was detected when connecting. Plug in a USB drive and refresh."
                )
            }

            ADOPTABLE_STORAGE -> when {
                !cap.hasAdoptable -> FeatureCompat(
                    badge = "OEM Disabled",
                    tone = CompatTone.UNSUPPORTED,
                    reason = "This TV manufacturer disabled Adoptable USB Storage (sm has-adoptable returned false)."
                )
                cap.usbDiskCount == 0 -> FeatureCompat(
                    badge = "No USB Drive",
                    tone = CompatTone.INFO,
                    reason = "Adoptable Storage is supported by this TV, but no USB drive is currently connected."
                )
                else -> FeatureCompat()
            }

            KEY_REMAPPER -> {
                if (!cap.hasGetevent) FeatureCompat(
                    badge = "No getevent",
                    tone = CompatTone.UNSUPPORTED,
                    reason = "This TV firmware does not include the getevent binary needed to sniff physical remote keys."
                ) else FeatureCompat(
                    badge = "While Connected",
                    tone = CompatTone.INFO,
                    reason = "Physical remote button interception stays active while A4 TV Bridge remains connected over Wi-Fi ADB."
                )
            }

            STARTUP_AUTO_LAUNCH -> FeatureCompat(
                badge = "While Connected",
                tone = CompatTone.INFO,
                reason = "Automatically launches your target app or HDMI input whenever A4 TV Bridge connects to this TV."
            )

            TV_HUD_INTERCOM -> FeatureCompat(
                badge = "Menu / Home Only",
                tone = CompatTone.INFO,
                reason = "Banners show on Home and menus; Android TV hides notification pop-ups during fullscreen video playback."
            )

            CLOCK_NTP -> {
                if (cap.isRooted) FeatureCompat()
                else FeatureCompat(
                    badge = "Override: Root",
                    tone = CompatTone.PARTIAL,
                    reason = "Automatic NTP network time sync works on all TVs; forcing a manual timezone/clock override requires Root or TV Date Settings."
                )
            }

            else -> FeatureCompat()
        }
    }
}

internal fun TvConnection.compatFor(feature: TvFeature): FeatureCompat = feature.evaluate(capabilities)

internal fun featureForSearchId(id: String): TvFeature? = when (id) {
    "tool_remote" -> TvFeature.REMOTE_CONTROL
    "tool_dual_bt_hid" -> TvFeature.DUAL_BT_HID
    "tool_mirror", "tool_mirror_inspect" -> TvFeature.SCREEN_MIRROR
    "tool_record" -> TvFeature.SCREEN_RECORD
    "tool_screenshot" -> TvFeature.SCREENSHOT
    "tool_family_remote" -> TvFeature.SIMPLE_REMOTE
    "tool_virtual_mouse", "tool_air_mouse" -> TvFeature.VIRTUAL_MOUSE
    "tool_gamepad" -> TvFeature.VIRTUAL_GAMEPAD
    "tool_channels" -> TvFeature.CHANNEL_ZAPPER
    "tool_key_inspect" -> TvFeature.KEY_REMAPPER
    "tool_ime_keyboard" -> TvFeature.IME_KEYBOARD
    "tool_quick_snippets" -> TvFeature.QUICK_SNIPPETS
    "tool_tv_screen_qr" -> TvFeature.TV_SCREEN_SCAN
    "tool_hud_intercom" -> TvFeature.TV_HUD_INTERCOM
    "tool_startup_target" -> TvFeature.STARTUP_AUTO_LAUNCH
    "tool_routines", "tool_schedules" -> TvFeature.ROUTINES
    "tool_smart_webhooks" -> TvFeature.SMART_HOME_WEBHOOKS
    "tool_sleep" -> TvFeature.SLEEP_TIMER
    "tool_power" -> TvFeature.POWER_MENU
    "tool_multi_tv" -> TvFeature.MULTI_TV
    "tool_cleanup" -> TvFeature.CLEAN_UP
    "tool_check" -> TvFeature.CHECK_TV
    "tool_space" -> TvFeature.FREE_SPACE
    "tool_junk_sweeper" -> TvFeature.JUNK_SWEEPER
    "tool_media_cache_opt" -> TvFeature.MEDIA_CACHE_OPT
    "tool_backup" -> TvFeature.BACKUP_RESTORE
    "tool_app_migrator" -> TvFeature.APP_MIGRATOR
    "tool_usb_storage" -> TvFeature.USB_STORAGE
    "tool_adoptable_usb" -> TvFeature.ADOPTABLE_STORAGE
    "tool_tweaks" -> TvFeature.PERFORMANCE_TWEAKS
    "tool_zram_opt" -> TvFeature.ZRAM_OPTIMIZER
    "tool_task_manager" -> TvFeature.TASK_MANAGER
    "tool_thermal_fps" -> TvFeature.THERMAL_FPS
    "tool_boot_mgr" -> TvFeature.BOOT_MANAGER
    "tool_doze_whitelist" -> TvFeature.DOZE_WHITELIST
    "tool_storage_bench" -> TvFeature.STORAGE_BENCHMARK
    "tool_cec_wake" -> TvFeature.CEC_WAKE
    "tool_sec_audit" -> TvFeature.SECURITY_AUDIT
    "tool_perm_matrix" -> TvFeature.PERMISSION_MATRIX
    "tool_privacy_killswitch" -> TvFeature.PRIVACY_KILL_SWITCH
    "tool_ota_blocker" -> TvFeature.OTA_BLOCKER
    "tool_autoupdate_guard" -> TvFeature.AUTO_UPDATE_GUARD
    "tool_kids" -> TvFeature.KIDS_MODE
    "tool_multi_user" -> TvFeature.MULTI_USER
    "tool_a11y_mgr" -> TvFeature.ACCESSIBILITY_MGR
    "tool_crash_doctor" -> TvFeature.CRASH_DOCTOR
    "tool_notif_dnd" -> TvFeature.NOTIF_DND
    "tool_dns" -> TvFeature.BLOCK_ADS
    "tool_dns_bench" -> TvFeature.DNS_BENCHMARK
    "tool_hosts_doh" -> TvFeature.HOSTS_DOH
    "tool_vpn_monitor" -> TvFeature.VPN_MONITOR
    "tool_wifi_mgr" -> TvFeature.WIFI_MANAGER
    "tool_net_iface" -> TvFeature.NET_IFACE_CONFIG
    "tool_captive_portal" -> TvFeature.CAPTIVE_PORTAL
    "tool_net_diag" -> TvFeature.NET_DIAG
    "tool_net_traffic" -> TvFeature.NET_TRAFFIC
    "tool_adb_autoheal" -> TvFeature.ADB_AUTO_HEAL
    "tool_display" -> TvFeature.DISPLAY_SCREENSAVER
    "tool_hdmi" -> TvFeature.HDMI_SWITCHER
    "tool_display_modes" -> TvFeature.DISPLAY_MODES
    "tool_screen_cal" -> TvFeature.SCREEN_CALIBRATION
    "tool_codec_hdr" -> TvFeature.CODEC_HDR
    "tool_widevine_drm" -> TvFeature.WIDEVINE_DRM
    "tool_comfort" -> TvFeature.COMFORT_ACCESSIBILITY
    "tool_caption_style" -> TvFeature.CAPTION_STYLE
    "tool_bt_audio" -> TvFeature.BT_AUDIO
    "tool_bt_latency" -> TvFeature.BT_LATENCY
    "tool_bt_a2dp_codec" -> TvFeature.BT_CODEC
    "tool_audio_sync_eq" -> TvFeature.AUDIO_SYNC_EQ
    "tool_bt_battery" -> TvFeature.BT_BATTERY
    "tool_photo_frame" -> TvFeature.PHOTO_FRAME
    "tool_apps" -> TvFeature.INSTALLED_APPS
    "tool_install" -> TvFeature.VERIFIED_APPS
    "tool_files" -> TvFeature.FILE_MANAGER
    "tool_send" -> TvFeature.SEND_FILES
    "tool_tv_downloader" -> TvFeature.TV_DOWNLOADER
    "tool_apk_extract" -> TvFeature.APK_EXTRACTOR
    "tool_force_landscape" -> TvFeature.FORCE_LANDSCAPE
    "tool_pip" -> TvFeature.PIP_ENABLER
    "tool_multi_window" -> TvFeature.MULTI_WINDOW
    "tool_sub_playlist_push" -> TvFeature.SUBTITLE_PUSHER
    "tool_media_cast" -> TvFeature.MEDIA_CAST
    "tool_lan_servers" -> TvFeature.LAN_SERVERS
    "tool_clock_ntp" -> TvFeature.CLOCK_NTP
    "tool_hidden_menus" -> TvFeature.HIDDEN_MENUS
    "tool_usage" -> TvFeature.APP_USAGE
    "tool_diag_exporter" -> TvFeature.DIAGNOSTIC_REPORT
    "tool_logcat" -> TvFeature.LOGCAT
    "tool_info" -> TvFeature.DEVICE_INFO
    "tool_home" -> TvFeature.HOME_THEMES
    "tool_shell" -> TvFeature.ADB_SHELL
    else -> null
}

internal fun BridgeActivity.compatPill(label: String, tone: CompatTone): TextView {
    val (bgColor, strokeColor, textColor) = when (tone) {
        CompatTone.READY -> Triple(greenBg, greenStroke, successInk)
        CompatTone.INFO -> Triple(tint, accent, accent)
        CompatTone.PARTIAL -> Triple(warningBg, orange, orange)
        CompatTone.ROOT_ONLY -> Triple(warningBg, orange, orange)
        CompatTone.UNSUPPORTED -> Triple(dangerBg, rose, dangerInk)
    }
    return text(label, 10, textColor, bold = true).apply {
        typeface = monoTypeface
        background = card(bgColor, 8, outlined = false).apply { setStroke(px(1), strokeColor) }
        setPadding(px(7), px(3), px(7), px(3))
        isSingleLine = true
        maxLines = 1
        ellipsize = android.text.TextUtils.TruncateAt.END
    }
}

internal fun BridgeActivity.capabilityBanner(feature: TvFeature): View? {
    val tv = connection ?: return null
    val compat = tv.compatFor(feature)
    if (compat.isReady || compat.reason.isNullOrBlank()) return null

    val (fill, stroke, titleColor) = when (compat.tone) {
        CompatTone.ROOT_ONLY -> Triple(warningBg, orange, orange)
        CompatTone.PARTIAL -> Triple(warningBg, orange, orange)
        CompatTone.UNSUPPORTED -> Triple(dangerBg, rose, dangerInk)
        CompatTone.INFO -> Triple(if (dark) surfaceElevated else tint, accent, accent)
        CompatTone.READY -> return null
    }
    return column().apply {
        background = card(fill, 14, outlined = false).apply { setStroke(px(1), stroke) }
        setPadding(px(12), px(10), px(12), px(10))
        val header = row().apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(
                text(compat.badge ?: "TV Compatibility Note", 11, titleColor, bold = true).apply {
                    typeface = monoTypeface
                    letterSpacing = 0.04f
                },
                LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f)
            )
            if (tv.capabilities.sdkInt > 0) {
                addView(
                    text(
                        "API ${tv.capabilities.sdkInt} · ${if (tv.capabilities.isRooted) "Rooted" else "Non-Root"}",
                        10,
                        muted,
                        bold = true
                    ).apply { typeface = monoTypeface }
                )
            }
        }
        addView(header)
        addView(
            text(compat.reason, 12, ink).apply {
                setPadding(0, px(4), 0, 0)
                setLineSpacing(px(2).toFloat(), 1f)
            }
        )
    }
}

internal fun BridgeActivity.showTvCapabilityMatrixSheet() {
    val tv = connection ?: return report("Connect a TV first.", NoticeTone.ERROR)
    val cap = tv.capabilities

    showSheet("TV Capability Check", icon = Mark.CHECK) { popup, frame ->
        val body = column()

        // Summary card of detected TV environment
        val summaryCard = outlinedCard(field, radius = 16, stroke = 1)
        summaryCard.addView(text(tvTitle() ?: tv.model, 16, ink, bold = true))
        val envLine = buildString {
            append("Android TV ${tv.androidVersion.ifBlank { "?" }}")
            if (cap.sdkInt > 0) append(" (API ${cap.sdkInt})")
            append(" · ")
            append(
                when {
                    cap.isAdbRoot -> "ADB Root (uid=0)"
                    cap.hasSu -> "Rooted (su available)"
                    else -> "Non-Rooted ADB Shell"
                }
            )
        }
        summaryCard.addView(text(envLine, 12, accent, bold = true).apply {
            typeface = monoTypeface
            setPadding(0, px(3), 0, px(8))
        })

        val allEvaluated = TvFeature.entries.map { it to it.evaluate(cap) }
        val readyCount = allEvaluated.count { it.second.tone == CompatTone.READY }
        val partialCount = allEvaluated.count { it.second.tone == CompatTone.PARTIAL || it.second.tone == CompatTone.INFO }
        val rootCount = allEvaluated.count { it.second.tone == CompatTone.ROOT_ONLY }
        val unsupportedCount = allEvaluated.count { it.second.tone == CompatTone.UNSUPPORTED }

        summaryCard.addView(
            text(
                "$readyCount Ready  ·  $partialCount Partial / Scoped  ·  $rootCount Root Only  ·  $unsupportedCount Unsupported on this TV",
                12,
                muted,
                bold = true
            )
        )
        summaryCard.addView(
            text(
                "Detected automatically at connect time. Root-only actions unlock automatically if your TV provides su / ADB root.",
                11,
                muted
            ).apply {
                setPadding(0, px(4), 0, 0)
                setLineSpacing(px(2).toFloat(), 1f)
            }
        )
        body.addView(summaryCard, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
            bottomMargin = px(12)
        })

        fun renderGroup(title: String, items: List<Pair<TvFeature, FeatureCompat>>) {
            if (items.isEmpty()) return
            body.addView(sectionLabel("$title (${items.size})"),
                LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
                    topMargin = px(4)
                    bottomMargin = px(6)
                })
            items.forEach { (feature, compat) ->
                val rowCard = outlinedCard(surfaceElevated, radius = 14, stroke = 1)
                val topRow = row().apply {
                    gravity = Gravity.CENTER_VERTICAL
                    addView(text(feature.label, 13, ink, bold = true),
                        LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f).apply { marginEnd = px(8) })
                    addView(compatPill(compat.badge ?: "Ready", compat.tone))
                }
                rowCard.addView(topRow)
                if (!compat.reason.isNullOrBlank()) {
                    rowCard.addView(text(compat.reason, 11, muted).apply {
                        setPadding(0, px(4), 0, 0)
                        setLineSpacing(px(2).toFloat(), 1f)
                    })
                }
                body.addView(rowCard, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
                    bottomMargin = px(6)
                })
            }
        }

        renderGroup("Root Only on This TV", allEvaluated.filter { it.second.tone == CompatTone.ROOT_ONLY })
        renderGroup("Unsupported on This TV / Firmware", allEvaluated.filter { it.second.tone == CompatTone.UNSUPPORTED })
        renderGroup("Partial / TV Settings / Scoped", allEvaluated.filter {
            it.second.tone == CompatTone.PARTIAL || it.second.tone == CompatTone.INFO
        })
        renderGroup("Fully Supported on This TV", allEvaluated.filter { it.second.tone == CompatTone.READY })

        attachSheetBody(frame, body)

        val btnRow = column()
        val recheckBtn = button("Re-Scan Capabilities", emphasis = true) {
            tvTask({ refreshCapabilities() }) {
                popup.dismiss()
                refresh()
                showTvCapabilityMatrixSheet()
                report("Re-checked TV capabilities.", NoticeTone.SUCCESS)
            }
        }
        val closeBtn = button("Close") { popup.dismiss() }
        adaptiveGrid(btnRow, listOf(closeBtn, recheckBtn), compactCols = 1, wideCols = 2, gapDp = 8, rowGapDp = 8, compactThresholdDp = 340)
        frame.addView(btnRow, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { topMargin = px(8) })
    }
}
