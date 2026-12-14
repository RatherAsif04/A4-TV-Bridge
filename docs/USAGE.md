# How to Use A4 TV Bridge

This step-by-step guide walks through installing **A4 TV Bridge**, connecting your TV, running CleanYourTV automatic debloating, verifying changes after a reboot, using the adaptive Remote/Touchpad/Air Mouse, sideloading apps, transferring/streaming media, automating routines, tuning display/audio/network settings, and updating the app directly from GitHub Releases.

---

## 1. Install the Controller App

1. Download the signed release APK from the [Latest GitHub Release](https://github.com/RatherAsif04/A4-TV-Bridge/releases/latest) on the Android phone or tablet (Android 8.0+) you will use as your TV controller.
2. Open the downloaded APK. If Android prompts you, grant your browser or file manager permission to install unknown apps (you can turn this back off afterward).
3. *(Recommended)* Verify the APK checksum and signature before installing — see [Verify your download](../SECURITY.md#verify-your-download).

---

## 2. Enable ADB / Wireless Debugging on Your TV

1. Connect your controller phone and your TV to the **same trusted local network** (Wi-Fi + Ethernet on the same router works fine as long as AP/client isolation is off).
2. On your TV, open **Settings → System → About** (or **Settings → Device Preferences → About**).
3. Scroll to **Android TV OS build** (or **Build**) and press **OK** 7 times until *"You are now a developer!"* appears.
4. Go back and open **Developer options**, then enable:
   - **Wireless debugging** (Android TV 11+ / Google TV), **or**
   - **Network debugging** / **USB debugging** (older Android TV and Fire TV devices).

---

## 3. Connect Your TV

Open **A4 TV Bridge** and tap **Connect your TV** (or tap a **Saved TV** card to **Connect** or **Wake** via Wake-on-LAN):

| Method | Best For | Steps |
| --- | --- | --- |
| **Find TVs on this network** | Most modern Android TV / Google TV devices | Wait a few seconds for your TV to appear in the live radar scanner, tap it, and approve **Allow debugging** on your TV screen. |
| **Pair with a code** | Android 11+ Wireless Debugging | Note the IP address and **connection port** on the main Wireless Debugging screen. On the TV, open **Pair device with pairing code** and enter the separate **pairing port** and **6-digit code** in A4 TV Bridge. |
| **Enter TV address** | Older Android TV / Fire TV / static LAN IPs | Type the TV's local IP address (e.g., `192.168.1.42`) and debugging port (commonly `5555`), then tap **Connect**. |

> **Tip:** Check **"Always allow from this computer"** on your TV's debugging prompt so A4 TV Bridge can reconnect automatically on future visits, during **Restart TV & verify**, and via **Wireless ADB Auto-Heal**.

---

## 4. Clean Up TV, Check my TV, Restore & Backup

- **Clean Up TV** (`TV Care → Clean Up TV`):
  - Automatically matches your TV against **548 CleanYourTV device profiles** (with a built-in **ACR & Telemetry Privacy Audit**) and **Safety Guards** protecting Home launchers, HDMI/AV inputs, `setupwraith`, keyboards, and core Android packages.
  - Optionally pick a **UI Animation Speedup** (`0.5x Snappy` or `0x Instant`), review recommended bloatware, and tap **Turn off selected apps & verify**.
- **Check my TV** (`TV Care → Check my TV`):
  - Detects OTA drift, verifies your preferred Home launcher stayed active, checks `ro.adb.secure`, and runs **Restart TV & verify** across a full reboot.
- **Restore & Sweepers** (`TV Care`):
  - Use **Restore** to re-enable apps or restore animation scales, **Free up space** for app/folder breakdowns, **Orphaned .APK & Junk Sweeper**, and **Kodi / SmartTube / Jellyfin Cache Optimizer**.
- **Backup & Restore / App Config Migrator**:
  - Export installed apps, runtime permissions, Remote pins, animation scales, Private DNS, preferred launcher, and disabled bloatware to JSON, or clone accessible app configs across TVs.

---

## 5. Control, Air Mouse, Touchpad, Gamepad & Screen Capture

Tap the raised center **Control** button in the bottom dock:

- **D-Pad, Touchpad, Air Mouse & Dual Connectivity**: Switch between **D-Pad** (with dual **TV Voice Assistant** phone-mic buttons, volume, media, `-10s/+10s`, `CC/Sub`, `Audio`), **Touchpad & Scroll**, and **Air Mouse (Gyro)** driving a real hardware TV cursor (available in both Lite and Advanced modes), pair over **`+Bluetooth Fast`** for ~10ms input alongside Wi-Fi ADB, or add any of the **4 resizable Home Screen Widgets** (including **Full Remote 4×4**) from **App Settings → Home Screen Widgets**.
- **Keyboard, Snippets & Scan TV Screen**: Send text, paste/pull clipboard, auto-hide the on-screen TV keyboard, save reusable snippets or masked logins (with 15s auto-wipe), or use **Scan TV** to read on-screen QR/activation URLs (`youtube.com/activate`, etc.) and codes right on your phone.
- **Screen Mirror, Screenshot & Screen Record**: Control the TV directly from a refreshed mirror with `1×/2×/3×` zoom and **Inspect Pixel**, capture PNG screenshots, or record MP4 clips (`Save to Phone` / `Keep on TV`, resolution, duration, and `2–20 Mbps` bitrate).
- **Dashboard Search, Now Playing & Multi-TV**: Tap the top-bar **Search** icon to find any tool, app, or macro; tap the **Connected** pulse pill to switch TVs or run **Sleep All Online TVs**; and use the **Now Playing** card for live media + volume slider control.

---

## 6. Install Apps, Batch Uninstall, File Manager & Media Casting

Open **Apps** in the bottom dock:

- **Apps Manager**: Switch between **Installed**, **Built-in**, and **Running** tabs, filter by smart categories (`Media & Video`, `Launchers`, `Tools & Files`, `Games`, `System & OEM`), tap **Select** (or long-press) to batch-uninstall with a 6-second **Undo** toast, or inspect **App Usage Dashboard**.
- **1-Click Verified App Install**: Install or update **SmartTube**, **Jellyfin**, **Aerial Views**, **Projectivy Launcher**, **Aura TV**, **Moonlight**, **Nova Video Player**, **VLC Player**, **Kodi**, **FLauncher**, **Tubular**, and **LocalSend** individually or via **Select All → Install Selected** (with ABI matching, SHA-256 checksum, and package ID checks), or sideload local `.apk` / split-APK bundles.
- **File Manager, Direct URL Downloader, LAN Caster & USB Storage**: Browse `/sdcard`, push files into `A4TVBridge/` folders, download URLs/APKs directly on the TV, stream phone videos over HTTP `Range` LAN casting, discover local SMB/NAS/Jellyfin/Plex servers, push `.srt`/`.m3u` files, and move apps to Adoptable USB storage.

---

## 7. Home Themes, Routines, Display, Audio, Security & Network

- **Home & Themes**: Switch default TV launchers, configure a **Startup Auto-Launch Target** (app or HDMI 1–4), push 4 on-device `1920×1080` themes, or sync up to 25 photos into **TV Photo Frame**.
- **Routines, Live Macros, Schedules & Smart Home Webhooks**: Run built-in presets, record live button sequences (**Rec Macro**), schedule time-based automations, or trigger **Home Assistant / WLED / Hue** LAN webhooks.
- **TV Care Toolboxes**: Access 50+ specialized utilities across **Performance, RAM & Thermal** (Task Manager, ZRAM, FPS/Thermal, Boot, Doze, CEC/WakeLock), **Security, Privacy, Updates & Profiles** (Permission Matrix, Mic/Camera Kill-Switch, OTA & Play Store Update Blockers, Kids Mode PIN Lock, Guest Profiles, Crash Doctor, Accessibility Repair), **Network, Ad-Blocking & VPN** (Private DNS, DNS Benchmark, Hosts, VPN Kill-Switch, Wi-Fi, Captive Portal, Bandwidth, NTP Clock Sync), and **Display & Audio** (HDMI/120Hz Modes, Overscan/OLED Calibration, 4K HDR & Widevine L1/L3, PiP, Force-Landscape, Split-Screen, Bluetooth A2DP Codecs & Audio Lip-Sync EQ).

---

## 8. Device Info, ADB Shell, Logcat & Automatic In-App Updates

- **Device Info, ADB Shell & Logcat**: Monitor **Overview**, **CPU**, **Memory**, and **Network** live telemetry, run commands in **ADB Shell**, filter crashes in **Logcat Inspector**, jump into 12 **Hidden TV System Menus**, or export a privacy-scrubbed Markdown **TV Diagnostic Health Report**.
- **Automatic In-App Updates**: A4 TV Bridge checks `RatherAsif04/A4-TV-Bridge` GitHub Releases automatically on startup and under **About → Check for updates**, verifying the release **SHA-256 digest** and **package ID** (`dev.a4tvbridge.app`) before opening Android's installer.

---

## Troubleshooting

- **TV does not appear in network search**: Ensure both devices are on the same subnet (disable Guest Wi-Fi / AP isolation), verify **Wireless debugging** or **Network debugging** is ON, or connect directly with **Enter TV address**.
- **Pairing code rejected**: On Android 11+, the **pairing port** shown inside *"Pair device with pairing code"* differs from the main **connection port** and changes each time you reopen the dialog.
- **Connection drops while approving prompt**: Keep the TV screen awake while tapping **Allow** on the TV prompt, and select **Always allow from this computer**.
- **Devices without ADB**: Casting-only dongles and TVs whose firmware removes ADB entirely cannot be controlled over ADB.
