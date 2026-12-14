package com.wds.storage.diagnostics

import com.wds.storage.R
import com.wds.storage.Loc
import android.os.SystemClock
import com.wds.storage.database.DeviceEntity
import com.wds.storage.network.Frames
import com.wds.storage.network.jsonOf
import com.wds.storage.rendezvous.PeerDialer
import com.wds.storage.rendezvous.Route
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import java.security.MessageDigest
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Đo hiệu năng thật trên máy này, để biết nút thắt ở đâu khi truyền tệp lớn:
 *  - mã hóa/băm cục bộ (trần tốc độ của CPU máy này: AES-256-GCM theo đoạn 64 KiB như codec thật, và SHA-256);
 *  - thông lượng mạng tới một thiết bị đã ghép nối qua đúng đường đang dùng (LAN, đục NAT hay relay).
 * Tốc độ truyền tệp thực tế ≈ min(mã hóa, băm, mạng, ghi đĩa phía nhận).
 */
class Diagnostics(private val dialer: PeerDialer) {

    data class CryptoResult(val aesGcmMiBps: Double, val sha256MiBps: Double)
    data class PeerSpeed(val route: Route?, val upMiBps: Double, val downMiBps: Double)

    suspend fun crypto(mib: Int = 64): CryptoResult = withContext(Dispatchers.Default) {
        val seg = ByteArray(64 * 1024)
        val segments = mib * 16
        val key = SecretKeySpec(ByteArray(32) { it.toByte() }, "AES")
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        val nonce = ByteArray(12)
        var t0 = SystemClock.elapsedRealtimeNanos()
        for (i in 0 until segments) {
            nonce[11] = (i and 0xFF).toByte(); nonce[10] = ((i shr 8) and 0xFF).toByte() // nonce không lặp trong lần đo
            cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(128, nonce))
            cipher.doFinal(seg)
        }
        val aesSec = (SystemClock.elapsedRealtimeNanos() - t0) / 1e9
        val md = MessageDigest.getInstance("SHA-256")
        t0 = SystemClock.elapsedRealtimeNanos()
        for (i in 0 until segments) md.update(seg)
        md.digest()
        val shaSec = (SystemClock.elapsedRealtimeNanos() - t0) / 1e9
        CryptoResult(mib / aesSec, mib / shaSec)
    }

    /** Gửi rồi nhận [mib] MiB tới thiết bị (mất vài chục giây trên relay). Không ghi gì vào kho của hai máy. */
    suspend fun peer(device: DeviceEntity, mib: Int = 32): PeerSpeed = withContext(Dispatchers.IO) {
        val bytes = mib.toLong() * 1024 * 1024
        dialer.connect(device).use { conn ->
            conn.setTimeout(60_000)
            val buf = ByteArray(Frames.SIZE)

            conn.send(jsonOf("t" to "speed_test", "dir" to "up", "bytes" to bytes))
            check(conn.receive().optString("t") == "speed_ok") { Loc.t(R.string.the_device_refused_the_speed_test) }
            var t0 = SystemClock.elapsedRealtime()
            var left = bytes
            while (left > 0) {
                val n = minOf(left, buf.size.toLong()).toInt()
                conn.sendFrame(buf, 0, n)
                left -= n
            }
            conn.sendEnd()
            val done = conn.receive() // bên kia báo khi đã nhận hết: đo cả thời gian đẩy đi, không chỉ bộ đệm
            if (done.optString("t") != "speed_done") throw IOException(Loc.t(R.string.invalid_response))
            val upSec = (SystemClock.elapsedRealtime() - t0) / 1000.0

            conn.send(jsonOf("t" to "speed_test", "dir" to "down", "bytes" to bytes))
            check(conn.receive().optString("t") == "speed_ok") { Loc.t(R.string.the_device_refused_the_speed_test) }
            t0 = SystemClock.elapsedRealtime()
            var got = 0L
            while (true) {
                val n = conn.receiveFrame(buf)
                if (n == 0) break
                got += n
            }
            val downSec = (SystemClock.elapsedRealtime() - t0) / 1000.0
            if (got != bytes) throw IOException(Loc.t(R.string.received_incomplete_data_during_the_test))
            PeerSpeed(dialer.routeOf(device.id), mib / upSec, mib / downSec)
        }
    }
}
