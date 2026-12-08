<div align="center">
  <img src="docs/screenshots/a4-logo.png" alt="A4 TV Bridge Logo" width="136" />

  <h1>A4 TV Bridge</h1>

  <p>
    <a href="https://github.com/RatherAsif04/A4-TV-Bridge/releases/download/v1.4.7.3/A4-TV-Bridge-1.4.7.3-release.apk">
      <img src="https://img.shields.io/badge/Direct%20Download-Latest%20APK-007ec6?style=for-the-badge&logo=android&logoColor=white&labelColor=005a9e" alt="Direct Download Latest APK" />
    </a>
    <a href="https://apps.obtainium.imranr.dev/redirect?r=obtainium://app/%7B%22id%22%3A%22dev.a4tvbridge.app%22%2C%22url%22%3A%22https%3A%2F%2Fgithub.com%2FRatherAsif04%2FA4-TV-Bridge%22%2C%22author%22%3A%22RatherAsif04%22%2C%22name%22%3A%22A4%20TV%20Bridge%22%2C%22additionalSettings%22%3A%22%7B%5C%22includePrereleases%5C%22%3Afalse%2C%5C%22apkFilterRegEx%5C%22%3A%5C%22release%5C%5C%5C%5C.apk%24%5C%22%7D%22%7D">
      <img src="https://img.shields.io/badge/Get%20it%20on-Obtainium-6366f1?style=for-the-badge&logo=android&logoColor=white&labelColor=4338ca" alt="Get it on Obtainium" />
    </a>
    <a href="https://ratherasif04.github.io/A4-TV-Bridge/">
      <img src="https://img.shields.io/badge/F--Droid-Official%20Repo-1976d2?style=for-the-badge&logo=f-droid&logoColor=white&labelColor=0d47a1" alt="Add to F-Droid Repo" />
    </a>
  </p>

  <p>
    <strong>Private, local-network ADB command center for Android TV, Google TV, and compatible Fire TV — featuring live TV discovery, an adaptive D-Pad/Touchpad/Air Mouse remote, screen mirror &amp; recording studio, CleanYourTV auto-debloater, real-time telemetry, app &amp; USB storage manager, routines &amp; smart-home webhooks, display/audio calibration, VPN &amp; DNS ad-blocking, and a 1080p theme studio.</strong>
  </p>

  <p>
    <a href="https://github.com/RatherAsif04/A4-TV-Bridge/releases/latest">
      <img src="https://img.shields.io/badge/GitHub-Latest%20Release-007ec6?logo=github" alt="Latest Release" />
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
    <a href="#about">About</a> &bull;
    <a href="#screenshots">Screenshots</a> &bull;
    <a href="#all-features">All Features</a> &bull;
    <a href="#device-matrix">Device Matrix</a> &bull;
    <a href="#how-to-use">How to Use</a> &bull;
    <a href="#licenses--attribution">Licenses</a> &bull;
    <a href="docs/FEATURES.md">Full Feature Guide</a> &bull;
    <a href="docs/USAGE.md">Usage Guide</a> &bull;
    <a href="SECURITY.md">Security</a>
  </p>
</div>

---

## About

**A4 TV Bridge** turns any Android phone or tablet (Android 8.0+ / API 26+) into a fast, private, zero-tracking local-network ADB command center for your television.

