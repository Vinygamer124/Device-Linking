package com.wds.storage.remote

import androidx.annotation.StringRes
import com.wds.storage.R
import com.wds.storage.Loc
import com.wds.storage.network.Frames

/**
 * Giao thức điều khiển từ xa, chạy trên kết nối TLS hai chiều đã ghim chứng chỉ (cùng đường với truyền tệp, nên đi
 * được cả LAN lẫn đục NAT/relay).
 *
 * Bắt tay (JSON như mọi yêu cầu khác):  A → B `{"t":"rc_open"}`;  B → A `{"t":"rc_ok","w":..,"h":..}` hoặc
 * `{"t":"rc_denied","reason":..}` rồi đóng. Sau `rc_ok`, hai chiều tách riêng nên mỗi chiều chỉ có một bên ghi:
 *  - B → A: chuỗi khung nhị phân (xem [Frames]); byte đầu mỗi khung là loại gói:
 *      [Rc.PKT_VCONFIG] `[5][w:4][h:4][SPS+PPS Annex-B]` (H.264, gửi lại mỗi lần người xem vào hoặc đổi cỡ/chất lượng),
 *      [Rc.PKT_VIDEO]   `[6][cờ][dữ liệu]` — một khung hình H.264 có thể chia nhiều phần (cờ: 1 = khung chính, 2 = phần đầu, 4 = phần cuối),
 *      [Rc.PKT_ACONFIG] `[7][tần số:4][số kênh:1][AudioSpecificConfig]`, [Rc.PKT_AUDIO] `[8][một khung AAC-LC]`,
 *      [Rc.PKT_PING] (giữ kết nối khi màn hình tĩnh), [Rc.PKT_END] + lý do UTF-8.
 *    Chế độ khung dây (không ghi màn hình): A gửi `{"t":"rc_open","mode":"tree"}`, B đáp `rc_ok` kèm `"mode":"tree"`; thay cho
 *    video, B gửi [Rc.PKT_TREE] `[9][JSON của RcTree]` mỗi khi giao diện thay đổi. Phần A → B giữ nguyên (chạm/phím/chữ).
 *  - A → B: tin JSON `{"t":"touch","a":"down|move|up|cancel","p":0..5,"x":0..1,"y":0..1,"ts":ms}` (p = khe ngón, mặc định 0), `{"t":"key","k":..}`,
 *    `{"t":"text","s":..,"bs":n}`, `{"t":"quality","q":"auto|low|medium|high|ultra"}`, `{"t":"idr"}` (xin khung chính ngay),
 *    `{"t":"screen","off":true|false}` (xin tắt/bật màn hình vật lý máy kia; chỉ chạy khi chủ máy đã bật Shizuku + công tắc riêng),
 *    `{"t":"touchlock","on":true|false}` (khoá/mở khoá cảm ứng VẬT LÝ máy kia; cần Shizuku + công tắc riêng của chủ máy, hết phiên tự mở),
 *    `{"t":"hostmute","on":true|false}` (tắt loa máy kia để chỉ bên xem nghe),
 *    `{"t":"audio","on":true|false}`, `{"t":"ack","b":tổng byte đã nhận,"e":epoch}` (mỗi ~100 ms, để máy kia đo độ trễ mạng thật), `{"t":"ping"}`, `{"t":"hb"}`, `{"t":"bye"}`.
 *
 *  Nhiều đường dự phòng song song với Wi-Fi/Iroh (tuỳ chọn, chỉ chế độ video): A thêm `"bt":true` vào `rc_open` (nghĩa là "A hỗ trợ đường phụ");
 *    B (nếu chủ máy đã bật ít nhất một loại) trả `rc_ok` kèm `"bt":{"u":<UUID RFCOMM dùng một lần>,"k":<khoá AES-256 base64>,"b":<B có
 *    mở Bluetooth không>,"tp":<cổng TCP>,"ti":[<IPv4 của từng giao diện mạng của B>]}`. Mỗi đường phụ là một kết nối mã hoá AES-GCM (BtFrameCodec):
 *      - Bluetooth RFCOMM (hai máy đã ghép đôi): khoá là `k`.
 *      - TCP, MỖI địa chỉ trong `ti` mà A có chung mạng con (Wi-Fi LAN, cáp USB tethering, hotspot, Ethernet) là MỘT đường riêng: B gửi 16 byte
 *        ngẫu nhiên, A trả 16 byte ngẫu nhiên, khoá của kết nối = HMAC-SHA256(k, "WDS-LINK-1"||nonceB||nonceA) (mỗi kết nối một khoá, không phát lại
 *        được); rồi A gửi `bt_hello` đã mã hoá, B trả `bt_ok`. Đường rớt thì A tự nối lại (lùi dần tới 8 giây).
 *    Tên đường: `bt` hoặc `ip-<IPv4 của B>` (cả hai bên suy ra như nhau, không cần bắt tay thêm). Hai bên gửi `hb` trên MỌI đường.
 *    Wi-Fi vẫn là đường chính; khi B không nhận được gì từ Wi-Fi > [WIFI_STALL_MS] thì B chọn đường phụ còn sống tốt nhất (cáp USB > LAN/hotspot >
 *    Bluetooth), gửi PKT_NOTE `path:<tên đường>:<epoch>` qua chính đường đó rồi chuyển luồng sang đó (Bluetooth ở mức [RcQuality.BT] và bỏ tiếng;
 *    đường TCP giữ chất lượng bên xem chọn và vẫn có tiếng). Đường đang chạy chết thì chuyển sang đường tốt kế tiếp, hết đường thì về Wi-Fi; có
 *    đường tốt hơn xuất hiện (cắm cáp USB) thì nhảy lên nó. Khi Wi-Fi ổn lại thì `path:wifi:<epoch>` (gửi trên mọi đường). A chỉ nhận hình/tiếng
 *    từ đường đang hoạt động, đặt lại bộ đếm byte `ack` theo epoch. Toạ độ chuẩn hoá theo toàn màn hình máy B.
 */
