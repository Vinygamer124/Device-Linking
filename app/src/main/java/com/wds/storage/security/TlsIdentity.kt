package com.wds.storage.security

import com.wds.storage.R
import com.wds.storage.Loc
import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import com.wds.storage.iroh.IrohNative
import java.io.File
import java.io.IOException
import java.security.KeyStore
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Danh tính của máy = khóa Ed25519 của Iroh. [fingerprint] là EndpointId (khóa công khai, 64 ký tự hex)
 * và thay cho "dấu vân tay chứng chỉ TLS" cũ ở mọi nơi trong app (cơ sở dữ liệu, mã QR, PIN, quyền blob).
 *
 * Khóa bí mật 32 byte nằm trong filesDir, mã hóa AES-GCM bằng khóa không xuất được của Android Keystore.
 * (Tên lớp giữ nguyên để không phải đổi các nơi dùng.)
 */
class TlsIdentity(private val context: Context) {
    private val lock = Any()
    @Volatile private var secret: ByteArray? = null

    private val file get() = File(context.filesDir, FILE)

    fun ensure() {
        if (secret != null) return
        synchronized(lock) { if (secret == null) secret = loadOrCreate() }
    }

    /** Bản sao khóa bí mật 32 byte, chỉ để đưa cho thư viện Iroh. */
    fun secretKey(): ByteArray {
        ensure()
        return secret!!.copyOf()
    }

    /** EndpointId của máy này (64 hex thường). */
    val fingerprint: String by lazy {
        ensure()
        IrohNative.nativeIdFromSecret(secret!!)
    }

    private fun loadOrCreate(): ByteArray {
        if (file.exists()) {
            try {
                val blob = file.readBytes()
                if (blob.size > IV_LEN) {
                    val c = Cipher.getInstance("AES/GCM/NoPadding")
                    c.init(Cipher.DECRYPT_MODE, wrapKey(), GCMParameterSpec(128, blob, 0, IV_LEN))
                    val s = c.doFinal(blob, IV_LEN, blob.size - IV_LEN)
                    if (s.size == 32) return s
                }
            } catch (e: Exception) {
                // Khóa Keystore đã mất (xóa dữ liệu, khôi phục sang máy khác): phải tạo danh tính mới.
            }
        }
        val s = ByteArray(32).also { SecureRandom().nextBytes(it) }
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, wrapKey())
        val out = c.iv + c.doFinal(s)
        val tmp = File(file.parentFile, "$FILE.tmp")
        tmp.writeBytes(out)
        if (!tmp.renameTo(file)) throw IOException(Loc.t(R.string.couldn_t_save_the_identity))
        return s
    }

    private fun wrapKey(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        if (!ks.containsAlias(ALIAS)) {
            val spec = KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
            KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
                .apply { init(spec) }
                .generateKey()
        }
        return ks.getKey(ALIAS, null) as? SecretKey ?: throw IOException(Loc.t(R.string.couldn_t_access_the_keystore_key))
    }

    private companion object {
        const val FILE = "iroh_identity.bin"
        const val ALIAS = "wds_iroh_identity_v1"
        const val IV_LEN = 12
    }
}
