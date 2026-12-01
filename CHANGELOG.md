# Changelog

All notable changes to **A4 TV Bridge** (`dev.a4tvbridge.app`) are documented in this file.

---

## [v1.4.6]

### Added & Refined for Public Release
- **TV Setup Backup & Restore (JSON)**: Added **Backup & Restore** (under **TV Care** and **Dashboard → More tools**) to export installed user apps (versions, enabled states, runtime permissions, installer source, and Remote shortcut pins) plus TV settings (animation scales, Private DNS, active/preferred launcher, custom TV name, and disabled bloatware packages) to a validated `.json` file via Android's Storage Access Framework, and import it after a TV reset to preview changes, safely re-disable bloatware with CleanYourTV Safety Guards, restore settings/permissions/pins, and reinstall missing apps via 1-Click Install, Google Play on TV, or APK sideloading.
- **Accurate 1-Click Verified App States & Batch Install (`Select All` / `Install Selected`)**: Queries live installed TV package versions via ADB and compares them against official GitHub Releases (displaying **"Install"**, **"Installed"**, or **"Update"**), and adds multi-select checkboxes with **Select All / Deselect All** and **Install Selected** to batch-download, verify (SHA-256 + package ID), and install multiple TV apps in a single operation.
- **Batch Uninstall with 6-Second Undo Toast Notification**: Added multi-select mode (**Select**, long-press row selection, **Select All / Deselect All**, and **Uninstall Selected (`N`)**) on the **Installed** tab in **Apps** paired with a floating **Undo Toast Notification** above the bottom dock (`6s` countdown badge and **Undo (`6s`)** button) so users can revert accidental batch app removals before `pm uninstall --user 0` executes.
- **Smart App Categorisation**: Added horizontal category filter pills (**All**, **Media & Video**, **Launchers**, **Tools & Files**, **Games**, **System & OEM**) with live package counts and color-coded category badges on every app row in **Apps**.
- **Comprehensive Dynamic Aspect-Ratio Layout Scaling**: Updated bottom sheets (**Update Available**, **Confirmation Dialog**, **Wireless Pairing**, **App Permissions**, **Block Ads / Private DNS**, **Restore Backup**, **App Details**, and **Open-Source License Reader**) to use flexible scroll containers (`weight = 1f`) and viewport-relative height limits so buttons never clip on compact or high-DPI phone screens.
- **Phone Hardware Volume Keys for TV**: Use your phone's physical Volume Up/Down buttons to control TV volume directly while on the **Remote Control** or **Screen Mirror** screen (toggleable via the header `Vol Keys: On/Off` chip).
- **Android Share Sheet → "Open on TV"**: Share any YouTube link, web URL, or video stream directly from your phone to **A4 TV Bridge** (or paste it via **Open Link on TV**), with automatic ad-free routing to **SmartTube** when installed.
- **TV Sleep Timer**: Set `15m` / `30m` / `45m` / `60m` / `90m` / `120m` or custom sleep timers (`Pause & Sleep TV`, `Sleep TV only`, or `Pause media only`) with an ongoing Android notification (`+15 min` & `Cancel`) and a live in-app countdown banner.
- **Quick Settings Tile & Home Screen Remote Widget**: Added a **TV Remote** Android Quick Settings Tile and a 4×2 dark-themed **A4 TV Remote** home screen widget with instant **Power**, **Mute**, **Vol −**, **Vol +**, and **Remote** controls.
- **Screensaver & Display Control (Aerial Views Helper)**: Inspect active resolution/DPI/refresh rate, switch TV screensavers in one tap (highlighting **Aerial Views** with a `Test now` trigger), adjust screen-off timeout presets, and toggle **Stay Awake** and **HDMI-CEC**.
- **One-Tap TV Routines & Macros**: Ships with ready-made routines (**Switch HDMI Input**, **Movie Night**, **Ambient Art Mode**, **Quick Pause & Mute**) on the Dashboard plus a custom multi-step Routine builder.
- **Filtered Logcat Inspector**: Inspect live TV warnings, crashes (`AndroidRuntime`), and app logs under **Shell → Logcat Inspector** and **TV Care** with severity pills, package/tag filtering, buffer clear, and one-tap share export.
- **TV Power Menu**: Dedicated **Power Menu** sheet (accessible from the Dashboard, Remote Power button, Control sheet, and TV Care) with **Toggle Power**, **Sleep / Standby**, **Wake Screen**, **Sleep Timer**, **Restart TV**, **Power Off (Shutdown)**, **Wake-on-LAN**, **Reboot to Recovery**, and **Reboot to Bootloader** with safety confirmations.
- **Wake-on-LAN (WoL) for Deep-Sleep TVs**: Automatically saves your TV's MAC address on connect (with manual MAC fallback) and adds a **Wake** button on Saved TV cards plus automatic WoL fallback on the Home Screen Remote Widget when a sleeping TV isn't reachable over ADB.
- **Live "Now Playing" Bar & Visual TV Volume Slider**: Reads the active TV media session (`dumpsys media_session`) and audio level to show current title/app, Play/Pause/Next buttons, Mute toggle, and an interactive TV volume slider right on the Dashboard.
- **One-Tap Phone ↔ TV Clipboard Sync & Phone Mic → TV Voice Typing/Search**: Added **Paste Clip**, **Pull TV**, **Voice** (tap to dictate into TV inputs; long-press to launch TV Search), and **HDMI** quick action pills directly inside the Remote Control keyboard card.
- **Direct HDMI Input Switcher**: Discovers TV HDMI inputs (`HDMI 1 / 2 / 3 / eARC` + CEC device labels) for one-tap switching from Remote, Control, Dashboard, Display settings, and custom **TV Routines** (`+ Direct HDMI Port` step).
- **App Storage & Cache Breakdown ("What's Filling My TV?")**: Expanded **Free up space** with ranked **Largest TV Apps** (showing App / Data / Cache splits and proportional bars) and **Largest `/sdcard` Folders** with 1-tap jump to App Details or File Manager.
- **Expanded 1-Click Verified App Catalog**: Added **Moonlight** (PC game streaming), **Nova Video Player** (local/SMB/NAS 4K player), **VLC Player** (all-format 4K video, audio, SMB & UPnP player), **Kodi** (full home-theater center), **FLauncher** (clean open-source ad-free launcher), **Tubular** (YouTube client with SponsorBlock & ReturnYouTubeDislike), and **LocalSend** (private LAN file sharing) with official release ABI matching, SHA-256 checksum, and package ID verification.
- **TV App Usage Statistics Dashboard**: Added an interactive **App Usage Dashboard** (accessible from **Dashboard**, **More tools**, and **TV Care**) reading real TV `dumpsys usagestats` data (compatible with Android TV 8–15+) with **24 Hours / 7 Days / 30 Days** timeframes, **Installed Apps / All TV Apps** filtering, KPI summary strip, synchronized interactive **Donut**, **Ranked Horizontal Bar**, and **2D Engagement Scatter** visualizations, tap-to-inspect app details with 1-tap launch, and shareable usage summaries.
- **Bottom Sheet Footer Clipping & Insets Fix**: Replaced dynamic `onLayoutChange` scroll-height sizing with a custom `BottomSheetLayout` that always measures header and footer action buttons at full height before capping the scrollable body, paired with dedicated transparent `adjustResize` sheet dialog themes — eliminating clipped `Close`, `Cancel`, and `Save Routine` buttons across all bottom sheets and fixing clipped routine name hints on narrow screens.
- **Bluetooth & Audio Quick Switcher**: Added a dedicated **Bluetooth & Audio** sheet (from **Dashboard**, **Control**, **TV Care**, and **Device Info → Connected Devices**) with active output status, 1-tap connect/disconnect for paired Bluetooth headphones & soundbars (with automatic TV Bluetooth Settings fallback on older Android TV 9/10 ROMs), TV Bluetooth adapter toggle, system Closed Captions toggle + `CC Key`, and a **Late-Night Audio Preset** (instant 15% volume + captions ON, restoring previous volume & captions when disabled).
- **Low-RAM TV Performance & Display Tweaks**: Added **Performance & Display Tweaks** with live RAM headroom and 1-tap **Trim Background Apps & Caches** (`am kill-all` + `pm trim-caches 512M` reporting MB freed), **Background Process Limit** presets (`Std / 4 / 3 / 2 / 1`), **UI Animation Speed** (`0× / 0.5× / 1×`), **TV Text & Font Scale** (`0.85×–1.3×`), **Display Density (DPI)** (`240–360 / Reset`), and **Match Content Frame Rate** (`Off / Seamless / Always`).
- **App Freeze / Kids Mode (PIN Lock)**: Added **App Freeze / Kids Mode** to select TV apps (including quick presets for Video Apps, Play Store, and Games), freeze/hide them in 1 tap (`am force-stop` + `pm disable-user --user 0` with CleanYourTV safety guards), and protect unlocking with an optional salted SHA-256 4-digit PIN.
- **TV-Side Network & Streaming Diagnostics**: Added **Network & Streaming Test** (from **Dashboard**, **TV Care**, and **Device Info → Network**) running live TV-side router gateway ping, internet ping (`1.1.1.1`), packet loss, DNS resolution timing (`dns.google`), and Wi-Fi/Ethernet signal analysis with a **4K HDR Streaming Readiness** verdict, actionable troubleshooting tips, and shareable report.
- **Remote Media Track Strip & Customizable Quick App Launch Pad**: Added **`−10s`**, **`+10s`**, **`CC / Sub`**, and **`Audio`** media keys to **Remote Control**, plus an always-visible customizable **Quick App Launch Pad** with **Manage Pins** and long-press **Pin to Phone Home Screen** shortcuts that auto-connect and launch the target TV app.
- **Multi-TV Quick Switcher & Room Actions**: Upgraded the top-bar `● Connected` pill (and **Dashboard / TV Care / Control**) to open **Your TVs & Room Controls** showing live parallel TCP reachability probes (`Online` / `Sleeping`) for every saved TV, 1-tap TV switching, 1-tap Wake-on-LAN for sleeping TVs, and a **"Sleep All Online TVs"** room action.
- **Remote Macro Engine (Live Macro Recorder)**: Added a live **Rec Macro / Stop** recorder and 1-tap **Macro Strip** directly on **Remote Control** (plus **Record Live** and **`+ Wait / Delay`** steps in **TV Routines & Macros**) that records D-Pad, volume, media, `-10s/+10s`, `CC/Audio`, and pinned app launches, automatically collapses rapid repeat taps (`×3`), quantizes natural pauses into wait delays, and lets you preview, toggle delays, test-run, and save macros as reusable routines.
- **Connection Pulse UI (Live Heartbeat & Health Pill)**: Replaced static connection dots with an animated sonar `ConnectionPulseDot` powered by a lightweight 5-second TCP RTT heartbeat while connected, displaying live link quality (**`Connected · 14ms`** emerald pulse, **`Slow · 190ms`** amber pulse, or **`Reconnecting`** coral pulse) in the header pill and Multi-TV Switcher.
- **Universal Global Search**: Added a top-bar **Search** icon and Dashboard **Search tools, TV apps, macros…** bar opening an instant multi-token ranked search sheet across all 50+ app tools (with smart synonyms like `dpi`, `ping`, `headphones`, `pin`, `adguard`, `cast`, `hotspot`, `overheat`, `selinux`, `usb`, `dolby`, `pip`, `ntp`, `gamepad`, `dnd`), installed TV apps (1-tap launch), saved TV routines/macros (1-tap run), category filter chips (`All`, `Tools`, `TV Apps`, `Macros`), and direct **"Search `<query>` on TV"** execution.
- **Instant Local Media Caster (Phone-to-TV LAN Streaming)**: Stream local phone videos, music, or photos directly to your TV via an embedded HTTP/1.1 `Range` streaming server (supporting smooth 4K scrubbing in Nova, VLC, Kodi, or default TV players) using the zero-permission Android Photo Picker without filling up TV storage.
- **TV APK Extractor & Batch Backup Hub**: Dedicated APK Extractor screen displaying installed TV app APK sizes and split-APK bundle counts with 1-tap **Save to Phone**, **Share APK** (`FileProvider`), and multi-select **Save Selected as ZIP** batch extraction.
- **Auto-Start & Background Boot Manager**: Inspects apps registered for `RECEIVE_BOOT_COMPLETED` and AppOps background states with CleanYourTV safety guards, offering per-app background restriction toggles, **Restrict Safe User Apps**, and **Reset All** without uninstalling or freezing apps.
- **Live FPS, Frame-Drop & Thermal Monitor**: Live TV SoC temperature sparkline chart (`/sys/class/thermal` & `thermalservice`), SurfaceFlinger/gfxinfo jank & 95th-percentile frame time metrics, and 1-tap on-TV **Show Refresh Rate Overlay** and **GPU Profile Rendering Bars** developer HUD toggles.
- **TV Wi-Fi Network Manager**: Inspect active TV Wi-Fi details, view/forget saved networks, scan nearby 2.4/5 GHz SSIDs, and connect the TV to a new Wi-Fi network or phone hotspot right from your phone (with clipboard + TV Wi-Fi Settings fallback on Android TV 9/10).
- **TV Security & Privacy Audit**: Audits `ro.adb.secure`, security patch date, SELinux mode, Private DNS, Accessibility services, and user apps holding sensitive permissions (Microphone, Camera, Location, Draw Over Other Apps, Install Unknown Apps) with a security score and 1-tap permission revocation.
- **Scheduled TV Routines (Time-Based Automations)**: Schedule any saved TV Routine or Macro to run automatically on chosen days/times via Android `AlarmManager` with optional Wake-on-LAN before execution and completion notifications.
- **Physical Remote Button Inspector & Sponsored Button Remapper**: Captures live physical TV remote button presses (`getevent -lt`), maps Linux scancodes to Android keycodes, and lets you remap sponsored remote buttons (**Netflix**, **Prime Video**, **Disney+**, **YouTube**, or any captured scancode) to launch SmartTube, Jellyfin, Kodi, Projectivy, or custom routines with a live background interceptor and 1-tap **Freeze Original App**.
- **Night Comfort & Accessibility Quick Controls**: One-tap toggles and presets for **Night Light / Warm Display** (`2800K / 3400K / 4200K`), **Mono Audio**, **Audio Balance** (`Left / Center / Right`), **High-Contrast Text**, **Closed Captions**, and **Color Correction / Grayscale**.
- **TV Photo Frame / Screensaver Album Sync**: Pick up to 25 favorite phone photos via the zero-permission Android Photo Picker and sync them into `/sdcard/Pictures/A4TVScreensaver` on the TV with live media-scanner indexing, per-photo removal, clear album, and 1-tap screensaver preview.
- **USB Drive & External Storage Mount Manager**: Inspects connected USB flash drives, external SSDs, and SD cards (`sm list-volumes` & `df`), showing filesystem type, capacity bars, mount status, 1-tap **Browse Files** jump into File Manager, and safe **Eject / Unmount** or **Mount** actions.
- **4K HDR & Audio Codec Capability Inspector**: Reads TV display HDR capabilities (`Dolby Vision`, `HDR10`, `HDR10+`, `HLG`), hardware MediaCodec decoders (`AV1`, `HEVC 10-bit`, `VP9 Profile 2`, `H.264`), and HDMI audio passthrough formats (`Dolby Atmos / E-AC-3`, `AC-3`, `DTS`, `DTS-HD`) with a 1-tap **Surround Sound Passthrough** mode selector (`Auto` / `Always` / `Never`) and shareable report.
- **Per-App Network Traffic & Bandwidth Monitor**: Parses live per-UID Wi-Fi/Ethernet RX & TX byte counters (`dumpsys netstats` & `/proc/net/xt_qtaguid`) ranked by bandwidth usage with 1-tap **Block / Allow Background Data** (`cmd netpolicy`) and a global **TV Data Saver** toggle.
- **Phone Gamepad / Virtual Controller & Live TV Channel Zapper**: Adds a **Gamepad** controller sheet (`L1 / R1 / L2 / R2`, D-Pad, `A / B / X / Y`, `Select / Start / Guide`) for Moonlight and Android TV games plus a **Channels 0–9** Live TV & IPTV Zapper sheet (`0–9` numpad, direct channel jump, `CH+ / CH−`, `Guide / EPG`, `Info`, `Last Ch`, and `Red / Green / Yellow / Blue` teletext keys).
- **TV Notification & Toast History / Suppressor**: Inspects active TV notifications (`dumpsys notification --noredact`), provides a 1-tap **Cinema Do Not Disturb** toggle and **Dismiss All Notifications**, and lets you silence background `TOAST_WINDOW` pop-ups per app via AppOps.
- **TV Clock, NTP Server & Timezone Sync Fixer**: Detects clock drift after TV power outages that breaks HTTPS/TLS certificates, offering 1-tap **Sync Time & Timezone from Phone** plus custom **NTP Server** presets (`time.google.com`, `time.cloudflare.com`, `pool.ntp.org`, `time.apple.com`).
- **Picture-in-Picture (PiP) & Background Playback Enabler**: Triggers floating corner Picture-in-Picture mode (`KEYCODE_WINDOW` / `171`) on the TV from Remote Control or the PiP Enabler page, and manages `PICTURE_IN_PICTURE` AppOps permissions across media apps (`Allow All Media Apps` or per-app toggles).
- **Touchpad · Virtual Mouse & Two-Finger Scroll Mode**: Adds an interactive 16:9 cursor trackpad sheet (`Mouse & Scroll` on Remote Control) that translates single-finger drags into virtual cursor movement, taps into exact coordinate clicks (`input tap x y`), holds into context long-presses, and two-finger swipes into smooth page scrolling (`input swipe`) for sideloaded phone apps and TV web browsers.
- **Wireless ADB Auto-Heal & Dynamic Port Recovery (Android 11–14+)**: Automatically probes remembered ADB ports and listens for mDNS Wireless Debugging services (`_adb-tls-connect._tcp.`) whenever a saved TV's port rotates after a reboot, seamlessly reconnecting to the new port, plus a 1-tap **Lock Persistent Port 5555** option.
- **Live CPU & RAM Task Manager (Per-App Process Inspector)**: Samples `top -b -n 1`, `ps`, and `/proc/meminfo` on the TV to display active app processes ranked by live **CPU %** or **RAM (MB)** with 1-tap **Force Stop**, **Clear Cache**, and **Kill Background Processes**.
- **HDMI-CEC & Wake-Reason Inspector + WakeLock Standby Blocker**: Parses `dumpsys power`, `dumpsys hdmi_control`, and `appops query-op WAKE_LOCK` to reveal the TV's exact **Last Wake Reason** and **Last Sleep Reason**, lists connected **HDMI-CEC Bus Devices**, provides 1-tap toggles for **CEC Master**, **CEC Auto-Wake TV**, **CEC Auto-Standby**, and **CEC Volume Control**, and blocks standby-draining app `WAKE_LOCK` permissions.
- **TV Screen Calibration, Overscan & OLED Burn-In Test Suite**: Combines an interactive **`wm overscan` Edge Margin Adjuster** (`0% / 1% / 2.5% / 4%` presets and `±5px` fine controls) with an on-device generator that beams lossless PNG test patterns (**Overscan & Geometry Grid**, **5% Near-Black OLED Uniformity**, **15% Gray DSE**, **Pure R/G/B/White Dead-Pixel Slides**, and **Color Bars & Grayscale Ramp**) full-screen to the TV.
- **Live DNS Speed Benchmark & Ad-Block Verification Tester**: Benchmarks live TV-side latency across **AdGuard DNS**, **Cloudflare 1.1.1.1**, **Quad9**, **Google DNS**, **Mullvad Adblock**, and **Control D**, verifies whether known ad/tracker domains are actively blocked on the TV, and applies the fastest ad-blocking DNS in one tap.
- **LAN Media Server (SMB / NAS / DLNA / Jellyfin / Plex) Scanner & Speed Tester**: Scans the local subnet for active **SMB (`:445`)**, **Jellyfin (`:8096`)**, **Plex (`:32400`)**, **DLNA (`:8200`)**, and **Synology NAS (`:5000`)** servers, measures TV-to-server LAN RTT for 4K Remux readiness, and opens or copies the share URI straight to the TV.
- **App Config & Profile Migrator (SmartTube, Kodi, VLC & Nova Settings Backup)**: Archives and pulls accessible `/sdcard/Android/data/<pkg>` app configurations (`.tar.gz`, excluding heavy thumbnail caches) to your phone so you can share or restore your media player and launcher setups onto any connected TV in one tap.
- **Quick Type Snippets & 15s Auto-Clearing TV Login Vault**: Adds a **Snippets** pill inside the Remote Control keyboard card for reusable emails, NAS IPs, and IPTV M3U URLs plus a **Masked Login & Password Beamer** that types sensitive credentials into the focused TV field and automatically wipes the TV clipboard after 15 seconds.
- **TV Screen QR Code, URL & Activation Code Reader ("Scan TV Screen from Phone")**: Captures the live TV screen (`screencap -p`) and runs an accessibility UI dump (`uiautomator dump`) to automatically extract on-screen activation URLs (e.g., `youtube.com/activate`, `plex.tv/link`, `trakt.tv/activate`), 6–8 character login codes, and visible text so you can open the link on your phone and copy the code in one tap without aiming your phone camera at the TV.
- **Bluetooth Remote, Gamepad & Headphone Battery Monitor**: Queries `dumpsys bluetooth_manager` and `/sys/class/power_supply/hid-*-battery/capacity` on the TV to display live battery percentages and low-battery warnings (`≤ 20%`) for paired Bluetooth voice remotes, Xbox/PlayStation/8BitDo gamepads, and wireless headphones/earbuds.
- **TV Subtitle & Closed Caption Style Customizer**: Customizes system-wide Android TV Closed Captions (`settings put secure accessibility_captioning_*`) from your phone, including a master toggle, live preview banner, **Font Size Scale** presets (`75% / 100% / 125% / 150% / 200%`), and high-legibility visual presets (**White on Black**, **Cinema Yellow on Black**, **Black on White**, **Pure Drop-Shadow / No Box**, and **Semi-Transparent Box**).
- **HDMI / Bluetooth Audio Lip-Sync Delay Adjuster & Dialog Enhancer EQ**: Adjusts TV audio-to-video lip-sync delay from **`-200 ms` to `+500 ms`** (`±25 ms` step nudge buttons + instant presets for Bluetooth headphones and eARC soundbars), includes a **Flash & Click Sync Test** on the TV, and provides 1-tap **TV Audio & Dialog Presets** (**Standard**, **Dialog Enhancer / Clear Voice**, **Late-Night Dynamic Compression**, **Cinema Surround / Atmos**, and **Music / Bass Boost**).
- **Hidden TV System Menus & Native Settings Deep-Linker**: Launches 12 hidden native Android TV settings activities (`am start`) often buried or blocked by stock Google TV, Fire TV, or custom launchers — including **Developer Options**, **Native All Apps Manager**, **Accessibility Services**, **Display & HDR Settings**, **Sound & Passthrough**, **Usage Access**, **Special App Access**, **Default Apps**, **Date & Time**, **Security**, and **Device About**.
- **Direct TV-Side URL & APK Downloader (No Double Wi-Fi Hop)**: Downloads `.apk` installers or media files directly on the TV from any HTTP/HTTPS URL into `/sdcard/Download` using TV-side `curl` / `wget` (eliminating the slow Phone-download → ADB-upload double Wi-Fi hop), with 1-tap **Install APK on TV**, **Open on TV**, and `/sdcard/Download` file management.
- **Orphaned `.APK`, Temp File & Thumbnail Junk Sweeper**: Scans `/sdcard/Download`, `/sdcard/DCIM/.thumbnails`, `/sdcard/Pictures/.thumbnails`, and temporary download/log directories for leftover `.apk` installers, bloated thumbnail caches, incomplete `.part`/`.crdownload`/`.tmp` downloads, and crash logs with category filters and 1-tap **Sweep Selected Junk** to reclaim gigabytes of TV storage.
- **Startup / Boot Auto-Launch Target ("Always Wake Into…")**: Lets you configure your connected TV to automatically wake or connect straight into a favorite app (**SmartTube**, **Jellyfin**, **Kodi**, **VLC**, **Plex**, **TiviMate**, **Projectivy Launcher**, or any installed package) or a direct **HDMI 1–4** port instead of the ad-heavy stock home screen.
- **Simple Family / Guest Remote Mode (Big-Button View)**: Adds a clutter-free, high-contrast **Family** remote mode (`Remote Control → Family`) with oversized **Power**, **Mute**, **Volume − / +**, a large tactile **D-Pad + OK** grid, **Back / Home / Play-Pause**, and 4 customizable 1-tap favorite app tiles for kids, guests, or family members.
- **APK Size Optimization & Real App Documentation**: Consolidated 6 duplicate Apache-2.0 license files into a single shared `apache-2.0.txt` asset, removed unused `wireless-pairing.txt` and legacy `assets/profiles/*.txt` fallback code, optimized `res/drawable-nodpi/` images (`a4_mark.webp` and `a4_tv.png`), and replaced all synthetic mockups in `docs/screenshots/` with 10 real high-DPI app screenshots (`v1.4.6`).

