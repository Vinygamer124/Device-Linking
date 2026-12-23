package com.wds.storage.ui.files

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import com.wds.storage.database.FileEntity
import org.json.JSONArray
import org.json.JSONObject

/**
 * Danh sách dùng chung giữa các máy đã ghép đôi: tên, thư mục, thẻ, thùng rác.
 * Không chứa khoá giải mã. Xung đột: lần sửa mới nhất thắng (bằng giờ thì giá trị lớn hơn thắng).
 * Khoá: c: thông tin tệp, m: tên mới, f: thư mục, t: thẻ, x: thùng rác, g: đã xoá hẳn, d: thư mục.
 * n: là chỗ chờ cục bộ cho tệp đang tải lên, không đồng bộ.
 */
object MetaStore {
    private lateinit var p: SharedPreferences
    var version by mutableIntStateOf(0)
        private set
    private val SYNCED = listOf("c:", "m:", "f:", "t:", "x:", "g:", "d:")

    @Synchronized fun init(ctx: Context) {
        if (::p.isInitialized) return
        p = ctx.applicationContext.getSharedPreferences("files_meta", 0)
        // Chuyển thư mục kiểu cũ (một tập hợp cho mỗi máy) sang mỗi thư mục một khoá.
        p.all.forEach { (k, v) ->
            if (k.startsWith("d:") && v is Set<*>) {
                p.edit().remove(k).apply()
                v.forEach { put("$k|$it", "1") }
            }
        }
        // Nhãn đã đặt từ bản trước chưa có mốc giờ.
        p.all.keys.filter { k -> SYNCED.any { k.startsWith(it) } && !p.contains("@$k") }
            .forEach { p.edit().putLong("@$it", 1L).apply() }
    }

    fun get(k: String) = p.getString(k, "").orEmpty()

    @Synchronized fun put(k: String, v: String) {
        val ts = maxOf(System.currentTimeMillis(), p.getLong("@$k", 0) + 1)
        p.edit().putString(k, v).putLong("@$k", ts).apply()
        version++
    }

    fun folders(dev: String): Set<String> = p.all.keys
        .filter { it.startsWith("d:$dev|") && get(it) == "1" }.map { it.substringAfter('|') }.toSet()

    fun addFolder(dev: String, path: String) { if (get("d:$dev|$path") != "1") put("d:$dev|$path", "1") }

    fun renameFolder(dev: String, old: String, new: String) {
        fun moved(v: String) = v == old || v.startsWith("$old/")
        folders(dev).filter { moved(it) }.forEach {
            put("d:$dev|$it", ""); put("d:$dev|" + new + it.removePrefix(old), "1")
        }
        entries().filter { it.storageDeviceId == dev }.forEach {
            val f = folderOf(it)
            if (moved(f)) put("f:${it.fileId}", new + f.removePrefix(old))
        }
    }

    fun folderOf(f: FileEntity): String =
        p.getString("f:${f.fileId}", null) ?: get("n:${f.storageDeviceId}/${f.originalName}")

    /** Ghi thông tin tệp của máy này vào danh sách chung (chỉ lần đầu). */
    fun publish(f: FileEntity, deviceName: String) {
        if (p.contains("c:${f.fileId}")) return
        val folder = folderOf(f)
        if (folder.isNotEmpty() && !p.contains("f:${f.fileId}")) put("f:${f.fileId}", folder)
        put("c:${f.fileId}", JSONObject().put("name", f.originalName).put("size", f.size).put("mime", f.mimeType)
            .put("at", f.createdAt).put("dev", f.storageDeviceId).put("devName", deviceName).toString())
    }

    private fun parse(id: String) = runCatching { JSONObject(get("c:$id")) }.getOrNull()

    fun entries(): List<FileEntity> = p.all.keys.filter { it.startsWith("c:") }.mapNotNull { k ->
        val id = k.removePrefix("c:")
        val j = parse(id) ?: return@mapNotNull null
        FileEntity(
            fileId = id, originalName = get("m:$id").ifEmpty { j.optString("name") }, size = j.optLong("size"),
            mimeType = j.optString("mime"), sha256 = null, createdAt = j.optLong("at"),
            storageDeviceId = j.optString("dev"), status = "REMOTE", encryptionInfo = "", blobId = "",
            blobSize = 0, blobSha256 = null,
        )
    }

    fun deviceName(id: String) = parse(id)?.optString("devName").orEmpty()

    /** Chia danh sách thành các trang nhỏ hơn giới hạn 64 KiB của một tin nhắn. */
    @Synchronized fun pages(): List<JSONArray> {
        val out = mutableListOf(JSONArray())
        var bytes = 0
        p.all.keys.filter { k -> SYNCED.any { k.startsWith(it) } }.sorted().forEach { k ->
            val row = JSONArray().put(k).put(get(k)).put(p.getLong("@$k", 1))
            val n = row.toString().toByteArray().size
            if (n > 40_000) return@forEach
            if (bytes + n > 40_000) { out += JSONArray(); bytes = 0 }
            out.last().put(row)
            bytes += n
        }
        return out
    }

    @Synchronized fun merge(items: JSONArray?) {
        if (items == null) return
        var changed = false
        val e = p.edit()
        for (i in 0 until items.length()) {
            val row = items.optJSONArray(i) ?: continue
            val k = row.optString(0)
            if (SYNCED.none { k.startsWith(it) }) continue
            val v = row.optString(1)
            val ts = row.optLong(2)
            val old = p.getLong("@$k", 0)
            if (ts > old || (ts == old && v > get(k))) {
                e.putString(k, v).putLong("@$k", ts)
                changed = true
            }
        }
        e.apply()
        if (changed) android.os.Handler(android.os.Looper.getMainLooper()).post { version++ }
    }
}
