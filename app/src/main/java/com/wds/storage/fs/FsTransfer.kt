package com.wds.storage.fs

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.wds.storage.Loc
import com.wds.storage.WdsApplication
import com.wds.storage.ui.common.formatBytes
import kotlinx.coroutines.*
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException

private fun s(vi: String, en: String) = if (Loc.language() == "vi") vi else en

fun fsError(e: Throwable): String = when (e.message) {
    "not_allowed" -> s("Máy kia chưa bật cho phép máy này xem bộ nhớ.", "The other phone has not allowed this phone.")
    "no_permission" -> s("Máy đó chưa cấp quyền truy cập tất cả tệp.", "That phone has not granted all files access.")
    "unknown_request" -> s("Hãy cập nhật app trên máy kia.", "Update the app on the other phone.")
    else -> s("Lỗi: ", "Error: ") + (e.message ?: e.javaClass.simpleName)
}

/** Một mục cần chép/di chuyển. Thiết bị "" là máy này. */
data class FsJob(
    val src: String, val from: String, val dir: Boolean, val size: Long,
    val dst: String, val dstDir: String, val move: Boolean,
    /** Đường dẫn đích đã chọn; rỗng = chưa bắt đầu. */
    val to: String = "",
    /** Đã chép xong, chỉ còn xoá bản gốc. */
    val copied: Boolean = false,
) {
    val name get() = from.substringAfterLast('/')
    fun json() = JSONObject().put("src", src).put("from", from).put("dir", dir).put("size", size)
        .put("dst", dst).put("dstDir", dstDir).put("move", move).put("to", to).put("copied", copied)

    companion object {
        fun of(o: JSONObject) = FsJob(o.getString("src"), o.getString("from"), o.getBoolean("dir"), o.getLong("size"),
            o.getString("dst"), o.getString("dstDir"), o.getBoolean("move"), o.getString("to"), o.getBoolean("copied"))
    }
}

/** Hàng đợi lưu xuống đĩa: app bị tắt thì lần chạy sau làm tiếp. Trạng thái giao diện đổi trên luồng nào cũng được. */
object FsQueue {
    var status by mutableStateOf<String?>(null)
    var changes by mutableStateOf(0)
    var pending by mutableStateOf(0)

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("fs_queue", Context.MODE_PRIVATE)

    @Synchronized fun load(ctx: Context): List<FsJob> {
        val a = JSONArray(prefs(ctx).getString("jobs", "[]"))
        return List(a.length()) { FsJob.of(a.getJSONObject(it)) }
    }

    @Synchronized private fun save(ctx: Context, jobs: List<FsJob>) {
        prefs(ctx).edit().putString("jobs", JSONArray(jobs.map { it.json() }).toString()).commit()
        pending = jobs.size
    }

    @Synchronized fun add(ctx: Context, jobs: List<FsJob>) { save(ctx, load(ctx) + jobs); kick(ctx) }
    @Synchronized fun head(ctx: Context, job: FsJob) = save(ctx, listOf(job) + load(ctx).drop(1))
    @Synchronized fun pop(ctx: Context) = save(ctx, load(ctx).drop(1))
    @Synchronized fun clear(ctx: Context) = save(ctx, emptyList())

    fun kick(ctx: Context) {
        pending = load(ctx).size
        if (pending == 0) return
        // Android có thể từ chối khi app đang ở nền; hàng đợi vẫn còn và chạy khi mở lại app.
        runCatching { ctx.startForegroundService(Intent(ctx, FsTransferService::class.java)) }
    }

    fun cancel(ctx: Context) {
        clear(ctx)
        ctx.stopService(Intent(ctx, FsTransferService::class.java))
        status = null
    }
}

