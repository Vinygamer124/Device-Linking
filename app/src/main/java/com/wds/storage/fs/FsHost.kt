package com.wds.storage.fs

import android.content.Context
import com.wds.storage.device.SettingsStore
import com.wds.storage.network.PeerConnection
import com.wds.storage.network.jsonOf
import com.wds.storage.storage.BlobException
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException

/** Phía máy được xem: chỉ phục vụ thiết bị mà chủ máy đã bật quyền. */
class FsHost(ctx: Context, private val settings: SettingsStore) {
    private val fs = LocalFs(ctx)

    suspend fun serve(conn: PeerConnection, owner: String, msg: JSONObject) {
        fun ok() = conn.send(jsonOf("t" to "fs_ok"))
        var streaming = false
        try {
            if (owner !in settings.fsAllowed.value) throw IOException("not_allowed")
            val path = msg.getString("path")
            when (msg.getString("t")) {
                "fs_list", "fs_search" -> {
                    val found = if (msg.getString("t") == "fs_list") fs.list(path) else fs.search(path, msg.getString("q"))
                    val a = JSONArray()
                    found.forEach { a.put(jsonOf("n" to it.name, "d" to it.dir, "s" to it.size, "m" to it.time)) }
                    ok()
                    streaming = true
                    conn.sendStream(a.toString().byteInputStream())
                }
                "fs_thumb" -> {
                    val bytes = fs.thumb(path) ?: ByteArray(0)
                    ok()
                    streaming = true
                    conn.sendStream(bytes.inputStream())
                }
                "fs_get" -> fs.read(path) { ok(); streaming = true; conn.sendStream(it) }
                "fs_put" -> {
                    ok()
                    streaming = true
                    fs.write(path, FrameStream(conn)) { }
                    ok()
                }
                "fs_mkdir" -> { fs.mkdir(path); ok() }
                "fs_delete" -> { fs.delete(path); ok() }
                "fs_rename" -> { fs.rename(path, msg.getString("to")); ok() }
                else -> throw IOException("unknown_request")
            }
        } catch (e: IOException) {
            // Lỗi giữa luồng làm lệch khung: ném BlobException để đóng kết nối.
            if (streaming) throw BlobException("fs_failed")
            conn.send(jsonOf("t" to "error", "reason" to (e.message ?: "error")))
        }
    }
}
