package com.wds.storage.network

import android.annotation.SuppressLint
import android.content.Context
import android.net.wifi.p2p.WifiP2pConfig
import android.net.wifi.p2p.WifiP2pManager
import android.os.Looper
import androidx.annotation.RequiresApi
import kotlinx.coroutines.flow.MutableStateFlow
import java.io.InputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URI
import java.util.concurrent.Executors
import kotlin.concurrent.thread

/** Phát lại Wi-Fi: nhóm Wi-Fi Direct + proxy HTTP/HTTPS (không cần root). */
object Repeater {
    const val HOST = "192.168.49.1" // địa chỉ cố định của chủ nhóm Wi-Fi Direct
    const val PORT = 8282

    data class Info(val ssid: String, val pass: String)

    /** band: 0 tự động, 2 = 2,4 GHz, 5 = 5 GHz. idleMin 0 = không tự tắt. */
    data class Options(val name: String, val pass: String, val band: Int, val maxClients: Int, val idleMin: Int)

    val devices = MutableStateFlow<List<String>>(emptyList())
    val usage = MutableStateFlow<Map<String, Long>>(emptyMap())
    private val bytes = java.util.concurrent.ConcurrentHashMap<String, Long>()
    @Volatile private var lastActive = 0L
    @Volatile private var options = Options("", "", 0, 8, 0)
    private val handler = android.os.Handler(Looper.getMainLooper())
    private val tick = object : Runnable {
        @SuppressLint("MissingPermission")
        override fun run() {
            val c = channel ?: return
            manager?.requestGroupInfo(c) { group ->
                devices.value = group?.clientList.orEmpty().map { it.deviceName.ifEmpty { it.deviceAddress } }
            }
            usage.value = HashMap(bytes)
            val now = System.currentTimeMillis()
            if (devices.value.isNotEmpty()) lastActive = now
            if (options.idleMin > 0 && now - lastActive > options.idleMin * 60_000L) stop()
            else handler.postDelayed(this, 3_000)
        }
    }

    val info = MutableStateFlow<Info?>(null)
    val failed = MutableStateFlow(false)
    private var manager: WifiP2pManager? = null
    private var channel: WifiP2pManager.Channel? = null
    private var server: ServerSocket? = null

    @RequiresApi(29)
    @SuppressLint("MissingPermission")
    fun start(ctx: Context, o: Options) {
        stop()
        options = o
        bytes.clear()
        lastActive = System.currentTimeMillis()
        failed.value = false
        val app = ctx.applicationContext
        val m = app.getSystemService(WifiP2pManager::class.java) ?: return run { failed.value = true }
        val c = m.initialize(app, Looper.getMainLooper(), null)
        manager = m
        channel = c
        val pass = o.pass.ifEmpty { (1..10).map { "abcdefghjkmnpqrstuvwxyz23456789".random() }.joinToString("") }
        // Android bắt buộc tên mạng Wi-Fi Direct bắt đầu bằng DIRECT-xy, tối đa 32 byte.
        var ssid = "DIRECT-DL-" + o.name.ifBlank { (1000..9999).random().toString() }
        while (ssid.toByteArray().size > 32) ssid = ssid.dropLast(1)
        runCatching {
            val builder = WifiP2pConfig.Builder().setNetworkName(ssid).setPassphrase(pass)
            if (o.band == 2) builder.setGroupOperatingBand(WifiP2pConfig.GROUP_OWNER_BAND_2GHZ)
            if (o.band == 5) builder.setGroupOperatingBand(WifiP2pConfig.GROUP_OWNER_BAND_5GHZ)
            val config = builder.build()
            m.createGroup(c, config, object : WifiP2pManager.ActionListener {
                override fun onSuccess() {
                    info.value = Info(ssid, pass)
                    serve()
                    handler.post(tick)
                }

                override fun onFailure(reason: Int) {
                    failed.value = true
                }
            })
        }.onFailure { failed.value = true }
    }

    fun stop() {
        handler.removeCallbacks(tick)
        devices.value = emptyList()
        runCatching { server?.close() }
        server = null
        channel?.let { manager?.removeGroup(it, null) }
        channel = null
        info.value = null
    }

    private fun serve() = thread {
        val pool = Executors.newCachedThreadPool()
        try {
            // Địa chỉ của nhóm xuất hiện chậm một chút sau khi tạo.
            var s: ServerSocket? = null
            var tries = 0
            while (s == null) {
                s = runCatching { ServerSocket(PORT, 50, InetAddress.getByName(HOST)) }.getOrNull()
                if (s == null) {
                    if (++tries > 20) error("no group address")
                    Thread.sleep(500)
                }
            }
            server = s
            while (!s.isClosed) {
                val client = s.accept()
                val ip = client.inetAddress.hostAddress.orEmpty()
                // Giới hạn số máy được dùng Internet qua proxy (không chặn được việc vào Wi-Fi).
                if (!bytes.containsKey(ip) && bytes.size >= options.maxClients) {
                    client.close()
                    continue
                }
                bytes.putIfAbsent(ip, 0L)
                pool.execute { runCatching { handle(client) }; runCatching { client.close() } }
            }
        } catch (e: Exception) {
            if (info.value != null && server?.isClosed != true) failed.value = true
        } finally {
            pool.shutdownNow()
        }
    }

    private fun pump(from: InputStream, to: java.io.OutputStream, ip: String) {
        val buf = ByteArray(16 * 1024)
        while (true) {
            val n = from.read(buf)
            if (n < 0) return
            to.write(buf, 0, n)
            bytes.merge(ip, n.toLong()) { a, b -> a + b }
            lastActive = System.currentTimeMillis()
        }
    }

    private fun InputStream.line(): String {
        val b = StringBuilder()
        while (true) {
            val c = read()
            if (c < 0 || c == '\n'.code) return b.toString().trimEnd('\r')
            require(b.length < 16_384)
            b.append(c.toChar())
        }
    }

    private fun handle(client: Socket) {
        client.soTimeout = 120_000
        val input = client.getInputStream()
        val (method, target, version) = input.line().split(' ')
        val headers = generateSequence { input.line().ifEmpty { null } }.toList()
        val tunnel = method == "CONNECT"
        val uri = URI(if (tunnel) "https://$target" else target)
        val address = InetAddress.getByName(uri.host)
        // Không cho máy khách chạm vào dịch vụ nội bộ của máy này.
        require(!address.isLoopbackAddress && !address.isAnyLocalAddress && address.hostAddress != HOST)
        val port = if (uri.port > 0) uri.port else if (tunnel) 443 else 80
        Socket(address, port).use { remote ->
            remote.soTimeout = 120_000
            if (tunnel) {
                client.getOutputStream().write("HTTP/1.1 200 Connection established\r\n\r\n".toByteArray())
            } else {
                val path = (uri.rawPath?.ifEmpty { "/" } ?: "/") + (uri.rawQuery?.let { "?$it" } ?: "")
                val kept = headers.filterNot { it.startsWith("Proxy-", true) || it.startsWith("Connection:", true) }
                val head = (listOf("$method $path $version") + kept + "Connection: close").joinToString("\r\n") + "\r\n\r\n"
                remote.getOutputStream().write(head.toByteArray(Charsets.ISO_8859_1))
            }
            val ip = client.inetAddress.hostAddress.orEmpty()
            val up = thread { runCatching { pump(input, remote.getOutputStream(), ip) }; runCatching { remote.shutdownOutput() } }
            runCatching { pump(remote.getInputStream(), client.getOutputStream(), ip) }
            client.close()
            up.join(1_000)
        }
    }
}
