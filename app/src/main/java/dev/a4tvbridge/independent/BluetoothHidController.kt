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
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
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

internal sealed class BtHidKeyMapping {
    data class Keyboard(val usage: Int, val modifier: Int = 0) : BtHidKeyMapping()
    data class Consumer(val usage16: Int) : BtHidKeyMapping()
}

/**
 * Translates common Android KeyEvent keycodes into native Bluetooth HID keyboard or
 * Consumer Control usages. Returns null for TV-specific specialty keycodes so callers
 * seamlessly fall back to Wi-Fi ADB.
 */
internal fun mapAndroidKeyCodeToBtHid(keyCode: Int): BtHidKeyMapping? = when (keyCode) {
    // D-Pad & Navigation
    19 -> BtHidKeyMapping.Keyboard(0x52)            // DPAD_UP -> Up Arrow
    20 -> BtHidKeyMapping.Keyboard(0x51)            // DPAD_DOWN -> Down Arrow
    21 -> BtHidKeyMapping.Keyboard(0x50)            // DPAD_LEFT -> Left Arrow
    22 -> BtHidKeyMapping.Keyboard(0x4F)            // DPAD_RIGHT -> Right Arrow
    23, 66 -> BtHidKeyMapping.Keyboard(0x28)        // DPAD_CENTER / ENTER -> Enter
    4 -> BtHidKeyMapping.Consumer(0x0224)           // BACK -> AC Back
    3 -> BtHidKeyMapping.Consumer(0x0223)           // HOME -> AC Home
    82 -> BtHidKeyMapping.Keyboard(0x65)            // MENU -> Application / Menu
    61 -> BtHidKeyMapping.Keyboard(0x2B)            // TAB
    62 -> BtHidKeyMapping.Keyboard(0x2C)            // SPACE
    67 -> BtHidKeyMapping.Keyboard(0x2A)            // DEL / Backspace
    111 -> BtHidKeyMapping.Keyboard(0x29)           // ESCAPE
    // Volume & Media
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
    // Power, Channels, Search & Assistant
    26 -> BtHidKeyMapping.Consumer(0x0030)          // POWER
    166 -> BtHidKeyMapping.Consumer(0x009C)         // CHANNEL_UP
    167 -> BtHidKeyMapping.Consumer(0x009D)         // CHANNEL_DOWN
    84 -> BtHidKeyMapping.Consumer(0x0221)          // SEARCH -> AC Search
    219, 231 -> BtHidKeyMapping.Consumer(0x00CF)    // ASSIST / VOICE_ASSIST -> Voice Command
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

internal data class BtPairedHost(
    val name: String,
    val address: String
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
    val needsRepairHint: Boolean = false
)

internal fun isLikelyTvBluetoothName(name: String): Boolean {
    val n = name.lowercase()
    return listOf(
        "tv", "bravia", "shield", "chromecast", "google tv", "fire tv", "firestick",
        "mi box", "mibox", "mi stick", "onn", "xiaomi", "tcl", "hisense", "sony",
        "philips", "thomson", "android box", "tv box", "set top", "streamer", "mecool",
        "homatics", "nokia", "strong", "formuler", "xstream", "jio"
    ).any { it in n }
}

internal fun isTvBluetoothMajorClass(majorDeviceClass: Int): Boolean =
    majorDeviceClass == BluetoothClass.Device.Major.AUDIO_VIDEO

internal data class BtDiscoveredDevice(
    val name: String,
    val address: String,
    val rssi: Int? = null,
    val isTvLikely: Boolean = false,
    val isBonded: Boolean = false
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
    private const val CONNECT_TIMEOUT_MS = 9_000L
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
    @Volatile private var appRegistered = false
    @Volatile private var connectedDevice: BluetoothDevice? = null
    @Volatile private var connectingAddress: String? = null
    @Volatile private var pendingConnectAddress: String? = null
    @Volatile private var retriedAddress: String? = null
    @Volatile private var activeMouseButtons: Int = 0
    @Volatile private var lastErrorMessage: String? = null
    @Volatile private var needsRepairHint: Boolean = false
    @Volatile private var connectWatchdog: ScheduledFuture<*>? = null
    @Volatile private var discoveryWatchdog: ScheduledFuture<*>? = null
    @Volatile private var discoveryRetryFuture: ScheduledFuture<*>? = null
    @Volatile private var bleStartFuture: ScheduledFuture<*>? = null
    @Volatile private var pairingWatchdog: ScheduledFuture<*>? = null
    @Volatile private var bondReceiverRegistered = false
    @Volatile private var scanningNow = false
    @Volatile private var classicDiscoveryStartedReceived = false
    @Volatile private var ignoreDiscoveryFinishedUntilMs = 0L
    @Volatile private var activeBleCallback: ScanCallback? = null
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

    fun clearError() {
        lastErrorMessage = null
        needsRepairHint = false
    }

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
                    BtPairedHost(name = label, address = dev.address)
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
                        val tvLikely = isLikelyTvBluetoothName(resolvedName) || isTvBluetoothMajorClass(majorClass)
                        discoveredDevices[addr] = BtDiscoveredDevice(
                            name = resolvedName,
                            address = addr,
                            rssi = rssiVal ?: existing?.rssi,
                            isTvLikely = tvLikely || (existing?.isTvLikely == true),
                            isBonded = false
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
                            stopBleScanLocked(bluetoothAdapter(app))
                            scanningNow = false
                            if (discoveredDevices.isEmpty() && pairingAddress == null) {
                                discoveryStatusNote = if (isLocationServiceOff(app)) {
                                    "No devices found while Location is off. Some Xiaomi & Android phones block third-party Bluetooth scan results when Location is off — turn on Location briefly and scan again, or use Phone BT Settings below."
                                } else {
                                    "No unpaired Bluetooth devices found nearby. Open Bluetooth pairing / Add accessory on your TV and scan again."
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
                                            // Brief delay lets Android TV finish SDP service discovery before HID L2CAP connect
                                            scheduler.schedule({
                                                if (connectedDevice == null) {
                                                    connectByAddress(app, addr)
                                                }
                                            }, 750L, TimeUnit.MILLISECONDS)
                                        }
                                    }
                                }
                                BluetoothDevice.BOND_NONE -> {
                                    if (prevState == BluetoothDevice.BOND_BONDING || pairingAddress.equals(addr, ignoreCase = true)) {
                                        cancelPairingWatchdog()
                                        pairingAddress = null
                                        pairingName = null
                                        activePairingPrompt = null
                                        discoveryStatusNote = "Pairing with $label did not finish. Accept the Pair popup on both phone & TV, or try Guided TV Pair."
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
                                connectedDevice = null
                                connectingAddress = null
                                appRegistered = false
                                scanningNow = false
                                ignoreDiscoveryFinishedUntilMs = 0L
                                pairingAddress = null
                                pairingName = null
                                activePairingPrompt = null
                                discoveredDevices.clear()
                                publishDiscovery()
                            } else if (state == BluetoothAdapter.STATE_ON && isDualModeEnabled(app)) {
                                ensureInitialized(app, autoConnectSaved = true)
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
        stopBleScanLocked(adapter)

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

        // Start lightweight balanced BLE scan slightly after Classic inquiry begins so dual-mode / BLE TVs
        // are also picked up without starving Classic inquiry on Xiaomi / Qualcomm stacks.
        bleStartFuture = scheduler.schedule({
            if (!scanningNow || discoveryGeneration.get() != gen) return@schedule
            startBleScanLocked(adapter)
        }, 650L, TimeUnit.MILLISECONDS)

        scheduleDiscoveryWatchdog(app, gen)
        return true
    }

    @SuppressLint("MissingPermission")
    private fun scheduleSecondClassicRetry(app: Context, adapter: BluetoothAdapter, gen: Long) {
        discoveryRetryFuture?.cancel(false)
        discoveryRetryFuture = scheduler.schedule({
            if (!scanningNow || discoveryGeneration.get() != gen) return@schedule
            val retryOk = runCatching { adapter.startDiscovery() }.getOrDefault(false)
            if (!retryOk && activeBleCallback == null) {
                val bleFallback = startBleScanLocked(adapter)
                if (!bleFallback) {
                    cancelDiscoveryTimers()
                    scanningNow = false
                    val locOff = isLocationServiceOff(app)
                    discoveryStatusNote = if (locOff) {
                        "Your phone blocked Bluetooth scanning while Location is turned off. Turn on Location briefly to scan, or tap Phone BT Settings below."
                    } else {
                        "Could not start Bluetooth scan on this phone. Tap Guided TV Pair or Phone BT Settings below to pair."
                    }
                    publishDiscovery()
                }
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
    private fun startBleScanLocked(adapter: BluetoothAdapter): Boolean {
        val scanner = runCatching { adapter.bluetoothLeScanner }.getOrNull() ?: return false
        fun handleBleResult(result: ScanResult) {
            if (!scanningNow) return
            val dev = result.device ?: return
            val addr = dev.address ?: return
            val bondState = runCatching { dev.bondState }.getOrDefault(BluetoothDevice.BOND_NONE)
            if (bondState == BluetoothDevice.BOND_BONDED) return
            val devName = runCatching { dev.name }.getOrNull()?.trim().orEmpty()
            val aliasName = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                runCatching { dev.alias }.getOrNull()?.trim().orEmpty()
            } else {
                ""
            }
            val recName = result.scanRecord?.deviceName?.trim().orEmpty()
            val chosenName = when {
                devName.isNotEmpty() -> devName
                recName.isNotEmpty() -> recName
                aliasName.isNotEmpty() -> aliasName
                else -> return // Skip anonymous BLE beacons so only real identifiable devices appear
            }
            val existing = discoveredDevices[addr]
            val tvLikely = isLikelyTvBluetoothName(chosenName) ||
                isTvBluetoothMajorClass(runCatching { dev.bluetoothClass?.majorDeviceClass }.getOrNull() ?: 0)
            discoveredDevices[addr] = BtDiscoveredDevice(
                name = chosenName,
                address = addr,
                rssi = result.rssi,
                isTvLikely = tvLikely || (existing?.isTvLikely == true),
                isBonded = false
            )
            publishDiscovery()
        }
        val cb = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                handleBleResult(result)
            }

            override fun onBatchScanResults(results: MutableList<ScanResult>) {
                for (r in results) handleBleResult(r)
            }

            override fun onScanFailed(errorCode: Int) {
                activeBleCallback = null
            }
        }
        return runCatching {
            val settings = ScanSettings.Builder()
                .setScanMode(ScanSettings.SCAN_MODE_BALANCED)
                .build()
            scanner.startScan(null, settings, cb)
            activeBleCallback = cb
            true
        }.getOrDefault(false)
    }

    @SuppressLint("MissingPermission")
    private fun stopBleScanLocked(adapter: BluetoothAdapter?) {
        val cb = activeBleCallback ?: return
        activeBleCallback = null
        runCatching { adapter?.bluetoothLeScanner?.stopScan(cb) }
    }

    @SuppressLint("MissingPermission")
    fun stopDiscovery(context: Context) {
        val app = context.applicationContext
        discoveryGeneration.incrementAndGet()
        cancelDiscoveryTimers()
        ignoreDiscoveryFinishedUntilMs = 0L
        val adapter = bluetoothAdapter(app)
        if (hasScanPermission(app)) {
            stopBleScanLocked(adapter)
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
        ensureInitialized(app, autoConnectSaved = false)
        ensureBondReceiverRegistered(app)

        val device = runCatching { adapter.getRemoteDevice(address.uppercase()) }.getOrNull() ?: return false
        val label = displayName?.takeIf { it.isNotBlank() }
            ?: runCatching { device.name }.getOrNull()?.takeIf { it.isNotBlank() }
            ?: address

        val bondState = runCatching { device.bondState }.getOrDefault(BluetoothDevice.BOND_NONE)
        if (bondState == BluetoothDevice.BOND_BONDED) {
            cancelActivePairing()
            return connectByAddress(app, device.address, resetRetry = true)
        }

        pairingAddress = device.address
        pairingName = label
        activePairingPrompt = null
        discoveryStatusNote = null
        schedulePairingWatchdog(label)
        publishDiscovery()

        val started = runCatching { device.createBond() }.getOrDefault(false)
        if (!started) {
            cancelPairingWatchdog()
            pairingAddress = null
            pairingName = null
            discoveryStatusNote = "Could not start direct pairing with $label. Open TV Bluetooth pairing and try again."
            publishDiscovery()
        }
        return started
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
        bleStartFuture?.cancel(false)
        bleStartFuture = null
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
        if (autoConnectSaved && isDualModeEnabled(app) && connectedDevice == null && pendingConnectAddress == null) {
            pendingConnectAddress = savedHostAddress(app)
        }
        val existingProxy = hidProxy
        if (existingProxy != null) {
            syncAlreadyConnectedHost(existingProxy, app)
            if (!appRegistered) {
                registerHidAppLocked(existingProxy, app)
            } else if (pendingConnectAddress != null && connectedDevice == null) {
                val target = pendingConnectAddress
                pendingConnectAddress = null
                if (target != null) connectByAddress(app, target)
            }
            publishStatus(app)
            return
        }
        runCatching {
            adapter.getProfileProxy(app, object : BluetoothProfile.ServiceListener {
                override fun onServiceConnected(profile: Int, proxy: BluetoothProfile) {
                    if (profile != BluetoothProfile.HID_DEVICE) return
                    val hid = proxy as? BluetoothHidDevice ?: return
                    hidProxy = hid
                    syncAlreadyConnectedHost(hid, app)
                    registerHidAppLocked(hid, app)
                    publishStatus(app)
                }

                override fun onServiceDisconnected(profile: Int) {
                    if (profile != BluetoothProfile.HID_DEVICE) return
                    cancelWatchdog()
                    hidProxy = null
                    appRegistered = false
                    connectedDevice = null
                    connectingAddress = null
                    publishStatus(app)
                }
            }, BluetoothProfile.HID_DEVICE)
        }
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
            }
            if (appRegistered) return
            val sdp = BluetoothHidDeviceAppSdpSettings(
                "A4 TV Bridge Remote",
                "Hybrid Bluetooth TV Remote & Air Mouse",
                "A4 TV Bridge",
                BluetoothHidDevice.SUBCLASS1_COMBO,
                BT_HID_COMPOSITE_DESCRIPTOR
            )
            // Pass null for inQos/outQos so Android/BlueZ negotiates universally compatible L2CAP parameters
            // across Xiaomi/MIUI/HyperOS, Samsung, Pixel, and Android TV / Fire TV stacks.
            val started = runCatching {
                hid.registerApp(sdp, null, null, callbackExecutor, object : BluetoothHidDevice.Callback() {
                    override fun onAppStatusChanged(pluggedDevice: BluetoothDevice?, registered: Boolean) {
                        appRegistered = registered
                        if (!registered) {
                            cancelWatchdog()
                            connectedDevice = null
                            connectingAddress = null
                        } else {
                            syncAlreadyConnectedHost(hid, app)
                            val targetAddr = pendingConnectAddress
                            pendingConnectAddress = null
                            if (targetAddr != null && connectedDevice == null) {
                                connectByAddress(app, targetAddr)
                            } else if (pluggedDevice != null && connectedDevice == null && isDualModeEnabled(app)) {
                                runCatching { hid.connect(pluggedDevice) }
                            }
                        }
                        publishStatus(app)
                    }

                    override fun onConnectionStateChanged(device: BluetoothDevice?, state: Int) {
                        when (state) {
                            BluetoothProfile.STATE_CONNECTED -> {
                                cancelWatchdog()
                                connectedDevice = device
                                connectingAddress = null
                                retriedAddress = null
                                clearError()
                                if (device != null) {
                                    val devName = runCatching { device.name }.getOrNull()
                                        ?.takeIf { it.isNotBlank() } ?: device.address
                                    saveHost(app, devName, device.address)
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
                                }
                                if (state == BluetoothProfile.STATE_DISCONNECTED && wasConnectingThis && devAddr != null) {
                                    cancelWatchdog()
                                    connectingAddress = null
                                    // Automatic 1-time recovery: re-register HID app if stale registration caused drop
                                    if (!devAddr.equals(retriedAddress, ignoreCase = true)) {
                                        retriedAddress = devAddr
                                        pendingConnectAddress = devAddr
                                        connectingAddress = devAddr
                                        scheduleWatchdog(app, devAddr)
                                        scheduler.schedule({
                                            val proxy = hidProxy
                                            if (proxy != null && connectedDevice == null) {
                                                registerHidAppLocked(proxy, app, forceReregister = true)
                                            }
                                        }, 400L, TimeUnit.MILLISECONDS)
                                    } else {
                                        retriedAddress = null
                                        needsRepairHint = true
                                        lastErrorMessage = "TV declined the Bluetooth HID link. If paired before opening A4 TV Bridge, forget this phone in TV Bluetooth settings and tap Re-Pair as HID Remote."
                                    }
                                } else if (connectingAddress == devAddr) {
                                    cancelWatchdog()
                                    connectingAddress = null
                                }
                            }
                        }
                        publishStatus(app)
                    }

                    override fun onGetReport(device: BluetoothDevice?, type: Byte, id: Byte, bufferSize: Int) {
                        if (device == null) return
                        runCatching {
                            hid.replyReport(device, type, id, zeroReportForHidId(id.toInt() and 0xFF))
                        }
                    }

                    override fun onSetReport(device: BluetoothDevice?, type: Byte, id: Byte, data: ByteArray?) {
                        if (device == null) return
                        runCatching {
                            hid.reportError(device, BluetoothHidDevice.ERROR_RSP_SUCCESS)
                        }
                    }

                    override fun onSetProtocol(device: BluetoothDevice?, protocol: Byte) {
                        if (device == null) return
                        runCatching {
                            hid.reportError(device, BluetoothHidDevice.ERROR_RSP_SUCCESS)
                        }
                    }

                    override fun onVirtualCableUnplug(device: BluetoothDevice?) {
                        if (device == null || connectedDevice?.address == device.address) {
                            cancelWatchdog()
                            connectedDevice = null
                            connectingAddress = null
                            publishStatus(app)
                        }
                    }
                })
            }.getOrDefault(false)
            if (!started) {
                lastErrorMessage = "Could not register Bluetooth HID profile. Close any other Bluetooth remote app and try again."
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
                lastErrorMessage = "Connection timed out. Make sure your TV is awake — or if paired earlier, forget this phone on TV and tap Re-Pair as HID Remote."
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
                // First attempt returned false — try clean re-registration once
                if (!address.equals(retriedAddress, ignoreCase = true)) {
                    retriedAddress = address
                    pendingConnectAddress = address
                    scheduler.schedule({
                        val proxy = hidProxy
                        if (proxy != null && connectedDevice == null) {
                            registerHidAppLocked(proxy, app, forceReregister = true)
                        }
                    }, 300L, TimeUnit.MILLISECONDS)
                    true
                } else {
                    cancelWatchdog()
                    connectingAddress = null
                    needsRepairHint = true
                    lastErrorMessage = "Phone could not open Bluetooth HID to this TV. Forget this phone in TV Bluetooth settings and tap Re-Pair as HID Remote."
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
        val hid = hidProxy
        val dev = connectedDevice
        connectedDevice = null
        connectingAddress = null
        pendingConnectAddress = null
        retriedAddress = null
        activeMouseButtons = 0
        if (hid != null && dev != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            runCatching { hid.disconnect(dev) }
        }
        appContext?.let(::publishStatus)
    }

    /**
     * Dispatches an Android TV keycode directly over hardware Bluetooth HID (~8-15ms).
     * Returns true if handled via BT HID; returns false if unmapped or disconnected so
     * the caller immediately falls back to Wi-Fi ADB.
     */
    @SuppressLint("MissingPermission")
    fun trySendAndroidKeyCode(context: Context, keyCode: Int): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return false
        if (!isReadyForFastInput(context)) return false
        val mapping = mapAndroidKeyCodeToBtHid(keyCode) ?: return false
        val hid = hidProxy ?: return false
        val dev = connectedDevice ?: return false
        sendExecutor.execute {
            runCatching {
                when (mapping) {
                    is BtHidKeyMapping.Keyboard -> {
                        hid.sendReport(dev, BT_HID_REPORT_KEYBOARD, buildBtKeyboardReport(mapping.usage, mapping.modifier))
                        Thread.sleep(16L)
                        hid.sendReport(dev, BT_HID_REPORT_KEYBOARD, buildBtKeyboardReport(0, 0))
                    }
                    is BtHidKeyMapping.Consumer -> {
                        hid.sendReport(dev, BT_HID_REPORT_CONSUMER, buildBtConsumerReport(mapping.usage16))
                        Thread.sleep(18L)
                        hid.sendReport(dev, BT_HID_REPORT_CONSUMER, buildBtConsumerReport(0))
                    }
                }
            }
        }
        return true
    }

    /**
     * Types printable ASCII text straight over Bluetooth HID keyboard reports.
     * Returns false for non-ASCII strings so Wi-Fi ADB handles Unicode/emojis.
     */
    @SuppressLint("MissingPermission")
    fun trySendAsciiText(context: Context, text: String): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return false
        if (!isReadyForFastInput(context) || text.isEmpty()) return false
        val mapped = text.map { mapAsciiCharToBtHid(it) ?: return false }
        val hid = hidProxy ?: return false
        val dev = connectedDevice ?: return false
        sendExecutor.execute {
            runCatching {
                for (k in mapped) {
                    hid.sendReport(dev, BT_HID_REPORT_KEYBOARD, buildBtKeyboardReport(k.usage, k.modifier))
                    Thread.sleep(12L)
                    hid.sendReport(dev, BT_HID_REPORT_KEYBOARD, buildBtKeyboardReport(0, 0))
                    Thread.sleep(10L)
                }
            }
        }
        return true
    }

    @SuppressLint("MissingPermission")
    fun sendMouseMove(dx: Int, dy: Int): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return false
        if (dx == 0 && dy == 0) return true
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
            val ok = runCatching {
                hid.sendReport(dev, BT_HID_REPORT_MOUSE, buildBtMouseReport(activeMouseButtons, stepX, stepY, 0))
            }.getOrDefault(false)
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
        if (wheelSteps == 0) return true
        val hid = hidProxy ?: return false
        val dev = connectedDevice ?: return false
        return runCatching {
            hid.sendReport(dev, BT_HID_REPORT_MOUSE, buildBtMouseReport(activeMouseButtons, 0, 0, wheelSteps))
        }.getOrDefault(false)
    }

    @SuppressLint("MissingPermission")
    fun sendMouseClick(buttonMask: Int, holdMs: Long = 45L): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return false
        val hid = hidProxy ?: return false
        val dev = connectedDevice ?: return false
        return runCatching {
            activeMouseButtons = activeMouseButtons or (buttonMask and 0x07)
            hid.sendReport(dev, BT_HID_REPORT_MOUSE, buildBtMouseReport(activeMouseButtons, 0, 0, 0))
            if (holdMs > 0L) Thread.sleep(holdMs)
            activeMouseButtons = activeMouseButtons and (buttonMask and 0x07).inv()
            hid.sendReport(dev, BT_HID_REPORT_MOUSE, buildBtMouseReport(activeMouseButtons, 0, 0, 0))
            true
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
            return BtHidStatusSnapshot(
                state = BtHidConnectionState.CONNECTED,
                hostName = label,
                hostAddress = dev.address,
                registered = appRegistered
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