---

## [v1.4.5]

### Added & Improved
- **Tactile Connection Haptics & Live Drop Detection**: Added distinct tactile haptic feedback when a TV connection is successfully established (crisp ascending double-tap) or lost/disconnected (descending drop cadence), respecting Android system touch-haptic settings and automatically detecting live socket drops across polling, remote commands, tasks, and screen recording.
- **Swipe-Down (Pull-to-Refresh) on Apps & File Manager**: Removed the manual `Refresh` pill from the **Apps** quick action strip and added an A4-themed swipe-down pull-to-refresh gesture with a floating arc indicator on **Apps** and **File Manager**.
- **Dynamic Viewport-Fitting Remote Control**: Refactored the Remote Control layout to dynamically compute heights, gaps, and D-Pad proportions from the actual screen viewport so every section fits cleanly on one screen across compact (`16:9`) and tall (`19.5:9` / `20:9+`) phone ratios without clipping.
- **Screen Record Settings & Ongoing Notification**: Added an A4-themed Screen Record settings sheet (one-tap recording toggle, `Save to Phone` / `Keep on TV` modes, resolution limit, time limit, and `2–20 Mbps` bitrate slider) plus a foreground `Screen Recording Active` notification with a live timer and `Stop & Save` action.

---

## [v1.4.4]

