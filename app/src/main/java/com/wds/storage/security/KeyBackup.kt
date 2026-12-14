package com.wds.storage.security

import com.wds.storage.R
import com.wds.storage.Loc
import com.wds.storage.database.FileDao
import com.wds.storage.database.FileEntity
import com.wds.storage.database.FileStatus
import com.wds.storage.database.ReplicaDao
import com.wds.storage.database.ReplicaEntity
import com.wds.storage.database.ReplicaState
import com.wds.storage.storage.CodecFactory
import com.wds.storage.storage.FileKeyMaterial
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.security.GeneralSecurityException
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Sao lưu khóa bằng passphrase. Tệp sao lưu chứa danh mục file (tên, kích thước, vị trí các bản sao, blob, hash)
 * và DEK của từng file, được mã hóa AES-256-GCM bằng khóa dẫn xuất từ passphrase qua PBKDF2-HMAC-SHA256
 * (600.000 vòng, salt 16 byte ngẫu nhiên). Không có passphrase thì không đọc được; cũng không có cách
 * nào khôi phục passphrase. Phải cất tệp này ngoài điện thoại.
 *
 * Nhập lại bản sao lưu sẽ bọc DEK bằng khóa chủ Keystore của máy hiện tại, nên dùng được trên máy mới.
 * Để truy cập lại blob còn nằm trên các máy lưu trữ, dùng thêm bước "nhận lại quyền sở hữu".
 */
class KeyBackup(
    private val fileDao: FileDao,
    private val replicaDao: ReplicaDao,
    private val codecs: CodecFactory,
) {

    suspend fun export(passphrase: CharArray): ByteArray = withContext(Dispatchers.Default) {
        val files = fileDao.all().filter { it.status == FileStatus.STORED }
        val arr = JSONArray()
        val allReplicas = replicaDao.all().groupBy { it.fileId }
        for (f in files) {
            val km = codecs.keyMaterial(f)
            val reps = JSONArray()
            allReplicas[f.fileId].orEmpty().filter { it.state == ReplicaState.STORED }.forEach { reps.put(it.deviceId) }
            arr.put(
                JSONObject()
                    .put("fileId", f.fileId).put("name", f.originalName).put("size", f.size)
                    .put("mime", f.mimeType).put("sha256", f.sha256 ?: JSONObject.NULL)
                    .put("createdAt", f.createdAt).put("device", f.storageDeviceId)
                    .put("replicas", reps)
                    .put("blobId", f.blobId).put("blobSize", f.blobSize)
                    .put("blobSha256", f.blobSha256 ?: JSONObject.NULL)
                    .put("cipher", km.cipher).put("seg", km.segment)
                    .put("np", km.noncePrefix?.let { Crypto.b64(it) } ?: JSONObject.NULL)
                    .put("dek", km.dek?.let { Crypto.b64(it) } ?: JSONObject.NULL)
            )
        }
        val payload = JSONObject().put("v", 1).put("createdAt", System.currentTimeMillis()).put("files", arr)

        val salt = Crypto.random(16)
        val nonce = Crypto.random(12)
        val key = derive(passphrase, salt, ITERATIONS)
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, nonce))
        c.updateAAD(AAD)
        val ct = c.doFinal(payload.toString().toByteArray(Charsets.UTF_8))
        JSONObject()
            .put("format", FORMAT).put("v", 1).put("kdf", "PBKDF2-HMAC-SHA256").put("iter", ITERATIONS)
            .put("salt", Crypto.b64(salt)).put("nonce", Crypto.b64(nonce)).put("ct", Crypto.b64(ct))
            .toString().toByteArray(Charsets.UTF_8)
    }

    /** Trả về số tệp được khôi phục. */
    suspend fun import(passphrase: CharArray, data: ByteArray): Int = withContext(Dispatchers.Default) {
        val env = try {
            JSONObject(String(data, Charsets.UTF_8))
        } catch (e: Exception) {
            throw IOException(Loc.t(R.string.this_isn_t_a_valid_key))
        }
        if (env.optString("format") != FORMAT || env.optInt("v") != 1) throw IOException(Loc.t(R.string.unsupported_backup_format))
        val iter = env.getInt("iter")
        if (iter !in 100_000..5_000_000) throw IOException(Loc.t(R.string.invalid_kdf_parameters))
        val key = derive(passphrase, Crypto.unb64(env.getString("salt")), iter)
        val plain = try {
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, Crypto.unb64(env.getString("nonce"))))
            c.updateAAD(AAD)
            c.doFinal(Crypto.unb64(env.getString("ct")))
        } catch (e: GeneralSecurityException) {
            throw IOException(Loc.t(R.string.wrong_passphrase_or_the_backup_file))
        }
        val files = JSONObject(String(plain, Charsets.UTF_8)).getJSONArray("files")
        var count = 0
        for (i in 0 until files.length()) {
            val o = files.getJSONObject(i)
            val fileId = o.getString("fileId")
            val km = FileKeyMaterial(
                cipher = o.getString("cipher"),
                segment = o.optInt("seg"),
                noncePrefix = o.strOrNull("np")?.let { Crypto.unb64(it) },
                dek = o.strOrNull("dek")?.let { Crypto.unb64(it) },
            )
            fileDao.upsert(
                FileEntity(
                    fileId = fileId, originalName = o.getString("name"), size = o.getLong("size"),
                    mimeType = o.getString("mime"), sha256 = o.strOrNull("sha256"),
                    createdAt = o.getLong("createdAt"), storageDeviceId = o.getString("device"),
                    status = FileStatus.STORED, encryptionInfo = codecs.infoFor(fileId, km),
                    blobId = o.getString("blobId"), blobSize = o.getLong("blobSize"),
                    blobSha256 = o.strOrNull("blobSha256"),
                )
            )
            // Bản cũ (trước Giai đoạn 5) không có danh sách bản sao: coi như chỉ nằm ở thiết bị chính.
            val reps = o.optJSONArray("replicas")
            val devices = buildList {
                if (reps != null) for (j in 0 until reps.length()) add(reps.getString(j))
                if (isEmpty()) add(o.getString("device"))
            }
            val now = System.currentTimeMillis()
            for (d in devices) replicaDao.upsert(ReplicaEntity(fileId, d, ReplicaState.STORED, now))
            count++
        }
        count
    }

    private fun JSONObject.strOrNull(k: String): String? = if (isNull(k)) null else getString(k)

    private fun derive(passphrase: CharArray, salt: ByteArray, iterations: Int): ByteArray {
        val spec = PBEKeySpec(passphrase, salt, iterations, 256)
        try {
            return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
    }

    companion object {
        const val FORMAT = "WDS-KEYS"
        const val ITERATIONS = 600_000
        const val MIN_PASSPHRASE = 12
        private val AAD = "WDS-KEYS-v1".toByteArray()
    }
}
