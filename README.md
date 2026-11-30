<div align="center">
  <img src="docs/screenshots/a4-logo.png" alt="A4 TV Bridge Logo" width="96" height="96" />

  <h1>A4 TV Bridge</h1>

  <p>
    <strong>Private, local-network ADB command center for Android TV, Google TV, and compatible Fire TV — featuring a live TV scanner, adaptive remote &amp; screen record studio, CleanYourTV auto-debloater, real-time telemetry, app &amp; file manager, Private DNS ad blocker, and 1080p theme studio.</strong>
  </p>

  <p>
    <a href="https://github.com/RatherAsif04/A4-TV-Bridge/releases/latest">
      <img src="https://img.shields.io/github/v/release/RatherAsif04/A4-TV-Bridge?logo=github&label=GitHub&color=007ec6" alt="GitHub Release" />
    </a>
    <a href="https://github.com/RatherAsif04/A4-TV-Bridge/releases">
      <img src="https://img.shields.io/github/downloads/RatherAsif04/A4-TV-Bridge/total?logo=github&label=Downloads&color=007ec6" alt="GitHub Downloads" />
    </a>
    <img src="https://img.shields.io/badge/Android-API%2026%2B-8c8c8c" alt="Android API 26+" />
    <a href="LICENSE">
      <img src="https://img.shields.io/github/license/RatherAsif04/A4-TV-Bridge?color=8c8c8c" alt="MIT License" />
    </a>
  </p>

  <p>
    <a href="#screenshots">Screenshots</a> &bull;
    <a href="#about">About</a> &bull;
    <a href="#all-features">All Features</a> &bull;
    <a href="#device-matrix">Device Matrix</a> &bull;
    <a href="#how-to-use">How to Use</a> &bull;
    <a href="#licenses--attribution">Licenses</a> &bull;
    <a href="docs/FEATURES.md">Full Feature Guide</a> &bull;
    <a href="CHANGELOG.md">Changelog</a> &bull;
    <a href="SECURITY.md">Security</a>
  </p>
</div>

---

## Screenshots

<table>
  <tr>
    <td align="center" width="33%">
      <img src="docs/screenshots/01-dashboard-dark.jpg" alt="Dashboard — Dark Mode" width="250" /><br />
      <sub><strong>Dashboard (Dark Mode)</strong><br />Live TV storage, CPU/RAM/Network tiles, Rename TV &amp; quick tools</sub>
    </td>
    <td align="center" width="33%">
      <img src="docs/screenshots/02-control-remote.jpg" alt="Remote Control — Adaptive Viewport" width="250" /><br />
      <sub><strong>Adaptive Remote Control</strong><br />Viewport-fitting D-Pad/Touchpad, capture bar, volume, media &amp; TV keyboard</sub>
    </td>
    <td align="center" width="33%">
      <img src="docs/screenshots/03-apps-manager-light.jpg" alt="Apps Manager — Light Mode" width="250" /><br />
      <sub><strong>Apps Manager (Light Mode)</strong><br />Balanced quick strip, real TV app icons, search &amp; swipe-down refresh</sub>
    </td>
  </tr>
  <tr>
    <td align="center" width="33%">
      <img src="docs/screenshots/04-screen-record-dark.jpg" alt="Screen Record Settings Sheet" width="250" /><br />
      <sub><strong>Screen Record Studio</strong><br />One-tap mode, phone/TV storage, resolution, time limit &amp; bitrate slider</sub>
    </td>
    <td align="center" width="33%">
      <img src="docs/screenshots/05-cleanup-tv.jpg" alt="Clean Up TV — 518 CleanYourTV Lists" width="250" /><br />
      <sub><strong>Clean Up TV</strong><br />Auto-matched 518 CleanYourTV lists, animation speedup &amp; Safety Guards</sub>
    </td>
    <td align="center" width="33%">
      <img src="docs/screenshots/06-device-info.jpg" alt="Device Info — Live Telemetry & Connected Devices" width="250" /><br />
      <sub><strong>Device Info (Live Telemetry)</strong><br />Live CPU/Memory/Storage gauges, 1s throughput chart &amp; Bluetooth devices</sub>
    </td>
  </tr>
</table>

