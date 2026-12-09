package dev.a4tvbridge.independent

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothClass
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothHidDevice
import android.bluetooth.BluetoothHidDeviceAppSdpSettings
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.location.LocationManager
import android.os.Build
import android.os.SystemClock
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

internal const val BT_HID_REPORT_KEYBOARD = 1
internal const val BT_HID_REPORT_CONSUMER = 2
internal const val BT_HID_REPORT_MOUSE = 3

/**
 * Composite Bluetooth HID Report Descriptor combining:
 * - Report ID 1: Standard 8-byte Keyboard (D-Pad arrows, Enter, Backspace, ASCII typing)
 * - Report ID 2: 16-bit Consumer Control (Home, Back, Volume, Mute, Media, Power, Assistant, CH+/CH-)
 * - Report ID 3: Standard 4-byte Relative Mouse (3 buttons + signed 8-bit X/Y + signed 8-bit wheel)
 */
internal val BT_HID_COMPOSITE_DESCRIPTOR = byteArrayOf(
    // --- Report ID 1: Keyboard (8 bytes) ---
    0x05, 0x01,             // Usage Page (Generic Desktop)
    0x09, 0x06,             // Usage (Keyboard)
    0xA1.toByte(), 0x01,    // Collection (Application)
    0x85.toByte(), BT_HID_REPORT_KEYBOARD.toByte(), // Report ID (1)
    0x05, 0x07,             //   Usage Page (Keyboard/Keypad)
    0x19, 0xE0.toByte(),    //   Usage Minimum (Left Control)
    0x29, 0xE7.toByte(),    //   Usage Maximum (Right GUI)
    0x15, 0x00,             //   Logical Minimum (0)
    0x25, 0x01,             //   Logical Maximum (1)
    0x75, 0x01,             //   Report Size (1)
    0x95.toByte(), 0x08,    //   Report Count (8)
    0x81.toByte(), 0x02,    //   Input (Data, Var, Abs) -> Modifiers
    0x95.toByte(), 0x01,    //   Report Count (1)
    0x75, 0x08,             //   Report Size (8)
    0x81.toByte(), 0x01,    //   Input (Const) -> Reserved
    0x05, 0x08,             //   Usage Page (LEDs)
    0x19, 0x01,             //   Usage Minimum (Num Lock)
    0x29, 0x05,             //   Usage Maximum (Kana)
    0x15, 0x00,             //   Logical Minimum (0) -> required for Windows hidparse.sys
    0x25, 0x01,             //   Logical Maximum (1) -> must fit in 1-bit Report Size
    0x95.toByte(), 0x05,    //   Report Count (5)
    0x75, 0x01,             //   Report Size (1)
    0x91.toByte(), 0x02,    //   Output (Data, Var, Abs) -> Keyboard LEDs
    0x95.toByte(), 0x01,    //   Report Count (1)
    0x75, 0x03,             //   Report Size (3)
    0x91.toByte(), 0x01,    //   Output (Const) -> LED Padding
    0x95.toByte(), 0x06,    //   Report Count (6)
    0x75, 0x08,             //   Report Size (8)
    0x15, 0x00,             //   Logical Minimum (0)
    0x25, 0x65,             //   Logical Maximum (101)
    0x05, 0x07,             //   Usage Page (Keyboard/Keypad)
    0x19, 0x00,             //   Usage Minimum (0)
    0x29, 0x65,             //   Usage Maximum (101)
    0x81.toByte(), 0x00,    //   Input (Data, Array) -> 6 Keycodes
    0xC0.toByte(),          // End Collection

    // --- Report ID 2: Consumer Control / TV Remote (2 bytes) ---
    0x05, 0x0C,             // Usage Page (Consumer)
    0x09, 0x01,             // Usage (Consumer Control)
    0xA1.toByte(), 0x01,    // Collection (Application)
    0x85.toByte(), BT_HID_REPORT_CONSUMER.toByte(), // Report ID (2)
    0x19, 0x00,             //   Usage Minimum (0x0000)
    0x2A, 0xFF.toByte(), 0x03, // Usage Maximum (0x03FF)
    0x15, 0x00,             //   Logical Minimum (0)
    0x26, 0xFF.toByte(), 0x03, // Logical Maximum (1023)
    0x75, 0x10,             //   Report Size (16)
    0x95.toByte(), 0x01,    //   Report Count (1)
    0x81.toByte(), 0x00,    //   Input (Data, Array)
    0xC0.toByte(),          // End Collection

    // --- Report ID 3: Standard Relative Mouse + Wheel (4 bytes: buttons, dx, dy, wheel) ---
    0x05, 0x01,             // Usage Page (Generic Desktop)
    0x09, 0x02,             // Usage (Mouse)
    0xA1.toByte(), 0x01,    // Collection (Application)
    0x85.toByte(), BT_HID_REPORT_MOUSE.toByte(), // Report ID (3)
    0x09, 0x01,             //   Usage (Pointer)
    0xA1.toByte(), 0x00,    //   Collection (Physical)
    0x05, 0x09,             //     Usage Page (Button)
    0x19, 0x01,             //     Usage Minimum (Button 1)
    0x29, 0x03,             //     Usage Maximum (Button 3)
    0x15, 0x00,             //     Logical Minimum (0)
    0x25, 0x01,             //     Logical Maximum (1)
    0x95.toByte(), 0x03,    //     Report Count (3)
    0x75, 0x01,             //     Report Size (1)
    0x81.toByte(), 0x02,    //     Input (Data, Var, Abs)
    0x95.toByte(), 0x01,    //     Report Count (1)
    0x75, 0x05,             //     Report Size (5)
    0x81.toByte(), 0x01,    //     Input (Const) -> Padding
    0x05, 0x01,             //     Usage Page (Generic Desktop)
    0x09, 0x30,             //     Usage (X)
    0x09, 0x31,             //     Usage (Y)
    0x09, 0x38,             //     Usage (Wheel)
    0x15, 0x81.toByte(),    //     Logical Minimum (-127)
    0x25, 0x7F,             //     Logical Maximum (127)
    0x75, 0x08,             //     Report Size (8)
    0x95.toByte(), 0x03,    //     Report Count (3)
    0x81.toByte(), 0x06,    //     Input (Data, Var, Rel)
    0xC0.toByte(),          //   End Collection
    0xC0.toByte()           // End Collection
)

internal enum class BtDeviceCategory(val badge: String) {
    TV("TV"),
    PC("PC"),
    MAC("Mac"),
    PHONE_TABLET("Phone / Tablet"),
    OTHER("Device")
}

internal enum class BtHostProfile(val id: String, val label: String, val shortLabel: String) {
    AUTO("auto", "Auto-Detect (Recommended)", "Auto"),
    ANDROID("android", "Android TV / Phone / Tablet", "Android"),
    SMART_TV("smart_tv", "Smart TV (Samsung / LG / Apple TV)", "Smart TV"),
    PC("pc", "PC (Windows / Linux)", "PC"),
    MAC("mac", "Mac (macOS)", "Mac"),
    IOS("ios", "iPhone / iPad (iOS)", "iOS");

    companion object {
        fun fromId(raw: String?): BtHostProfile =
            entries.firstOrNull { it.id.equals(raw, ignoreCase = true) } ?: AUTO
    }
}

internal sealed class BtHidKeyMapping {
    data class Keyboard(val usage: Int, val modifier: Int = 0) : BtHidKeyMapping()
    data class Consumer(val usage16: Int) : BtHidKeyMapping()
}

/**
 * Translates common Android KeyEvent keycodes into native Bluetooth HID keyboard or
 * Consumer Control usages adapted for the target device profile (Android TV/Phone,
 * Samsung/LG/Apple Smart TV, Windows/Linux PC, macOS, or iOS/iPadOS).
 * Returns null for TV-specific specialty keycodes so callers seamlessly fall back to Wi-Fi ADB.
 */
internal fun mapAndroidKeyCodeToBtHid(
    keyCode: Int,
    profile: BtHostProfile = BtHostProfile.ANDROID
): BtHidKeyMapping? {
    val effective = if (profile == BtHostProfile.AUTO) BtHostProfile.ANDROID else profile
    return when (keyCode) {
        // D-Pad & Navigation
        19 -> BtHidKeyMapping.Keyboard(0x52)            // DPAD_UP -> Up Arrow
        20 -> BtHidKeyMapping.Keyboard(0x51)            // DPAD_DOWN -> Down Arrow
        21 -> BtHidKeyMapping.Keyboard(0x50)            // DPAD_LEFT -> Left Arrow
        22 -> BtHidKeyMapping.Keyboard(0x4F)            // DPAD_RIGHT -> Right Arrow
        23, 66 -> BtHidKeyMapping.Keyboard(0x28)        // DPAD_CENTER / ENTER -> Enter
        4 -> when (effective) {
            BtHostProfile.ANDROID -> BtHidKeyMapping.Consumer(0x0224) // AC Back (native Android Back)
            BtHostProfile.SMART_TV,
            BtHostProfile.PC,
            BtHostProfile.MAC,
            BtHostProfile.IOS -> BtHidKeyMapping.Keyboard(0x29)       // Escape (universal Back/Exit on Samsung/LG/Apple TV/PC/Mac/iOS)
            BtHostProfile.AUTO -> BtHidKeyMapping.Consumer(0x0224)
        }
        3 -> when (effective) {
            BtHostProfile.PC -> BtHidKeyMapping.Keyboard(0x00, modifier = 0x08)      // Left GUI (Windows / Super key -> Start / Activities)
            BtHostProfile.MAC -> BtHidKeyMapping.Keyboard(0x2C, modifier = 0x08)     // Cmd + Space (macOS Spotlight)
            else -> BtHidKeyMapping.Consumer(0x0223)                                  // AC Home (Android TV, Android Phone, iOS/iPadOS, Samsung/LG/Apple TV)
        }
        82 -> when (effective) {
            BtHostProfile.SMART_TV -> BtHidKeyMapping.Consumer(0x0040)               // Consumer Menu (Samsung/LG/Smart TV native Menu)
            BtHostProfile.MAC -> BtHidKeyMapping.Consumer(0x029F)                    // AC Desktop Show All Windows (macOS Mission Control)
            BtHostProfile.IOS -> BtHidKeyMapping.Keyboard(0x2B, modifier = 0x08)     // Cmd + Tab (iOS/iPadOS App Switcher)
            else -> BtHidKeyMapping.Keyboard(0x65)                                    // Application / Context Menu (Android & Windows/Linux)
        }
        61 -> BtHidKeyMapping.Keyboard(0x2B)            // TAB
        62 -> BtHidKeyMapping.Keyboard(0x2C)            // SPACE
        67 -> BtHidKeyMapping.Keyboard(0x2A)            // DEL / Backspace
        112 -> BtHidKeyMapping.Keyboard(0x4C)           // FORWARD_DEL -> Delete
        111 -> BtHidKeyMapping.Keyboard(0x29)           // ESCAPE
        92 -> BtHidKeyMapping.Keyboard(0x4B)            // PAGE_UP
        93 -> BtHidKeyMapping.Keyboard(0x4E)            // PAGE_DOWN
        122 -> BtHidKeyMapping.Keyboard(0x4A)           // MOVE_HOME -> Home key
        123 -> BtHidKeyMapping.Keyboard(0x4D)           // MOVE_END -> End key
        // Volume & Media (universal across Android, iOS, Windows, macOS, Linux, Samsung/LG/Apple TV)
        24 -> BtHidKeyMapping.Consumer(0x00E9)          // VOLUME_UP
        25 -> BtHidKeyMapping.Consumer(0x00EA)          // VOLUME_DOWN
        164 -> BtHidKeyMapping.Consumer(0x00E2)         // VOLUME_MUTE
        85 -> BtHidKeyMapping.Consumer(0x00CD)          // MEDIA_PLAY_PAUSE
        126 -> BtHidKeyMapping.Consumer(0x00B0)         // MEDIA_PLAY
        127 -> BtHidKeyMapping.Consumer(0x00B1)         // MEDIA_PAUSE
        86 -> BtHidKeyMapping.Consumer(0x00B7)          // MEDIA_STOP
        87 -> BtHidKeyMapping.Consumer(0x00B5)          // MEDIA_NEXT
        88 -> BtHidKeyMapping.Consumer(0x00B6)          // MEDIA_PREVIOUS
        89 -> BtHidKeyMapping.Consumer(0x00B4)          // MEDIA_REWIND
        90 -> BtHidKeyMapping.Consumer(0x00B3)          // MEDIA_FAST_FORWARD
        // Power, Channels / Page Scroll, Search & Assistant
        26 -> when (effective) {
            BtHostProfile.PC, BtHostProfile.MAC -> BtHidKeyMapping.Consumer(0x0032)  // Sleep (safe & universal on Windows/Linux/macOS)
            else -> BtHidKeyMapping.Consumer(0x0030)                                  // Power / Lock Screen
        }
        166 -> when (effective) {
            BtHostProfile.PC, BtHostProfile.MAC -> BtHidKeyMapping.Keyboard(0x4B)    // Page Up (scroll slides/docs/web on PC/Mac)
            else -> BtHidKeyMapping.Consumer(0x009C)                                  // CHANNEL_UP
        }
        167 -> when (effective) {
            BtHostProfile.PC, BtHostProfile.MAC -> BtHidKeyMapping.Keyboard(0x4E)    // Page Down
            else -> BtHidKeyMapping.Consumer(0x009D)                                  // CHANNEL_DOWN
        }
        84 -> when (effective) {
            BtHostProfile.PC -> BtHidKeyMapping.Keyboard(0x16, modifier = 0x08)      // Win + S (Windows Search)
            BtHostProfile.MAC, BtHostProfile.IOS -> BtHidKeyMapping.Keyboard(0x2C, modifier = 0x08) // Cmd + Space (Spotlight)
            else -> BtHidKeyMapping.Consumer(0x0221)                                  // AC Search
        }
        219, 231 -> when (effective) {
            BtHostProfile.PC -> BtHidKeyMapping.Keyboard(0x16, modifier = 0x08)      // Win + S
            else -> BtHidKeyMapping.Consumer(0x00CF)                                  // Voice Command (Google Assistant / Siri / Smart TV Voice)
        }
        // Number pad 0..9
        7 -> BtHidKeyMapping.Keyboard(0x27)             // 0
        8 -> BtHidKeyMapping.Keyboard(0x1E)             // 1
        9 -> BtHidKeyMapping.Keyboard(0x1F)             // 2
        10 -> BtHidKeyMapping.Keyboard(0x20)            // 3
        11 -> BtHidKeyMapping.Keyboard(0x21)            // 4
        12 -> BtHidKeyMapping.Keyboard(0x22)            // 5
        13 -> BtHidKeyMapping.Keyboard(0x23)            // 6
        14 -> BtHidKeyMapping.Keyboard(0x24)            // 7
        15 -> BtHidKeyMapping.Keyboard(0x25)            // 8
        16 -> BtHidKeyMapping.Keyboard(0x26)            // 9
        else -> null
    }
}

