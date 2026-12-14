<div align="center">
  <img src="docs/screenshots/a4-logo.png" alt="A4 TV Bridge Logo" width="136" />

  <h1>A4 TV Bridge</h1>

  <p>
    <a href="https://github.com/RatherAsif04/A4-TV-Bridge/releases/latest">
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
    <strong>Private, local-network ADB &amp; Bluetooth command center for Android TV, Google TV, and compatible Fire TV — featuring live TV discovery, an adaptive D-Pad/Touchpad/Air Mouse remote, high-FPS H.264 screen mirroring &amp; recording studio, CleanYourTV auto-debloater, smart on-connect capability detection, real-time telemetry, app &amp; USB storage manager, routines &amp; smart-home webhooks, display/audio calibration, VPN &amp; DNS ad-blocking, and a 1080p theme studio.</strong>
  </p>

  <p>
    <a href="https://github.com/RatherAsif04/A4-TV-Bridge/releases/latest">
      <img src="https://img.shields.io/badge/GitHub-Latest%20Release-007ec6?logo=github" alt="Latest Release" />
    </a>
    <a href="https://github.com/RatherAsif04/A4-TV-Bridge/releases">
      <img src="https://img.shields.io/github/downloads/RatherAsif04/A4-TV-Bridge/total?logo=github&label=Downloads&color=007ec6" alt="GitHub Downloads" />
    </a>
    <img src="https://img.shields.io/badge/Android-8.0%2B%20(API%2026%2B)-8c8c8c" alt="Android 8.0+ (API 26+)" />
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
    <a href="#licenses--attribution">Licenses &amp; Attribution</a> &bull;
    <a href="docs/FEATURES.md">Full Feature Guide</a> &bull;
    <a href="docs/USAGE.md">Usage Guide</a> &bull;
    <a href="docs/PRIVACY_POLICY.md">Privacy Policy</a> &bull;
    <a href="SECURITY.md">Security</a>
  </p>
</div>

---

## About

**A4 TV Bridge** turns any Android phone or tablet (Android 8.0+ / API 26+) into a fast, private, zero-tracking local-network ADB and Bluetooth HID command center for your television.

