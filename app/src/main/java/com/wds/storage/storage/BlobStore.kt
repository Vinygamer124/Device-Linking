package com.wds.storage.storage

import com.wds.storage.R
import com.wds.storage.Loc
import com.wds.storage.database.BlobDao
import com.wds.storage.database.StoredBlobEntity
import com.wds.storage.security.Crypto
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.security.MessageDigest

/** Lỗi nghiệp vụ của kho blob; code được gửi qua giao thức và dịch ra thông báo ở UI. */
class BlobException(val code: String) : IOException(code)

data class BlobStat(val exists: Boolean, val complete: Boolean, val length: Long, val size: Long)

interface UploadSession : Closeable {
    fun write(buf: ByteArray, off: Int, len: Int)

    /** Xác minh SHA-256 của container rồi chốt blob. Ném BlobException("hash_mismatch") nếu sai. */
    suspend fun finish(sha256Hex: String)
}

interface DownloadSession : Closeable {
    val size: Long

    /** SHA-256 (hex) của toàn bộ container, đã được máy lưu trữ xác minh lúc nhận. */
    val sha256: String

    /** Số byte đọc được, -1 khi hết. */
    fun read(buf: ByteArray): Int
}

/**
 * Kho blob trong vùng riêng của app (filesDir/blobs). Mỗi blob là một file mờ tên UUID:
 *   <id>.part  đang nhận dở (hỗ trợ resume theo offset)
 *   <id>.blob  hoàn chỉnh và đã xác minh SHA-256
 * Không có tên gốc nào trên đĩa.
 *
 * Phân quyền theo dấu vân tay chứng chỉ:
 *  - owner: đọc, ghi, xóa, nhận lại quyền.
 *  - delegate (do owner chỉ định bằng grant): chỉ stat và ghi tiếp blob đó. Dùng khi một máy lưu trữ
 *    chuyển blob trực tiếp sang máy lưu trữ khác; quyền tự hết khi blob hoàn tất.
 * BlobStore không biết nội dung container là gì nên không phụ thuộc vào mã hóa.
 */
