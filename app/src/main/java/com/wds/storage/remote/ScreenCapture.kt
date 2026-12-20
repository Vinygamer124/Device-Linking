package com.wds.storage.remote

import com.wds.storage.R
import com.wds.storage.Loc
import android.content.Context
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.projection.MediaProjection
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.Process
import android.os.SystemClock
import android.util.Log
import android.view.Surface
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.max
import kotlin.math.min

/** Một đơn vị gửi đi: một hoặc nhiều gói, phải gửi liền nhau (các phần của một khung hình). */
class RcUnit(val parts: Array<ByteArray>, val bytes: Int, val isVideo: Boolean) {
    /** Tổng byte thực sự đi trên dây (cả tiêu đề gói). */
    val wire: Int = parts.sumOf { it.size }
    val at: Long = SystemClock.uptimeMillis()
}

/**
 * Ghi màn hình bằng MediaProjection và mã hoá H.264 BẰNG PHẦN CỨNG (MediaCodec, nhập qua Surface: không sao chép điểm ảnh,
 * không tốn CPU của ứng dụng). Cách cũ nén JPEG từng khung trên CPU nên khi ứng dụng ra nền (bị hệ thống hạ ưu tiên CPU)
 * là giật cả máy ghi lẫn máy xem cho tới khi mở lại ứng dụng; bộ mã hoá phần cứng chạy ngoài tiến trình nên không bị ảnh hưởng.
 *
 * Xử lý thông minh:
 *  - Hàng đợi gửi theo dõi số byte chưa gửi hết. Mạng chậm → bỏ khung phụ, chờ khung chính kế tiếp (xin ngay bằng
 *    request-sync-frame) và hạ băng thông; mạng êm → tăng dần lại tới mức trần của chất lượng đã chọn. Độ trễ không tích luỹ.
 *  - Chỉ mã hoá/gửi khi có người xem; người xem mới vào luôn nhận cấu hình + khung chính trước.
 *  - Đổi chất lượng/xoay màn hình: dựng lại bộ mã hoá và gắn vào cùng VirtualDisplay (MediaProjection chỉ cho tạo một lần).
 *  - Luồng mã hoá chạy ưu tiên cao; âm thanh (nếu có) chạy luồng riêng.
 */
