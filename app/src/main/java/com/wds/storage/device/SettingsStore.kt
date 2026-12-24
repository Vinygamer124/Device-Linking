package com.wds.storage.device

import android.content.Context
import android.os.Build
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.util.UUID

data class AppSettings(
    val deviceName: String,
    /** 0 = không giới hạn (dùng phần trống). */
    val quotaBytes: Long,
    /** Tối đa mỗi máy đã ghép được lưu trên máy này; 0 = không giới hạn. */
    val perDeviceQuotaBytes: Long,
    val appLock: Boolean,
    val autoConnect: Boolean,
    /** Dùng ở Giai đoạn 6 để bật Foreground Service. */
    val backgroundService: Boolean,
    /** Dùng ở Giai đoạn 2 để hỏi xác nhận khi có thiết bị yêu cầu ghép nối. */
    val confirmPairing: Boolean,
    /** Thời điểm xuất bản sao lưu khóa gần nhất (0 = chưa từng). */
    val lastBackupAt: Long,
    /** wdsr://host:port?fp=<sha256 chứng chỉ máy chủ>. Trống = tắt kết nối khác mạng. */
    val rendezvousUrl: String = "",
    /** Xóa tệp gốc sau khi truyền xong và máy đích đã xác minh nguyên vẹn. */
    val autoDeleteSource: Boolean = false,
    /** true = chỉ truyền tệp/xem tệp từ máy khác khi có Wi-Fi/Ethernet; dữ liệu di động thì chờ. */
    val wifiOnly: Boolean = false,
    /** Cho phép tự tải thumbnail (ảnh/video của máy khác) bằng dữ liệu di động. Chỉ có tác dụng khi wifiOnly = false. */
    val thumbsOnMobile: Boolean = false,
)

class SettingsStore(context: Context) {
    private val prefs = context.getSharedPreferences("wds_settings", Context.MODE_PRIVATE)

    /** ID cố định của thiết bị này, sinh một lần. Giai đoạn 2 sẽ gắn với khóa định danh. */
    val deviceId: String = prefs.getString(KEY_ID, null) ?: UUID.randomUUID().toString().also {
        prefs.edit().putString(KEY_ID, it).apply()
    }

    /**
     * Cổng TLS lần chạy trước (0 = chưa có). Dùng lại cổng này để các máy đã ghép nối vẫn tìm đúng địa chỉ cũ
     * ngay cả khi NSD/mDNS không báo kịp (hay gặp trên Samsung) sau khi app bị hệ thống tắt rồi mở lại.
     */
    val lastServerPort: Int get() = prefs.getInt(KEY_PORT, 0)

    fun saveServerPort(port: Int) {
        if (port in 1..65535 && port != lastServerPort) prefs.edit().putInt(KEY_PORT, port).apply()
    }

    private val _settings = MutableStateFlow(load())
    val settings: StateFlow<AppSettings> = _settings

    private val _remoteAllowed = MutableStateFlow(prefs.getStringSet(KEY_RC_ALLOWED, null).orEmpty().toSet())

    /** Dấu vân tay chứng chỉ của các thiết bị được phép điều khiển máy này từ xa. Mặc định rỗng. */
    val remoteAllowed: StateFlow<Set<String>> = _remoteAllowed

    private val _fsAllowed = MutableStateFlow(prefs.getStringSet("fs_allowed_fps", null).orEmpty().toSet())

    /** Thiết bị được phép xem/sửa bộ nhớ trong của máy này. Mặc định không ai. */
    val fsAllowed: StateFlow<Set<String>> get() = _fsAllowed

    fun setFsAllowed(fingerprint: String, allowed: Boolean) {
        val next = if (allowed) _fsAllowed.value + fingerprint else _fsAllowed.value - fingerprint
        prefs.edit().putStringSet("fs_allowed_fps", HashSet(next)).apply()
        _fsAllowed.value = next
    }

    fun setRemoteAllowed(fingerprint: String, allowed: Boolean) {
        val next = if (allowed) _remoteAllowed.value + fingerprint else _remoteAllowed.value - fingerprint
        saveRemoteAllowed(next)
    }

    fun clearRemoteAllowed() = saveRemoteAllowed(emptySet())

