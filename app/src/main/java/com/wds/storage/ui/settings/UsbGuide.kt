package com.wds.storage.ui.settings

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbManager
import android.provider.Settings
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.wds.storage.R
import com.wds.storage.WdsApplication
import com.wds.storage.network.UsbLink
import com.wds.storage.ui.common.FullScreenPage
import com.wds.storage.ui.common.GlassButton
import com.wds.storage.ui.common.GlassGroup
import com.wds.storage.ui.common.GlassTextButton
import com.wds.storage.Loc
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

private data class UsbCheck(val cable: Boolean, val peerName: String, val net: String, val heard: Boolean, val paired: Boolean)

private fun readUsb(ctx: Context): UsbCheck {
    // Máy đóng vai "thiết bị": đọc broadcast USB_STATE. Máy đóng vai "chủ" (hiện tên máy kia): đọc deviceList.
    val state = ctx.registerReceiver(null, IntentFilter("android.hardware.usb.action.USB_STATE"))
    val dev = (ctx.getSystemService(Context.USB_SERVICE) as? UsbManager)?.deviceList?.values?.firstOrNull()
    val usb = (ctx.applicationContext as WdsApplication).container.usb
    val net = UsbLink.interfaces().joinToString { "${it.name} ${it.address}" }
    val heard = System.currentTimeMillis() - usb.lastHeard < 10_000
    val cable = state?.getBooleanExtra("connected", false) == true || dev != null || net.isNotEmpty()
    return UsbCheck(cable, dev?.productName.orEmpty(), net, heard, heard && usb.lastHeardPaired)
}

private fun openTether(ctx: Context) {
    val direct = Intent().setComponent(ComponentName("com.android.settings", "com.android.settings.TetherSettings"))
    runCatching { ctx.startActivity(direct.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.onFailure {
        runCatching { ctx.startActivity(Intent(Settings.ACTION_WIRELESS_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    }
}

@Composable
fun UsbGuidePage(onClose: () -> Unit) {
    val ctx = LocalContext.current
    var check by remember { mutableStateOf<UsbCheck?>(null) }
    LaunchedEffect(Unit) {
        while (true) {
            check = withContext(Dispatchers.IO) { runCatching { readUsb(ctx) }.getOrNull() }
            delay(1_500)
        }
    }
    FullScreenPage(onClose, 12.dp) { close ->
        GlassTextButton(onClick = close) { Text(Loc.t(R.string.usbg_close)) }
        Text(Loc.t(R.string.usbg_title), style = MaterialTheme.typography.headlineMedium)
        GlassGroup {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                for (id in listOf(R.string.usbg_why, R.string.usbg_s1, R.string.usbg_s2, R.string.usbg_s3)) Text(Loc.t(id))
                GlassButton(onClick = { openTether(ctx) }) { Text(Loc.t(R.string.usbg_tether)) }
            }
        }
        GlassButton(onClick = { ctx.startActivity(Intent(ctx, com.wds.storage.UsbFileActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }) {
            Text(Loc.t(R.string.uf_title))
        }
        check?.let { c ->
            GlassGroup {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(Loc.t(R.string.usbg_check), style = MaterialTheme.typography.titleMedium)
                    Step(c.cable, Loc.t(R.string.usbg_cable), c.peerName)
                    Step(c.net.isNotEmpty(), Loc.t(R.string.usbg_net), c.net)
                    Step(c.heard, Loc.t(R.string.usbg_peer), "")
                    Step(c.paired, Loc.t(R.string.usbg_paired), "")
                    Text(
                        Loc.t(
                            when {
                                !c.cable -> R.string.usbg_next_cable
                                c.net.isEmpty() -> R.string.usbg_next_net
                                !c.heard -> R.string.usbg_next_peer
                                !c.paired -> R.string.usbg_next_pair
                                else -> R.string.usbg_ok
                            },
                        ),
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }
        }
    }
}

@Composable
private fun Step(ok: Boolean, label: String, detail: String) {
    Text((if (ok) "✅ " else "❌ ") + label + if (detail.isEmpty()) "" else " ($detail)")
}
