package com.wds.storage.security

import com.wds.storage.R
import com.wds.storage.Loc
import android.content.Context
import android.util.Base64
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/**
 * Mã PIN 4-8 chữ số chặn thao tác xóa. Chỉ lưu băm PBKDF2-HMAC-SHA256 (muối ngẫu nhiên, 120k vòng).
 * Nhập sai từ lần thứ 5 thì bị khóa tạm: 30 giây, gấp đôi mỗi lần sai tiếp, tối đa 15 phút.
 */
class PinLock(context: Context) {
    private val prefs = context.getSharedPreferences("wds_pin", Context.MODE_PRIVATE)
    private val _enabled = MutableStateFlow(prefs.contains(KEY_HASH))
    val enabled: StateFlow<Boolean> = _enabled

    fun isSet(): Boolean = prefs.contains(KEY_HASH)

    fun lockedForMs(): Long =
        (prefs.getLong(KEY_LOCK_UNTIL, 0L) - System.currentTimeMillis()).coerceAtLeast(0L)

    /** true = đúng (hoặc chưa đặt PIN). Đang bị khóa tạm thì luôn false. */
    fun verify(pin: String): Boolean {
        val stored = prefs.getString(KEY_HASH, null) ?: return true
        if (lockedForMs() > 0) return false
        // Trống/sai định dạng: PBKDF2 của Android ném lỗi với mật khẩu rỗng. Không tính là một lần nhập sai.
        if (!valid(pin)) return false
        val salt = Base64.decode(prefs.getString(KEY_SALT, "") ?: "", Base64.NO_WRAP)
        val ok = MessageDigest.isEqual(hash(pin, salt), Base64.decode(stored, Base64.NO_WRAP))
        val e = prefs.edit()
        if (ok) {
            e.putInt(KEY_FAILS, 0).putLong(KEY_LOCK_UNTIL, 0L)
        } else {
            val fails = prefs.getInt(KEY_FAILS, 0) + 1
            e.putInt(KEY_FAILS, fails)
            if (fails >= FREE_TRIES) {
                val lock = (BASE_LOCK_MS shl (fails - FREE_TRIES).coerceAtMost(8)).coerceAtMost(MAX_LOCK_MS)
                e.putLong(KEY_LOCK_UNTIL, System.currentTimeMillis() + lock)
            }
        }
        e.apply()
        return ok
    }

    fun set(pin: String) {
        require(valid(pin)) { Loc.t(R.string.pin_must_be_4_8_digits) }
        val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }
        prefs.edit()
            .putString(KEY_SALT, Base64.encodeToString(salt, Base64.NO_WRAP))
            .putString(KEY_HASH, Base64.encodeToString(hash(pin, salt), Base64.NO_WRAP))
            .putInt(KEY_FAILS, 0)
            .putLong(KEY_LOCK_UNTIL, 0L)
            .apply()
        _enabled.value = true
    }

    /** Gọi sau khi đã verify() thành công. */
    fun clear() {
        prefs.edit().clear().apply()
        _enabled.value = false
    }

    private fun hash(pin: String, salt: ByteArray): ByteArray =
        SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
            .generateSecret(PBEKeySpec(pin.toCharArray(), salt, ITERATIONS, 256)).encoded

    companion object {
        const val MIN_LEN = 4
        const val MAX_LEN = 8
        private const val ITERATIONS = 120_000
        private const val FREE_TRIES = 5
        private const val BASE_LOCK_MS = 30_000L
        private const val MAX_LOCK_MS = 15 * 60_000L
        private const val KEY_HASH = "hash"
        private const val KEY_SALT = "salt"
        private const val KEY_FAILS = "fails"
        private const val KEY_LOCK_UNTIL = "lock_until"

        fun valid(pin: String): Boolean = pin.length in MIN_LEN..MAX_LEN && pin.all { it in '0'..'9' }
    }
}
