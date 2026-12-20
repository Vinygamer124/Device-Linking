package com.wds.storage.bt

import com.wds.storage.device.SettingsStore
import com.wds.storage.network.UsbLink
import com.wds.storage.network.jsonOf
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.withContext
import java.io.DataInputStream
import java.io.IOException
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.security.SecureRandom

/**
 * TCP side links that run IN PARALLEL with the Iroh/QUIC session (see RemoteControlHost / RcSession), next to Bluetooth.
 *
 * The controlled device opens ONE listening port for the lifetime of a remote-control session and offers, inside the
 * already-authenticated `rc_ok` reply, the port plus the IPv4 address of each of its network interfaces. The controller
 * dials every address it shares a subnet with, so Wi-Fi LAN, a USB tethering cable, a phone hotspot and Ethernet each become
 * a separate, independent path (own socket, own TCP congestion control, not tied to the QUIC/JNI stack). If the main path
 * stalls, the host moves the stream to the best live side link and returns to the main path once it is stable again.
 *
 * Security does not rest on the network: every connection first exchanges two random nonces, derives its own key from the
 * session key ([BtFrameCodec.deriveLinkKey]) and must prove it holds it with a sealed hello before anything else happens.
 */
class TcpAssist(private val settings: SettingsStore) {
    /** Owner switch on this phone (on by default: needs no pairing and no permission). */
    fun available(): Boolean = settings.tcpAssist.value

    /** Host: the listening socket (all IPv4 interfaces, ephemeral port). null if it could not be opened. */
    fun open(): ServerSocket? = try {
        ServerSocket(0, BACKLOG, InetAddress.getByName("0.0.0.0"))
    } catch (e: Exception) {
        null
    }

    /** Host: IPv4 addresses worth offering, one per usable interface (never loopback, link-local, cellular or VPN). */
    fun localAddresses(): List<String> = try {
        NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
            .filter { it.isUp && !it.isLoopback && !SKIP_IFACE.containsMatchIn(it.name) }
            .flatMap { ni -> ni.inetAddresses.toList().filterIsInstance<Inet4Address>() }
            .filter { it.isSiteLocalAddress }
            .mapNotNull { it.hostAddress }
            .distinct()
            .take(MAX_ADDRESSES)
    } catch (e: Exception) {
        emptyList()
    }

    /** Controller: keep only the offered addresses that sit in a subnet this phone is also in (no point dialing the rest). */
    fun reachable(offered: List<String>): List<String> {
        val mine = try {
            NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
                .filter { it.isUp && !it.isLoopback && !SKIP_IFACE.containsMatchIn(it.name) }
                .flatMap { it.interfaceAddresses }
                .filter { it.address is Inet4Address }
                .map { Pair(toInt(it.address.address), it.networkPrefixLength.toInt()) }
        } catch (e: Exception) {
            emptyList()
        }
        return offered.filter { ip ->
            val a = runCatching { InetAddress.getByName(ip) }.getOrNull() as? Inet4Address ?: return@filter false
            val v = toInt(a.address)
            mine.any { (own, prefix) ->
                val mask = if (prefix <= 0) 0 else -1 shl (32 - prefix)
                (v and mask) == (own and mask)
            }
        }
    }

    /**
     * Host: accept side-link connections until cancelled. Each one is handshaken in its own coroutine (a slow or hostile peer
     * cannot hold up the others; at most [MAX_PENDING] unauthenticated sockets at once) and then handed to [onLink], which
     * runs for as long as the link lives.
     */
    suspend fun acceptLoop(server: ServerSocket, sessionKey: ByteArray, onLink: (SecureChannel) -> Unit) = withContext(Dispatchers.IO) {
        val gate = Semaphore(MAX_PENDING)
        coroutineScope {
            // accept() is not cancellable: closing the socket is what wakes it up when the session ends.
            val closer = launch {
                try {
                    awaitCancellation()
                } finally {
                    runCatching { server.close() }
                }
            }
            try {
                while (isActive) {
                    val sock = try {
                        server.accept()
                    } catch (e: IOException) {
                        break
                    }
                    if (!gate.tryAcquire()) {
                        runCatching { sock.close() }
                        continue
                    }
                    launch(Dispatchers.IO) {
                        val ch = try {
                            handshakeHost(sock, sessionKey)
                        } finally {
                            gate.release()
                        }
                        if (ch != null) onLink(ch)
                    }
                }
            } finally {
                closer.cancel()
            }
        }
    }

