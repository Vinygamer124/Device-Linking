package com.wds.storage.bt

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothClass
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothSocket
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.SystemClock
import android.util.Base64
import android.util.Log
import com.wds.storage.device.SettingsStore
import com.wds.storage.network.jsonOf
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.Closeable
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.security.GeneralSecurityException
import java.security.SecureRandom
import java.util.UUID

/** Per-session secret: a random RFCOMM service UUID plus the AES key. Travels only inside the Iroh `rc_ok` reply. */
class BtSession(val uuid: UUID, val key: ByteArray) {
    fun toJson(): JSONObject = JSONObject()
        .put("u", uuid.toString())
        .put("k", Base64.encodeToString(key, Base64.NO_WRAP))

    companion object {
        fun create(): BtSession = BtSession(UUID.randomUUID(), ByteArray(32).also { SecureRandom().nextBytes(it) })

        fun parse(o: JSONObject?): BtSession? {
            o ?: return null
            return try {
                val key = Base64.decode(o.getString("k"), Base64.NO_WRAP)
                if (key.size != 32) null else BtSession(UUID.fromString(o.getString("u")), key)
            } catch (e: Exception) {
                null
            }
        }
    }
}

/** One authenticated + encrypted Bluetooth (RFCOMM) link to the other device. */
class BtChannel internal constructor(
    private val socket: BluetoothSocket,
    key: ByteArray,
    isHost: Boolean,
) : Closeable {
    private val codec = BtFrameCodec(key, isHost)
    private val input = DataInputStream(BufferedInputStream(socket.inputStream, 32 * 1024))
    private val output = DataOutputStream(BufferedOutputStream(socket.outputStream, 16 * 1024))
    private val sendLock = Any()

    /** Last time any valid frame arrived (for liveness; the peer sends a heartbeat at least every second). */
    @Volatile var lastRxAt = SystemClock.uptimeMillis()
        private set

    @Volatile var closed = false
        private set

    fun sendJson(m: JSONObject) {
        val b = m.toString().toByteArray(Charsets.UTF_8)
        sendSealed(BtFrameCodec.KIND_JSON, b, 0, b.size)
    }

    /** One Rc packet, byte-for-byte what would travel as a QUIC frame: `[type][payload]`. */
    fun sendPacket(buf: ByteArray, off: Int, len: Int) = sendSealed(BtFrameCodec.KIND_PACKET, buf, off, len)

    private fun sendSealed(kind: Int, buf: ByteArray, off: Int, len: Int) {
        if (len > MAX_PLAIN) throw IOException("bt frame too large")
        synchronized(sendLock) {
            if (closed) throw IOException("bt closed")
            val s = codec.seal(kind, buf, off, len)
            output.writeInt(s.size)
            output.write(s)
            output.flush()
        }
    }

    /** Blocks until a frame arrives. Throws IOException on close, corruption or forgery. */
    fun receive(): Pair<Int, ByteArray> {
        val n = input.readInt()
        if (n !in (BtFrameCodec.OVERHEAD + 1)..(MAX_PLAIN + BtFrameCodec.OVERHEAD)) throw IOException("bad bt frame length $n")
        val b = ByteArray(n)
        input.readFully(b)
        val r = try {
            codec.open(b)
        } catch (e: GeneralSecurityException) {
            throw IOException("bt frame rejected")
        }
        lastRxAt = SystemClock.uptimeMillis()
        return r
    }

    fun receiveJson(): JSONObject? {
        val (kind, data) = receive()
        return if (kind == BtFrameCodec.KIND_JSON) JSONObject(String(data, Charsets.UTF_8)) else null
    }

    override fun close() {
        closed = true
        runCatching { socket.close() }
    }

    private companion object {
        const val MAX_PLAIN = 128 * 1024
    }
}

/**
 * Bluetooth side link that runs IN PARALLEL with the Wi-Fi/Iroh session (see RemoteControlHost / RcSession).
 *
 * Discovery is deliberately boring: the two phones must already be bonded in Android's Bluetooth settings (that is what
 * lets one phone find the other's address without scanning, location permission or discoverable mode). The controller
 * tries the address it used last time for that device, then every bonded phone/computer, using a one-off random service
 * UUID, so an unrelated bonded device simply refuses. Security does not rest on Bluetooth pairing: see [BtFrameCodec].
 */
