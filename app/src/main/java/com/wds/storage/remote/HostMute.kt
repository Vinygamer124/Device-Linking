package com.wds.storage.remote

import android.content.Context
import android.media.AudioManager
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * Tắt loa của máy BỊ điều khiển trong lúc có người xem, để chỉ bên xem nghe tiếng.
 *
 * Âm thanh gửi đi lấy từ AudioPlaybackCapture, tức là lấy từ luồng phát của ứng dụng chứ không phải từ loa, và âm lượng
 * thiết bị (STREAM_MUSIC) không ảnh hưởng tới bản bắt (trên đa số máy; xem [PlaybackAudio]). Vì vậy đưa STREAM_MUSIC về 0
 * là loa im mà bên xem vẫn nghe bình thường.
 *
 * An toàn: âm lượng gốc được ghi xuống SharedPreferences TRƯỚC khi hạ về 0. Hết phiên, mất kết nối, hoặc app khởi động lại sau
 * khi bị giết giữa chừng ([restoreIfPending]) đều trả lại đúng âm lượng đó, nên máy không bị kẹt im lặng.
 * Nếu trong lúc đang tắt loa mà chủ máy tự bấm nút âm lượng thì tôn trọng lựa chọn đó: không ghi đè khi trả lại.
 */
class HostMute(app: Context) {
    private val ctx = app.applicationContext
    private val audio = ctx.getSystemService(AudioManager::class.java)
    private val prefs = ctx.getSharedPreferences("wds_host_mute", Context.MODE_PRIVATE)
    private val lock = Any()

    /** true khi loa máy này đang bị tắt từ xa (cho UI). */
    val muted = MutableStateFlow(false)

    /** Bật (on = true) hoặc trả lại (on = false). Trả true nếu trạng thái đã đúng như yêu cầu. */
    fun set(on: Boolean): Boolean = synchronized(lock) {
        val am = audio ?: return false
        try {
            if (on) {
                if (!muted.value) {
                    val cur = am.getStreamVolume(AudioManager.STREAM_MUSIC)
                    // Đang là 0 sẵn thì không có gì để trả lại; vẫn coi là đã tắt.
                    prefs.edit().putInt(KEY_SAVED, cur).putBoolean(KEY_PENDING, cur > 0).apply()
                    am.setStreamVolume(AudioManager.STREAM_MUSIC, 0, 0)
                    muted.value = true
                }
            } else {
                restoreLocked(am)
            }
            true
        } catch (_: SecurityException) {
            // Một số máy chặn đổi âm lượng khi đang ở chế độ Không làm phiền.
            false
        } catch (_: RuntimeException) {
            false
        }
    }

    /** App vừa khởi động: nếu lần trước bị giết khi đang tắt loa thì trả âm lượng ngay. */
    fun restoreIfPending() = synchronized(lock) {
        val am = audio ?: return@synchronized
        if (prefs.getBoolean(KEY_PENDING, false)) runCatching { restoreLocked(am) }
    }

    private fun restoreLocked(am: AudioManager) {
        if (prefs.getBoolean(KEY_PENDING, false)) {
            val saved = prefs.getInt(KEY_SAVED, -1)
            // Chủ máy đã tự chỉnh lên trong lúc tắt thì giữ nguyên mức họ chọn.
            if (saved > 0 && am.getStreamVolume(AudioManager.STREAM_MUSIC) == 0) {
                am.setStreamVolume(AudioManager.STREAM_MUSIC, saved.coerceAtMost(am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)), 0)
            }
            prefs.edit().putBoolean(KEY_PENDING, false).apply()
        }
        muted.value = false
    }

    private companion object {
        const val KEY_SAVED = "saved_music_volume"
        const val KEY_PENDING = "pending_restore"
    }
}