- **Direct Local Control**: Commands, files, live H.264 mirror streams, captures, LAN media casts, and telemetry travel directly between your phone and TV over local Wi-Fi, Ethernet, or Bluetooth — no cloud relay, no account sign-in, and no analytics or tracking SDKs.
- **Lite &amp; Advanced Modes**: Starts in a clean, distraction-free **Lite Mode** for everyday remote control, apps, cleanup, and ad-blocking, with a one-tap switch to **Advanced Mode** unlocking 60+ power tools, diagnostics, and an interactive ADB Shell.
- **Smart On-Connect Capability Detection**: Automatically probes your TV’s Android API level, root/`su` access, hardware features, USB storage, and system commands on connect. Supported features appear cleanly as-is (automatically using `su`/root elevation when rooted), while OS- or hardware-limited tools show clear badges (such as **Root Only**, **Android 12+ Only**, **Single-User ROM**, **No USB Drive**, or **TV Settings**).
- **Built for Safety**: Every system-modifying workflow includes plain-English guidance, live ADB readback verification, boot-loop protection (`CORE_RE` + active Home launcher, HDMI/AV input, IME, and Wi-Fi setup guards), 6-second batch-uninstall undo, and one-tap recovery in **Restore**.
- **Modern Android Craftsmanship**: Bundled **Plus Jakarta Sans** &amp; **JetBrains Mono** typography, **System Default**, **Light**, **Dark**, and **AMOLED Black** themes with **Android 12+ Material You Dynamic Color**, adaptive &amp; monochrome launcher icons, Android 13+ Predictive Back, tactile connection haptics, edge-to-edge insets, and responsive phone/tablet layouts.
- **Independent Open Source**: Authored and maintained by [RatherAsif04](https://github.com/RatherAsif04) under the [MIT License](LICENSE), with community TV debloat profiles powered by [CleanYourTV](https://github.com/Gathin23/cleanyourtv) (MIT).

---

## Screenshots

<table>
  <tr>
    <td align="center" width="33%">
      <img src="docs/screenshots/01-dashboard-dark.jpg" alt="Dashboard — Dark Mode" width="250" /><br />
      <sub><strong>Dashboard (Dark Mode)</strong><br />TV storage bar, Live TV Metrics, Now Playing &amp; Volume slider, and customizable Quick Actions</sub>
    </td>
    <td align="center" width="33%">
      <img src="docs/screenshots/02-control-remote.jpg" alt="Remote Control — Adaptive Viewport" width="250" /><br />
      <sub><strong>Adaptive Remote Control</strong><br />D-Pad / Touchpad / Inline Air Mouse modes, dual voice assistant mics, capture bar, volume/media keys &amp; TV keyboard</sub>
    </td>
    <td align="center" width="33%">
      <img src="docs/screenshots/03-apps-manager-light.jpg" alt="Apps Manager — Light Mode" width="250" /><br />
      <sub><strong>Apps Manager (Light Mode)</strong><br />1-Click Install, File Manager &amp; App Tools strip, smart category pills, search &amp; swipe-down refresh</sub>
    </td>
  </tr>
  <tr>
    <td align="center" width="33%">
      <img src="docs/screenshots/04-screen-record-dark.jpg" alt="Screen Record Settings Sheet" width="250" /><br />
      <sub><strong>Screen Record Studio</strong><br />One-tap mode, Save to Phone or Keep on TV, resolution limit, time limit &amp; bitrate slider</sub>
    </td>
    <td align="center" width="33%">
      <img src="docs/screenshots/05-cleanup-tv.jpg" alt="Clean Up TV — CleanYourTV Engine" width="250" /><br />
      <sub><strong>Clean Up TV</strong><br />Auto-matched CleanYourTV community profiles, animation speedup &amp; boot-loop Safety Guards</sub>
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
        <sub><strong>Check my TV</strong><br />OTA drift detection, launcher lock check, ADB security &amp; post-reboot persistence verify</sub>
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
        <sub><strong>TV Care Hub</strong><br />Cleanup, junk sweepers, media cache optimizer &amp; specialized collapsible toolboxes</sub>
      </td>
      <td align="center" width="33%">
        <img src="docs/screenshots/12-air-mouse-touchpad.jpg" alt="Air Mouse & Virtual Touchpad" width="250" /><br />
        <sub><strong>Air Mouse &amp; Virtual Touchpad</strong><br />Gyro pointer, two-finger scroll pad, click/right-back &amp; browser tab keys</sub>
      </td>
    </tr>
  </table>
</details>

---

## All Features

> For technical details, ADB commands, and per-screen breakdowns, see **[docs/FEATURES.md](docs/FEATURES.md)**.

### 1. Discovery, Hybrid Bluetooth Fast, Pairing &amp; Multi-TV Control
- **Wi-Fi / ADB &amp; Standalone Bluetooth Connect**: Dedicated **Connect via Wi-Fi / ADB** and **Connect via Bluetooth** buttons right on Home, an ergonomic bottom-center circular **Connect** button for 1-handed reconnect, and standalone **Bluetooth Remote Only** mode (`~8–15ms` latency) when Wi-Fi ADB isn’t available.
- **Hybrid Dual Connectivity (`+Bluetooth Fast`)**: Pair your phone as a native Bluetooth HID Remote, Keyboard &amp; Mouse alongside Wi-Fi ADB — with Classic-first **Available Nearby Devices** discovery, live PIN/passkey pairing, universal **Open TV BT Settings** shortcuts, and transparent Wi-Fi ADB fallback.
- **Live Radar Pulse Scanner &amp; Stepped Connection**: Discovers TVs on your LAN via mDNS (`_adb-tls-connect._tcp`, `_adb-tls-pairing._tcp`, `_adb._tcp`) and port `5555` with a live 3-step stepper (`Scan → Connect → Approve on TV`) and an interactive **ADB Debugging Guide** for Google TV, Android TV, and Fire TV.
- **Connection Pulse &amp; Auto-Heal**: Top-bar animated sonar health pill (`Live · ms`, `Slow link`, `Reconnecting`) backed by a lightweight heartbeat, paired with **Wireless ADB Auto-Heal** to recover rotated Android 11–14+ ports or lock persistent port `5555` (auto-elevating via `su`/root when available).
- **Multi-TV Switcher, Swipe-to-Delete, Persistent Rename &amp; Wake-on-LAN**: Parallel LAN reachability probes (`Online` / `Sleeping`) across saved TVs, swipe-left deletion, custom TV names that persist across reconnects and port rotations, multi-source Android 7–15 MAC detection with a dedicated Wake MAC editor, **Wake**, and **Sleep All Online TVs**.
- **Tactile Connection Haptics &amp; Smart Capability Probing**: Distinct haptic pulses on connect/disconnect, plus a single-pass on-connect capability probe that badges hardware-, OS-, and root-dependent features accurately across the app.

### 2. Dashboard, Lite / Advanced Modes, Global Search &amp; Now Playing
- **TV Overview &amp; Storage Bar**: Live TV model, codename, OS version, IP:port, transport/Bluetooth status badge, right-anchored `df -Pk` storage gauge, **Power Menu** button, and **Rename**.
- **Live TV Metrics (`On/Off` Toggle)**: Optional live CPU, Memory, and Network traffic cards that can be paused anytime to keep ADB traffic ultra-light.
- **Live Now Playing &amp; Volume Slider**: Reads active TV media sessions (`dumpsys media_session`) to show track/title/app, **Play/Pause**, **Next**, **Mute**, and an interactive TV volume slider right on Home.
- **Universal Global Search**: Header **Search** icon spanning all tools (with smart synonyms like `dpi`, `ping`, `headphones`, `pip`, `adguard`, `gamepad`, `ntp`, plus live compatibility badges), installed TV apps (1-tap launch), saved routines/macros, and direct **"Search `<query>` on TV"**.
- **Customizable Quick Actions &amp; All Tools**: Pin favorite tools directly to the Dashboard (`+ Add / Remove`) or browse every capability in **All Tools**.

### 3. Adaptive Remote, Inline Air Mouse, Touchpad, Gamepad &amp; Widgets
- **Streamlined D-Pad, Touchpad &amp; Inline Air Mouse**: Duplicate-free viewport-fitting remote with **D-Pad**, **Touchpad** (cursor drag, tap-to-click, long-press, two-finger scroll, sensitivity tiers, and Browser Tab key), and **Inline Air Mouse** (phone gyroscope driving a real hardware TV mouse cursor via **Bluetooth HID** or **Kernel UHID** in both Lite &amp; Advanced modes), plus **Phone Hardware Volume Keys (`Vol Keys: On/Off`)**.
- **Simple Family / Guest Remote &amp; Dual TV Voice Assistant Mics**: High-contrast **Family Remote** with oversized Power, Volume, D-Pad + OK, and 4 favorite app tiles; dual corner microphone buttons on the D-Pad trigger the TV’s voice assistant (Google Assistant / Gemini / Alexa) and stream speech directly from your phone mic.
- **Virtual Gamepad &amp; Channel Zapper**: Tactile **Gamepad** sheet (`L1/R1/L2/R2`, `A/B/X/Y`, D-Pad, `Select/Start/Guide`) for Moonlight and Android TV games, plus a **TV Channels &amp; IPTV Keypad** (`0–9`, `CH+/CH−`, `Guide/EPG`, `Last Ch`, and color teletext keys).
- **Physical Remote Button Remapper**: Captures live hardware key presses (`getevent -lt`) and remaps sponsored buttons (**Netflix**, **Prime Video**, **Disney+**, **YouTube**) to SmartTube, Jellyfin, Kodi, Projectivy, or custom routines while connected, with 1-tap **Freeze Original App**.
- **TV Keyboard (IME), Snippets, 15s Auto-Wipe Vault &amp; Clipboard Sync**: Auto-hide the on-screen TV keyboard while typing (`show_ime_with_hard_keyboard`), switch TV IMEs, beam reusable snippets or masked passwords with **15-second automatic clipboard wipe**, **Paste**, **Pull TV**, and voice-to-TV typing.
- **Scan TV Screen (QR, URL &amp; Activation Code Reader)** &amp; **Android Share Sheet → Open on TV**: Decode on-screen activation URLs (`youtube.com/activate`, `plex.tv/link`, `trakt.tv/activate`) and 6–8 character login codes directly on your phone, or share any URL from phone apps straight to SmartTube/TV.
- **Quick Settings Tile &amp; 4 Resizable Home Screen Widgets**: Launch the Remote from Android Quick Settings or pin **A4 TV Full Remote (`4×4`)**, **Quick Bar (`4×2`)**, **Mini D-Pad (`3×3`)**, and **Media &amp; Tools (`4×2`)** widgets — dynamically adapting as you resize them with native vector icons routed over Bluetooth Fast first.

### 4. High-FPS H.264 Screen Mirror, Fullscreen Studio, Screenshot &amp; Recording
- **Hardware-Accelerated Live Screen Mirror**: Streams raw H.264 video directly from the TV (`screenrecord --output-format=h264`) into Android’s hardware `MediaCodec` decoder on a `TextureView` for smooth, low-latency mirroring, with automatic `Fast Raw` and snapshot fallbacks when needed.
- **Fullscreen Landscape &amp; Portrait Modes + Screen Rotation**: Switch seamlessly between portrait and landscape fullscreen with edge-to-edge video, side-rail controls or translucent cross D-Pad/action overlays, **Rotate Screen**, **Synchronize Remote Rotation**, **Dark Backdrop**, **Touch Lock**, **Picture-in-Picture**, `1×/2×/3×` Magnifier, and **Inspect Pixel** (`(X, Y)` coordinates, `#RRGGBB` hex color, and luminance %).
- **Mirroring Settings**: Customize **Swap button positions**, **Button size**, **Button background opacity**, **Start video on open**, **Keep remote screen on**, **Synchronize Clipboard**, **Synchronize Remote Rotation**, **Resolution Limit** (`Native` / `1080p` / `800p` / `720p` / `540p`), **Video Codec** (H.264), **Framerate Limit** (`5–60 fps`), and **Video Bitrate** (`1–16 Mbps`).
- **Screenshot &amp; Configurable Screen Record Studio**: Capture lossless PNG screenshots or MP4 recordings (`Save to Phone` or `Keep on TV`, resolution limit, time limit, `2–20 Mbps` bitrate slider, and one-tap mode) with an ongoing **Stop &amp; Save** notification.
- **TV Sleep Timer, Ambient Clock HUD &amp; Family Intercom**: Schedule countdown timers (`Sleep Only`, `Pause Only`, `Pause &amp; Sleep`) with `+15 min`/`Cancel` notification actions, flash an ambient clock/thermal HUD, or beam household banners (*"Dinner is ready!"*, *"Check your phone"*) to the TV screen.

### 5. Apps Manager, Real App Names &amp; Icons, Batch Uninstall &amp; 12-App 1-Click Installer
- **Apps Hub with Real APK Labels &amp; Icons**: Direct bottom-dock **Apps** screen reading real human-readable app names and original APK icons directly from the TV, with a full-width action strip (`1-Click Install`, `File Manager`, `App Tools ▾`), swipe-down refresh, `Installed` / `Built-in` / `Running` tabs, smart **Category Filter Pills**, and **Quick App Launch Pad** pins.
- **Batch Uninstall with 6-Second Undo Toast**: Long-press or tap **Select** / **Select All** on user apps to batch-uninstall while a floating 6-second countdown toast lets you cancel accidental selections before `pm uninstall --user 0` executes.
- **App Details &amp; TV App Usage Dashboard**: Plain-English safety guidance, **Turn off/on**, **Open**, **Export APK**, **Permissions**, **Force stop**, **Clear cache/data**, **Play Store** link, plus an interactive **App Usage Dashboard** (`24h / 7d / 30d` Donut, Ranked Bar, and 2D Engagement Scatter charts).
- **1-Click Verified App Installer (12 Open-Source Apps + Batch Install)**: Live **Install / Installed / Update** badges, `Select All` batch install, automatic TV ABI matching, and **SHA-256 + package ID verification** for **SmartTube**, **Jellyfin for Android TV**, **Aerial Views**, **Projectivy Launcher**, **Aura TV**, **Moonlight**, **Nova Video Player**, **VLC Player**, **Kodi**, **FLauncher**, **Tubular**, and **LocalSend**, plus local `.apk` &amp; split-APK bundle sideloading.

### 6. File Manager, Direct URL Downloader, LAN Media Casting &amp; USB Storage
- **Full TV File Manager &amp; Send Files**: Browse `/sdcard` with pull-to-refresh, create folders, rename, move, delete, upload, download back to phone, or quickly push files into `Downloads`, `Movies`, `Music`, `Pictures`, or `Documents` under `A4TVBridge/`.
- **Direct TV-Side URL &amp; APK Downloader**: Download `.apk` installers or media directly onto the TV (`curl`/`wget`) without the slower Phone → ADB double Wi-Fi hop.
- **Instant Local Media Caster &amp; LAN Server Scanner**: Stream phone videos, music, and photos to your TV via an embedded HTTP/1.1 `Range` server (smooth 4K seeking), discover local **SMB**, **NAS**, **Jellyfin**, **Plex**, and **DLNA** shares, test LAN RTT, and push `.srt/.ass/.vtt` subtitles or `.m3u/.m3u8` IPTV playlists straight to VLC, Kodi, or Nova.
- **USB Drives, Adoptable Storage &amp; Speed Benchmark**: Inspect USB flash drives/SSDs, safely mount/eject, toggle **Force Allow Apps on External**, partition drives as Adoptable/Mixed storage, move heavy TV apps (`pm move-package`), and benchmark internal/USB sequential Write &amp; Read MB/s (automatically dropping Linux page cache on rooted TVs for uncached reads).

### 7. Clean Up TV (548 Lists), ACR Privacy Audit, Check my TV, Sweepers &amp; Backup
- **Clean Up TV (CleanYourTV Engine)**: Auto-matches your TV (`manufacturer`, `brand`, `model`, `device`, `board`) against **548 community device profiles** with Safety Guards protecting Home launchers (including `setupwraith` RecoveryActivity hijack protection), HDMI/AV inputs, Settings, keyboards, Wi-Fi ownership, and Android core packages (`CORE_RE`/`CORE_OK`), plus `1.0x / 0.5x / 0x` UI animation speedup.
- **Built-In ACR &amp; Telemetry Privacy Audit**: Scans the connected TV against CleanYourTV’s curated ACR, telemetry, and voice catalog (Samba TV, Inscape, Alphonso, Skyworth AiSense, TCL TTVS, Philips/Google loggers) with one-tap safe disable and full **Restore** undo support.
- **Check my TV &amp; Restore**: Detects OTA-re-enabled bloatware drift, verifies your preferred launcher lock and `ro.adb.secure` safety, runs **Restart TV &amp; verify** across reboots, and provides 1-tap undo in **Restore**.
- **Junk Sweeper, Media Cache Optimizer, APK Extractor &amp; JSON Backup/Migrator**: Sweep orphaned `.apk` installers, temp files, and bloated thumbnails, prune Kodi/SmartTube/Jellyfin/Plex artwork caches without touching logins, batch-extract TV APKs as `.zip`, archive/clone app setups across TVs, and export/restore full TV setups (apps, permissions, launcher, DNS, scales, disabled bloatware) via portable JSON.

### 8. TV Routines, Live Macro Recorder, Schedules &amp; Smart Home Webhooks
- **TV Routines &amp; Live Macro Recorder**: Built-in presets (**Switch HDMI Input**, **Movie Night**, **Ambient Art Mode**, **Quick Pause &amp; Mute**) plus a custom multi-step routine builder and a live **Rec Macro / Stop** recorder capturing D-Pad, media, volume, HDMI, Wait/Delay, and app-launch sequences.
- **Scheduled Routines, On-Connect Auto-Launch &amp; Smart Home LAN Webhooks**: Automate routines on chosen days/times (with optional Wake-on-LAN wake-up), configure an **On-Connect Auto-Launch Target** (launch SmartTube, Jellyfin, Kodi, or an HDMI port automatically on connect), and trigger custom LAN HTTP webhooks (`GET`/`POST`/`PUT` with Bearer Token/JSON) including **Home Assistant**, **WLED**, and **Philips Hue** templates.

### 9. Display, Audio, Launchers, Themes &amp; Calibration
- **Home &amp; Launchers + Clean-Room 1080p Theme Studio**: Switch default TV launchers, install Projectivy in one tap, and push 4 on-device `1920×1080` wallpapers (`Nordic Slate`, `Obsidian Gold`, `Deep Ocean`, `Emerald Dusk`) or sync phone photos into **TV Photo Frame**.
- **Screensaver, HDMI Input, Refresh Rate &amp; Split-Screen / PiP / Force Landscape**: Switch **Aerial Views**, toggle Stay Awake &amp; HDMI-CEC, jump to **HDMI 1/2/3/eARC** (or open the TV Input Menu), switch **23.976Hz / 24Hz / 50Hz / 60Hz / 120Hz** display modes, dock videos in **Picture-in-Picture**, force portrait mobile APKs into widescreen **16:9 Landscape**, or launch **2 apps side-by-side in Split-Screen**.
- **4K HDR, Widevine L1/L3, Calibration, Captions &amp; Comfort**: Inspect HDR10/Dolby Vision/AV1/HEVC/Atmos codecs and **Widevine DRM (`L1` vs `L3`) &amp; HDCP 2.2** status, project lossless OLED uniformity/dead-pixel calibration slides (and adjust `wm overscan` on Android TV 10 and earlier), customize system Closed Captions, and toggle **Night Light / Warm Display**, Mono Audio, and Grayscale.
- **Bluetooth Audio, A2DP Codec (`LDAC/aptX/AAC/SBC`), Battery &amp; Surround Output Helper**: Connect headphones/soundbars, inspect negotiated Bluetooth audio codec/sample rate &amp; live headset/remote/gamepad battery %, tune BT offload/latency (auto-elevating on rooted TVs), switch real **Digital Surround Output** modes (`Auto`, `Always Surround / Bitstream`, `Never / PCM Stereo`) over ADB, pulse the TV volume HUD for lip-sync checks, and jump straight to native **TV Sound &amp; Lip-Sync Settings**.

### 10. Performance, Thermal/FPS, Security, Privacy, Network &amp; Diagnostics
- **Performance, RAM/ZRAM, Task Manager, FPS/Thermal &amp; Boot/Doze**: Trim background processes (`am kill-all` + `pm trim-caches`), inspect/optimize ZRAM on 1–2 GB TVs, monitor live per-app CPU/RAM in **Task Manager**, chart live **SoC Thermals &amp; FPS Jank** (with on-TV refresh/GPU bars), restrict boot auto-starts, whitelist apps from **Doze Sleep** (Tailscale, WireGuard, Plex), and inspect **HDMI-CEC Wake Reasons &amp; WakeLocks**.
- **Security, Permission Matrix, Hardware Kill-Switch, Profiles &amp; OTA Blocker**: Run a full **TV Security &amp; Privacy Audit**, revoke Mic/Camera/Location/Storage grants in the **App Permission Matrix**, mute hardware TV mic/camera sensors (Android TV 12+) &amp; ad telemetry, block **OEM/Google/Fire TV OTA firmware updates**, freeze Play Store background/auto-updates, enable PIN-locked **App Freeze / Kids Mode**, manage **Multi-User Guest/Kids Profiles**, auto-repair disabled **Accessibility Services** (Projectivy/Button Mapper), enable **Cinema DND**, and rescue crash loops with **Safe-Mode Doctor**.
- **Network, Private DNS Ad-Blocker, Benchmarks, Wi-Fi, VPN &amp; Clock/NTP**: Apply **AdGuard**, **Mullvad Adblock**, **Control D**, **NextDNS**, or custom DoT hostnames, benchmark live TV DNS speed &amp; ad-block efficacy, inspect `/system/etc/hosts`, monitor active **VPN tunnels (`tun0`/`wg0`/`tailscale0`)**, exit IP &amp; **Always-On VPN** settings, switch Wi-Fi SSIDs, open **Hotel Captive Portal** sign-in, inspect Ethernet/Wi-Fi IP/Gateway &amp; flush DNS (root), monitor per-app bandwidth, run a **4K Streaming Diagnostics Test**, and fix TLS certificate errors via **TV Clock &amp; NTP Sync**.
- **Device Info, ADB Shell, Logcat, Health Dossier &amp; Verified Updates**: Inspect 4 live telemetry tabs (`Overview`, `CPU`, `Memory`, `Network`), jump into 12 **Hidden TV System Menus**, run commands in **ADB Shell**, filter crashes in **Logcat Inspector**, export a privacy-scrubbed Markdown **TV Diagnostic Health Report**, and check for SHA-256 verified **In-App GitHub Release Updates** via **About → Check for updates**.

---

## Device Matrix

> **Legend:** ✅ Supported &nbsp;|&nbsp; ⚠️ Partial / Firmware-dependent &nbsp;|&nbsp; ❌ Not supported by OS

### Target TV &amp; Streaming Devices

| Platform / Brand | OS Versions | ADB Connection | Clean Up TV | Private DNS | Launcher Switch | Live Telemetry (CPU / RAM / BT / Audio) | Notes |
| :--- | :--- | :---: | :---: | :---: | :---: | :---: | :--- |
| **Google TV / Chromecast / Streamer** | Android TV 11–14+ | ✅ TLS &amp; 5555 | ✅ Exact profiles | ✅ | ✅ | ✅ | Supports 6-digit Wireless Debugging pairing &amp; dynamic port auto-heal |
| **Sony BRAVIA (Android TV / Google TV)** | Android TV 9–14 | ✅ TLS / 5555 | ✅ Exact profiles | ✅ | ✅ | ✅ | HDMI/AV `TvInputService` auto-protected |
| **Xiaomi Mi TV / Mi Box / Mi Stick** | Android TV 9–14 | ✅ 5555 / TLS | ✅ Exact profiles | ✅ | ✅ | ✅ | PatchWall &amp; `setupwraith` guards built in |
| **TCL / Hisense / Thomson / Vu** | Android TV 9–14 | ✅ 5555 / TLS | ✅ Exact profiles | ✅ | ✅ | ✅ | Includes 548 CleanYourTV vendor lists |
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
   - **Direct APK**: Open the **[Latest GitHub Release](https://github.com/RatherAsif04/A4-TV-Bridge/releases/latest)** to download the signed release APK. Built-in SHA-256 verified in-app updates keep you current automatically.
   - **Obtainium (Recommended for Auto-Updates)**: Tap **Get it on Obtainium** above (or import [`docs/obtainium.json`](docs/obtainium.json)) to track and auto-update signed releases straight from GitHub.
   - **Self-Hosted F-Droid Repo (`F-Droid` / `Droid-ify` / `Neo Store`)**: Open **[ratherasif04.github.io/A4-TV-Bridge](https://ratherasif04.github.io/A4-TV-Bridge/)** to scan the repo QR code or tap **Add to F-Droid / Droid-ify** in one click (repo URL: `https://ratherasif04.github.io/A4-TV-Bridge/fdroid/repo`).
2. **Enable Debugging on Your TV**:
   - Open **Settings → System → About** on your TV and click the OS build entry 7 times to unlock Developer Options (or follow the in-app **ADB Debugging Guide**).
   - Open **Settings → System → Developer options** and turn on **Wireless debugging**, **Network debugging**, or **USB/ADB debugging**.
3. **Connect Your TV (Wi-Fi / ADB or Bluetooth)**:
   - Ensure your phone and TV are on the same local Wi-Fi/LAN network (or pair directly over Bluetooth for standalone **Bluetooth Remote Only** mode).
   - Open **A4 TV Bridge**, tap **Connect via Wi-Fi / ADB** (or **Connect via Bluetooth**, or tap any **Saved TV** card for 1-tap **Connect** or **Wake**), pick your TV from the live scanner, **Pair with Code** (Android 11+ Wireless Debugging), or **Enter IP Manually** (e.g., `192.168.1.42:5555`).
   - Approve the **Allow debugging** prompt on your TV screen (check *Always allow from this computer* for seamless reconnects).
4. **Control, Inline Air Mouse, Screen Mirror &amp; Record**:
   - Tap the center **Control** button to open the adaptive **Remote Control**, switch to **Touchpad** or **Air Mouse**, launch **Screen Mirror** (with H.264 live streaming, fullscreen landscape/portrait overlays, rotation, and customizable **Mirroring Settings**), grab a **Screenshot**, or configure **Screen Record**.
5. **Clean Up, Block Ads &amp; Customize Launchers**:
   - Open **TV Care → Clean Up TV** to auto-match your TV against the 548 CleanYourTV profiles (and run the built-in ACR &amp; Telemetry Privacy Audit) with Safety Guards active, and use **Check my TV** anytime (or **Restart TV &amp; verify**) to confirm cleaned apps stayed disabled.
   - Open **TV Care → Block Ads** (or run the **Live DNS Speed Benchmark**) to enable Private DNS ad-blocking, and switch to **Advanced Mode** in Settings to explore all 5 specialized toolboxes (**Performance**, **Security &amp; Privacy**, **Network &amp; VPN**, **Display &amp; Audio**, and **Apps, Remote, Media &amp; System Utilities**).
6. **Manage Apps, Files, Media &amp; Personalization**:
   - Open **Apps** from the bottom dock to view real app names &amp; icons, filter by category, batch-uninstall with 6s undo, launch **1-Click Install** (all 12 verified open-source TV apps), browse `/sdcard` in **File Manager**, or cast phone videos via **Local Media Caster**.
   - Open **App Settings** (gear icon) to switch **Lite / Advanced Mode**, **Dual Connectivity (`+Bluetooth Fast`)**, **Home Screen Widgets**, themes, and Material You Dynamic Color, or open **About → Check for updates** anytime.

---

## Licenses &amp; Attribution

- **A4 TV Bridge**: Copyright © RatherAsif04 and A4 TV Bridge contributors — licensed under the **[MIT License](LICENSE)**. See our **[Privacy Policy](docs/PRIVACY_POLICY.md)** ([live web page](https://ratherasif04.github.io/A4-TV-Bridge/privacy.html)).
- **CleanYourTV Device Profiles**: Bundled debloat lists (`app/src/main/assets/profiles.json` and `profiles_meta.json`, 548 profiles), privacy audit catalog, and safety rules from [Gathin23/cleanyourtv](https://github.com/Gathin23/cleanyourtv) — licensed under the **MIT License**.
- **Bundled Typography**: **Plus Jakarta Sans** and **JetBrains Mono** (`app/src/main/res/font/`) — licensed under the **SIL Open Font License 1.1**.
- **Third-Party Libraries**: See **[THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md)** and **About → Open-source notices** in-app for complete license texts:
  - **Kadb** (ADB client &amp; transport) — Apache License 2.0
  - **Conscrypt** (TLS provider) — Apache License 2.0
  - **AndroidX, Kotlin, Kotlinx Coroutines, and Okio** — Apache License 2.0
  - **Bouncy Castle Java** (PKIX/PKCS#8 cryptography) — MIT-style permissive license