### Added & Upgraded
- **Adaptive Launcher Icon & Typography**: Added Android adaptive, round, and Android 13+ Material You monochrome launcher icons (`mipmap-anydpi-v26` + density fallbacks) alongside locally bundled **Plus Jakarta Sans** UI typography and **JetBrains Mono** for IPs, package IDs, and ADB shell output.
- **AMOLED Black & Material You Dynamic Color**: Added a true-black **AMOLED Black** (`#000000`) appearance preset and an Android 12+ **Dynamic Color (Material You)** accent toggle in **Appearance**.
- **Android 15/16 Standards & Accessibility**: Enabled Predictive Back (`OnBackInvokedCallback`), guarded deprecated edge-to-edge system bar color APIs on API 35+, enforced 48dp minimum touch targets across buttons/pills/close controls, added D-pad focus rings and content descriptions, and added responsive tablet/TV container max-widths (`640dp` content, `600dp` sheets).
- **Streamlined Navigation & Features**:
  - **Welcome Screen**: Added 1-tap **Saved TVs** reconnect cards directly on launch.
  - **Dashboard**: Replaced duplicate `Switch TV` action with **Rename TV**; split **File Manager** and **Send Files to TV** into direct entries.
  - **Apps & Files**: Bottom dock `Apps` tab now lands directly in **Apps** with a quick pill strip for **1-Click Install**, **File Manager**, **Send Files**, and **Refresh**, plus search/filter state preservation and 60-item pagination.
  - **1-Click Apps**: Added app badges, 1-line descriptions, live **Installed / Update** status checks, and direct APK picker sideloading.
  - **TV Care & Free Up Space**: Removed duplicate ADB Shell entry from Care; upgraded **Free up space** with a live TV Storage Overview card and visual progress bar.
  - **ADB Shell & Screen Mirror**: Upgraded Shell with `13sp` JetBrains Mono output, quick command preset chips, and recent command history; upgraded Screen Mirror with live status pill, clean canvas placeholder, and A4 capture controls.
  - **Efficiency & Feedback**: Replaced bare status text with auto-dismissing semantic notice banners (`INFO`/`WORKING`/`SUCCESS`/`ERROR`) and removed unnecessary 1-second polling in **Send Files**.

