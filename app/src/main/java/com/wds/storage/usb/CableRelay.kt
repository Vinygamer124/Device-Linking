package com.wds.storage.usb

import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.SocketTimeoutException
import java.nio.ByteBuffer
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/**
 * Chuyển tiếp gói UDP của Iroh qua cáp USB. Mỗi máy mở một cổng 127.0.0.1 ([proxyPort]) đóng vai "máy kia":
 * gói Iroh gửi vào đó đi qua cáp, sang bên kia được đẩy vào cổng Iroh cục bộ ([localPort]).
 *
 * Trên dây là các khối đúng [BLOCK] byte: MAGIC, rồi các mục [loại:1][dài:2][dữ liệu], loại 0 = hết.
 * Thuần JVM (không dùng lớp Android) để kiểm thử được.
 */
class CableRelay(
    private val selfId: String,
    private val localPort: () -> Int,
    private val readBlock: (ByteArray) -> Unit,
    private val writeBlock: (ByteArray) -> Unit,
    private val onPeer: (id: String, proxyPort: Int) -> Unit,
) {
    private val loopback = InetAddress.getByName("127.0.0.1")
    private val socket = DatagramSocket(0, loopback).apply { soTimeout = 500 }
    private val out = LinkedBlockingQueue<Pair<Byte, ByteArray>>(512)
    @Volatile private var closed = false

    val proxyPort: Int get() = socket.localPort

    /** Chạy tới khi cáp lỗi hoặc [close]. [first] là khối đầu đã đọc sẵn (phía nhận). */
    fun run(first: ByteArray? = null) {
        val writer = thread { guard { writeLoop() } }
        val udp = thread { guard { udpLoop() } }
        try {
            val buf = ByteArray(BLOCK)
            first?.let { handle(it) }
            while (!closed) {
                readBlock(buf)
                handle(buf)
            }
        } finally {
            close()
            writer.join(2_000)
            udp.join(2_000)
        }
    }

    fun close() {
        closed = true
        socket.close()
    }

    private fun guard(body: () -> Unit) {
        try {
            body()
        } catch (e: Exception) {
            close()
        }
    }

    private fun udpLoop() {
        val buf = ByteArray(MAX_DATAGRAM + 1)
        while (!closed) {
            val p = DatagramPacket(buf, buf.size)
            try {
                socket.receive(p)
            } catch (e: SocketTimeoutException) {
                continue
            }
            // Đầy hàng đợi thì bỏ gói: QUIC tự gửi lại.
            if (p.length <= MAX_DATAGRAM) out.offer(DATA to buf.copyOf(p.length))
        }
    }

    private fun writeLoop() {
        val block = ByteBuffer.allocate(BLOCK)
        var pending: Pair<Byte, ByteArray>? = null
        var helloAt = 0L
        while (!closed) {
            val now = System.currentTimeMillis()
            var item = pending ?: out.poll(200, TimeUnit.MILLISECONDS)
            pending = null
            val hello = now - helloAt >= HELLO_MS && localPort() != 0
            if (item == null && !hello) continue
            block.clear()
            block.array().fill(0)
            block.putInt(MAGIC)
            if (hello) {
                put(block, HELLO, selfId.toByteArray())
                helloAt = now
            }
            while (item != null) {
                if (block.remaining() < 3 + item.second.size) {
                    pending = item
                    break
                }
                put(block, item.first, item.second)
                item = out.poll()
            }
            writeBlock(block.array())
        }
    }

    private fun put(b: ByteBuffer, type: Byte, data: ByteArray) {
        b.put(type).putShort(data.size.toShort()).put(data)
    }

    private fun handle(raw: ByteArray) {
        val b = ByteBuffer.wrap(raw)
        if (b.int != MAGIC) return // còn sót của lần gửi tệp hỏng
        while (b.remaining() >= 3) {
            val type = b.get()
            if (type == END) return
            val n = b.short.toInt() and 0xFFFF
            if (n > b.remaining()) throw IOException("bad frame")
            val data = ByteArray(n).also { b.get(it) }
            if (type == HELLO) {
                onPeer(String(data), proxyPort)
            } else if (type == DATA) {
                val port = localPort()
                if (port != 0) runCatching { socket.send(DatagramPacket(data, n, loopback, port)) }
            }
        }
    }

    companion object {
        const val BLOCK = 16 * 1024
        const val MAGIC = 0x444C4C31 // "DLL1"
        private const val MAX_DATAGRAM = 4096
        private const val HELLO_MS = 2_000L
        private const val END: Byte = 0
        private const val HELLO: Byte = 1
        private const val DATA: Byte = 2
    }
}
