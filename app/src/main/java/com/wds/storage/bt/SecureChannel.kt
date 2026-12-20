package com.wds.storage.bt

import android.os.SystemClock
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.Closeable
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.security.GeneralSecurityException

/**
 * One authenticated + encrypted side link to the other device, over ANY byte stream: a Bluetooth (RFCOMM) socket or a TCP
 * socket on one of the phones' network interfaces (Wi-Fi LAN, USB tethering, hotspot, Ethernet). Every frame is sealed by
 * [BtFrameCodec], so the medium is treated as hostile; carriers only differ in [kind], [priority] and [carriesAudio].
 *
 * [priority]: lower wins when several side links are alive (0 = USB cable, 1 = LAN/hotspot, 2 = Bluetooth).
 */
open class SecureChannel(
    input: InputStream,
    output: OutputStream,
    key: ByteArray,
    isHost: Boolean,
    private val closer: () -> Unit,
    val kind: String,
    val priority: Int,
    val carriesAudio: Boolean,
) : Closeable {
    private val codec = BtFrameCodec(key, isHost)
    private val input = DataInputStream(BufferedInputStream(input, 32 * 1024))
    private val output = DataOutputStream(BufferedOutputStream(output, 16 * 1024))
    private val sendLock = Any()

    /**
     * Name both ends agree on without any extra handshake: "bt" for Bluetooth, "ip-<host's IPv4>" for TCP links (the host knows
     * the local address the connection arrived on, the controller the one it dialed). Used in `path:<id>:<epoch>` notes.
     */
    @Volatile var id: String = ""

    /** Last time any valid frame arrived (for liveness; the peer sends a heartbeat at least every second). */
    @Volatile var lastRxAt = SystemClock.uptimeMillis()
        private set

    @Volatile var closed = false
        private set

    /** Bluetooth carries a reduced-quality stream; TCP links can carry the quality the viewer chose. */
    val lowBandwidth: Boolean get() = kind == KIND_BT

    fun sendJson(m: JSONObject) {
        val b = m.toString().toByteArray(Charsets.UTF_8)
        sendSealed(BtFrameCodec.KIND_JSON, b, 0, b.size)
    }

    /** One Rc packet, byte-for-byte what would travel as a QUIC frame: `[type][payload]`. */
    fun sendPacket(buf: ByteArray, off: Int, len: Int) = sendSealed(BtFrameCodec.KIND_PACKET, buf, off, len)

    private fun sendSealed(kind: Int, buf: ByteArray, off: Int, len: Int) {
        if (len > MAX_PLAIN) throw IOException("link frame too large")
        synchronized(sendLock) {
            if (closed) throw IOException("link closed")
            val s = codec.seal(kind, buf, off, len)
            output.writeInt(s.size)
            output.write(s)
            output.flush()
        }
    }

    /** Blocks until a frame arrives. Throws IOException on close, corruption or forgery. */
    fun receive(): Pair<Int, ByteArray> {
        val n = input.readInt()
        if (n !in (BtFrameCodec.OVERHEAD + 1)..(MAX_PLAIN + BtFrameCodec.OVERHEAD)) throw IOException("bad link frame length $n")
        val b = ByteArray(n)
        input.readFully(b)
        val r = try {
            codec.open(b)
        } catch (e: GeneralSecurityException) {
            throw IOException("link frame rejected")
        }
        lastRxAt = SystemClock.uptimeMillis()
        return r
    }

    fun receiveJson(): JSONObject? {
        val (kind, data) = receive()
        return if (kind == BtFrameCodec.KIND_JSON) JSONObject(String(data, Charsets.UTF_8)) else null
    }

    override fun close() {
        closed = true
        runCatching { closer() }
    }

    companion object {
        const val KIND_BT = "bt"
        const val KIND_LAN = "lan"
        const val KIND_USB = "usb"
        private const val MAX_PLAIN = 128 * 1024
    }
}
