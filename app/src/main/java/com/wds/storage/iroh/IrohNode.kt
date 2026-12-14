package com.wds.storage.iroh

import com.wds.storage.R
import com.wds.storage.Loc
import android.util.Log
import com.wds.storage.rendezvous.RdvState
import com.wds.storage.security.TlsIdentity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.withContext
import java.io.IOException
import java.net.ConnectException
import java.net.DatagramSocket

/**
 * Điểm cuối Iroh (QUIC) duy nhất của app: vừa nghe kết nối đến, vừa gọi đi.
 * Thay cho TLS-trên-TCP + máy chủ rendezvous + STUN cũ: Iroh tự đục NAT và dự phòng qua relay.
 */
class IrohNode(
    private val identity: TlsIdentity,
    private val scope: CoroutineScope,
) {
    val state = MutableStateFlow<RdvState>(RdvState.Off)

    /** Cổng UDP đang nghe (0 = chưa chạy). Dùng cho NSD/USB/QR như cổng TCP trước đây. */
    @Volatile var port: Int = 0
        private set
    @Volatile private var running = false
    private val lock = Any()
    private val pendingStreams = Semaphore(MAX_PENDING)

    fun start(preferredPort: Int): Int = synchronized(lock) {
        if (running) return port
        val secret = identity.secretKey()
        var want = preferredPort
        var last: Exception? = null
        for (attempt in 0 until 4) {
            if (want !in 1..65535) want = freeUdpPort()
            try {
                IrohNative.nativeStart(secret, want)
                port = want
                running = true
                last = null
                break
            } catch (e: IOException) {
                last = e
                Log.w(TAG, Loc.t(R.string.failed_to_open_port_attempt, want, attempt + 1, e.message))
                want = 0
            }
        }
        last?.let {
            state.value = RdvState.Error(it.message ?: Loc.t(R.string.couldn_t_start_iroh))
            throw it
        }
        state.value = RdvState.Connecting
        watchOnline()
        return port
    }

    fun stop() {
        synchronized(lock) {
            if (!running) return
            running = false
            port = 0
            state.value = RdvState.Off
            runCatching { IrohNative.nativeShutdown() }
        }
    }

    /** Vòng nhận kết nối đến; mỗi kết nối chạy [handler] trên coroutine riêng. */
    fun acceptLoop(handler: suspend (IrohLink) -> Unit) {
        scope.launch(Dispatchers.IO) {
            while (running) {
                val conn = try {
                    IrohNative.nativeAccept()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    delay(1_000); continue
                }
                if (conn < 0) {
                    if (!running) break
                    delay(500); continue // endpoint đang khởi động lại
                }
                scope.launch(Dispatchers.IO) { serve(conn, handler) }
            }
        }
    }

    private suspend fun serve(conn: Long, handler: suspend (IrohLink) -> Unit) {
        var link: IrohLink? = null
        try {
            val peer = IrohNative.nativeRemoteId(conn)
            val stream = pendingStreams.runAcquired { IrohNative.nativeAcceptBi(conn, ACCEPT_STREAM_MS) }
            link = IrohLink(conn, stream, peer, IrohNative.nativeHasIpPath(conn))
            handler(link)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.d(TAG, Loc.t(R.string.incoming_connection_dropped, e.javaClass.simpleName, e.message))
        } finally {
            if (link != null) link.close() else runCatching { IrohNative.nativeCloseConn(conn) }
        }
    }

    private suspend fun <T> Semaphore.runAcquired(block: () -> T): T {
        acquire()
        try {
            return block()
        } finally {
            release()
        }
    }

    /**
     * Gọi tới [endpointId]. [hint] là "ip:cổng" (LAN/USB) nếu biết; null = chỉ dùng EndpointId
     * (đục NAT hoặc relay). Mọi lỗi "không tới được" là ConnectException.
     */
    suspend fun connect(endpointId: String, hint: String?, timeoutMs: Int): IrohLink =
        withContext(Dispatchers.IO) {
            if (!running) throw ConnectException(Loc.t(R.string.iroh_hasn_t_started))
            val conn = try {
                IrohNative.nativeConnect(endpointId, hint ?: "", timeoutMs)
            } catch (e: ConnectException) {
                throw e
            } catch (e: IOException) {
                throw ConnectException(e.message ?: Loc.t(R.string.couldn_t_connect))
            }
            try {
                val stream = IrohNative.nativeOpenBi(conn)
                val peer = IrohNative.nativeRemoteId(conn)
                if (!peer.equals(endpointId, ignoreCase = true)) throw SecurityException(Loc.t(R.string.endpointid_mismatch))
                IrohLink(conn, stream, peer, IrohNative.nativeHasIpPath(conn))
            } catch (e: Exception) {
                runCatching { IrohNative.nativeCloseConn(conn) }
                if (e is IOException && e !is ConnectException) throw ConnectException(e.message ?: Loc.t(R.string.couldn_t_open_a_stream))
                throw e
            }
        }

    /** Theo dõi việc nối relay chủ (cần để người khác gọi tới ta từ xa bằng EndpointId). */
    private fun watchOnline() {
        scope.launch(Dispatchers.IO) {
            var wasOnline = false
            while (running) {
                val ok = try {
                    IrohNative.nativeWaitOnline(if (wasOnline) 3_000 else 20_000)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    false
                }
                if (!running) break
                state.value = when {
                    ok -> RdvState.Online(identity.fingerprint.take(8), "")
                    wasOnline -> RdvState.Connecting
                    else -> RdvState.Error(Loc.t(R.string.couldn_t_reach_the_iroh_relay))
                }
                wasOnline = ok
                delay(15_000)
            }
        }
    }

    private fun freeUdpPort(): Int = DatagramSocket(0).use { it.localPort }

    private companion object {
        const val TAG = "IrohNode"
        const val MAX_PENDING = 16
        const val ACCEPT_STREAM_MS = 20_000
    }
}