object Rc {
    const val PKT_PING = 3
    const val PKT_END = 4
    const val PKT_VCONFIG = 5
    const val PKT_VIDEO = 6
    const val PKT_ACONFIG = 7
    const val PKT_AUDIO = 8
    const val PKT_TREE = 9

    /**
     * `[10][văn bản UTF-8]` — thông báo trạng thái từ máy bị điều khiển: `screen:off|on|denied|error`,
     * `touch:locked|unlocked|denied|error:<mã>`, `mute:on|off|error`.
     */
    const val PKT_NOTE = 10

    /** Giới hạn một ảnh chụp cây giao diện: số ô và số byte (phải nhỏ hơn [MAX_PACKET]). */
    const val TREE_MAX_NODES = 800
    const val TREE_BYTES = 100_000

    /** Nút Dừng trên thông báo ở chế độ khung dây (xử lý trong ScreenCaptureService). */
    const val ACTION_STOP_TREE = "com.wds.storage.REMOTE_STOP_TREE"

    /** Cờ của [PKT_VIDEO]. */
    const val VF_KEY = 1
    const val VF_FIRST = 2
    const val VF_LAST = 4

    /** Kích thước tối đa dữ liệu H.264 trong một phần (còn chỗ cho 2 byte tiêu đề trong khung 128 KiB). */
    const val VIDEO_PART = 100 * 1024

    /** Một khung (gồm byte loại) phải vừa một khung truyền 128 KiB. */
    const val MAX_PACKET = Frames.SIZE - 8 * 1024

    /** Phía bị điều khiển chờ tối đa chừng này giữa hai tin của bên điều khiển (bên điều khiển ping mỗi 4 giây). */
    const val HOST_READ_TIMEOUT_MS = 20_000

