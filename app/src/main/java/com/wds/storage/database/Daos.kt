package com.wds.storage.database

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

data class DeviceUsage(val deviceId: String, val used: Long)

/** Dữ liệu đang nằm trên máy này, gom theo chủ sở hữu (dấu vân tay chứng chỉ). */
data class OwnerUsage(val ownerFingerprint: String, val blobs: Int, val bytes: Long)

@Dao
interface DeviceDao {
    @Query("SELECT * FROM devices ORDER BY isLocal DESC, name COLLATE NOCASE")
    fun observeAll(): Flow<List<DeviceEntity>>

    @Query("SELECT * FROM devices WHERE id = :id")
    suspend fun get(id: String): DeviceEntity?

    @Query("SELECT * FROM devices")
    suspend fun allOnce(): List<DeviceEntity>

    @Upsert
    suspend fun upsert(device: DeviceEntity)

    @Query("UPDATE devices SET isOnline = :online, lastSeen = :ts, speedBps = CASE WHEN :online THEN speedBps ELSE 0 END WHERE id = :id")
    suspend fun setOnline(id: String, online: Boolean, ts: Long)

    @Query("UPDATE devices SET speedBps = :bps WHERE id = :id")
    suspend fun setSpeed(id: String, bps: Long)

    @Query("SELECT * FROM devices WHERE isLocal = 0 AND fingerprint IS NOT NULL")
    suspend fun remotes(): List<DeviceEntity>

    @Query("UPDATE devices SET isOnline = 0, speedBps = 0 WHERE isLocal = 0")
    suspend fun setAllRemoteOffline()

    @Query("DELETE FROM devices WHERE id = :id AND isLocal = 0")
    suspend fun delete(id: String)

    @Query("DELETE FROM devices WHERE isLocal = 0")
    suspend fun deleteAllRemote()

    @Query("SELECT COUNT(*) FROM devices WHERE isLocal = 0 AND fingerprint = :fp")
    suspend fun countByFingerprint(fp: String): Int

    @Query("SELECT * FROM devices WHERE isLocal = 0 AND fingerprint = :fp LIMIT 1")
    suspend fun getByFingerprint(fp: String): DeviceEntity?

    @Query("UPDATE devices SET host = :host, port = :port WHERE id = :id")
    suspend fun updateEndpoint(id: String, host: String, port: Int)

    @Query("UPDATE devices SET isOnline = 1, totalBytes = :total, freeBytes = :free, lastSeen = :ts WHERE id = :id")
    suspend fun updateStatus(id: String, total: Long, free: Long, ts: Long)

    @Query("UPDATE devices SET batteryPct = :pct, charging = :charging, batteryAt = :ts WHERE id = :id")
    suspend fun updateBattery(id: String, pct: Int, charging: Boolean, ts: Long)
}

@Dao
interface FileDao {
    @Query("SELECT * FROM files WHERE originalName LIKE '%' || :query || '%' ESCAPE '\\' ORDER BY createdAt DESC")
    fun search(query: String): Flow<List<FileEntity>>

    @Query("SELECT * FROM files WHERE fileId = :id")
    suspend fun get(id: String): FileEntity?

    @Query("SELECT r.deviceId AS deviceId, COALESCE(SUM(f.blobSize), 0) AS used FROM file_replicas r JOIN files f ON f.fileId = r.fileId WHERE r.state = 'STORED' GROUP BY r.deviceId")
    fun observeUsage(): Flow<List<DeviceUsage>>

    @Query("SELECT COALESCE(SUM(f.blobSize), 0) FROM file_replicas r JOIN files f ON f.fileId = r.fileId WHERE r.state = 'STORED' AND r.deviceId = :deviceId")
    suspend fun usedOn(deviceId: String): Long

    @Upsert
    suspend fun upsert(file: FileEntity)

    @Query("DELETE FROM files WHERE fileId = :id")
    suspend fun delete(id: String)

    @Query("SELECT * FROM files")
    suspend fun all(): List<FileEntity>

