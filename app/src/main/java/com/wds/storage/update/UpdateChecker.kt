package com.wds.storage.update

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.pm.PackageInfoCompat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/** Một bản phát hành mới hơn bản đang cài. [url] là trang Release trên github.com. */
data class UpdateInfo(val tag: String, val title: String, val url: String, val notes: String)

sealed interface UpdateStatus {
    object Idle : UpdateStatus
    object Checking : UpdateStatus
    data class UpToDate(val checkedAt: Long) : UpdateStatus
    data class Available(val info: UpdateInfo) : UpdateStatus
    data class Failed(val message: String) : UpdateStatus
}

/**
 * Kiểm tra bản cập nhật qua GitHub Releases API (không cần token với kho công khai):
 *
 *     GET https://api.github.com/repos/{owner}/{repo}/releases/latest
 *
 * Trả về release mới nhất KHÔNG phải nháp/pre-release; ta đọc `tag_name`, `name`, `body` và `html_url` (trang Release).
 * Khi có bản mới hơn: hiện thông báo hệ thống (bấm vào mở trang Release trong trình duyệt) và đặt [available] để màn hình
 * Thiết bị hiện thẻ nhắc. App KHÔNG tự tải/cài APK; người dùng tải ở trang Release rồi cài đè (cùng khoá ký nên cài đè được).
 *
 * [repo] dạng "owner/name"; để trống thì tính năng tắt (build cục bộ không có GITHUB_REPOSITORY). Giới hạn của GitHub cho
 * yêu cầu không đăng nhập là 60 lần/giờ/IP; ta chỉ hỏi tối đa mỗi [INTERVAL_MS] nên rất xa mức đó.
 */
class UpdateChecker(private val app: Context, private val repo: String) {
    private val prefs = app.getSharedPreferences("wds_update", Context.MODE_PRIVATE)

    val enabled: Boolean = REPO_FORMAT.matches(repo)

    val available = MutableStateFlow<UpdateInfo?>(null)
    val status = MutableStateFlow<UpdateStatus>(UpdateStatus.Idle)

    /** Tag mà người dùng đã bấm tắt thẻ nhắc; thẻ chỉ hiện lại khi có tag mới hơn. */
    val dismissedTag = MutableStateFlow(prefs.getString(KEY_DISMISSED, null))

    fun dismiss(info: UpdateInfo) {
        prefs.edit().putString(KEY_DISMISSED, info.tag).apply()
        dismissedTag.value = info.tag
    }

    /** Gọi định kỳ: chỉ thật sự hỏi GitHub khi đã quá [INTERVAL_MS] kể từ lần hỏi trước. */
    suspend fun checkIfDue() {
        if (!enabled) return
        if (System.currentTimeMillis() - prefs.getLong(KEY_LAST, 0L) < INTERVAL_MS) return
        check(notify = true)
    }

    /** Hỏi GitHub ngay (nút "Kiểm tra ngay"). [notify] = false thì không bắn thông báo hệ thống. */
    suspend fun check(notify: Boolean = true) {
        if (!enabled) {
            status.value = UpdateStatus.Failed("Chưa cấu hình kho GitHub (xem docs/updates.md).")
            return
        }
        status.value = UpdateStatus.Checking
        try {
            val release = withContext(Dispatchers.IO) { fetchLatest() }
            prefs.edit().putLong(KEY_LAST, System.currentTimeMillis()).apply()
            val (name, code) = installed()
            if (UpdateVersion.isNewer(release.tag, name, code)) {
                available.value = release
                status.value = UpdateStatus.Available(release)
                if (notify) notifyUpdate(release)
            } else {
                available.value = null
                status.value = UpdateStatus.UpToDate(System.currentTimeMillis())
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            status.value = UpdateStatus.Failed(e.message ?: e.javaClass.simpleName)
        }
    }

    private fun installed(): Pair<String, Long> {
        val info = app.packageManager.getPackageInfo(app.packageName, 0)
        return (info.versionName ?: "") to PackageInfoCompat.getLongVersionCode(info)
    }

    /** Một lần GET tới Releases API; ném IOException có lời giải thích dễ hiểu khi lỗi. */
    private fun fetchLatest(): UpdateInfo {
        val conn = URL("https://api.github.com/repos/$repo/releases/latest").openConnection() as HttpURLConnection
        try {
            conn.connectTimeout = 8_000
            conn.readTimeout = 8_000
            conn.setRequestProperty("Accept", "application/vnd.github+json")
            conn.setRequestProperty("X-GitHub-Api-Version", "2022-11-28")
            conn.setRequestProperty("User-Agent", "DeviceLinking-UpdateCheck") // GitHub từ chối yêu cầu không có User-Agent
            when (val code = conn.responseCode) {
                200 -> Unit
                404 -> throw IOException("Kho chưa có bản phát hành nào (hoặc kho là riêng tư).")
                403, 429 -> throw IOException("GitHub đang giới hạn số lần hỏi (60/giờ), thử lại sau.")
                else -> throw IOException("GitHub trả mã $code.")
            }
            val body = conn.inputStream.bufferedReader().use { it.readText() }
            val o = JSONObject(body)
            val tag = o.optString("tag_name")
            val url = o.optString("html_url")
            if (tag.isEmpty() || !url.startsWith("https://github.com/")) throw IOException("Phản hồi của GitHub không hợp lệ.")
            val name = o.optString("name").ifBlank { tag }
            return UpdateInfo(tag, name, url, o.optString("body").take(2_000))
        } finally {
            conn.disconnect()
        }
    }

    private fun notifyUpdate(info: UpdateInfo) {
        if (prefs.getString(KEY_NOTIFIED, null) == info.tag) return
        val nmc = NotificationManagerCompat.from(app)
        // Chưa được cấp quyền thông báo (Android 13+): đừng đánh dấu "đã báo" để lần sau còn báo lại; thẻ trong app vẫn hiện.
        if (!nmc.areNotificationsEnabled()) return
        val nm = app.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "Bản cập nhật", NotificationManager.IMPORTANCE_DEFAULT).apply {
                description = "Báo khi có bản Device Linking mới trên GitHub"
            }
        )
        val open = PendingIntent.getActivity(
            app, REQUEST_CODE, viewIntent(info.url), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val text = "${info.title} — nhấn để mở trang Release trên GitHub"
        val n = NotificationCompat.Builder(app, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle("Có bản cập nhật mới")
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(open)
            .setAutoCancel(true)
            .setOnlyAlertOnce(true)
            .build()
        try {
            nm.notify(NOTIFICATION_ID, n)
            prefs.edit().putString(KEY_NOTIFIED, info.tag).apply()
        } catch (_: SecurityException) {
            // Thiếu quyền: bỏ qua.
        }
    }

    companion object {
        const val INTERVAL_MS = 6L * 60 * 60 * 1000
        private const val CHANNEL_ID = "wds_update"
        private const val NOTIFICATION_ID = 2001
        private const val REQUEST_CODE = 2001
        private const val KEY_LAST = "last_check"
        private const val KEY_NOTIFIED = "notified_tag"
        private const val KEY_DISMISSED = "dismissed_tag"
        private val REPO_FORMAT = Regex("^[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+$")

        /** Intent mở trang Release trong trình duyệt. Chỉ nhận địa chỉ github.com. */
        fun viewIntent(url: String): Intent =
            Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
}