internal data class LiveTextSyncDelta(
    val backspaceCount: Int,
    val insertText: String
) {
    val isEmpty: Boolean get() = backspaceCount <= 0 && insertText.isEmpty()
}

/**
 * Computes the minimal backspace + append delta required to transform [previousSynced]
 * into [currentText] on a remote keyboard field (handling letter-by-letter typing,
 * backspacing, Gboard autocorrect word replacements, swipe-typing, and full clears).
 */
internal fun computeLiveTextSyncDelta(previousSynced: String, currentText: String): LiveTextSyncDelta {
    if (previousSynced == currentText) return LiveTextSyncDelta(0, "")
    val maxPrefix = minOf(previousSynced.length, currentText.length)
    var prefix = 0
    while (prefix < maxPrefix && previousSynced[prefix] == currentText[prefix]) {
        prefix++
    }
    return LiveTextSyncDelta(
        backspaceCount = previousSynced.length - prefix,
        insertText = currentText.substring(prefix)
    )
}

internal fun normalizeAsciiForBtHid(raw: String): String = buildString(raw.length) {
    val cleaned = raw.replace("\r\n", "\n").replace('\r', '\n')
    for (ch in cleaned) {
        when (ch) {
            '\u2018', '\u2019', '\u2032' -> append('\'')
            '\u201C', '\u201D', '\u2033' -> append('"')
            '\u2013', '\u2014', '\u2212' -> append('-')
            '\u2026' -> append("...")
            '\u00A0' -> append(' ')
            else -> append(ch)
        }
    }
}

/**
 * Maps a single printable US-ASCII character to a HID keyboard (usage, modifier) pair.
 * Returns null for non-ASCII / Unicode characters so the caller falls back to Wi-Fi ADB.
 */
internal fun mapAsciiCharToBtHid(ch: Char): BtHidKeyMapping.Keyboard? {
    val shift = 0x02
    return when (ch) {
        in 'a'..'z' -> BtHidKeyMapping.Keyboard(0x04 + (ch - 'a'), 0)
        in 'A'..'Z' -> BtHidKeyMapping.Keyboard(0x04 + (ch - 'A'), shift)
        in '1'..'9' -> BtHidKeyMapping.Keyboard(0x1E + (ch - '1'), 0)
        '0' -> BtHidKeyMapping.Keyboard(0x27, 0)
        ' ' -> BtHidKeyMapping.Keyboard(0x2C, 0)
        '\n' -> BtHidKeyMapping.Keyboard(0x28, 0)
        '\t' -> BtHidKeyMapping.Keyboard(0x2B, 0)
        '-' -> BtHidKeyMapping.Keyboard(0x2D, 0)
        '_' -> BtHidKeyMapping.Keyboard(0x2D, shift)
        '=' -> BtHidKeyMapping.Keyboard(0x2E, 0)
        '+' -> BtHidKeyMapping.Keyboard(0x2E, shift)
        '[' -> BtHidKeyMapping.Keyboard(0x2F, 0)
        '{' -> BtHidKeyMapping.Keyboard(0x2F, shift)
        ']' -> BtHidKeyMapping.Keyboard(0x30, 0)
        '}' -> BtHidKeyMapping.Keyboard(0x30, shift)
        '\\' -> BtHidKeyMapping.Keyboard(0x31, 0)
        '|' -> BtHidKeyMapping.Keyboard(0x31, shift)
        ';' -> BtHidKeyMapping.Keyboard(0x33, 0)
        ':' -> BtHidKeyMapping.Keyboard(0x33, shift)
        '\'' -> BtHidKeyMapping.Keyboard(0x34, 0)
        '"' -> BtHidKeyMapping.Keyboard(0x34, shift)
        '`' -> BtHidKeyMapping.Keyboard(0x35, 0)
        '~' -> BtHidKeyMapping.Keyboard(0x35, shift)
        ',' -> BtHidKeyMapping.Keyboard(0x36, 0)
        '<' -> BtHidKeyMapping.Keyboard(0x36, shift)
        '.' -> BtHidKeyMapping.Keyboard(0x37, 0)
        '>' -> BtHidKeyMapping.Keyboard(0x37, shift)
        '/' -> BtHidKeyMapping.Keyboard(0x38, 0)
        '?' -> BtHidKeyMapping.Keyboard(0x38, shift)
        '!' -> BtHidKeyMapping.Keyboard(0x1E, shift)
        '@' -> BtHidKeyMapping.Keyboard(0x1F, shift)
        '#' -> BtHidKeyMapping.Keyboard(0x20, shift)
        '$' -> BtHidKeyMapping.Keyboard(0x21, shift)
        '%' -> BtHidKeyMapping.Keyboard(0x22, shift)
        '^' -> BtHidKeyMapping.Keyboard(0x23, shift)
        '&' -> BtHidKeyMapping.Keyboard(0x24, shift)
        '*' -> BtHidKeyMapping.Keyboard(0x25, shift)
        '(' -> BtHidKeyMapping.Keyboard(0x26, shift)
        ')' -> BtHidKeyMapping.Keyboard(0x27, shift)
        else -> null
    }
}

internal fun buildBtKeyboardReport(usage: Int, modifier: Int = 0): ByteArray =
    byteArrayOf(modifier.toByte(), 0, usage.toByte(), 0, 0, 0, 0, 0)

internal fun buildBtConsumerReport(usage16: Int): ByteArray =
    byteArrayOf((usage16 and 0xFF).toByte(), ((usage16 shr 8) and 0xFF).toByte())

internal fun buildBtMouseReport(buttons: Int, dx: Int, dy: Int, wheel: Int = 0): ByteArray {
    val safeDx = dx.coerceIn(-127, 127)
    val safeDy = dy.coerceIn(-127, 127)
    val safeWheel = wheel.coerceIn(-127, 127)
    return byteArrayOf(
        (buttons and 0x07).toByte(),
        safeDx.toByte(),
        safeDy.toByte(),
        safeWheel.toByte()
    )
}

internal fun zeroReportForHidId(reportId: Int): ByteArray = when (reportId) {
    BT_HID_REPORT_KEYBOARD -> ByteArray(8)
    BT_HID_REPORT_CONSUMER -> ByteArray(2)
    BT_HID_REPORT_MOUSE -> ByteArray(4)
    else -> ByteArray(8)
}

/**
 * Validates USB HID 1.11 global item invariants strictly enforced by Windows hidparse.sys
 * (e.g., Logical Min/Max must fit inside Report Size bits for every non-constant Input/Output item,
 * and every Collection must be cleanly closed). Returns an empty list when valid.
 */
internal fun validateHidDescriptorForWindows(descriptor: ByteArray): List<String> {
    val errors = mutableListOf<String>()
    var i = 0
    var collectionDepth = 0
    var reportSize = 0
    var reportCount = 0
    var logicalMin = 0
    var logicalMax = 0
    while (i < descriptor.size) {
        val prefix = descriptor[i].toInt() and 0xFF
        val sizeCode = prefix and 0x03
        val dataLen = if (sizeCode == 3) 4 else sizeCode
        val itemType = (prefix shr 2) and 0x03 // 0=Main, 1=Global, 2=Local
        val itemTag = (prefix shr 4) and 0x0F
        if (i + 1 + dataLen > descriptor.size) {
            errors += "Truncated item at byte $i"
            break
        }
        var unsignedVal = 0
        for (b in 0 until dataLen) {
            unsignedVal = unsignedVal or ((descriptor[i + 1 + b].toInt() and 0xFF) shl (8 * b))
        }
        val signedVal = when (dataLen) {
            1 -> descriptor[i + 1].toInt()
            2 -> ((descriptor[i + 2].toInt() shl 8) or (descriptor[i + 1].toInt() and 0xFF))
            else -> unsignedVal
        }
        when (itemType) {
            0 -> when (itemTag) {
                0x0A -> collectionDepth++
                0x0C -> {
                    collectionDepth--
                    if (collectionDepth < 0) errors += "Unmatched End Collection at byte $i"
                }
                0x08, 0x09, 0x0B -> { // Input / Output / Feature
                    val isConst = (unsignedVal and 0x01) != 0
                    if (reportSize <= 0 || reportCount <= 0) {
                        errors += "Invalid ReportSize=$reportSize / ReportCount=$reportCount at byte $i"
                    } else if (!isConst && reportSize < 31) {
                        val isSigned = logicalMin < 0
                        val minAllowed = if (isSigned) -(1 shl (reportSize - 1)) else 0
                        val maxAllowed = if (isSigned) (1 shl (reportSize - 1)) - 1 else (1 shl reportSize) - 1
                        if (logicalMin < minAllowed || logicalMax > maxAllowed || logicalMin > logicalMax) {
                            errors += "Logical range [$logicalMin..$logicalMax] overflows ReportSize=$reportSize at byte $i"
                        }
                    }
                }
            }
            1 -> when (itemTag) {
                0x01 -> logicalMin = signedVal
                0x02 -> logicalMax = if (logicalMin < 0) signedVal else unsignedVal
                0x07 -> reportSize = unsignedVal
                0x09 -> reportCount = unsignedVal
            }
        }
        i += 1 + dataLen
    }
    if (collectionDepth != 0) errors += "Unclosed collections: depth=$collectionDepth"
    return errors
}

