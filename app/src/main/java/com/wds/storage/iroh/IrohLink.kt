package com.wds.storage.iroh

import java.io.Closeable
import java.io.InputStream
import java.io.OutputStream

/** Một kết nối QUIC + một luồng hai chiều, trình bày như cặp InputStream/OutputStream. */
class IrohLink(
    private val conn: Long,
    private val stream: Long,
    /** EndpointId (64 hex) của đối tác, đã được Iroh xác thực trong bắt tay. */
    val peerId: String,
    /** true: có đường IP trực tiếp (LAN/đục NAT); false: chỉ qua relay. */
    val ipPath: Boolean,
) : Closeable {
    @Volatile var timeoutMs: Int = 15_000
    @Volatile private var closed = false

    val input: InputStream = object : InputStream() {
        override fun read(): Int {
            val one = ByteArray(1)
            return if (read(one, 0, 1) <= 0) -1 else one[0].toInt() and 0xFF
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (len == 0) return 0
            val n = IrohNative.nativeRead(stream, b, off, minOf(len, MAX_READ), timeoutMs)
            if (n > 0) PeerUsage.add(peerId, down = n.toLong(), up = 0)
            return n
        }
    }

    val output: OutputStream = object : OutputStream() {
        override fun write(b: Int) = write(byteArrayOf(b.toByte()), 0, 1)
        override fun write(b: ByteArray, off: Int, len: Int) {
            if (len > 0) {
                IrohNative.nativeWrite(stream, b, off, len)
                PeerUsage.add(peerId, down = 0, up = len.toLong())
            }
        }
    }

    override fun close() {
        if (closed) return
        closed = true
        runCatching { IrohNative.nativeCloseStream(stream) }
        runCatching { IrohNative.nativeCloseConn(conn) }
    }

    private companion object {
        const val MAX_READ = 64 * 1024
    }
}
