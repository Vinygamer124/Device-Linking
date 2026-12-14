package com.wds.storage.remote

import com.wds.storage.R
import com.wds.storage.Loc
import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.os.Handler
import android.os.SystemClock
import android.util.Log
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/**
 * Chèn cảm ứng đa ngón bằng GestureDescription (API 26+). Mỗi "lượt" là một gesture chứa nét của MỌI ngón đang
 * chạm: ngón đang giữ được nối tiếp bằng continueStroke (willContinue = true), ngón vừa nhả có nét cuối
 * (willContinue = false), ngón mới đặt xuống có nét mở đầu. Android chỉ cho gửi lượt kế tiếp sau khi lượt trước
 * xong, nên mọi sự kiện đến trong lúc một lượt đang chạy được gộp lại (mỗi ngón chỉ giữ điểm mới nhất).
 *
 * So với bản một ngón trước đây:
 *  - Nhiều ngón cùng lúc: mỗi ngón có "khe" (slot) riêng do máy điều khiển đánh số.
 *  - Nhả ngón tức thì: nét cuối rất ngắn (8-50 ms) chứ không kéo dài theo khoảng thời gian cũ, nên cần gạt / joystick
 *    dừng ngay khi người dùng thả tay.
 *  - Chạm nhanh không bị "đè": một lần chạm ngắn được gộp thành MỘT nét trọn vẹn (không treo ngón giữa hai lượt),
 *    nên độ trễ mạng giữa down và up không làm thành nhấn giữ.
 *
 * Chỉ dùng trên luồng chính.
 */
internal class TouchInjector(private val svc: AccessibilityService, private val main: Handler) {
    private class Ptr(val slot: Int, val bornAt: Long) {
        /** Nét đã gửi gần nhất (để nối tiếp); null = chưa gửi nét nào, chưa có ngón nào chạm thật. */
        var stroke: GestureDescription.StrokeDescription? = null
        var downX = 0f
        var downY = 0f
        var downTs = 0L

        // Điểm cuối đã gửi.
        var lastX = 0f
        var lastY = 0f
        var lastTs = 0L

        // Điểm đang chờ gửi.
        var hasPend = false
        var pendX = 0f
        var pendY = 0f
        var pendTs = 0L

        var up = false
        var cancelled = false

        /** Được phép gửi nét đầu (hết thời gian chờ phân biệt chạm nhanh / đã trượt / đã nhả). */
        var ready = false
        var done = false

        /** Con trỏ trước đó cùng khe còn chưa nhả xong; phải đợi nó. */
        var after: Ptr? = null
    }

    private val live = ArrayList<Ptr>()
    private val bySlot = arrayOfNulls<Ptr>(Rc.MAX_POINTERS)
    private val tail = arrayOfNulls<Ptr>(Rc.MAX_POINTERS)
    private var inFlight = false
    private var epoch = 0

    private var screenW = 1
    private var screenH = 1
    private var slop = 12f

    private val holdTick = Runnable { onHoldTick() }

    fun onTouch(action: String, slot: Int, nx: Double, ny: Double, ts: Long) {
        if (slot < 0 || slot >= Rc.MAX_POINTERS) return
        when (action) {
            "down" -> down(slot, nx, ny, ts)
            "move" -> {
                val p = bySlot[slot] ?: return
                setPend(p, nx, ny, ts)
                pump()
            }
            "up" -> {
                val p = bySlot[slot] ?: return
                setPend(p, nx, ny, ts)
                p.up = true
                p.ready = true // đã đủ thông tin (down + up) nên gửi ngay, không chờ nữa
                bySlot[slot] = null
                pump()
            }
            "cancel" -> {
                val p = bySlot[slot] ?: return
                cancelPtr(p)
                pump()
            }
        }
    }

    /** Dừng mọi thứ (mất kết nối): nhả hết các ngón đang nhấn. */
    fun cancelAll() {
        for (p in ArrayList(live)) if (!p.up) cancelPtr(p)
        pump()
    }

    /** Bỏ sạch trạng thái (dịch vụ trợ năng ngắt, gửi gesture lỗi). */
    fun reset() {
        epoch++
        inFlight = false
        main.removeCallbacks(holdTick)
        live.clear()
        bySlot.fill(null)
        tail.fill(null)
    }

