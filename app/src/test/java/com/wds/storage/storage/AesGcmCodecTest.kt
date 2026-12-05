package com.wds.storage.storage

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.util.Random

/** Kiểm thử thuần JVM cho định dạng container AES-256-GCM: round-trip, phát hiện sửa/hoán đổi/thừa, resume. */
class AesGcmCodecTest {
    private val seg = 65536
    private val header = 32
    private val tag = 16

    private class MemSource(val data: ByteArray) : PlainSource {
        override fun openRead(offset: Long): InputStream = ByteArrayInputStream(data, offset.toInt(), data.size - offset.toInt())
        override fun length() = data.size.toLong()
    }

    private class MemSink : PlainSink {
        val out = ByteArrayOutputStream()
        override fun openWrite(offset: Long): OutputStream {
            val keep = out.toByteArray().copyOf(offset.toInt())
            out.reset()
            out.write(keep)
            return out
        }
    }

    private fun codec(plainSize: Int, key: ByteArray = ByteArray(32) { (it * 7).toByte() }, prefix: ByteArray = ByteArray(8) { (it + 1).toByte() }) =
        AesGcmCodec(key, prefix, plainSize.toLong(), seg, "{}")

    private fun plain(n: Int) = ByteArray(n).also { Random(n.toLong()).nextBytes(it) }

    private fun encodeAll(c: AesGcmCodec, p: ByteArray, from: Long = 0): ByteArray =
        c.encode(MemSource(p), p.size.toLong(), from).use { it.readBytes() }

    private fun decodeAll(c: AesGcmCodec, container: ByteArray, plainSize: Int, from: Long = 0): ByteArray {
        val sink = MemSink()
        c.decoder(sink, plainSize.toLong(), from).use { it.write(container) }
        return sink.out.toByteArray()
    }

    private val sizes = listOf(1, 15, 16, seg - 1, seg, seg + 1, 2 * seg, 3 * seg + 5, 5 * seg - 1)

    @Test fun roundTripAndSizeFormula() {
        for (n in sizes) {
            val p = plain(n)
            val c = codec(n)
            val enc = encodeAll(c, p)
            assertEquals("kích thước container n=$n", c.containerSize(n.toLong()), enc.size.toLong())
            assertEquals(header + n + ((n + seg - 1) / seg) * tag, enc.size)
            assertArrayEquals("round-trip n=$n", p, decodeAll(c, enc, n))
        }
    }

    @Test fun differentNoncePrefixGivesDifferentCiphertext() {
        val p = plain(seg + 10)
        val a = encodeAll(codec(p.size), p)
        val b = encodeAll(codec(p.size, prefix = ByteArray(8) { 9 }), p)
        assertTrue(!a.contentEquals(b))
    }

    @Test fun anyFlippedByteIsDetected() {
        val n = 2 * seg + 100
        val p = plain(n)
        val c = codec(n)
        val enc = encodeAll(c, p)
        // header, đầu/giữa/cuối đoạn đầu, tag đoạn đầu, giữa đoạn hai, đoạn cuối (ngắn), tag cuối
        val positions = listOf(0, 5, 20, header, header + 1000, header + seg - 1, header + seg, header + seg + 5,
            header + seg + tag + seg / 2, enc.size - tag - 1, enc.size - 1)
        for (pos in positions) {
            val bad = enc.copyOf().also { it[pos] = (it[pos].toInt() xor 0x01).toByte() }
            try {
                decodeAll(c, bad, n)
                fail("không phát hiện byte bị sửa tại $pos")
            } catch (e: BlobException) {
                assertTrue(e.code == "auth_failed" || e.code == "bad_header")
            }
        }
    }

    @Test fun swappedSegmentsDetected() {
        val n = 3 * seg
        val p = plain(n)
        val c = codec(n)
        val enc = encodeAll(c, p)
        val segLen = seg + tag
        val a = enc.copyOfRange(header, header + segLen)
        val b = enc.copyOfRange(header + segLen, header + 2 * segLen)
        val swapped = enc.copyOf()
        System.arraycopy(b, 0, swapped, header, segLen)
        System.arraycopy(a, 0, swapped, header + segLen, segLen)
        try {
            decodeAll(c, swapped, n)
            fail("không phát hiện hoán đổi đoạn")
        } catch (e: BlobException) {
            assertEquals("auth_failed", e.code)
        }
    }

    @Test fun trailingDataDetected() {
        val n = seg + 7
        val c = codec(n)
        val enc = encodeAll(c, plain(n)) + byteArrayOf(1, 2, 3)
        try {
            decodeAll(c, enc, n)
            fail("không phát hiện dữ liệu thừa")
        } catch (e: BlobException) {
            assertEquals("bad_header", e.code)
        }
    }

    @Test fun wrongKeyRejected() {
        val n = seg + 7
        val enc = encodeAll(codec(n), plain(n))
        try {
            decodeAll(codec(n, key = ByteArray(32) { 1 }), enc, n)
            fail("sai khóa mà vẫn giải mã được")
        } catch (e: BlobException) {
            assertTrue(e.code == "auth_failed" || e.code == "bad_header")
        }
    }

    @Test fun truncationYieldsShortOutputAndEngineLengthCheckApplies() {
        // Ghi chú thiết kế: decoder không tự ném khi container bị cắt ở ranh giới đoạn; TransferEngine kiểm tra
        // số byte nhận == blobSize và SHA-256 plaintext. Test này khóa hành vi đó để ai đổi thì biết.
        val n = 3 * seg
        val c = codec(n)
        val enc = encodeAll(c, plain(n))
        val cut = enc.copyOf(header + 2 * (seg + tag))
        val out = decodeAll(c, cut, n)
        assertEquals(2 * seg, out.size)
    }

    @Test fun resumeFromAlignedOffsetMatchesTail() {
        val n = 4 * seg + 123
        val p = plain(n)
        val c = codec(n)
        val full = encodeAll(c, p)
        for (cutAt in listOf(0L, 10L, header.toLong(), header + 5L, (header + seg + tag).toLong(), (header + seg + tag + 77).toLong(), full.size.toLong() - 1)) {
            val from = c.alignResume(cutAt)
            assertTrue(from <= cutAt)
            val tail = encodeAll(c, p, from)
            assertArrayEquals("đuôi từ $from", full.copyOfRange(from.toInt(), full.size), tail)
            assertEquals(c.plainOffsetFor(from) % seg, 0L)
        }
    }

    @Test fun resumeDecodeProducesCorrectPlain() {
        val n = 3 * seg + 9
        val p = plain(n)
        val c = codec(n)
        val full = encodeAll(c, p)
        val from = c.alignResume((header + seg + tag + 500).toLong())
        val sink = MemSink()
        sink.out.write(p, 0, c.plainOffsetFor(from).toInt()) // phần đã ghi từ lần trước
        c.decoder(sink, n.toLong(), from).use { it.write(full, from.toInt(), full.size - from.toInt()) }
        assertArrayEquals(p, sink.out.toByteArray())
    }

    @Test fun claimSecretDependsOnKeyOnly() {
        val a = codec(10).claimSecret()
        val b = codec(99, prefix = ByteArray(8) { 5 }).claimSecret()
        assertArrayEquals(a, b)
        assertTrue(!a.contentEquals(codec(10, key = ByteArray(32) { 2 }).claimSecret()))
    }
}