    /** Phía điều khiển chờ tối đa chừng này giữa hai gói (bên bị điều khiển ping mỗi 3 giây khi màn hình tĩnh). */
    const val CLIENT_READ_TIMEOUT_MS = 20_000
    const val HOST_KEEPALIVE_MS = 3_000L
    const val CLIENT_PING_MS = 4_000L

    const val MAX_TEXT = 2_000

    /**
     * With the Bluetooth side link both ends exchange a tiny heartbeat on every path every [PATH_HB_MS], and the Wi-Fi read
     * timeout is long: a Wi-Fi outage must not end the session while Bluetooth is still alive (a watchdog ends it when NEITHER
     * path has delivered anything for [HOST_READ_TIMEOUT_MS]).
     */
    const val PATH_HB_MS = 500L
    const val MULTI_READ_TIMEOUT_MS = 120_000

    /** Wi-Fi counts as stalled after this long without any message; Bluetooth takes over (host) / carries input (viewer). */
    const val WIFI_STALL_MS = 1_500L

    /** Số ngón tối đa cùng lúc (khe 0 until MAX_POINTERS); hai phía phải dùng chung giá trị này. */
    const val MAX_POINTERS = 6
}

/**
 * Mức chất lượng do bên điều khiển chọn. [maxEdge] = cạnh dài tối đa của hình (px), [fps] = nhịp khung gợi ý cho bộ mã hoá,
 * [startBps]/[minBps]/[maxBps] = băng thông video khởi điểm và khoảng tự điều chỉnh. Mọi mức đều tự hạ băng thông khi
 * mạng nghẽn (và tự tăng lại khi êm), riêng [AUTO] có khoảng rộng nhất.
 */
enum class RcQuality(
    val id: String,
    @StringRes val labelRes: Int,
    val maxEdge: Int,
    val fps: Int,
    val startBps: Int,
    val minBps: Int,
    val maxBps: Int,
) {
    AUTO("auto", R.string.auto_recommended, 1280, 60, 2_500_000, 900_000, 5_000_000),
    LOW("low", R.string.low_smooth_saves_data, 854, 24, 1_000_000, 300_000, 1_500_000),
    BALANCED("medium", R.string.balanced, 1280, 30, 3_000_000, 800_000, 4_000_000),
    HIGH("high", R.string.quality_high, 1920, 30, 6_000_000, 2_000_000, 8_000_000),
    ULTRA("ultra", R.string.very_sharp_needs_a_good_lan, 2560, 60, 12_000_000, 4_000_000, 16_000_000),

    /** Not user-selectable: applied automatically while the stream is carried by the Bluetooth side link (~2 Mbit/s at best). */
    BT("bt", R.string.bluetooth_fallback_quality, 640, 15, 300_000, 120_000, 450_000);

    val label: String get() = Loc.t(labelRes)

    companion object {
        fun byId(id: String?): RcQuality = values().firstOrNull { it.id == id } ?: AUTO
    }
}

object RemoteGeometry {
    /**
     * Đổi một điểm trong khung hiển thị (viewW × viewH) sang toạ độ chuẩn hoá 0..1 của ảnh (imgW × imgH) được đặt
     * giữa khung theo kiểu Fit. [clamp] = false: điểm nằm ngoài ảnh (dải đen) trả về null; true: kẹp vào mép ảnh.
     */
    fun toNormalized(
        px: Float, py: Float, viewW: Float, viewH: Float, imgW: Int, imgH: Int, clamp: Boolean,
    ): Pair<Float, Float>? {
        if (viewW <= 0f || viewH <= 0f || imgW <= 0 || imgH <= 0) return null
        val scale = minOf(viewW / imgW, viewH / imgH)
        val dw = imgW * scale
        val dh = imgH * scale
        val nx = (px - (viewW - dw) / 2f) / dw
        val ny = (py - (viewH - dh) / 2f) / dh
        if (clamp) return Pair(nx.coerceIn(0f, 1f), ny.coerceIn(0f, 1f))
        return if (nx in 0f..1f && ny in 0f..1f) Pair(nx, ny) else null
    }
}
