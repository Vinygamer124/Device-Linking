package com.wds.storage.location

import com.wds.storage.security.OwnerAlerts
import com.wds.storage.R
import com.wds.storage.Loc
import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Looper
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.wds.storage.device.SettingsStore
import com.wds.storage.network.PeerConnection
import com.wds.storage.network.jsonOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger

/**
 * Phía chia sẻ vị trí. CHỈ phát vị trí khi đủ ba điều kiện, và chỉ trong lúc bên kia đang mở màn hình "Xem vị trí":
 *  1. chủ máy bật công tắc [sharing] (được lưu lại, nên service tự dựng lại sau khi bị hệ thống tắt vẫn đang chia sẻ);
 *  2. thiết bị gọi nằm trong danh sách được phép (dùng chung danh sách với điều khiển từ xa);
 *  3. app có quyền vị trí chính xác của hệ thống.
 * Bên xem đóng màn hình hoặc rớt kết nối thì GPS được tắt ngay. Trong lúc có người xem, máy hiện thông báo.
 */
class LocationHost(
    private val context: Context,
    private val settings: SettingsStore,
) {
    val sharing = MutableStateFlow(settings.locationSharing.value)

    fun setSharing(on: Boolean) {
        settings.setLocationSharing(on)
        sharing.value = on
    }

    /** Tên thiết bị đang xem vị trí máy này (cho UI), null nếu không ai xem. */
    val activeViewer = MutableStateFlow<String?>(null)

    private val viewers = AtomicInteger(0)

    @Volatile private var last: Location? = null

    fun hasPermission(): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

    @SuppressLint("MissingPermission")
    suspend fun serve(conn: PeerConnection, viewerFp: String, viewerName: String) {
        val reason = when {
            viewerFp !in settings.locationAllowed.value -> "not_allowed"
            !OwnerAlerts.canNotify(context, CHANNEL) -> "notifications_off"
            !sharing.value -> "not_sharing"
            !hasPermission() -> "no_permission"
            else -> null
        }
        if (reason != null) {
            conn.send(jsonOf("t" to "loc_denied", "reason" to reason))
            return
        }
        val lm = context.getSystemService(Context.LOCATION_SERVICE) as LocationManager
        // Dùng mọi nguồn đang bật (mạng/Wi-Fi/fused cho vị trí gần như tức thì, GPS để chính xác dần) thay vì chỉ chờ GPS khóa vệ tinh.
        val providers = PROVIDERS.filter { p -> runCatching { lm.isProviderEnabled(p) }.getOrDefault(false) }
        if (providers.none { it != LocationManager.PASSIVE_PROVIDER }) {
            conn.send(jsonOf("t" to "loc_denied", "reason" to "gps_off"))
            return
        }
        val listener = object : LocationListener {
            override fun onLocationChanged(location: Location) {
                offer(location)
            }
            @Deprecated("Deprecated in Java")
            override fun onStatusChanged(provider: String?, status: Int, extras: android.os.Bundle?) = Unit
            override fun onProviderEnabled(provider: String) = Unit
            override fun onProviderDisabled(provider: String) = Unit
        }
        try {
            // Điểm ban đầu có ngay (mili-giây) từ bản ghi gần nhất của MỌI nguồn; sẽ được thay khi có toạ độ tươi/chính xác hơn.
            for (p in providers) runCatching { lm.getLastKnownLocation(p) }.getOrNull()?.let { offer(it) }
            for (p in providers) {
                runCatching { lm.requestLocationUpdates(p, UPDATE_MS, 0f, listener, Looper.getMainLooper()) }
            }
            // Android 11+: xin thêm một lần định vị nhanh (dùng cache của hệ thống + mạng) để có toạ độ đầu tiên sớm nhất.
            if (android.os.Build.VERSION.SDK_INT >= 30) {
                val fast = if (android.os.Build.VERSION.SDK_INT >= 31 && "fused" in providers) "fused"
                else providers.firstOrNull { it == LocationManager.NETWORK_PROVIDER } ?: providers.first()
                runCatching {
                    lm.getCurrentLocation(fast, null, context.mainExecutor) { loc -> if (loc != null) offer(loc) }
                }
            }
        } catch (e: SecurityException) {
            conn.send(jsonOf("t" to "loc_denied", "reason" to "no_permission"))
            return
        }
        conn.send(jsonOf("t" to "loc_ok"))
        conn.setTimeout(HOST_READ_TIMEOUT_MS)
        activeViewer.value = viewerName
        if (viewers.incrementAndGet() == 1) notify(viewerName)
        try {
            coroutineScope {
                val writer = launch(Dispatchers.IO) { writeLoop(conn, viewerFp) }
                try {
                    // Bên xem gửi "ping" mỗi vài giây; im quá hạn hoặc đóng kết nối = kết thúc.
                    while (true) conn.receive()
                } finally {
                    writer.cancel()
                    conn.close()
                }
            }
        } catch (e: IOException) {
            // Bên xem đóng màn hình, rớt mạng hoặc quá hạn: phiên kết thúc bình thường.
        } finally {
            runCatching { lm.removeUpdates(listener) }
            if (viewers.decrementAndGet() == 0) {
                last = null
                activeViewer.value = null
                cancelNotification()
            }
        }
    }


    /** Giữ lại toạ độ tốt hơn giữa nguồn cũ và mới (mới hơn, hoặc chính xác hơn khi không quá cũ). */
    @Synchronized
    private fun offer(n: Location) {
        val c = last
        if (c == null || isBetter(n, c)) last = n
    }

    private fun isBetter(n: Location, c: Location): Boolean {
        val dt = n.time - c.time
        if (dt > TWO_MIN) return true
        if (dt < -TWO_MIN) return false
        val n_acc = if (n.hasAccuracy()) n.accuracy else Float.MAX_VALUE
        val c_acc = if (c.hasAccuracy()) c.accuracy else Float.MAX_VALUE
        val dAcc = n_acc - c_acc
        if (dAcc < 0) return true
        if (dt > 0 && dAcc == 0f) return true
        return dt > 0 && dAcc <= 100f && n.provider == c.provider
    }

    private suspend fun writeLoop(conn: PeerConnection, fp: String) {
        var sentKey = 0L
        var lastBeat = 0L
        try {
            while (true) {
                if (!sharing.value || fp !in settings.locationAllowed.value || !hasPermission() ||
                    !OwnerAlerts.canNotify(context, CHANNEL)
                ) {
                    conn.send(jsonOf("t" to "loc_end", "reason" to "stopped"))
                    return
                }
                val l = last
                val key = if (l == null) 0L else l.time xor (l.accuracy.toBits().toLong() shl 32) xor l.latitude.toBits()
                val now = System.currentTimeMillis()
                if (l != null && key != sentKey) {
                    sentKey = key
                    lastBeat = now
                    conn.send(
                        jsonOf(
                            "t" to "loc", "lat" to l.latitude, "lon" to l.longitude,
                            "acc" to (if (l.hasAccuracy()) l.accuracy.toDouble() else -1.0),
                            "spd" to (if (l.hasSpeed()) l.speed.toDouble() else -1.0),
                            "brg" to (if (l.hasBearing()) l.bearing.toDouble() else -1.0),
                            "ts" to l.time,
                        )
                    )
                } else if (now - lastBeat >= UPDATE_MS) {
                    lastBeat = now
                    conn.send(jsonOf("t" to "loc_wait")) // chưa có toạ độ mới: báo còn sống
                }
                delay(POLL_MS)
            }
        } catch (e: IOException) {
            // Socket đã đóng.
        } finally {
            conn.close()
        }
    }

    private fun notify(viewerName: String) {
        val nm = context.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL, Loc.t(R.string.location_sharing), NotificationManager.IMPORTANCE_DEFAULT)
        )
        val n: Notification = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_menu_mylocation)
            .setContentTitle(Loc.t(R.string.sharing_location))
            .setContentText(Loc.t(R.string.is_viewing_this_device_s_location, viewerName))
            .setOngoing(true)
            .build()
        runCatching { nm.notify(NOTIFICATION_ID, n) }
    }

    private fun cancelNotification() {
        runCatching { context.getSystemService(NotificationManager::class.java).cancel(NOTIFICATION_ID) }
    }

    private companion object {
        const val UPDATE_MS = 1_000L
        const val POLL_MS = 250L
        const val TWO_MIN = 2 * 60 * 1000L
        val PROVIDERS = listOf("fused", LocationManager.NETWORK_PROVIDER, LocationManager.GPS_PROVIDER, LocationManager.PASSIVE_PROVIDER)
        const val HOST_READ_TIMEOUT_MS = 15_000
        const val CHANNEL = "wds_location"
        const val NOTIFICATION_ID = 7421
    }
}
