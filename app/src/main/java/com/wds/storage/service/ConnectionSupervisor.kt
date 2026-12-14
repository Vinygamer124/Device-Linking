package com.wds.storage.service

import com.wds.storage.R
import com.wds.storage.Loc
import android.util.Log
import com.wds.storage.database.DeviceDao
import com.wds.storage.device.DeviceRepository
import com.wds.storage.device.SettingsStore
import com.wds.storage.discovery.NsdDiscovery
import com.wds.storage.rendezvous.PeerDialer
import com.wds.storage.network.NetworkMonitor
import com.wds.storage.transfer.TransferEngine
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch

/**
 * Giữ kết nối tới các thiết bị đã ghép nối:
 *  - Khi mạng đổi/có lại: đăng ký + quét NSD lại (IP đổi), thử kết nối mọi thiết bị và chạy lại giao dịch đang chờ.
 *  - Khi mất mạng: đánh dấu các thiết bị offline ngay (thay vì chờ timeout từng cái).
 *  - Định kỳ: thiết bị offline được thử lại với backoff lũy tiến (10 giây → 1 phút);
 *    thiết bị online được kiểm tra mỗi 60 giây để phát hiện rời mạng. Một lần kiểm tra lỗi không làm thiết bị
 *    đang online thành offline ngay: thử lại vài lần trước (tránh nhấp nháy khi Wi-Fi chập chờn).
 *  - Còn thiết bị offline kéo dài: quét NSD lại định kỳ (mDNS trên một số máy tự ngừng báo).
 * Tôn trọng cài đặt "Tự động kết nối lại". Chỉ chạy khi tiến trình app còn sống; dịch vụ nền giữ tiến trình sống.
 */
class ConnectionSupervisor(
    private val scope: CoroutineScope,
    private val network: NetworkMonitor,
    private val repo: DeviceRepository,
    private val deviceDao: DeviceDao,
    private val discovery: NsdDiscovery,
    private val engine: TransferEngine,
    private val settings: SettingsStore,
    private val dialer: PeerDialer,
    private val serverPort: () -> Int,
) {
    @Volatile private var connected = false
    private val nextTry = java.util.concurrent.ConcurrentHashMap<String, Long>()
    private val backoff = java.util.concurrent.ConcurrentHashMap<String, Long>()
    private val lastCheck = java.util.concurrent.ConcurrentHashMap<String, Long>()
    private val lastFull = java.util.concurrent.ConcurrentHashMap<String, Long>()
    @Volatile private var lastDiscoveryRefresh = 0L

    fun start() {
        scope.launch {
            network.state.collectLatest { st ->
                connected = st.connected
                if (!st.connected) {
                    Log.i(TAG, Loc.t(R.string.network_lost))
                    deviceDao.setAllRemoteOffline()
                    return@collectLatest
                }
                Log.i(TAG, Loc.t(R.string.network_available, st.transport))
                delay(NETWORK_SETTLE_MS) // mạng hay chập chờn khi vừa đổi: gom các sự kiện liên tiếp
                val port = serverPort()
                if (port != 0) {
                    discovery.restart(port, settings.settings.value.deviceName)
                    lastDiscoveryRefresh = System.currentTimeMillis()
                }
                backoff.clear()
                nextTry.clear()
                if (settings.settings.value.autoConnect) checkAll(onlyOffline = false)
                engine.resumeWaiting(force = true)
            }
        }
        scope.launch {
            while (true) {
                delay(TICK_MS)
                if (!connected) continue
                try {
                    if (settings.settings.value.autoConnect) tick()
                    engine.resumeWaiting(force = false)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w(TAG, Loc.t(R.string.tick_error, e.javaClass.simpleName, e.message))
                }
            }
        }
    }

    private suspend fun checkAll(onlyOffline: Boolean) {
        val now = System.currentTimeMillis()
        val jobs = deviceDao.remotes()
            .filter { !onlyOffline || !it.isOnline }
            .map { d -> scope.launch { probe(d.id, now) } }
        jobs.joinAll() // song song: một máy tắt không làm chậm các máy khác
    }

    private suspend fun probe(id: String, now: Long) {
        val wasOnline = deviceDao.get(id)?.isOnline == true
        var ok = repo.refreshStatus(id, markOffline = false)
        if (!ok && wasOnline) {
            // Máy đang online mà một lần hỏi lỗi: thường chỉ là Wi-Fi ngủ/chập chờn, thử lại ngay vài lần.
            for (wait in QUICK_RETRY_MS) {
                delay(wait)
                ok = repo.refreshStatus(id, markOffline = false)
                if (ok) break
            }
        }
        if (!ok) deviceDao.setOnline(id, false, System.currentTimeMillis())
        lastCheck[id] = now
        if (ok) {
            backoff.remove(id)
            nextTry.remove(id)
        } else {
            val next = ((backoff[id] ?: (INITIAL_BACKOFF_MS / 2)) * 2).coerceAtMost(MAX_BACKOFF_MS)
            backoff[id] = next
            nextTry[id] = now + next
        }
    }

    private suspend fun tick() {
        val now = System.currentTimeMillis()
        val all = deviceDao.remotes()
        if (all.any { !it.isOnline } && now - lastDiscoveryRefresh >= DISCOVERY_REFRESH_MS) {
            lastDiscoveryRefresh = now
            val port = serverPort()
            if (port != 0) discovery.restart(port, settings.settings.value.deviceName)
        }
        val due = all.filter { d ->
            if (d.isOnline) now - (lastCheck[d.id] ?: 0L) >= ONLINE_CHECK_MS
            else now >= (nextTry[d.id] ?: 0L)
        }
        due.map { d -> scope.launch { probe(d.id, now) } }.joinAll()
    }

    private companion object {
        const val TAG = "ConnectionSupervisor"
        const val TICK_MS = 10_000L
        const val NETWORK_SETTLE_MS = 1_500L
        const val ONLINE_CHECK_MS = 30_000L
        const val FULL_CHECK_MS = 5 * 60_000L
        const val INITIAL_BACKOFF_MS = 10_000L
        const val MAX_BACKOFF_MS = 60_000L
        const val DISCOVERY_REFRESH_MS = 90_000L
        val QUICK_RETRY_MS = longArrayOf(1_500L, 3_000L)
    }
}