    private val _locationAllowed = MutableStateFlow(prefs.getStringSet(KEY_LOC_ALLOWED, null).orEmpty().toSet())

    /** Thiết bị được xem vị trí: danh sách RIÊNG, không kéo theo từ quyền điều khiển. Mặc định rỗng. */
    val locationAllowed: StateFlow<Set<String>> = _locationAllowed

    fun setLocationAllowed(fingerprint: String, allowed: Boolean) {
        val next = if (allowed) _locationAllowed.value + fingerprint else _locationAllowed.value - fingerprint
        saveLocationAllowed(next)
    }

    fun clearLocationAllowed() = saveLocationAllowed(emptySet())

    private fun saveLocationAllowed(next: Set<String>) {
        prefs.edit().putStringSet(KEY_LOC_ALLOWED, HashSet(next)).apply()
        _locationAllowed.value = next
    }

    private val _remoteQuality = MutableStateFlow(prefs.getString(KEY_RC_QUALITY, "auto") ?: "auto")

    /** Mức chất lượng điều khiển từ xa bên xem đã chọn lần trước (id của RcQuality). */
    val remoteQuality: StateFlow<String> = _remoteQuality

    fun setRemoteQuality(id: String) {
        prefs.edit().putString(KEY_RC_QUALITY, id).apply()
        _remoteQuality.value = id
    }

    private val _remoteAudio = MutableStateFlow(prefs.getBoolean(KEY_RC_AUDIO, true))

    /** Bên xem có nghe âm thanh của máy kia không. */
    val remoteAudio: StateFlow<Boolean> = _remoteAudio

    fun setRemoteAudio(on: Boolean) {
        prefs.edit().putBoolean(KEY_RC_AUDIO, on).apply()
        _remoteAudio.value = on
    }

    private val _remoteMotionBlur = MutableStateFlow(prefs.getString(KEY_RC_BLUR, "off") ?: "off")

    /** Mức Motion Blur bên xem đã chọn (id của RcMotionBlur); chỉ xử lý trên máy xem. */
    val remoteMotionBlur: StateFlow<String> = _remoteMotionBlur

    fun setRemoteMotionBlur(id: String) {
        prefs.edit().putString(KEY_RC_BLUR, id).apply()
        _remoteMotionBlur.value = id
    }

    private val _privTouch = MutableStateFlow(prefs.getBoolean(KEY_PRIV_TOUCH, false))

    /**
     * Đồng thuận của chủ máy cho lớp đặc quyền (Shizuku): cho phép chèn cảm ứng bằng quyền shell thay cho trợ năng.
     * Mặc định TẮT, chỉ bật được từ màn hình trên chính máy này; không có đường nào bật từ xa.
     */
    val privTouch: StateFlow<Boolean> = _privTouch

    fun setPrivTouch(on: Boolean) {
        prefs.edit().putBoolean(KEY_PRIV_TOUCH, on).apply()
        _privTouch.value = on
    }

    private val _privScreenOff = MutableStateFlow(prefs.getBoolean(KEY_PRIV_SCREEN_OFF, false))

    /**
     * Đồng thuận RIÊNG của chủ máy cho việc thiết bị được phép tắt màn hình máy này từ xa (qua Shizuku).
     * Mặc định TẮT, chỉ đổi được từ UI trên chính máy này.
     */
    val privScreenOff: StateFlow<Boolean> = _privScreenOff

    fun setPrivScreenOff(on: Boolean) {
        prefs.edit().putBoolean(KEY_PRIV_SCREEN_OFF, on).apply()
        _privScreenOff.value = on
    }

    private val _privTouchLock = MutableStateFlow(prefs.getBoolean(KEY_PRIV_TOUCH_LOCK, false))

    /**
     * Đồng thuận RIÊNG của chủ máy cho việc thiết bị được phép KHOÁ cảm ứng vật lý máy này từ xa (qua Shizuku).
     * Mặc định TẮT, chỉ đổi được từ UI trên chính máy này.
     */
    val privTouchLock: StateFlow<Boolean> = _privTouchLock

    fun setPrivTouchLock(on: Boolean) {
        prefs.edit().putBoolean(KEY_PRIV_TOUCH_LOCK, on).apply()
        _privTouchLock.value = on
    }