---

## [v1.4.3]

### Fixed & Improved
- **Android Launch Crash Fix (`BridgeActivity.kt`)**: Moved `setContentView` before `WindowCompat.getInsetsController` and `WindowCompat.setDecorFitsSystemWindows` to fix a startup `NullPointerException` on `DecorView.getWindowInsetsController()`.
- **Branding & Repository Alignment**: Renamed user-facing branding to **A4 TV Bridge** and updated the in-app GitHub Releases updater and links to `RatherAsif04/A4-TV-Bridge`.
- **Gradle 9.9.2 Upgrade**: Updated the Gradle wrapper (with official SHA-256 verification) and GitHub Actions workflow to **Gradle 9.9.2**.
- **Cleaner Public GitHub Releases**: Updated `.github/workflows/build-apk.yml` so public GitHub Releases publish only the signed `A4-TV-Bridge-1.4.3-release.apk` and `SHA256SUMS.txt`, while keeping `debug.apk` available in GitHub Actions workflow artifacts.

---

## [v1.4.2]

### Changed & Redesigned
- **Unified High-Contrast Dark & Light Design System**: True-black obsidian dark mode (`#05070A` canvas, `#0D1219` elevated cards, `#1E293B` borders, `#38BDF8` cyan / `#10B981` emerald / `#F59E0B` amber accents), clean light mode (`#F1F5F9` / `#FFFFFF` / `#00587B`), and a floating 5-tab bottom dock (`Home`, `Apps`, raised circular cyan `Control`, `TV Care`, `Shell`).
- **Redesigned Dashboard**: Connected TV hero card with `Switch TV` pill and storage bar, 3 colored-dot live metric tiles (`CPU`, `Memory`, `Network`), 2×2 Quick Actions cards with tinted icon badges, and a grouped `More Tools` card.
- **Redesigned Remote Control**: Full-width `D-Pad` / `Touchpad` segmented toggle, 4-button `Mirror / Screenshot / Record / Power` bar, sculpted circular D-Pad with central cyan `OK` button, split `Volume` & `Media` cards, and an inline `Send Text to TV Keyboard` bar.
- **Redesigned Clean Up TV & Check my TV**: Auto-matched CleanYourTV profile banner (`AUTO-MATCHED` pill + `Change list`), 3-step `1.0x / 0.5x / 0x` Animation Speedup selector, emerald `Safety Guards Active` card, custom checkbox rows with community disable percentages, emerald Verdict Hero card, 2×2 Status Overview grid, `System Health Checks` with `PASS / WARN / SAFE` pills, and `Post-Reboot Persistence Test` card.
- **Redesigned Device Info (Network) & Home Theme Studio**: Always-available `Share Info` pill, area-shaded live Download/Upload chart, structured `Wi-Fi Link Details` card, proportional colored per-app traffic bars, `Active / Set` launcher pills, and a 2×2 visual preview grid for `Nordic Slate`, `Obsidian Gold`, `Deep Ocean`, and `Emerald Dusk` 1080p wallpapers.
- **Documentation & Screenshots**: Added 6 high-DPI screenshots in `docs/screenshots/`, `docs/FEATURES.md`, updated `README.md`, `docs/USAGE.md`, `SECURITY.md`, and `CHANGELOG.md`.