- **Direct Local Control**: Commands, files, captures, LAN media streams, and live telemetry travel directly between your phone and your TV over Wi-Fi/Ethernet — no cloud relay, no account login, and no analytics or telemetry SDKs.
- **Built for Safety**: Every system-modifying workflow includes plain-English safety guidance, live ADB readback verification, boot-loop protection (`CORE_RE` + active Home launcher/HDMI/IME/Wi-Fi setup guards), 6-second batch-uninstall undo, and one-tap recovery in **Restore**.
- **Modern Android Craftsmanship**: Bundled **Plus Jakarta Sans** &amp; **JetBrains Mono** typography, **System Default**, **Light**, **Dark**, and **AMOLED Black** themes with **Android 12+ Material You Dynamic Color**, adaptive &amp; monochrome launcher icons, Android 13+ Predictive Back, tactile connection haptics, edge-to-edge insets, and responsive phone/tablet layouts.
- **Independent Open Source**: Authored and maintained by [RatherAsif04](https://github.com/RatherAsif04) under the [MIT License](LICENSE), with community TV debloat profiles powered by [CleanYourTV](https://github.com/Gathin23/cleanyourtv) (MIT).

### What’s New in Stable v1.4.7.3
- **Home Wi-Fi/ADB & Bluetooth Buttons, Thumb Connect Orb & Swipe-to-Delete**: Dedicated **Connect via Wi-Fi / ADB** and **Connect via Bluetooth** (`~10ms`) buttons with standalone **Bluetooth Remote Only** mode, an ergonomic bottom-center circular **Connect** button for 1-handed reconnect, and swipe-left deletion for saved TVs.
- **Hybrid Dual Connectivity (`+Bluetooth Fast`) & Reliable In-App BT Pairing**: Pair your phone as a native Bluetooth HID Remote, Keyboard & Mouse (`~8–15ms`) alongside Wi-Fi ADB — with Classic-first **Available Nearby Devices** discovery, live PIN/passkey pairing, universal **Open TV BT Settings** shortcuts, and transparent Wi-Fi ADB fallback.
- **Inline Air Mouse & 4 Resizable Vector-Icon Home Screen Widgets**: Inline **Air Mouse** with a real hardware TV mouse cursor in both Lite & Advanced modes, plus four resizable home widgets (**Full Remote 4×4**, **Quick Bar 4×2**, **Mini D-Pad 3×3**, **Media & Tools 4×2**) with crisp native vector icons routed over Bluetooth Fast first.
- **Upgraded Wake-on-LAN MAC Detection, Persistent TV Rename & Lite Mode Polish**: Multi-source Android 7–15 TV MAC detection with a dedicated Wake MAC editor, persistent custom TV names across reconnects/ports, clean **Lite Mode** default with **Live TV Metrics On/Off** toggle, phone-mic TV Voice Assistant, and **537** updated CleanYourTV profiles.

---

## Screenshots

<table>
  <tr>
    <td align="center" width="33%">
      <img src="docs/screenshots/01-dashboard-dark.jpg" alt="Dashboard — Dark Mode" width="250" /><br />
      <sub><strong>Dashboard (Dark Mode)</strong><br />Live TV storage, CPU/Memory/Network tiles, Now Playing &amp; Volume slider, and customizable Quick Actions</sub>
    </td>
    <td align="center" width="33%">
      <img src="docs/screenshots/02-control-remote.jpg" alt="Remote Control — Adaptive Viewport" width="250" /><br />
      <sub><strong>Adaptive Remote Control</strong><br />D-Pad / Touchpad / Air Mouse modes, dual mic buttons, capture bar, volume/media keys &amp; TV keyboard</sub>
    </td>
    <td align="center" width="33%">
      <img src="docs/screenshots/03-apps-manager-light.jpg" alt="Apps Manager — Light Mode" width="250" /><br />
      <sub><strong>Apps Manager (Light Mode)</strong><br />1-Click Install, File Manager &amp; App Tools strip, smart category pills, search &amp; swipe-down refresh</sub>
    </td>
  </tr>
  <tr>
    <td align="center" width="33%">
      <img src="docs/screenshots/04-screen-record-dark.jpg" alt="Screen Record Settings Sheet" width="250" /><br />
      <sub><strong>Screen Record Studio</strong><br />One-tap mode, phone/TV storage, resolution limit, time limit &amp; bitrate slider</sub>
    </td>
    <td align="center" width="33%">
      <img src="docs/screenshots/05-cleanup-tv.jpg" alt="Clean Up TV — 537 CleanYourTV Lists" width="250" /><br />
      <sub><strong>Clean Up TV</strong><br />Auto-matched 537 CleanYourTV lists, animation speedup &amp; Safety Guards</sub>
    </td>
    <td align="center" width="33%">
      <img src="docs/screenshots/06-device-info.jpg" alt="Device Info — Live Telemetry & Connected Devices" width="250" /><br />
      <sub><strong>Device Info (Live Telemetry)</strong><br />Live CPU/Memory/Storage rings, 1s throughput chart &amp; Bluetooth/audio connected devices</sub>
    </td>
  </tr>
</table>

<details>
  <summary><strong>More screenshots (Check my TV, Home &amp; Themes, 1-Click Install Apps, ADB Shell, TV Care Toolboxes &amp; Air Mouse)</strong></summary>
  <br />
  <table>
    <tr>
      <td align="center" width="33%">
        <img src="docs/screenshots/07-check-my-tv.jpg" alt="Check my TV — Drift & System Health Checks" width="250" /><br />
        <sub><strong>Check my TV</strong><br />OTA drift detection, launcher lock check &amp; system health audit</sub>
      </td>
      <td align="center" width="33%">
        <img src="docs/screenshots/08-home-themes.jpg" alt="Home & Themes — Launcher Switcher & 1080p Theme Studio" width="250" /><br />
        <sub><strong>Home &amp; Themes</strong><br />Default launcher switcher, 1-click Projectivy &amp; 4 clean-room 1080p wallpapers</sub>
      </td>
      <td align="center" width="33%">
        <img src="docs/screenshots/09-install-apps.jpg" alt="Install Apps — 1-Click Verified TV Apps" width="250" /><br />
        <sub><strong>1-Click Verified App Installer</strong><br />Live Install / Installed / Update badges, batch Select All &amp; local APK sideloading</sub>
      </td>
    </tr>
    <tr>
      <td align="center" width="33%">
        <img src="docs/screenshots/10-adb-shell.jpg" alt="ADB Shell / Terminal" width="250" /><br />
        <sub><strong>ADB Shell / Terminal</strong><br />Quick command preset chips, JetBrains Mono runner &amp; Logcat/Diagnostics toolbox</sub>
      </td>
      <td align="center" width="33%">
        <img src="docs/screenshots/11-tv-care-toolbox.jpg" alt="TV Care & Specialized Toolboxes" width="250" /><br />
        <sub><strong>TV Care Hub</strong><br />Cleanup, junk sweepers, media cache optimizer &amp; specialized toolboxes</sub>
      </td>
      <td align="center" width="33%">
        <img src="docs/screenshots/12-air-mouse-touchpad.jpg" alt="Air Mouse & Virtual Touchpad" width="250" /><br />
        <sub><strong>Air Mouse &amp; Virtual Touchpad</strong><br />Gyro laser pointer, two-finger scroll pad, click/right-back &amp; browser tab keys</sub>
      </td>
    </tr>
  </table>
</details>

---

## All Features

> For technical details, ADB commands, and per-screen breakdowns, see **[docs/FEATURES.md](docs/FEATURES.md)**.

### 1. Discovery, Connection Pulse, Pairing & Multi-TV Control
- **Live Radar Pulse Scanner & Stepped Connection**: Discovers TVs on your LAN via mDNS (`_adb-tls-connect._tcp`, `_adb-tls-pairing._tcp`, `_adb._tcp`) and legacy port `5555` with a live 3-step stepper (`Scan → Connect → Approve on TV`) and an interactive **ADB Debugging Guide** for Google TV, Android TV, and Fire TV.
- **Connection Pulse & Auto-Heal (Port 5555 Lock)**: Top-bar animated sonar health pill (`Connected`, `Slow link`, `Reconnecting`) backed by a lightweight heartbeat, paired with **Wireless ADB Auto-Heal** to recover rotated Android 11–14+ ports or lock persistent port `5555`.
- **Multi-TV Switcher, Room Controls & Wake-on-LAN**: Parallel LAN reachability probes (`Online` / `Sleeping`) across all saved TVs, 1-tap switching, **Wake** via auto-saved MAC addresses (Wake-on-LAN), quick **Rename**, and a **Sleep All Online TVs** room action.
- **Tactile Connection Haptics & Drop Detection**: Distinct haptic pulses on connect (including post-reboot auto-reconnect) and disconnect, respecting Android system haptic settings.

### 2. Dashboard, Global Search, Now Playing & Quick Actions
- **TV Overview & Storage Bar**: Live TV model, codename, OS version, IP:port, transport badge, right-anchored `df -Pk` storage gauge, **Power Menu** button, and **Rename**.
- **Live Now Playing & Volume Slider**: Reads active TV media sessions (`dumpsys media_session`) to show track/title/app, **Play/Pause**, **Next**, **Mute**, and an interactive TV volume slider right on the Dashboard.
- **Universal Global Search**: Header **Search** icon and Dashboard search bar spanning all 50+ tools (with smart synonyms like `dpi`, `ping`, `headphones`, `pip`, `adguard`, `gamepad`, `ntp`), installed TV apps (1-tap launch), saved routines/macros, and direct **"Search `<query>` on TV"**.
- **Customizable Quick Actions, Favourites & All Tools**: Pin your favorite tools directly to the Dashboard (`+ Add / Remove`) or browse every capability in **All Tools**.

### 3. Adaptive Remote, Air Mouse, Touchpad, Gamepad & Keyboard Tools
- **D-Pad, Touchpad & Air Mouse (Gyro + Hardware TV Cursor)**: Viewport-fitting remote supporting **D-Pad**, **Touchpad** (single-finger cursor drag, tap-to-click, long-press, two-finger scroll, sensitivity tiers, and Browser Tab key), and phone-gyroscope **Air Mouse** driving a real hardware TV mouse cursor via **Bluetooth HID** or **Kernel UHID USB Mouse** (in both Lite & Advanced modes), plus **Phone Hardware Volume Keys (`Vol Keys: On/Off`)** and **Hybrid Dual Connectivity (`~8–15ms` Bluetooth Fast + Wi-Fi ADB)**.
- **Simple Family / Guest Remote & Dual TV Assistant Mics**: Clutter-free high-contrast **Family Remote** with oversized Power, Volume, D-Pad + OK, and 4 customizable app tiles; dual corner microphone buttons on the main D-Pad trigger the TV's voice assistant (Google Assistant / Gemini / Alexa) and stream speech directly from your phone mic.
- **Virtual Gamepad & Channel Zapper**: Tactile **Gamepad** sheet (`L1/R1/L2/R2`, `A/B/X/Y`, D-Pad, `Select/Start/Guide`) for Moonlight and Android TV games, plus a **TV Channels & IPTV Keypad** (`0–9`, `CH+/CH−`, `Guide/EPG`, `Last Ch`, and color teletext keys).
- **Physical Remote Button Remapper**: Captures live hardware key presses (`getevent -lt`) and lets you remap sponsored buttons (**Netflix**, **Prime Video**, **Disney+**, **YouTube**) to SmartTube, Jellyfin, Kodi, Projectivy, or custom routines with 1-tap **Freeze Original App**.
- **TV Keyboard (IME), Snippets, 15s Auto-Wipe Vault & Clipboard Sync**: Auto-hide the giant on-screen TV keyboard while typing (`show_ime_with_hard_keyboard`), switch TV IMEs, beam reusable snippets or masked passwords with **15-second automatic clipboard wipe**, **Paste Clip**, **Pull TV**, and voice-to-TV input.
- **Scan TV Screen (QR, URL & Activation Code Reader)** & **Android Share Sheet → Open on TV**: Decode on-screen activation URLs (`youtube.com/activate`, `plex.tv/link`, `trakt.tv/activate`) and 6–8 character login codes directly on your phone without pointing your camera, or share any URL from phone apps straight to SmartTube/TV.
- **Quick Settings Tile & 4 Resizable Home Screen Widgets**: Open the Remote from Android Quick Settings or pin **A4 TV Full Remote (`4×4`)**, **Quick Bar (`4×2`)**, **Mini D-Pad (`3×3`)**, and **Media & Tools (`4×2`)** widgets — each dynamically adapting as you resize it and routing presses over Bluetooth Fast (~10ms), Wi-Fi ADB, or Wake-on-LAN.

### 4. Screen Mirror (Magnifier), Screenshot, Recording Studio & TV HUD
- **Screen Mirror with 1×/2×/3× Magnifier & Pixel Inspector**: Interactive phone-mirror view translating taps/swipes to TV input, pan/zoom magnification (`1×`, `2×`, `3×`), and an **Inspect Pixel** crosshair showing exact TV `(X, Y)` coordinates, `#RRGGBB` hex color, and luminance %.
- **Screenshot & Configurable Screen Record Studio**: Save PNG screenshots or silent MP4 recordings (`Save to Phone` or `Keep on TV`, resolution limit, time limit, `2–20 Mbps` bitrate slider, and one-tap mode) with an ongoing **Stop & Save** notification.
- **TV Sleep Timer, Ambient Clock HUD & Family Intercom**: Schedule countdown timers (`Sleep Only`, `Pause Only`, `Pause & Sleep`) with `+15 min`/`Cancel` notification actions, flash an ambient clock/thermal HUD, or beam household banners (*"Dinner is ready!"*, *"Check your phone"*) to the TV screen.

### 5. Apps Manager, Smart Categorisation, Batch Uninstall & 11-App 1-Click Installer
- **Apps Hub & Smart Categorisation**: Direct bottom-dock **Apps** landing with a full-width action strip (`1-Click Install`, `File Manager`, `App Tools ▾`), swipe-down pull-to-refresh, original APK icons, `Installed` / `Built-in` / `Running` tabs, horizontal **Category Filter Pills** (`All`, `Media & Video`, `Launchers`, `Tools & Files`, `Games`, `System & OEM`), and **Quick App Launch Pad** pins.
- **Batch Uninstall with 6-Second Undo Toast**: Long-press or tap **Select** / **Select All** on user apps to batch-uninstall while a floating 6-second countdown toast lets you revert accidental selections before `pm uninstall --user 0` runs.
- **App Details & TV App Usage Dashboard**: Plain-English safety ratings, **Turn off/on**, **Open**, **Export APK**, **Permissions**, **Force stop**, **Clear cache/data**, **Play Store** link, plus an interactive **App Usage Dashboard** (`24h / 7d / 30d` Donut, Ranked Bar, and 2D Engagement Scatter charts).
- **1-Click Verified App Installer (11 Apps + Batch Install)**: Live **Install / Installed / Update** status badges, `Select All` batch checkboxes, automatic TV ABI matching, and **SHA-256 + package ID verification** for **SmartTube**, **Jellyfin for Android TV**, **Aerial Views**, **Projectivy Launcher**, **Moonlight**, **Nova Video Player**, **VLC Player**, **Kodi**, **FLauncher**, **Tubular**, and **LocalSend**, plus local `.apk` & split-APK bundle sideloading.

### 6. File Manager, Direct URL Downloader, LAN Media Casting & USB Storage
- **Full TV File Manager & Send Files**: Browse `/sdcard` with swipe-down refresh, create folders, rename, move, delete, upload, download back to phone, or quickly push files into `Downloads`, `Movies`, `Music`, `Pictures`, or `Documents` under `A4TVBridge/`.
- **Direct TV-Side URL & APK Downloader**: Download `.apk` files or media directly onto the TV (`curl`/`wget`) without the slower Phone → ADB double Wi-Fi hop.
- **Instant Local Media Caster & LAN Server Scanner**: Stream phone videos/music/photos to your TV via an embedded HTTP/1.1 `Range` server (smooth 4K seeking), discover local **SMB**, **NAS**, **Jellyfin**, **Plex**, and **DLNA** shares, test LAN RTT, and push `.srt/.ass/.vtt` subtitles or `.m3u/.m3u8` IPTV playlists straight to VLC/Kodi/Nova.
- **USB Drives & Adoptable Storage ("Move Apps to USB")**: Inspect USB flash drives/SSDs, safely mount/eject, toggle **Force Allow Apps on External**, partition drives as Adoptable/Mixed storage, move heavy TV apps (`pm move-package`), and benchmark internal/USB sequential Read/Write MB/s.

### 7. Clean Up TV (537 Lists), Check my TV, Sweepers, Restore & Backup
- **Clean Up TV (CleanYourTV Engine)**: Auto-matches your TV (`manufacturer`, `brand`, `model`, `device`, `board`) against **537 community device profiles** with Safety Guards protecting Home launchers, HDMI/AV inputs, Settings, keyboards, `setupwraith`, and Android core packages (`CORE_RE`/`CORE_OK`), plus `1.0x / 0.5x / 0x` UI animation speedup.
- **Check my TV & Restore**: Detects OTA-re-enabled bloatware drift, verifies your preferred launcher lock and `ro.adb.secure` safety, runs **Restart TV & verify** across reboots, and provides 1-tap undo in **Restore**.
- **Junk Sweeper, Media Cache Optimizer, APK Extractor & JSON Backup/Migrator**: Sweep orphaned `.apk` installers and bloated thumbnails, prune Kodi/SmartTube/Jellyfin/Plex artwork caches without touching logins, batch-extract TV APKs as `.zip`, archive/clone app setups across TVs, and export/restore full TV setups (apps, permissions, launcher, DNS, scales, disabled bloatware) via portable JSON.

### 8. TV Routines, Live Macro Recorder, Schedules & Smart Home Webhooks
- **TV Routines & Live Macro Recorder**: Built-in presets (**Switch HDMI Input**, **Movie Night**, **Ambient Art Mode**, **Quick Pause & Mute**) plus a custom multi-step routine builder and a live **Rec Macro / Stop** recorder that captures D-Pad, media, volume, HDMI, Wait/Delay, and app-launch sequences.
- **Scheduled Routines & Smart Home LAN Webhooks**: Automate routines on chosen days/times (with optional Wake-on-LAN wake-up), and trigger custom LAN HTTP webhooks (`GET`/`POST`/`PUT` with Bearer Token/JSON) including templates for **Home Assistant**, **WLED**, and **Philips Hue**.

### 9. Display, Audio, Launchers, Themes & Calibration
- **Home & Launchers + Clean-Room 1080p Theme Studio**: Switch default TV launchers, install Projectivy in one tap, configure **Startup / Boot Auto-Launch Target** (wake straight into SmartTube, Jellyfin, Kodi, or HDMI 1–4), and push 4 on-device `1920×1080` wallpapers (`Nordic Slate`, `Obsidian Gold`, `Deep Ocean`, `Emerald Dusk`) or sync phone photos into **TV Photo Frame**.
- **Screensaver, HDMI Input, Refresh Rate & Split-Screen / PiP / Force Landscape**: Switch **Aerial Views**, toggle Stay Awake & HDMI-CEC, jump to **HDMI 1/2/3/eARC**, switch **23.976Hz / 24Hz / 50Hz / 60Hz / 120Hz** display modes, dock videos in **Picture-in-Picture**, force portrait mobile APKs into widescreen **16:9 Landscape**, or launch **2 apps side-by-side in Split-Screen**.
- **4K HDR, Widevine L1/L3, Calibration, Captions & Comfort**: Inspect HDR10/Dolby Vision/AV1/HEVC/Atmos codecs and **Widevine DRM (`L1` vs `L3`) & HDCP 2.2** status, adjust `wm overscan` margins with lossless OLED uniformity/dead-pixel test slides, customize system Closed Captions, and toggle **Night Light / Warm Display**, Mono Audio, and Grayscale.
- **Bluetooth Audio, A2DP Codec (`LDAC/aptX/AAC/SBC`), Battery & Lip-Sync EQ**: Connect headphones/soundbars, switch independent BT volume & low-latency A2DP offload, inspect live headset/remote/gamepad battery %, tune **−200 ms to +500 ms Audio Lip-Sync Delay** with a Flash & Click Sync Test, and apply **Dialog Enhancer** / **Late-Night** presets.

### 10. Performance, Thermal/FPS, Security, OTA Guards & Network Tools
- **Performance, RAM/ZRAM, Task Manager, FPS/Thermal & Boot/Doze**: Trim background processes (`am kill-all` + `pm trim-caches`), tune ZRAM/swappiness on 1–2 GB TVs, monitor live per-app CPU/RAM in **Task Manager**, chart live **SoC Thermals & FPS Jank** (with on-TV refresh/GPU bars), restrict boot auto-starts, whitelist apps from **Doze Sleep** (Tailscale, WireGuard, Plex), and inspect **HDMI-CEC Wake Reasons & WakeLocks**.
- **Security, Permission Matrix, Hardware Kill-Switch, Profiles & OTA Blocker**: Run a full **TV Security & Privacy Audit**, revoke Mic/Camera/Location/Storage permissions in the **App Permission Matrix**, mute hardware TV mic/camera sensors & ad telemetry, block **OEM/Google/Fire TV OTA firmware updates**, freeze Play Store auto-updates for sideloaded APKs, enable PIN-locked **App Freeze / Kids Mode**, switch **Multi-User Guest/Kids Profiles**, auto-repair disabled **Accessibility Services** (Projectivy/Button Mapper), silence toast pop-ups with **Cinema DND**, and rescue crash loops with **Safe-Mode Doctor**.
- **Network, Private DNS Ad-Blocker, Benchmarks, Wi-Fi, VPN & Clock/NTP**: Apply **AdGuard**, **Mullvad Adblock**, **Control D**, **NextDNS**, or custom DoT hostnames, benchmark live TV DNS speed & ad-block efficacy, inspect `/system/etc/hosts`, verify active **VPN tunnels (`tun0`/`wg0`/`tailscale0`)**, exit IP & **Kill-Switch Lockdown**, switch Wi-Fi SSIDs, open **Hotel Captive Portal** logins, inspect Ethernet/Wi-Fi IP/Gateway & flush DNS, monitor per-app bandwidth, run a **4K Streaming Diagnostics Test**, and fix TLS certificate errors via **TV Clock & NTP Sync**.
- **Device Info, ADB Shell, Logcat, Health Dossier & Automatic Updates**: Inspect 4 live telemetry tabs (`Overview`, `CPU`, `Memory`, `Network`), jump into 12 **Hidden TV System Menus**, run commands in **ADB Shell**, filter crashes in **Logcat Inspector**, export a privacy-scrubbed Markdown **TV Diagnostic Health Report**, and receive SHA-256 verified **In-App GitHub Release Updates** automatically or via **About → Check for updates**.

---

## Device Matrix

> **Legend:** ✅ Supported &nbsp;|&nbsp; ⚠️ Partial / Firmware-dependent &nbsp;|&nbsp; ❌ Not supported by OS

### Target TV & Streaming Devices

| Platform / Brand | OS Versions | ADB Connection | Clean Up TV | Private DNS | Launcher Switch | Live Telemetry (CPU / RAM / BT / Audio) | Notes |
| :--- | :--- | :---: | :---: | :---: | :---: | :---: | :--- |
| **Google TV / Chromecast / Streamer** | Android TV 11–14+ | ✅ TLS &amp; 5555 | ✅ Exact profiles | ✅ | ✅ | ✅ | Supports 6-digit Wireless Debugging pairing &amp; dynamic port auto-heal |
| **Sony BRAVIA (Android TV / Google TV)** | Android TV 9–14 | ✅ TLS / 5555 | ✅ Exact profiles | ✅ | ✅ | ✅ | HDMI/AV `TvInputService` auto-protected |
| **Xiaomi Mi TV / Mi Box / Mi Stick** | Android TV 9–14 | ✅ 5555 / TLS | ✅ Exact profiles | ✅ | ✅ | ✅ | PatchWall &amp; `setupwraith` guards built in |
| **TCL / Hisense / Thomson / Vu** | Android TV 9–14 | ✅ 5555 / TLS | ✅ Exact profiles | ✅ | ✅ | ✅ | Includes 537 CleanYourTV vendor lists |
| **NVIDIA SHIELD TV (2015–Pro)** | Android TV 9–11 | ✅ 5555 | ✅ Exact profiles | ✅ | ✅ | ✅ | Full `dumpsys`, Ethernet &amp; hardware codec metrics |
| **Onn 4K / Streaming Boxes** | Android TV 10–14 | ✅ TLS / 5555 | ✅ Exact profiles | ✅ | ✅ | ✅ | Fast setup with 1-Click Projectivy &amp; OTA guard |
| **Operator STBs (Jio / Airtel Xstream)** | Android TV 9–12 | ✅ 5555 | ⚠️ Auto-detect | ⚠️ Varies | ⚠️ OEM lock | ✅ | Some operator ROMs lock stock launcher or Private DNS |
| **Amazon Fire TV / Fire Stick** | Fire OS 6–8 | ✅ 5555 | ⚠️ Auto-detect | ⚠️ OS 7+ | ⚠️ Blocked on newer OS | ⚠️ Limited `netstats` | Amazon restricts default launcher remap on newer Fire OS builds |

### Controller App (Phone / Tablet)

| Category | Support | Notes |
| :--- | :---: | :--- |
| **Android 8.0 – 11 (API 26–30)** | ✅ | Full feature set with System, Light, Dark, AMOLED Black &amp; tactile haptics |
| **Android 12 – 16 (API 31–36+)** | ✅ | Adds Material You Dynamic Color, Android 13+ Predictive Back &amp; edge-to-edge insets |
| **Tablets &amp; Foldables** | ✅ | Adaptive max-width centered layouts (`640dp` content cap) and responsive touch targets |

> **Have a TV model to add?** Open **Device Info → Share Info** (or **TV Care → TV Diagnostic Health Report Exporter**) and submit a short report via [GitHub Issues](https://github.com/RatherAsif04/A4-TV-Bridge/issues).

---

## How to Use

> See the complete step-by-step manual with troubleshooting in **[docs/USAGE.md](docs/USAGE.md)**.

1. **Install the App**: Choose any open-source install method on your Android phone or tablet (Android 8.0+):
   - **Direct APK**: Tap **[Direct Download Latest APK](https://github.com/RatherAsif04/A4-TV-Bridge/releases/download/v1.4.7.3/A4-TV-Bridge-1.4.7.3-release.apk)** above (or browse the [Latest Release](https://github.com/RatherAsif04/A4-TV-Bridge/releases/latest) page). Built-in SHA-256 verified in-app updates keep you current automatically.
   - **Obtainium (Recommended for Auto-Updates)**: Tap **Get it on Obtainium** above (or import [`docs/obtainium.json`](docs/obtainium.json)) to track and auto-update stable signed releases straight from GitHub.
   - **Self-Hosted F-Droid Repo (`F-Droid` / `Droid-ify` / `Neo Store`)**: Open **[ratherasif04.github.io/A4-TV-Bridge](https://ratherasif04.github.io/A4-TV-Bridge/)** to scan the repo QR code or tap **Add to F-Droid / Droid-ify** in one click (repo URL: `https://ratherasif04.github.io/A4-TV-Bridge/fdroid/repo`).
2. **Enable Debugging on Your TV**:
   - Open **Settings → System → About** on your TV and click the OS build entry 7 times to unlock Developer Options (or follow the in-app **ADB Debugging Guide**).
   - Open **Settings → System → Developer options** and turn on **Wireless debugging**, **Network debugging**, or **USB/ADB debugging**.
3. **Connect Your TV**:
   - Ensure your phone and TV are on the same local Wi-Fi/LAN network.
   - Open **A4 TV Bridge**, tap **Connect your TV** (or tap a **Saved TV** card for 1-tap **Connect** or **Wake**), pick your TV from the live scanner, **Pair with Code** (Android 11+ Wireless Debugging), or **Enter IP Manually** (e.g., `192.168.1.42:5555`).
   - Approve the **Allow debugging** prompt on your TV screen (check *Always allow from this computer* for seamless reconnects).
4. **Control, Touchpad, Air Mouse, Mirror &amp; Record**:
   - Tap the center **Control** button to open the adaptive **Remote Control**, switch to **Touchpad &amp; Scroll** or **Air Mouse (Gyro)**, open **Screen Mirror** (with `1×/2×/3×` zoom &amp; pixel inspector), grab a **Screenshot**, or configure **Screen Record**.
5. **Clean Up, Block Ads &amp; Customize Launchers**:
   - Open **TV Care → Clean Up TV** to auto-match your TV against the 537 CleanYourTV lists with Safety Guards active, and use **Check my TV** anytime (or **Restart TV &amp; verify**) to verify cleaned apps stayed disabled.
   - Open **TV Care → Block Ads** (or run the **Live DNS Speed Benchmark**) to enable Private DNS ad-blocking, and explore **Home &amp; Themes**, **Routines &amp; Macros**, **Display &amp; Audio**, **VPN**, and **Storage** toolboxes.
6. **Manage Apps, Media, Backups &amp; Appearance**:
   - Open **Apps** from the bottom dock to filter categories, batch-uninstall with 6s undo, launch **1-Click Install** (all 11 verified open-source TV apps), browse `/sdcard` in **File Manager**, or stream phone videos via **Local Media Caster**.
   - Open **App Settings** (gear icon) to switch **Lite / Advanced Mode**, **Dual Connectivity (Bluetooth Fast)**, **Home Screen Widgets**, themes, and Material You Dynamic Color, or open **About → What's new / Check for updates** anytime.

---

## Licenses &amp; Attribution

- **A4 TV Bridge**: Copyright © RatherAsif04 and A4 TV Bridge contributors — licensed under the **[MIT License](LICENSE)**.
- **CleanYourTV Device Profiles**: Bundled debloat lists (`app/src/main/assets/profiles.json` and `profiles_meta.json`, 537 profiles) synced from [Gathin23/cleanyourtv](https://github.com/Gathin23/cleanyourtv) under the **MIT License**.
- **Bundled Typography**: **Plus Jakarta Sans** and **JetBrains Mono** — licensed under the **SIL Open Font License 1.1**.
- **Third-Party Libraries**: See **[THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md)** and **About → Open-source notices** in-app for full license texts (`Kadb`, `Conscrypt`, `AndroidX`, `Kotlin`, `Kotlinx Coroutines`, `Okio`, and `Bouncy Castle`).