    private val _privAutoCapture = MutableStateFlow(prefs.getBoolean(KEY_PRIV_AUTO_CAPTURE, false))

    /**
     * Đồng thuận RIÊNG của chủ máy: thiết bị được phép điều khiển có thể tự BẬT quay màn hình máy này (qua Shizuku, không hiện
     * hộp thoại hệ thống) đúng lúc nó kết nối, và quay tự tắt khi hết phiên. Mặc định TẮT, chỉ đổi được từ UI trên chính máy này.
     */
    val privAutoCapture: StateFlow<Boolean> = _privAutoCapture

    fun setPrivAutoCapture(on: Boolean) {
        prefs.edit().putBoolean(KEY_PRIV_AUTO_CAPTURE, on).apply()
        _privAutoCapture.value = on
    }

    private val _captureIdleSec = MutableStateFlow(prefs.getInt(KEY_CAPTURE_IDLE_SEC, DEFAULT_CAPTURE_IDLE_SEC))

    /**
     * Số giây không có thao tác từ bên điều khiển thì tạm dừng quay (nhả bộ mã hoá, máy hết nóng); chạm lại là tự quay tiếp.
     * 0 = không bao giờ tự tạm dừng. Áp dụng cho cả quay thủ công lẫn quay tự động.
     */
    val captureIdleSec: StateFlow<Int> = _captureIdleSec

    fun setCaptureIdleSec(sec: Int) {
        prefs.edit().putInt(KEY_CAPTURE_IDLE_SEC, sec).apply()
        _captureIdleSec.value = sec
    }

    private val _remoteHostMute = MutableStateFlow(prefs.getBoolean(KEY_RC_HOST_MUTE, false))

    /** Bên xem muốn tắt loa máy bị điều khiển (chỉ bên xem nghe). Nhớ cho lần sau; mỗi phiên gửi lại cho máy kia. */
    val remoteHostMute: StateFlow<Boolean> = _remoteHostMute

    fun setRemoteHostMute(on: Boolean) {
        prefs.edit().putBoolean(KEY_RC_HOST_MUTE, on).apply()
        _remoteHostMute.value = on
    }

    private val _locationSharing = MutableStateFlow(prefs.getBoolean(KEY_LOC_SHARE, false))

    /** Công tắc chia sẻ vị trí. Được lưu để vẫn bật sau khi hệ thống tắt tiến trình rồi service tự dựng lại. */
    val locationSharing: StateFlow<Boolean> = _locationSharing

    fun setLocationSharing(on: Boolean) {
        prefs.edit().putBoolean(KEY_LOC_SHARE, on).apply()
        _locationSharing.value = on
    }

    private fun saveRemoteAllowed(next: Set<String>) {
        prefs.edit().putStringSet(KEY_RC_ALLOWED, HashSet(next)).apply()
        _remoteAllowed.value = next
    }

    fun update(transform: (AppSettings) -> AppSettings) {
        val next = transform(_settings.value)
        prefs.edit()
            .putString(KEY_NAME, next.deviceName)
            .putLong(KEY_QUOTA, next.quotaBytes)
            .putLong(KEY_PEER_QUOTA, next.perDeviceQuotaBytes)
            .putBoolean(KEY_APP_LOCK, next.appLock)
            .putBoolean(KEY_AUTO, next.autoConnect)
            .putBoolean(KEY_BG, next.backgroundService)
            .putBoolean(KEY_CONFIRM, next.confirmPairing)
            .putLong(KEY_BACKUP, next.lastBackupAt)
            .putString(KEY_RDV, next.rendezvousUrl)
            .putBoolean(KEY_DEL, next.autoDeleteSource)
            .putBoolean(KEY_WIFI_ONLY, next.wifiOnly)
            .putBoolean(KEY_THUMB_MOBILE, next.thumbsOnMobile)
            .apply()
        _settings.value = next
    }

