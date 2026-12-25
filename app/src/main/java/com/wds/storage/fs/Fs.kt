package com.wds.storage.fs

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.os.Build
import android.os.Environment
import com.wds.storage.database.DeviceEntity
import com.wds.storage.network.Frames
import com.wds.storage.network.PeerConnection
import com.wds.storage.network.jsonOf
import com.wds.storage.rendezvous.PeerDialer
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream

/**
 * Giao thức file riêng của Device Linking (không phải ftp://): các yêu cầu fs_* đi trên kết nối Iroh
 * đã mã hoá và xác thực. Đường dẫn luôn tương đối với gốc bộ nhớ trong, "" là gốc.
 */
data class FsEntry(val name: String, val dir: Boolean, val size: Long, val time: Long)

fun join(dir: String, name: String) = if (dir.isEmpty()) name else "$dir/$name"

interface Fs {
    suspend fun list(path: String): List<FsEntry>
    /** Tìm trong [path] và mọi thư mục con; [FsEntry.name] là đường dẫn tương đối với [path]. */
    suspend fun search(path: String, query: String): List<FsEntry>
    /** Ảnh JPEG thu nhỏ; null nếu không phải ảnh/video. */
    suspend fun thumb(path: String): ByteArray?
    suspend fun mkdir(path: String)
    suspend fun delete(path: String)
    suspend fun rename(from: String, to: String)
    /** [block] đọc nội dung tệp; kết nối/luồng được đóng khi block kết thúc. */
    suspend fun read(path: String, block: suspend (InputStream) -> Unit)
    suspend fun write(path: String, src: InputStream, progress: (Long) -> Unit)
}

fun hasStorageAccess(ctx: Context): Boolean =
    if (Build.VERSION.SDK_INT >= 30) Environment.isExternalStorageManager()
    else ctx.checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED

class LocalFs(private val ctx: Context) : Fs {
    private val root get() = Environment.getExternalStorageDirectory().canonicalFile

    fun fileOf(path: String): File = file(path)

    private fun file(path: String, allowRoot: Boolean = false): File {
        if (!hasStorageAccess(ctx)) throw IOException("no_permission")
        val r = root
        val f = File(r, path).canonicalFile
        val inside = f.path.startsWith(r.path + File.separator) || (allowRoot && f == r)
        if (!inside) throw IOException("bad_path")
        return f
    }

    override suspend fun list(path: String): List<FsEntry> =
        (file(path, true).listFiles() ?: throw IOException("cannot_read"))
            .map { FsEntry(it.name, it.isDirectory, if (it.isFile) it.length() else 0L, it.lastModified()) }

    override suspend fun search(path: String, query: String): List<FsEntry> {
        val base = file(path, true)
        val end = System.currentTimeMillis() + 8_000
        return base.walkTopDown().onFail { _, _ -> }
            .takeWhile { System.currentTimeMillis() < end }
            .filter { it != base && it.name.contains(query, true) }
            .take(200)
            .map { FsEntry(it.relativeTo(base).path, it.isDirectory, if (it.isFile) it.length() else 0L, it.lastModified()) }
            .toList()
    }

    override suspend fun thumb(path: String): ByteArray? = runCatching {
        val f = file(path)
        val bmp = when (f.extension.lowercase()) {
            "jpg", "jpeg", "png", "webp", "gif", "heic", "bmp" -> {
                val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(f.path, o)
                var n = 1
                while (maxOf(o.outWidth, o.outHeight) / (n * 2) >= 160) n *= 2
                BitmapFactory.decodeFile(f.path, BitmapFactory.Options().apply { inSampleSize = n })
            }
            "mp4", "mkv", "webm", "3gp", "mov" -> MediaMetadataRetriever().let { r ->
                try {
                    r.setDataSource(f.path)
                    r.frameAtTime?.let { Bitmap.createScaledBitmap(it, 240, maxOf(1, 240 * it.height / it.width), true) }
                } finally {
                    r.release()
                }
            }
            else -> null
        }
        bmp?.let { ByteArrayOutputStream().also { out -> it.compress(Bitmap.CompressFormat.JPEG, 75, out) }.toByteArray() }
    }.getOrNull()

    override suspend fun mkdir(path: String) {
        val f = file(path)
        if (!f.mkdirs() && !f.isDirectory) throw IOException("mkdir_failed")
    }

    override suspend fun delete(path: String) {
        if (!file(path).deleteRecursively()) throw IOException("delete_failed")
    }

    override suspend fun rename(from: String, to: String) {
        val target = file(to)
        if (target.exists() || !file(from).renameTo(target)) throw IOException("rename_failed")
    }

    override suspend fun read(path: String, block: suspend (InputStream) -> Unit) {
        file(path).inputStream().use { block(it) }
    }

    override suspend fun write(path: String, src: InputStream, progress: (Long) -> Unit) {
        val target = file(path)
        if (target.exists()) throw IOException("exists")
        // Dọn tệp tạm bỏ lại do app bị tắt giữa chừng.
        target.parentFile?.listFiles()?.filter {
            it.name.startsWith(".dl-") && it.name.endsWith(".part") && System.currentTimeMillis() - it.lastModified() > 3_600_000
        }?.forEach { it.delete() }
        val part = File.createTempFile(".dl-", ".part", target.parentFile)
        try {
            part.outputStream().use { out ->
                val buf = ByteArray(Frames.SIZE)
                var total = 0L
                while (true) {
                    val n = src.read(buf)
                    if (n < 0) break
                    out.write(buf, 0, n)
                    total += n
                    progress(total)
                }
            }
            if (!part.renameTo(target)) throw IOException("write_failed")
        } finally {
            part.delete()
        }
    }
}