class ScreenCapture(
    private val ctx: Context,
    private val source: CaptureSource,
    private val audioAllowed: Boolean,
    private val onStopped: () -> Unit,
) {
    /** Hàng đợi gói gửi cho bên xem. Đóng khi ghi màn hình dừng. */
    val out = Channel<RcUnit>(Channel.UNLIMITED)

    /**
     * Hàng đợi riêng cho gói TIẾNG (có luồng ghi riêng, xem RemoteControlHost.audioLoop). Giữ tối đa [AUDIO_QUEUE] gói
     * (~0,5 giây) và bỏ gói cũ nhất khi đầy: tiếng trễ thì vô nghĩa, thà mất một đoạn ngắn còn hơn nghe lệch dần so với hình.
     * Gói cấu hình AAC vẫn đi qua [out] để không bao giờ bị bỏ.
     */
    val audioOut = Channel<RcUnit>(AUDIO_QUEUE, BufferOverflow.DROP_OLDEST)

    private var quality = RcQuality.AUTO
    private val _size = MutableStateFlow(captureSize(quality))
    val size: StateFlow<Pair<Int, Int>> = _size

    @Volatile private var stopped = false
    val alive: Boolean get() = !stopped

    /** true khi bộ mã hoá + màn hình ảo đã dựng xong lần đầu (quay tự động chờ cờ này trước khi báo cho bên xem). */
    @Volatile var ready = false
        private set

    private val thread = HandlerThread("wds-capture", Process.THREAD_PRIORITY_URGENT_DISPLAY).apply { start() }
    private val handler = Handler(thread.looper)
    private val viewers = AtomicInteger(0)
    private val pendingBytes = AtomicInteger(0)
    private val sentBytes = AtomicLong(0)
    private val sendLog = ConcurrentLinkedQueue<LongArray>() // [tổng byte đã gửi tới đơn vị này, thời điểm gửi] chờ bên xem báo nhận
    @Volatile private var queueDelayMs = 0L
    /** Độ trễ khứ hồi thấp nhất đo được: đường relay/xa vốn đã trễ, không được tính là nghẽn. */
    @Volatile private var baseRttMs = -1L
    private val dpi = ctx.resources.displayMetrics.densityDpi

    // Các biến dưới đây chỉ được đụng tới trên luồng `handler` (trừ khi ghi chú khác).
    private var encoder: MediaCodec? = null
    private var inputSurface: Surface? = null
    private var encFps = 0
    private var bitrate = quality.startBps
    private var configPkt: ByteArray? = null
    private var waitKey = true
    private var congestion = 0
    private var lastDownAt = 0L
    private var lastUpAt = 0L
    private var lastSyncAt = 0L
    private var lastOutAt = 0L
    private var lastNudgeAt = 0L
    private var ceilBps = 0
    private var ceilUntil = 0L
    private var audio: PlaybackAudio? = null
    private val tick = object : Runnable {
        override fun run() {
            if (stopped) return
            try {
                adapt()
            } catch (e: Exception) {
                Log.w(TAG, "adapt: ${e.message}")
            }
            handler.postDelayed(this, ADAPT_MS)
        }
    }

    fun start() {
        handler.post {
            try {
                // Nguồn báo mất: người dùng bấm dừng chia sẻ, hệ thống thu hồi quyền, Shizuku chết hoặc chủ máy tắt đồng thuận.
                source.start(handler) { handler.post { release(); onStopped() } }
                if (!applyEncoder(captureSize(quality))) throw IllegalStateException(Loc.t(R.string.couldn_t_create_the_h_264))
                startAudio()
                ready = true
                handler.postDelayed(tick, ADAPT_MS)
            } catch (e: Exception) {
                Log.w(TAG, Loc.t(R.string.couldn_t_start_screen_recording, e.message))
                release()
                onStopped()
            }
        }
    }

    fun stop() {
        handler.post { release() }
    }

    fun addViewer() {
        viewers.incrementAndGet()
        handler.post {
            // Bỏ mọi gói tồn của người xem trước rồi gửi cấu hình + khung chính cho người mới.
            while (out.tryReceive().isSuccess) { /* drain */ }
            while (audioOut.tryReceive().isSuccess) { /* drain */ }
            pendingBytes.set(0)
            sentBytes.set(0)
            sendLog.clear()
            queueDelayMs = 0
            baseRttMs = -1
            waitKey = true
            configPkt?.let { enqueue(RcUnit(arrayOf(it), it.size, false)) }
            audio?.configPacket?.let { enqueue(RcUnit(arrayOf(it), it.size, false)) }
            audio?.setActive(true)
            requestSync()
        }
    }

    fun removeViewer() {
        if (viewers.decrementAndGet() <= 0) {
            viewers.set(0)
            handler.post { audio?.setActive(false) }
        }
    }

    /** Người xem chọn mức chất lượng. Đổi băng thông ngay; đổi cỡ hình/nhịp khung thì dựng lại bộ mã hoá. */
    fun setQuality(q: RcQuality) {
        handler.post {
            if (stopped || q == quality) return@post
            quality = q
            bitrate = q.startBps
            congestion = 0
            ceilUntil = 0
            if (paused) return@post // đang tạm dừng: mức mới được áp khi [resume] dựng lại bộ mã hoá
            val sz = captureSize(q)
            if (sz != _size.value || q.fps != encFps) applyEncoder(sz) else {
                setBitrate(bitrate)
                requestSync()
            }
        }
    }

    /** true khi đã tạm dừng (nhả bộ mã hoá + ngắt màn hình ảo để máy nguội); phiên và hàng đợi vẫn còn, [resume] là chạy tiếp. */
    @Volatile var paused = false
        private set

    /**
     * Tạm dừng khi không ai thao tác / máy ngủ: bộ mã hoá H.264 và việc soạn hình vào màn hình ảo là phần ngốn điện và sinh nhiệt
     * nhất, nên nhả cả hai. Kết nối với bên xem không bị đụng tới (vẫn ping); âm thanh ngừng thu.
     */
    fun pause() {
        handler.post {
            if (stopped || paused) return@post
            paused = true
            handler.removeCallbacks(tick)
            source.suspend()
            encoder?.let { runCatching { it.stop() }; runCatching { it.release() } }
            encoder = null
            runCatching { inputSurface?.release() }
            inputSurface = null
            configPkt = null
            while (out.tryReceive().isSuccess) { /* bỏ khung tồn */ }
            while (audioOut.tryReceive().isSuccess) { /* drain */ }
            pendingBytes.set(0)
            sendLog.clear()
            audio?.setActive(false)
        }
    }

    /** Chạy tiếp sau [pause]: dựng lại bộ mã hoá + màn hình ảo rồi xin khung chính. [done] chạy trên luồng ghi hình với kết quả. */
    fun resume(done: (Boolean) -> Unit = {}) {
        handler.post {
            if (stopped) return@post done(false)
            if (!paused) return@post done(true)
            if (!applyEncoder(captureSize(quality))) {
                release()
                onStopped()
                return@post done(false)
            }
            paused = false
            congestion = 0
            waitKey = true
            lastOutAt = SystemClock.uptimeMillis()
            requestSync()
            audio?.setActive(viewers.get() > 0)
            handler.postDelayed(tick, ADAPT_MS)
            done(true)
        }
    }

    /** Người xem xin khung chính (vừa gắn lại Surface, giải mã lỗi, rớt khung). */
    fun requestKeyFrame() {
        handler.post {
            waitKey = true
            requestSync()
        }
    }

    fun setAudioEnabled(on: Boolean) {
        audio?.enabled = on
    }

    /** Gọi khi cấu hình đổi (xoay màn hình). */
    fun onConfigurationChanged() {
        handler.post { adapt() }
    }

    /** Writer báo đã gửi xong một đơn vị (gọi trong khoá gửi nên hình và tiếng được ghi sổ đúng thứ tự trên dây). */
    fun onSent(u: RcUnit) {
        if (u.isVideo) pendingBytes.addAndGet(-u.bytes)
        val end = sentBytes.addAndGet(u.wire.toLong())
        sendLog.add(longArrayOf(end, SystemClock.uptimeMillis()))
    }

    /** Writer vừa lấy [u] ra khỏi hàng đợi: ghi lại nó đã chờ bao lâu. */
    fun onDequeued(u: RcUnit) {
        queueDelayMs = SystemClock.uptimeMillis() - u.at
    }

    /** A unit was dropped instead of sent (the path was stalled or switched): give its bytes back to the backlog counter. */
    fun onDropped(u: RcUnit) {
        if (u.isVideo) pendingBytes.addAndGet(-u.bytes)
    }

    /**
     * The transport path changed (Wi-Fi <-> Bluetooth): the viewer restarts its received-byte counter, so restart the
     * book of what is awaiting acknowledgement too. Otherwise bytes stuck on the old path would look like permanent lag.
     */
    fun pathReset() {
        handler.post {
            sendLog.clear()
            sentBytes.set(0)
            baseRttMs = -1
            queueDelayMs = 0
        }
    }

    /** Bên xem báo đã nhận tổng cộng [total] byte: những đơn vị gửi trước mốc đó đã tới nơi. */
    fun onAck(total: Long) {
        while (true) {
            val e = sendLog.peek() ?: return
            if (e[0] > total) return
            sendLog.poll()
            val rtt = SystemClock.uptimeMillis() - e[1]
            if (baseRttMs < 0 || rtt < baseRttMs) baseRttMs = rtt
        }
    }

    /** Tuổi của đơn vị cũ nhất đã gửi mà bên xem chưa báo nhận = độ trễ mạng thật (gồm cả bộ đệm TCP). */
    private fun netLagMs(): Long {
        val e = sendLog.peek() ?: return 0
        return SystemClock.uptimeMillis() - e[1]
    }

    private fun baseLag(): Long = baseRttMs.coerceIn(0L, MAX_BASE_RTT_MS)

    private fun congested(): Boolean {
        val hard = max(HARD_BACKLOG_MIN, bitrate / 8 / 2)
        val qd = if (pendingBytes.get() > 0) queueDelayMs else 0L
        return netLagMs() > LAG_LIMIT_MS + baseLag() || qd > QUEUE_LIMIT_MS || pendingBytes.get() > hard
    }

    // ---------------------------------------------------------------- bộ mã hoá

    private fun captureSize(q: RcQuality): Pair<Int, Int> {
        val (sw, sh) = realScreenSize(ctx)
        val scale = min(1f, q.maxEdge / max(sw, sh).toFloat())
        return Pair(align8(sw * scale), align8(sh * scale))
    }

    private fun align8(v: Float): Int = (v.toInt() and 7.inv()).coerceAtLeast(16)

    private fun createEncoder(w: Int, h: Int): Pair<MediaCodec, Surface>? {
        // Thử từ cấu hình "độ trễ thấp" đầy đủ, rồi lùi dần nếu bộ mã hoá của máy không nhận.
        for (level in 0..2) {
            var codec: MediaCodec? = null
            try {
                val fmt = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, w, h).apply {
                    setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
                    setInteger(MediaFormat.KEY_BIT_RATE, bitrate)
                    setInteger(MediaFormat.KEY_FRAME_RATE, quality.fps)
                    setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 2) // TCP không mất gói: chỉ cần khung chính khi người xem vào/ta tự bỏ khung
                    if (level < 2) {
                        setInteger(MediaFormat.KEY_BITRATE_MODE, MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_CBR)
                        if (Build.VERSION.SDK_INT >= 23) setInteger(MediaFormat.KEY_PRIORITY, 0) // thời gian thực
                        // VirtualDisplay chạy theo tần số quét (60/90/120 Hz); không giới hạn thì bộ mã hoá nhận nhiều khung hơn mức cần.
                        setFloat("max-fps-to-encoder", quality.fps.toFloat())
                        if (Build.VERSION.SDK_INT >= 23) setInteger(MediaFormat.KEY_OPERATING_RATE, quality.fps)
                    }
                    if (level == 0) {
                        setInteger(MediaFormat.KEY_PROFILE, MediaCodecInfo.CodecProfileLevel.AVCProfileBaseline)
                        if (Build.VERSION.SDK_INT >= 30) setInteger(MediaFormat.KEY_LOW_LATENCY, 1)
                        // Bộ mã hoá Qualcomm: tắt đệm nội bộ (bộ mã hoá khác bỏ qua khóa này).
                        setInteger("vendor.qti-ext-enc-low-latency.enable", 1)
                    }
                    // Màn hình đứng yên thì bộ mã hoá không nhận khung mới: nhắc lại khung cuối để luồng không đứng.
                    setLong("repeat-previous-frame-after", 500_000L)
                }
                codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
                val c = codec
                c.setCallback(object : MediaCodec.Callback() {
                    override fun onInputBufferAvailable(mc: MediaCodec, index: Int) = Unit
                    override fun onOutputBufferAvailable(mc: MediaCodec, index: Int, info: MediaCodec.BufferInfo) {
                        onEncoded(mc, index, info)
                    }
                    override fun onError(mc: MediaCodec, e: MediaCodec.CodecException) {
                        Log.w(TAG, Loc.t(R.string.encoder_error, e.message))
                        handler.post { if (mc === encoder && !stopped) applyEncoder(_size.value) }
                    }
                    override fun onOutputFormatChanged(mc: MediaCodec, format: MediaFormat) = Unit
                }, handler)
                c.configure(fmt, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                val surface = c.createInputSurface()
                c.start()
                encFps = quality.fps
                return Pair(c, surface)
            } catch (e: Exception) {
                Log.w(TAG, Loc.t(R.string.encoder_configuration_at_level_failed, level, e.javaClass.simpleName, e.message))
                runCatching { codec?.release() }
            }
        }
        return null
    }

    /** (Re)dựng bộ mã hoá cho cỡ (w, h) và gắn vào VirtualDisplay. Gọi trên luồng handler. */
    private fun applyEncoder(sz: Pair<Int, Int>): Boolean {
        val (w, h) = sz
        val (codec, surface) = createEncoder(w, h) ?: return false
        val oldCodec = encoder
        val oldSurface = inputSurface
        configPkt = null
        waitKey = true
        encoder = codec
        inputSurface = surface
        if (!source.attach(w, h, dpi, surface, handler)) {
            Log.w(TAG, Loc.t(R.string.virtualdisplay_attach_error, "attach"))
            runCatching { codec.release() }
            encoder = oldCodec
            inputSurface = oldSurface
            return false
        }
        _size.value = sz
        lastOutAt = SystemClock.uptimeMillis()
        oldCodec?.let { runCatching { it.stop() }; runCatching { it.release() } }
        runCatching { oldSurface?.release() }
        return true
    }

    private fun onEncoded(mc: MediaCodec, index: Int, info: MediaCodec.BufferInfo) {
        try {
            if (mc !== encoder || stopped) {
                mc.releaseOutputBuffer(index, false)
                return
            }
            val buf = mc.getOutputBuffer(index)
            if (buf != null && info.size > 0) {
                buf.position(info.offset)
                buf.limit(info.offset + info.size)
                val data = ByteArray(info.size)
                buf.get(data)
                handleEncoded(data, info.flags)
            }
            mc.releaseOutputBuffer(index, false)
        } catch (e: Exception) {
            Log.w(TAG, Loc.t(R.string.error_processing_encoder_output, e.javaClass.simpleName, e.message))
        }
    }

    private fun handleEncoded(data: ByteArray, flags: Int) {
        lastOutAt = SystemClock.uptimeMillis()
        if (flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0) {
            setConfig(data)
            return
        }
        val key = flags and MediaCodec.BUFFER_FLAG_KEY_FRAME != 0
        if (key && configPkt == null) setConfig(extractParamSets(data) ?: return) // một số máy gộp SPS/PPS vào khung chính
        if (viewers.get() == 0) return
        if (waitKey && !key) return
        if (!key && congested()) {
            // Mạng không kịp: bỏ khung phụ (tránh dồn trễ), chờ khung chính kế tiếp rồi hạ băng thông.
            waitKey = true
            congestion++
            if (SystemClock.uptimeMillis() - lastSyncAt > 300) requestSync()
            return
        }
        if (key) waitKey = false
        enqueue(videoUnit(data, key))
    }

    private fun setConfig(csd: ByteArray) {
        val (w, h) = _size.value
        val pkt = ByteArray(1 + 8 + csd.size)
        pkt[0] = Rc.PKT_VCONFIG.toByte()
        putInt(pkt, 1, w)
        putInt(pkt, 5, h)
        System.arraycopy(csd, 0, pkt, 9, csd.size)
        configPkt = pkt
        if (viewers.get() > 0) enqueue(RcUnit(arrayOf(pkt), pkt.size, false))
    }

    private fun videoUnit(data: ByteArray, key: Boolean): RcUnit {
        val parts = ArrayList<ByteArray>(2)
        var off = 0
        while (off < data.size) {
            val n = min(Rc.VIDEO_PART, data.size - off)
            var flags = 0
            if (key) flags = flags or Rc.VF_KEY
            if (off == 0) flags = flags or Rc.VF_FIRST
            if (off + n >= data.size) flags = flags or Rc.VF_LAST
            val p = ByteArray(2 + n)
            p[0] = Rc.PKT_VIDEO.toByte()
            p[1] = flags.toByte()
            System.arraycopy(data, off, p, 2, n)
            parts.add(p)
            off += n
        }
        return RcUnit(parts.toTypedArray(), data.size, true)
    }

    private fun enqueue(u: RcUnit) {
        if (stopped) return
        if (u.isVideo) pendingBytes.addAndGet(u.bytes)
        if (out.trySend(u).isFailure && u.isVideo) pendingBytes.addAndGet(-u.bytes)
    }

    private fun requestSync() {
        lastSyncAt = SystemClock.uptimeMillis()
        val c = encoder ?: return
        runCatching {
            c.setParameters(Bundle().apply { putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0) })
        }
    }

    /** Ngắt rồi gắn lại Surface của VirtualDisplay để ép hệ thống soạn lại một khung (xem [adapt]). */
    private fun nudge() {
        val s = inputSurface ?: return
        if (paused) return
        lastNudgeAt = SystemClock.uptimeMillis()
        source.setSurface(null)
        handler.postDelayed({
            if (!stopped && !paused && inputSurface === s) {
                source.setSurface(s)
                requestSync()
            }
        }, 60)
    }

    private fun setBitrate(bps: Int) {
        bitrate = bps
        val c = encoder ?: return
        runCatching {
            c.setParameters(Bundle().apply { putInt(MediaCodec.PARAMETER_KEY_VIDEO_BITRATE, bps) })
        }
    }

    /** Mỗi giây: bắt xoay màn hình + tăng/giảm băng thông theo tình trạng mạng. */
    private fun adapt() {
        if (stopped || paused) return
        val want = captureSize(quality)
        if (want != _size.value) {
            applyEncoder(want)
            return
        }
        if (viewers.get() == 0) return
        val now = SystemClock.uptimeMillis()
        if (waitKey && now - lastSyncAt > 1_000) requestSync() // chắc chắn khung chính sẽ tới, không để đứng hình
        // Màn hình đứng yên (vd. vừa chuyển video, hình chưa kịp đổi) thì bộ mã hoá không nhận khung mới nên khung chính
        // xin ở trên không bao giờ ra, người xem đen cho tới khi chạm màn hình. Gắn lại đầu ra của VirtualDisplay để
        // hệ thống vẽ lại một khung vào bộ mã hoá.
        if (waitKey && now - lastOutAt > STALL_MS && now - lastNudgeAt > NUDGE_GAP_MS) nudge()
        if (congestion > 0) {
            val hits = congestion
            congestion = 0
            // Một vài khung bị bỏ trong một giây là đợt trễ thoáng qua: chỉ hạ bitrate khi nghẽn kéo dài (từ 3 khung trở lên)
            // hoặc đã hạ gần đây. Khung phụ vẫn được bỏ ngay để không dồn trễ.
            if (hits < 3 && now - lastDownAt > 6_000) return
            if (now - lastDownAt < 2_000) return
            lastDownAt = now
            val next = max(quality.minBps, (bitrate * 0.85f).toInt())
            // Nhớ mức đã làm nghẽn: 10 giây tới không thử vượt nó (tránh vòng tăng-nghẽn-giật lặp lại).
            ceilBps = max(quality.minBps, (bitrate * 0.95f).toInt())
            ceilUntil = now + 10_000
            if (next != bitrate) {
                Log.i(TAG, Loc.t(R.string.network_congested_lowering_bitrate, bitrate, next))
                setBitrate(next)
            }
        } else if (now - lastDownAt > 4_000 && now - lastUpAt > 2_000 && netLagMs() < 250 + baseLag()) {
            // Dưới mức khởi điểm (hình đang vỡ) thì hồi nhanh, và không bị mức trần tạm giữ lại.
            val low = bitrate < quality.startBps
            val top = if (now < ceilUntil && !low) ceilBps else quality.maxBps
            if (bitrate < top) {
                lastUpAt = now
                val before = bitrate
                setBitrate(min(top, (bitrate * if (low) 1.3f else 1.08f).toInt() + 1))
                // Vừa thoát vùng mờ: xin khung chính để hình nét lại ngay, không chờ chu kỳ.
                val clear = quality.startBps * 6 / 10
                if (before < clear && bitrate >= clear) requestSync()
            }
        }
    }

    // ---------------------------------------------------------------- âm thanh

    private fun startAudio() {
        if (!audioAllowed || Build.VERSION.SDK_INT < 29) return
        try {
            val pcm = source.audioSource() ?: return
            val a = PlaybackAudio(
                pcm,
                onConfig = { pkt -> if (viewers.get() > 0) enqueue(RcUnit(arrayOf(pkt), pkt.size, false)) },
                onPacket = { pkt ->
                    // Âm thanh nhỏ nhưng nhạy độ trễ: đi hàng đợi riêng, tự bỏ gói cũ khi mạng nghẽn.
                    if (!stopped && viewers.get() > 0) audioOut.trySend(RcUnit(arrayOf(pkt), pkt.size, false))
                },
            )
            audio = a
            a.start()
            a.setActive(viewers.get() > 0)
        } catch (e: Exception) {
            Log.w(TAG, Loc.t(R.string.couldn_t_capture_audio_video_only, e.javaClass.simpleName, e.message))
            audio = null
        }
    }

    // ---------------------------------------------------------------- dừng

    private fun release() {
        if (stopped) return
        stopped = true
        out.close()
        audioOut.close()
        handler.removeCallbacksAndMessages(null)
        runCatching { audio?.stop() }
        audio = null
        encoder?.let { runCatching { it.stop() }; runCatching { it.release() } }
        encoder = null
        runCatching { inputSurface?.release() }
        inputSurface = null
        runCatching { source.release() }
        thread.quitSafely()
    }

    private fun putInt(a: ByteArray, off: Int, v: Int) {
        a[off] = (v ushr 24).toByte()
        a[off + 1] = (v ushr 16).toByte()
        a[off + 2] = (v ushr 8).toByte()
        a[off + 3] = v.toByte()
    }

    /** Lấy SPS (loại 7) và PPS (loại 8) dạng Annex-B từ một khung chính, nếu có. */
    private fun extractParamSets(d: ByteArray): ByteArray? {
        val starts = ArrayList<Int>()
        var i = 0
        while (i + 3 < d.size) {
            if (d[i].toInt() == 0 && d[i + 1].toInt() == 0 && d[i + 2].toInt() == 1) {
                starts.add(i)
                i += 3
            } else i++
        }
        val out = java.io.ByteArrayOutputStream()
        for ((k, s) in starts.withIndex()) {
            val end = if (k + 1 < starts.size) starts[k + 1] else d.size
            val type = d[s + 3].toInt() and 0x1F
            if (type == 7 || type == 8) {
                if (s > 0 && d[s - 1].toInt() == 0) out.write(0) // bắt đầu 4 byte 00 00 00 01
                out.write(d, s, end - s)
            }
        }
        return out.toByteArray().takeIf { it.isNotEmpty() }
    }

    private companion object {
        const val TAG = "ScreenCapture"
        const val ADAPT_MS = 1_000L
        const val STALL_MS = 1_200L
        const val NUDGE_GAP_MS = 2_500L
        // Ngưỡng nghẽn chặt hơn trước (500/300 ms, 256 KiB): hạ băng thông sớm hơn nên độ trễ hình không kịp dồn lên.
        const val HARD_BACKLOG_MIN = 160 * 1024
        // Nới nhẹ ngưỡng: Wi-Fi hay có đợt trễ ngắn (quét kênh, tiết kiệm điện) mà không phải nghẽn thật. Ngưỡng quá chặt
        // làm bộ điều tiết hạ-tăng bitrate liên tục, hình đổi nét/mờ và giật dù mạng khoẻ.
        const val LAG_LIMIT_MS = 450L
        const val MAX_BASE_RTT_MS = 600L
        const val QUEUE_LIMIT_MS = 260L
        const val AUDIO_QUEUE = 24
    }
}
