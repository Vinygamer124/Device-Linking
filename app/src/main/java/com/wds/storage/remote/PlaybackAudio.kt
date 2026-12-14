package com.wds.storage.remote

import com.wds.storage.R
import com.wds.storage.Loc
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.projection.MediaProjection
import android.os.Process
import android.util.Log
import java.nio.ByteBuffer

/**
 * Bắt âm thanh đang phát trên máy này (AudioPlaybackCapture, Android 10+) rồi nén AAC-LC để gửi cho bên xem.
 *
 * Âm thanh được lấy từ luồng phát của ứng dụng TRƯỚC khâu loa/âm lượng thiết bị, nên bạn có thể giảm âm lượng hoặc tắt
 * tiếng máy này mà bên xem vẫn nghe (trên đa số máy; ứng dụng đặt cờ chặn bắt âm thanh thì im lặng).
 * Chỉ đọc/nén khi có người xem ([setActive]); không có ai xem thì dừng ghi để khỏi tốn pin.
 */
class PlaybackAudio(
    projection: MediaProjection,
    private val onConfig: (ByteArray) -> Unit,
    private val onPacket: (ByteArray) -> Unit,
) {
    /** Bên xem bật/tắt nghe; tắt thì vẫn đọc nhưng không gửi (không tốn băng thông). */
    @Volatile var enabled = true

    /** Gói cấu hình AAC mới nhất ([Rc.PKT_ACONFIG]); gửi lại cho người xem mới vào. */
    @Volatile var configPacket: ByteArray? = null
        private set

    @Volatile private var active = false
    @Volatile private var running = true

    private val record: AudioRecord
    private val codec: MediaCodec
    private val thread: Thread

    init {
        val cfg = AudioPlaybackCaptureConfiguration.Builder(projection)
            .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
            .addMatchingUsage(AudioAttributes.USAGE_GAME)
            .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
            .build()
        val fmt = AudioFormat.Builder()
            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
            .setSampleRate(RATE)
            .setChannelMask(AudioFormat.CHANNEL_IN_STEREO)
            .build()
        val min = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_STEREO, AudioFormat.ENCODING_PCM_16BIT)
        record = AudioRecord.Builder()
            .setAudioFormat(fmt)
            .setBufferSizeInBytes(maxOf(min, PCM_CHUNK * 3)) // ~64 ms (trước đây ~170 ms): ít đệm hơn = tiếng ra sớm hơn
            .setAudioPlaybackCaptureConfig(cfg)
            .build()
        if (record.state != AudioRecord.STATE_INITIALIZED) {
            record.release()
            throw IllegalStateException(Loc.t(R.string.audiorecord_couldn_t_be_initialized))
        }
        val mf = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, RATE, CHANNELS).apply {
            setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
            setInteger(MediaFormat.KEY_BIT_RATE, BITRATE)
            setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, PCM_CHUNK * 2)
            if (android.os.Build.VERSION.SDK_INT >= 23) setInteger(MediaFormat.KEY_PRIORITY, 0) // thời gian thực
        }
        codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
        try {
            codec.configure(mf, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            codec.start()
        } catch (e: Exception) {
            runCatching { codec.release() }
            record.release()
            throw e
        }
        thread = Thread({ loop() }, "wds-audio-capture")
    }

    fun start() {
        thread.start()
    }

    /** true khi có ít nhất một người xem. */
    fun setActive(on: Boolean) {
        active = on
    }

    fun stop() {
        running = false
        runCatching { thread.interrupt() }
        runCatching { thread.join(500) }
        runCatching { record.stop() }
        runCatching { record.release() }
        runCatching { codec.stop() }
        runCatching { codec.release() }
    }

    private fun loop() {
        Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
        val pcm = ByteArray(PCM_CHUNK)
        val info = MediaCodec.BufferInfo()
        var ptsUs = 0L
        var recording = false
        try {
            while (running) {
                if (!active) {
                    if (recording) {
                        runCatching { record.stop() }
                        recording = false
                    }
                    Thread.sleep(50)
                    continue
                }
                if (!recording) {
                    record.startRecording()
                    recording = true
                }
                val n = record.read(pcm, 0, pcm.size)
                if (n <= 0) {
                    Thread.sleep(5)
                    continue
                }
                val i = codec.dequeueInputBuffer(10_000)
                if (i >= 0) {
                    val buf = codec.getInputBuffer(i)
                    if (buf != null) {
                        buf.clear()
                        buf.put(pcm, 0, n)
                        codec.queueInputBuffer(i, 0, n, ptsUs, 0)
                        ptsUs += n / (CHANNELS * 2) * 1_000_000L / RATE
                    }
                }
                drain(info)
            }
        } catch (e: InterruptedException) {
            // đang dừng
        } catch (e: Exception) {
            Log.w(TAG, Loc.t(R.string.audio_capture_thread_stopped, e.javaClass.simpleName, e.message))
        }
    }

    private fun drain(info: MediaCodec.BufferInfo) {
        while (true) {
            val o = codec.dequeueOutputBuffer(info, 0)
            if (o < 0) return // TRY_AGAIN_LATER hoặc đổi định dạng: không cần xử lý
            val buf: ByteBuffer? = codec.getOutputBuffer(o)
            if (buf != null && info.size > 0) {
                buf.position(info.offset)
                buf.limit(info.offset + info.size)
                if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0) {
                    val asc = ByteArray(info.size).also { buf.get(it) }
                    val pkt = ByteArray(1 + 4 + 1 + asc.size)
                    pkt[0] = Rc.PKT_ACONFIG.toByte()
                    putInt(pkt, 1, RATE)
                    pkt[5] = CHANNELS.toByte()
                    System.arraycopy(asc, 0, pkt, 6, asc.size)
                    configPacket = pkt
                    onConfig(pkt)
                } else if (enabled && active) {
                    val pkt = ByteArray(1 + info.size)
                    pkt[0] = Rc.PKT_AUDIO.toByte()
                    buf.get(pkt, 1, info.size)
                    onPacket(pkt)
                }
            }
            codec.releaseOutputBuffer(o, false)
        }
    }

    private fun putInt(a: ByteArray, off: Int, v: Int) {
        a[off] = (v ushr 24).toByte()
        a[off + 1] = (v ushr 16).toByte()
        a[off + 2] = (v ushr 8).toByte()
        a[off + 3] = v.toByte()
    }

    private companion object {
        const val TAG = "PlaybackAudio"
        const val RATE = 48_000
        const val CHANNELS = 2
        const val BITRATE = 96_000
        const val PCM_CHUNK = 4096 // 1024 mẫu stereo 16-bit = đúng một khung AAC (~21 ms)
    }
}