    private fun down(slot: Int, nx: Double, ny: Double, ts: Long) {
        // Lệnh nhả của lần chạm trước bị mất: nhả ngón cũ trước khi đặt ngón mới.
        bySlot[slot]?.let { cancelPtr(it) }
        if (live.isEmpty()) {
            val (w, h) = realScreenSize(svc)
            screenW = max(1, w)
            screenH = max(1, h)
            slop = max(8f, min(screenW, screenH) * SLOP_FRACTION)
        }
        val p = Ptr(slot, SystemClock.uptimeMillis())
        p.downX = px(nx)
        p.downY = py(ny)
        p.downTs = ts
        p.lastX = p.downX
        p.lastY = p.downY
        p.lastTs = ts
        p.after = tail[slot]?.takeIf { !it.done }
        tail[slot] = p
        bySlot[slot] = p
        live.add(p)
        main.postDelayed(holdTick, TAP_HOLD_MS)
    }

    private fun onHoldTick() {
        val now = SystemClock.uptimeMillis()
        for (p in live) if (!p.ready && now - p.bornAt >= TAP_HOLD_MS - 3) p.ready = true
        pump()
    }

    private fun setPend(p: Ptr, nx: Double, ny: Double, ts: Long) {
        p.pendX = px(nx)
        p.pendY = py(ny)
        p.pendTs = ts
        p.hasPend = true
        // Trượt quá ngưỡng thì không còn là chạm nhanh: gửi nét mở đầu ngay.
        if (!p.ready && p.stroke == null && hypot(p.pendX - p.downX, p.pendY - p.downY) > slop) p.ready = true
    }

    private fun cancelPtr(p: Ptr) {
        p.cancelled = true
        p.hasPend = false
        p.up = true
        p.ready = true
        if (bySlot[p.slot] === p) bySlot[p.slot] = null
    }

    private fun isTap(p: Ptr): Boolean =
        p.stroke == null && p.up && (!p.hasPend || hypot(p.pendX - p.downX, p.pendY - p.downY) <= slop)

    /** Thời lượng riêng của nét: chạm nhanh, nhả ngón, hoặc đoạn đang trượt. 0 = đứng yên (theo thời lượng cả lượt). */
    private fun segMs(p: Ptr): Long {
        val started = p.stroke != null
        val sx = if (started) p.lastX else p.downX
        val sy = if (started) p.lastY else p.downY
        val st = if (started) p.lastTs else p.downTs
        val dist = if (p.hasPend) hypot(p.pendX - sx, p.pendY - sy) else 0f
        val dt = if (p.hasPend) max(0L, p.pendTs - st) else 0L
        return when {
            isTap(p) -> dt.coerceIn(TAP_MIN_MS, TAP_MAX_MS)
            // Nhả ngón: chỉ đủ lâu để giữ vận tốc cú vuốt; đứng yên rồi nhả thì gần như tức thì. Tuyệt đối không dùng
            // khoảng thời gian cũ (ngón có thể đã đứng yên cả giây), nếu không ngón thật nhả rồi mà bên này còn "giữ".
            p.up -> min(dt.toFloat(), dist / MIN_RELEASE_SPEED).toLong().coerceIn(MIN_SEGMENT_MS, FINAL_SEGMENT_MS)
            dist > 0f -> (dt * CATCH_UP).toLong().coerceIn(MIN_SEGMENT_MS, MAX_SEGMENT_MS)
            else -> 0L
        }
    }

    private fun buildStroke(p: Ptr, gestureMs: Long): GestureDescription.StrokeDescription {
        val path = Path()
        val dur = (if (p.up) segMs(p) else gestureMs).coerceAtLeast(1L)
        val prev = p.stroke
        if (prev == null) {
            path.moveTo(p.downX, p.downY)
            if (!isTap(p) && p.hasPend && (p.pendX != p.downX || p.pendY != p.downY)) path.lineTo(p.pendX, p.pendY)
            return GestureDescription.StrokeDescription(path, 0L, dur, !p.up)
        }
        path.moveTo(p.lastX, p.lastY)
        if (p.hasPend && (p.pendX != p.lastX || p.pendY != p.lastY)) path.lineTo(p.pendX, p.pendY)
        return prev.continueStroke(path, 0L, dur, !p.up)
    }

