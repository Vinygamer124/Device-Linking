package com.wds.storage.network

import com.wds.storage.R
import com.wds.storage.Loc
import android.util.Log
import com.wds.storage.iroh.IrohLink
import com.wds.storage.iroh.IrohNode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.sync.Semaphore

/**
 * Phục vụ kết nối đến qua Iroh (QUIC). Đối tác đã được xác thực khóa công khai trong bắt tay,
 * nên [PeerConnection.peerFingerprint] đáng tin; việc có được phép hay không do handler quyết định.
 * Cổng UDP ổn định giữa các lần chạy (nếu còn rảnh) và được quảng bá qua NSD/USB/QR.
 */
class PeerServer(
    private val node: IrohNode,
    private val scope: CoroutineScope,
    private val handler: suspend (PeerConnection) -> Unit,
) {
    /** Chống cạn tài nguyên: tối đa 48 kết nối đồng thời. */
    private val activeGate = Semaphore(MAX_ACTIVE)

    val port: Int get() = node.port

    /** preferredPort > 0: thử đúng cổng đó trước; bận thì chọn cổng ngẫu nhiên. Trả về cổng thực. */
    fun start(preferredPort: Int = 0): Int {
        val p = node.start(preferredPort)
        node.acceptLoop { link -> serve(link) }
        return p
    }

    fun stop() = node.stop()

    private suspend fun serve(link: IrohLink) {
        if (!activeGate.tryAcquire()) return // IrohNode đóng link khi hàm trả về
        try {
            link.timeoutMs = READ_TIMEOUT_MS
            PeerConnection(link, remote = !link.ipPath).use { handler(it) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: java.io.EOFException) {
            // Máy kia đóng kết nối bình thường: không báo "Lỗi máy chủ".
        } catch (e: Exception) {
            Log.w(TAG, Loc.t(R.string.connection_closed, e.javaClass.simpleName, e.message))
            NetDiag.last.value = "${e.javaClass.simpleName}: ${e.message}"
        } finally {
            activeGate.release()
        }
    }

    private companion object {
        const val TAG = "PeerServer"
        const val READ_TIMEOUT_MS = 20_000
        const val MAX_ACTIVE = 48
    }
}
