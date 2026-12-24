package com.wds.storage.security

import java.nio.ByteBuffer
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

object Crypto {
    private val rng = SecureRandom()

    fun random(n: Int): ByteArray = ByteArray(n).also(rng::nextBytes)

    fun str(s: String): ByteArray = s.toByteArray(Charsets.UTF_8)

    private fun lenPrefix(b: ByteArray): ByteArray = ByteBuffer.allocate(4).putInt(b.size).array()

    /** SHA-256 trên các phần có tiền tố độ dài, để tránh nhập nhằng khi ghép chuỗi. */
    fun sha256(vararg parts: ByteArray): ByteArray {
        val md = MessageDigest.getInstance("SHA-256")
        parts.forEach { md.update(lenPrefix(it)); md.update(it) }
        return md.digest()
    }

    fun hmac(key: ByteArray, vararg parts: ByteArray): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(key, "HmacSHA256"))
        parts.forEach { mac.update(lenPrefix(it)); mac.update(it) }
        return mac.doFinal()
    }

    fun hex(b: ByteArray): String = b.joinToString("") { "%02x".format(it) }

    /** Dấu vân tay chứng chỉ: SHA-256 của DER, dạng hex chữ thường. */
    fun sha256Hex(b: ByteArray): String = hex(MessageDigest.getInstance("SHA-256").digest(b))

    fun equal(a: ByteArray, b: ByteArray): Boolean = MessageDigest.isEqual(a, b)

    fun b64(b: ByteArray): String = Base64.getUrlEncoder().encodeToString(b)
    fun unb64(s: String): ByteArray = Base64.getUrlDecoder().decode(s)

    /** Cam kết của bên chủ (host) trong giao thức PIN: khóa Na trước khi biết Nb. */
    fun pinCommit(na: ByteArray, fpHost: String, fpClient: String): ByteArray =
        sha256(str("WDS-COMMIT"), na, str(fpHost), str(fpClient))

    /** Mã 6 chữ số hiển thị trên máy chủ và do người dùng nhập vào máy kia. */
    fun pinCode(fpHost: String, fpClient: String, na: ByteArray, nb: ByteArray): String {
        val h = sha256(str("WDS-SAS"), str(fpHost), str(fpClient), na, nb)
        val v = ByteBuffer.wrap(h).int.toLong() and 0xFFFFFFFFL
        return "%06d".format(v % 1_000_000L)
    }

    /** Mã 6 chữ số chiều ngược: hiển thị trên máy xin ghép, chủ máy nhập vào máy chủ. */
    fun pinReverseCode(fpHost: String, fpClient: String, na: ByteArray, nb: ByteArray): String {
        val h = sha256(str("WDS-SAS-REV"), str(fpHost), str(fpClient), na, nb)
        val v = ByteBuffer.wrap(h).int.toLong() and 0xFFFFFFFFL
        return "%06d".format(v % 1_000_000L)
    }

    fun pinConfirmMac(code: String, na: ByteArray, nb: ByteArray, fpHost: String, fpClient: String): ByteArray {
        val key = sha256(str("WDS-KEY"), str(code), na, nb)
        return hmac(key, str("WDS-CONFIRM"), str(fpHost), str(fpClient))
    }

    fun qrMac(secret: ByteArray, fpHost: String, fpClient: String, nb: ByteArray): ByteArray =
        hmac(secret, str("WDS-QR"), str(fpHost), str(fpClient), nb)
}
