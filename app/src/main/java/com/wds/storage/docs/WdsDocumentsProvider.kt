package com.wds.storage.docs

import com.wds.storage.Loc
import android.database.Cursor
import android.database.MatrixCursor
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract.Document
import android.provider.DocumentsContract.Root
import android.provider.DocumentsProvider
import com.wds.storage.AppContainer
import com.wds.storage.R
import com.wds.storage.WdsApplication
import com.wds.storage.database.FileEntity
import com.wds.storage.database.FileStatus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import java.io.FileNotFoundException

/**
 * Đưa kho tệp của Device Linking vào hộp chọn tệp của Android (Storage Access Framework). Ở bất kỳ app nào có nút
 * tải lên / đính kèm (trình duyệt, Zalo, Messenger, Drive...), mở hộp chọn tệp → chọn "Device Linking" ở danh sách bên trái
 * → chọn máy đang lưu tệp → chọn tệp. App kia nhận được tệp như một tệp bình thường.
 *
 * Cấu trúc: gốc → mỗi thiết bị đang lưu tệp là một thư mục → các tệp của thiết bị đó (bản lưu chính).
 * Tệp được giải mã về bộ nhớ đệm (dùng chung với phần xem trước) rồi mới mở, nên tệp lớn cần chờ tải xong và máy lưu
 * phải đang online. Chỉ cho ĐỌC: không có chuyện app khác ghi/xoá tệp trong kho.
 */
class WdsDocumentsProvider : DocumentsProvider() {

    // ContentProvider được tạo TRƯỚC Application.onCreate nên chỉ lấy container khi có truy vấn thật.
    private val container: AppContainer
        get() = (context!!.applicationContext as WdsApplication).container

    override fun onCreate(): Boolean = true

    override fun queryRoots(projection: Array<out String>?): Cursor {
        val c = MatrixCursor(projection ?: DEFAULT_ROOT_PROJECTION)
        c.newRow()
            .add(Root.COLUMN_ROOT_ID, ROOT_ID)
            .add(Root.COLUMN_FLAGS, Root.FLAG_SUPPORTS_SEARCH)
            .add(Root.COLUMN_TITLE, "Device Linking")
            .add(Root.COLUMN_SUMMARY, Loc.t(R.string.files_on_paired_devices))
            .add(Root.COLUMN_DOCUMENT_ID, DOC_ROOT)
            .add(Root.COLUMN_MIME_TYPES, "*/*")
            .add(Root.COLUMN_ICON, R.mipmap.ic_launcher_blue)
        return c
    }

    override fun queryDocument(documentId: String, projection: Array<out String>?): Cursor {
        val c = MatrixCursor(projection ?: DEFAULT_DOC_PROJECTION)
        when {
            documentId == DOC_ROOT -> addDir(c, DOC_ROOT, "Device Linking")
            documentId.startsWith(DEV_PREFIX) -> {
                val id = documentId.removePrefix(DEV_PREFIX)
                val d = runBlocking(Dispatchers.IO) { container.db.deviceDao().get(id) }
                    ?: throw FileNotFoundException(Loc.t(R.string.no_such_device))
                addDir(c, documentId, deviceLabel(d.name, d.isLocal))
            }
            documentId.startsWith(FILE_PREFIX) -> {
                val f = runBlocking(Dispatchers.IO) { container.fileDao.get(documentId.removePrefix(FILE_PREFIX)) }
                    ?: throw FileNotFoundException(Loc.t(R.string.no_such_file))
                addFile(c, f)
            }
            else -> throw FileNotFoundException(documentId)
        }
        return c
    }

    override fun queryChildDocuments(parentDocumentId: String, projection: Array<out String>?, sortOrder: String?): Cursor {
        if (com.wds.storage.security.AppLock.isLocked(context!!)) throw FileNotFoundException(Loc.t(R.string.app_locked_open_first))
        val c = MatrixCursor(projection ?: DEFAULT_DOC_PROJECTION)
        val stored = runBlocking(Dispatchers.IO) { container.fileDao.stored() }
        when {
            parentDocumentId == DOC_ROOT -> {
                val names = runBlocking(Dispatchers.IO) { container.db.deviceDao().allOnce() }.associateBy { it.id }
                for (devId in stored.map { it.storageDeviceId }.distinct()) {
                    val d = names[devId]
                    addDir(c, DEV_PREFIX + devId, deviceLabel(d?.name ?: Loc.t(R.string.device_removed), d?.isLocal == true))
                }
            }
            parentDocumentId.startsWith(DEV_PREFIX) -> {
                val devId = parentDocumentId.removePrefix(DEV_PREFIX)
                stored.filter { it.storageDeviceId == devId }.forEach { addFile(c, it) }
            }
            else -> throw FileNotFoundException(parentDocumentId)
        }
        return c
    }

