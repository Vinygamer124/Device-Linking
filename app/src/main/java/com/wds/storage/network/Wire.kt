package com.wds.storage.network

import com.wds.storage.R
import com.wds.storage.Loc
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.Closeable
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import com.wds.storage.iroh.IrohLink

fun jsonOf(vararg p: Pair<String, Any?>): JSONObject =
    JSONObject().apply { p.forEach { (k, v) -> put(k, v) } }

object Frames {
    const val SIZE = 128 * 1024
}

/**
 * Kết nối Iroh (QUIC) đã xác thực khóa công khai của đối tác. Khung tin: [4 byte độ dài][JSON UTF-8].
 * Cùng giao thức khung với bản TLS cũ nên mọi tầng trên (ghép nối, truyền blob, điều khiển từ xa) không đổi.
 */
/** Phần của kết nối mà ghép nối cần; tách ra để test được không cần Iroh. */
interface PairChannel : Closeable {
    val peerFingerprint: String
    val remoteAddress: String?
    fun send(msg: JSONObject)
    fun receive(): JSONObject
    fun setTimeout(ms: Int)
}

class PeerConnection(
    private val link: IrohLink,
    /** true: không có đường LAN/USB trực tiếp (đục NAT hoặc relay). */
    val remote: Boolean = false,
) : PairChannel {
    /** EndpointId của đối tác (do Iroh xác thực), dùng làm "dấu vân tay" trong toàn app. */
    override val peerFingerprint: String get() = link.peerId

    /** true nếu có đường IP trực tiếp (không phải relay). */
    val hasIpPath: Boolean get() = link.ipPath

    private val input = DataInputStream(BufferedInputStream(link.input, Frames.SIZE * 2))
    // Đệm vừa một khung (128 KiB + tiêu đề) để mỗi khung đi ra bằng một lần ghi thay vì hai.
    private val output = DataOutputStream(BufferedOutputStream(link.output, Frames.SIZE + 16))

    /** Địa chỉ IP của đối tác không còn lộ ra (QUIC đa đường); host được học từ NSD/USB/QR. */
    override val remoteAddress: String? get() = null

    override fun setTimeout(ms: Int) { link.timeoutMs = if (ms <= 0) 0 else ms }

    /** QUIC tự điều khiển luồng; giữ hàm để không đổi nơi gọi. */
    @Suppress("UNUSED_PARAMETER")
    fun setSendBuffer(bytes: Int) {}

    override fun send(msg: JSONObject) {
        val bytes = msg.toString().toByteArray(Charsets.UTF_8)
        require(bytes.size <= MAX_MESSAGE) { Loc.t(R.string.message_too_large) }
        output.writeInt(bytes.size)
        output.write(bytes)
        output.flush()
    }

    override fun receive(): JSONObject {
        val n = input.readInt()
        if (n !in 1..MAX_MESSAGE) throw IOException(Loc.t(R.string.invalid_message_length, n))
        val buf = ByteArray(n)
        input.readFully(buf)
        return JSONObject(String(buf, Charsets.UTF_8))
    }

    /** Khung dữ liệu nhị phân: [4 byte độ dài > 0][dữ liệu]; độ dài 0 báo hết luồng. */
    fun sendFrame(buf: ByteArray, off: Int, len: Int) {
        require(len in 1..Frames.SIZE) { Loc.t(R.string.invalid_frame_size) }
        output.writeInt(len)
        output.write(buf, off, len)
    }

    /** Đẩy các khung đã ghi ra socket (phát luồng liên tục không có sendEnd). */
    fun flush() {
        output.flush()
    }

    fun sendEnd() {
        output.writeInt(0)
        output.flush()
    }

    /** Trả số byte đọc vào buf, 0 khi gặp khung kết thúc. */
    fun receiveFrame(buf: ByteArray): Int {
        val n = input.readInt()
        if (n == 0) return 0
        if (n < 0 || n > buf.size || n > Frames.SIZE) throw IOException(Loc.t(R.string.invalid_frame_size_2, n))
        input.readFully(buf, 0, n)
        return n
    }

    override fun close() {
        runCatching { output.flush() }
        runCatching { link.close() }
    }

    private companion object {
        const val MAX_MESSAGE = 64 * 1024
    }
}