    /** Tệp đã tải lên xong, mới nhất trước (cho hộp chọn tệp của hệ thống). */
    @Query("SELECT * FROM files WHERE status = 'STORED' ORDER BY createdAt DESC")
    suspend fun stored(): List<FileEntity>

    @Query("SELECT COUNT(*) FROM files WHERE status = 'STORED' AND encryptionInfo LIKE '%aes-256-gcm%'")
    fun observeEncryptedCount(): Flow<Int>

    @Query("SELECT COUNT(*) FROM files WHERE status = 'STORED' AND createdAt > :ts AND encryptionInfo LIKE '%aes-256-gcm%'")
    fun observeEncryptedAfter(ts: Long): Flow<Int>
}

@Dao
interface TransferDao {
    @Query("SELECT * FROM transfers ORDER BY createdAt DESC")
    fun observeAll(): Flow<List<TransferEntity>>

    @Query("SELECT * FROM transfers WHERE id = :id")
    suspend fun get(id: String): TransferEntity?

    @Query("SELECT * FROM transfers WHERE state IN ('RUNNING', 'QUEUED', 'WAITING')")
    suspend fun unfinished(): List<TransferEntity>

    @Query("SELECT * FROM transfers WHERE state = 'WAITING'")
    suspend fun waiting(): List<TransferEntity>

    @Query("UPDATE transfers SET state = 'WAITING', message = :message, speedBps = 0, updatedAt = :ts WHERE id = :id AND state IN ('RUNNING', 'QUEUED')")
    suspend fun wait(id: String, message: String, ts: Long)

    @Query("SELECT id FROM transfers WHERE fileId = :fileId")
    suspend fun idsForFile(fileId: String): List<String>

    @Upsert
    suspend fun upsert(transfer: TransferEntity)

    @Query(
        "UPDATE transfers SET state = :state, updatedAt = :ts, " +
            "speedBps = CASE WHEN :state = 'RUNNING' THEN speedBps ELSE 0 END, " +
            "message = CASE WHEN :state IN ('QUEUED', 'RUNNING') THEN NULL ELSE message END WHERE id = :id"
    )
    suspend fun setState(id: String, state: String, ts: Long)

    @Query("UPDATE transfers SET deviceId = :deviceId WHERE id = :id")
    suspend fun setDevice(id: String, deviceId: String)

    @Query("UPDATE transfers SET transferredBytes = :bytes, speedBps = :bps, updatedAt = :ts WHERE id = :id")
    suspend fun updateProgress(id: String, bytes: Long, bps: Long, ts: Long)

    /** Chỉ chuyển sang FAILED/COMPLETED khi vẫn đang chạy, để không ghi đè PAUSED/CANCELED do người dùng. */
    @Query("UPDATE transfers SET state = 'FAILED', message = :message, speedBps = 0, updatedAt = :ts WHERE id = :id AND state IN ('RUNNING', 'QUEUED', 'WAITING')")
    suspend fun fail(id: String, message: String, ts: Long)

    @Query("UPDATE transfers SET state = 'COMPLETED', transferredBytes = :bytes, speedBps = 0, message = NULL, updatedAt = :ts WHERE id = :id AND state = 'RUNNING'")
    suspend fun complete(id: String, bytes: Long, ts: Long)

    @Query("UPDATE transfers SET message = :message WHERE id = :id")
    suspend fun setMessage(id: String, message: String)

    @Query("DELETE FROM transfers WHERE state IN ('COMPLETED', 'FAILED', 'CANCELED')")
    suspend fun clearFinished()

    @Query("DELETE FROM transfers WHERE fileId = :fileId")
    suspend fun deleteForFile(fileId: String)
}

@Dao
interface BlobDao {
    @Query("SELECT * FROM stored_blobs WHERE blobId = :id")
    suspend fun get(id: String): StoredBlobEntity?

    @Upsert
    suspend fun upsert(blob: StoredBlobEntity)

