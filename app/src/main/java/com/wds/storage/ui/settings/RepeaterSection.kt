package com.wds.storage.ui.settings

import android.Manifest
import android.os.Build
import android.content.Context
import android.text.format.Formatter
import androidx.compose.foundation.Image
import androidx.compose.material3.OutlinedTextField
import androidx.compose.ui.graphics.asImageBitmap
import com.google.zxing.BarcodeFormat
import com.journeyapps.barcodescanner.BarcodeEncoder
import com.wds.storage.ui.common.GlassTextButton
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.wds.storage.Loc
import com.wds.storage.R
import com.wds.storage.network.Repeater
import com.wds.storage.ui.common.GlassButton

private fun loadOptions(ctx: Context): Repeater.Options {
    val p = ctx.getSharedPreferences("repeater", Context.MODE_PRIVATE)
    return Repeater.Options(
        p.getString("name", "").orEmpty(), p.getString("pass", "").orEmpty(),
        p.getInt("band", 0), p.getInt("max", 8), p.getInt("idle", 0),
    )
}

@Composable
fun RepeaterSection() {
    val ctx = LocalContext.current
    val info by Repeater.info.collectAsStateWithLifecycle()
    val failed by Repeater.failed.collectAsStateWithLifecycle()
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { r ->
        if (r.values.all { it } && Build.VERSION.SDK_INT >= 29) Repeater.start(ctx, loadOptions(ctx)) else Repeater.failed.value = true
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(Loc.t(R.string.rp_title), style = MaterialTheme.typography.titleMedium)
        Text(Loc.t(R.string.rp_desc), style = MaterialTheme.typography.bodySmall)
        val i = info
        if (i == null) {
            var o by remember { mutableStateOf(loadOptions(ctx)) }
            fun save(n: Repeater.Options) {
                o = n
                ctx.getSharedPreferences("repeater", Context.MODE_PRIVATE).edit()
                    .putString("name", n.name).putString("pass", n.pass).putInt("band", n.band)
                    .putInt("max", n.maxClients).putInt("idle", n.idleMin).apply()
            }
            val passOk = o.pass.isEmpty() || (o.pass.length in 8..63 && o.pass.all { it.code in 32..126 })
            OutlinedTextField(o.name, { save(o.copy(name = it)) }, label = { Text(Loc.t(R.string.rp_name)) }, prefix = { Text("DIRECT-DL-") }, singleLine = true)
            OutlinedTextField(o.pass, { save(o.copy(pass = it)) }, label = { Text(Loc.t(R.string.rp_pass)) }, isError = !passOk, singleLine = true)
            GlassTextButton(onClick = { save(o.copy(band = when (o.band) { 0 -> 2; 2 -> 5; else -> 0 })) }) {
                Text(Loc.t(R.string.rp_band, if (o.band == 0) "Auto" else if (o.band == 2) "2.4 GHz" else "5 GHz"))
            }
            GlassTextButton(onClick = { save(o.copy(maxClients = if (o.maxClients >= 8) 1 else o.maxClients + 1)) }) {
                Text(Loc.t(R.string.rp_max, o.maxClients.toString()))
            }
            GlassTextButton(onClick = { save(o.copy(idleMin = when (o.idleMin) { 0 -> 5; 5 -> 10; 10 -> 30; else -> 0 })) }) {
                Text(Loc.t(R.string.rp_idle, if (o.idleMin == 0) "∞" else o.idleMin.toString()))
            }
            GlassButton(enabled = passOk && Build.VERSION.SDK_INT >= 29, onClick = {
                val need = mutableListOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
                if (Build.VERSION.SDK_INT >= 33) need += Manifest.permission.NEARBY_WIFI_DEVICES
                permission.launch(need.toTypedArray())
            }) { Text(Loc.t(R.string.rp_start)) }
        } else {
            Text(Loc.t(R.string.rp_info, i.ssid, i.pass, Repeater.HOST, Repeater.PORT.toString()))
            val qr = remember(i) {
                fun esc(s: String) = s.replace(Regex("""([\\;,:"])"""), """\\$1""")
                runCatching { BarcodeEncoder().encodeBitmap("WIFI:T:WPA;S:${esc(i.ssid)};P:${esc(i.pass)};;", BarcodeFormat.QR_CODE, 600, 600) }.getOrNull()
            }
            qr?.let { Image(it.asImageBitmap(), contentDescription = null, modifier = Modifier.size(220.dp)) }
            Text(Loc.t(R.string.rp_proxy_hint), style = MaterialTheme.typography.bodySmall)
            val devices by Repeater.devices.collectAsStateWithLifecycle()
            val usage by Repeater.usage.collectAsStateWithLifecycle()
            Text(Loc.t(R.string.rp_devices, devices.size.toString()), style = MaterialTheme.typography.titleSmall)
            devices.forEach { Text(it) }
            usage.forEach { (ip, n) -> Text("$ip · ${Formatter.formatFileSize(ctx, n)}") }
            GlassButton(onClick = { Repeater.stop() }) { Text(Loc.t(R.string.rp_stop)) }
        }
        if (failed) Text(Loc.t(R.string.rp_failed), color = MaterialTheme.colorScheme.error)
    }
}
