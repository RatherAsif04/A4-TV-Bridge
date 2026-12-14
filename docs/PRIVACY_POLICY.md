# Privacy Policy — A4 TV Bridge

**Effective Date:** December 14, 2026  
**Developer:** RatherAsif04  
**Package ID:** `dev.a4tvbridge.app`  
**Source Code:** <https://github.com/RatherAsif04/A4-TV-Bridge>

## 1. Summary

**A4 TV Bridge** is an independent, open-source local-network remote control and device management tool for Android TV, Google TV, and compatible Fire TV devices.

- **No personal data collection:** We do not collect, transmit, sell, rent, or share any personal data, device identifiers, usage telemetry, crash logs, or location data.
- **No accounts or cloud servers:** A4 TV Bridge requires no registration, login, or backend server operated by the developer.
- **No advertising or tracking SDKs:** The app contains zero ad networks, zero analytics SDKs, and zero third-party trackers.

## 2. How A4 TV Bridge Works (Local-Only Communication)

All core features communicate directly between your Android phone/tablet and your television over your **local Wi-Fi / Ethernet network (LAN)** or **Bluetooth**:

- **Local ADB & Wireless Pairing:** Connects directly to your TV's IP address on your home network using standard Android Debug Bridge (ADB) and Android 11+ Wireless Debugging (TLS) protocols.
- **Local Discovery & Wake-on-LAN:** Uses local multicast DNS (mDNS/DNS-SD), SSDP, and LAN subnet discovery to find TVs on your Wi-Fi network, and sends standard Wake-on-LAN magic packets locally.
- **Bluetooth HID Remote:** Pairs directly with your TV or computer over Bluetooth to send remote control, keyboard, and pointer inputs locally.
- **Screen Mirroring, File Transfer & Local Media Casting:** Streams screenshots, H.264 mirror frames, files, and local phone media directly over your LAN. Media files selected via the Android Photo Picker or System File Picker are served temporarily on your local network only while you cast or transfer them.
- **Optional LAN Smart-Home Webhooks:** If you configure local Home Assistant, WLED, or Philips Hue webhooks, requests are sent only to the URLs you explicitly enter.

## 3. Data Stored Locally on Your Device

To operate reliably, A4 TV Bridge stores the following configuration data **only on your device** in private app storage (`android:allowBackup="false"`):

- Saved TV hostnames, local IP addresses, ports, optional friendly names, and MAC addresses (for Wake-on-LAN).
- A locally generated RSA keypair used solely to authenticate ADB connections with your TV.
- Your app preferences (theme, Lite/Advanced mode, quick actions, routines, and optional clipboard snippets).
- Temporary cached files (screenshots, recordings, or APK files during transfer/install), which you can clear at any time.

You can delete any saved TV inside the app (swipe left on a saved TV card) or erase all stored data at any time via **Android Settings → Apps → A4 TV Bridge → Storage → Clear data** or by uninstalling the app.

## 4. Optional Outbound Internet Connections

A4 TV Bridge only accesses the public internet when you explicitly initiate one of the following actions:

- **1-Click Verified TV App Installer:** When you open the 1-Click Installer or tap Install/Update for a catalog app, the app checks release metadata and downloads verified TV APKs over **HTTPS** directly from each project's official distribution host (such as `api.github.com`, `github.com`, `download.videolan.org`, or `mirrors.kodi.tv`) to push to your connected TV over local ADB.
- **In-App Updates (GitHub / F-Droid direct builds only):** Direct builds distributed outside Google Play check GitHub Releases (`api.github.com/repos/RatherAsif04/A4-TV-Bridge/releases/latest`) over HTTPS for newer versions. **Google Play builds do not perform external APK self-updates**; updates on Google Play are delivered exclusively through the Google Play Store.

No personal identifiers are attached to these HTTPS requests beyond standard HTTP network headers (such as IP address and app User-Agent) received by those third-party hosts under their own privacy policies.

## 5. Android Permissions Explained

A4 TV Bridge requests only permissions strictly required for its features:

- **`INTERNET`, `ACCESS_NETWORK_STATE`, `ACCESS_WIFI_STATE`, `CHANGE_WIFI_MULTICAST_STATE`:** Required to discover and communicate with your TV over local Wi-Fi/LAN, run local media casting, and perform user-initiated HTTPS release downloads.
- **`BLUETOOTH_SCAN` (`neverForLocation`), `BLUETOOTH_CONNECT`, `BLUETOOTH_ADVERTISE` (Android 12+):** Used exclusively to discover, pair, and operate the Bluetooth HID remote, keyboard, and mouse with nearby TVs/devices. The `neverForLocation` flag ensures Bluetooth scanning is never used to derive physical location.
- **`BLUETOOTH`, `BLUETOOTH_ADMIN`, `ACCESS_COARSE_LOCATION`, `ACCESS_FINE_LOCATION` (Android 8–11 only, `maxSdkVersion="30"`):** Android 11 and earlier require location permission at the OS level to discover nearby Bluetooth devices. A4 TV Bridge never reads, stores, or transmits GPS or physical location coordinates.
- **`POST_NOTIFICATIONS`, `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_DATA_SYNC`:** Used to display ongoing status notifications while maintaining an active TV connection, recording the TV screen, or running a sleep timer.
- **`VIBRATE`, `WAKE_LOCK`, `RECEIVE_BOOT_COMPLETED`:** Used for optional remote haptic feedback, keeping active mirroring/transfer sessions awake, and restoring user-configured scheduled TV routines after device reboot.
- **`REQUEST_INSTALL_PACKAGES` (GitHub / F-Droid direct builds only):** Used solely to let direct-download users install verified updates of A4 TV Bridge. This permission is **completely removed** from Google Play Store builds.

A4 TV Bridge does **not** request broad storage permissions (`READ_EXTERNAL_STORAGE`, `READ_MEDIA_IMAGES`, `READ_MEDIA_VIDEO`), contacts, call logs, SMS, or camera access.

## 6. Children's Privacy

A4 TV Bridge is a general-purpose utility app and does not knowingly collect personal information from anyone, including children under the age of 13 (or the applicable age of digital consent in your jurisdiction).

## 7. Changes to This Policy

If this Privacy Policy is updated in the future, the revised version will be published in the project repository and at the public Privacy Policy URL with an updated effective date.

## 8. Contact

If you have any questions or privacy requests regarding A4 TV Bridge, please contact the developer via GitHub Issues:

- **GitHub Issues:** <https://github.com/RatherAsif04/A4-TV-Bridge/issues>
- **Developer Profile:** <https://github.com/RatherAsif04>
