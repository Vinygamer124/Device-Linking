package com.wds.storage.ui.settings

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.google.zxing.BarcodeFormat
import com.journeyapps.barcodescanner.BarcodeEncoder
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import com.wds.storage.Loc
import com.wds.storage.R
import com.wds.storage.network.HotspotLink
import com.wds.storage.ui.common.GlassButton
import com.wds.storage.ui.common.GlassTextButton

@Composable
fun HotspotSection() {
    val ctx = LocalContext.current
    val prefs = remember { ctx.getSharedPreferences("hotspot", Context.MODE_PRIVATE) }
    var open by remember { mutableStateOf(prefs.getBoolean("open", false)) }
    val ap by HotspotLink.ap.collectAsStateWithLifecycle()
    val joined by HotspotLink.joined.collectAsStateWithLifecycle()
    val failed by HotspotLink.failed.collectAsStateWithLifecycle()

    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { r ->
        if (r.values.all { it }) HotspotLink.start(ctx) else HotspotLink.failed.value = true
    }
    val scanner = rememberLauncherForActivityResult(ScanContract()) { result ->
        val found = result.contents?.let { HotspotLink.parse(it) }
        if (found != null && Build.VERSION.SDK_INT >= 29) HotspotLink.join(ctx, found)
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(Loc.t(R.string.hs_title), style = MaterialTheme.typography.titleMedium)
        Text(Loc.t(R.string.hs_desc), style = MaterialTheme.typography.bodySmall)
        ToggleRow(Loc.t(R.string.hs_open), open) {
            open = it
            prefs.edit().putBoolean("open", it).apply()
        }
        val a = ap
        if (a == null) {
            GlassButton(onClick = {
                val need = mutableListOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
                if (Build.VERSION.SDK_INT >= 33) need += Manifest.permission.NEARBY_WIFI_DEVICES
                permission.launch(need.toTypedArray())
            }) { Text(Loc.t(R.string.hs_start)) }
        } else {
            val qr = remember(a, open) {
                runCatching { BarcodeEncoder().encodeBitmap(HotspotLink.code(a, open), BarcodeFormat.QR_CODE, 600, 600) }.getOrNull()
            }
            qr?.let { Image(it.asImageBitmap(), contentDescription = null, modifier = Modifier.size(220.dp)) }
            Text(if (open) "${a.ssid}\n${a.pass}" else Loc.t(R.string.hs_app_only))
            GlassTextButton(onClick = { HotspotLink.stop() }) { Text(Loc.t(R.string.hs_stop)) }
        }
        if (joined) {
            Text(Loc.t(R.string.hs_joined))
            GlassTextButton(onClick = { HotspotLink.leave(ctx) }) { Text(Loc.t(R.string.hs_leave)) }
        } else if (Build.VERSION.SDK_INT >= 29) {
            GlassTextButton(onClick = {
                scanner.launch(ScanOptions().setDesiredBarcodeFormats(ScanOptions.QR_CODE).setBeepEnabled(false))
            }) { Text(Loc.t(R.string.hs_join)) }
        } else {
            Text(Loc.t(R.string.hs_old), style = MaterialTheme.typography.bodySmall)
        }
        if (a != null || joined) PeerUsageList()
        if (failed) Text(Loc.t(R.string.hs_failed), color = MaterialTheme.colorScheme.error)
        GlassTextButton(onClick = {
            val tether = Intent().setComponent(ComponentName("com.android.settings", "com.android.settings.TetherSettings"))
            runCatching { ctx.startActivity(tether) }
                .onFailure { runCatching { ctx.startActivity(Intent(Settings.ACTION_WIRELESS_SETTINGS)) } }
        }) { Text(Loc.t(R.string.hs_internet)) }
    }
}
