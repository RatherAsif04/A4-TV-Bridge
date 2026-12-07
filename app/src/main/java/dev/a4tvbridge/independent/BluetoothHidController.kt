package dev.a4tvbridge.independent

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothHidDevice
import android.bluetooth.BluetoothHidDeviceAppQosSettings
import android.bluetooth.BluetoothHidDeviceAppSdpSettings
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

internal const val BT_HID_REPORT_KEYBOARD = 1
internal const val BT_HID_REPORT_CONSUMER = 2
internal const val BT_HID_REPORT_MOUSE = 3

/**
 * Composite Bluetooth HID Report Descriptor combining:
 * - Report ID 1: Standard 8-byte Keyboard (D-Pad arrows, Enter, Backspace, ASCII typing)
 * - Report ID 2: 16-bit Consumer Control (Home, Back, Volume, Mute, Media, Power, Assistant, CH+/CH-)
 * - Report ID 3: 6-byte Relative Mouse (3 buttons + signed 16-bit X/Y + signed 8-bit scroll wheel)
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

    // --- Report ID 3: Relative Mouse + Wheel (6 bytes) ---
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
    0x81.toByte(), 0x01,    //     Input (Const)
    0x05, 0x01,             //     Usage Page (Generic Desktop)
    0x09, 0x30,             //     Usage (X)
    0x09, 0x31,             //     Usage (Y)
    0x16, 0x01, 0x80.toByte(), //   Logical Minimum (-32767)
    0x26, 0xFF.toByte(), 0x7F, //   Logical Maximum (32767)
    0x75, 0x10,             //     Report Size (16)
    0x95.toByte(), 0x02,    //     Report Count (2)
    0x81.toByte(), 0x06,    //     Input (Data, Var, Rel)
    0x09, 0x38,             //     Usage (Wheel)
    0x15, 0x81.toByte(),    //     Logical Minimum (-127)
    0x25, 0x7F,             //     Logical Maximum (127)
    0x75, 0x08,             //     Report Size (8)
    0x95.toByte(), 0x01,    //     Report Count (1)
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
    val safeDx = dx.coerceIn(-32767, 32767)
    val safeDy = dy.coerceIn(-32767, 32767)
    val safeWheel = wheel.coerceIn(-127, 127)
    return byteArrayOf(
        (buttons and 0x07).toByte(),
        (safeDx and 0xFF).toByte(),
        ((safeDx shr 8) and 0xFF).toByte(),
        (safeDy and 0xFF).toByte(),
        ((safeDy shr 8) and 0xFF).toByte(),
        safeWheel.toByte()
    )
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
    val registered: Boolean = false
)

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

    private val lock = ReentrantLock()
    private val callbackExecutor = Executors.newSingleThreadExecutor()
    private val sendExecutor = Executors.newSingleThreadExecutor()
    private val listeners = CopyOnWriteArrayList<(BtHidStatusSnapshot) -> Unit>()

    @Volatile private var appContext: Context? = null
    @Volatile private var hidProxy: BluetoothHidDevice? = null
    @Volatile private var appRegistered = false
    @Volatile private var connectedDevice: BluetoothDevice? = null
    @Volatile private var connectingAddress: String? = null
    @Volatile private var pendingConnectAddress: String? = null
    @Volatile private var activeMouseButtons: Int = 0
    @Volatile private var snapshot: BtHidStatusSnapshot = BtHidStatusSnapshot(BtHidConnectionState.READY)

    fun isSupported(): Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.P

    fun hasConnectPermission(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return true
        return context.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED
    }

    fun hasAdvertisePermission(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return true
        return context.checkSelfPermission(Manifest.permission.BLUETOOTH_ADVERTISE) == PackageManager.PERMISSION_GRANTED
    }

    fun requiredRuntimePermissions(): Array<String> =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            arrayOf(Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.BLUETOOTH_ADVERTISE)
        } else {
            emptyArray()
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
            disconnectHost()
        } else {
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
        val adapter = bluetoothAdapter(app)
        if (adapter == null || !adapter.isEnabled) {
            publishStatus(app)
            return
        }
        if (autoConnectSaved && isDualModeEnabled(app) && connectedDevice == null) {
            pendingConnectAddress = savedHostAddress(app)
        }
        val existingProxy = hidProxy
        if (existingProxy != null) {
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
                    registerHidAppLocked(hid, app)
                    publishStatus(app)
                }

                override fun onServiceDisconnected(profile: Int) {
                    if (profile != BluetoothProfile.HID_DEVICE) return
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
    private fun registerHidAppLocked(hid: BluetoothHidDevice, app: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return
        lock.withLock {
            if (appRegistered) return
            val sdp = BluetoothHidDeviceAppSdpSettings(
                "A4 TV Bridge Remote",
                "Hybrid Bluetooth TV Remote & Air Mouse",
                "A4 TV Bridge",
                BluetoothHidDevice.SUBCLASS1_COMBO,
                BT_HID_COMPOSITE_DESCRIPTOR
            )
            // Low-latency QoS (~11.25ms token interval for crisp remote & 60Hz mouse tracking)
            val outQos = BluetoothHidDeviceAppQosSettings(
                BluetoothHidDeviceAppQosSettings.SERVICE_BEST_EFFORT,
                800,
                9,
                0,
                11_250,
                BluetoothHidDeviceAppQosSettings.MAX
            )
            runCatching {
                hid.registerApp(sdp, null, outQos, callbackExecutor, object : BluetoothHidDevice.Callback() {
                    override fun onAppStatusChanged(pluggedDevice: BluetoothDevice?, registered: Boolean) {
                        appRegistered = registered
                        if (!registered) {
                            connectedDevice = null
                            connectingAddress = null
                        } else {
                            val targetAddr = pendingConnectAddress
                            pendingConnectAddress = null
                            if (targetAddr != null) {
                                connectByAddress(app, targetAddr)
                            } else if (pluggedDevice != null && isDualModeEnabled(app)) {
                                runCatching { hid.connect(pluggedDevice) }
                            }
                        }
                        publishStatus(app)
                    }

                    override fun onConnectionStateChanged(device: BluetoothDevice?, state: Int) {
                        when (state) {
                            BluetoothProfile.STATE_CONNECTED -> {
                                connectedDevice = device
                                connectingAddress = null
                                if (device != null) {
                                    val devName = runCatching { device.name }.getOrNull()
                                        ?.takeIf { it.isNotBlank() } ?: device.address
                                    saveHost(app, devName, device.address)
                                }
                            }
                            BluetoothProfile.STATE_CONNECTING -> {
                                connectingAddress = device?.address
                            }
                            BluetoothProfile.STATE_DISCONNECTED, BluetoothProfile.STATE_DISCONNECTING -> {
                                if (device == null || connectedDevice?.address == device.address) {
                                    connectedDevice = null
                                }
                                if (connectingAddress == device?.address) {
                                    connectingAddress = null
                                }
                            }
                        }
                        publishStatus(app)
                    }
                })
            }
        }
    }

    @SuppressLint("MissingPermission")
    fun connectByAddress(context: Context, address: String): Boolean {
        val app = context.applicationContext
        appContext = app
        if (!isSupported() || !hasConnectPermission(app)) return false
        val adapter = bluetoothAdapter(app) ?: return false
        if (!adapter.isEnabled) return false
        val hid = hidProxy
        if (hid == null || !appRegistered) {
            pendingConnectAddress = address
            ensureInitialized(app, autoConnectSaved = false)
            return true
        }
        val device = runCatching { adapter.getRemoteDevice(address) }.getOrNull() ?: return false
        connectingAddress = address
        publishStatus(app)
        return runCatching {
            val ok = hid.connect(device)
            if (!ok) {
                connectingAddress = null
                publishStatus(app)
            }
            ok
        }.getOrDefault(false)
    }

    @SuppressLint("MissingPermission")
    fun disconnectHost() {
        val hid = hidProxy
        val dev = connectedDevice
        connectedDevice = null
        connectingAddress = null
        pendingConnectAddress = null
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
        return runCatching {
            hid.sendReport(dev, BT_HID_REPORT_MOUSE, buildBtMouseReport(activeMouseButtons, dx, dy, 0))
        }.getOrDefault(false)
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
        return BtHidStatusSnapshot(BtHidConnectionState.READY, registered = appRegistered)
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
