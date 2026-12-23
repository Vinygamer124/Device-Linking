package com.wds.storage.device

import com.wds.storage.R
import com.wds.storage.Loc
import android.os.SystemClock
import com.wds.storage.chat.ChatManager
import com.wds.storage.network.Frames
import com.wds.storage.network.PeerConnection
import com.wds.storage.network.jsonOf
import com.wds.storage.location.LocationHost
import com.wds.storage.remote.RemoteControlHost
import com.wds.storage.security.Crypto
import com.wds.storage.storage.BlobException
import com.wds.storage.storage.BlobStore
import com.wds.storage.transfer.PushService
import org.json.JSONObject
import java.io.EOFException

/**
 * Điểm vào cho mọi kết nối đến. TLS đã chứng minh đối tác giữ khóa của chứng chỉ;
 * ở đây quyết định chứng chỉ đó có được phục vụ hay không:
 * - Yêu cầu ghép nối: chỉ khi máy này đang ở chế độ ghép nối (một yêu cầu rồi đóng).
 * - Mọi yêu cầu khác: chỉ khi dấu vân tay nằm trong danh sách thiết bị đã ghép nối, kiểm tra lại ở mỗi yêu cầu.
 *   Kết nối có thể mang nhiều yêu cầu liên tiếp. Quyền trên từng blob do BlobStore kiểm tra.
 */
