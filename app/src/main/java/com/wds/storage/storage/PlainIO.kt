package com.wds.storage.storage

import com.wds.storage.R
import com.wds.storage.Loc
import android.content.ContentResolver
import android.net.Uri
import android.provider.OpenableColumns
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.security.DigestInputStream
import java.security.DigestOutputStream
import java.security.MessageDigest

interface PlainSource {
    fun openRead(offset: Long): InputStream
    /** Kích thước plaintext, -1 nếu không biết. */
    fun length(): Long
}

interface PlainSink {
    /** Mở để ghi tại offset; cắt bỏ phần dữ liệu từ offset trở đi. */
    fun openWrite(offset: Long): OutputStream
}

/** Đọc/ghi plaintext qua Storage Access Framework (Uri người dùng chọn), không tạo bản sao trung gian. */
class UriPlain(private val resolver: ContentResolver, private val uri: Uri) : PlainSource, PlainSink {

    override fun length(): Long {
        resolver.openFileDescriptor(uri, "r")?.use { if (it.statSize >= 0) return it.statSize }
        resolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { c ->
            if (c.moveToFirst() && !c.isNull(0)) return c.getLong(0)
        }
        return -1
    }

    override fun openRead(offset: Long): InputStream {
        val pfd = resolver.openFileDescriptor(uri, "r") ?: throw IOException(Loc.t(R.string.couldn_t_open_the_file_for))
        val fis = FileInputStream(pfd.fileDescriptor)
        try {
            if (offset > 0) {
                try {
                    fis.channel.position(offset)
                } catch (e: IOException) {
                    skipFully(fis, offset)
                }
            }
        } catch (e: Exception) {
            runCatching { fis.close() }
            runCatching { pfd.close() }
            throw e
        }
        return object : FilterInputStream(fis) {
            override fun close() {
                try { super.close() } finally { pfd.close() }
            }
        }
    }

    override fun openWrite(offset: Long): OutputStream {
        val pfd = try {
            resolver.openFileDescriptor(uri, if (offset == 0L) "rwt" else "rw")
        } catch (e: Exception) {
            resolver.openFileDescriptor(uri, "rw")
        } ?: throw IOException(Loc.t(R.string.couldn_t_open_the_file_for_2))
        val fos = FileOutputStream(pfd.fileDescriptor)
        try {
            runCatching { fos.channel.truncate(offset) } // một số provider không hỗ trợ; "rwt" đã cắt khi offset = 0
            if (offset > 0) fos.channel.position(offset)
        } catch (e: Exception) {
            runCatching { fos.close() }
            runCatching { pfd.close() }
            throw e
        }
        return object : OutputStream() {
            override fun write(b: Int) = fos.write(b)
            override fun write(b: ByteArray, off: Int, len: Int) = fos.write(b, off, len)
            override fun flush() = fos.flush()
            override fun close() {
                try {
                    runCatching { fos.fd.sync() }
                    fos.close()
                } finally {
                    pfd.close()
                }
            }
        }
    }

    private fun skipFully(s: InputStream, n: Long) {
        var left = n
        while (left > 0) {
            val k = s.skip(left)
            if (k <= 0) {
                if (s.read() < 0) throw IOException(Loc.t(R.string.ran_out_of_data_while_seeking))
                left--
            } else {
                left -= k
            }
        }
    }
}

/**
 * Băm plaintext trong lúc đọc. digest phải đã được nạp phần [0, fedOffset) trước đó,
 * và chỉ mở đúng tại fedOffset để băm liền mạch.
 */
class HashingPlainSource(
    private val inner: PlainSource,
    private val digest: MessageDigest,
    private val fedOffset: Long,
) : PlainSource {
    override fun length() = inner.length()
    override fun openRead(offset: Long): InputStream {
        check(offset == fedOffset) { Loc.t(R.string.non_contiguous_hashing_opened_at_fed, offset, fedOffset) }
        return DigestInputStream(inner.openRead(offset), digest)
    }
}

class HashingPlainSink(private val inner: PlainSink, private val digest: MessageDigest) : PlainSink {
    override fun openWrite(offset: Long): OutputStream = DigestOutputStream(inner.openWrite(offset), digest)
}

/** Ghi plaintext ra một java.io.File (dùng cho bộ nhớ đệm xem trước); chỉ hỗ trợ ghi từ đầu. */
class FilePlainSink(private val file: java.io.File) : PlainSink {
    override fun openWrite(offset: Long): OutputStream {
        require(offset == 0L) { Loc.t(R.string.fileplainsink_only_writes_from_the_start) }
        return FileOutputStream(file, false)
    }
}
