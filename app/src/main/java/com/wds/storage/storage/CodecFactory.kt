package com.wds.storage.storage

import com.wds.storage.R
import com.wds.storage.Loc
import com.wds.storage.database.FileEntity
import com.wds.storage.security.Crypto
import com.wds.storage.security.KeyVault
import org.json.JSONObject
import java.io.IOException

/** Khóa của một file ở dạng rõ, chỉ dùng tạm khi xuất/nhập bản sao lưu. */
class FileKeyMaterial(
    val cipher: String,
    val segment: Int,
    val noncePrefix: ByteArray?,
    val dek: ByteArray?,
)

/**
 * Tạo codec cho file mới (luôn AES-256-GCM) và dựng lại codec từ FileEntity.
 * Tệp cũ ở Giai đoạn 3 (cipher "none") vẫn đọc được.
 */
class CodecFactory(private val vault: KeyVault) {

    fun forNewFile(fileId: String, plainSize: Long): BlobCodec {
        val dek = vault.newDek()
        val prefix = Crypto.random(8)
        val info = infoFor(fileId, FileKeyMaterial(AES, AesGcmCodec.DEFAULT_SEGMENT, prefix, dek))
        return AesGcmCodec(dek, prefix, plainSize, AesGcmCodec.DEFAULT_SEGMENT, info)
    }

    fun fromFile(file: FileEntity): BlobCodec {
        val json = file.encryptionInfo ?: return NoneCodec
        val o = JSONObject(json)
        return when (val cipher = o.optString("cipher", "none")) {
            "none" -> NoneCodec
            AES -> {
                val seg = o.getInt("seg")
                if (seg !in 4096..(1 shl 20)) throw IOException(Loc.t(R.string.invalid_chunk_size))
                val prefix = Crypto.unb64(o.getString("np"))
                if (prefix.size != 8) throw IOException(Loc.t(R.string.invalid_nonce_prefix))
                val dek = vault.unwrap(file.fileId, Crypto.unb64(o.getString("wk")))
                AesGcmCodec(dek, prefix, file.size, seg, json)
            }
            else -> throw IOException(Loc.t(R.string.unsupported_algorithm, cipher))
        }
    }

    fun keyMaterial(file: FileEntity): FileKeyMaterial {
        val json = file.encryptionInfo ?: return FileKeyMaterial("none", 0, null, null)
        val o = JSONObject(json)
        return when (val cipher = o.optString("cipher", "none")) {
            "none" -> FileKeyMaterial("none", 0, null, null)
            AES -> FileKeyMaterial(
                AES, o.getInt("seg"), Crypto.unb64(o.getString("np")),
                vault.unwrap(file.fileId, Crypto.unb64(o.getString("wk"))),
            )
            else -> throw IOException(Loc.t(R.string.unsupported_algorithm, cipher))
        }
    }

    /** encryptionInfo lưu trên máy này: DEK được bọc bằng khóa chủ Keystore của máy này. */
    fun infoFor(fileId: String, km: FileKeyMaterial): String {
        if (km.cipher == "none") return NoneCodec.infoJson()
        val dek = km.dek ?: throw IOException(Loc.t(R.string.missing_dek))
        val prefix = km.noncePrefix ?: throw IOException(Loc.t(R.string.missing_nonce_prefix))
        return JSONObject()
            .put("v", 1).put("cipher", AES).put("seg", km.segment)
            .put("np", Crypto.b64(prefix))
            .put("wk", Crypto.b64(vault.wrap(fileId, dek)))
            .toString()
    }

    private companion object {
        const val AES = "aes-256-gcm"
    }
}
