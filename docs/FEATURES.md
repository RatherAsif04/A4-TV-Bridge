# A4 TV Bridge — Complete Feature Reference

This document describes every screen, safety mechanism, and technical capability included in **A4 TV Bridge**.

---

## 1. TV Connection, Discovery & Connection Pulse

- **Automatic LAN Discovery & Stepped Connection**: Uses Android `NsdManager` to discover `_adb-tls-connect._tcp`, `_adb-tls-pairing._tcp`, and `_adb._tcp` devices on the local network with a live `Scan → Connect → Approve on TV` stepper and interactive **ADB Debugging Guide**.
- **Wireless Debugging TLS Pairing**: Supports Android 11+ pairing with separate pairing IP:port + 6-digit code and main connection IP:port, using Conscrypt TLS and persistent RSA keypairs stored strictly inside app-private storage.
- **Connection Pulse & Wireless ADB Auto-Heal**: Animated top-bar sonar link-health pill (`Connected`, `Slow link`, `Reconnecting`) backed by a 5-second TCP heartbeat, plus automatic mDNS port recovery when Android 11–14+ Wireless Debugging ports rotate and a 1-tap **Lock Persistent Port 5555** option.
- **Multi-TV Switcher, Wake-on-LAN & Room Controls**: Remembers saved TVs with auto-saved MAC addresses for **Wake-on-LAN**, runs parallel reachability probes (`Online` / `Sleeping`) across all saved TVs, supports 1-tap switching, quick **Rename**, and **Sleep All Online TVs**, and preserves ADB sessions across rotation and theme changes (`android:configChanges`).

---

## 2. Dashboard, Global Search, Now Playing & Quick Actions

- **Connected TV Overview & Storage Bar**: Displays friendly TV name, model/codename, Android TV OS version, IP:port, transport badge, right-anchored `df -Pk` storage gauge, **Power Menu** button, and **Rename**.
- **Live Telemetry Tiles (On/Off Toggle) & Now Playing Bar**: Live CPU %, RAM usage, and Wi-Fi/Ethernet throughput tiles with an **On / Off** toggle (in both Lite and Advanced modes) to cut background polling latency, paired with a **Now Playing & Volume** card reading `dumpsys media_session` for track info, **Play/Pause**, **Next**, **Mute**, and an interactive TV volume slider.
- **Universal Global Search**: Instant multi-token ranked search across all 50+ tools (with smart synonyms like `dpi`, `ping`, `headphones`, `pip`, `adguard`, `gamepad`, `ntp`), installed TV apps (1-tap launch), saved routines/macros, and direct **"Search `<query>` on TV"**.
- **Customizable Quick Actions & All Tools**: Pin favorite tools to the Dashboard via **`+ Add / Remove`** and access every feature from **All Tools** or **TV Care**.

---

## 3. Clean Up TV (CleanYourTV Engine)

Powered by an independent clean-room Kotlin engine (`CleanupEngine.kt`) bundled with **548 community device profiles** (`profiles.json` + `profiles_meta.json`) and ACR/telemetry privacy audit rules synced from `Gathin23/cleanyourtv`.

### Auto-Matching Pipeline & Safety Guards
1. Exact or normalized slug match against `brand + model + device` and `tv.json` metadata (`title`, `brand`, `codename`), scored fallback across vendor tokens, universal consensus fallback, and a searchable 548-list picker.
2. Live probe locks out critical packages before cleanup: `CORE_RE` / `CORE_OK` boot-critical components (`android`, `com.android.systemui`, `com.android.settings`, `com.android.providers.*`, `com.google.android.gms`), active Home launchers (filtering out `FallbackHome`, `setupwraith`, `factorytest`), `TvInputService` HDMI/AV switchers, `setupwraith` Wi-Fi owners, and active keyboards/IMEs.
3. Batch `pm disable-user --user 0` with live `pm list packages -e --user 0` verification and undoable `1.0x / 0.5x / 0x` UI animation speedup.

---

## 4. Check my TV, Sweepers, Restore & Backup / Migrator

- **Check my TV**: Audits live enabled packages against recorded cleaned apps for OTA drift, offers 1-tap re-disable, verifies your preferred Home launcher lock (`preferred-home-<serial>`), checks `ro.adb.secure`, and runs **Restart TV & verify** across reboots.
- **Free Up Space, Junk Sweeper & Media Cache Optimizer**: Ranks **Largest TV Apps** (App/Data/Cache splits) and **Largest `/sdcard` Folders**, trims caches (`pm trim-caches`), sweeps orphaned `.apk` installers / `.thumbnails` / `.tmp` junk, and prunes replaceable Kodi / SmartTube / Jellyfin / Plex artwork caches without touching logins.
- **Restore**: Re-enable individual disabled apps, **Turn all apps back on**, reinstall removed system apps, or restore pre-cleanup animation scales.
- **Backup & Restore (JSON) & App Config Migrator**: Export user apps (versions, states, runtime permissions, installer info, Remote pins) plus TV settings (animation scales, Private DNS, launcher, custom TV name, disabled bloatware) to portable JSON and restore after a factory reset; archive/clone `/sdcard/Android/data/<pkg>` app configurations (SmartTube, Kodi, VLC, Nova) across TVs.