<details>
  <summary><strong>More screenshots (Check my TV, Home &amp; Themes, 1-Click Install Apps &amp; ADB Shell)</strong></summary>
  <br />
  <table>
    <tr>
      <td align="center" width="50%">
        <img src="docs/screenshots/07-check-my-tv.jpg" alt="Check my TV — Drift & System Health Checks" width="250" /><br />
        <sub><strong>Check my TV</strong><br />OTA drift detection, launcher lock check &amp; system health audit</sub>
      </td>
      <td align="center" width="50%">
        <img src="docs/screenshots/08-home-themes.jpg" alt="Home & Themes — Launcher Switcher & 1080p Theme Studio" width="250" /><br />
        <sub><strong>Home &amp; Themes</strong><br />Default launcher switcher, 1-click Projectivy &amp; 4 clean-room 1080p wallpapers</sub>
      </td>
    </tr>
    <tr>
      <td align="center" width="50%">
        <img src="docs/screenshots/09-install-apps.jpg" alt="Install Apps — 1-Click Verified TV Apps" width="250" /><br />
        <sub><strong>Install Apps</strong><br />1-Click Verified GitHub releases (Install / Installed / Update) &amp; APK sideloading</sub>
      </td>
      <td align="center" width="50%">
        <img src="docs/screenshots/10-adb-shell.jpg" alt="ADB Shell / Terminal" width="250" /><br />
        <sub><strong>ADB Shell / Terminal</strong><br />Quick command preset chips, JetBrains Mono input &amp; non-interactive shell runner</sub>
      </td>
    </tr>
  </table>
</details>

---

## About

**A4 TV Bridge** turns any Android phone or tablet (Android 8.0+ / API 26+) into a fast, private, zero-tracking local-network ADB command center for your television.

