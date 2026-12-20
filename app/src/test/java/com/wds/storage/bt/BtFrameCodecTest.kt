package com.wds.storage.bt

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.security.GeneralSecurityException

class BtFrameCodecTest {
    private val key = ByteArray(32) { it.toByte() }

    @Test
    fun roundTripBothDirections() {
        val host = BtFrameCodec(key, isHost = true)
        val client = BtFrameCodec(key, isHost = false)
        val a = host.seal(BtFrameCodec.KIND_PACKET, byteArrayOf(6, 1, 2, 3))
        val (k1, d1) = client.open(a)
        assertEquals(BtFrameCodec.KIND_PACKET, k1)
        assertArrayEquals(byteArrayOf(6, 1, 2, 3), d1)
        val b = client.seal(BtFrameCodec.KIND_JSON, "{\"t\":\"hb\"}".toByteArray())
        val (k2, d2) = host.open(b)
        assertEquals(BtFrameCodec.KIND_JSON, k2)
        assertEquals("{\"t\":\"hb\"}", String(d2))
    }

    @Test
    fun replayedFrameIsRejected() {
        val host = BtFrameCodec(key, isHost = true)
        val client = BtFrameCodec(key, isHost = false)
        val a = host.seal(BtFrameCodec.KIND_PACKET, byteArrayOf(1))
        client.open(a)
        assertThrows(GeneralSecurityException::class.java) { client.open(a) }
    }

    @Test
    fun reflectedFrameIsRejected() {
        // A frame the host sent must not be accepted back by the host (different direction byte in the nonce).
        val host = BtFrameCodec(key, isHost = true)
        val other = BtFrameCodec(key, isHost = true)
        val a = host.seal(BtFrameCodec.KIND_PACKET, byteArrayOf(1))
        assertThrows(GeneralSecurityException::class.java) { other.open(a) }
    }

    @Test
    fun tamperedFrameIsRejected() {
        val host = BtFrameCodec(key, isHost = true)
        val client = BtFrameCodec(key, isHost = false)
        val a = host.seal(BtFrameCodec.KIND_PACKET, byteArrayOf(1, 2, 3, 4))
        a[a.size - 1] = (a[a.size - 1].toInt() xor 1).toByte()
        assertThrows(GeneralSecurityException::class.java) { client.open(a) }
    }

    @Test
    fun wrongKeyIsRejected() {
        val host = BtFrameCodec(key, isHost = true)
        val client = BtFrameCodec(ByteArray(32) { 9 }, isHost = false)
        assertThrows(GeneralSecurityException::class.java) { client.open(host.seal(BtFrameCodec.KIND_PACKET, byteArrayOf(1))) }
    }

    @Test
    fun outOfOrderFrameIsRejected() {
        val host = BtFrameCodec(key, isHost = true)
        val client = BtFrameCodec(key, isHost = false)
        host.seal(BtFrameCodec.KIND_PACKET, byteArrayOf(1)) // frame 0 is "lost"
        val second = host.seal(BtFrameCodec.KIND_PACKET, byteArrayOf(2))
        assertThrows(GeneralSecurityException::class.java) { client.open(second) }
    }
}