---

## [v1.4.1]

### Added
- **Automatic In-App GitHub Releases Updater (`AppUpdater.kt`)**:
  - Checks `RatherAsif04/A4-TV-Bridge` latest GitHub Release silently on startup (6-hour throttle) and manually via **About → Check for updates**.
  - Compares semantic version tags, streams the release APK with a live progress bar, verifies **SHA-256** (`SHA256SUMS.txt` or GitHub `digest`) and **Android package ID** (`dev.a4tvbridge.app`), handles Android 8+ `REQUEST_INSTALL_PACKAGES` permission resume, and installs via `FileProvider`.
- **CleanYourTV Auto-Cleanup Engine (`CleanupEngine.kt`)**:
  - Synced all **518 device profiles** (`profiles.json` + `profiles_meta.json`, commit `be60870`) from `Gathin23/cleanyourtv` (MIT).
  - Automatic TV model matching (`manufacturer`, `brand`, `model`, `device`, `board`, `tv.json` metadata, plus universal consensus fallback) and searchable 518-list picker.
  - Built-in boot-loop & lock-out Safety Guards (`CORE_RE`/`CORE_OK`, real launcher filter, `TvInputService`/HDMI guard, `setupwraith` Wi-Fi owner guard, Settings & IME protection).
  - Community disable/keep tallies, 1-tap batch toggle with live progress and `pm list packages -e --user 0` readback verification, and undoable `1.0x`/`0.5x`/`0x` UI animation speedup.