internal data class BtPairedHost(
    val name: String,
    val address: String,
    val category: BtDeviceCategory = BtDeviceCategory.OTHER,
    val majorClass: Int = 0
)

internal enum class BtHidConnectionState {
    UNSUPPORTED,
    PERMISSION_NEEDED,
    BLUETOOTH_OFF,
    READY,
    CONNECTING,
    CONNECTED
}

internal data class BtHidStatusSnapshot(
    val state: BtHidConnectionState,
    val hostName: String? = null,
    val hostAddress: String? = null,
    val registered: Boolean = false,
    val lastError: String? = null,
    val needsRepairHint: Boolean = false,
    val hostCategory: BtDeviceCategory = BtDeviceCategory.OTHER,
    val selectedProfile: BtHostProfile = BtHostProfile.AUTO,
    val activeProfile: BtHostProfile = BtHostProfile.ANDROID
)

internal fun isLikelyAudioOnlyBluetoothDevice(name: String, majorClass: Int = 0): Boolean {
    val n = name.lowercase()
    if (listOf(
            "airpods", "buds", "earbud", "earphone", "headphone", "headset",
            "echo ", "echo-", "homepod", "jbl", "bose", "beats", "wh-1000", "wf-1000",
            "soundbar", "speaker", "anker soundcore", "soundcore", "marshall",
            "mi band", "smart band", "watch", "fitbit", "garmin", "amazfit"
        ).any { it in n }
    ) {
        return true
    }
    return majorClass == BluetoothClass.Device.Major.WEARABLE ||
        majorClass == BluetoothClass.Device.Major.HEALTH
}

internal fun isLikelyTvBluetoothName(name: String): Boolean {
    val n = name.lowercase()
    if (isLikelyAudioOnlyBluetoothDevice(n)) return false
    return listOf(
        "tv", "bravia", "shield", "chromecast", "google tv", "fire tv", "firestick",
        "mi box", "mibox", "mi stick", "onn", "tcl", "hisense", "sony",
        "philips", "thomson", "android box", "tv box", "set top", "streamer", "mecool",
        "homatics", "strong", "formuler", "xstream", "jio",
        "webos", "tizen", "apple tv", "appletv", "roku", "vizio", "vidaa",
        "panasonic", "sharp", "toshiba", "skyworth", "haier", "qled", "oled",
        "projector", "xgimi", "nebula", "epson", "benq"
    ).any { it in n } || (n.contains("xiaomi") && (n.contains("box") || n.contains("stick") || n.contains("tv")))
}

internal fun isTvBluetoothMajorClass(majorDeviceClass: Int): Boolean =
    majorDeviceClass == BluetoothClass.Device.Major.AUDIO_VIDEO

internal fun classifyBtHidHostDevice(name: String, majorClass: Int = 0): BtDeviceCategory {
    val n = name.lowercase()
    if (isLikelyAudioOnlyBluetoothDevice(n, majorClass)) return BtDeviceCategory.OTHER
    if (isLikelyTvBluetoothName(n)) return BtDeviceCategory.TV
    if (listOf("macbook", "imac", "mac mini", "mac studio", "mac pro", "macos").any { it in n }) {
        return BtDeviceCategory.MAC
    }
    if (majorClass == BluetoothClass.Device.Major.COMPUTER || listOf(
            "desktop-", "laptop-", "windows", "win10", "win11", "thinkpad", "ideapad",
            "zenbook", "vivobook", "surface", "xps", "latitude", "inspiron", "pavilion",
            "envy", "spectre", "omen", "legion", "predator", "nitro", "alienware",
            "chromebook", "ubuntu", "fedora", "linux", "steamdeck", "steam deck",
            "workstation", "notebook", "computer", "laptop", "pc"
        ).any { it in n }
    ) {
        return BtDeviceCategory.PC
    }
    if (majorClass == BluetoothClass.Device.Major.PHONE || listOf(
            "iphone", "ipad", "galaxy", "pixel", "redmi", "poco", "oneplus",
            "realme", "oppo", "vivo", "iqoo", "nothing phone", "motorola", "moto ",
            "xperia", "huawei", "honor", "infinix", "tecno", "tablet", "phone",
            "xiaomi", "nokia", "samsung"
        ).any { it in n }
    ) {
        // Samsung/LG models with TV hints were already matched by isLikelyTvBluetoothName above
        return BtDeviceCategory.PHONE_TABLET
    }
    if (majorClass == BluetoothClass.Device.Major.AUDIO_VIDEO) return BtDeviceCategory.TV
    return BtDeviceCategory.OTHER
}

internal fun inferBtHostProfile(name: String, majorClass: Int = 0): BtHostProfile {
    val n = name.lowercase()
    val category = classifyBtHidHostDevice(n, majorClass)
    return when {
        listOf("iphone", "ipad").any { it in n } -> BtHostProfile.IOS
        category == BtDeviceCategory.MAC -> BtHostProfile.MAC
        category == BtDeviceCategory.PC -> BtHostProfile.PC
        listOf("apple tv", "appletv", "webos", "tizen", "roku", "vidaa", "vizio", "lg ", "samsung").any { it in n } &&
            !listOf("android", "google tv", "galaxy", "tab").any { it in n } -> BtHostProfile.SMART_TV
        category == BtDeviceCategory.TV || category == BtDeviceCategory.PHONE_TABLET -> BtHostProfile.ANDROID
        else -> BtHostProfile.ANDROID
    }
}

internal data class BtDiscoveredDevice(
    val name: String,
    val address: String,
    val rssi: Int? = null,
    val isTvLikely: Boolean = false,
    val isBonded: Boolean = false,
    val category: BtDeviceCategory = BtDeviceCategory.OTHER,
    val majorClass: Int = 0
)

internal enum class BtPairingVariant {
    PASSKEY_CONFIRMATION,
    PIN_INPUT,
    CONSENT,
    DISPLAY_PASSKEY
}

internal data class BtPairingPrompt(
    val deviceName: String,
    val deviceAddress: String,
    val variant: BtPairingVariant,
    val passkey: String? = null
)

internal data class BtDiscoverySnapshot(
    val scanning: Boolean = false,
    val devices: List<BtDiscoveredDevice> = emptyList(),
    val pairingAddress: String? = null,
    val pairingName: String? = null,
    val pairingPrompt: BtPairingPrompt? = null,
    val statusNote: String? = null
)

internal fun formatBtPasskey(rawKey: Int): String? {
    if (rawKey < 0 || rawKey > 999_999) return null
    return String.format(Locale.US, "%06d", rawKey)
}

internal fun mapBluetoothPairingVariant(rawVariant: Int): BtPairingVariant = when (rawVariant) {
    BluetoothDevice.PAIRING_VARIANT_PIN, 7 -> BtPairingVariant.PIN_INPUT
    BluetoothDevice.PAIRING_VARIANT_PASSKEY_CONFIRMATION -> BtPairingVariant.PASSKEY_CONFIRMATION
    4, 5 -> BtPairingVariant.DISPLAY_PASSKEY
    else -> BtPairingVariant.CONSENT
}

internal fun sortDiscoveredBluetoothDevices(
    devices: List<BtDiscoveredDevice>,
    tvBtAddress: String?,
    tvBtName: String?
): List<BtDiscoveredDevice> {
    val needle = tvBtName?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
    return devices.sortedWith(
        compareByDescending<BtDiscoveredDevice> {
            !tvBtAddress.isNullOrBlank() && it.address.equals(tvBtAddress, ignoreCase = true)
        }.thenByDescending {
            needle != null && (it.name.lowercase().contains(needle) || needle.contains(it.name.lowercase()))
        }.thenByDescending {
            it.isTvLikely
        }.thenByDescending {
            it.name.isNotBlank() && !it.name.equals(it.address, ignoreCase = true)
        }.thenByDescending {
            it.rssi ?: -120
        }.thenBy {
            it.name.lowercase()
        }
    )
}

/**
 * Singleton manager for Android 9+ Bluetooth HID Device mode (Hybrid Dual Connectivity).
 * When paired and connected to an Android TV / Google TV / Fire TV, Remote keys, D-Pad,
 * Keyboard text, and Air Mouse / Touchpad pointer movements route directly over hardware
 * Bluetooth HID (~8–15ms latency) while Wi-Fi ADB handles Apps, Files, Care, Mirror & Shell.
 */
internal object BluetoothHidController {
    private const val PREFS_NAME = "bridge"
    private const val PREF_DUAL_BT_ENABLED = "dual_bt_hid_enabled"
    private const val PREF_LAST_BT_ADDR = "dual_bt_hid_last_address"
    private const val PREF_LAST_BT_NAME = "dual_bt_hid_last_name"
    private const val PREF_HOST_PROFILE_PREFIX = "dual_bt_hid_profile_"
    private const val CONNECT_TIMEOUT_MS = 11_000L
    private const val DISCOVERY_TIMEOUT_MS = 18_000L
    private const val PAIRING_TIMEOUT_MS = 28_000L

    private val lock = ReentrantLock()
    private val callbackExecutor = Executors.newSingleThreadExecutor()
    private val sendExecutor = Executors.newSingleThreadExecutor()
    private val scheduler = Executors.newSingleThreadScheduledExecutor()
    private val listeners = CopyOnWriteArrayList<(BtHidStatusSnapshot) -> Unit>()
    private val discoveryListeners = CopyOnWriteArrayList<(BtDiscoverySnapshot) -> Unit>()
    private val discoveredDevices = ConcurrentHashMap<String, BtDiscoveredDevice>()
    private val discoveryGeneration = AtomicLong(0L)

    @Volatile private var appContext: Context? = null
    @Volatile private var hidProxy: BluetoothHidDevice? = null
    @Volatile private var proxyBindingInFlight = false
    @Volatile private var registrationInFlight = false
    @Volatile private var appRegistered = false
    @Volatile private var suppressAutoConnectUntilMs = 0L
    @Volatile private var connectedDevice: BluetoothDevice? = null
    @Volatile private var connectingAddress: String? = null
    @Volatile private var pendingConnectAddress: String? = null
    @Volatile private var retriedAddress: String? = null
    @Volatile private var activeMouseButtons: Int = 0
    @Volatile private var activeProtocolMode: Byte = BluetoothHidDevice.PROTOCOL_REPORT_MODE
    @Volatile private var lastKeyboardLedByte: Byte = 0
    @Volatile private var mouseClickFreezeUntilMs: Long = 0L
    private val hidReportLock = Any()
    @Volatile private var lastErrorMessage: String? = null
    @Volatile private var needsRepairHint: Boolean = false
    @Volatile private var connectWatchdog: ScheduledFuture<*>? = null
    @Volatile private var discoveryWatchdog: ScheduledFuture<*>? = null
    @Volatile private var discoveryRetryFuture: ScheduledFuture<*>? = null
    @Volatile private var pairingWatchdog: ScheduledFuture<*>? = null
    @Volatile private var bondReceiverRegistered = false
    @Volatile private var scanningNow = false
    @Volatile private var classicDiscoveryStartedReceived = false
    @Volatile private var ignoreDiscoveryFinishedUntilMs = 0L
    @Volatile private var pairingAddress: String? = null
    @Volatile private var pairingName: String? = null
    @Volatile private var activePairingPrompt: BtPairingPrompt? = null
    @Volatile private var discoveryStatusNote: String? = null
    @Volatile private var snapshot: BtHidStatusSnapshot = BtHidStatusSnapshot(BtHidConnectionState.READY)
    @Volatile private var discoverySnapshot: BtDiscoverySnapshot = BtDiscoverySnapshot()

    fun isSupported(): Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.P

    fun hasConnectPermission(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return true
        return context.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED
    }

    fun hasAdvertisePermission(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return true
        return context.checkSelfPermission(Manifest.permission.BLUETOOTH_ADVERTISE) == PackageManager.PERMISSION_GRANTED
    }

    fun hasScanPermission(context: Context): Boolean = when {
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S ->
            context.checkSelfPermission(Manifest.permission.BLUETOOTH_SCAN) == PackageManager.PERMISSION_GRANTED
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q ->
            context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        else ->
            context.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
                context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
    }

