package com.wds.storage.remote

import com.wds.storage.R
import com.wds.storage.Loc
import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.media.projection.MediaProjectionConfig
import android.media.projection.MediaProjectionManager
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.Manifest
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.IntentCompat
import com.wds.storage.MainActivity
import com.wds.storage.WdsApplication
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Foreground service loại mediaProjection giữ phiên ghi màn hình. Android 14+ bắt buộc: người dùng đã đồng ý hộp thoại
 * ghi màn hình TRƯỚC khi service gọi startForeground, và mỗi token chỉ dùng một lần — dừng là phải xin lại.
 */
class ScreenCaptureService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var capture: ScreenCapture? = null
    private var wifi: WifiManager.WifiLock? = null
    private var cpu: PowerManager.WakeLock? = null
    private val startedAt = System.currentTimeMillis()

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            // Nút Dừng trên thông báo: dừng cả quay tự động (không có dịch vụ nào chạy) lẫn quay thủ công.
            (application as WdsApplication).container.remoteHost.endAutoSession()
            stopSelf()
            return START_NOT_STICKY
        }
        if (intent?.action == Rc.ACTION_STOP_TREE) {
            // Nút Dừng trên thông báo của chế độ khung dây (không có dịch vụ ghi màn hình để dừng).
            (application as WdsApplication).container.remoteHost.treeSharing.value = false
            if (capture == null) stopSelf()
            return START_NOT_STICKY
        }
        val code = intent?.getIntExtra(EXTRA_CODE, Activity.RESULT_CANCELED) ?: Activity.RESULT_CANCELED
        val data = intent?.let { IntentCompat.getParcelableExtra(it, EXTRA_DATA, Intent::class.java) }
        if (code != Activity.RESULT_OK || data == null) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (capture != null) return START_NOT_STICKY // đã đang chia sẻ; token mới bị bỏ qua

        createChannel()
        val type = if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION else 0
        try {
            ServiceCompat.startForeground(this, NOTIFICATION_ID, notification(null), type)
            val projection = getSystemService(MediaProjectionManager::class.java).getMediaProjection(code, data)
            val audioOk = Build.VERSION.SDK_INT >= 29 &&
                ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
            val cap = ScreenCapture(applicationContext, ProjectionSource(projection), audioOk) {
                Handler(Looper.getMainLooper()).post { stopSelf() }
            }
            capture = cap
            val host = (application as WdsApplication).container.remoteHost
            host.capture = cap
            host.sharing.value = true
            cap.start()
            @Suppress("DEPRECATION")
            val mode = if (Build.VERSION.SDK_INT >= 29) WifiManager.WIFI_MODE_FULL_LOW_LATENCY else WifiManager.WIFI_MODE_FULL_HIGH_PERF
            wifi = applicationContext.getSystemService(WifiManager::class.java)
                .createWifiLock(mode, "wds:remote").apply { setReferenceCounted(false); acquire() }
            // Giữ CPU thức khi ra nền để luồng mã hoá/gửi không bị hạ nhịp (an toàn: tự nhả khi dừng chia sẻ).
            cpu = getSystemService(PowerManager::class.java)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "wds:remote-cpu").apply {
                    setReferenceCounted(false)
                    acquire(8 * 60 * 60 * 1000L)
                }
            // Đang tạm dừng quay (không ai thao tác / máy ngủ) thì nhả khoá CPU + Wi-Fi để máy nguội; quay tiếp thì giữ lại.
            scope.launch {
                host.capturePaused.collect { p ->
                    if (p) {
                        cpu?.let { if (it.isHeld) it.release() }
                        wifi?.let { if (it.isHeld) it.release() }
                    } else {
                        cpu?.let { if (!it.isHeld) it.acquire(8 * 60 * 60 * 1000L) }
                        wifi?.let { if (!it.isHeld) it.acquire() }
                    }
                }
            }
            scope.launch {
                var prev: String? = null
                host.activeController.collect { name ->
                    val nm = getSystemService(NotificationManager::class.java)
                    nm.notify(NOTIFICATION_ID, notification(name))
                    // Báo nổi + rung ngay lúc có thiết bị vừa kết nối để người dùng biết mình đang bị xem.
                    if (name != null && name != prev) nm.notify(ALERT_NOTIFICATION_ID, alert(name))
                    if (name == null) nm.cancel(ALERT_NOTIFICATION_ID)
                    prev = name
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, Loc.t(R.string.couldn_t_start_screen_sharing, e.javaClass.simpleName, e.message))
            stopSelf()
        }
        return START_NOT_STICKY
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        capture?.onConfigurationChanged()
    }

    override fun onDestroy() {
        val host = (application as WdsApplication).container.remoteHost
        capture?.stop()
        capture = null
        wifi?.let { if (it.isHeld) it.release() }
        wifi = null
        cpu?.let { if (it.isHeld) it.release() }
        cpu = null
        if (host.capture != null) host.capture = null
        host.sharing.value = false
        scope.cancel()
        super.onDestroy()
    }

    private fun createChannel() = ensureChannels(this)

    private fun alert(controller: String): Notification = alertNotification(this, controller)

    private fun notification(controller: String?): Notification = ongoingNotification(this, controller, startedAt)

    companion object {

        /** Hai kênh thông báo (thường trực + báo nổi); dùng chung cho quay thủ công và quay tự động (không có dịch vụ). */
        fun ensureChannels(ctx: Context) {
            val nm = ctx.getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, Loc.t(R.string.screen_sharing), NotificationManager.IMPORTANCE_LOW).apply {
                    description = Loc.t(R.string.shown_while_this_device_lets_other)
                    setShowBadge(false)
                }
            )
            nm.createNotificationChannel(
                NotificationChannel(ALERT_CHANNEL_ID, Loc.t(R.string.a_device_is_viewing), NotificationManager.IMPORTANCE_HIGH).apply {
                    description = Loc.t(R.string.shows_a_heads_up_alert_and)
                    enableVibration(true)
                    vibrationPattern = longArrayOf(0, 300, 150, 300)
                    setShowBadge(false)
                }
            )
        }

        fun alertNotification(ctx: Context, controller: String): Notification {
            val stop = PendingIntent.getService(
                ctx, 2, Intent(ctx, ScreenCaptureService::class.java).setAction(ACTION_STOP),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            return NotificationCompat.Builder(ctx, ALERT_CHANNEL_ID)
                .setSmallIcon(android.R.drawable.ic_menu_view)
                .setContentTitle(Loc.t(R.string.is_viewing_your_screen, controller))
                .setContentText(Loc.t(R.string.not_you_tap_stop_to_disconnect))
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setCategory(NotificationCompat.CATEGORY_STATUS)
                .setAutoCancel(true)
                .setTimeoutAfter(4_000L) // thông báo thường trực vẫn còn; chỉ gỡ banner nổi cho đỡ che
                .addAction(0, Loc.t(R.string.stop), stop)
                .build()
        }

        fun ongoingNotification(ctx: Context, controller: String?, startedAt: Long): Notification {
            val open = PendingIntent.getActivity(
                ctx, 0, Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            val stop = PendingIntent.getService(
                ctx, 2, Intent(ctx, ScreenCaptureService::class.java).setAction(ACTION_STOP),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            return NotificationCompat.Builder(ctx, CHANNEL_ID)
                .setSmallIcon(android.R.drawable.ic_menu_view)
                .setContentTitle(if (controller != null) Loc.t(R.string.being_controlled_by, controller) else Loc.t(R.string.sharing_screen))
                .setContentText(Loc.t(R.string.only_devices_you_ve_allowed_can))
                .setContentIntent(open)
                .setOngoing(true)
                .setUsesChronometer(true)
                .setWhen(startedAt)
                .setShowWhen(true)
                .setOnlyAlertOnce(true)
                .setCategory(NotificationCompat.CATEGORY_SERVICE)
                .addAction(0, Loc.t(R.string.stop), stop)
                .build()
        }

        fun cancelNotifications(ctx: Context) {
            val nm = ctx.getSystemService(NotificationManager::class.java)
            nm.cancel(NOTIFICATION_ID)
            nm.cancel(ALERT_NOTIFICATION_ID)
        }

        /** Phát thông báo thường trực + báo nổi (rung) khi có thiết bị vừa kết nối ở chế độ quay tự động. */
        fun notifyAutoViewer(ctx: Context, controller: String, startedAt: Long) {
            ensureChannels(ctx)
            val nm = ctx.getSystemService(NotificationManager::class.java)
            runCatching {
                nm.notify(NOTIFICATION_ID, ongoingNotification(ctx, controller, startedAt))
                nm.notify(ALERT_NOTIFICATION_ID, alertNotification(ctx, controller))
            }
        }
        private const val TAG = "ScreenCaptureService"
        private const val ACTION_STOP = "com.wds.storage.REMOTE_STOP"
        private const val EXTRA_CODE = "code"
        private const val EXTRA_DATA = "data"
        private const val CHANNEL_ID = "wds_remote_capture"
        private const val NOTIFICATION_ID = 1002
        private const val ALERT_CHANNEL_ID = "wds_remote_viewer_alert"
        private const val ALERT_NOTIFICATION_ID = 1003

        /** Intent hiện hộp thoại ghi màn hình; Android 14+ ép chia sẻ toàn màn hình (không cho chọn một app). */
        fun consentIntent(ctx: Context): Intent {
            val mpm = ctx.getSystemService(MediaProjectionManager::class.java)
            return if (Build.VERSION.SDK_INT >= 34) {
                mpm.createScreenCaptureIntent(MediaProjectionConfig.createConfigForDefaultDisplay())
            } else {
                mpm.createScreenCaptureIntent()
            }
        }

        /** Gọi ngay sau khi người dùng đồng ý (resultCode/data từ hộp thoại trên). */
        fun start(ctx: Context, resultCode: Int, data: Intent) {
            ctx.startForegroundService(
                Intent(ctx, ScreenCaptureService::class.java).putExtra(EXTRA_CODE, resultCode).putExtra(EXTRA_DATA, data)
            )
        }

        fun stop(ctx: Context) {
            ctx.stopService(Intent(ctx, ScreenCaptureService::class.java))
            (ctx.applicationContext as? WdsApplication)?.container?.remoteHost?.endAutoSession()
        }
    }
}