@SuppressLint("MissingPermission")
class BtAssist(
    private val ctx: Context,
    private val settings: SettingsStore,
) {
    private val adapter: BluetoothAdapter? get() = ctx.getSystemService(BluetoothManager::class.java)?.adapter

    fun hasPermission(): Boolean =
        Build.VERSION.SDK_INT < 31 || ctx.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED

    /** Feature switched on by the owner, hardware present and on, permission granted. */
    fun available(): Boolean =
        settings.btAssist.value && adapter?.isEnabled == true && hasPermission()

    /** Controlled device: wait for the controller to connect with this session's UUID and prove it holds the key. */
    suspend fun accept(session: BtSession, timeoutMs: Long): BtChannel? = withContext(Dispatchers.IO) {
        val ad = adapter ?: return@withContext null
        val server = try {
            ad.listenUsingInsecureRfcommWithServiceRecord(SERVICE_NAME, session.uuid)
        } catch (e: Exception) {
            Log.w(TAG, "listen failed: ${e.message}")
            return@withContext null
        }
        try {
            val deadline = SystemClock.uptimeMillis() + timeoutMs
            while (SystemClock.uptimeMillis() < deadline) {
                currentCoroutineContext().ensureActive()
                val sock = try {
                    server.accept(1_000) // short slices so cancellation is honoured
                } catch (e: IOException) {
                    continue
                }
                val ch = BtChannel(sock, session.key, isHost = true)
                try {
                    guarded(ch, HELLO_MS) {
                        val hello = ch.receiveJson()
                        if (hello?.optString("t") != "bt_hello") throw IOException("bad hello")
                        ch.sendJson(jsonOf("t" to "bt_ok"))
                    }
                    return@withContext ch
                } catch (e: CancellationException) {
                    ch.close()
                    throw e
                } catch (e: Exception) {
                    ch.close() // wrong key / stray connection: keep listening
                }
            }
            null
        } finally {
            runCatching { server.close() }
        }
    }

    /** Controller: find the controlled device over Bluetooth. [peerFp] is the other device's identity (to remember its address). */
    suspend fun connect(peerFp: String, session: BtSession, timeoutMs: Long): BtChannel? = withContext(Dispatchers.IO) {
        val ad = adapter ?: return@withContext null
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        for (dev in candidates(ad, peerFp)) {
            val left = deadline - SystemClock.uptimeMillis()
            if (left <= 500) break
            currentCoroutineContext().ensureActive()
            val sock = try {
                dev.createInsecureRfcommSocketToServiceRecord(session.uuid)
            } catch (e: Exception) {
                continue
            }
            val ch = BtChannel(sock, session.key, isHost = false)
            try {
                guarded(ch, minOf(PER_DEVICE_MS, left)) {
                    sock.connect()
                    ch.sendJson(jsonOf("t" to "bt_hello"))
                    if (ch.receiveJson()?.optString("t") != "bt_ok") throw IOException("bad reply")
                }
                settings.setBtPeer(peerFp, dev.address)
                return@withContext ch
            } catch (e: CancellationException) {
                ch.close()
                throw e
            } catch (e: Exception) {
                ch.close()
            }
        }
        null
    }

    private fun candidates(ad: BluetoothAdapter, peerFp: String): List<BluetoothDevice> {
        val out = LinkedHashMap<String, BluetoothDevice>()
        settings.btPeer(peerFp)?.let { mac ->
            runCatching { ad.getRemoteDevice(mac) }.getOrNull()?.let { out[mac] = it }
        }
        for (d in ad.bondedDevices.orEmpty()) {
            val major = d.bluetoothClass?.majorDeviceClass
            val phoneLike = major == null || major == BluetoothClass.Device.Major.PHONE ||
                major == BluetoothClass.Device.Major.COMPUTER || major == BluetoothClass.Device.Major.UNCATEGORIZED
            if (phoneLike) out.putIfAbsent(d.address, d)
        }
        return out.values.toList()
    }

    /** Runs a blocking [block] and closes [c] if it takes longer than [ms] or the calling coroutine is cancelled. */
    private suspend fun <T> guarded(c: Closeable, ms: Long, block: () -> T): T {
        val outer = currentCoroutineContext()[Job]
        return coroutineScope {
            val timer = launch {
                var left = ms
                while (left > 0 && outer?.isActive != false) {
                    delay(100)
                    left -= 100
                }
                runCatching { c.close() }
            }
            try {
                block()
            } finally {
                timer.cancel()
            }
        }
    }

    private companion object {
        const val TAG = "BtAssist"
        const val SERVICE_NAME = "WDS"
        const val HELLO_MS = 5_000L
        const val PER_DEVICE_MS = 6_000L
    }
}
