package com.wds.storage.device

import com.wds.storage.R
import com.wds.storage.Loc
import com.wds.storage.database.DeviceDao
import com.wds.storage.database.DeviceEntity
import com.wds.storage.database.BlobDao
import com.wds.storage.discovery.DiscoveredDevice
import com.wds.storage.rendezvous.PeerDialer
import com.wds.storage.network.jsonOf
import com.wds.storage.storage.LocalStorage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext

/** Trạng thái màn hình của một máy khác: [mode] 0 = sáng, 1 = tắt bình thường, 2 = đang tắt từ xa; [canOn]/[canOff] = máy này có quyền bật/tắt. */
data class ScreenInfo(val mode: Int, val canOn: Boolean, val canOff: Boolean)

class DeviceRepository(
    private val deviceDao: DeviceDao,
    private val blobDao: BlobDao,
    private val storage: LocalStorage,
    private val settings: SettingsStore,
    private val dialer: PeerDialer,
    private val messageDao: com.wds.storage.database.MessageDao,
) {
    val devices: Flow<List<DeviceEntity>> = deviceDao.observeAll()

    /** Trạng thái màn hình mới nhất của từng máy (id → thông tin), lấy từ câu trả lời "status"; chỉ giữ trong bộ nhớ. */
    val screens = MutableStateFlow<Map<String, ScreenInfo>>(emptyMap())

    /** Cổng TLS của máy này (AppContainer đặt sau khi máy chủ chạy), gửi kèm khi hỏi trạng thái để máy kia biết đường gọi lại. */
    @Volatile var ownPort: Int = 0

    /** Thiết bị đang được kiểm tra: chặn việc hai máy cùng "gọi lại" nhau vô tận. */
    private val probing: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()

    /** Đọc pin máy này: (phần trăm 0..100 hoặc -1 nếu không đọc được, đang sạc). AppContainer đặt hàm đọc thật. */
    @Volatile var batteryReader: () -> Pair<Int, Boolean> = { -1 to false }

    fun localBattery(): Pair<Int, Boolean> = runCatching { batteryReader() }.getOrDefault(-1 to false)

    /** (tổng cung cấp, còn trống) của máy này. */
    suspend fun localStatus(): Pair<Long, Long> {
        // Đã dùng = mọi blob đang giữ chỗ trên máy này, bất kể của ai.
        val used = blobDao.totalReserved()
        val capacity = storage.offeredCapacity(settings.settings.value.quotaBytes, used)
        return capacity to (capacity - used).coerceAtLeast(0)
    }

    /** Cập nhật bản ghi của chính máy này (tên, dung lượng cung cấp). */
    suspend fun refreshLocal() {
        val id = settings.deviceId
        val (capacity, free) = localStatus()
        val now = System.currentTimeMillis()
        deviceDao.upsert(
            DeviceEntity(
                id = id,
                name = settings.settings.value.deviceName,
                isLocal = true,
                host = null,
                port = 0,
                isOnline = true,
                totalBytes = capacity,
                freeBytes = free,
                speedBps = 0,
                lastSeen = now,
                pairedAt = deviceDao.get(id)?.pairedAt ?: now,
            )
        )
    }

    /** Lưu thiết bị sau khi ghép nối thành công (ghi đè nếu ghép lại). */
    suspend fun addPaired(id: String, name: String, fingerprint: String, host: String?, port: Int) {
        val existing = deviceDao.get(id)
        // Cùng thiết bị (cùng id) nhưng danh tính đổi (nâng cấp lên Iroh): chuyển quyền sở hữu blob đã lưu sang khóa mới.
        val old = existing?.fingerprint
        if (old != null && old != fingerprint) {
            blobDao.reassignOwner(old, fingerprint)
            blobDao.reassignDelegate(old, fingerprint)
        }
        deviceDao.upsert(
            DeviceEntity(
                id = id,
                name = name,
                isLocal = false,
                host = host,
                port = port.coerceIn(0, 65535),
                isOnline = false,
                totalBytes = existing?.totalBytes,
                freeBytes = existing?.freeBytes,
                speedBps = 0,
                lastSeen = existing?.lastSeen ?: 0,
                pairedAt = System.currentTimeMillis(),
                fingerprint = fingerprint,
                batteryPct = existing?.batteryPct ?: -1,
                charging = existing?.charging ?: false,
                batteryAt = existing?.batteryAt ?: 0,
            )
        )
    }

    /** Server dùng để quyết định có phục vụ yêu cầu hay không. */
    suspend fun isPaired(fingerprint: String): Boolean = deviceDao.countByFingerprint(fingerprint) > 0

    /**
     * Kết nối TLS có pinning tới thiết bị và hỏi trạng thái dung lượng.
     * Thành công: online + cập nhật dung lượng thật. Thất bại: offline.
     */
    suspend fun refreshStatus(id: String, markOffline: Boolean = true): Boolean {
        val d = deviceDao.get(id) ?: return false
        val fp = d.fingerprint
        if (d.isLocal || fp == null) return false
        probing.add(id)
        val ok = try {
            dialer.connect(d).use { conn ->
                withContext(Dispatchers.IO) {
                    conn.send(jsonOf("t" to "status", "port" to ownPort))
                    val r = conn.receive()
                    if (r.optString("t") == "status") {
                        val now = System.currentTimeMillis()
                        deviceDao.updateStatus(id, r.getLong("total"), r.getLong("free"), now)
                        // Máy cũ chưa gửi pin: giữ nguyên giá trị đã có thay vì ghi đè bằng -1.
                        if (r.has("battery")) {
                            deviceDao.updateBattery(id, r.getInt("battery").coerceIn(-1, 100), r.optBoolean("charging", false), now)
                        }
                        // Máy cũ chưa báo màn hình: bỏ mục cũ để thẻ thiết bị ẩn hàng "Màn hình".
                        if (r.has("scr")) {
                            val info = ScreenInfo(r.optInt("scr", 0).coerceIn(0, 2), r.optBoolean("scrOn", false), r.optBoolean("scrOff", false))
                            screens.update { it + (id to info) }
                        } else {
                            screens.update { it - id }
                        }
                        true
                    } else {
                        false
                    }
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            false
        } finally {
            probing.remove(id)
        }
        // markOffline = false: người gọi muốn thử lại vài lần trước khi kết luận thiết bị offline.
        if (!ok && markOffline) deviceDao.setOnline(id, false, System.currentTimeMillis())
        return ok
    }

    /**
     * Một máy đã ghép nối vừa tự kết nối tới đây (đã qua TLS tương hỗ), tức là nó đang bật và ta biết nó ở đâu.
     * Hữu ích khi mDNS chỉ chạy một chiều: máy kia thấy ta nhưng ta không thấy nó.
     *  - Nó báo cổng của nó: cập nhật địa chỉ (IP lấy từ chính kết nối, không tin gì ngoài IP đó).
     *  - Ta đang coi nó offline: gọi ngược lại ngay thay vì chờ chu kỳ thử lại.
     */
    suspend fun onInbound(fingerprint: String, host: String?, port: Int) {
        try {
            val d = deviceDao.getByFingerprint(fingerprint) ?: return
            if (host != null && port in 1..65535 && (d.host != host || d.port != port)) {
                deviceDao.updateEndpoint(d.id, host, port)
            }
            if (!d.isOnline && d.id !in probing) refreshStatus(d.id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Chỉ là tối ưu: lỗi ở đây không được làm hỏng yêu cầu đang phục vụ.
        }
    }

    /**
     * Bật/tắt màn hình máy [id] ngay từ thẻ thiết bị (yêu cầu nhẹ, không mở phiên điều khiển).
     * Trả null nếu xong, hoặc lời giải thích ngắn cho người dùng.
     */
    suspend fun setScreen(id: String, off: Boolean): String? {
        val d = deviceDao.get(id) ?: return Loc.t(R.string.this_device_wasn_t_found)
        if (d.isLocal || d.fingerprint == null) return Loc.t(R.string.doesn_t_apply_to_this_device)
        return try {
            dialer.connect(d).use { conn ->
                withContext(Dispatchers.IO) {
                    conn.send(jsonOf("t" to "screen_set", "off" to off))
                    val r = conn.receive()
                    when {
                        r.optString("t") == "screen_state" && r.optBoolean("ok") -> {
                            val mode = r.optInt("scr", if (off) 2 else 0).coerceIn(0, 2)
                            screens.update { m -> m[id]?.let { m + (id to it.copy(mode = mode)) } ?: m }
                            null
                        }
                        r.optString("t") == "screen_state" -> when (r.optString("reason")) {
                            "notifications_off" -> Loc.t(R.string.other_device_notifications_off)
                            "not_allowed" -> Loc.t(R.string.the_other_device_hasn_t_allowed)
                            "no_accessibility" -> Loc.t(R.string.the_other_device_hasn_t_enabled)
                            "not_enabled" -> Loc.t(R.string.the_other_device_hasn_t_enabled_2)
                            "no_shizuku" -> Loc.t(R.string.shizuku_isn_t_running_on_the)
                            else -> Loc.t(R.string.the_other_device_can_t_change)
                        }
                        else -> Loc.t(R.string.the_other_device_hasn_t_updated)
                    }
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Loc.t(R.string.couldn_t_connect_to_the_other)
        }
    }

    /** Làm máy [id] reo chuông. Trả null nếu xong, hoặc lời giải thích ngắn. */
    suspend fun ring(id: String): String? {
        val d = deviceDao.get(id) ?: return Loc.t(R.string.this_device_wasn_t_found)
        return try {
            dialer.connect(d).use { conn ->
                withContext(Dispatchers.IO) {
                    conn.send(jsonOf("t" to "ring"))
                    when (conn.receive().optString("t")) {
                        "ring_ok" -> Loc.t(R.string.ring_sent)
                        "ring_off" -> Loc.t(R.string.other_device_notifications_off)
                        else -> Loc.t(R.string.the_other_device_hasn_t_updated)
                    }
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Loc.t(R.string.couldn_t_connect_to_the_other)
        }
    }

    suspend fun disconnect(id: String) = deviceDao.setOnline(id, false, System.currentTimeMillis())

    /** Xóa khỏi danh sách; từ lúc này máy này không còn phục vụ yêu cầu từ chứng chỉ đó. */
    suspend fun remove(id: String) {
        // Gỡ ghép nối cũng thu hồi quyền điều khiển từ xa của thiết bị đó.
        deviceDao.get(id)?.fingerprint?.let {
            settings.setRemoteAllowed(it, false)
            settings.setFsAllowed(it, false)
            settings.setLocationAllowed(it, false)
        }
        messageDao.clear(id)
        deviceDao.delete(id)
    }

    suspend fun removeAllRemote() {
        settings.clearRemoteAllowed()
        settings.clearLocationAllowed()
        messageDao.clearAll()
        deviceDao.deleteAllRemote()
    }

    /** Tên thiết bị đã ghép nối theo dấu vân tay chứng chỉ (null nếu không có). */
    suspend fun nameOf(fingerprint: String): String? = deviceDao.getByFingerprint(fingerprint)?.name

    /** Cập nhật địa chỉ thiết bị đã ghép nối khi NSD thấy nó, và tự kết nối nếu được bật. */
    suspend fun onDiscovered(found: List<DiscoveredDevice>, autoConnect: Boolean) {
        for (f in found) {
            val known = deviceDao.get(f.id) ?: continue
            if (known.isLocal || known.fingerprint == null) continue
            val changed = known.host != f.host || known.port != f.port
            if (changed) deviceDao.updateEndpoint(f.id, f.host, f.port)
            if (autoConnect && (changed || !known.isOnline)) refreshStatus(f.id)
        }
    }
}
