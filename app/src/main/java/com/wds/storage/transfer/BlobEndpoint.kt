package com.wds.storage.transfer

import com.wds.storage.database.DeviceDao
import com.wds.storage.network.Frames
import com.wds.storage.rendezvous.PeerDialer
import com.wds.storage.network.PeerConnection
import com.wds.storage.network.jsonOf
import com.wds.storage.security.Crypto
import com.wds.storage.storage.BlobException
import com.wds.storage.storage.BlobStat
import com.wds.storage.storage.BlobStore
import com.wds.storage.storage.DownloadSession
import com.wds.storage.storage.UploadSession
import org.json.JSONObject
import java.io.Closeable

/**
 * Nơi chứa blob: máy này (BlobStore trực tiếp) hoặc máy khác (qua TLS). TransferEngine chỉ làm việc
 * với giao diện này nên mọi tổ hợp nguồn/đích dùng chung một đường code.
 */
interface BlobEndpoint : Closeable {
    suspend fun stat(blobId: String): BlobStat
    suspend fun openUpload(blobId: String, size: Long, offset: Long, claimHash: String?): UploadSession
    suspend fun openDownload(blobId: String, offset: Long): DownloadSession
    suspend fun delete(blobId: String)
    suspend fun claim(blobId: String, secret: ByteArray)

    /** Giữ chỗ blob ở máy này và cho phép máy có dấu vân tay delegateFingerprint ghi vào. */
    suspend fun grant(blobId: String, size: Long, sha256: String, claimHash: String?, delegateFingerprint: String)

    /** Băm lại blob trên đĩa của máy lưu trữ; true nếu còn nguyên vẹn. */
    suspend fun verify(blobId: String): Boolean

    /**
     * Yêu cầu máy này chuyển blob trực tiếp sang thiết bị targetDeviceId (máy này tự dùng ghép nối của nó).
     * onProgress nhận số byte đã tới đích.
     */
    suspend fun push(blobId: String, targetDeviceId: String, onProgress: suspend (Long) -> Unit)
}

class LocalBlobEndpoint(private val store: BlobStore, private val owner: String) : BlobEndpoint {
    override suspend fun stat(blobId: String) = store.stat(owner, blobId)
    override suspend fun openUpload(blobId: String, size: Long, offset: Long, claimHash: String?) =
        store.openWriter(owner, blobId, size, offset, claimHash)
    override suspend fun openDownload(blobId: String, offset: Long) = store.openReader(owner, blobId, offset)
    override suspend fun delete(blobId: String) = store.delete(owner, blobId)
    override suspend fun claim(blobId: String, secret: ByteArray) = store.claim(owner, blobId, secret)
    override suspend fun grant(blobId: String, size: Long, sha256: String, claimHash: String?, delegateFingerprint: String) =
        store.grant(owner, blobId, size, sha256, claimHash, delegateFingerprint)
    override suspend fun verify(blobId: String) = store.verify(owner, blobId)
    override suspend fun push(blobId: String, targetDeviceId: String, onProgress: suspend (Long) -> Unit) {
        throw BlobException("unsupported") // máy này là nguồn thì copy trực tiếp qua BlobCopier
    }
    override fun close() {}
}

class RemoteBlobEndpoint(private val conn: PeerConnection) : BlobEndpoint {

    private fun check(r: JSONObject): JSONObject {
        if (r.optString("t") == "error") throw BlobException(r.optString("reason", "error"))
        return r
    }

    private fun call(msg: JSONObject): JSONObject {
        conn.send(msg)
        return check(conn.receive())
    }

    override suspend fun stat(blobId: String): BlobStat {
        val r = call(jsonOf("t" to "blob_stat", "blobId" to blobId))
        return BlobStat(r.getBoolean("exists"), r.getBoolean("complete"), r.getLong("length"), r.getLong("size"))
    }

    override suspend fun openUpload(blobId: String, size: Long, offset: Long, claimHash: String?): UploadSession {
        call(jsonOf("t" to "blob_put", "blobId" to blobId, "size" to size, "offset" to offset, "claim" to claimHash))
        return object : UploadSession {
            override fun write(buf: ByteArray, off: Int, len: Int) = conn.sendFrame(buf, off, len)

            override suspend fun finish(sha256Hex: String) {
                conn.sendEnd()
                conn.send(jsonOf("t" to "blob_end", "sha256" to sha256Hex))
                val r = check(conn.receive())
                if (r.optString("t") != "blob_done") throw BlobException("protocol")
            }

            override fun close() {}
        }
    }

