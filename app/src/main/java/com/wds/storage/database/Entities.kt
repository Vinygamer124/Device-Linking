package com.wds.storage.database

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey

/** Thiết bị trong hệ thống (kể cả chính máy này, isLocal = true). */
@Entity(tableName = "devices")
data class DeviceEntity(
    @PrimaryKey val id: String,
    val name: String,
    val isLocal: Boolean,
    val host: String?,
    val port: Int,
    val isOnline: Boolean,
    /** Dung lượng cung cấp; null = chưa biết (chưa kết nối lần nào). */
    val totalBytes: Long?,
    val freeBytes: Long?,
    val speedBps: Long,
    val lastSeen: Long,
    val pairedAt: Long,
    /** SHA-256 (hex) chứng chỉ TLS của thiết bị đã ghép nối; null với máy này. */
    val fingerprint: String? = null,
    /** Pin của thiết bị (%), -1 = chưa biết. Cập nhật mỗi lần hỏi trạng thái. */
    @ColumnInfo(defaultValue = "-1") val batteryPct: Int = -1,
    @ColumnInfo(defaultValue = "0") val charging: Boolean = false,
    /** Thời điểm đọc pin gần nhất (ms), 0 = chưa có. */
    @ColumnInfo(defaultValue = "0") val batteryAt: Long = 0,
)

/**
 * Metadata mỗi file, nằm ở máy chủ sở hữu (owner). Máy lưu trữ chỉ giữ blob mờ, không biết tên gốc.
 * size/sha256 là của dữ liệu gốc (plaintext); blobSize/blobSha256 là của container đã lưu.
 */
@Entity(tableName = "files")
data class FileEntity(
    @PrimaryKey val fileId: String,
    val originalName: String,
    val size: Long,
    val mimeType: String,
    val sha256: String?,
    val createdAt: Long,
    val storageDeviceId: String,
    val status: String,
    /** JSON mô tả codec: {"v":1,"cipher":"none"}. Giai đoạn 4 thêm DEK đã bọc, nonce prefix, cỡ đoạn. */
    val encryptionInfo: String?,
    @ColumnInfo(defaultValue = "''") val blobId: String = "",
    @ColumnInfo(defaultValue = "0") val blobSize: Long = 0,
    val blobSha256: String? = null,
)

@Entity(tableName = "transfers")
data class TransferEntity(
    @PrimaryKey val id: String,
    val fileId: String,
    val displayName: String,
    val direction: String,
    val state: String,
    /** Tính theo byte của container (blob), không phải plaintext. */
    val totalBytes: Long,
    val transferredBytes: Long,
    val speedBps: Long,
    val createdAt: Long,
    val updatedAt: Long,
    /** Thiết bị đích (upload) hoặc nguồn (download). */
    @ColumnInfo(defaultValue = "''") val deviceId: String = "",
    /** Upload: Uri nguồn. Download: Uri đích. */
    @ColumnInfo(defaultValue = "''") val uri: String = "",
    /** Sao chép/di chuyển: thiết bị đích (deviceId là thiết bị nguồn). */
    @ColumnInfo(defaultValue = "''") val targetDeviceId: String = "",
    val message: String? = null,
)

/**
 * Blob đang được lưu trên máy này (của bất kỳ owner nào, kể cả máy này).
 * Tên file trên đĩa là blobId ngẫu nhiên; không có tên gốc nào được lưu cạnh dữ liệu.
 * size được giữ chỗ ngay khi bắt đầu nhận.
 */
@Entity(tableName = "stored_blobs")
data class StoredBlobEntity(
    @PrimaryKey val blobId: String,
    /** Dấu vân tay chứng chỉ của owner: chỉ owner đọc/ghi/xóa được blob này. */
    val ownerFingerprint: String,
    val size: Long,
    val sha256: String,
    val complete: Boolean,
    val createdAt: Long,
    /** SHA-256 (hex) của bí mật sở hữu; ai chứng minh được bí mật này có thể nhận lại quyền sở hữu blob. */
    val claimHash: String? = null,
    /** Thiết bị lưu trữ khác được owner ủy quyền ghi blob này (chuyển trực tiếp giữa hai máy lưu trữ). */
    val delegateFingerprint: String? = null,
)

object FileStatus {
    const val STORED = "STORED"
    const val PENDING = "PENDING"
    const val MISSING = "MISSING"
}

object TransferDirection {
    const val UPLOAD = "UPLOAD"
    const val DOWNLOAD = "DOWNLOAD"
    const val COPY = "COPY"
    const val MOVE = "MOVE"
}

object TransferState {
    const val QUEUED = "QUEUED"
    const val RUNNING = "RUNNING"
    const val PAUSED = "PAUSED"
    const val COMPLETED = "COMPLETED"
    const val FAILED = "FAILED"
    const val CANCELED = "CANCELED"

    /** Mất kết nối tới thiết bị/mạng: tự chạy lại khi thiết bị online trở lại (tối đa 24 giờ kể từ lúc tạo). */
    const val WAITING = "WAITING"

    val terminal = setOf(COMPLETED, FAILED, CANCELED)
}

/** Một bản sao của file trên một thiết bị. FileEntity.storageDeviceId là bản sao chính (ưu tiên khi tải xuống). */
@Entity(tableName = "file_replicas", primaryKeys = ["fileId", "deviceId"])
data class ReplicaEntity(
    val fileId: String,
    val deviceId: String,
    val state: String,
    val updatedAt: Long,
)

object ReplicaState {
    const val STORED = "STORED"
    const val PENDING = "PENDING"
    const val MISSING = "MISSING"
}

/**
 * Tin nhắn giữa máy này và một thiết bị đã ghép nối. [deviceId] luôn là máy KIA (dù gửi hay nhận).
 * [id] do máy gửi tạo (UUID) nên máy nhận lưu trùng thì bỏ qua, không hiện hai lần khi gửi lại.
 */
@Entity(tableName = "messages")
data class MessageEntity(
    @PrimaryKey val id: String,
    val deviceId: String,
    val outgoing: Boolean,
    val body: String,
    val ts: Long,
    /** [MessageState]. */
    val state: String,
    /** Tin đến: đã mở xem chưa. Tin đi luôn true. */
    val isRead: Boolean,
)

object MessageState {
    /** Tin đi chưa gửi được (máy kia offline): tự gửi lại khi máy kia online. */
    const val PENDING = "PENDING"
    const val SENT = "SENT"
    const val FAILED = "FAILED"
    const val RECEIVED = "RECEIVED"
}
