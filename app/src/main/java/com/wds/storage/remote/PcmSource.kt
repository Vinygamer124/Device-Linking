package com.wds.storage.remote

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.projection.MediaProjection
import android.os.ParcelFileDescriptor
import android.util.Log
import com.wds.storage.Loc
import com.wds.storage.R
import com.wds.storage.priv.ShizukuGate
import java.io.InputStream

/** Định dạng PCM chung của mọi nguồn tiếng: 16-bit stereo 48 kHz, mỗi lần đọc đúng một khung AAC (1024 mẫu). */
object PcmFormat {
    const val RATE = 48_000
    const val CHANNELS = 2
    const val PCM_CHUNK = 4096
}

/** Nguồn PCM cho [PlaybackAudio]: [open] khi có người xem, [close] khi hết người xem, [release] khi dừng hẳn. */
interface PcmSource {
    /** Bắt đầu thu. false = chưa thu được (người gọi sẽ thử lại sau). */
    fun open(): Boolean

    /** Chặn cho tới khi đọc đủ [buf] hoặc hết dữ liệu; trả số byte, <= 0 nếu lỗi/đóng. */
    fun read(buf: ByteArray): Int

    fun close()
    fun release()
}

/** Nguồn cũ: AudioPlaybackCapture qua MediaProjection (đã có hộp thoại đồng ý + quyền RECORD_AUDIO). */
class ProjectionPcm(projection: MediaProjection) : PcmSource {
    private val record: AudioRecord

    init {
        val cfg = AudioPlaybackCaptureConfiguration.Builder(projection)
            .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
            .addMatchingUsage(AudioAttributes.USAGE_GAME)
            .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
            .build()
        val fmt = AudioFormat.Builder()
            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
            .setSampleRate(PcmFormat.RATE)
            .setChannelMask(AudioFormat.CHANNEL_IN_STEREO)
            .build()
        val min = AudioRecord.getMinBufferSize(PcmFormat.RATE, AudioFormat.CHANNEL_IN_STEREO, AudioFormat.ENCODING_PCM_16BIT)
        record = AudioRecord.Builder()
            .setAudioFormat(fmt)
            .setBufferSizeInBytes(maxOf(min, PcmFormat.PCM_CHUNK * 3))
            .setAudioPlaybackCaptureConfig(cfg)
            .build()
        if (record.state != AudioRecord.STATE_INITIALIZED) {
            record.release()
            throw IllegalStateException(Loc.t(R.string.audiorecord_couldn_t_be_initialized))
        }
    }

    override fun open(): Boolean {
        record.startRecording()
        return true
    }

    override fun read(buf: ByteArray): Int = record.read(buf, 0, buf.size)
    override fun close() { runCatching { record.stop() } }
    override fun release() {
        runCatching { record.stop() }
        runCatching { record.release() }
    }
}

/**
 * Nguồn Shizuku: PrivService (uid shell) thu REMOTE_SUBMIX rồi ghi PCM vào một đường ống; app đọc đầu kia.
 * Không cần hộp thoại, không cần quyền RECORD_AUDIO của app.
 */
class ShizukuPcm(private val gate: ShizukuGate) : PcmSource {
    private var input: InputStream? = null

    override fun open(): Boolean {
        val s = gate.mirrorService() ?: return false
        val pipe = ParcelFileDescriptor.createPipe()
        val code = try {
            s.startAudio(pipe[1])
        } catch (e: Exception) {
            Log.w(TAG, "startAudio: ${e.message}")
            -1
        }
        runCatching { pipe[1].close() } // đầu ghi đã sang tiến trình shell; đóng bản của mình để gặp EOF khi shell dừng
        if (code != 0) {
            Log.w(TAG, "audio code=$code")
            runCatching { pipe[0].close() }
            return false
        }
        input = ParcelFileDescriptor.AutoCloseInputStream(pipe[0])
        return true
    }

    override fun read(buf: ByteArray): Int {
        val i = input ?: return -1
        var off = 0
        while (off < buf.size) {
            val n = try { i.read(buf, off, buf.size - off) } catch (_: Exception) { -1 }
            if (n < 0) return if (off > 0) off else -1
            off += n
        }
        return off
    }

    override fun close() {
        runCatching { input?.close() }
        input = null
        runCatching { gate.mirrorServiceForStop()?.stopAudio() }
    }

    override fun release() = close()

    private companion object {
        const val TAG = "ShizukuPcm"
    }
}