    private fun load() = AppSettings(
        deviceName = prefs.getString(KEY_NAME, null) ?: Build.MODEL,
        quotaBytes = prefs.getLong(KEY_QUOTA, 0L),
        perDeviceQuotaBytes = prefs.getLong(KEY_PEER_QUOTA, 0L),
        appLock = prefs.getBoolean(KEY_APP_LOCK, false),
        autoConnect = prefs.getBoolean(KEY_AUTO, true),
        backgroundService = prefs.getBoolean(KEY_BG, false),
        confirmPairing = prefs.getBoolean(KEY_CONFIRM, true),
        lastBackupAt = prefs.getLong(KEY_BACKUP, 0L),
        rendezvousUrl = prefs.getString(KEY_RDV, "") ?: "",
        autoDeleteSource = prefs.getBoolean(KEY_DEL, false),
        wifiOnly = prefs.getBoolean(KEY_WIFI_ONLY, false),
        thumbsOnMobile = prefs.getBoolean(KEY_THUMB_MOBILE, false),
    )

    private val _btAssist = MutableStateFlow(prefs.getBoolean(KEY_BT_ASSIST, false))

    /** Owner opt-in: run a Bluetooth side link next to Wi-Fi during remote-control sessions (see BtAssist). Default off. */
    val btAssist: StateFlow<Boolean> = _btAssist

    fun setBtAssist(on: Boolean) {
        prefs.edit().putBoolean(KEY_BT_ASSIST, on).apply()
        _btAssist.value = on
    }

    private val _tcpAssist = MutableStateFlow(prefs.getBoolean(KEY_TCP_ASSIST, true))

    /**
     * Owner switch: run extra encrypted TCP side links (LAN, USB tethering, hotspot, Ethernet: one per network interface) next
     * to Wi-Fi during remote-control sessions (see TcpAssist). Default ON: no pairing and no permission needed.
     */
    val tcpAssist: StateFlow<Boolean> = _tcpAssist

    fun setTcpAssist(on: Boolean) {
        prefs.edit().putBoolean(KEY_TCP_ASSIST, on).apply()
        _tcpAssist.value = on
    }

    /** Bluetooth address that worked last time for the paired device [fp] (null = never connected). */
    fun btPeer(fp: String): String? = prefs.getString(KEY_BT_PEER_PREFIX + fp, null)

    fun setBtPeer(fp: String, mac: String) {
        if (btPeer(fp) != mac) prefs.edit().putString(KEY_BT_PEER_PREFIX + fp, mac).apply()
    }

    private companion object {
        const val KEY_BT_ASSIST = "bt_assist"
        const val KEY_TCP_ASSIST = "tcp_assist"
        const val KEY_BT_PEER_PREFIX = "bt_peer_"
        const val KEY_ID = "device_id"
        const val KEY_NAME = "device_name"
        const val KEY_QUOTA = "quota_bytes"
        const val KEY_PEER_QUOTA = "peer_quota_bytes"
        const val KEY_APP_LOCK = "app_lock"
        const val KEY_LOC_ALLOWED = "location_allowed"
        const val KEY_AUTO = "auto_connect"
        const val KEY_BG = "background_service"
        const val KEY_CONFIRM = "confirm_pairing"
        const val KEY_BACKUP = "last_backup_at"
        const val KEY_RDV = "rendezvous_url"
        const val KEY_DEL = "auto_delete_source"
        const val KEY_WIFI_ONLY = "wifi_only"
        const val KEY_THUMB_MOBILE = "thumbs_on_mobile"
        const val KEY_PORT = "server_port"
        const val KEY_RC_ALLOWED = "remote_allowed_fps"
        const val KEY_RC_QUALITY = "remote_quality"
        const val KEY_RC_AUDIO = "remote_audio"
        const val KEY_RC_BLUR = "remote_motion_blur"
        const val KEY_PRIV_TOUCH = "priv_touch"
        const val KEY_PRIV_SCREEN_OFF = "priv_screen_off"
        const val KEY_PRIV_TOUCH_LOCK = "priv_touch_lock"
        const val KEY_PRIV_AUTO_CAPTURE = "priv_auto_capture"
        const val KEY_CAPTURE_IDLE_SEC = "capture_idle_sec"
        const val DEFAULT_CAPTURE_IDLE_SEC = 60
        const val KEY_RC_HOST_MUTE = "remote_host_mute"
        const val KEY_LOC_SHARE = "location_sharing"
    }
}
