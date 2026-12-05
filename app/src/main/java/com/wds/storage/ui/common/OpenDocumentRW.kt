package com.wds.storage.ui.common

import android.content.Context
import android.content.Intent
import androidx.activity.result.contract.ActivityResultContracts

/** Như OpenDocument nhưng xin thêm quyền ghi, để có thể xóa tệp gốc sau khi truyền và xác minh. */
class OpenDocumentRW : ActivityResultContracts.OpenDocument() {
    override fun createIntent(context: Context, input: Array<String>): Intent =
        super.createIntent(context, input).addFlags(
            Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION
        )
}

/** Chọn NHIỀU tệp một lần, cũng xin quyền ghi như OpenDocumentRW. */
class OpenMultipleDocumentsRW : ActivityResultContracts.OpenMultipleDocuments() {
    override fun createIntent(context: Context, input: Array<String>): Intent =
        super.createIntent(context, input).addFlags(
            Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION
        )
}
