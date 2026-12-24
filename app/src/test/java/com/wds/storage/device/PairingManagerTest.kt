package com.wds.storage.device

import com.wds.storage.network.PairChannel
import com.wds.storage.network.jsonOf
import com.wds.storage.security.Crypto
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

private class Channel(
    override val peerFingerprint: String,
    val inbox: LinkedBlockingQueue<JSONObject> = LinkedBlockingQueue(),
    val out: LinkedBlockingQueue<JSONObject> = LinkedBlockingQueue(),
) : PairChannel {
    override val remoteAddress: String? = null
    override fun send(msg: JSONObject) { out.put(msg) }
    override fun receive(): JSONObject = inbox.poll(10, TimeUnit.SECONDS) ?: error("no message")
    override fun setTimeout(ms: Int) = Unit
    override fun close() = Unit
    fun next(): JSONObject = out.poll(10, TimeUnit.SECONDS) ?: error("no reply")
}

private class Env(override val fingerprint: String) : PairingEnv {
    var time = 0L
    val paired = mutableListOf<String>()
    override val deviceId = "id-$fingerprint"
    override val deviceName = fingerprint
    override val confirmPairing = true
    override fun lanAddresses() = listOf("10.0.0.1")
    override fun qrUri(payload: QrPayload) = "qr"
    override fun now() = time
    override suspend fun addPaired(id: String, name: String, fingerprint: String, host: String?, port: Int) { paired.add(id) }
}

private class Connector(var channel: PairChannel? = null) : PairingConnector {
    override val remoteEnabled = false
    override suspend fun connect(host: String, port: Int, fingerprint: String) = channel!!
    override suspend fun connectRemote(deviceId: String, fingerprint: String) = channel!!
}

private suspend fun until(condition: () -> Boolean) = withTimeout(5_000) { while (!condition()) delay(10) }

class PairingManagerTest {
    private val env = Env("H")
    private val host = PairingManager(env, Connector()) { 1 }

    private fun begin() = jsonOf("id" to "evil", "name" to "x")

    /** Kẻ giả mạo tự tính mã đầu tiên mà không nhìn màn hình máy chủ. */
    private fun CoroutineScope.attacker(channel: Channel): String {
        launch(Dispatchers.IO) { host.handlePin(channel, begin()) }
        channel.next() // pin_commit
        val nb = Crypto.random(16)
        channel.inbox.put(jsonOf("t" to "pin_nonce", "nb" to Crypto.b64(nb)))
        val na = Crypto.unb64(channel.next().getString("na"))
        val code = Crypto.pinCode("H", channel.peerFingerprint, na, nb)
        val mac = Crypto.pinConfirmMac(code, na, nb, "H", channel.peerFingerprint)
        channel.inbox.put(jsonOf("t" to "pin_confirm", "mac" to Crypto.b64(mac)))
        return channel.next().getString("t")
    }

    private fun attackEndsUnpaired(ownerInput: String?) = runBlocking(Dispatchers.Default) {
        host.startHosting()
        val channel = Channel("EVIL")
        assertEquals("pin_verify", attacker(channel))
        assertTrue(env.paired.isEmpty())
        until { host.hostState.value is HostState.PinVerify }
        host.submitPeerCode(ownerInput)
        assertEquals("pair_fail", channel.next().getString("t"))
        assertTrue(env.paired.isEmpty())
    }

    @Test fun computingFirstCodeIsNotEnough() = attackEndsUnpaired("not-the-code")

    @Test fun ownerCancelRejects() = attackEndsUnpaired(null)

    @Test fun pinRefusedAfterExpiry() = runBlocking {
        host.startHosting()
        env.time = 121_000
        val channel = Channel("EVIL")
        host.handlePin(channel, begin())
        assertEquals("pair_fail", channel.next().getString("t"))
    }

    @Test fun honestPinPairing() = runBlocking(Dispatchers.Default) {
        host.startHosting()
        val toHost = LinkedBlockingQueue<JSONObject>()
        val toClient = LinkedBlockingQueue<JSONObject>()
        val clientEnv = Env("C")
        val client = PairingManager(clientEnv, Connector(Channel("H", toClient, toHost))) { 1 }
        launch(Dispatchers.IO) {
            val first = toHost.take()
            host.handlePin(Channel("C", toHost, toClient), first)
        }
        var shown: String? = null
        val result = async(Dispatchers.IO) {
            client.pairWithPin(
                "ip", 1, "id-H", "H",
                askCode = {
                    until { host.hostState.value is HostState.PinChallenge }
                    (host.hostState.value as HostState.PinChallenge).code
                },
                showCode = { shown = it },
            )
        }
        until { shown != null && host.hostState.value is HostState.PinVerify }
        host.submitPeerCode(shown)
        assertTrue(result.await().isSuccess)
        assertEquals(listOf("id-C"), env.paired)
        assertEquals(listOf("id-H"), clientEnv.paired)
    }
}
