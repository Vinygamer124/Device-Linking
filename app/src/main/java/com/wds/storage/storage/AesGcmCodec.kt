package com.wds.storage.storage

import com.wds.storage.R
import com.wds.storage.Loc
import com.wds.storage.security.Crypto
import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.security.GeneralSecurityException
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * AES-256-GCM theo đoạn, stream được và resume được.
 *
 * Container: header 32 byte | đoạn 0 | đoạn 1 | ... Mỗi đoạn = ciphertext(<= segSize) + tag 16 byte.
 *  - nonce 12 byte = noncePrefix(8 ngẫu nhiên theo file) || chỉ số đoạn (4 byte). DEK riêng theo file nên
 *    cặp (khóa, nonce) không bao giờ lặp.
 *  - AAD của mỗi đoạn = header || cờ "đoạn cuối": đoạn bị sửa, hoán đổi thứ tự, bị cắt cụt đều bị phát hiện.
 *  - Encode tất định, nên resume chỉ cần bắt đầu lại từ ranh giới đoạn (alignResume).
 * Chỉ giữ tối đa một đoạn (64 KiB) trong RAM.
 */
class AesGcmCodec(
    private val dek: ByteArray,
    private val noncePrefix: ByteArray,
    private val plainSize: Long,
    private val segSize: Int,
    private val info: String,
) : BlobCodec {

    override val cipherName = "aes-256-gcm"
    override fun infoJson() = info

    /** Bí mật chứng minh quyền sở hữu: máy lưu trữ chỉ giữ SHA-256 của nó, không suy ngược ra DEK được. */
    override fun claimSecret(): ByteArray = Crypto.hmac(dek, Crypto.str("WDS-CLAIM-v1"))

    private val segTotal = segSize + TAG
    private val total = containerSize(plainSize)
    private val key = SecretKeySpec(dek, "AES")

    private val headerBytes: ByteArray = ByteBuffer.allocate(HEADER)
        .put(MAGIC).put(VERSION).put(CIPHER_AES_GCM).putShort(0)
        .putInt(segSize).putLong(plainSize).put(noncePrefix).array()

    override fun containerSize(plainSize: Long): Long {
        val segments = (plainSize + segSize - 1) / segSize
        return HEADER + plainSize + segments * TAG
    }

    override fun alignResume(containerOffset: Long): Long =
        if (containerOffset < HEADER) 0L else HEADER + (containerOffset - HEADER) / segTotal * segTotal

    override fun plainOffsetFor(containerOffset: Long): Long = when {
        containerOffset >= total -> plainSize
        containerOffset <= HEADER -> 0L
        else -> (containerOffset - HEADER) / segTotal * segSize
    }

    private fun nonce(index: Long): ByteArray =
        ByteBuffer.allocate(12).put(noncePrefix).putInt(index.toInt()).array()

    private fun aad(last: Boolean): ByteArray = headerBytes + byteArrayOf(if (last) 1 else 0)

    private fun requireAligned(from: Long) {
        require(from == 0L || (from >= HEADER && (from - HEADER) % segTotal == 0L)) {
            Loc.t(R.string.offset_isn_t_on_a_chunk, from)
        }
    }

    override fun encode(source: PlainSource, plainSize: Long, fromContainerOffset: Long): InputStream {
        if (fromContainerOffset >= total) return ByteArrayInputStream(ByteArray(0)) // đã gửi đủ
        requireAligned(fromContainerOffset)
        val from = fromContainerOffset
        return object : InputStream() {
            private var headerPending: ByteArray? = if (from == 0L) headerBytes else null
            private var index = if (from == 0L) 0L else (from - HEADER) / segTotal
            private var plainLeft = this@AesGcmCodec.plainSize - plainOffsetFor(from)
            private val plain = source.openRead(plainOffsetFor(from))
            private var buf = ByteArray(0)
            private var pos = 0

            private fun fill(): Boolean {
                headerPending?.let {
                    buf = it
                    pos = 0
                    headerPending = null
                    return true
                }
                if (plainLeft <= 0) return false
                val n = minOf(segSize.toLong(), plainLeft).toInt()
                val p = ByteArray(n)
                var got = 0
                while (got < n) {
                    val r = plain.read(p, got, n - got)
                    if (r < 0) throw IOException(Loc.t(R.string.the_source_file_is_shorter_than))
                    got += r
                }
                plainLeft -= n
                val c = Cipher.getInstance("AES/GCM/NoPadding")
                c.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(128, nonce(index)))
                c.updateAAD(aad(plainLeft == 0L))
                buf = c.doFinal(p)
                pos = 0
                index++
                return true
            }

            override fun read(): Int {
                val one = ByteArray(1)
                return if (read(one, 0, 1) < 0) -1 else one[0].toInt() and 0xFF
            }

            override fun read(b: ByteArray, off: Int, len: Int): Int {
                if (len == 0) return 0
                while (pos >= buf.size) if (!fill()) return -1
                val n = minOf(len, buf.size - pos)
                System.arraycopy(buf, pos, b, off, n)
                pos += n
                return n
            }

            override fun close() = plain.close()
        }
    }

    override fun decoder(sink: PlainSink, plainSize: Long, fromContainerOffset: Long): OutputStream {
        requireAligned(fromContainerOffset)
        val from = fromContainerOffset
        val out = sink.openWrite(plainOffsetFor(from))
        return object : OutputStream() {
            private val hdr = if (from == 0L) ByteArray(HEADER) else null
            private var hdrFill = 0
            private var segStart = if (from == 0L) HEADER.toLong() else from
            private var index = if (from == 0L) 0L else (from - HEADER) / segTotal
            private val segBuf = ByteArray(segTotal)
            private var segFill = 0

            override fun write(b: Int) = write(byteArrayOf(b.toByte()), 0, 1)

            override fun write(b: ByteArray, off: Int, len: Int) {
                var o = off
                var l = len
                if (hdr != null && hdrFill < HEADER) {
                    val take = minOf(HEADER - hdrFill, l)
                    System.arraycopy(b, o, hdr, hdrFill, take)
                    hdrFill += take
                    o += take
                    l -= take
                    if (hdrFill == HEADER && !Crypto.equal(hdr, headerBytes)) throw BlobException("bad_header")
                }
                while (l > 0) {
                    if (segStart >= total) throw BlobException("bad_header") // thừa dữ liệu sau đoạn cuối
                    val expected = minOf(segTotal.toLong(), total - segStart).toInt()
                    val take = minOf(expected - segFill, l)
                    System.arraycopy(b, o, segBuf, segFill, take)
                    segFill += take
                    o += take
                    l -= take
                    if (segFill == expected) {
                        decryptSegment(expected, last = segStart + expected == total)
                        segStart += expected
                        segFill = 0
                        index++
                    }
                }
            }

            private fun decryptSegment(len: Int, last: Boolean) {
                val plain = try {
                    val c = Cipher.getInstance("AES/GCM/NoPadding")
                    c.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, nonce(index)))
                    c.updateAAD(aad(last))
                    c.doFinal(segBuf, 0, len)
                } catch (e: GeneralSecurityException) {
                    throw BlobException("auth_failed")
                }
                out.write(plain)
            }

            override fun flush() = out.flush()
            override fun close() = out.close()
        }
    }

    companion object {
        const val HEADER = 32
        const val TAG = 16
        const val DEFAULT_SEGMENT = 64 * 1024
        private val MAGIC = byteArrayOf('W'.code.toByte(), 'D'.code.toByte(), 'S'.code.toByte(), 'B'.code.toByte())
        private const val VERSION: Byte = 1
        private const val CIPHER_AES_GCM: Byte = 1
    }
}
