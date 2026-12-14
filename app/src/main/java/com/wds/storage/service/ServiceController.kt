package com.wds.storage.service

import com.wds.storage.R
import com.wds.storage.Loc
import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.core.content.ContextCompat
import com.wds.storage.database.TransferDao
import com.wds.storage.database.TransferState
import com.wds.storage.device.SettingsStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * Bật foreground service khi người dùng bật "Chạy nền" HOẶC đang có giao dịch hoạt động/chờ,
 * và tắt khi cả hai đều hết (trễ 3 giây để tránh bật-tắt dồn dập).
 *
 * Từ Android 12, app ở nền không được startForegroundService (ForegroundServiceStartNotAllowedException).
 * Giao dịch luôn được tạo khi app đang hiển thị nên được phép; nếu vẫn bị chặn thì chỉ ghi log và giao dịch
 * vẫn chạy chừng nào tiến trình còn sống (không có bảo đảm nền).
 */
class ServiceController(
    private val ctx: Context,
    private val scope: CoroutineScope,
    private val settings: SettingsStore,
    private val transferDao: TransferDao,
) {
    fun start() {
        val wantBackground = settings.settings.map { it.backgroundService }.distinctUntilChanged()
        val hasWork = transferDao.observeAll()
            .map { list -> list.any { it.state in KEEP_ALIVE } }
            .distinctUntilChanged()
        val wantLocation = settings.locationSharing
        scope.launch {
            combine(wantBackground, hasWork, wantLocation) { bg, work, loc -> bg || work || loc }
                .distinctUntilChanged()
                .collectLatest { want ->
                    if (want) {
                        startService(ctx)
                    } else {
                        delay(STOP_DELAY_MS) // collectLatest hủy khi có thay đổi mới
                        ctx.stopService(Intent(ctx, StorageService::class.java))
                    }
                }
        }
    }

    companion object {
        private const val TAG = "ServiceController"
        private const val STOP_DELAY_MS = 3_000L
        private val KEEP_ALIVE = setOf(TransferState.RUNNING, TransferState.QUEUED, TransferState.WAITING)

        fun startService(ctx: Context) {
            try {
                ContextCompat.startForegroundService(ctx, Intent(ctx, StorageService::class.java))
            } catch (e: Exception) {
                Log.w(TAG, Loc.t(R.string.couldn_t_start_the_foreground_service, e.javaClass.simpleName, e.message))
            }
        }
    }
}