- **Automatic `Check my TV` & Upgraded `Restore`**:
  - Live drift detection for OTA-re-enabled bloatware with 1-tap re-disable.
  - Preferred Home launcher verification & restoration, `ro.adb.secure=0` security warning, and automated **Restart TV & verify** (reboots TV, polls port `5555` auto-reconnect, and re-runs audit).
  - Upgraded **Restore** with 1-tap **Turn all apps back on** and animation scale restore.
- **Complete GitHub Documentation & Screenshots**:
  - Added 6 high-DPI UI screenshots in `docs/screenshots/`, full feature guide (`docs/FEATURES.md`), updated `README.md`, `docs/USAGE.md`, `SECURITY.md`, and `CHANGELOG.md`.

### Changed
- Bumped Android app version to **`1.4.1`**.
- Updated `.github/workflows/build-apk.yml` to build, test, sign/align, checksum (`SHA256SUMS.txt`), and publish `v1.4.1` releases automatically.
- Updated `THIRD_PARTY_NOTICES.md` with CleanYourTV MIT attribution and snapshot reference.

---

## [v1.4.0]

### Added
- Full clean-room feature parity across **Home Screen Launchers & 1080p Theme Studio** (4 procedural on-device wallpapers), **Block Ads (Private DNS)**, **Device Info** (`Overview`, `CPU`, `Memory`, `Network` live 1s chart + per-app UID attribution + **Share Device Info**), **1-Click Verified App Installer**, **Split APK Sideload**, **File Manager & Send Files**, **Screen Mirror & Capture**, and **ADB Shell Terminal** — all authored cleanly under the MIT License.

---

## [v1.0.1] — Fixed Android APK Baseline

### Fixed
- **Dark Mode & Dialog Contrast**: Dedicated `BridgeDialogDark` / `BridgeDialogLight` themes, window background sync, themed dialog inputs, and readable `Clean Up TV` dropdowns.
- **Navigation & Bottom Sheets**: Anchored bottom dock in ADB Shell, top-only bottom sheet corners, and gesture navigation inset handling.
- **Non-Blocking Remote Queue**: Dedicated coroutine `Channel` queue preventing dropped D-pad presses and layout bounce.
- **Android 8–12 Toybox & ADB Compatibility**: Safe `mv --`, `readlink -f`/`pwd -P` fallback, right-anchored `df -Pk` storage parser, `ps` fallback for Running apps, `screenrecord` bitrate fallback, and `android:configChanges` session preservation.
- **Build Toolchain**: Upgraded to `kadb:2.1.4`, `compileSdk = 37`, `AGP 9.1.1`, `Kotlin 2.4.0`, `Gradle 9.3.1`, and `JDK 21`.

---

## [v1.0.0]

- Initial public release of A4 TV Bridge.
