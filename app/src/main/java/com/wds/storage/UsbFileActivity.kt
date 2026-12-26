package com.wds.storage

import android.content.Intent
import android.hardware.usb.UsbManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.wds.storage.ui.common.FullScreenPage
import com.wds.storage.ui.common.GlassButton
import com.wds.storage.ui.common.GlassTextButton
import com.wds.storage.ui.theme.WdsTheme
import com.wds.storage.usb.UsbFile

class UsbFileActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        accept(intent)
        setContent {
            WdsTheme {
                val status by UsbFile.status.collectAsStateWithLifecycle()
                val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
                    if (uri != null) UsbFile.send(this, uri)
                }
                FullScreenPage({ finish() }, 12.dp) { close ->
                    GlassTextButton(onClick = close) { Text(Loc.t(R.string.usbg_close)) }
                    Text(Loc.t(R.string.uf_title), style = MaterialTheme.typography.headlineMedium)
                    Text(Loc.t(R.string.uf_help))
                    GlassButton(onClick = { pick.launch(arrayOf("*/*")) }) { Text(Loc.t(R.string.uf_pick)) }
                    Text(status, style = MaterialTheme.typography.titleMedium)
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        accept(intent)
    }

    @Suppress("DEPRECATION")
    private fun accept(intent: Intent?) {
        val m = getSystemService(UsbManager::class.java)
        val accessory = intent?.getParcelableExtra<android.hardware.usb.UsbAccessory>(UsbManager.EXTRA_ACCESSORY)
            ?: m.accessoryList?.firstOrNull { it.model == "DeviceLinking" }
        if (accessory != null) UsbFile.receive(this, accessory)
    }
}