    private fun pump() {
        if (inFlight) return

        val rm = live.iterator()
        while (rm.hasNext()) {
            val p = rm.next()
            if (p.cancelled && p.stroke == null) { // chưa có ngón nào chạm thật: chỉ cần bỏ
                p.done = true
                rm.remove()
            }
        }

        val round = ArrayList<Ptr>()
        var news = false
        for (p in live) {
            if (p.stroke != null) {
                round.add(p) // ngón đang giữ phải có mặt trong mọi lượt để được nối tiếp
                if (p.hasPend || p.up) news = true
            } else {
                val blocked = p.after?.let { !it.done } ?: false
                if (p.ready && !blocked) {
                    round.add(p)
                    news = true
                }
            }
        }
        if (!news || round.isEmpty()) return
        if (round.size > GestureDescription.getMaxStrokeCount()) {
            Log.w(TAG, Loc.t(R.string.too_many_fingers, round.size))
            reset()
            return
        }

        var gestureMs = MIN_SEGMENT_MS
        for (p in round) gestureMs = max(gestureMs, segMs(p))

        val strokes = ArrayList<GestureDescription.StrokeDescription>(round.size)
        val gesture = try {
            val b = GestureDescription.Builder()
            for (p in round) {
                val s = buildStroke(p, gestureMs)
                strokes.add(s)
                b.addStroke(s)
            }
            b.build()
        } catch (e: Exception) {
            Log.w(TAG, Loc.t(R.string.gesture_build_error, e.javaClass.simpleName, e.message))
            reset()
            return
        }

        val myEpoch = epoch
        val sent = ArrayList(round)
        val callback = object : AccessibilityService.GestureResultCallback() {
            override fun onCompleted(gestureDescription: GestureDescription?) {
                if (myEpoch != epoch) return
                inFlight = false
                pump()
            }

            override fun onCancelled(gestureDescription: GestureDescription?) {
                if (myEpoch != epoch) return
                inFlight = false
                // Hệ thống huỷ giữa chừng (ví dụ có gesture hệ thống chen vào): các ngón đang giữ đã bị nhả, bỏ chúng;
                // ngón mới đang chờ vẫn được giữ.
                for (p in sent) {
                    if (!p.done) {
                        p.done = true
                        live.remove(p)
                        if (bySlot[p.slot] === p) bySlot[p.slot] = null
                    }
                }
                pump()
            }
        }
        val ok = try {
            svc.dispatchGesture(gesture, callback, main)
        } catch (e: Exception) {
            Log.w(TAG, Loc.t(R.string.dispatchgesture_error, e.javaClass.simpleName, e.message))
            false
        }
        if (!ok) {
            reset()
            return
        }
        inFlight = true
        for ((i, p) in round.withIndex()) {
            if (p.hasPend) {
                p.lastX = p.pendX
                p.lastY = p.pendY
                p.lastTs = p.pendTs
            }
            p.hasPend = false
            if (p.up) {
                // Nét cuối đã gửi: ngón này xong; con trỏ mới cùng khe chỉ chạy ở lượt sau (sau khi lượt này kết thúc).
                p.done = true
                p.stroke = null
            } else {
                p.stroke = strokes[i]
            }
        }
        live.removeAll { it.done }
    }

    private fun px(n: Double): Float = (n.coerceIn(0.0, 1.0) * (screenW - 1)).toFloat()
    private fun py(n: Double): Float = (n.coerceIn(0.0, 1.0) * (screenH - 1)).toFloat()

    private companion object {
        const val TAG = "TouchInjector"

        /** Chờ chừng này để biết đó là chạm nhanh (up đến sớm) hay chạm giữ / trượt. */
        const val TAP_HOLD_MS = 30L
        const val TAP_MIN_MS = 30L
        const val TAP_MAX_MS = 80L
        const val SLOP_FRACTION = 0.012f

        const val MIN_SEGMENT_MS = 8L
        const val MAX_SEGMENT_MS = 30L
        const val FINAL_SEGMENT_MS = 50L

        /** Phát nhanh hơn thời gian thật để xả hàng đợi, tránh giật và trễ dần. */
        const val CATCH_UP = 0.4

        /** Tốc độ tối thiểu (px/ms) khi tính độ dài nét nhả: dịch chuyển nhỏ thì nhả gần như tức thì. */
        const val MIN_RELEASE_SPEED = 0.3f
    }
}
