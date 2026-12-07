package dev.a4tvbridge.independent

import com.flyfishxu.kadb.stream.AdbStream
import java.io.Closeable
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

internal const val UHID_EVENT_DESTROY = 1
internal const val UHID_EVENT_CREATE2 = 11
internal const val UHID_EVENT_INPUT2 = 12
internal const val UHID_BUS_USB = 0x0003

internal const val UHID_MOUSE_BTN_LEFT = 0x01
internal const val UHID_MOUSE_BTN_RIGHT = 0x02
internal const val UHID_MOUSE_BTN_MIDDLE = 0x04

/**
 * Standard USB HID Mouse Report Descriptor (54 bytes):
 * - Byte 0: 3 mouse buttons (Left, Right, Middle) + 5 constant padding bits
 * - Bytes 1..2: Relative X movement (signed 16-bit little-endian, -32767..32767)
 * - Bytes 3..4: Relative Y movement (signed 16-bit little-endian, -32767..32767)
 * - Byte 5: Relative vertical scroll wheel (signed 8-bit, -127..127)
 */
internal val UHID_MOUSE_REPORT_DESCRIPTOR = byteArrayOf(
    0x05, 0x01,             // Usage Page (Generic Desktop Ctrls)
    0x09, 0x02,             // Usage (Mouse)
    0xA1.toByte(), 0x01,    // Collection (Application)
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
    0x81.toByte(), 0x01,    //     Input (Const, Array, Abs)
    0x05, 0x01,             //     Usage Page (Generic Desktop Ctrls)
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

internal const val UHID_CREATE2_HEADER_BYTES = 280
internal val UHID_CREATE2_PACKET_BYTES = UHID_CREATE2_HEADER_BYTES + UHID_MOUSE_REPORT_DESCRIPTOR.size
internal const val UHID_INPUT2_PACKET_BYTES = 12

internal const val UHID_HANDSHAKE_NO_UHID = "__A4_NO_UHID__"
internal const val UHID_HANDSHAKE_OK = "__A4_UHID_OK__"
internal const val UHID_HANDSHAKE_ERR = "__A4_UHID_ERR__"
internal const val UHID_HANDSHAKE_READY = "__A4_UHID_READY__"

/**
 * POSIX sh helper executed over raw binary ADB `exec:` (no PTY translation).
 * Opens `/dev/uhid`, drains kernel notifications on fd 3, writes the single atomic
 * `UHID_CREATE2` struct, and then streams fixed 12-byte `UHID_INPUT2` / `UHID_DESTROY`
 * structs with zero per-event process forks.
 */
internal val UHID_MOUSE_SHELL_SCRIPT = """
    exec 3<>/dev/uhid 2>/dev/null || { echo $UHID_HANDSHAKE_NO_UHID; exit 1; }
    cat <&3 >/dev/null 2>&1 &
    R=${'$'}!
    trap 'kill ${'$'}R 2>/dev/null' EXIT HUP INT TERM
    FB=""
    dd if=/dev/null of=/dev/null bs=1 count=0 iflag=fullblock 2>/dev/null && FB="iflag=fullblock"
    echo $UHID_HANDSHAKE_OK
    dd bs=$UHID_CREATE2_PACKET_BYTES count=1 ${'$'}FB <&0 >&3 2>/dev/null || { echo $UHID_HANDSHAKE_ERR; exit 2; }
    echo $UHID_HANDSHAKE_READY
    dd bs=$UHID_INPUT2_PACKET_BYTES ${'$'}FB <&0 >&3 2>/dev/null
""".trimIndent()

/**
 * Builds a packed Linux `<uapi/linux/uhid.h>` `UHID_CREATE2` event registering a virtual
 * USB Mouse (`BUS_USB`) so Android TV immediately attaches a native system pointer cursor.
 */
internal fun buildUhidCreate2Packet(
    deviceName: String = "A4 TV Bridge USB Mouse",
    descriptor: ByteArray = UHID_MOUSE_REPORT_DESCRIPTOR
): ByteArray {
    val buf = ByteBuffer.allocate(UHID_CREATE2_HEADER_BYTES + descriptor.size)
        .order(ByteOrder.LITTLE_ENDIAN)
    // __u32 type = UHID_CREATE2 (11)
    buf.putInt(0, UHID_EVENT_CREATE2)
    // __u8 name[128] at offset 4
    val nameBytes = deviceName.toByteArray(Charsets.UTF_8)
    val nameLen = minOf(nameBytes.size, 127)
    for (i in 0 until nameLen) buf.put(4 + i, nameBytes[i])
    // __u8 uniq[64] at offset 196
    val uniqBytes = "a4tv-airmouse".toByteArray(Charsets.UTF_8)
    for (i in uniqBytes.indices) buf.put(196 + i, uniqBytes[i])
    // __u16 rd_size at offset 260
    buf.putShort(260, descriptor.size.toShort())
    // __u16 bus at offset 262 (BUS_USB = 0x0003)
    buf.putShort(262, UHID_BUS_USB.toShort())
    // __u32 vendor, product, version, country at offsets 264..279
    buf.putInt(264, 0x18D1)
    buf.putInt(268, 0x4EE7)
    buf.putInt(272, 1)
    buf.putInt(276, 0)
    // __u8 rd_data[] at offset 280
    for (i in descriptor.indices) buf.put(UHID_CREATE2_HEADER_BYTES + i, descriptor[i])
    return buf.array()
}

/**
 * Builds a fixed 12-byte Linux `UHID_INPUT2` packet for the 6-byte USB Mouse report.
 */
internal fun buildUhidInput2Packet(
    buttons: Int,
    dx: Int,
    dy: Int,
    wheel: Int = 0
): ByteArray {
    val safeDx = dx.coerceIn(-32767, 32767)
    val safeDy = dy.coerceIn(-32767, 32767)
    val safeWheel = wheel.coerceIn(-127, 127)
    val buf = ByteBuffer.allocate(UHID_INPUT2_PACKET_BYTES)
        .order(ByteOrder.LITTLE_ENDIAN)
    buf.putInt(0, UHID_EVENT_INPUT2)
    buf.putShort(4, 6.toShort())
    buf.put(6, (buttons and 0x07).toByte())
    buf.putShort(7, safeDx.toShort())
    buf.putShort(9, safeDy.toShort())
    buf.put(11, safeWheel.toByte())
    return buf.array()
}

/**
 * Builds a 12-byte padded `UHID_DESTROY` packet matching the `dd bs=12` stream block size
 * so closing the session cleanly unplugs the virtual USB mouse from the TV kernel.
 */
internal fun buildUhidDestroyPacket(): ByteArray {
    val buf = ByteBuffer.allocate(UHID_INPUT2_PACKET_BYTES)
        .order(ByteOrder.LITTLE_ENDIAN)
    buf.putInt(0, UHID_EVENT_DESTROY)
    return buf.array()
}

internal interface UhidByteTransport : Closeable {
    fun readLine(): String?
    fun writePacket(bytes: ByteArray)
}

internal class AdbUhidTransport(private val stream: AdbStream) : UhidByteTransport {
    override fun readLine(): String? = stream.source.readUtf8Line()

    override fun writePacket(bytes: ByteArray) {
        val sink = stream.sink
        sink.write(bytes)
        sink.flush()
    }

    override fun close() {
        runCatching { stream.close() }
    }
}

/**
 * Live virtual USB mouse session backed by Linux `/dev/uhid` over a dedicated ADB `exec:` pipe.
 * Emits native relative pointer movements, clicks, and scroll wheel reports directly into the
 * TV kernel so Android TV renders the real system USB mouse cursor arrow.
 */
internal class TvUhidMouseSession private constructor(
    private val transport: UhidByteTransport
) : Closeable {
    private val lock = ReentrantLock()
    @Volatile var isClosed: Boolean = false
        private set
    private var activeButtons: Int = 0

    fun move(dx: Int, dy: Int) {
        if (dx == 0 && dy == 0) return
        sendReport(activeButtons, dx, dy, 0)
    }

    fun scroll(wheelSteps: Int) {
        if (wheelSteps == 0) return
        sendReport(activeButtons, 0, 0, wheelSteps)
    }

    fun setButtons(buttonsMask: Int) {
        sendReport(buttonsMask and 0x07, 0, 0, 0)
    }

    fun clickLeft(holdMs: Long = 45L) {
        setButtons(activeButtons or UHID_MOUSE_BTN_LEFT)
        if (holdMs > 0L) Thread.sleep(holdMs)
        setButtons(activeButtons and UHID_MOUSE_BTN_LEFT.inv())
    }

    fun clickRight(holdMs: Long = 45L) {
        setButtons(activeButtons or UHID_MOUSE_BTN_RIGHT)
        if (holdMs > 0L) Thread.sleep(holdMs)
        setButtons(activeButtons and UHID_MOUSE_BTN_RIGHT.inv())
    }

    /**
     * Android TV's PointerController only fades in the native mouse arrow once the attached
     * USB mouse reports its first non-zero relative motion. This gentle 2px nudge immediately
     * reveals the real TV cursor as soon as Air Mouse opens.
     */
    fun nudgeToRevealCursor(settleMs: Long = 140L) {
        if (settleMs > 0L) Thread.sleep(settleMs)
        move(2, 0)
        move(-2, 0)
    }

    /**
     * Sweeps the relative cursor to the top-left corner and steps back to the TV center.
     */
    fun recenter(screenWidth: Int, screenHeight: Int) {
        val w = screenWidth.coerceAtLeast(320)
        val h = screenHeight.coerceAtLeast(240)
        move(-w, -h)
        move(-w, -h)
        // Android applies pointer acceleration on large relative jumps, so step in small increments
        val steps = 8
        val stepX = (w / 2) / steps
        val stepY = (h / 2) / steps
        repeat(steps) {
            move(stepX, stepY)
        }
    }

    private fun sendReport(buttons: Int, dx: Int, dy: Int, wheel: Int) {
        lock.withLock {
            if (isClosed) throw IOException("UHID mouse session is closed.")
            activeButtons = buttons and 0x07
            transport.writePacket(buildUhidInput2Packet(activeButtons, dx, dy, wheel))
        }
    }

    override fun close() {
        lock.withLock {
            if (isClosed) return
            isClosed = true
            runCatching { transport.writePacket(buildUhidDestroyPacket()) }
            runCatching { transport.close() }
        }
    }

    companion object {
        fun start(transport: UhidByteTransport): TvUhidMouseSession? {
            return try {
                val okLine = transport.readLine()?.trim()
                if (okLine != UHID_HANDSHAKE_OK) {
                    transport.close()
                    return null
                }
                transport.writePacket(buildUhidCreate2Packet())
                val readyLine = transport.readLine()?.trim()
                if (readyLine != UHID_HANDSHAKE_READY) {
                    transport.close()
                    return null
                }
                TvUhidMouseSession(transport)
            } catch (_: Exception) {
                runCatching { transport.close() }
                null
            }
        }
    }
}