class BlobStore(
    private val dir: File,
    private val dao: BlobDao,
    /** Dung lượng còn có thể giữ chỗ (đã trừ phần đã giữ). */
    private val freeBytes: suspend () -> Long,
    /** Hạn mức cho một chủ sở hữu; <= 0 là không giới hạn. */
    private val ownerLimit: (String) -> Long = { 0L },
) {
    private val mutex = Mutex()

    /**
     * Mỗi blob chỉ có MỘT bên ghi hoạt động. Bên ghi mới (ví dụ owner thử lại sau khi mạng đứt trong lúc kết nối cũ
     * còn treo chờ timeout) thay thế bên cũ: bên cũ bị đóng file nên lần ghi kế tiếp lỗi. Trước đây hai bên ghi cùng
     * lúc có thể cắt/ghi chồng lên nhau, bị hash bắt lại nhưng làm hỏng cả lần truyền.
     */
    private class Slot {
        @Volatile var aborted = false
        @Volatile var raf: RandomAccessFile? = null
        fun abort() { aborted = true; runCatching { raf?.close() } }
    }
    private val slots = java.util.concurrent.ConcurrentHashMap<String, Slot>()

    init { dir.mkdirs() }

    /** Gọi trong [mutex], trước khi giữ chỗ blob mới. */
    private suspend fun requireSpace(owner: String, size: Long) {
        val limit = ownerLimit(owner)
        if (limit > 0 && size > limit - dao.reservedBy(owner)) throw BlobException("peer_quota")
        if (size > freeBytes()) throw BlobException("no_space")
    }

    private fun requireId(id: String) {
        if (!ID.matches(id)) throw BlobException("bad_id")
    }

    private fun part(id: String) = File(dir, "$id.part")
    private fun blob(id: String) = File(dir, "$id.blob")

    private suspend fun rowFor(caller: String, id: String, allowDelegate: Boolean = false): StoredBlobEntity? {
        requireId(id)
        val row = dao.get(id) ?: return null
        if (row.ownerFingerprint == caller) return row
        if (allowDelegate && row.delegateFingerprint != null && row.delegateFingerprint == caller) return row
        throw BlobException("forbidden")
    }

    suspend fun stat(caller: String, id: String): BlobStat {
        val row = rowFor(caller, id, allowDelegate = true) ?: return BlobStat(false, false, 0, 0)
        val len = if (row.complete) row.size else part(id).length()
        return BlobStat(true, row.complete, len, row.size)
    }

    /**
     * Owner giữ chỗ blob trước và ủy quyền cho máy lưu trữ khác ghi vào. expectedSha256 (nếu có) được
     * đối chiếu lúc chốt, nên máy được ủy quyền không thể ghi dữ liệu khác với dữ liệu gốc.
     */
    suspend fun grant(owner: String, id: String, size: Long, expectedSha256: String, claimHash: String?, delegateFp: String) {
        if (size <= 0) throw BlobException("bad_size")
        mutex.withLock {
            val existing = rowFor(owner, id)
            if (existing != null) {
                if (existing.size != size) throw BlobException("size_mismatch")
                dao.upsert(existing.copy(delegateFingerprint = delegateFp))
            } else {
                requireSpace(owner, size)
                dao.upsert(
                    StoredBlobEntity(
                        id, owner, size, expectedSha256, false, System.currentTimeMillis(), claimHash, delegateFp,
                    )
                )
            }
        }
    }

    /**
     * Mở để ghi tiếp từ offset (phần sau offset bị cắt bỏ). Tạo mới nếu chưa có và giữ chỗ dung lượng.
     * Nếu blob đã hoàn chỉnh, writer chỉ dùng để xác nhận lại hash.
     */
    suspend fun openWriter(caller: String, id: String, size: Long, offset: Long, claimHash: String?): UploadSession {
        if (size <= 0) throw BlobException("bad_size")
        val slot = Slot()
        val row = mutex.withLock {
            val existing = rowFor(caller, id, allowDelegate = true)
            val r = if (existing != null) {
                if (existing.size != size) throw BlobException("size_mismatch")
                existing
            } else {
                requireSpace(caller, size)
                StoredBlobEntity(id, caller, size, "", false, System.currentTimeMillis(), claimHash).also { dao.upsert(it) }
            }
            if (!r.complete) slots.put(id, slot)?.abort() // thay thế bên ghi cũ (nếu có)
            r
        }
        if (row.complete) return Writer(row, null, null, row.size, slot)

        val raf = RandomAccessFile(part(id), "rw")
        slot.raf = raf
        try {
            if (slot.aborted) throw BlobException("superseded")
            if (offset < 0 || offset > raf.length()) throw BlobException("bad_offset")
            raf.setLength(offset)
            val digest = MessageDigest.getInstance("SHA-256")
            raf.seek(0)
            val buf = ByteArray(256 * 1024)
            var left = offset
            while (left > 0) { // nạp lại phần đã nhận để băm liền mạch
                if (slot.aborted) throw BlobException("superseded")
                val n = raf.read(buf, 0, minOf(buf.size.toLong(), left).toInt())
                if (n < 0) throw IOException(Loc.t(R.string.incomplete_blob_truncated))
                digest.update(buf, 0, n)
                left -= n
            }
            return Writer(row, raf, digest, offset, slot)
        } catch (e: Throwable) {
            runCatching { raf.close() }
            slots.remove(id, slot)
            throw e
        }
    }

    suspend fun openReader(owner: String, id: String, offset: Long): DownloadSession {
        val row = rowFor(owner, id) ?: throw BlobException("not_found")
        if (!row.complete) throw BlobException("not_ready")
        if (offset < 0 || offset > row.size) throw BlobException("bad_offset")
        val raf = RandomAccessFile(blob(id), "r")
        raf.seek(offset)
        return Reader(row.size, row.sha256, raf)
    }

    /** Băm lại toàn bộ blob trên đĩa và so với SHA-256 đã ghi nhận (phát hiện hỏng đĩa/bị sửa ngầm). */
    suspend fun verify(owner: String, id: String): Boolean {
        val row = rowFor(owner, id) ?: throw BlobException("not_found")
        if (!row.complete) return false
        val f = blob(id)
        if (!f.exists() || f.length() != row.size) return false
        val md = MessageDigest.getInstance("SHA-256")
        f.inputStream().use { s ->
            val buf = ByteArray(256 * 1024)
            while (true) {
                val n = s.read(buf)
                if (n < 0) break
                md.update(buf, 0, n)
            }
        }
        return Crypto.equal(Crypto.str(Crypto.hex(md.digest())), Crypto.str(row.sha256))
    }

    /**
     * Nhận lại quyền sở hữu: chủ mới (đã ghép nối) chứng minh biết bí mật dẫn xuất từ DEK của file.
     * Máy lưu trữ chỉ giữ SHA-256 của bí mật nên không thể tự suy ra khóa hay giả mạo quyền.
     */
    suspend fun claim(newOwner: String, id: String, secret: ByteArray) {
        requireId(id)
        mutex.withLock {
            val row = dao.get(id) ?: throw BlobException("not_found")
            if (row.ownerFingerprint == newOwner) return
            val expected = row.claimHash
            if (expected.isNullOrEmpty()) throw BlobException("no_claim")
            if (!Crypto.equal(Crypto.str(Crypto.sha256Hex(secret)), Crypto.str(expected))) throw BlobException("forbidden")
            dao.upsert(row.copy(ownerFingerprint = newOwner, delegateFingerprint = null))
        }
    }

    /** Xóa blob (idempotent). */
    suspend fun delete(owner: String, id: String) {
        rowFor(owner, id) ?: return
        discard(id)
    }

    private suspend fun discard(id: String) {
        slots.remove(id)?.abort()
        part(id).delete()
        blob(id).delete()
        dao.delete(id)
    }

    /** Dọn blob nhận dở không hoạt động quá maxAgeMs. */
    suspend fun cleanupStale(maxAgeMs: Long) {
        val now = System.currentTimeMillis()
        for (row in dao.incomplete()) {
            val touched = maxOf(row.createdAt, part(row.blobId).lastModified())
            if (now - touched > maxAgeMs) discard(row.blobId)
        }
    }

    private inner class Writer(
        private val row: StoredBlobEntity,
        private val raf: RandomAccessFile?,
        private val digest: MessageDigest?,
        private var written: Long,
        private val slot: Slot,
    ) : UploadSession {
        override fun write(buf: ByteArray, off: Int, len: Int) {
            val r = raf ?: throw BlobException("already_complete")
            if (slot.aborted) throw BlobException("superseded")
            if (written + len > row.size) throw BlobException("overflow")
            r.write(buf, off, len)
            digest!!.update(buf, off, len)
            written += len
        }

        override suspend fun finish(sha256Hex: String) {
            if (raf == null) {
                if (!Crypto.equal(Crypto.str(row.sha256), Crypto.str(sha256Hex))) throw BlobException("hash_mismatch")
                return
            }
            if (slot.aborted) throw BlobException("superseded")
            if (written != row.size) throw BlobException("incomplete")
            raf.fd.sync()
            raf.close()
            val actual = Crypto.hex(digest!!.digest())
            val matchesClaimed = Crypto.equal(Crypto.str(actual), Crypto.str(sha256Hex))
            // Nếu owner đã nêu hash mong đợi (grant), dữ liệu thực tế phải khớp, bất kể bên ghi khai gì.
            val matchesExpected = row.sha256.isEmpty() || Crypto.equal(Crypto.str(actual), Crypto.str(row.sha256))
            if (!matchesClaimed || !matchesExpected) {
                discard(row.blobId)
                throw BlobException("hash_mismatch")
            }
            if (!part(row.blobId).renameTo(blob(row.blobId))) throw IOException(Loc.t(R.string.couldn_t_finalize_the_blob))
            dao.upsert(row.copy(sha256 = actual, complete = true, delegateFingerprint = null))
        }

        override fun close() {
            runCatching { raf?.close() }
            slots.remove(row.blobId, slot)
        }
    }

    private class Reader(
        override val size: Long,
        override val sha256: String,
        private val raf: RandomAccessFile,
    ) : DownloadSession {
        override fun read(buf: ByteArray): Int = raf.read(buf)
        override fun close() = raf.close()
    }

    private companion object {
        /** Chỉ UUID: ngăn path traversal vì blobId đến từ mạng. */
        val ID = Regex("^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$")
    }
}
