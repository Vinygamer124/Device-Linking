package com.wds.storage.service

import com.wds.storage.Loc
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.wds.storage.MainActivity
import com.wds.storage.R
import com.wds.storage.WdsApplication
import com.wds.storage.database.TransferState
import com.wds.storage.ui.common.formatBytes
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.sample
import kotlinx.coroutines.launch

/**
 * Foreground service (loại connectedDevice: giao tiếp với thiết bị khác qua mạng) giữ tiến trình app sống để:
 *  - máy chủ TLS tiếp tục phục vụ các máy khác khi màn hình tắt / app ở nền;
 *  - giao dịch truyền và ConnectionSupervisor tiếp tục chạy.
 * Service không tự chứa logic truyền; chỉ hiển thị trạng thái và giữ các khóa hệ thống:
 *  - MulticastLock: để mDNS/NSD nhận được gói multicast khi màn hình tắt.
 *  - WakeLock (có thời hạn) và WifiLock: chỉ giữ khi có giao dịch đang chạy, nhả ngay khi rảnh.
 * ServiceController quyết định lúc nào bật/tắt service.
 */
class StorageService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var multicast: WifiManager.MulticastLock? = null
    private var wake: PowerManager.WakeLock? = null
    private var wifi: WifiManager.WifiLock? = null
    @Volatile private var lastSnapshot = Snapshot(0, 0, 0, -1, 0)

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        createChannel()
        // Phải gọi startForeground sớm (trong 5 giây sau startForegroundService).
        if (!startInForeground(buildNotification(devicesOnline = 0, active = 0, pct = -1, speed = 0))) {
            stopSelf()
            return
        }

        val wm = applicationContext.getSystemService(WifiManager::class.java)
        multicast = wm.createMulticastLock("wds-mdns").apply { setReferenceCounted(false); acquire() }
        wake = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "wds:transfer").apply { setReferenceCounted(false) }
        @Suppress("DEPRECATION")
        val mode = if (Build.VERSION.SDK_INT >= 29) WifiManager.WIFI_MODE_FULL_LOW_LATENCY else WifiManager.WIFI_MODE_FULL_HIGH_PERF
        wifi = wm.createWifiLock(mode, "wds:transfer").apply { setReferenceCounted(false) }
        observeState()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            val c = (application as WdsApplication).container
            scope.launch {
                c.settings.update { it.copy(backgroundService = false) }
                c.locationHost.setSharing(false)
                c.transferEngine.pauseAll() // không còn giao dịch hoạt động nên ServiceController sẽ tắt service
                stopSelf()
            }
        }
        else {
            // Mỗi lần được gọi lại (vd. vừa bật chia sẻ vị trí / vừa cấp quyền) phải gọi lại startForeground để nâng loại dịch vụ
            // lên "location". Nếu dịch vụ được dựng trước lúc có quyền, loại này bị thiếu và Android sẽ cắt GPS ngay khi app ra nền.
            val s = lastSnapshot
            startInForeground(buildNotification(s.online, s.active, s.pct, s.speed, s.waiting))
        }
        return START_STICKY // bị hệ thống giết thì được khởi động lại
    }

    @OptIn(FlowPreview::class)
    private fun observeState() {
        val c = (application as WdsApplication).container
        scope.launch {
            combine(c.transferDao.observeAll(), c.deviceRepository.devices) { transfers, devices ->
                val active = transfers.filter { it.state == TransferState.RUNNING || it.state == TransferState.QUEUED }
                val total = active.sumOf { it.totalBytes }
                val done = active.sumOf { it.transferredBytes }
                val pct = if (total > 0) ((done * 100) / total).toInt() else -1
                val online = devices.count { !it.isLocal && it.isOnline }
                val waiting = transfers.count { it.state == TransferState.WAITING }
                Snapshot(online, active.size, waiting, pct, active.sumOf { it.speedBps })
            }.sample(1_000).collect { s ->
                lastSnapshot = s
                setBusy(s.active > 0)
                getSystemService(NotificationManager::class.java)
                    .notify(NOTIFICATION_ID, buildNotification(s.online, s.active, s.pct, s.speed, s.waiting))
            }
        }
    }

    private data class Snapshot(val online: Int, val active: Int, val waiting: Int, val pct: Int, val speed: Long)

    private fun setBusy(busy: Boolean) {
        if (busy) {
            wake?.acquire(WAKE_TIMEOUT_MS) // gia hạn mỗi giây khi còn việc; tự hết hạn nếu service chết
            if (wifi?.isHeld == false) wifi?.acquire()
        } else {
            if (wake?.isHeld == true) wake?.release()
            if (wifi?.isHeld == true) wifi?.release()
        }
    }

    /**
     * connectedDevice luôn có; thêm "location" khi chủ máy bật chia sẻ vị trí VÀ đã có quyền vị trí.
     * Android 14+ ném exception nếu dịch vụ loại location được bật từ nền mà không có quyền "luôn cho phép"
     * (vd. khởi động lại sau khi vuốt tắt app, hoặc sau khi khởi động máy): khi đó hạ về connectedDevice để dịch vụ không sập.
     * @return false nếu không thể vào foreground.
     */
    private fun startInForeground(n: Notification): Boolean {
        val base = if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE else 0
        val c = (application as WdsApplication).container
        val wantLocation = Build.VERSION.SDK_INT >= 29 && c.settings.locationSharing.value &&
            checkSelfPermission(android.Manifest.permission.ACCESS_FINE_LOCATION) == android.content.pm.PackageManager.PERMISSION_GRANTED
        if (wantLocation) {
            try {
                ServiceCompat.startForeground(this, NOTIFICATION_ID, n, base or ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION)
                return true
            } catch (e: Exception) {
                Log.w(TAG, Loc.t(R.string.couldn_t_enable_the_location_type, e.javaClass.simpleName))
            }
        }
        return try {
            ServiceCompat.startForeground(this, NOTIFICATION_ID, n, base)
            true
        } catch (e: Exception) {
            Log.w(TAG, Loc.t(R.string.couldn_t_enter_foreground, e.javaClass.simpleName, e.message))
            false
        }
    }

    private fun createChannel() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, Loc.t(R.string.background_storage), NotificationManager.IMPORTANCE_LOW).apply {
                description = Loc.t(R.string.keeps_connections_with_devices_and_conti)
                setShowBadge(false)
            }
        )
    }

    private fun buildNotification(devicesOnline: Int, active: Int, pct: Int, speed: Long, waiting: Int = 0): Notification {
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val stop = PendingIntent.getService(
            this, 1, Intent(this, StorageService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val text = buildString {
            append(Loc.t(R.string.devices_online, devicesOnline))
            if ((application as WdsApplication).container.settings.locationSharing.value) append(Loc.t(R.string.location_sharing_is_on))
            if (active > 0) append(Loc.t(R.string.jobs_running_s, active, formatBytes(speed)))
            if (waiting > 0) append(Loc.t(R.string.waiting_for_connection, waiting))
        }
        val b = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .setContentTitle(getString(R.string.app_name) + Loc.t(R.string.running))
            .setContentText(text)
            .setContentIntent(open)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .addAction(0, Loc.t(R.string.stop), stop)
        if (active > 0 && pct >= 0) b.setProgress(100, pct, false)
        return b.build()
    }

    override fun onDestroy() {
        setBusy(false)
        multicast?.let { if (it.isHeld) it.release() }
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        const val ACTION_STOP = "com.wds.storage.STOP"
        private const val TAG = "StorageService"
        private const val CHANNEL_ID = "wds_background"
        private const val NOTIFICATION_ID = 1001
        private const val WAKE_TIMEOUT_MS = 2 * 60_000L
    }
}
