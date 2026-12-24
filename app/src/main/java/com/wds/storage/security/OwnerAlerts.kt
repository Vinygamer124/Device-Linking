package com.wds.storage.security

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.wds.storage.Loc
import com.wds.storage.MainActivity
import com.wds.storage.R

/** Chống dùng lén: chủ máy phải luôn được báo, cả lúc đang bị xem lẫn khi còn máy khác giữ quyền. */
object OwnerAlerts {
    private const val CHANNEL = "wds_access_reminder"
    private const val ID = 7600
    private const val EVERY_MS = 24L * 60 * 60 * 1000

    /** false nếu thông báo của app (hoặc của kênh [channel]) bị tắt: khi đó không phục vụ phiên xem nào. */
    fun canNotify(c: Context, channel: String? = null): Boolean {
        val nm = NotificationManagerCompat.from(c)
        if (!nm.areNotificationsEnabled()) return false
        return channel == null || nm.getNotificationChannel(channel)?.importance != NotificationManager.IMPORTANCE_NONE
    }

    /** Mỗi ngày một lần, nhắc chủ máy những máy nào đang có quyền. */
    fun remindIfDue(c: Context, names: List<String>) {
        if (names.isEmpty() || !canNotify(c)) return
        val prefs = c.getSharedPreferences("wds_alerts", Context.MODE_PRIVATE)
        val now = System.currentTimeMillis()
        if (now - prefs.getLong("last", 0L) in 0 until EVERY_MS) return
        val nm = c.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL, Loc.t(R.string.access_reminder_title), NotificationManager.IMPORTANCE_DEFAULT),
        )
        val open = PendingIntent.getActivity(c, ID, Intent(c, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val text = Loc.t(R.string.access_reminder_text, names.joinToString(", "))
        nm.notify(
            ID,
            NotificationCompat.Builder(c, CHANNEL)
                .setSmallIcon(android.R.drawable.ic_menu_view)
                .setContentTitle(Loc.t(R.string.access_reminder_title))
                .setContentText(text)
                .setStyle(NotificationCompat.BigTextStyle().bigText(text))
                .setContentIntent(open)
                .build(),
        )
        prefs.edit().putLong("last", now).apply()
    }
}
