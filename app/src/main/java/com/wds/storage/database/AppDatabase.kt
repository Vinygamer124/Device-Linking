package com.wds.storage.database

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [DeviceEntity::class, FileEntity::class, TransferEntity::class, StoredBlobEntity::class, ReplicaEntity::class, MessageEntity::class],
    version = 7,
    exportSchema = false,
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun deviceDao(): DeviceDao
    abstract fun fileDao(): FileDao
    abstract fun transferDao(): TransferDao
    abstract fun blobDao(): BlobDao
    abstract fun replicaDao(): ReplicaDao
    abstract fun messageDao(): MessageDao

    companion object {
        /** Giai đoạn 2: thêm dấu vân tay; thiết bị thêm thủ công ở GĐ1 không có xác thực nên bị xóa. */
        private val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE devices ADD COLUMN fingerprint TEXT")
                db.execSQL("DELETE FROM devices WHERE isLocal = 0")
            }
        }

        /** Giai đoạn 3: thông tin blob của file, ngữ cảnh truyền, bảng blob lưu trên máy này. */
        private val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE files ADD COLUMN blobId TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE files ADD COLUMN blobSize INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE files ADD COLUMN blobSha256 TEXT")
                db.execSQL("ALTER TABLE transfers ADD COLUMN deviceId TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE transfers ADD COLUMN uri TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE transfers ADD COLUMN message TEXT")
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS stored_blobs (" +
                        "blobId TEXT NOT NULL, ownerFingerprint TEXT NOT NULL, size INTEGER NOT NULL, " +
                        "sha256 TEXT NOT NULL, complete INTEGER NOT NULL, createdAt INTEGER NOT NULL, " +
                        "PRIMARY KEY(blobId))"
                )
            }
        }

        /** Giai đoạn 4: bí mật sở hữu blob để khôi phục quyền truy cập sau khi mất danh tính thiết bị. */
        private val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE stored_blobs ADD COLUMN claimHash TEXT")
            }
        }

        /** Giai đoạn 5: nhiều bản sao mỗi file, ủy quyền ghi giữa các máy lưu trữ, sao chép/di chuyển. */
        private val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS file_replicas (fileId TEXT NOT NULL, deviceId TEXT NOT NULL, " +
                        "state TEXT NOT NULL, updatedAt INTEGER NOT NULL, PRIMARY KEY(fileId, deviceId))"
                )
                db.execSQL(
                    "INSERT OR IGNORE INTO file_replicas (fileId, deviceId, state, updatedAt) " +
                        "SELECT fileId, storageDeviceId, status, createdAt FROM files"
                )
                db.execSQL("ALTER TABLE stored_blobs ADD COLUMN delegateFingerprint TEXT")
                db.execSQL("ALTER TABLE transfers ADD COLUMN targetDeviceId TEXT NOT NULL DEFAULT ''")
            }
        }

        /** Giai đoạn 6: theo dõi pin của thiết bị đã ghép nối. */
        private val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE devices ADD COLUMN batteryPct INTEGER NOT NULL DEFAULT -1")
                db.execSQL("ALTER TABLE devices ADD COLUMN charging INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE devices ADD COLUMN batteryAt INTEGER NOT NULL DEFAULT 0")
            }
        }

        /** Nhắn tin giữa các máy đã ghép nối. */
        private val MIGRATION_6_7 = object : Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS messages (id TEXT NOT NULL, deviceId TEXT NOT NULL, " +
                        "outgoing INTEGER NOT NULL, body TEXT NOT NULL, ts INTEGER NOT NULL, " +
                        "state TEXT NOT NULL, isRead INTEGER NOT NULL, PRIMARY KEY(id))"
                )
            }
        }

        fun create(context: Context): AppDatabase =
            Room.databaseBuilder(context, AppDatabase::class.java, "wds.db")
                .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7)
                .build()
    }
}
