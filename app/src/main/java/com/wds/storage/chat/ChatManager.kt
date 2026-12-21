package com.wds.storage.chat

import com.wds.storage.R
import com.wds.storage.Loc
import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.wds.storage.MainActivity
import com.wds.storage.database.DeviceDao
import com.wds.storage.database.DeviceEntity
import com.wds.storage.database.MessageDao
import com.wds.storage.database.MessageEntity
import com.wds.storage.database.MessageState
import com.wds.storage.network.jsonOf
import com.wds.storage.rendezvous.PeerDialer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * Nhắn tin giữa các máy đã ghép nối, đi trên cùng kết nối đã xác thực với truyền tệp (LAN, đục NAT hoặc relay):
 *  A → B `{"t":"msg","id":uuid,"text":..,"ts":..}`;  B → A `{"t":"msg_ok"}` sau khi đã lưu.
 *  - Máy kia offline: tin nằm ở trạng thái PENDING và tự gửi lại khi máy đó online.
 *  - Gửi lại cùng id không tạo tin thứ hai (máy nhận bỏ qua id đã có), nên mất kết nối giữa chừng không gây trùng.
 *  - Mỗi máy kia có một khoá riêng để tin đi theo đúng thứ tự.
 */
class ChatManager(
    private val ctx: Context,
    private val scope: CoroutineScope,
    private val deviceDao: DeviceDao,
    private val dao: MessageDao,
    private val dialer: PeerDialer,
) {
    /** Cuộc trò chuyện đang mở trên màn hình: tin đến từ máy đó không báo thông báo và được đánh dấu đã đọc ngay. */
    @Volatile var openDeviceId: String? = null

    private val locks = ConcurrentHashMap<String, Mutex>()

    /** Số tin chưa đọc theo từng máy. */
    val unread: Flow<Map<String, Int>> = dao.observeUnread().map { list -> list.associate { it.deviceId to it.n } }

    init {
        // Máy nào vừa online (hoặc app vừa mở mà máy đó đã online) thì gửi nốt các tin đang chờ.
        scope.launch(Dispatchers.IO) {
            deviceDao.observeAll()
                .map { list -> list.filter { !it.isLocal && it.isOnline }.map { it.id }.toSet() }
                .distinctUntilChanged()
                .collect { online ->
                    for (id in online) scope.launch(Dispatchers.IO) { flushPending(id) }
                }
        }
    }

    fun observe(deviceId: String): Flow<List<MessageEntity>> = dao.observe(deviceId)

    /** Lưu rồi gửi. Trả về false nếu nội dung không hợp lệ (rỗng hoặc quá dài). */
    suspend fun send(deviceId: String, text: String): Boolean {
        val body = text.trim()
        if (body.isEmpty() || !ChatExtras.fits(body)) return false
        val m = MessageEntity(
            id = UUID.randomUUID().toString(), deviceId = deviceId, outgoing = true, body = body,
            ts = System.currentTimeMillis(), state = MessageState.PENDING, isRead = true,
        )
        dao.insert(m)
        deliver(m.id)
        return true
    }

    /** Gửi lại một tin đã lỗi hoặc đang chờ. */
    suspend fun retry(id: String) {
        val m = dao.get(id) ?: return
        if (!m.outgoing || m.state == MessageState.SENT) return
        dao.setState(id, MessageState.PENDING)
        deliver(id)
    }

    suspend fun delete(id: String) = dao.delete(id)

    suspend fun clear(deviceId: String) = dao.clear(deviceId)

    suspend fun markRead(deviceId: String) = dao.markRead(deviceId)

    private suspend fun flushPending(deviceId: String) {
        for (m in dao.pendingFor(deviceId)) deliver(m.id)
    }

    private suspend fun deliver(id: String) {
        val first = dao.get(id) ?: return
        locks.getOrPut(first.deviceId) { Mutex() }.withLock {
            val m = dao.get(id) ?: return
            if (m.state != MessageState.PENDING) return
            val d = deviceDao.get(m.deviceId)
            if (d == null || d.isLocal) {
                dao.setState(id, MessageState.FAILED)
                return
            }
            try {
                val reply = withContext(Dispatchers.IO) {
                    dialer.connect(d).use { conn ->
                        conn.send(jsonOf("t" to "msg", "id" to m.id, "text" to m.body, "ts" to m.ts, "av" to ChatExtras.avatar(ctx, "me")))
                        conn.receive()
                    }
                }
                when (reply.optString("t")) {
                    "msg_ok" -> dao.setState(id, MessageState.SENT)
                    // Máy kia không hiểu tin nhắn (bản app cũ) hoặc không còn ghép nối: gửi lại cũng vô ích.
                    else -> dao.setState(id, MessageState.FAILED)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Không tới được máy kia hoặc mất kết nối giữa chừng: giữ PENDING, sẽ gửi lại khi máy đó online.
            }
        }
    }

    /**
     * Máy kia (đã qua kiểm tra ghép nối ở PeerRequestHandler) gửi tin tới. Trả true nếu đã lưu (kể cả khi đã có từ trước),
     * false nếu nội dung không hợp lệ hoặc không nhận ra thiết bị.
     */
    suspend fun onIncoming(fingerprint: String, msg: JSONObject): Boolean {
        val d = deviceDao.getByFingerprint(fingerprint) ?: return false
        val id = msg.optString("id")
        val text = msg.optString("text")
        if (id.length !in 8..64 || text.isBlank() || !ChatExtras.fits(text)) return false
        ChatExtras.setAvatar(ctx, d.id, msg.optString("av"))
        val viewing = openDeviceId == d.id
        val added = dao.insert(
            MessageEntity(
                id = id, deviceId = d.id, outgoing = false, body = text,
                ts = System.currentTimeMillis(), state = MessageState.RECEIVED, isRead = viewing,
            )
        ) != -1L
        if (added && !viewing) notify(d, if (text.startsWith(ChatExtras.VOICE)) Loc.t(R.string.voice_message) else text)
        return true
    }

    private fun notify(d: DeviceEntity, text: String) {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return
        runCatching {
            val nm = ctx.getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL, Loc.t(R.string.messages), NotificationManager.IMPORTANCE_HIGH).apply {
                    description = Loc.t(R.string.messages_from_paired_devices)
                }
            )
            val open = PendingIntent.getActivity(
                ctx, d.id.hashCode(),
                Intent(ctx, MainActivity::class.java)
                    .putExtra(MainActivity.EXTRA_OPEN_CHAT, d.id)
                    .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            val n = NotificationCompat.Builder(ctx, CHANNEL)
                .setSmallIcon(android.R.drawable.stat_notify_chat)
                .setContentTitle(d.name)
                .setContentText(text)
                .setStyle(NotificationCompat.BigTextStyle().bigText(text))
                .setContentIntent(open)
                .setAutoCancel(true)
                .setCategory(NotificationCompat.CATEGORY_MESSAGE)
                .build()
            nm.notify(NOTIFY_BASE + (d.id.hashCode() and 0xFFFF), n)
        }
    }

    companion object {
        const val MAX_CHARS = 4_000
        private const val CHANNEL = "wds_chat"
        private const val NOTIFY_BASE = 3000
    }
}