    fun requiredRuntimePermissions(): Array<String> =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            arrayOf(
                Manifest.permission.BLUETOOTH_CONNECT,
                Manifest.permission.BLUETOOTH_ADVERTISE,
                Manifest.permission.BLUETOOTH_SCAN
            )
        } else {
            emptyArray()
        }

    fun requiredScanPermissions(): Array<String> = when {
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> arrayOf(
            Manifest.permission.BLUETOOTH_SCAN,
            Manifest.permission.BLUETOOTH_CONNECT,
            Manifest.permission.BLUETOOTH_ADVERTISE
        )
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q -> arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
        else -> arrayOf(Manifest.permission.ACCESS_COARSE_LOCATION)
    }

    fun isDualModeEnabled(context: Context): Boolean =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(PREF_DUAL_BT_ENABLED, true)

    fun setDualModeEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(PREF_DUAL_BT_ENABLED, enabled)
            .apply()
        if (!enabled) {
            clearError()
            disconnectHost()
        } else {
            clearError()
            ensureInitialized(context, autoConnectSaved = true)
        }
        publishStatus(context)
    }

    fun savedHostAddress(context: Context): String? =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(PREF_LAST_BT_ADDR, null)?.takeIf { it.isNotBlank() }

    fun savedHostName(context: Context): String? =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(PREF_LAST_BT_NAME, null)?.takeIf { it.isNotBlank() }

    private fun saveHost(context: Context, name: String, address: String) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(PREF_LAST_BT_ADDR, address)
            .putString(PREF_LAST_BT_NAME, name)
            .apply()
    }

    fun hostProfileFor(context: Context, address: String?): BtHostProfile {
        if (address.isNullOrBlank()) return BtHostProfile.AUTO
        val stored = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(PREF_HOST_PROFILE_PREFIX + address.uppercase(), null)
        return BtHostProfile.fromId(stored)
    }

    fun setHostProfileFor(context: Context, address: String, profile: BtHostProfile) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(PREF_HOST_PROFILE_PREFIX + address.uppercase(), profile.id)
            .apply()
        publishStatus(context)
    }

    @SuppressLint("MissingPermission")
    fun resolvedProfileForConnectedHost(context: Context): BtHostProfile {
        val dev = connectedDevice ?: return BtHostProfile.ANDROID
        val saved = hostProfileFor(context, dev.address)
        if (saved != BtHostProfile.AUTO) return saved
        val label = runCatching { dev.name }.getOrNull()?.takeIf { it.isNotBlank() } ?: dev.address
        val majorClass = runCatching { dev.bluetoothClass?.majorDeviceClass }.getOrNull() ?: 0
        return inferBtHostProfile(label, majorClass)
    }

    fun clearError() {
        lastErrorMessage = null
        needsRepairHint = false
    }

    /**
     * Suppresses background auto-connect to previously saved hosts while the user is actively
     * pairing a new Windows PC, Mac, TV, or Phone (prevents outgoing L2CAP collisions).
     */
    fun enterPairingWindow(durationMs: Long = 150_000L) {
        val until = SystemClock.elapsedRealtime() + durationMs.coerceAtLeast(10_000L)
        if (until > suppressAutoConnectUntilMs) {
            suppressAutoConnectUntilMs = until
        }
        pendingConnectAddress = null
    }

    fun exitPairingWindow() {
        suppressAutoConnectUntilMs = 0L
    }

    fun isInPairingWindow(): Boolean = SystemClock.elapsedRealtime() < suppressAutoConnectUntilMs

    fun addListener(listener: (BtHidStatusSnapshot) -> Unit) {
        listeners.addIfAbsent(listener)
        listener(snapshot)
    }

    fun removeListener(listener: (BtHidStatusSnapshot) -> Unit) {
        listeners.remove(listener)
    }

    fun currentStatus(context: Context? = appContext): BtHidStatusSnapshot {
        if (context != null) return computeSnapshot(context)
        return snapshot
    }

    fun isReadyForFastInput(context: Context): Boolean =
        isDualModeEnabled(context) &&
            connectedDevice != null &&
            hidProxy != null &&
            appRegistered

    private fun bluetoothAdapter(context: Context): BluetoothAdapter? {
        val mgr = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
        return mgr?.adapter
    }

    @SuppressLint("MissingPermission")
    fun pairedHosts(context: Context): List<BtPairedHost> {
        if (!isSupported() || !hasConnectPermission(context)) return emptyList()
        val adapter = bluetoothAdapter(context) ?: return emptyList()
        if (!adapter.isEnabled) return emptyList()
        return runCatching {
            adapter.bondedDevices.orEmpty()
                .map { dev ->
                    val label = runCatching { dev.name }.getOrNull()?.takeIf { it.isNotBlank() } ?: dev.address
                    val majorClass = runCatching { dev.bluetoothClass?.majorDeviceClass }.getOrNull() ?: 0
                    val category = classifyBtHidHostDevice(label, majorClass)
                    BtPairedHost(name = label, address = dev.address, category = category, majorClass = majorClass)
                }
                .sortedBy { it.name.lowercase() }
        }.getOrDefault(emptyList())
    }

    fun addDiscoveryListener(listener: (BtDiscoverySnapshot) -> Unit) {
        discoveryListeners.addIfAbsent(listener)
        listener(discoverySnapshot)
    }

    fun removeDiscoveryListener(listener: (BtDiscoverySnapshot) -> Unit) {
        discoveryListeners.remove(listener)
    }

    fun currentDiscoverySnapshot(): BtDiscoverySnapshot = discoverySnapshot

    fun clearDiscoveryNote() {
        discoveryStatusNote = null
        publishDiscovery()
    }

    fun cancelActivePairing() {
        cancelPairingWatchdog()
        pairingAddress = null
        pairingName = null
        activePairingPrompt = null
        publishDiscovery()
    }

    /**
     * Listens for Bluetooth device discovery results, pairing requests (PIN / 6-digit passkey),
     * bond completion (auto-connecting HID immediately), and Bluetooth radio state changes.
     */
    @SuppressLint("MissingPermission")
    private fun ensureBondReceiverRegistered(app: Context) {
        if (bondReceiverRegistered || !isSupported()) return
        lock.withLock {
            if (bondReceiverRegistered) return
            val receiver = object : BroadcastReceiver() {
                override fun onReceive(context: Context, intent: Intent) {
                    fun extractDevice(): BluetoothDevice? =
                        @Suppress("DEPRECATION")
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                            intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
                        } else {
                            intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)
                        }

                    fun resolveDeviceLabel(device: BluetoothDevice, extraName: String? = null): String {
                        val fromExtra = extraName?.trim().orEmpty()
                        if (fromExtra.isNotEmpty()) return fromExtra
                        val fromName = runCatching { device.name }.getOrNull()?.trim().orEmpty()
                        if (fromName.isNotEmpty()) return fromName
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                            val fromAlias = runCatching { device.alias }.getOrNull()?.trim().orEmpty()
                            if (fromAlias.isNotEmpty()) return fromAlias
                        }
                        return ""
                    }

                    fun recordClassicDevice(device: BluetoothDevice, extraName: String?, rssiVal: Int?) {
                        val addr = device.address ?: return
                        // BluetoothHidDevice is BR/EDR Classic only — ignore pure BLE random-address beacons
                        val devType = runCatching { device.type }.getOrDefault(BluetoothDevice.DEVICE_TYPE_UNKNOWN)
                        if (devType == BluetoothDevice.DEVICE_TYPE_LE) return
                        val bondState = runCatching { device.bondState }.getOrDefault(BluetoothDevice.BOND_NONE)
                        if (bondState == BluetoothDevice.BOND_BONDED) return
                        val rawName = resolveDeviceLabel(device, extraName)
                        val majorClass = runCatching { device.bluetoothClass?.majorDeviceClass }.getOrNull() ?: 0
                        val existing = discoveredDevices[addr]
                        val resolvedName = when {
                            rawName.isNotEmpty() -> rawName
                            existing != null && existing.name.isNotBlank() && !existing.name.equals(addr, ignoreCase = true) -> existing.name
                            else -> addr
                        }
                        val category = classifyBtHidHostDevice(resolvedName, majorClass)
                        val tvLikely = category == BtDeviceCategory.TV || isLikelyTvBluetoothName(resolvedName) || isTvBluetoothMajorClass(majorClass)
                        discoveredDevices[addr] = BtDiscoveredDevice(
                            name = resolvedName,
                            address = addr,
                            rssi = rssiVal ?: existing?.rssi,
                            isTvLikely = tvLikely || (existing?.isTvLikely == true),
                            isBonded = false,
                            category = if (category != BtDeviceCategory.OTHER) category else (existing?.category ?: BtDeviceCategory.OTHER),
                            majorClass = if (majorClass != 0) majorClass else (existing?.majorClass ?: 0)
                        )
                        publishDiscovery()
                    }

                    when (intent.action) {
                        BluetoothDevice.ACTION_FOUND -> {
                            val device = extractDevice() ?: return
                            val extraName = intent.getStringExtra(BluetoothDevice.EXTRA_NAME)
                            val rssiVal = if (intent.hasExtra(BluetoothDevice.EXTRA_RSSI)) {
                                intent.getShortExtra(BluetoothDevice.EXTRA_RSSI, Short.MIN_VALUE)
                                    .takeIf { it != Short.MIN_VALUE }?.toInt()
                            } else {
                                null
                            }
                            recordClassicDevice(device, extraName, rssiVal)
                        }
                        BluetoothDevice.ACTION_NAME_CHANGED -> {
                            val device = extractDevice() ?: return
                            val addr = device.address ?: return
                            if (!scanningNow && !discoveredDevices.containsKey(addr)) return
                            val extraName = intent.getStringExtra(BluetoothDevice.EXTRA_NAME)
                            recordClassicDevice(device, extraName, null)
                        }
                        BluetoothAdapter.ACTION_DISCOVERY_STARTED -> {
                            classicDiscoveryStartedReceived = true
                            ignoreDiscoveryFinishedUntilMs = 0L
                            scanningNow = true
                            discoveryStatusNote = null
                            publishDiscovery()
                        }
                        BluetoothAdapter.ACTION_DISCOVERY_FINISHED -> {
                            // Ignore stale ACTION_DISCOVERY_FINISHED broadcast caused by cancelling a prior scan
                            // right before starting a new discovery session.
                            if (scanningNow && SystemClock.elapsedRealtime() < ignoreDiscoveryFinishedUntilMs) {
                                return
                            }
                            if (!scanningNow) return
                            cancelDiscoveryTimers()
                            scanningNow = false
                            if (discoveredDevices.isEmpty() && pairingAddress == null) {
                                discoveryStatusNote = if (isLocationServiceOff(app)) {
                                    "No devices found while Location is off. Some Xiaomi & Android phones block third-party Bluetooth scan results when Location is off — turn on Location briefly and scan again, or use Phone BT Settings below."
                                } else {
                                    "No unpaired Bluetooth devices found nearby. Open Bluetooth settings / pairing on your TV, PC, Mac, or Phone and scan again."
                                }
                            }
                            publishDiscovery()
                        }
                        BluetoothDevice.ACTION_PAIRING_REQUEST -> {
                            val device = extractDevice() ?: return
                            val addr = device.address ?: return
                            val label = runCatching { device.name }.getOrNull()?.takeIf { it.isNotBlank() }
                                ?: pairingName
                                ?: addr
                            val rawVariant = intent.getIntExtra(BluetoothDevice.EXTRA_PAIRING_VARIANT, -1)
                            val rawKey = intent.getIntExtra(BluetoothDevice.EXTRA_PAIRING_KEY, BluetoothDevice.ERROR)
                            pairingAddress = addr
                            pairingName = label
                            activePairingPrompt = BtPairingPrompt(
                                deviceName = label,
                                deviceAddress = addr,
                                variant = mapBluetoothPairingVariant(rawVariant),
                                passkey = formatBtPasskey(rawKey)
                            )
                            discoveryStatusNote = null
                            publishDiscovery()
                        }
                        BluetoothDevice.ACTION_BOND_STATE_CHANGED -> {
                            val device = extractDevice() ?: return
                            val addr = device.address ?: return
                            val bondState = intent.getIntExtra(BluetoothDevice.EXTRA_BOND_STATE, BluetoothDevice.ERROR)
                            val prevState = intent.getIntExtra(BluetoothDevice.EXTRA_PREVIOUS_BOND_STATE, BluetoothDevice.ERROR)
                            val label = runCatching { device.name }.getOrNull()?.takeIf { it.isNotBlank() }
                                ?: pairingName
                                ?: addr
                            when (bondState) {
                                BluetoothDevice.BOND_BONDING -> {
                                    pairingAddress = addr
                                    pairingName = label
                                    discoveryStatusNote = null
                                    publishDiscovery()
                                }
                                BluetoothDevice.BOND_BONDED -> {
                                    cancelPairingWatchdog()
                                    discoveredDevices.remove(addr)
                                    if (pairingAddress.equals(addr, ignoreCase = true) || activePairingPrompt?.deviceAddress.equals(addr, ignoreCase = true)) {
                                        pairingAddress = null
                                        pairingName = null
                                        activePairingPrompt = null
                                        discoveryStatusNote = null
                                    }
                                    publishDiscovery()
                                    if (prevState == BluetoothDevice.BOND_BONDING) {
                                        clearError()
                                        if (isDualModeEnabled(app) && hasConnectPermission(app)) {
                                            val majorClass = runCatching { device.bluetoothClass?.majorDeviceClass }.getOrNull() ?: 0
                                            val cat = classifyBtHidHostDevice(label, majorClass)
                                            // Windows 11 / macOS run SDP + PnP HID driver install (bthhid.sys) and
                                            // usually initiate the HID L2CAP channel themselves right after bonding.
                                            // Wait long enough for host PnP setup so we never collide with it.
                                            val settleDelayMs = when (cat) {
                                                BtDeviceCategory.PC, BtDeviceCategory.MAC -> 4_800L
                                                BtDeviceCategory.PHONE_TABLET -> 3_000L
                                                else -> 1_600L
                                            }
                                            scheduler.schedule({
                                                val proxy = hidProxy
                                                val alreadyLinked = proxy != null && runCatching {
                                                    proxy.getConnectionState(device) != BluetoothProfile.STATE_DISCONNECTED
                                                }.getOrDefault(false)
                                                if (!alreadyLinked && connectedDevice == null && connectingAddress == null) {
                                                    connectByAddress(app, addr)
                                                }
                                            }, settleDelayMs, TimeUnit.MILLISECONDS)
                                        }
                                    }
                                }
                                BluetoothDevice.BOND_NONE -> {
                                    if (prevState == BluetoothDevice.BOND_BONDING || pairingAddress.equals(addr, ignoreCase = true)) {
                                        cancelPairingWatchdog()
                                        pairingAddress = null
                                        pairingName = null
                                        activePairingPrompt = null
                                        discoveryStatusNote = "Pairing with $label did not finish. Accept the Pair popup on both devices, or tap Guided Pair / Make Discoverable below."
                                        publishDiscovery()
                                    }
                                }
                            }
                            publishStatus(app)
                        }
                        BluetoothAdapter.ACTION_STATE_CHANGED -> {
                            val state = intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, BluetoothAdapter.ERROR)
                            if (state == BluetoothAdapter.STATE_OFF) {
                                discoveryGeneration.incrementAndGet()
                                cancelWatchdog()
                                cancelDiscoveryTimers()
                                cancelPairingWatchdog()
                                exitPairingWindow()
                                proxyBindingInFlight = false
                                registrationInFlight = false
                                connectedDevice = null
                                connectingAddress = null
                                appRegistered = false
                                scanningNow = false
                                ignoreDiscoveryFinishedUntilMs = 0L
                                pairingAddress = null
                                pairingName = null
                                activePairingPrompt = null
                                discoveredDevices.clear()
                                TvConnectionService.stopBluetoothHidKeepAlive(app, disconnectBt = false)
                                publishDiscovery()
                            } else if (state == BluetoothAdapter.STATE_ON && isDualModeEnabled(app)) {
                                ensureInitialized(app, autoConnectSaved = !isInPairingWindow())
                            }
                            publishStatus(app)
                        }
                    }
                }
            }
            val filter = IntentFilter().apply {
                addAction(BluetoothDevice.ACTION_BOND_STATE_CHANGED)
                addAction(BluetoothAdapter.ACTION_STATE_CHANGED)
                addAction(BluetoothDevice.ACTION_FOUND)
                addAction(BluetoothDevice.ACTION_NAME_CHANGED)
                addAction(BluetoothAdapter.ACTION_DISCOVERY_STARTED)
                addAction(BluetoothAdapter.ACTION_DISCOVERY_FINISHED)
                addAction(BluetoothDevice.ACTION_PAIRING_REQUEST)
            }
            runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    app.registerReceiver(receiver, filter, Context.RECEIVER_EXPORTED)
                } else {
                    app.registerReceiver(receiver, filter)
                }
                bondReceiverRegistered = true
            }
        }
    }

    fun isLocationOffForScan(context: Context): Boolean = isLocationServiceOff(context)

    @SuppressLint("MissingPermission")
    fun startDiscovery(context: Context): Boolean {
        val app = context.applicationContext
        appContext = app
        if (!isSupported() || !hasScanPermission(app) || !hasConnectPermission(app)) return false
        val adapter = bluetoothAdapter(app) ?: return false
        if (!adapter.isEnabled) return false

        val gen = discoveryGeneration.incrementAndGet()
        cancelDiscoveryTimers()
        ensureBondReceiverRegistered(app)

        val wasDiscovering = runCatching { adapter.isDiscovering }.getOrDefault(false)
        discoveredDevices.clear()
        discoveryStatusNote = null
        classicDiscoveryStartedReceived = false
        scanningNow = true
        // Protect this scan session from stale ACTION_DISCOVERY_FINISHED fired when cancelling a prior scan.
        ignoreDiscoveryFinishedUntilMs = SystemClock.elapsedRealtime() + 1_300L
        publishDiscovery()

        if (wasDiscovering) {
            runCatching { adapter.cancelDiscovery() }
            discoveryRetryFuture = scheduler.schedule({
                if (!scanningNow || discoveryGeneration.get() != gen) return@schedule
                val started = runCatching { adapter.startDiscovery() }.getOrDefault(false)
                if (!started) {
                    scheduleSecondClassicRetry(app, adapter, gen)
                }
            }, 300L, TimeUnit.MILLISECONDS)
        } else {
            // Start Classic inquiry FIRST (matches Phone Settings and prevents BLE from starving the 2.4GHz radio).
            val classicStarted = runCatching { adapter.startDiscovery() }.getOrDefault(false)
            if (!classicStarted) {
                scheduleSecondClassicRetry(app, adapter, gen)
            } else {
                // Self-healing fallback: if Android never emits ACTION_DISCOVERY_STARTED within 1.1s, retry once.
                discoveryRetryFuture = scheduler.schedule({
                    if (!scanningNow || discoveryGeneration.get() != gen || classicDiscoveryStartedReceived) return@schedule
                    runCatching {
                        if (!adapter.isDiscovering) {
                            adapter.startDiscovery()
                        }
                    }
                }, 1_100L, TimeUnit.MILLISECONDS)
            }
        }

        // Classic Bluetooth (BR/EDR) inquiry ONLY — BluetoothHidDevice cannot connect to BLE random
        // addresses (such as Windows 11 Swift Pair / Phone Link BLE beacons, which cause "Unknown device").
        scheduleDiscoveryWatchdog(app, gen)
        return true
    }

    @SuppressLint("MissingPermission")
    private fun scheduleSecondClassicRetry(app: Context, adapter: BluetoothAdapter, gen: Long) {
        discoveryRetryFuture?.cancel(false)
        discoveryRetryFuture = scheduler.schedule({
            if (!scanningNow || discoveryGeneration.get() != gen) return@schedule
            val retryOk = runCatching { adapter.startDiscovery() }.getOrDefault(false)
            if (!retryOk) {
                cancelDiscoveryTimers()
                scanningNow = false
                val locOff = isLocationServiceOff(app)
                discoveryStatusNote = if (locOff) {
                    "Your phone blocked Bluetooth scanning while Location is turned off. Turn on Location briefly to scan, or tap Make Phone Discoverable below."
                } else {
                    "Could not start Bluetooth scan on this phone. Tap Make Phone Discoverable or Phone BT Settings below to pair."
                }
                publishDiscovery()
            }
        }, 420L, TimeUnit.MILLISECONDS)
    }

    private fun isLocationServiceOff(context: Context): Boolean {
        val lm = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return false
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            !lm.isLocationEnabled
        } else {
            @Suppress("DEPRECATION")
            !lm.isProviderEnabled(LocationManager.GPS_PROVIDER) && !lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER)
        }
    }

    @SuppressLint("MissingPermission")
    fun stopDiscovery(context: Context) {
        val app = context.applicationContext
        discoveryGeneration.incrementAndGet()
        cancelDiscoveryTimers()
        ignoreDiscoveryFinishedUntilMs = 0L
        val adapter = bluetoothAdapter(app)
        if (hasScanPermission(app)) {
            runCatching {
                if (adapter != null && adapter.isDiscovering) {
                    adapter.cancelDiscovery()
                }
            }
        }
        if (scanningNow) {
            scanningNow = false
            publishDiscovery()
        }
    }

    @SuppressLint("MissingPermission")
    fun pairAndConnectDevice(context: Context, address: String, displayName: String? = null): Boolean {
        val app = context.applicationContext
        appContext = app
        if (!isSupported() || !hasConnectPermission(app)) return false
        val adapter = bluetoothAdapter(app) ?: return false
        if (!adapter.isEnabled) return false

        if (!isDualModeEnabled(app)) {
            setDualModeEnabled(app, true)
        }
        stopDiscovery(app)
        clearError()
        enterPairingWindow()
        ensureBondReceiverRegistered(app)

        val device = runCatching { adapter.getRemoteDevice(address.uppercase()) }.getOrNull() ?: return false
        val devType = runCatching { device.type }.getOrDefault(BluetoothDevice.DEVICE_TYPE_UNKNOWN)
        if (devType == BluetoothDevice.DEVICE_TYPE_LE) {
            discoveryStatusNote = "This is a Bluetooth LE beacon and cannot accept a Classic HID Keyboard/Mouse link. Open Bluetooth settings on your TV or PC and pair from there instead."
            publishDiscovery()
            return false
        }
        val label = displayName?.takeIf { it.isNotBlank() }
            ?: runCatching { device.name }.getOrNull()?.takeIf { it.isNotBlank() }
            ?: address

        val bondState = runCatching { device.bondState }.getOrDefault(BluetoothDevice.BOND_NONE)
        if (bondState == BluetoothDevice.BOND_BONDED) {
            cancelActivePairing()
            return connectByAddress(app, device.address, resetRetry = true)
        }

        // Keep foreground priority alive so Android/OxygenOS never unregisters BluetoothHidDevice during system pairing popups.
        TvConnectionService.keepBluetoothHidAlive(
            app,
            "Bluetooth HID Pairing Active",
            "Pairing Keyboard & Mouse with $label"
        )

        pairingAddress = device.address
        pairingName = label
        activePairingPrompt = null
        discoveryStatusNote = null
        schedulePairingWatchdog(label)
        publishDiscovery()

        // Wait for BluetoothHidDevice SDP registration BEFORE calling createBond() so Windows/Mac/TV sees the HID service immediately.
        ensureRegisteredThen(app, timeoutMs = 2_400L) { registered ->
            if (pairingAddress?.equals(device.address, ignoreCase = true) != true) return@ensureRegisteredThen
            if (!registered) {
                cancelPairingWatchdog()
                pairingAddress = null
                pairingName = null
                discoveryStatusNote = "Could not activate Android Bluetooth HID profile before pairing. Tap Reset HID Profile, close any other remote app, and try again."
                publishDiscovery()
                return@ensureRegisteredThen
            }
            val started = runCatching { device.createBond() }.getOrDefault(false)
            if (!started) {
                cancelPairingWatchdog()
                pairingAddress = null
                pairingName = null
                discoveryStatusNote = "Could not start direct pairing with $label. Tap Make Phone Discoverable and pair from your TV/PC's Bluetooth settings instead."
                publishDiscovery()
            }
        }
        return true
    }

    @SuppressLint("MissingPermission")
    fun submitPairingPin(context: Context, address: String, pin: String): Boolean {
        val cleaned = pin.trim()
        if (cleaned.isEmpty()) return false
        val app = context.applicationContext
        if (!isSupported() || !hasConnectPermission(app)) return false
        val adapter = bluetoothAdapter(app) ?: return false
        val device = runCatching { adapter.getRemoteDevice(address.uppercase()) }.getOrNull() ?: return false
        val sent = runCatching { device.setPin(cleaned.toByteArray(Charsets.UTF_8)) }.getOrDefault(false)
        if (sent) {
            val label = pairingName ?: address
            activePairingPrompt = null
            discoveryStatusNote = "PIN sent to $label — finishing pairing…"
            publishDiscovery()
        }
        return sent
    }

    private fun scheduleDiscoveryWatchdog(app: Context, gen: Long) {
        discoveryWatchdog?.cancel(false)
        discoveryWatchdog = scheduler.schedule({
            if (scanningNow && discoveryGeneration.get() == gen) {
                val emptyBeforeStop = discoveredDevices.isEmpty() && pairingAddress == null
                stopDiscovery(app)
                if (emptyBeforeStop) {
                    discoveryStatusNote = if (isLocationServiceOff(app)) {
                        "No devices found while Location is off. Some Xiaomi & Android phones block third-party Bluetooth scan results when Location is off — turn on Location briefly and scan again, or use Phone BT Settings below."
                    } else {
                        "No unpaired Bluetooth devices found nearby. Open Bluetooth pairing / Add accessory on your TV and scan again."
                    }
                    publishDiscovery()
                }
            }
        }, DISCOVERY_TIMEOUT_MS, TimeUnit.MILLISECONDS)
    }

    private fun cancelDiscoveryTimers() {
        discoveryWatchdog?.cancel(false)
        discoveryWatchdog = null
        discoveryRetryFuture?.cancel(false)
        discoveryRetryFuture = null
    }

    private fun schedulePairingWatchdog(label: String) {
        cancelPairingWatchdog()
        pairingWatchdog = scheduler.schedule({
            if (pairingAddress != null) {
                pairingAddress = null
                pairingName = null
                activePairingPrompt = null
                discoveryStatusNote = "Pairing with $label timed out. Make sure your TV is on its Bluetooth pairing screen and accept the Pair prompt."
                publishDiscovery()
            }
        }, PAIRING_TIMEOUT_MS, TimeUnit.MILLISECONDS)
    }

    private fun cancelPairingWatchdog() {
        pairingWatchdog?.cancel(false)
        pairingWatchdog = null
    }

    private fun publishDiscovery() {
        val next = BtDiscoverySnapshot(
            scanning = scanningNow,
            devices = discoveredDevices.values.toList(),
            pairingAddress = pairingAddress,
            pairingName = pairingName,
            pairingPrompt = activePairingPrompt,
            statusNote = discoveryStatusNote
        )
        discoverySnapshot = next
        for (listener in discoveryListeners) {
            runCatching { listener(next) }
        }
    }

    @SuppressLint("MissingPermission")
    fun ensureInitialized(context: Context, autoConnectSaved: Boolean = false) {
        val app = context.applicationContext
        appContext = app
        if (!isSupported()) {
            publishStatus(app)
            return
        }
        if (!hasConnectPermission(app)) {
            publishStatus(app)
            return
        }
        ensureBondReceiverRegistered(app)
        val adapter = bluetoothAdapter(app)
        if (adapter == null || !adapter.isEnabled) {
            publishStatus(app)
            return
        }
        val allowAutoConnect = autoConnectSaved && !isInPairingWindow() && pairingAddress == null
        if (allowAutoConnect && isDualModeEnabled(app) && connectedDevice == null && pendingConnectAddress == null) {
            pendingConnectAddress = savedHostAddress(app)
        }
        val existingProxy = hidProxy
        if (existingProxy != null) {
            syncAlreadyConnectedHost(existingProxy, app)
            if (!appRegistered && !registrationInFlight) {
                registerHidAppLocked(existingProxy, app)
            } else if (appRegistered && pendingConnectAddress != null && connectedDevice == null && !isInPairingWindow()) {
                val target = pendingConnectAddress
                pendingConnectAddress = null
                if (target != null) connectByAddress(app, target)
            }
            publishStatus(app)
            return
        }
        val shouldBind = lock.withLock {
            if (hidProxy != null || proxyBindingInFlight) {
                false
            } else {
                proxyBindingInFlight = true
                true
            }
        }
        if (!shouldBind) {
            publishStatus(app)
            return
        }
        val bindRequested = runCatching {
            adapter.getProfileProxy(app, object : BluetoothProfile.ServiceListener {
                override fun onServiceConnected(profile: Int, proxy: BluetoothProfile) {
                    if (profile != BluetoothProfile.HID_DEVICE) return
                    val hid = proxy as? BluetoothHidDevice ?: return
                    lock.withLock {
                        proxyBindingInFlight = false
                        hidProxy = hid
                    }
                    syncAlreadyConnectedHost(hid, app)
                    registerHidAppLocked(hid, app)
                    publishStatus(app)
                }

                override fun onServiceDisconnected(profile: Int) {
                    if (profile != BluetoothProfile.HID_DEVICE) return
                    cancelWatchdog()
                    lock.withLock {
                        proxyBindingInFlight = false
                        registrationInFlight = false
                        hidProxy = null
                        appRegistered = false
                        connectedDevice = null
                        connectingAddress = null
                    }
                    TvConnectionService.stopBluetoothHidKeepAlive(app, disconnectBt = false)
                    publishStatus(app)
                }
            }, BluetoothProfile.HID_DEVICE)
        }.getOrDefault(false)
        if (!bindRequested) {
            lock.withLock { proxyBindingInFlight = false }
            publishStatus(app)
        }
    }

    /**
     * Cleanly unregisters and re-registers the Android BluetoothHidDevice SDP record in a single
     * non-overlapping cycle. Useful if Android/OxygenOS paused HID registration in the background
     * or another Bluetooth remote app held the HID slot.
     */
    @SuppressLint("MissingPermission")
    fun resetHidProfile(context: Context, onComplete: ((Boolean) -> Unit)? = null) {
        val app = context.applicationContext
        appContext = app
        clearError()
        cancelWatchdog()
        disconnectHost()
        val proxy = hidProxy
        if (proxy != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            lock.withLock {
                if (appRegistered) {
                    runCatching { proxy.unregisterApp() }
                }
                appRegistered = false
                registrationInFlight = false
            }
            publishStatus(app)
            scheduler.schedule({
                ensureRegisteredThen(app, timeoutMs = 2_400L) { ok ->
                    onComplete?.invoke(ok)
                }
            }, 350L, TimeUnit.MILLISECONDS)
        } else {
            lock.withLock {
                proxyBindingInFlight = false
                registrationInFlight = false
                appRegistered = false
            }
            ensureRegisteredThen(app, timeoutMs = 2_400L) { ok ->
                onComplete?.invoke(ok)
            }
        }
    }

    /**
     * Ensures Dual Mode is enabled and waits for Android's BluetoothHidDevice SDP record
     * (Keyboard, Consumer Remote & Mouse) to actually finish registering before entering
     * Discoverable or Direct Pairing mode — passes the real `registered` status to [onReady].
     */
    fun ensureRegisteredThen(context: Context, timeoutMs: Long = 2_000L, onReady: (Boolean) -> Unit) {
        val app = context.applicationContext
        if (!isDualModeEnabled(app)) {
            setDualModeEnabled(app, true)
        }
        ensureInitialized(app, autoConnectSaved = false)
        val mainHandler = android.os.Handler(android.os.Looper.getMainLooper())
        if (appRegistered && hidProxy != null) {
            mainHandler.post { onReady(true) }
            return
        }
        val deadline = SystemClock.elapsedRealtime() + timeoutMs.coerceAtLeast(600L)
        fun poll() {
            val ready = appRegistered && hidProxy != null
            if (ready || SystemClock.elapsedRealtime() >= deadline) {
                mainHandler.post { onReady(ready) }
            } else {
                scheduler.schedule({ poll() }, 100L, TimeUnit.MILLISECONDS)
            }
        }
        scheduler.schedule({ poll() }, 120L, TimeUnit.MILLISECONDS)
    }

    @SuppressLint("MissingPermission")
    private fun syncAlreadyConnectedHost(hid: BluetoothHidDevice, app: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return
        val existing = runCatching {
            hid.getDevicesMatchingConnectionStates(intArrayOf(BluetoothProfile.STATE_CONNECTED))
                .firstOrNull()
        }.getOrNull() ?: return
        connectedDevice = existing
        connectingAddress = null
        cancelWatchdog()
        clearError()
        val devName = runCatching { existing.name }.getOrNull()?.takeIf { it.isNotBlank() } ?: existing.address
        saveHost(app, devName, existing.address)
    }

    @SuppressLint("MissingPermission")
    private fun registerHidAppLocked(hid: BluetoothHidDevice, app: Context, forceReregister: Boolean = false) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return
        lock.withLock {
            if (forceReregister && appRegistered) {
                runCatching { hid.unregisterApp() }
                appRegistered = false
                registrationInFlight = false
            }
            if (appRegistered || registrationInFlight) return
            registrationInFlight = true
            val sdp = BluetoothHidDeviceAppSdpSettings(
                "A4 TV Bridge",
                "Bluetooth Keyboard & Mouse",
                "A4 TV Bridge",
                BluetoothHidDevice.SUBCLASS1_COMBO,
                BT_HID_COMPOSITE_DESCRIPTOR
            )
            // Pass null for inQos/outQos so Android/BlueZ/Windows/macOS/iOS negotiate universally compatible L2CAP parameters.
            val started = runCatching {
                hid.registerApp(sdp, null, null, callbackExecutor, object : BluetoothHidDevice.Callback() {
                    override fun onAppStatusChanged(pluggedDevice: BluetoothDevice?, registered: Boolean) {
                        registrationInFlight = false
                        appRegistered = registered
                        if (!registered) {
                            cancelWatchdog()
                            connectedDevice = null
                            connectingAddress = null
                            activeProtocolMode = BluetoothHidDevice.PROTOCOL_REPORT_MODE
                            if (!isInPairingWindow()) {
                                TvConnectionService.stopBluetoothHidKeepAlive(app, disconnectBt = false)
                            }
                        } else {
                            clearError()
                            syncAlreadyConnectedHost(hid, app)
                            val targetAddr = pendingConnectAddress
                            pendingConnectAddress = null
                            if (!isInPairingWindow()) {
                                if (targetAddr != null && connectedDevice == null) {
                                    connectByAddress(app, targetAddr)
                                } else if (pluggedDevice != null && connectedDevice == null && isDualModeEnabled(app)) {
                                    runCatching { hid.connect(pluggedDevice) }
                                }
                            }
                        }
                        publishStatus(app)
                    }

                    override fun onConnectionStateChanged(device: BluetoothDevice?, state: Int) {
                        when (state) {
                            BluetoothProfile.STATE_CONNECTED -> {
                                cancelWatchdog()
                                exitPairingWindow()
                                connectedDevice = device
                                connectingAddress = null
                                retriedAddress = null
                                activeProtocolMode = BluetoothHidDevice.PROTOCOL_REPORT_MODE
                                clearError()
                                if (device != null) {
                                    val devName = runCatching { device.name }.getOrNull()
                                        ?.takeIf { it.isNotBlank() } ?: device.address
                                    saveHost(app, devName, device.address)
                                    TvConnectionService.keepBluetoothHidAlive(
                                        app,
                                        "Bluetooth Remote Connected",
                                        "$devName · Keyboard, Mouse & Remote live"
                                    )
                                }
                            }
                            BluetoothProfile.STATE_CONNECTING -> {
                                connectingAddress = device?.address
                                clearError()
                            }
                            BluetoothProfile.STATE_DISCONNECTED, BluetoothProfile.STATE_DISCONNECTING -> {
                                val devAddr = device?.address
                                val wasConnectingThis = connectingAddress != null &&
                                    (devAddr == null || connectingAddress.equals(devAddr, ignoreCase = true))
                                if (device == null || connectedDevice?.address == devAddr) {
                                    connectedDevice = null
                                    activeProtocolMode = BluetoothHidDevice.PROTOCOL_REPORT_MODE
                                }
                                if (state == BluetoothProfile.STATE_DISCONNECTED && wasConnectingThis && devAddr != null) {
                                    cancelWatchdog()
                                    connectingAddress = null
                                    // Automatic 1-time retry WITHOUT tearing down the HID SDP record (calling
                                    // unregisterApp mid-handshake causes Windows 11 "Unknown device / Connection failed").
                                    if (!devAddr.equals(retriedAddress, ignoreCase = true)) {
                                        retriedAddress = devAddr
                                        connectingAddress = devAddr
                                        scheduleWatchdog(app, devAddr)
                                        scheduler.schedule({
                                            val proxy = hidProxy
                                            if (proxy != null && connectedDevice == null) {
                                                if (!appRegistered) {
                                                    pendingConnectAddress = devAddr
                                                    registerHidAppLocked(proxy, app, forceReregister = false)
                                                } else {
                                                    connectByAddress(app, devAddr, resetRetry = false)
                                                }
                                            }
                                        }, 1_600L, TimeUnit.MILLISECONDS)
                                    } else {
                                        retriedAddress = null
                                        needsRepairHint = true
                                        lastErrorMessage = "Device declined the Bluetooth HID link. On Windows 11: remove this phone from Windows Bluetooth & Device Manager, unpair the PC in Phone BT Settings, tap Reset HID Profile + Make Phone Discoverable, then add this phone from Windows."
                                    }
                                } else if (connectingAddress == devAddr) {
                                    cancelWatchdog()
                                    connectingAddress = null
                                }
                                if (state == BluetoothProfile.STATE_DISCONNECTED && connectedDevice == null && connectingAddress == null && !isInPairingWindow()) {
                                    TvConnectionService.stopBluetoothHidKeepAlive(app, disconnectBt = false)
                                }
                            }
                        }
                        publishStatus(app)
                    }

                    override fun onGetReport(device: BluetoothDevice?, type: Byte, id: Byte, bufferSize: Int) {
                        if (device == null) return
                        val reportId = id.toInt() and 0xFF
                        val safeId = if (reportId == 0) BT_HID_REPORT_KEYBOARD else reportId
                        val replyId = if (activeProtocolMode == BluetoothHidDevice.PROTOCOL_BOOT_MODE) id else safeId.toByte()
                        runCatching {
                            when (type) {
                                BluetoothHidDevice.REPORT_TYPE_INPUT -> {
                                    val base = if (safeId == BT_HID_REPORT_MOUSE && activeProtocolMode == BluetoothHidDevice.PROTOCOL_BOOT_MODE) {
                                        ByteArray(3)
                                    } else {
                                        zeroReportForHidId(safeId)
                                    }
                                    val payload = if (bufferSize > 0 && base.size > bufferSize) base.copyOf(bufferSize) else base
                                    hid.replyReport(device, type, replyId, payload)
                                }
                                BluetoothHidDevice.REPORT_TYPE_OUTPUT -> {
                                    if (safeId == BT_HID_REPORT_KEYBOARD) {
                                        hid.replyReport(device, type, replyId, byteArrayOf(lastKeyboardLedByte))
                                    } else {
                                        hid.reportError(device, BluetoothHidDevice.ERROR_RSP_INVALID_RPT_ID)
                                    }
                                }
                                else -> {
                                    hid.reportError(device, BluetoothHidDevice.ERROR_RSP_INVALID_RPT_ID)
                                }
                            }
                        }
                    }

                    override fun onSetReport(device: BluetoothDevice?, type: Byte, id: Byte, data: ByteArray?) {
                        if (device == null) return
                        if (type == BluetoothHidDevice.REPORT_TYPE_OUTPUT && (id.toInt() and 0xFF) == BT_HID_REPORT_KEYBOARD && data != null && data.isNotEmpty()) {
                            lastKeyboardLedByte = data[0]
                        }
                        runCatching {
                            hid.reportError(device, BluetoothHidDevice.ERROR_RSP_SUCCESS)
                        }
                    }

                    override fun onSetProtocol(device: BluetoothDevice?, protocol: Byte) {
                        if (device == null) return
                        activeProtocolMode = protocol
                        runCatching {
                            hid.reportError(device, BluetoothHidDevice.ERROR_RSP_SUCCESS)
                        }
                    }

                    override fun onInterruptData(device: BluetoothDevice?, reportId: Byte, data: ByteArray?) {
                        // Host LED status updates (NumLock/CapsLock/ScrollLock) from Windows/macOS/Linux.
                        if ((reportId.toInt() and 0xFF) == BT_HID_REPORT_KEYBOARD && data != null && data.isNotEmpty()) {
                            lastKeyboardLedByte = data[0]
                        }
                    }

                    override fun onVirtualCableUnplug(device: BluetoothDevice?) {
                        if (device == null || connectedDevice?.address == device.address) {
                            cancelWatchdog()
                            connectedDevice = null
                            connectingAddress = null
                            activeProtocolMode = BluetoothHidDevice.PROTOCOL_REPORT_MODE
                            if (!isInPairingWindow()) {
                                TvConnectionService.stopBluetoothHidKeepAlive(app, disconnectBt = false)
                            }
                            publishStatus(app)
                        }
                    }
                })
            }.getOrDefault(false)
            if (!started) {
                registrationInFlight = false
                lastErrorMessage = "Could not register Bluetooth HID profile (another remote app or system power saver may be blocking it). Keep this screen open and tap Reset HID Profile."
                publishStatus(app)
            }
        }
    }

    private fun scheduleWatchdog(app: Context, targetAddress: String) {
        cancelWatchdog()
        connectWatchdog = scheduler.schedule({
            if (connectedDevice == null && connectingAddress.equals(targetAddress, ignoreCase = true)) {
                connectingAddress = null
                pendingConnectAddress = null
                retriedAddress = null
                needsRepairHint = true
                lastErrorMessage = "Connection timed out. Make sure the target TV, PC, or Phone is awake with Bluetooth on — or tap Re-Pair as HID Remote."
                publishStatus(app)
            }
        }, CONNECT_TIMEOUT_MS, TimeUnit.MILLISECONDS)
    }

    private fun cancelWatchdog() {
        connectWatchdog?.cancel(false)
        connectWatchdog = null
    }

    @SuppressLint("MissingPermission")
    fun connectByAddress(context: Context, address: String, resetRetry: Boolean = true): Boolean {
        val app = context.applicationContext
        appContext = app
        if (!isSupported() || !hasConnectPermission(app)) return false
        val adapter = bluetoothAdapter(app) ?: return false
        if (!adapter.isEnabled) return false

        clearError()
        if (resetRetry) retriedAddress = null
        val device = runCatching { adapter.getRemoteDevice(address) }.getOrNull() ?: return false

        val hid = hidProxy
        if (hid == null || !appRegistered) {
            pendingConnectAddress = address
            connectingAddress = address
            scheduleWatchdog(app, address)
            ensureInitialized(app, autoConnectSaved = false)
            publishStatus(app)
            return true
        }

        // If already connected to this exact host, sync immediately
        val currentState = runCatching { hid.getConnectionState(device) }.getOrDefault(BluetoothProfile.STATE_DISCONNECTED)
        if (currentState == BluetoothProfile.STATE_CONNECTED) {
            cancelWatchdog()
            connectedDevice = device
            connectingAddress = null
            val devName = runCatching { device.name }.getOrNull()?.takeIf { it.isNotBlank() } ?: device.address
            saveHost(app, devName, device.address)
            publishStatus(app)
            return true
        }

        connectingAddress = address
        scheduleWatchdog(app, address)
        publishStatus(app)
        return runCatching {
            val ok = hid.connect(device)
            if (!ok) {
                // First attempt returned false — retry cleanly without unregistering an active HID SDP record
                if (!address.equals(retriedAddress, ignoreCase = true)) {
                    retriedAddress = address
                    scheduler.schedule({
                        val proxy = hidProxy
                        if (proxy != null && connectedDevice == null) {
                            if (!appRegistered) {
                                pendingConnectAddress = address
                                registerHidAppLocked(proxy, app, forceReregister = false)
                            } else {
                                connectByAddress(app, address, resetRetry = false)
                            }
                        }
                    }, 900L, TimeUnit.MILLISECONDS)
                    true
                } else {
                    cancelWatchdog()
                    connectingAddress = null
                    needsRepairHint = true
                    lastErrorMessage = "Could not open Bluetooth HID to this device. Remove this phone from that TV/PC's Bluetooth list, unpair it on this phone, then tap Make Phone Discoverable and pair fresh."
                    publishStatus(app)
                    false
                }
            } else {
                true
            }
        }.getOrDefault(false)
    }

    @SuppressLint("MissingPermission")
    fun disconnectHost() {
        cancelWatchdog()
        exitPairingWindow()
        val hid = hidProxy
        val dev = connectedDevice
        connectedDevice = null
        connectingAddress = null
        pendingConnectAddress = null
        retriedAddress = null
        activeMouseButtons = 0
        mouseClickFreezeUntilMs = 0L
        activeProtocolMode = BluetoothHidDevice.PROTOCOL_REPORT_MODE
        if (hid != null && dev != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            runCatching { hid.disconnect(dev) }
        }
        appContext?.let { ctx ->
            TvConnectionService.stopBluetoothHidKeepAlive(ctx, disconnectBt = false)
            publishStatus(ctx)
        }
    }

    /**
     * Dispatches an Android keycode directly over hardware Bluetooth HID (~8-15ms),
     * automatically adapting Back, Home, Menu, Search, Power & Channel keys to the
     * active host profile (Android TV/Phone, Samsung/LG/Apple TV, Windows/Linux PC, Mac, iOS).
     * Returns true if handled via BT HID; returns false if unmapped or disconnected so
     * the caller immediately falls back to Wi-Fi ADB.
     */
    @SuppressLint("MissingPermission")
    private fun sendHidReportSafely(hid: BluetoothHidDevice, dev: BluetoothDevice, reportId: Int, data: ByteArray): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return false
        return synchronized(hidReportLock) {
            runCatching { hid.sendReport(dev, reportId, data) }.getOrDefault(false)
        }
    }

    @SuppressLint("MissingPermission")
    fun trySendAndroidKeyCode(context: Context, keyCode: Int): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return false
        if (!isReadyForFastInput(context)) return false
        val profile = resolvedProfileForConnectedHost(context)
        val mapping = mapAndroidKeyCodeToBtHid(keyCode, profile) ?: return false
        val hid = hidProxy ?: return false
        val dev = connectedDevice ?: return false
        sendExecutor.execute {
            runCatching {
                when (mapping) {
                    is BtHidKeyMapping.Keyboard -> {
                        sendHidReportSafely(hid, dev, BT_HID_REPORT_KEYBOARD, buildBtKeyboardReport(mapping.usage, mapping.modifier))
                        Thread.sleep(16L)
                        sendHidReportSafely(hid, dev, BT_HID_REPORT_KEYBOARD, buildBtKeyboardReport(0, 0))
                    }
                    is BtHidKeyMapping.Consumer -> {
                        sendHidReportSafely(hid, dev, BT_HID_REPORT_CONSUMER, buildBtConsumerReport(mapping.usage16))
                        Thread.sleep(18L)
                        sendHidReportSafely(hid, dev, BT_HID_REPORT_CONSUMER, buildBtConsumerReport(0))
                    }
                }
            }
        }
        return true
    }

    /**
     * Sends a raw USB HID keyboard usage + modifier bitmask (e.g. Ctrl+C, Cmd+V, Alt+Tab, Win+D, Esc)
     * directly over Bluetooth HID for universal PC, Mac, Phone & Smart TV control.
     */
    @SuppressLint("MissingPermission")
    fun trySendHidCombo(context: Context, usage: Int, modifier: Int = 0): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return false
        if (!isReadyForFastInput(context)) return false
        val hid = hidProxy ?: return false
        val dev = connectedDevice ?: return false
        sendExecutor.execute {
            runCatching {
                sendHidReportSafely(hid, dev, BT_HID_REPORT_KEYBOARD, buildBtKeyboardReport(usage, modifier))
                Thread.sleep(20L)
                sendHidReportSafely(hid, dev, BT_HID_REPORT_KEYBOARD, buildBtKeyboardReport(0, 0))
            }
        }
        return true
    }

    /**
     * Sends a raw 16-bit HID Consumer Control usage (e.g. 0x0223 AC Home, 0x0040 Menu, 0x00CF Voice).
     */
    @SuppressLint("MissingPermission")
    fun trySendConsumerUsage(context: Context, usage16: Int): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return false
        if (!isReadyForFastInput(context)) return false
        val hid = hidProxy ?: return false
        val dev = connectedDevice ?: return false
        sendExecutor.execute {
            runCatching {
                sendHidReportSafely(hid, dev, BT_HID_REPORT_CONSUMER, buildBtConsumerReport(usage16))
                Thread.sleep(20L)
                sendHidReportSafely(hid, dev, BT_HID_REPORT_CONSUMER, buildBtConsumerReport(0))
            }
        }
        return true
    }

    /**
     * Types printable ASCII text straight over Bluetooth HID keyboard reports.
     * Normalizes curly quotes/dashes/newlines for reliable cross-device typing on PCs, Phones & TVs.
     * Returns false for non-ASCII strings so Wi-Fi ADB handles Unicode/emojis when available.
     */
    @SuppressLint("MissingPermission")
    fun trySendAsciiText(context: Context, text: String): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return false
        if (!isReadyForFastInput(context) || text.isEmpty()) return false
        val normalized = normalizeAsciiForBtHid(text)
        val mapped = normalized.map { mapAsciiCharToBtHid(it) ?: return false }
        val hid = hidProxy ?: return false
        val dev = connectedDevice ?: return false
        sendExecutor.execute {
            runCatching {
                for (k in mapped) {
                    sendHidReportSafely(hid, dev, BT_HID_REPORT_KEYBOARD, buildBtKeyboardReport(k.usage, k.modifier))
                    Thread.sleep(12L)
                    sendHidReportSafely(hid, dev, BT_HID_REPORT_KEYBOARD, buildBtKeyboardReport(0, 0))
                    Thread.sleep(10L)
                }
            }
        }
        return true
    }

    /**
     * Atomically sends [backspaceCount] Backspace keystrokes followed by [insertText] (and optional Enter)
     * in strict FIFO order on the single-threaded HID send executor so live phone-to-device typing,
     * backspacing, and autocorrect replacements stay 100% synchronized.
     */
    @SuppressLint("MissingPermission")
    fun trySendLiveTextDelta(
        context: Context,
        backspaceCount: Int,
        insertText: String,
        pressEnterAfter: Boolean = false
    ): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return false
        if (!isReadyForFastInput(context)) return false
        val safeDel = backspaceCount.coerceAtLeast(0)
        if (safeDel == 0 && insertText.isEmpty() && !pressEnterAfter) return true
        val normalized = if (insertText.isEmpty()) "" else normalizeAsciiForBtHid(insertText)
        val mapped = if (normalized.isEmpty()) emptyList() else normalized.map { mapAsciiCharToBtHid(it) ?: return false }
        val hid = hidProxy ?: return false
        val dev = connectedDevice ?: return false
        sendExecutor.execute {
            runCatching {
                repeat(safeDel) {
                    sendHidReportSafely(hid, dev, BT_HID_REPORT_KEYBOARD, buildBtKeyboardReport(0x2A, 0))
                    Thread.sleep(9L)
                    sendHidReportSafely(hid, dev, BT_HID_REPORT_KEYBOARD, buildBtKeyboardReport(0, 0))
                    Thread.sleep(8L)
                }
                for (k in mapped) {
                    sendHidReportSafely(hid, dev, BT_HID_REPORT_KEYBOARD, buildBtKeyboardReport(k.usage, k.modifier))
                    Thread.sleep(11L)
                    sendHidReportSafely(hid, dev, BT_HID_REPORT_KEYBOARD, buildBtKeyboardReport(0, 0))
                    Thread.sleep(9L)
                }
                if (pressEnterAfter) {
                    sendHidReportSafely(hid, dev, BT_HID_REPORT_KEYBOARD, buildBtKeyboardReport(0x28, 0))
                    Thread.sleep(16L)
                    sendHidReportSafely(hid, dev, BT_HID_REPORT_KEYBOARD, buildBtKeyboardReport(0, 0))
                }
            }
        }
        return true
    }

    /**
     * Sends Select All + Backspace (Cmd+A on Mac/iOS, Ctrl+A on Windows/Linux/Android/Smart TV)
     * to cleanly wipe any pre-existing text inside the connected device's focused input field.
     */
    @SuppressLint("MissingPermission")
    fun trySendSelectAllAndDelete(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return false
        if (!isReadyForFastInput(context)) return false
        val hid = hidProxy ?: return false
        val dev = connectedDevice ?: return false
        val profile = resolvedProfileForConnectedHost(context)
        val selectMod = if (profile == BtHostProfile.MAC || profile == BtHostProfile.IOS) 0x08 else 0x01
        sendExecutor.execute {
            runCatching {
                // Select All (Ctrl+A / Cmd+A -> usage 0x04 = 'a')
                sendHidReportSafely(hid, dev, BT_HID_REPORT_KEYBOARD, buildBtKeyboardReport(0x04, selectMod))
                Thread.sleep(24L)
                sendHidReportSafely(hid, dev, BT_HID_REPORT_KEYBOARD, buildBtKeyboardReport(0, 0))
                Thread.sleep(36L)
                // Backspace (0x2A)
                sendHidReportSafely(hid, dev, BT_HID_REPORT_KEYBOARD, buildBtKeyboardReport(0x2A, 0))
                Thread.sleep(18L)
                sendHidReportSafely(hid, dev, BT_HID_REPORT_KEYBOARD, buildBtKeyboardReport(0, 0))
            }
        }
        return true
    }

    private fun buildMousePayload(buttons: Int, dx: Int, dy: Int, wheel: Int): ByteArray {
        val full = buildBtMouseReport(buttons, dx, dy, wheel)
        return if (activeProtocolMode == BluetoothHidDevice.PROTOCOL_BOOT_MODE) {
            byteArrayOf(full[0], full[1], full[2])
        } else {
            full
        }
    }

    @SuppressLint("MissingPermission")
    fun sendMouseMove(dx: Int, dy: Int): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return false
        if (!appRegistered) return false
        if (dx == 0 && dy == 0) return true
        // Suppress micro gyro tremors during a short tap-click so Windows/macOS/Phones register crisp clicks, not drags
        if (SystemClock.elapsedRealtime() < mouseClickFreezeUntilMs) return true
        val hid = hidProxy ?: return false
        val dev = connectedDevice ?: return false
        var remX = dx
        var remY = dy
        var allOk = true
        var guard = 0
        while ((remX != 0 || remY != 0) && guard < 24) {
            val stepX = remX.coerceIn(-127, 127)
            val stepY = remY.coerceIn(-127, 127)
            remX -= stepX
            remY -= stepY
            val buttons = synchronized(hidReportLock) { activeMouseButtons }
            val ok = sendHidReportSafely(hid, dev, BT_HID_REPORT_MOUSE, buildMousePayload(buttons, stepX, stepY, 0))
            if (!ok) {
                allOk = false
                break
            }
            guard++
        }
        return allOk
    }

    @SuppressLint("MissingPermission")
    fun sendMouseWheel(wheelSteps: Int): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return false
        if (!appRegistered) return false
        if (wheelSteps == 0) return true
        val hid = hidProxy ?: return false
        val dev = connectedDevice ?: return false
        val buttons = synchronized(hidReportLock) { activeMouseButtons }
        return sendHidReportSafely(hid, dev, BT_HID_REPORT_MOUSE, buildMousePayload(buttons, 0, 0, wheelSteps))
    }

    @SuppressLint("MissingPermission")
    fun sendMouseClick(buttonMask: Int, holdMs: Long = 45L): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return false
        if (!appRegistered) return false
        val hid = hidProxy ?: return false
        val dev = connectedDevice ?: return false
        val mask = buttonMask and 0x07
        if (holdMs in 1L..120L) {
            mouseClickFreezeUntilMs = SystemClock.elapsedRealtime() + holdMs + 30L
        }
        return runCatching {
            val downOk = synchronized(hidReportLock) {
                activeMouseButtons = activeMouseButtons or mask
                runCatching {
                    hid.sendReport(dev, BT_HID_REPORT_MOUSE, buildMousePayload(activeMouseButtons, 0, 0, 0))
                }.getOrDefault(false)
            }
            if (holdMs > 0L) Thread.sleep(holdMs)
            val upOk = synchronized(hidReportLock) {
                activeMouseButtons = activeMouseButtons and mask.inv()
                runCatching {
                    hid.sendReport(dev, BT_HID_REPORT_MOUSE, buildMousePayload(activeMouseButtons, 0, 0, 0))
                }.getOrDefault(false)
            }
            downOk || upOk
        }.getOrDefault(false)
    }

    fun nudgeMouseCursor(): Boolean {
        val a = sendMouseMove(2, 0)
        val b = sendMouseMove(-2, 0)
        return a && b
    }

    fun recenterMouseCursor(screenWidth: Int, screenHeight: Int): Boolean {
        val w = screenWidth.coerceAtLeast(320)
        val h = screenHeight.coerceAtLeast(240)
        if (!sendMouseMove(-w, -h)) return false
        sendMouseMove(-w, -h)
        val steps = 8
        val stepX = (w / 2) / steps
        val stepY = (h / 2) / steps
        repeat(steps) {
            if (!sendMouseMove(stepX, stepY)) return false
            Thread.sleep(8L)
        }
        return true
    }

    @SuppressLint("MissingPermission")
    private fun computeSnapshot(context: Context): BtHidStatusSnapshot {
        if (!isSupported()) return BtHidStatusSnapshot(BtHidConnectionState.UNSUPPORTED)
        if (!hasConnectPermission(context)) return BtHidStatusSnapshot(BtHidConnectionState.PERMISSION_NEEDED)
        val adapter = bluetoothAdapter(context)
        if (adapter == null || !adapter.isEnabled) return BtHidStatusSnapshot(BtHidConnectionState.BLUETOOTH_OFF)
        val dev = connectedDevice
        if (dev != null) {
            val label = runCatching { dev.name }.getOrNull()?.takeIf { it.isNotBlank() } ?: dev.address
            val majorClass = runCatching { dev.bluetoothClass?.majorDeviceClass }.getOrNull() ?: 0
            val cat = classifyBtHidHostDevice(label, majorClass)
            val selected = hostProfileFor(context, dev.address)
            val active = if (selected == BtHostProfile.AUTO) inferBtHostProfile(label, majorClass) else selected
            return BtHidStatusSnapshot(
                state = BtHidConnectionState.CONNECTED,
                hostName = label,
                hostAddress = dev.address,
                registered = appRegistered,
                hostCategory = cat,
                selectedProfile = selected,
                activeProfile = active
            )
        }
        val pending = connectingAddress
        if (pending != null) {
            return BtHidStatusSnapshot(
                state = BtHidConnectionState.CONNECTING,
                hostAddress = pending,
                registered = appRegistered
            )
        }
        return BtHidStatusSnapshot(
            state = BtHidConnectionState.READY,
            registered = appRegistered,
            lastError = lastErrorMessage,
            needsRepairHint = needsRepairHint
        )
    }

    private fun publishStatus(context: Context) {
        val prev = snapshot
        val next = computeSnapshot(context)
        snapshot = next
        for (listener in listeners) {
            runCatching { listener(next) }
        }
        if (prev.state != next.state || prev.hostAddress != next.hostAddress) {
            TvRemoteWidgetProvider.refreshAll(context.applicationContext)
        }
    }
}
