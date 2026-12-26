package com.wds.storage

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import com.wds.storage.database.DeviceEntity
import com.wds.storage.fs.RemoteFs
import com.wds.storage.fs.fsError
import com.wds.storage.ui.common.FullScreenPage
import com.wds.storage.ui.common.GlassButton
import com.wds.storage.ui.common.GlassTextButton
import com.wds.storage.ui.theme.WdsTheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Mục "Device Linking" trong menu Chia sẻ: chọn máy rồi chép tệp vào thư mục Download của máy đó.
 * Quyền đọc tệp được chia sẻ chỉ sống cùng màn hình này nên việc gửi chạy ngay tại đây.
 */
class ShareActivity : ComponentActivity() {
    private val status = mutableStateOf("")
    private val sending = mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val c = (application as WdsApplication).container
        val uris = sharedUris()
        val devices = c.db.deviceDao().observeAll().map { all -> all.filter { !it.isLocal && it.fingerprint != null } }
        setContent {
            WdsTheme {
                val list by devices.collectAsStateWithLifecycle(emptyList<DeviceEntity>())
                FullScreenPage({ finish() }, 12.dp) { close ->
                    GlassTextButton(onClick = close) { Text(Loc.t(R.string.share_close)) }
                    Text(Loc.t(R.string.share_title, uris.size), style = MaterialTheme.typography.headlineMedium)
                    if (uris.isEmpty()) Text(Loc.t(R.string.share_nothing))
                    else if (list.isEmpty()) Text(Loc.t(R.string.share_no_device))
                    else for (d in list) {
                        GlassButton(onClick = { send(d, uris) }, enabled = !sending.value) { Text(d.name) }
                    }
                    Text(status.value)
                }
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun sharedUris(): List<Uri> = when (intent?.action) {
        Intent.ACTION_SEND -> listOfNotNull(intent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM))
        Intent.ACTION_SEND_MULTIPLE -> intent.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM).orEmpty()
        else -> emptyList()
    }.filter { it.scheme == "content" } // không nhận đường dẫn file://, tránh bị lừa gửi tệp riêng của app

    private fun send(device: DeviceEntity, uris: List<Uri>) {
        if (sending.value) return
        sending.value = true
        val c = (application as WdsApplication).container
        lifecycleScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    val fs = RemoteFs(c.dialer, device)
                    val used = fs.list(FOLDER).map { it.name.lowercase() }.toMutableSet()
                    uris.forEachIndexed { i, uri ->
                        val name = freeName(nameOf(uri), used)
                        status.value = Loc.t(R.string.share_sending, i + 1, uris.size, name)
                        contentResolver.openInputStream(uri)!!.use { input -> fs.write("$FOLDER/$name", input) { } }
                    }
                }
                status.value = Loc.t(R.string.share_done, device.name)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                status.value = fsError(e)
            } finally {
                sending.value = false
            }
        }
    }

    private fun nameOf(uri: Uri): String {
        val name = contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst() && !it.isNull(0)) it.getString(0) else null
        } ?: "file-${System.currentTimeMillis()}"
        return name.replace(Regex("""[\\/:*?"<>|]"""), "_").trimStart('.').ifEmpty { "file" }
    }

    /** Không ghi đè tệp đã có ở máy nhận. */
    private fun freeName(wanted: String, used: MutableSet<String>): String {
        val dot = wanted.lastIndexOf('.')
        var name = wanted
        var i = 2
        while (!used.add(name.lowercase())) {
            name = if (dot > 0) wanted.substring(0, dot) + " ($i)" + wanted.substring(dot) else "$wanted ($i)"
            i++
        }
        return name
    }

    private companion object {
        const val FOLDER = "Download"
    }
}
