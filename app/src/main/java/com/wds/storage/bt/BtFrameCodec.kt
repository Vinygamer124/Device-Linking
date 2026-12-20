package com.wds.storage.bt

import java.security.GeneralSecurityException
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * AES-256-GCM framing for the Bluetooth side link. The 32-byte key is generated per session by the controlled device and
 * handed to the controller INSIDE the already-authenticated Iroh/QUIC `rc_ok` reply, so only a paired device that has just
 * passed the normal remote-control checks can ever decrypt Bluetooth traffic (RFCOMM itself is opened "insecure", i.e.
 * without the system pairing dialog, and is treated as a hostile medium).
 *
 * Nonce = [direction:1][0:3][counter:8]. Each direction has its own counter that starts at 0 and only moves forward, so a
 * replayed or reordered frame fails authentication. Pure JVM (no Android classes) so it is unit-testable.
 */
class BtFrameCodec(key: ByteArray, private val isHost: Boolean) {
    init {
        require(key.size == 32) { "key must be 32 bytes" }
    }

    private val secret = SecretKeySpec(key, "AES")
    private var sendCtr = 0L
    private var recvCtr = 0L

    /** Must be called under the channel's send lock (the counter is the nonce). */
    @Synchronized
    fun seal(kind: Int, data: ByteArray, off: Int = 0, len: Int = data.size): ByteArray {
        val plain = ByteArray(1 + len)
        plain[0] = kind.toByte()
        System.arraycopy(data, off, plain, 1, len)
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, secret, GCMParameterSpec(TAG_BITS, nonce(if (isHost) DIR_HOST else DIR_CLIENT, sendCtr)))
        val out = c.doFinal(plain)
        sendCtr++
        return out
    }

    /** @throws GeneralSecurityException if the frame is forged, corrupted, replayed or out of order. */
    @Synchronized
    fun open(sealed: ByteArray): Pair<Int, ByteArray> {
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE, secret, GCMParameterSpec(TAG_BITS, nonce(if (isHost) DIR_CLIENT else DIR_HOST, recvCtr)))
        val plain = c.doFinal(sealed)
        if (plain.isEmpty()) throw GeneralSecurityException("empty frame")
        recvCtr++ // only after authentication succeeded
        return Pair(plain[0].toInt() and 0xFF, plain.copyOfRange(1, plain.size))
    }

    private fun nonce(dir: Int, ctr: Long): ByteArray {
        val n = ByteArray(12)
        n[0] = dir.toByte()
        for (i in 0 until 8) n[4 + i] = (ctr ushr (56 - 8 * i)).toByte()
        return n
    }

    companion object {
        /**
         * Key of ONE TCP side-link connection: HMAC-SHA256(sessionKey, "WDS-LINK-1" || hostNonce || clientNonce).
         * The session key is shared by every side link of a session, but each connection starts its frame counters at 0.
         * Mixing in two fresh random nonces (one from each end) gives every connection its own key, so a recorded
         * connection can never be replayed into a new one.
         */
        fun deriveLinkKey(sessionKey: ByteArray, hostNonce: ByteArray, clientNonce: ByteArray): ByteArray {
            val mac = Mac.getInstance("HmacSHA256")
            mac.init(SecretKeySpec(sessionKey, "HmacSHA256"))
            mac.update("WDS-LINK-1".toByteArray(Charsets.US_ASCII))
            mac.update(hostNonce)
            mac.update(clientNonce)
            return mac.doFinal()
        }

        const val KIND_JSON = 1
        const val KIND_PACKET = 2

        /** GCM tag (16) + kind byte (1). */
        const val OVERHEAD = 17
        private const val TAG_BITS = 128
        private const val DIR_HOST = 1
        private const val DIR_CLIENT = 2
    }
}
