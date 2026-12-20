package com.wds.storage.remote

import com.wds.storage.R
import com.wds.storage.Loc
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.media.MediaCodec
import android.media.MediaFormat
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.Process
import android.util.Log
import android.view.Surface
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.nio.ByteBuffer
import java.util.concurrent.LinkedBlockingDeque
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/**
 * Phát hình (H.264 → Surface, giải mã phần cứng, hiển thị ngay khi giải mã xong) và tiếng (AAC → AudioTrack độ trễ thấp)
 * nhận từ máy bị điều khiển. Mọi hàm `on*` gọi từ luồng mạng; [attachSurface] từ luồng giao diện.
 */
class RcPlayer {
    private val lock = Any()
    private var surface: Surface? = null
    private var video: VideoDec? = null
    private var blur: MotionBlur? = null

    /** Bậc Motion Blur đang chạy: 0 = đầy đủ, 1-2 = đã tự giảm chi tiết, 3 = đã tự bỏ hiệu ứng (máy xem không theo kịp). */
    val blurLevel = MutableStateFlow(0)

    /** Độ dài vệt Motion Blur kiểu game ([RcMotionBlur.shutter]), 0 = tắt. Chỉ xử lý ở máy xem, bằng GPU. */
    @Volatile private var blurShutter = 0f
    private var csd0: ByteArray? = null
    private var csd1: ByteArray? = null
    private var audio: AacPlayer? = null
    @Volatile private var muted = false
    private val cbThread = HandlerThread("wds-decode", Process.THREAD_PRIORITY_URGENT_DISPLAY).apply { start() }
    private val cbHandler = Handler(cbThread.looper)

    /** Kích thước hình của máy kia (đổi khi xoay màn hình hoặc đổi chất lượng); null khi chưa có hình. */
    val videoSize = MutableStateFlow<Pair<Int, Int>?>(null)

    /** Gọi khi cần máy kia gửi ngay một khung chính (gắn lại Surface, rớt khung, giải mã lỗi). */
    @Volatile var onNeedKey: (() -> Unit)? = null

    /** true khi đã có khung hình đầu tiên. Chỉ đổi một lần: đừng phát mỗi khung kẻo giao diện vẽ lại hàng chục lần/giây. */
    val rendered = MutableStateFlow(false)

    fun attachSurface(s: Surface?) {
        var need = false
        synchronized(lock) {
            if (surface === s) return
            surface = s
            restartVideo()
            need = s != null && video != null
        }
        if (need) onNeedKey?.invoke()
    }

    /** Bật/đổi/tắt Motion Blur ([shutter] = 0 là tắt). Dựng lại bộ giải mã nên cần khung chính mới từ máy kia. */
    fun setMotionBlur(shutter: Float) {
        var need = false
        synchronized(lock) {
            if (shutter == blurShutter) return
            blurShutter = shutter
            restartVideo()
            need = surface != null && video != null
        }
        if (need) onNeedKey?.invoke()
    }

    fun onVideoConfig(w: Int, h: Int, csd: ByteArray) {
        synchronized(lock) {
            val (a, b) = splitParamSets(csd)
            // Cấu hình y hệt cái đang chạy (máy kia gửi lại khi có người xem mới, đổi chất lượng cùng cỡ...): giữ nguyên
            // bộ giải mã. Dựng lại sẽ làm hình đen cho tới khi có khung chính mới, mà màn hình tĩnh thì khung đó có thể không tới.
            if (video != null && videoSize.value == Pair(w, h) && csd0.contentEquals(a) && csd1.contentEquals(b)) return
            csd0 = a
            csd1 = b
            videoSize.value = Pair(w, h)
            restartVideo()
        }
    }

    /** Một khung hình đã ghép đủ các phần. */
    fun onVideoUnit(key: Boolean, data: ByteArray) {
        var need = false
        synchronized(lock) {
            val v = video ?: return
            need = v.push(key, data)
        }
        if (need) onNeedKey?.invoke()
    }