---

## 5. Adaptive Remote Control, Air Mouse, Gamepad, Mirror & Capture

- **Hybrid Dual Connectivity (Bluetooth Fast + Wi-Fi ADB) & Non-Blocking Queue**: Routes Remote D-Pad, volume, media, keyboard typing, Air Mouse cursor, and Home Screen Widgets over native Bluetooth HID (`~8–15ms`) when paired while keeping Wi-Fi ADB active for Apps, Files, Mirror, Care & Shell, with **Vol Keys: On/Off** mapping phone hardware volume keys directly to TV volume.
- **D-Pad, Touchpad & Air Mouse (Hardware TV Cursor)**: Switch between circular **D-Pad** (with dual corner **TV Voice Assistant** phone-mic buttons), **Touchpad & Scroll**, and **Air Mouse (Gyro)** driving a real system cursor on your TV via Bluetooth HID Mouse or Kernel UHID virtual USB mouse — available in both Lite and Advanced modes.
- **Simple Family Remote, Virtual Gamepad & Channel Zapper**: Big-button high-contrast **Family** remote with 4 customizable app tiles; **Gamepad** (`L1/R1/L2/R2`, `A/B/X/Y`, D-Pad, `Select/Start/Guide`) for Moonlight and Android TV games; **Channels 0–9** Live TV & IPTV Zapper (`0–9`, `CH+/CH−`, `Guide/EPG`, `Last Ch`, color teletext keys).
- **Physical Remote Button Remapper**: Captures live hardware scancodes (`getevent -lt`) to remap sponsored buttons (**Netflix**, **Prime Video**, **Disney+**, **YouTube**) with 1-tap **Freeze Original App**.
- **TV Keyboard (IME), Snippets, Vault, Scan TV & Clipboard Sync**: Toggle `show_ime_with_hard_keyboard` to auto-hide the giant on-screen TV keyboard, switch TV IMEs, type reusable snippets or masked passwords with **15s auto-clearing TV clipboard**, **Paste Clip**, **Pull TV**, **Voice** dictation/search, **Scan TV Screen** (decodes on-screen QR/activation URLs like `youtube.com/activate` & 6–8 char codes), and Android Share Sheet **Open on TV** (with automatic SmartTube routing).
- **Interactive Screen Mirror (1×/2×/3× Magnifier & Pixel Inspector)**: Refreshed frame mirror supporting tap/swipe gestures, pan/zoom magnification, and an `Inspect Pixel` crosshair showing exact `(X, Y)` coordinates, `#RRGGBB` hex color, and luminance %.
- **Screenshot, Screen Record Studio, Sleep Timer, TV HUD & 4 Resizable Home Widgets**: Save PNG screenshots or configurable MP4 recordings (`Save to Phone` or `Keep on TV`, resolution, duration, `2–20 Mbps` bitrate, ongoing notification); schedule **Sleep Timers**; flash a live **Ambient Clock/Thermal HUD** or **Family Intercom** note banner; and use the **Quick Settings Tile** plus 4 resizable Home Screen Widgets (**Full Remote 4×4**, **Quick Bar 4×2**, **Mini D-Pad 3×3**, and **Media & Tools 4×2**).

---

## 6. Apps Manager, Batch Uninstall with Undo & 12-App 1-Click Installer

- **Smart Categorisation, Search & Pull-to-Refresh**: Segmented `Installed`, `Built-in`, and `Running` tabs (`ps` fallback for Toybox), horizontal **Category Filter Pills** (`All`, `Media & Video`, `Launchers`, `Tools & Files`, `Games`, `System & OEM`), extracted APK icons, **Quick App Launch Pad** pins, and **App Usage Dashboard** (`24h / 7d / 30d` Donut, Bar, and Scatter charts).
- **Batch Uninstall with 6-Second Undo Toast**: Select mode (or long-press row selection) with **Select All / Deselect All** and **Uninstall Selected (`N`)** backed by a 6-second floating countdown toast to undo accidental removals before `pm uninstall --user 0` runs.
- **1-Click Verified App Installer (12 Apps + Batch Install)** & **APK Extractor**: Live **Install / Installed / Update** badges, `Select All` batch install, ABI matching, and **SHA-256 + package ID verification** for **SmartTube**, **Jellyfin for Android TV**, **Aerial Views**, **Projectivy Launcher**, **Aura TV**, **Moonlight**, **Nova Video Player**, **VLC Player**, **Kodi**, **FLauncher**, **Tubular**, and **LocalSend**, plus local `.apk`/split-APK sideloading and batch-ZIP **TV APK Extractor**.

---

## 7. File Manager, Direct URL Downloader, LAN Caster & USB Storage

