package com.wds.storage.storage

import android.content.Context
import android.os.StatFs
import java.io.File

/**
 * Vùng lưu trữ riêng của app (filesDir): không hiển thị trong trình quản lý file thường
 * và được Android sandbox. Blob mã hóa sẽ nằm trong thư mục này (Giai đoạn 3-4).
 */
class LocalStorage(private val context: Context) {

    /** Thư mục chứa blob; tên file sẽ là UUID, không chứa tên gốc. */
    fun blobDir(): File = File(context.filesDir, "blobs").apply { mkdirs() }

    fun volumeFreeBytes(): Long = StatFs(context.filesDir.path).availableBytes

    /**
     * Dung lượng máy này cung cấp cho hệ thống.
     * quotaBytes <= 0: dùng toàn bộ phần trống. Ngược lại: giới hạn theo quota,
     * nhưng không vượt quá (đã dùng + còn trống thực tế).
     */
    fun offeredCapacity(quotaBytes: Long, usedLocally: Long): Long {
        val physical = usedLocally + volumeFreeBytes()
        return if (quotaBytes > 0) minOf(quotaBytes, physical) else physical
    }
}