    fun onAudioConfig(rate: Int, channels: Int, asc: ByteArray) {
        synchronized(lock) {
            audio?.release()
            audio = try {
                AacPlayer(rate, channels, asc).also { it.muted = muted }
            } catch (e: Exception) {
                Log.w(TAG, Loc.t(R.string.couldn_t_open_the_audio_player, e.javaClass.simpleName, e.message))
                null
            }
        }
    }

    fun onAudio(data: ByteArray) {
        audio?.offer(data)
    }

    fun setMuted(m: Boolean) {
        muted = m
        audio?.muted = m
    }

    /** Về trạng thái chưa có hình/tiếng (mất kết nối, kết nối lại). Giữ nguyên Surface. */
    fun reset() {
        synchronized(lock) {
            video?.release()
            video = null
            blur?.release()
            blur = null
            audio?.release()
            audio = null
            csd0 = null
            csd1 = null
            videoSize.value = null
            rendered.value = false
        }
    }

    fun release() {
        synchronized(lock) {
            video?.release()
            video = null
            blur?.release()
            blur = null
            audio?.release()
            audio = null
            surface = null
        }
        cbThread.quitSafely()
    }

    private fun restartVideo() {
        video?.release()
        video = null
        blur?.release() // phải nhả Surface trước khi nối nguồn vẽ khác vào
        blur = null
        val s = surface ?: return
        val a = csd0 ?: return
        val (w, h) = videoSize.value ?: return
        try {
            var target = s
            blurLevel.value = 0
            if (blurShutter > 0f) {
                try {
                    val b = MotionBlur(s, w, h, blurShutter) { lvl -> blurLevel.value = lvl }
                    blur = b
                    target = b.input
                } catch (e: Exception) {
                    Log.w(TAG, Loc.t(R.string.couldn_t_enable_motion_blur_drawing, e.message))
                }
            }
            val fmt = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, w, h).apply {
                setByteBuffer("csd-0", ByteBuffer.wrap(a))
                csd1?.let { setByteBuffer("csd-1", ByteBuffer.wrap(it)) }
                if (Build.VERSION.SDK_INT >= 23) setInteger(MediaFormat.KEY_PRIORITY, 0)
                if (Build.VERSION.SDK_INT >= 30) setInteger(MediaFormat.KEY_LOW_LATENCY, 1)
                setInteger("vendor.qti-ext-dec-low-latency.enable", 1) // Qualcomm (Snapdragon): giải mã không đệm khung
                setInteger("vendor.rtc-ext-dec-low-latency.enable", 1) // Exynos: giải mã không đệm khung
                if (Build.VERSION.SDK_INT >= 23) setInteger(MediaFormat.KEY_OPERATING_RATE, Short.MAX_VALUE.toInt()) // chạy hết tốc độ
            }
            val codec = MediaCodec.createDecoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
            val dec = VideoDec(codec)
            codec.setCallback(object : MediaCodec.Callback() {
                override fun onInputBufferAvailable(mc: MediaCodec, index: Int) {
                    if (dec.released) return
                    dec.inputs.addLast(index)
                    // Khung chính có thể đã tới TRƯỚC khi bộ giải mã kịp cấp bộ đệm: nạp nó ngay bây giờ.
                    if (dec.drain()) onNeedKey?.invoke()
                }
                override fun onOutputBufferAvailable(mc: MediaCodec, index: Int, info: MediaCodec.BufferInfo) {
                    try {
                        mc.releaseOutputBuffer(index, true) // hiện ngay, không chờ nhịp
                        if (!rendered.value) rendered.value = true
                    } catch (_: Exception) {
                    }
                }
                override fun onError(mc: MediaCodec, e: MediaCodec.CodecException) {
                    Log.w(TAG, Loc.t(R.string.decoding_error, e.message))
                    var need = false
                    synchronized(lock) {
                        if (video === dec) {
                            restartVideo()
                            need = video != null
                        }
                    }
                    if (need) onNeedKey?.invoke()
                }
                override fun onOutputFormatChanged(mc: MediaCodec, format: MediaFormat) = Unit
            }, cbHandler)
            codec.configure(fmt, target, null, 0)
            codec.start()
            video = dec
        } catch (e: Exception) {
            Log.w(TAG, Loc.t(R.string.couldn_t_create_the_decoder, e.javaClass.simpleName, e.message))
            video = null
            blur?.release()
            blur = null
        }
    }

    private class VideoDec(val codec: MediaCodec) {
        val inputs = LinkedBlockingDeque<Int>()
        @Volatile var released = false
        @Volatile var waitKey = true

        /** Khung đã tới nhưng bộ giải mã chưa có bộ đệm trống; giữ đúng thứ tự để không đứt chuỗi tham chiếu. */
        private val pending = java.util.ArrayDeque<ByteArray>()
        private var ptsUs = 0L

        /** Nhận một khung từ mạng. Trả true nếu cần xin khung chính mới. */
        fun push(key: Boolean, data: ByteArray): Boolean = synchronized(pending) {
            if (waitKey && !key) return false
            if (pending.size >= MAX_PENDING) {
                // Giải mã không theo kịp: bỏ hết, chờ khung chính để quay lại gần thời gian thực.
                pending.clear()
                waitKey = true
                return true
            }
            if (key) {
                pending.clear() // khung chính thay thế mọi thứ đang chờ trước nó
                waitKey = false
            }
            pending.addLast(data)
            drainLocked()
        }

        /** Gọi từ luồng callback khi có bộ đệm trống. Trả true nếu cần xin khung chính. */
        fun drain(): Boolean = synchronized(pending) { drainLocked() }

        private fun drainLocked(): Boolean {
            while (pending.isNotEmpty() && !released) {
                val idx = inputs.pollFirst() ?: return false
                val data = pending.pollFirst() ?: run { inputs.addFirst(idx); return false }
                try {
                    val buf = codec.getInputBuffer(idx)
                    if (buf == null || data.size > buf.capacity()) {
                        inputs.addFirst(idx)
                        pending.clear()
                        waitKey = true
                        return true
                    }
                    buf.clear()
                    buf.put(data)
                    ptsUs += 16_000
                    codec.queueInputBuffer(idx, 0, data.size, ptsUs, 0)
                } catch (e: Exception) {
                    Log.w(TAG, Loc.t(R.string.error_feeding_a_frame_to_the, e.javaClass.simpleName))
                    pending.clear()
                    waitKey = true
                    return true
                }
            }
            return false
        }

        fun release() {
            released = true
            synchronized(pending) { pending.clear() }
            runCatching { codec.stop() }
            runCatching { codec.release() }
        }
    }

    /** Tách SPS/PPS dạng Annex-B (00 00 00 01 ...) thành csd-0 và csd-1. */
    private fun splitParamSets(d: ByteArray): Pair<ByteArray, ByteArray?> {
        val starts = ArrayList<Int>()
        var i = 0
        while (i + 3 < d.size) {
            if (d[i].toInt() == 0 && d[i + 1].toInt() == 0 && d[i + 2].toInt() == 1) {
                starts.add(if (i > 0 && d[i - 1].toInt() == 0) i - 1 else i)
                i += 3
            } else i++
        }
        if (starts.size < 2) return Pair(d, null)
        return Pair(d.copyOfRange(starts[0], starts[1]), d.copyOfRange(starts[1], d.size))
    }

    /** AAC-LC → PCM → AudioTrack độ trễ thấp. Hàng đợi bị giới hạn: dồn quá thì bỏ gói cũ để giữ độ trễ. */
    private class AacPlayer(rate: Int, channels: Int, asc: ByteArray) {
        @Volatile var muted = false
        @Volatile private var running = true
        private val queue = LinkedBlockingQueue<ByteArray>(MAX_QUEUE)
        private val codec: MediaCodec
        private val track: AudioTrack
        private val thread: Thread
        private val frameBytes = channels * 2
        private val maxQueuedFrames = rate * MAX_PLAY_LAG_MS / 1000
        private var writtenFrames = 0L

        init {
            val fmt = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, rate, channels).apply {
                setByteBuffer("csd-0", ByteBuffer.wrap(asc))
            }
            codec = MediaCodec.createDecoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
            codec.configure(fmt, null, null, 0)
            codec.start()
            val mask = if (channels == 1) AudioFormat.CHANNEL_OUT_MONO else AudioFormat.CHANNEL_OUT_STEREO
            val min = AudioTrack.getMinBufferSize(rate, mask, AudioFormat.ENCODING_PCM_16BIT)
            track = AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .build()
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(rate)
                        .setChannelMask(mask)
                        .build()
                )
                // ~40 ms (trước đây 100 ms): đệm phát càng nhỏ thì tiếng càng sát hình; hụt đệm hiếm gặp vì gói đến đều.
                .setBufferSizeInBytes(maxOf(min, rate * channels * 2 * 40 / 1000))
                .setTransferMode(AudioTrack.MODE_STREAM)
                .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
                .build()
            track.play()
            thread = Thread({ loop() }, "wds-audio-play").apply { start() }
        }

        fun offer(d: ByteArray) {
            if (!queue.offer(d)) {
                queue.clear() // dồn quá nhiều: bỏ hết để quay lại gần thời gian thực
                queue.offer(d)
            }
        }

        private fun loop() {
            Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
            val info = MediaCodec.BufferInfo()
            var pts = 0L
            try {
                while (running) {
                    val d = queue.poll(100, TimeUnit.MILLISECONDS) ?: continue
                    while (queue.size > TRIM_AT) queue.poll() // giữ hàng đợi ≲ 170 ms
                    val i = codec.dequeueInputBuffer(10_000)
                    if (i >= 0) {
                        val buf = codec.getInputBuffer(i)
                        if (buf != null && d.size <= buf.capacity()) {
                            buf.clear()
                            buf.put(d)
                            codec.queueInputBuffer(i, 0, d.size, pts, 0)
                            pts += 21_333
                        } else {
                            codec.queueInputBuffer(i, 0, 0, pts, 0)
                        }
                    }
                    while (true) {
                        val o = codec.dequeueOutputBuffer(info, 0)
                        if (o < 0) break
                        val ob = codec.getOutputBuffer(o)
                        if (ob != null && info.size > 0 && !muted) {
                            // Số khung đã đưa vào track mà loa chưa phát: quá ngưỡng (mạng dồn một loạt gói, đồng hồ lệch)
                            // thì bỏ đoạn này để tiếng không trễ dần; ngắn nên chỉ là một cú "tách" nhỏ.
                            val queued = (writtenFrames - (track.playbackHeadPosition.toLong() and 0xFFFFFFFFL)) and 0xFFFFFFFFL
                            if (queued <= maxQueuedFrames) {
                                val pcm = ByteArray(info.size)
                                ob.position(info.offset)
                                ob.limit(info.offset + info.size)
                                ob.get(pcm)
                                val n = track.write(pcm, 0, pcm.size)
                                if (n > 0) writtenFrames += n / frameBytes
                            }
                        }
                        codec.releaseOutputBuffer(o, false)
                    }
                }
            } catch (e: InterruptedException) {
                // đang dừng
            } catch (e: Exception) {
                Log.w(TAG, Loc.t(R.string.audio_playback_thread_stopped, e.javaClass.simpleName, e.message))
            }
        }

        fun release() {
            running = false
            runCatching { thread.interrupt() }
            runCatching { thread.join(300) }
            runCatching { track.stop() }
            runCatching { track.release() }
            runCatching { codec.stop() }
            runCatching { codec.release() }
        }

        private companion object {
            const val MAX_QUEUE = 32
            const val TRIM_AT = 8 // ~170 ms (trước đây 24 gói ≈ 0,5 giây)
            const val MAX_PLAY_LAG_MS = 120
        }
    }

    private companion object {
        const val TAG = "RcPlayer"

        /**
         * Tối đa chừng này khung chờ bộ giải mã (~0,5 giây ở 60 fps): quá thì bỏ để không dồn trễ. Trước đây 15 khung (~0,25 giây):
         * Wi-Fi giao khung theo từng cụm nên cụm vừa phải đã bị coi là dồn, bỏ sạch rồi chờ khung chính => giật rõ.
         */
        const val MAX_PENDING = 30
    }
}