class PeerRequestHandler(
    private val repo: DeviceRepository,
    private val pairing: PairingManager,
    private val blobs: BlobStore,
    private val push: PushService,
    private val remote: RemoteControlHost,
    private val location: LocationHost,
    private val chat: ChatManager,
) {
    suspend fun handle(conn: PeerConnection) {
        var msg = conn.receive()
        when (msg.getString("t")) {
            "pair_qr" -> return try { pairing.handleQr(conn, msg) } catch (e: Exception) { runCatching { conn.send(jsonOf("t" to "pair_fail", "reason" to "${e.javaClass.simpleName}: ${e.message}")) }; throw e }
            "pair_pin_begin" -> return try { pairing.handlePin(conn, msg) } catch (e: Exception) { runCatching { conn.send(jsonOf("t" to "pair_fail", "reason" to "${e.javaClass.simpleName}: ${e.message}")) }; throw e }
        }
        conn.setTimeout(IDLE_TIMEOUT_MS)
        while (true) {
            if (!repo.isPaired(conn.peerFingerprint)) {
                conn.send(jsonOf("t" to "error", "reason" to "not_paired"))
                return
            }
            try {
                handleAuthed(conn, msg)
                // Phiên điều khiển từ xa chiếm cả kết nối; hết phiên thì đóng, không đọc yêu cầu tiếp.
                if (msg.getString("t") == "rc_open" || msg.getString("t") == "loc_open") return
            } catch (e: BlobException) {
                runCatching { conn.send(jsonOf("t" to "error", "reason" to e.code)) }
                return // sau lỗi giữa luồng, trạng thái khung không còn đồng bộ: đóng kết nối
            }
            msg = try {
                conn.receive()
            } catch (e: EOFException) {
                return
            }
        }
    }

    private suspend fun handleAuthed(conn: PeerConnection, msg: JSONObject) {
        val owner = conn.peerFingerprint
        when (msg.getString("t")) {
            "status" -> {
                val (total, free) = repo.localStatus()
                val (battery, charging) = repo.localBattery()
                conn.send(
                    jsonOf(
                        "t" to "status", "total" to total, "free" to free, "battery" to battery, "charging" to charging,
                        // Trạng thái màn hình + quyền bật/tắt của CHÍNH thiết bị đang hỏi (xem RemoteControlHost.screenMode).
                        "scr" to remote.screenMode(), "scrOn" to remote.isAllowed(owner), "scrOff" to remote.canTurnScreenOff(owner),
                    )
                )
                repo.onInbound(owner, conn.remoteAddress, msg.optInt("port", 0))
            }
            "blob_stat" -> {
                val s = blobs.stat(owner, msg.getString("blobId"))
                conn.send(
                    jsonOf(
                        "t" to "blob_stat", "exists" to s.exists, "complete" to s.complete,
                        "length" to s.length, "size" to s.size,
                    )
                )
            }
            "blob_put" -> handlePut(conn, owner, msg)
            "blob_get" -> handleGet(conn, owner, msg)
            "blob_grant" -> {
                val claim = msg.optString("claim", "").ifEmpty { null }
                blobs.grant(
                    owner, msg.getString("blobId"), msg.getLong("size"), msg.optString("sha256", ""),
                    claim, msg.getString("delegate"),
                )
                repo.refreshLocal()
                conn.send(jsonOf("t" to "ok"))
            }
            "blob_push" -> handlePush(conn, owner, msg)
            "blob_verify" -> {
                conn.send(jsonOf("t" to "verify", "ok" to blobs.verify(owner, msg.getString("blobId"))))
            }
            "speed_test" -> handleSpeedTest(conn, msg)
            "screen_set" -> conn.send(remote.setScreenFromPeer(owner, msg.optBoolean("off")))
            "rc_open" -> remote.serve(conn, owner, repo.nameOf(owner) ?: Loc.t(R.string.another_device), msg.optString("mode", "video"), msg.optBoolean("bt", false))
            "loc_open" -> location.serve(conn, owner, repo.nameOf(owner) ?: Loc.t(R.string.another_device))
            "meta_sync" -> {
                val store = com.wds.storage.ui.files.MetaStore
                store.merge(msg.optJSONArray("items"))
                val pages = store.pages()
                val i = msg.optInt("page").coerceAtLeast(0)
                conn.send(jsonOf("t" to "meta_ok", "items" to (pages.getOrNull(i) ?: org.json.JSONArray()), "more" to (i + 1 < pages.size)))
            }
            "msg" -> conn.send(jsonOf("t" to if (chat.onIncoming(owner, msg)) "msg_ok" else "error", "reason" to "bad_message"))
            "blob_claim" -> {
                blobs.claim(owner, msg.getString("blobId"), Crypto.unb64(msg.getString("secret")))
                conn.send(jsonOf("t" to "ok"))
            }
            "blob_delete" -> {
                blobs.delete(owner, msg.getString("blobId"))
                repo.refreshLocal()
                conn.send(jsonOf("t" to "ok"))
            }
            else -> conn.send(jsonOf("t" to "error", "reason" to "unknown_request"))
        }
    }

    /**
     * Đo thông lượng giữa hai thiết bị đã ghép nối, không ghi gì vào kho. dir = "down": máy này gửi N byte cho bên gọi;
     * dir = "up": bên gọi gửi N byte, máy này báo lại số byte và thời gian. Giới hạn 256 MiB mỗi lần.
     */
    private fun handleSpeedTest(conn: PeerConnection, msg: JSONObject) {
        val total = msg.getLong("bytes").coerceIn(1L, MAX_SPEED_BYTES)
        val buf = ByteArray(Frames.SIZE)
        when (msg.getString("dir")) {
            "down" -> {
                conn.send(jsonOf("t" to "speed_ok", "bytes" to total))
                var left = total
                while (left > 0) {
                    val n = minOf(left, buf.size.toLong()).toInt()
                    conn.sendFrame(buf, 0, n)
                    left -= n
                }
                conn.sendEnd()
            }
            "up" -> {
                conn.send(jsonOf("t" to "speed_ok", "bytes" to total))
                val t0 = SystemClock.elapsedRealtime()
                var got = 0L
                while (true) {
                    val n = conn.receiveFrame(buf)
                    if (n == 0) break
                    got += n
                    if (got > MAX_SPEED_BYTES) throw BlobException("overflow")
                }
                conn.send(jsonOf("t" to "speed_done", "bytes" to got, "ms" to (SystemClock.elapsedRealtime() - t0)))
            }
            else -> throw BlobException("protocol")
        }
    }

    private suspend fun handlePut(conn: PeerConnection, owner: String, msg: JSONObject) {
        val claim = msg.optString("claim", "").ifEmpty { null }
        val writer = blobs.openWriter(owner, msg.getString("blobId"), msg.getLong("size"), msg.getLong("offset"), claim)
        writer.use {
            conn.send(jsonOf("t" to "blob_put_ok"))
            val buf = ByteArray(Frames.SIZE)
            while (true) {
                val n = conn.receiveFrame(buf)
                if (n == 0) break
                it.write(buf, 0, n)
            }
            val end = conn.receive()
            if (end.optString("t") != "blob_end") throw BlobException("protocol")
            it.finish(end.getString("sha256"))
            repo.refreshLocal()
            conn.send(jsonOf("t" to "blob_done"))
        }
    }

    private suspend fun handleGet(conn: PeerConnection, owner: String, msg: JSONObject) {
        val reader = blobs.openReader(owner, msg.getString("blobId"), msg.getLong("offset"))
        reader.use {
            conn.send(jsonOf("t" to "blob_get_ok", "size" to it.size, "sha256" to it.sha256))
            val buf = ByteArray(Frames.SIZE)
            while (true) {
                val n = it.read(buf)
                if (n < 0) break
                if (n > 0) conn.sendFrame(buf, 0, n)
            }
            conn.sendEnd()
        }
    }

    /**
     * Máy này là nguồn: đẩy blob của owner sang máy lưu trữ đích và báo tiến trình lại cho owner.
     * Nếu owner ngắt kết nối (tạm dừng/hủy), việc gửi tiến trình thất bại và việc đẩy dừng lại.
     */
    private suspend fun handlePush(conn: PeerConnection, owner: String, msg: JSONObject) {
        var last = 0L
        push.push(owner, msg.getString("blobId"), msg.getString("target")) { bytes ->
            val now = SystemClock.elapsedRealtime()
            if (now - last >= PROGRESS_INTERVAL_MS) {
                last = now
                conn.send(jsonOf("t" to "push_progress", "bytes" to bytes))
            }
        }
        conn.send(jsonOf("t" to "push_done"))
    }

    private companion object {
        const val IDLE_TIMEOUT_MS = 60_000
        const val PROGRESS_INTERVAL_MS = 500L
        const val MAX_SPEED_BYTES = 256L * 1024 * 1024
    }
}