    override suspend fun openDownload(blobId: String, offset: Long): DownloadSession {
        val r = call(jsonOf("t" to "blob_get", "blobId" to blobId, "offset" to offset))
        val total = r.getLong("size")
        val hash = r.optString("sha256", "")
        return object : DownloadSession {
            override val size = total
            override val sha256 = hash

            override fun read(buf: ByteArray): Int {
                val n = conn.receiveFrame(buf)
                return if (n == 0) -1 else n
            }

            override fun close() {}
        }
    }

    override suspend fun delete(blobId: String) {
        call(jsonOf("t" to "blob_delete", "blobId" to blobId))
    }

    override suspend fun claim(blobId: String, secret: ByteArray) {
        call(jsonOf("t" to "blob_claim", "blobId" to blobId, "secret" to Crypto.b64(secret)))
    }

    override suspend fun grant(blobId: String, size: Long, sha256: String, claimHash: String?, delegateFingerprint: String) {
        call(
            jsonOf(
                "t" to "blob_grant", "blobId" to blobId, "size" to size, "sha256" to sha256,
                "claim" to claimHash, "delegate" to delegateFingerprint,
            )
        )
    }

    override suspend fun verify(blobId: String): Boolean =
        call(jsonOf("t" to "blob_verify", "blobId" to blobId)).getBoolean("ok")

    override suspend fun push(blobId: String, targetDeviceId: String, onProgress: suspend (Long) -> Unit) {
        conn.send(jsonOf("t" to "blob_push", "blobId" to blobId, "target" to targetDeviceId))
        while (true) {
            val r = check(conn.receive())
            when (r.optString("t")) {
                "push_progress" -> onProgress(r.getLong("bytes"))
                "push_done" -> return
                else -> throw BlobException("protocol")
            }
        }
    }

    override fun close() = conn.close()
}

/**
 * Sao chép nguyên byte container từ endpoint nguồn sang endpoint đích, resume theo số byte đích đang có.
 * Không cần khóa: container là byte mờ. Đích xác minh SHA-256 do nguồn cung cấp.
 */
object BlobCopier {
    suspend fun copy(
        src: BlobEndpoint,
        dst: BlobEndpoint,
        blobId: String,
        claimHash: String?,
        onProgress: suspend (Long) -> Unit,
    ) {
        val st = dst.stat(blobId)
        val start = if (st.exists) st.length else 0L
        src.openDownload(blobId, start).use { dl ->
            if (st.exists && st.size != dl.size) throw BlobException("size_mismatch")
            dst.openUpload(blobId, dl.size, start, claimHash).use { up ->
                val buf = ByteArray(Frames.SIZE)
                var pos = start
                onProgress(pos)
                while (true) {
                    val n = dl.read(buf)
                    if (n < 0) break
                    up.write(buf, 0, n)
                    pos += n
                    onProgress(pos)
                }
                if (pos != dl.size) throw BlobException("incomplete")
                up.finish(dl.sha256)
            }
        }
    }
}

/**
 * Chạy ở máy lưu trữ nguồn: đẩy blob của owner sang máy lưu trữ đích bằng ghép nối của chính máy này.
 * Máy đích đã được owner grant nên chấp nhận máy này là bên ghi được ủy quyền.
 */
class PushService(
    private val store: BlobStore,
    private val dialer: PeerDialer,
    private val devices: DeviceDao,
) {
    suspend fun push(owner: String, blobId: String, targetDeviceId: String, onProgress: suspend (Long) -> Unit) {
        val dev = devices.get(targetDeviceId)
        if (dev == null || dev.isLocal || dev.fingerprint == null) throw BlobException("target_unknown")
        val conn = try {
            dialer.connect(dev)
        } catch (e: java.io.IOException) {
            throw BlobException("target_unreachable")
        }
        conn.setTimeout(120_000)
        conn.use {
            BlobCopier.copy(LocalBlobEndpoint(store, owner), RemoteBlobEndpoint(it), blobId, null, onProgress)
        }
    }
}