/** Biến các khung nhị phân của kết nối thành InputStream; hết khung (độ dài 0) là hết tệp. */
class FrameStream(private val conn: PeerConnection) : InputStream() {
    private val buf = ByteArray(Frames.SIZE)
    private var pos = 0
    private var len = 0
    private var done = false

    override fun read(): Int {
        val one = ByteArray(1)
        return if (read(one, 0, 1) < 0) -1 else one[0].toInt() and 0xff
    }

    override fun read(b: ByteArray, off: Int, n: Int): Int {
        if (done) return -1
        if (pos == len) {
            len = conn.receiveFrame(buf)
            pos = 0
            if (len == 0) { done = true; return -1 }
        }
        val k = minOf(n, len - pos)
        System.arraycopy(buf, pos, b, off, k)
        pos += k
        return k
    }
}

fun PeerConnection.sendStream(src: InputStream, progress: (Long) -> Unit = {}) {
    val buf = ByteArray(Frames.SIZE)
    var total = 0L
    while (true) {
        val n = src.read(buf)
        if (n < 0) break
        if (n == 0) continue
        sendFrame(buf, 0, n)
        total += n
        progress(total)
    }
    sendEnd()
}

/** Lỗi do máy kia trả về (không phải lỗi đường truyền) nên không thử lại. */
private class FsRemoteError(reason: String) : IOException(reason)

/** Kết nối đang rảnh, giữ lại để thao tác sau không phải bắt tay lại. */
private object FsPool {
    private const val IDLE_MS = 15_000L
    private const val PER_DEVICE = 3
    private val idle = HashMap<String, ArrayDeque<Pair<PeerConnection, Long>>>()

    @Synchronized fun take(id: String): PeerConnection? {
        val q = idle[id] ?: return null
        while (q.isNotEmpty()) {
            val (c, at) = q.removeLast()
            if (System.nanoTime() / 1_000_000 - at < IDLE_MS) return c
            c.close()
        }
        return null
    }

    @Synchronized fun give(id: String, c: PeerConnection) {
        val q = idle.getOrPut(id) { ArrayDeque() }
        q.addLast(c to System.nanoTime() / 1_000_000)
        while (q.size > PER_DEVICE) q.removeFirst().first.close()
    }
}

/** Bộ nhớ trong của máy đã ghép nối; giao thức fs_* chạy nhiều yêu cầu trên cùng một kết nối. */
class RemoteFs(
    private val dialer: PeerDialer,
    private val device: DeviceEntity,
    /** Đọc lại địa chỉ mới nhất (IP có thể đổi trong lúc đang duyệt). */
    private val latest: suspend () -> DeviceEntity? = { null },
) : Fs {
    private fun PeerConnection.expectOk() {
        val r = receive()
        if (r.getString("t") != "fs_ok") throw FsRemoteError(r.optString("reason", "error"))
    }

    private suspend fun dial(): PeerConnection = try {
        dialer.connect(latest() ?: device)
    } catch (e: java.net.ConnectException) {
        kotlinx.coroutines.delay(400)
        dialer.connect(latest() ?: device)
    }

    /** reuse = false cho thao tác ghi: không gửi lệnh sửa qua kết nối có thể đã chết. */
    private suspend fun <T> call(msg: JSONObject, reuse: Boolean = true, block: suspend (PeerConnection) -> T): T {
        var pooled = if (reuse) FsPool.take(device.id) else null
        var retried = false
        while (true) {
            val c = pooled ?: dial()
            var started = false
            var ok = false
            try {
                c.setTimeout(if (pooled != null) 5_000 else 30_000)
                c.send(msg)
                c.expectOk()
                started = true
                c.setTimeout(120_000)
                val result = block(c)
                ok = true
                return result
            } catch (e: FsRemoteError) {
                throw e
            } catch (e: IOException) {
                // Kết nối cũ đã đứt: mở kết nối mới và gửi lại, chỉ khi chưa nhận dữ liệu.
                if (!reuse || started || retried) throw e
                retried = true
                pooled = null
            } finally {
                if (ok) FsPool.give(device.id, c) else c.close()
            }
        }
    }
    private fun parse(c: PeerConnection): List<FsEntry> {
        val a = JSONArray(FrameStream(c).readBytes().toString(Charsets.UTF_8))
        return List(a.length()) { i ->
            val o = a.getJSONObject(i)
            FsEntry(o.getString("n"), o.getBoolean("d"), o.getLong("s"), o.getLong("m"))
        }
    }

    override suspend fun list(path: String): List<FsEntry> =
        call(jsonOf("t" to "fs_list", "path" to path)) { parse(it) }

    override suspend fun search(path: String, query: String): List<FsEntry> =
        call(jsonOf("t" to "fs_search", "path" to path, "q" to query)) { parse(it) }

    override suspend fun thumb(path: String): ByteArray? =
        call(jsonOf("t" to "fs_thumb", "path" to path)) { FrameStream(it).readBytes().takeIf { b -> b.isNotEmpty() } }

    override suspend fun mkdir(path: String) = call(jsonOf("t" to "fs_mkdir", "path" to path), reuse = false) { }
    override suspend fun delete(path: String) = call(jsonOf("t" to "fs_delete", "path" to path), reuse = false) { }
    override suspend fun rename(from: String, to: String) =
        call(jsonOf("t" to "fs_rename", "path" to from, "to" to to), reuse = false) { }

    override suspend fun read(path: String, block: suspend (InputStream) -> Unit) =
        call(jsonOf("t" to "fs_get", "path" to path), reuse = false) {
            it.setTimeout(15_000)
            block(FrameStream(it))
        }

    override suspend fun write(path: String, src: InputStream, progress: (Long) -> Unit) =
        call(jsonOf("t" to "fs_put", "path" to path), reuse = false) { c ->
            c.sendStream(src, progress)
            c.expectOk()
        }
}
