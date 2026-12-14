package com.wds.storage.storage

import com.wds.storage.R
import com.wds.storage.Loc
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.io.SequenceInputStream
import java.nio.ByteBuffer

/**
 * Blob = "container" = header + thân. Máy lưu trữ chỉ thấy các byte container và không bao giờ
 * cần biết bên trong là gì. Chủ sở hữu dùng BlobCodec để đổi plaintext <-> container.
 *
 * Quy ước để Giai đoạn 4 (AES-256-GCM) chỉ cần thêm một codec mới, không đổi lưu trữ hay giao thức:
 *  1. Mọi offset trong giao thức, resume và tiến trình là offset của CONTAINER.
 *  2. Mã hóa phải tất định theo (khóa, nonce prefix, chỉ số đoạn) để encode lại từ ranh giới đoạn
 *     cho ra đúng các byte đã gửi; alignResume trả ranh giới đoạn gần nhất không vượt offset.
 *  3. Khóa mã hóa KHÔNG nằm trong container hay trên máy lưu trữ; chỉ có trong FileEntity.encryptionInfo
 *     ở máy chủ sở hữu (DEK được bọc bằng khóa Android Keystore).
 *  4. Máy lưu trữ xác minh SHA-256 của container; chủ sở hữu xác minh SHA-256 của plaintext.
 */
interface BlobCodec {
    val cipherName: String

    /** JSON lưu vào FileEntity.encryptionInfo. */
    fun infoJson(): String

    /** Bí mật chứng minh quyền sở hữu blob (dẫn xuất từ DEK); null nếu không có khóa. */
    fun claimSecret(): ByteArray?

    fun containerSize(plainSize: Long): Long

    /** Offset container lớn nhất <= containerOffset mà codec có thể bắt đầu encode/decode. */
    fun alignResume(containerOffset: Long): Long

    /** Offset plaintext tương ứng với một offset container đã được align. */
    fun plainOffsetFor(containerOffset: Long): Long

    /** Luồng byte container bắt đầu từ fromContainerOffset (đã align), đọc plaintext từ source. */
    fun encode(source: PlainSource, plainSize: Long, fromContainerOffset: Long): InputStream

    /** Nhận byte container bắt đầu từ fromContainerOffset (đã align), ghi plaintext vào sink. */
    fun decoder(sink: PlainSink, plainSize: Long, fromContainerOffset: Long): OutputStream
}

/** Container không mã hóa (header 16 byte + plaintext): chỉ để đọc các tệp tải lên từ Giai đoạn 3. */
object NoneCodec : BlobCodec {
    private const val HEADER = 16
    private val MAGIC = byteArrayOf('W'.code.toByte(), 'D'.code.toByte(), 'S'.code.toByte(), 'B'.code.toByte())
    private const val VERSION: Byte = 1
    private const val CIPHER_NONE: Byte = 0

    override val cipherName = "none"
    override fun infoJson(): String = JSONObject().put("v", 1).put("cipher", cipherName).toString()
    override fun claimSecret(): ByteArray? = null
    override fun containerSize(plainSize: Long) = HEADER + plainSize
    override fun alignResume(containerOffset: Long) = containerOffset
    override fun plainOffsetFor(containerOffset: Long) = maxOf(0L, containerOffset - HEADER)

    private fun header(plainSize: Long): ByteArray =
        ByteBuffer.allocate(HEADER).put(MAGIC).put(VERSION).put(CIPHER_NONE).putShort(0).putLong(plainSize).array()

    override fun encode(source: PlainSource, plainSize: Long, fromContainerOffset: Long): InputStream {
        val h = header(plainSize)
        val from = fromContainerOffset.coerceAtMost(HEADER.toLong()).toInt()
        val headerPart = ByteArrayInputStream(h, from, HEADER - from)
        return SequenceInputStream(headerPart, source.openRead(plainOffsetFor(fromContainerOffset)))
    }

    override fun decoder(sink: PlainSink, plainSize: Long, fromContainerOffset: Long): OutputStream {
        val out = sink.openWrite(plainOffsetFor(fromContainerOffset))
        val checkHeader = fromContainerOffset == 0L
        return object : OutputStream() {
            private var headerLeft = maxOf(0L, HEADER - fromContainerOffset).toInt()
            private val hdr = ByteArray(HEADER)
            private var hdrPos = 0

            override fun write(b: Int) = write(byteArrayOf(b.toByte()), 0, 1)

            override fun write(b: ByteArray, off: Int, len: Int) {
                var o = off
                var l = len
                if (headerLeft > 0) {
                    val take = minOf(headerLeft, l)
                    if (checkHeader) {
                        System.arraycopy(b, o, hdr, hdrPos, take)
                        hdrPos += take
                    }
                    headerLeft -= take
                    o += take
                    l -= take
                    if (headerLeft == 0 && checkHeader) validate()
                }
                if (l > 0) out.write(b, o, l)
            }

            private fun validate() {
                val bb = ByteBuffer.wrap(hdr)
                val magic = ByteArray(4).also { bb.get(it) }
                val ok = magic.contentEquals(MAGIC) && bb.get() == VERSION && bb.get() == CIPHER_NONE &&
                    bb.short.toInt() == 0 && bb.long == plainSize
                if (!ok) throw IOException(Loc.t(R.string.the_blob_has_an_invalid_format))
            }

            override fun flush() = out.flush()
            override fun close() = out.close()
        }
    }
}