    @Query("DELETE FROM stored_blobs WHERE blobId = :id")
    suspend fun delete(id: String)

    /** Tổng dung lượng đã giữ chỗ (gồm blob đang nhận dở). */
    @Query("SELECT COALESCE(SUM(size), 0) FROM stored_blobs")
    suspend fun totalReserved(): Long

    @Query("SELECT COALESCE(SUM(size), 0) FROM stored_blobs WHERE ownerFingerprint = :fp")
    suspend fun reservedBy(fp: String): Long

    @Query("SELECT * FROM stored_blobs WHERE complete = 0")
    suspend fun incomplete(): List<StoredBlobEntity>

    @Query("SELECT ownerFingerprint, COUNT(*) AS blobs, COALESCE(SUM(size), 0) AS bytes FROM stored_blobs GROUP BY ownerFingerprint")
    fun observeOwnerUsage(): Flow<List<OwnerUsage>>

    @Query("SELECT * FROM stored_blobs WHERE ownerFingerprint = :fp")
    suspend fun byOwner(fp: String): List<StoredBlobEntity>

    @Query("UPDATE stored_blobs SET ownerFingerprint = :to WHERE ownerFingerprint = :from")
    suspend fun reassignOwner(from: String, to: String)

    @Query("UPDATE stored_blobs SET delegateFingerprint = :to WHERE delegateFingerprint = :from")
    suspend fun reassignDelegate(from: String, to: String)
}

@Dao
interface ReplicaDao {
    @Query("SELECT * FROM file_replicas")
    fun observeAll(): Flow<List<ReplicaEntity>>

    @Query("SELECT * FROM file_replicas")
    suspend fun all(): List<ReplicaEntity>

    @Query("SELECT * FROM file_replicas WHERE fileId = :fileId")
    suspend fun forFile(fileId: String): List<ReplicaEntity>

    @Upsert
    suspend fun upsert(replica: ReplicaEntity)

    @Query("DELETE FROM file_replicas WHERE fileId = :fileId AND deviceId = :deviceId")
    suspend fun delete(fileId: String, deviceId: String)

    @Query("DELETE FROM file_replicas WHERE fileId = :fileId")
    suspend fun deleteForFile(fileId: String)

    @Query("UPDATE file_replicas SET state = :state, updatedAt = :ts WHERE fileId = :fileId AND deviceId = :deviceId")
    suspend fun setState(fileId: String, deviceId: String, state: String, ts: Long)
}

data class UnreadCount(val deviceId: String, val n: Int)

@Dao
interface MessageDao {
    @Query("SELECT * FROM messages WHERE deviceId = :deviceId ORDER BY ts ASC")
    fun observe(deviceId: String): Flow<List<MessageEntity>>

    /** true nếu thêm mới; false nếu id đã có (tin gửi lại). */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(m: MessageEntity): Long

    @Query("SELECT * FROM messages WHERE id = :id")
    suspend fun get(id: String): MessageEntity?

    @Query("UPDATE messages SET state = :state WHERE id = :id")
    suspend fun setState(id: String, state: String)

    @Query("SELECT * FROM messages WHERE outgoing = 1 AND state = 'PENDING' AND deviceId = :deviceId ORDER BY ts ASC")
    suspend fun pendingFor(deviceId: String): List<MessageEntity>

    @Query("UPDATE messages SET isRead = 1 WHERE deviceId = :deviceId AND isRead = 0")
    suspend fun markRead(deviceId: String)

    @Query("SELECT deviceId, COUNT(*) AS n FROM messages WHERE isRead = 0 GROUP BY deviceId")
    fun observeUnread(): Flow<List<UnreadCount>>

    @Query("DELETE FROM messages WHERE deviceId = :deviceId")
    suspend fun clear(deviceId: String)

    @Query("DELETE FROM messages")
    suspend fun clearAll()

    @Query("DELETE FROM messages WHERE id = :id")
    suspend fun delete(id: String)
}