    override fun querySearchDocuments(rootId: String, query: String, projection: Array<out String>?): Cursor {
        if (com.wds.storage.security.AppLock.isLocked(context!!)) throw FileNotFoundException(Loc.t(R.string.app_locked_open_first))
        val c = MatrixCursor(projection ?: DEFAULT_DOC_PROJECTION)
        // FileDao.search dùng LIKE ... ESCAPE '\': thoát các ký tự đặc biệt để người dùng gõ % hay _ vẫn tìm đúng chữ đó.
        val q = query.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_")
        val hits = runBlocking(Dispatchers.IO) { container.fileDao.search(q).first() }
        hits.filter { it.status == FileStatus.STORED }.take(MAX_SEARCH).forEach { addFile(c, it) }
        return c
    }

    override fun isChildDocument(parentDocumentId: String, documentId: String): Boolean = when {
        parentDocumentId == DOC_ROOT -> documentId != DOC_ROOT
        parentDocumentId.startsWith(DEV_PREFIX) && documentId.startsWith(FILE_PREFIX) -> {
            val f = runBlocking(Dispatchers.IO) { container.fileDao.get(documentId.removePrefix(FILE_PREFIX)) }
            f != null && DEV_PREFIX + f.storageDeviceId == parentDocumentId
        }
        else -> false
    }

    override fun openDocument(documentId: String, mode: String, signal: CancellationSignal?): ParcelFileDescriptor {
        if (com.wds.storage.security.AppLock.isLocked(context!!)) throw FileNotFoundException(Loc.t(R.string.app_locked_open_first))
        // Chỉ đọc: kho tệp là của chủ máy, app khác không được sửa hay ghi đè.
        if (mode.any { it == 'w' || it == 'a' }) throw SecurityException(Loc.t(R.string.the_device_linking_file_store_is))
        if (!documentId.startsWith(FILE_PREFIX)) throw FileNotFoundException(Loc.t(R.string.this_is_a_folder))
        val c = container
        val file = runBlocking(Dispatchers.IO) { c.fileDao.get(documentId.removePrefix(FILE_PREFIX)) }
            ?: throw FileNotFoundException(Loc.t(R.string.no_such_file))
        if (file.status != FileStatus.STORED) throw FileNotFoundException(Loc.t(R.string.the_file_hasn_t_finished_uploading))
        val result = try {
            runBlocking(Dispatchers.IO) {
                val work = async { c.previews.open(file) { } }
                signal?.setOnCancelListener { work.cancel() }
                work.await()
            }
        } catch (e: CancellationException) {
            throw FileNotFoundException(Loc.t(R.string.cancelled_2))
        }
        val local = result.getOrElse {
            throw FileNotFoundException(it.message ?: Loc.t(R.string.couldn_t_get_the_file_is))
        }
        return ParcelFileDescriptor.open(local, ParcelFileDescriptor.MODE_READ_ONLY)
    }

    private fun deviceLabel(name: String, isLocal: Boolean) = if (isLocal) Loc.t(R.string.this_device, name) else name

    private fun addDir(c: MatrixCursor, id: String, name: String) {
        c.newRow()
            .add(Document.COLUMN_DOCUMENT_ID, id)
            .add(Document.COLUMN_DISPLAY_NAME, name)
            .add(Document.COLUMN_MIME_TYPE, Document.MIME_TYPE_DIR)
            .add(Document.COLUMN_FLAGS, 0)
            .add(Document.COLUMN_SIZE, null)
            .add(Document.COLUMN_LAST_MODIFIED, null)
    }

    private fun addFile(c: MatrixCursor, f: FileEntity) {
        c.newRow()
            .add(Document.COLUMN_DOCUMENT_ID, FILE_PREFIX + f.fileId)
            .add(Document.COLUMN_DISPLAY_NAME, f.originalName)
            .add(Document.COLUMN_MIME_TYPE, f.mimeType.ifBlank { "application/octet-stream" })
            .add(Document.COLUMN_FLAGS, 0)
            .add(Document.COLUMN_SIZE, f.size)
            .add(Document.COLUMN_LAST_MODIFIED, f.createdAt)
    }

    private companion object {
        const val ROOT_ID = "wds"
        const val DOC_ROOT = "root"
        const val DEV_PREFIX = "dev:"
        const val FILE_PREFIX = "file:"
        const val MAX_SEARCH = 100

        val DEFAULT_ROOT_PROJECTION = arrayOf(
            Root.COLUMN_ROOT_ID, Root.COLUMN_FLAGS, Root.COLUMN_TITLE, Root.COLUMN_SUMMARY,
            Root.COLUMN_DOCUMENT_ID, Root.COLUMN_MIME_TYPES, Root.COLUMN_ICON,
        )
        val DEFAULT_DOC_PROJECTION = arrayOf(
            Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE,
            Document.COLUMN_FLAGS, Document.COLUMN_SIZE, Document.COLUMN_LAST_MODIFIED,
        )
    }
}
