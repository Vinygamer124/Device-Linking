package com.wds.storage.security

import com.wds.storage.R
import com.wds.storage.Loc
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.io.IOException
import java.security.GeneralSecurityException
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Khóa chủ (master key) AES-256 nằm trong Android Keystore, không xuất được.
 * Mỗi file có một DEK ngẫu nhiên 256 bit; DEK chỉ được lưu dưới dạng đã bọc bằng khóa chủ
 * (AES-GCM, AAD = fileId nên không thể hoán đổi khóa giữa các file) trong FileEntity.encryptionInfo
 * trên máy chủ sở hữu. Không có DEK nào nằm trên máy lưu trữ hay cạnh dữ liệu đã mã hóa.
 */
class KeyVault {
    private val lock = Any()

    private fun keyStore(): KeyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }

    fun ensure() = synchronized(lock) {
        if (!keyStore().containsAlias(ALIAS)) {
            val spec = KeyGenParameterSpec.Builder(
                ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
            KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
                .apply { init(spec) }
                .generateKey()
        }
    }

    private fun masterKey(): SecretKey {
        ensure()
        return keyStore().getKey(ALIAS, null) as? SecretKey ?: throw IOException(Loc.t(R.string.couldn_t_access_the_master_key))
    }

    fun newDek(): ByteArray = Crypto.random(32)

    /** Trả về iv(12) || ciphertext+tag. */
    fun wrap(fileId: String, dek: ByteArray): ByteArray = try {
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, masterKey())
        c.updateAAD(Crypto.str(fileId))
        c.iv + c.doFinal(dek)
    } catch (e: GeneralSecurityException) {
        throw IOException(Loc.t(R.string.couldn_t_wrap_the_file_key), e)
    }

    fun unwrap(fileId: String, wrapped: ByteArray): ByteArray {
        if (wrapped.size <= IV_LEN) throw IOException(Loc.t(R.string.invalid_wrapped_key))
        return try {
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.DECRYPT_MODE, masterKey(), GCMParameterSpec(128, wrapped, 0, IV_LEN))
            c.updateAAD(Crypto.str(fileId))
            c.doFinal(wrapped, IV_LEN, wrapped.size - IV_LEN)
        } catch (e: GeneralSecurityException) {
            throw IOException(
                Loc.t(R.string.couldn_t_unwrap_the_file_key), e,
            )
        }
    }

    private companion object {
        const val ANDROID_KEYSTORE = "AndroidKeyStore"
        const val ALIAS = "wds_master_v1"
        const val IV_LEN = 12
    }
}
