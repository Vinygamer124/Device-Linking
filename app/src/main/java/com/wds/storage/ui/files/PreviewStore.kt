package com.wds.storage.ui.files

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.media.MediaMetadataRetriever
import android.util.LruCache
import com.wds.storage.database.FileEntity
import com.wds.storage.transfer.TransferEngine
import com.wds.storage.ui.common.FileCategory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import kotlin.math.max

/**
 * Thumbnail và bản xem trước của tệp.
 *
 * Tệp lưu dạng container mã hóa nên muốn xem phải giải mã cả tệp về bộ nhớ đệm (cacheDir/preview);
 * thumbnail nhỏ (JPEG) giữ riêng ở cacheDir/thumbs nên lần sau không cần tải lại.
 * Cả hai nằm trong cacheDir: hệ thống có thể xóa khi thiếu bộ nhớ, và sẽ tự tạo lại khi cần.
 */
class PreviewStore(private val context: Context, private val engine: TransferEngine) {

    private val thumbDir = File(context.cacheDir, "thumbs")
    private val previewDir = File(context.cacheDir, "preview")
    private val memory = object : LruCache<String, Bitmap>(24 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }
    private val gate = Semaphore(2) // tối đa 2 thumbnail được tạo cùng lúc

    fun kindOf(file: FileEntity): FileCategory = FileCategory.of(file.mimeType)

    fun isMedia(file: FileEntity): Boolean = kindOf(file).let { it == FileCategory.IMAGE || it == FileCategory.VIDEO }

    /** Thumbnail đã có trong RAM (đồng bộ, dùng để khỏi nhấp nháy khi cuộn). */
    fun peek(fileId: String): Bitmap? = memory.get(fileId)

    /** Tệp quá lớn thì không tự tạo thumbnail (phải tải cả tệp về mới làm được). */
    fun withinAutoLimit(file: FileEntity): Boolean = when (kindOf(file)) {
        FileCategory.IMAGE -> file.size <= MAX_AUTO_IMAGE
        FileCategory.VIDEO -> file.size <= MAX_AUTO_VIDEO
        else -> false
    }

    /**
     * Lấy thumbnail. [allowNetwork] = false thì chỉ dùng thumbnail đã lưu hoặc tệp đã có trong máy này,
     * không tải từ thiết bị khác. [force] bỏ qua giới hạn kích thước (người dùng tự bấm).
     * Trả null nếu chưa thể tạo.
     */
    suspend fun thumbnail(file: FileEntity, allowNetwork: Boolean, force: Boolean = false): Bitmap? {
        memory.get(file.fileId)?.let { return it }
        return withContext(Dispatchers.IO) {
            val thumb = File(thumbDir, "${file.fileId}.jpg")
            if (thumb.exists()) {
                BitmapFactory.decodeFile(thumb.path)?.let { memory.put(file.fileId, it); return@withContext it }
            }
            if (!isMedia(file)) return@withContext null
            if (!force && !withinAutoLimit(file)) return@withContext null
            val cached = cachedFile(file)
            val remote = !cached.exists() && engine.sourceIsRemote(file)
            if (remote && !allowNetwork) return@withContext null

            gate.withPermit {
                val src = if (cached.exists()) cached else {
                    engine.fetchToFile(file.fileId, cached).exceptionOrNull()?.let { return@withPermit null }
                    trimPreviewCache(keep = cached)
                    cached
                }
                val bmp = when (kindOf(file)) {
                    FileCategory.IMAGE -> decodeImage(src, THUMB_PX)
                    else -> videoFrame(src)?.let { scaleDown(it, THUMB_PX) }
                } ?: return@withPermit null
                thumbDir.mkdirs()
                runCatching { FileOutputStream(thumb).use { bmp.compress(Bitmap.CompressFormat.JPEG, 82, it) } }
                memory.put(file.fileId, bmp)
                bmp
            }
        }
    }

    /** Giải mã tệp đầy đủ về bộ nhớ đệm để xem (ảnh phóng to, phát video). */
    suspend fun open(file: FileEntity, onProgress: (Float) -> Unit): Result<File> {
        val dest = cachedFile(file)
        if (dest.exists() && dest.length() > 0) return Result.success(dest)
        val r = engine.fetchToFile(file.fileId, dest) { done, total ->
            if (total > 0) onProgress((done.toFloat() / total).coerceIn(0f, 1f))
        }
        return r.map {
            withContext(Dispatchers.IO) { trimPreviewCache(keep = dest) }
            dest
        }
    }

    /** Ảnh đã giảm kích thước để vừa màn hình, tránh tràn RAM với ảnh lớn. */
    suspend fun decodeForScreen(file: File, maxSide: Int = 2048): Bitmap? =
        withContext(Dispatchers.IO) { decodeImage(file, maxSide) }

    /** Xóa mọi dấu vết xem trước của một tệp (khi tệp bị xóa). */
    fun evict(fileId: String) {
        memory.remove(fileId)
        File(thumbDir, "$fileId.jpg").delete()
        previewDir.listFiles()?.filter { it.name.startsWith("$fileId.") }?.forEach { it.delete() }
    }

    fun cachedFile(file: FileEntity): File {
        val ext = file.originalName.substringAfterLast('.', "").lowercase().filter { it.isLetterOrDigit() }.take(8)
        return File(previewDir, if (ext.isEmpty()) file.fileId else "${file.fileId}.$ext")
    }

    // ------------------------------------------------------------------ Nội bộ

    private fun trimPreviewCache(keep: File) {
        val files = previewDir.listFiles()?.filter { it.isFile && !it.name.endsWith(".part") } ?: return
        var total = files.sumOf { it.length() }
        for (f in files.sortedBy { it.lastModified() }) {
            if (total <= MAX_PREVIEW_CACHE) break
            if (f == keep) continue
            total -= f.length()
            f.delete()
        }
    }

    private fun decodeImage(file: File, maxSide: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (max(bounds.outWidth, bounds.outHeight) / (sample * 2) >= maxSide) sample *= 2
        val raw = BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample }) ?: return null
        val rotation = runCatching {
            when (ExifInterface(file.path).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
                ExifInterface.ORIENTATION_ROTATE_90 -> 90f
                ExifInterface.ORIENTATION_ROTATE_180 -> 180f
                ExifInterface.ORIENTATION_ROTATE_270 -> 270f
                else -> 0f
            }
        }.getOrDefault(0f)
        val rotated = if (rotation == 0f) raw else
            Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, Matrix().apply { postRotate(rotation) }, true)
        return scaleDown(rotated, maxSide)
    }

    private fun videoFrame(file: File): Bitmap? {
        val mmr = MediaMetadataRetriever()
        return try {
            mmr.setDataSource(file.path)
            mmr.getFrameAtTime(1_000_000, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                ?: mmr.getFrameAtTime(-1)
        } catch (e: Exception) {
            null
        } finally {
            runCatching { mmr.release() }
        }
    }

    private fun scaleDown(b: Bitmap, maxSide: Int): Bitmap {
        val m = max(b.width, b.height)
        if (m <= maxSide) return b
        val k = maxSide.toFloat() / m
        return Bitmap.createScaledBitmap(b, (b.width * k).toInt().coerceAtLeast(1), (b.height * k).toInt().coerceAtLeast(1), true)
    }

    private companion object {
        const val THUMB_PX = 320
        const val MAX_AUTO_IMAGE = 40L * 1024 * 1024
        const val MAX_AUTO_VIDEO = 48L * 1024 * 1024
        const val MAX_PREVIEW_CACHE = 400L * 1024 * 1024
    }
}
