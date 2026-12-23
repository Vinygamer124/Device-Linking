package com.wds.storage.ui.files

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import com.wds.storage.database.FileEntity

/**
 * Tên mới, thư mục, thẻ, thùng rác của các tệp do máy này gửi. Chỉ lưu trên máy này, không đồng bộ với máy khác.
 * Khoá: m: tên mới, f: thư mục, t: thẻ, x: thùng rác, d: thư mục; n: là chỗ chờ cho tệp đang tải lên.
 */
object MetaStore {
    private lateinit var p: SharedPreferences
    var version by mutableIntStateOf(0)
        private set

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
    }

    fun get(k: String) = p.getString(k, "").orEmpty()

    @Synchronized fun put(k: String, v: String) {
        p.edit().putString(k, v).apply()
        version++
    }

    fun folders(dev: String): Set<String> = p.all.keys
        .filter { it.startsWith("d:$dev|") && get(it) == "1" }.map { it.substringAfter('|') }.toSet()

    fun addFolder(dev: String, path: String) { if (get("d:$dev|$path") != "1") put("d:$dev|$path", "1") }

    fun renameFolder(dev: String, old: String, new: String, files: List<FileEntity>) {
        fun moved(v: String) = v == old || v.startsWith("$old/")
        folders(dev).filter { moved(it) }.forEach {
            put("d:$dev|$it", ""); put("d:$dev|" + new + it.removePrefix(old), "1")
        }
        files.filter { it.storageDeviceId == dev }.forEach {
            val f = folderOf(it)
            if (moved(f)) put("f:${it.fileId}", new + f.removePrefix(old))
        }
    }

    fun folderOf(f: FileEntity): String =
        p.getString("f:${f.fileId}", null) ?: get("n:${f.storageDeviceId}/${f.originalName}")
}