    private fun handshakeHost(sock: Socket, sessionKey: ByteArray): SecureChannel? {
        return try {
            val local = sock.localAddress as? Inet4Address ?: throw IOException("not IPv4")
            sock.tcpNoDelay = true
            sock.soTimeout = HELLO_MS
            val inp = sock.getInputStream()
            val outp = sock.getOutputStream()
            val hostNonce = ByteArray(NONCE).also { SecureRandom().nextBytes(it) }
            outp.write(hostNonce)
            outp.flush()
            val clientNonce = ByteArray(NONCE)
            DataInputStream(inp).readFully(clientNonce)
            val usb = UsbLink.isUsbAddress(local.hostAddress ?: "")
            val ch = SecureChannel(
                inp, outp, BtFrameCodec.deriveLinkKey(sessionKey, hostNonce, clientNonce), true,
                { sock.close() }, if (usb) SecureChannel.KIND_USB else SecureChannel.KIND_LAN, if (usb) 0 else 1, true,
            )
            ch.id = "ip-" + local.hostAddress
            if (ch.receiveJson()?.optString("t") != "bt_hello") throw IOException("bad hello")
            ch.sendJson(jsonOf("t" to "bt_ok"))
            sock.soTimeout = 0
            ch
        } catch (e: Exception) {
            runCatching { sock.close() } // wrong key, stray scanner, timeout: drop it
            null
        }
    }

    /** Controller: dial one host address. null on any failure (the caller retries with back-off). */
    suspend fun connect(ip: String, port: Int, sessionKey: ByteArray): SecureChannel? = withContext(Dispatchers.IO) {
        val sock = Socket()
        try {
            sock.tcpNoDelay = true
            sock.connect(InetSocketAddress(ip, port), CONNECT_MS)
            sock.soTimeout = HELLO_MS
            val inp = sock.getInputStream()
            val outp = sock.getOutputStream()
            val hostNonce = ByteArray(NONCE)
            DataInputStream(inp).readFully(hostNonce)
            val clientNonce = ByteArray(NONCE).also { SecureRandom().nextBytes(it) }
            outp.write(clientNonce)
            outp.flush()
            val usb = UsbLink.isUsbAddress(ip)
            val ch = SecureChannel(
                inp, outp, BtFrameCodec.deriveLinkKey(sessionKey, hostNonce, clientNonce), false,
                { sock.close() }, if (usb) SecureChannel.KIND_USB else SecureChannel.KIND_LAN, if (usb) 0 else 1, true,
            )
            ch.sendJson(jsonOf("t" to "bt_hello"))
            if (ch.receiveJson()?.optString("t") != "bt_ok") throw IOException("bad reply")
            sock.soTimeout = 0
            ch.id = "ip-$ip"
            ch
        } catch (e: CancellationException) {
            runCatching { sock.close() }
            throw e
        } catch (e: Exception) {
            runCatching { sock.close() }
            null
        }
    }

    private fun toInt(a: ByteArray): Int =
        ((a[0].toInt() and 255) shl 24) or ((a[1].toInt() and 255) shl 16) or ((a[2].toInt() and 255) shl 8) or (a[3].toInt() and 255)

    private companion object {
        /** Mobile data (rmnet/ccmni/v4-*), VPN/tunnels and dummy interfaces are never a path to the other phone. */
        val SKIP_IFACE = Regex("^(rmnet|ccmni|v4-|clat|dummy|tun|ppp|ipsec|wg|p2p-dev)", RegexOption.IGNORE_CASE)
        const val BACKLOG = 8
        const val MAX_ADDRESSES = 6
        const val MAX_PENDING = 4
        const val NONCE = 16
        const val HELLO_MS = 5_000
        const val CONNECT_MS = 3_000
    }
}