class FsTransferService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var worker: Job? = null
    private var lock: PowerManager.WakeLock? = null
    private var lastNotify = 0L

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        getSystemService(NotificationManager::class.java)
            .createNotificationChannel(NotificationChannel("fs", s("Truyền tệp", "File transfer"), NotificationManager.IMPORTANCE_LOW))
        val n = note(s("Đang chuẩn bị…", "Preparing…"))
        try {
            if (Build.VERSION.SDK_INT >= 29) startForeground(ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
            else startForeground(ID, n)
        } catch (e: Exception) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (worker?.isActive != true) {
            lock = getSystemService(PowerManager::class.java)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "wds:fs").apply { acquire(6 * 3_600_000L) }
            worker = scope.launch { work() }
        }
        return START_STICKY
    }

    private fun note(text: String): Notification = Notification.Builder(this, "fs")
        .setSmallIcon(android.R.drawable.stat_sys_download)
        .setContentTitle(s("Đang truyền tệp", "Transferring files"))
        .setContentText(text).setOngoing(true).setOnlyAlertOnce(true).build()

    private fun show(text: String, force: Boolean = false) {
        val now = System.currentTimeMillis()
        if (!force && now - lastNotify < 800) return
        lastNotify = now
        FsQueue.status = text
        getSystemService(NotificationManager::class.java).notify(ID, note(text))
    }

    private suspend fun fsFor(device: String): Fs {
        val c = (application as WdsApplication).container
        if (device.isEmpty()) return LocalFs(applicationContext)
        return RemoteFs(c.dialer, c.db.deviceDao().get(device) ?: error("not_paired"))
    }

    private suspend fun work() {
        var tries = 0
        var failed: String? = null
        while (true) {
            val job = FsQueue.load(this).firstOrNull() ?: break
            try {
                run(job)
                currentCoroutineContext().ensureActive()
                FsQueue.pop(this)
                tries = 0
            } catch (e: CancellationException) {
                throw e
            } catch (e: IOException) {
                currentCoroutineContext().ensureActive()
                if (e.message in PERMANENT) {
                    failed = "${job.name}: ${fsError(e)}"
                    FsQueue.pop(this)
                    continue
                }
                // Mất mạng: đợi rồi thử lại. Sau 40 lần thì dừng, giữ hàng đợi.
                if (++tries > 40) { failed = fsError(e); break }
                show(s("Mất kết nối, sẽ thử lại…", "Connection lost, retrying…"), true)
                delay(15_000)
            } catch (e: Exception) {
                currentCoroutineContext().ensureActive()
                failed = "${job.name}: ${fsError(e)}"
                FsQueue.pop(this)
            }
            FsQueue.changes++
        }
        FsQueue.status = failed
        FsQueue.changes++
        // Có thể vừa có việc mới được thêm trong lúc đang kết thúc.
        withContext(Dispatchers.Main) {
            if (failed == null && FsQueue.load(this@FsTransferService).isNotEmpty()) worker = scope.launch { work() }
            else stopSelf()
        }
    }

    private suspend fun run(start: FsJob) {
        var job = start
        val src = fsFor(job.src)
        val dst = fsFor(job.dst)
        val same = job.src == job.dst
        if (job.to.isEmpty()) {
            require(!(same && job.dir && (job.dstDir == job.from || job.dstDir.startsWith(job.from + "/")))) {
                s("Không thể dán thư mục vào chính nó.", "Cannot paste a folder into itself.")
            }
            if (same && job.move && job.from.substringBeforeLast('/', "") == job.dstDir) return
            val used = dst.list(job.dstDir).map { it.name.lowercase() }.toSet()
            val dot = if (job.dir) -1 else job.name.lastIndexOf('.')
            var name = job.name
            var i = 2
            while (name.lowercase() in used) {
                name = if (dot > 0) job.name.substring(0, dot) + " ($i)" + job.name.substring(dot) else job.name + " ($i)"
                i++
            }
            job = job.copy(to = join(job.dstDir, name))
            currentCoroutineContext().ensureActive()
            FsQueue.head(this, job)
        }
        if (same && job.move) {
            // Có thể đã đổi tên xong ngay trước khi app bị tắt.
            val done = dst.list(job.dstDir).any { it.name == job.to.substringAfterLast('/') } &&
                src.list(job.from.substringBeforeLast('/', "")).none { it.name == job.name }
            if (!done) src.rename(job.from, job.to)
            return
        }
        if (!job.copied) {
            copy(src, job.from, job.dir, job.size, dst, job.to)
            job = job.copy(copied = true)
            currentCoroutineContext().ensureActive()
            FsQueue.head(this, job)
        }
        if (job.move) src.delete(job.from)
    }

    /** Tệp đã có đúng kích thước ở đích là tệp đã chép xong trước đó (ghi qua tệp tạm nên không có tệp dở). */
    private suspend fun copy(src: Fs, from: String, dir: Boolean, size: Long, dst: Fs, to: String) {
        currentCoroutineContext().ensureActive()
        val old = dst.list(to.substringBeforeLast('/', "")).firstOrNull { it.name == to.substringAfterLast('/') }
        if (dir) {
            if (old == null) dst.mkdir(to)
            src.list(from).forEach { copy(src, join(from, it.name), it.dir, it.size, dst, join(to, it.name)) }
        } else if (old == null || old.dir || old.size != size) {
            val ctx = currentCoroutineContext()
            src.read(from) { input ->
                dst.write(to, input) { done ->
                    ctx.ensureActive()
                    show("${from.substringAfterLast('/')}: ${formatBytes(done)} / ${formatBytes(size)}")
                }
            }
        }
    }

    override fun onDestroy() {
        scope.cancel()
        runCatching { lock?.takeIf { it.isHeld }?.release() }
        super.onDestroy()
    }

    private companion object {
        const val ID = 7301
        val PERMANENT = setOf("not_allowed", "no_permission", "bad_path", "cannot_read", "mkdir_failed",
            "delete_failed", "rename_failed", "write_failed", "exists", "unknown_request")
    }
}