- **File Manager & Send Files**: Browse `/sdcard` with swipe-down refresh, create folders, rename/move/delete, upload/download, or push files into organized `A4TVBridge/` folders.
- **Direct TV-Side URL & APK Downloader**: Fetch `.apk` installers or media directly on the TV (`curl`/`wget`) without the double Wi-Fi hop.
- **Local Media Caster, LAN Server Scanner & Subtitle/Playlist Pusher**: Embedded HTTP/1.1 `Range` LAN media server using Android's zero-permission Photo Picker; LAN scanner for **SMB (`:445`)**, **Jellyfin (`:8096`)**, **Plex (`:32400`)**, **DLNA (`:8200`)**, and **Synology NAS (`:5000`)** with RTT test; and 1-tap `.srt/.ass/.vtt` subtitle & `.m3u/.m3u8` IPTV playlist push to VLC/Kodi/Nova.
- **USB Drives, Adoptable Storage ("Move Apps to USB") & Speed Benchmark**: Mount/eject USB drives, enable `force_allow_on_external` / Adoptable partitioning, migrate apps (`pm move-package`), and benchmark sequential Read/Write MB/s (`dd`).

---

## 8. Launchers, Themes, Routines, Display, Audio, Performance, Security & Network

- **Home & Themes + Startup Auto-Launch**: Switch default launchers, install Projectivy, pick a **Startup / Boot Auto-Launch Target** (app or HDMI 1–4), render 4 clean-room `1920×1080` PNG themes on-device, or sync up to 25 photos into **TV Photo Frame**.
- **TV Routines, Live Macro Recorder, Schedules & Smart Home Webhooks**: Built-in macros + custom step builder + live **Rec Macro / Stop** recorder, time-based `AlarmManager` schedules (with optional Wake-on-LAN), and LAN HTTP webhooks (`GET`/`POST`/`PUT` for Home Assistant, WLED, Philips Hue).
- **Display, Audio & Calibration**: **HDMI 1/2/3/eARC** switcher, **HDMI Resolution & Refresh Rate (`23.976Hz–120Hz`)**, **`wm overscan` & OLED Burn-In / Uniformity Test Suite**, **4K HDR & Codec Inspector**, **Widevine DRM (`L1/L3`) & HDCP 2.2 Inspector**, **Sideloaded Force-Landscape Rotator**, **Picture-in-Picture (PiP)**, **Split-Screen / Freeform Multi-Window**, **Subtitle & Caption Customizer**, **Night Comfort & Accessibility**, **Bluetooth & Audio Switcher**, **Private Listening & Low-Latency Buffer Tuner**, **A2DP Codec Inspector (`LDAC/aptX/AAC/SBC`)**, **Bluetooth Device Battery Monitor**, and **−200 ms to +500 ms Audio Lip-Sync & Dialog Enhancer EQ**.
- **Performance, Security & OTA Protection**: **RAM/ZRAM Optimizer**, **Live CPU/RAM Task Manager**, **FPS, Frame-Drop & Thermal Monitor** (with on-TV refresh/GPU overlays), **Boot Manager**, **Doze Keep-Alive Whitelist**, **HDMI-CEC & WakeLock Inspector**, **TV Security & Privacy Audit**, **Installed App Permission Matrix**, **Hardware Mic/Camera Privacy Kill-Switch**, **OTA Firmware Blocker**, **Play Store Auto-Update Blocker**, **PIN-locked Kids Mode**, **Multi-User Guest Profiles**, **Accessibility Auto-Repair**, **Notifications & Cinema DND**, and **Crash Loop Rescue Doctor**.
- **Network, Ad-Blocking & VPN**: **Private DNS (`AdGuard`, `Mullvad Adblock`, `Control D`, `NextDNS`, custom DoT)**, **Live DNS Speed Benchmark**, **Hosts File Inspector**, **TV VPN Tunnel Monitor & Kill-Switch (`tun0`/`wg0`/`tailscale0`)**, **TV Wi-Fi Manager**, **Captive Portal Helper**, **Ethernet/Wi-Fi IP & DNS Flush**, **Network & Streaming Test**, **Per-App Bandwidth Monitor**, and **TV Clock / NTP Sync Fixer**.

---

## 9. Device Info, ADB Shell, Logcat, Health Dossier & Automatic In-App Updates

- **Device Info & Connected Devices**: `Overview`, `CPU`, `Memory`, and `Network` tabs with 1-second Down/Up chart, paired/connected Bluetooth devices + Audio output, per-app UID traffic, and **Share Info**.
- **ADB Shell, Logcat Inspector, Hidden Menus & Health Dossier**: Quick command chips, history, `13sp` JetBrains Mono runner, filtered **Logcat Inspector**, 12 **Hidden TV System Menus**, and a privacy-scrubbed Markdown **TV Diagnostic Health Report Exporter**.
- **Appearance & Automatic In-App GitHub Updater**: **System Default**, **Light**, **Dark**, **AMOLED Black**, and **Material You Dynamic Color**; checks `RatherAsif04/A4-TV-Bridge` GitHub Releases (`ETag` cached) and verifies APK SHA-256 + package ID (`dev.a4tvbridge.app`) before installing via `FileProvider`.
