package com.wds.storage.remote

/**
 * Quy tắc "tạm dừng quay thông minh" (thuần tính toán, không đụng Android nên kiểm thử được).
 * Quay màn hình = bộ mã hoá H.264 + soạn hình liên tục: phần ngốn điện, sinh nhiệt nhất. Nên chỉ quay khi thật sự cần:
 *  - không có thao tác nào từ bên điều khiển quá [idleSec] giây → tạm dừng (chạm/phím/chữ/xin khung chính là quay tiếp ngay);
 *  - màn hình tắt (từ xa bằng Shizuku, hoặc máy ngủ) → ngưỡng rút ngắn còn [IDLE_SCREEN_OFF_MS];
 *  - máy thật sự ngủ (màn hình tắt kiểu thường, không phải tắt từ xa) → tạm dừng gần như ngay vì không có gì để xem, và tự
 *    quay tiếp khi máy sáng lại.
 */
object CapturePolicy {
    enum class Action { NONE, PAUSE_IDLE, PAUSE_SLEEP, RESUME_WAKE }

    /** Ngưỡng không thao tác khi màn hình đang tắt. */
    const val IDLE_SCREEN_OFF_MS = 15_000L

    /** Máy vừa ngủ phải qua chừng này mới dừng, tránh nháy khi màn hình chỉ tắt/bật thoáng qua. */
    const val SLEEP_GRACE_MS = 3_000L

    /** Các mức người dùng chọn (giây); 0 = không bao giờ tự tạm dừng. */
    val IDLE_CHOICES = intArrayOf(30, 60, 120, 300, 600, 0)

    fun nextIdleChoice(current: Int): Int {
        val i = IDLE_CHOICES.indexOf(current)
        return IDLE_CHOICES[(i + 1).mod(IDLE_CHOICES.size)] // không có trong danh sách (i = -1) thì về mức đầu
    }

    /** Ngưỡng không thao tác (ms); 0 = không bao giờ. */
    fun idleLimitMs(idleSec: Int, screenOff: Boolean): Long {
        if (idleSec <= 0) return 0L
        val ms = idleSec * 1000L
        return if (screenOff) minOf(ms, IDLE_SCREEN_OFF_MS) else ms
    }

    /**
     * @param paused đang tạm dừng
     * @param pausedForSleep lần tạm dừng này do máy ngủ (khác với do không thao tác)
     * @param sinceActiveMs từ lần hoạt động cuối (thao tác, vào phiên, vừa quay tiếp) đến giờ
     * @param deviceAsleep máy đang ngủ thật (không tương tác và KHÔNG phải kiểu tắt hình từ xa)
     * @param screenOffRemote màn hình đang bị tắt từ xa (máy vẫn thức)
     */
    fun decide(
        paused: Boolean,
        pausedForSleep: Boolean,
        idleSec: Int,
        sinceActiveMs: Long,
        deviceAsleep: Boolean,
        screenOffRemote: Boolean,
    ): Action {
        if (paused) return if (pausedForSleep && !deviceAsleep) Action.RESUME_WAKE else Action.NONE
        if (deviceAsleep && sinceActiveMs >= SLEEP_GRACE_MS) return Action.PAUSE_SLEEP
        val limit = idleLimitMs(idleSec, screenOffRemote || deviceAsleep)
        if (limit > 0 && sinceActiveMs >= limit) return Action.PAUSE_IDLE
        return Action.NONE
    }
}