- **Direct Local Control**: Commands, files, captures, and live telemetry travel directly between your phone and your TV over your local Wi-Fi/LAN — no cloud relay, no account login, and no analytics or telemetry SDKs.
- **Built for Safety**: Every system-modifying workflow includes plain-English safety guidance, live ADB readback verification, boot-loop protection (`CORE_RE` + Home/HDMI/Wi-Fi setup guards), and one-tap undo in **Restore**.
- **Modern Android Polish**: Bundled **Plus Jakarta Sans** &amp; **JetBrains Mono** typography, **System Default**, **Light**, and **Dark** themes with **Android 12+ Material You Dynamic Color**, adaptive &amp; monochrome launcher icons, Android 13+ Predictive Back, tactile connection haptics, edge-to-edge insets, and responsive phone/tablet layouts.
- **Independent Open Source**: Authored and maintained by [RatherAsif04](https://github.com/RatherAsif04) under the [MIT License](LICENSE), with community TV debloat profiles powered by [CleanYourTV](https://github.com/Gathin23/cleanyourtv) (MIT).

---

## All Features

> For technical details, ADB commands, and every screen breakdown, see **[docs/FEATURES.md](docs/FEATURES.md)**.

### 1. Radar TV Scanner, TLS Pairing, Saved TVs &amp; Tactile Haptics
- **Live Radar Pulse Scanner**: Scans your LAN via mDNS (`_adb-tls-connect._tcp`, `_adb-tls-pairing._tcp`, `_adb._tcp`) and legacy port `5555` with a live 3-step connection stepper (`Scan → Connect → Approve on TV`).
- **1-Tap Saved TVs, Wake-on-LAN &amp; Quick Rename**: Previously connected TVs appear directly on the Welcome screen with **Wake** (local-network Wake-on-LAN using auto-saved TV MAC addresses) and **Connect** buttons, plus **Power Menu** and **Rename** right on the Dashboard.
- **Android 11+ Wireless Pairing &amp; Setup Guide**: Supports TLS 6-digit pairing codes, manual IP:port entry, and an interactive **ADB Debugging Guide** covering Google TV, Android TV, and Fire TV.
- **Tactile Connection Haptics &amp; Live Drop Detection**: Delivers distinct haptic pulses when a TV connection is established (including automatic post-reboot reconnect) or lost/disconnected, respecting system haptic settings and automatically detecting live socket drops across polling, remote input, tasks, and screen recording.

### 2. Clean Up TV (Powered by CleanYourTV — 518 Device Lists)
- **Automatic TV Profile Matching**: Reads TV `manufacturer`, `brand`, `model`, `device`, and `board` properties on connect and matches against **518 community device profiles** (`profiles.json` + `profiles_meta.json`, synced from `Gathin23/cleanyourtv`) with universal consensus fallback and a searchable 518-list picker.
- **Boot-Loop &amp; Lock-Out Safety Guards**: Automatically protects active Home launchers, HDMI/AV &amp; `TvInputService` packages, `setupwraith` Wi-Fi owners, Settings, keyboards, and critical Android core packages (`CORE_RE` with `CORE_OK` allowlist).
- **1-Tap Batch Disable &amp; Live Readback**: Shows community disable percentages, runs batch `pm disable-user --user 0` with live progress, and verifies every package immediately via `pm list packages -e --user 0`.
- **Undoable UI Animation Speedup**: Switch window, transition, and animator scales between `1.0x Normal`, `0.5x Snappy`, and `0x Instant` — restorable anytime in **Restore**.

### 3. Check my TV, Free Up Space, Backup &amp; Restore
- **Automatic Drift Detection**: Detects if any previously cleaned bloatware was silently re-enabled by an OTA update and lets you re-disable drifted packages in one tap.
- **Launcher &amp; ADB Security Audit**: Verifies your preferred Home launcher stayed active, checks Private DNS status, and warns if `ro.adb.secure=0` (unauthenticated network ADB) is exposed on your TV.
- **Post-Reboot Persistence Verification**: Reboots the TV, waits for port `5555` auto-reconnect, and re-runs the full health check automatically.
- **Free Up Space, Storage Breakdown &amp; 1-Tap Restore**: Visual **TV Storage Overview** card, ranked **Largest TV Apps** (App/Data/Cache breakdown) and **Largest `/sdcard` Folders** analyzer, cache trimming (`pm trim-caches`), plus **Restore** to re-enable individual apps, **Turn all apps back on**, reinstall removed system apps, or revert animation scales.
- **JSON Setup Backup &amp; Post-Reset Restore**: Export your TV's installed user apps (versions, enabled states, runtime permissions, and Remote pins) alongside animation scales, Private DNS, active launcher, and disabled bloatware to a portable `.json` file on your phone. After a TV factory reset, import the JSON file to preview differences, re-apply settings and bloatware cleanup with Safety Guards, restore permissions on reinstalled apps, and reinstall missing apps via 1-Click Install, Google Play, or local APKs.

### 4. Adaptive Remote Control, Power Menu, Now Playing, Voice &amp; Clipboard Sync
- **Dynamic Viewport-Fitting Remote &amp; Phone Volume Keys**: Adapts spacing, button heights, and D-Pad proportions dynamically across compact (`16:9`) and tall (`19.5:9` / `20:9+`) displays, with a **Vol Keys: On/Off** toggle that maps your phone's physical Volume Up/Down buttons directly to TV volume.
- **TV Power Menu &amp; Direct HDMI Input Switcher**: Dedicated **Power Menu** (**Toggle Power**, **Sleep**, **Wake**, **Restart TV**, **Power Off**, **Wake-on-LAN**, **Recovery**, **Bootloader**) plus direct **HDMI 1 / 2 / 3 / eARC** input discovery and 1-tap port switching (also usable inside custom TV Routines).
- **Live "Now Playing" Bar &amp; Visual Volume Slider**: Shows active TV media playback (app, title, Playing/Paused state, Play/Pause &amp; Next) paired with a real-time interactive TV volume slider and Mute button directly on the Dashboard.
- **Phone ↔ TV Clipboard Sync &amp; Voice-to-TV**: One-tap **Paste Clip** (safe for long passwords, URLs &amp; special characters), **Pull TV** clipboard, and **Voice** dictation (tap to type on TV; long-press to trigger TV Search) right inside the Remote keyboard bar.
- **Android Share Sheet → "Open on TV"**: Share any YouTube link, web page, or direct stream URL from any phone app straight to your TV — with automatic **SmartTube** detection for ad-free YouTube playback.
- **TV Sleep Timer**: Schedule `15m`–`120m` (or custom) timers to pause media and/or put your TV to sleep, backed by a live in-app banner and ongoing notification with **`+15 min`** and **`Cancel`** buttons.
- **Quick Settings Tile &amp; Home Screen Widget**: Launch the Remote from Android's Quick Settings shade or tap **Power** (with automatic Wake-on-LAN fallback for sleeping TVs), **Mute**, **Vol −**, and **Vol +** straight from the **A4 TV Remote** home screen widget.
- **Interactive Screen Mirror &amp; Screen Record Studio**: Live-status mirror view with tap/swipe gestures, PNG screenshots, and configurable MP4 screen recording (`Save to Phone` or `Keep on TV`, resolution, time limit, `2–20 Mbps` bitrate) with an ongoing **Stop &amp; Save** notification.

### 5. Apps Manager, Smart Categorisation, Batch Uninstall with Undo &amp; 1-Click Verified App Installer
- **Direct Apps Hub &amp; Smart Categorisation**: Bottom dock **Apps** tab lands directly in **Apps** with a balanced full-width quick strip (`1-Click Install`, `File Manager`, `Send Files`), **swipe-down pull-to-refresh**, original TV app icons extracted directly from installed APKs, segmented `Installed` / `Built-in` / `Running` filters, horizontal **Category Filter Pills** (`All`, `Media &amp; Video`, `Launchers`, `Tools &amp; Files`, `Games`, `System &amp; OEM`) with color-coded category badges on each row, preserved search/tab state, and smooth 60-item pagination.
- **Batch Uninstall with 6-Second Undo Toast**: Enter **Select** mode (or long-press any user-installed app row) to choose multiple apps (or tap **Select All**) and tap **Uninstall Selected (`N`)** — queued apps hide immediately while a floating **Undo Toast Notification** above the bottom dock provides a 6-second countdown timer and **Undo (`6s`)** button to revert accidental removals before `pm uninstall --user 0` runs.
- **A4 App Detail &amp; Safety Sheet**: Tap any app for plain-English guidance (`EASY TO UNDO` / `THINK FIRST` / `USER INSTALLED APP`), one-tap **Turn off / Turn on**, **Uninstall**, and collapsible **More app options** (`Open on TV`, `Add/Remove Shortcut`, `Permissions`, `Export APK`, `Force stop`, `Clear data`, `Open app info settings`, `Play Store`).
- **1-Click Verified App Install &amp; Batch Multi-Install**: Fetches official GitHub releases for **SmartTube**, **Jellyfin for Android TV**, **Aerial Views**, **Projectivy Launcher**, **Moonlight**, **Nova Video Player**, and **LocalSend** with live **Install / Installed / Update** badges, multi-select checkboxes (`Select All / Deselect All` &amp; `Install Selected`), TV ABI matching, and **SHA-256 + package ID verification** before install, plus direct `.apk` and split-APK bundle sideloading.

### 6. File Manager &amp; Send Files to TV
- **Full TV Storage Browser**: Navigate `/sdcard` with **swipe-down pull-to-refresh**, quick destination pills, create folder, rename, move, delete, upload from phone, or download files back to your phone (compatible with Android 8–16 Toybox).
- **Direct Send Files to TV**: Push APKs and media directly into `Downloads`, `Movies`, `Music`, `Pictures`, or `Documents` under an organized `A4TVBridge/` subfolder without extra popups.

### 7. Live Device Info, Connected Devices &amp; Network Telemetry
- **4 Diagnostic Tabs**: `Overview` (live CPU/Memory/Storage gauges, **Connected Devices** card with category icons for paired/connected Bluetooth remotes, phones, audio, gamepads, TVs &amp; streaming sticks plus active **Audio Output**, uptime &amp; Private DNS), `CPU` (utilization, per-core metrics &amp; **CPU by Process Group**), `Memory` (RAM, reclaimable, swap, top process PSS/RSS with user-app force-stop &amp; refresh), and `Network` (1-second live Down/Up area chart, Wi-Fi band/RSSI/link speed, and per-app UID traffic attribution).
- **Share Device Info**: Export a clean text summary of your TV's hardware, connected devices, audio route, and network profile in one tap.

### 8. Home Launchers, Screensaver &amp; Display Control, TV Routines &amp; Block Ads
- **Screensaver &amp; Display Control (Aerial Views Helper)**: Inspect active display resolution, DPI, and refresh rate; switch your TV's active screensaver in one tap (highlighting **Aerial Views** with an instant **Test now** button); adjust screensaver timeout presets (`5m`–`Never`); and toggle **Stay Awake** and **HDMI-CEC**.
- **One-Tap TV Routines &amp; Macros**: Trigger built-in or custom multi-step macros right from the Dashboard (**Switch HDMI Input**, **Movie Night**, **Ambient Art Mode**, **Quick Pause &amp; Mute**, or your own custom step sequences combining app launches, keys, URLs, delays, and screensaver/sleep).
- **Launcher Switcher &amp; 1-Click Projectivy**: Lists real TV launchers (filtering out `FallbackHome`, `setupwraith`, and `factorytest`), switches your default Home launcher, remembers it for **Check my TV**, and offers 1-tap **Install / Update** for Projectivy Launcher.
- **Clean-Room 1080p Theme Studio**: Generates 4 crisp `1920×1080` PNG wallpapers on-device (`Nordic Slate`, `Obsidian Gold`, `Deep Ocean`, `Emerald Dusk`) and pushes them directly to your TV — zero cloud downloads.
- **Block Ads (Private DNS)**: Styled A4 bottom sheet with live TV DNS detection, 1-tap **AdGuard DNS**, **Mullvad Adblock**, **Control D**, **NextDNS**, or custom DoT hostname setup, and 1-tap restore of previous DNS settings.

### 9. ADB Shell, Filtered Logcat Inspector, Appearance &amp; Automatic In-App Updates
- **ADB Shell &amp; Filtered Logcat Inspector**: Run TV commands with `13sp` **JetBrains Mono** output, quick command preset chips, and command history — plus a dedicated **Logcat Inspector** with severity filters (`All`, `Info+`, `Warn+`, `Errors`), package/tag search, crash shortcuts (`AndroidRuntime` / `FATAL`), TV buffer clear, and one-tap share export.
- **Appearance &amp; Accessibility**: Switch instantly between **System Default**, **Light**, and **Dark**, toggle **Android 12+ Material You Dynamic Color**, and enjoy semantic auto-dismissing status banners, 48dp touch targets, and D-pad focus rings.
- **Automatic In-App Updates**: Checks `RatherAsif04/A4-TV-Bridge` GitHub Releases automatically when the app opens (with lightweight `ETag` conditional caching) and on demand via **About → Check for updates**, verifies APK SHA-256 and package ID (`dev.a4tvbridge.app`), shows live download progress, and launches Android's installer in one tap.

---

## Device Matrix

> **Legend:** ✅ Supported &nbsp;|&nbsp; ⚠️ Partial / Firmware-dependent &nbsp;|&nbsp; ❌ Not supported by OS

### Target TV &amp; Streaming Devices

| Platform / Brand | OS Versions | ADB Connection | Clean Up TV | Private DNS | Launcher Switch | Live Telemetry (CPU / RAM / BT / Audio) | Notes |
| :--- | :--- | :---: | :---: | :---: | :---: | :---: | :--- |
| **Google TV / Chromecast / Streamer** | Android TV 11–14+ | ✅ TLS &amp; 5555 | ✅ Exact profiles | ✅ | ✅ | ✅ | Supports 6-digit Wireless Debugging pairing |
| **Sony BRAVIA (Android TV / Google TV)** | Android TV 9–14 | ✅ TLS / 5555 | ✅ Exact profiles | ✅ | ✅ | ✅ | HDMI/AV `TvInputService` auto-protected |
| **Xiaomi Mi TV / Mi Box / Mi Stick** | Android TV 9–14 | ✅ 5555 / TLS | ✅ Exact profiles | ✅ | ✅ | ✅ | PatchWall &amp; `setupwraith` guards built in |
| **TCL / Hisense / Thomson / Vu** | Android TV 9–14 | ✅ 5555 / TLS | ✅ Exact profiles | ✅ | ✅ | ✅ | Includes 518 CleanYourTV vendor lists |
| **NVIDIA SHIELD TV (2015–Pro)** | Android TV 9–11 | ✅ 5555 | ✅ Exact profiles | ✅ | ✅ | ✅ | Full `dumpsys` &amp; Ethernet/Wi-Fi metrics |
| **Onn 4K / Streaming Boxes** | Android TV 10–14 | ✅ TLS / 5555 | ✅ Exact profiles | ✅ | ✅ | ✅ | Fast setup with 1-Click Projectivy install |
| **Operator STBs (Jio / Airtel Xstream)** | Android TV 9–12 | ✅ 5555 | ⚠️ Auto-detect | ⚠️ Varies | ⚠️ OEM lock | ✅ | Some operator ROMs lock stock launcher or Private DNS |
| **Amazon Fire TV / Fire Stick** | Fire OS 6–8 | ✅ 5555 | ⚠️ Auto-detect | ⚠️ OS 7+ | ⚠️ Blocked on newer OS | ⚠️ Limited `netstats` | Amazon blocks default launcher remap on recent Fire OS updates |

### Controller App (Phone / Tablet)

| Category | Support | Notes |
| :--- | :---: | :--- |
| **Android 8.0 – 11 (API 26–30)** | ✅ | Full feature set with System, Light, and Dark themes plus tactile connection haptics |
| **Android 12 – 16 (API 31–36+)** | ✅ | Adds Material You Dynamic Color, Android 13+ Predictive Back, and edge-to-edge insets |
| **Tablets &amp; Foldables** | ✅ | Adaptive max-width centered layouts (`640dp` content cap) and responsive touch targets |

> **Have a TV model to add?** Open **Device Info → Share Info** in the app and submit a short report via [GitHub Issues](https://github.com/RatherAsif04/A4-TV-Bridge/issues) with your TV model, Android version, and what worked.

---

## How to Use

> See the complete step-by-step manual with troubleshooting in **[docs/USAGE.md](docs/USAGE.md)**.

1. **Install the App**: Download the signed release APK from the [Latest Release](https://github.com/RatherAsif04/A4-TV-Bridge/releases/latest) page on your Android phone or tablet (Android 8.0+) and install it.
2. **Enable Debugging on Your TV**:
   - Open **Settings → System → About** on your TV and click the OS version/info entry 7 times to unlock Developer Options (or follow the in-app **ADB Debugging Guide** for Google TV, Android TV, and Fire TV).
   - Open **Settings → System → Developer options** and turn on **Wireless debugging**, **Network debugging**, or **USB/ADB debugging**.
3. **Connect Your TV**:
   - Ensure your phone and TV are on the same local Wi-Fi/LAN network.
   - Open **A4 TV Bridge**, tap **Connect your TV** (or tap a **Saved TV** card for 1-tap reconnect), pick your discovered TV from the live scanner, **Pair with Code** (Android 11+ Wireless Debugging), or **Enter IP Manually** (e.g., `192.168.1.42:5555`).
   - Approve the **Allow debugging** prompt on your TV screen (check *Always allow* for seamless reconnects). You'll feel a crisp tactile confirmation pulse when connected.
4. **Control, Mirror &amp; Record**:
   - Tap the center **Control** button to open the adaptive **Remote Control**, launch **Screen Mirror**, grab a **Screenshot**, or configure **Screen Record** (choose Save to Phone or Keep on TV, resolution, duration, and bitrate, then stop &amp; save anytime from the ongoing notification).
5. **Clean Up, Block Ads &amp; Verify**:
   - Open **TV Care → Clean Up TV** — your TV model is auto-matched against the 518 CleanYourTV lists with Safety Guards active. Review pre-selected apps and tap **Turn off selected apps &amp; verify**.
   - Tap **Block Ads (Private DNS)** to apply AdGuard, Mullvad, Control D, NextDNS, or a custom DoT hostname in one tap.
   - Open **TV Care → Check my TV** anytime (or run **Restart TV &amp; verify**) to confirm cleaned apps stayed disabled and your preferred launcher remained active.
6. **Manage Apps, Files &amp; Appearance**:
   - Open **Apps** from the bottom dock to inspect or disable apps (swipe down to refresh), launch **1-Click Install** (SmartTube, Jellyfin, Aerial Views, Projectivy), browse `/sdcard` in **File Manager**, or push files via **Send Files**.
   - Open **Appearance** (gear icon) to switch between **System Default**, **Light**, **Dark**, and **Material You Dynamic Color**, or open **About → Check for updates** anytime.

---

## Licenses &amp; Attribution

- **A4 TV Bridge**: Copyright © RatherAsif04 and A4 TV Bridge contributors — licensed under the **[MIT License](LICENSE)**.
- **CleanYourTV Device Profiles**: Bundled debloat lists (`app/src/main/assets/profiles.json` and `profiles_meta.json`, 518 profiles) synced from [Gathin23/cleanyourtv](https://github.com/Gathin23/cleanyourtv) under the **MIT License**.
- **Bundled Typography**: **Plus Jakarta Sans** and **JetBrains Mono** — licensed under the **SIL Open Font License 1.1**.
- **Third-Party Libraries**: See **[THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md)** and **About → Open-source notices** in-app for full license texts (`Kadb`, `Conscrypt`, `AndroidX`, `Kotlin`, `Kotlinx Coroutines`, `Okio`, and `Bouncy Castle`).
