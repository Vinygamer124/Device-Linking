package com.wds.storage.ui.settings

import android.Manifest
import android.os.Build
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

@Composable
fun RepeaterSection() {
    val ctx = LocalContext.current
    val info by Repeater.info.collectAsStateWithLifecycle()
    val failed by Repeater.failed.collectAsStateWithLifecycle()
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { r ->
        if (r.values.all { it } && Build.VERSION.SDK_INT >= 29) Repeater.start(ctx) else Repeater.failed.value = true
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(Loc.t(R.string.rp_title), style = MaterialTheme.typography.titleMedium)
        Text(Loc.t(R.string.rp_desc), style = MaterialTheme.typography.bodySmall)
        val i = info
        if (i == null) {
            GlassButton(enabled = Build.VERSION.SDK_INT >= 29, onClick = {
                val need = mutableListOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
                if (Build.VERSION.SDK_INT >= 33) need += Manifest.permission.NEARBY_WIFI_DEVICES
                permission.launch(need.toTypedArray())
            }) { Text(Loc.t(R.string.rp_start)) }
        } else {
            Text(Loc.t(R.string.rp_info, i.ssid, i.pass, Repeater.HOST, Repeater.PORT.toString()))
            GlassButton(onClick = { Repeater.stop() }) { Text(Loc.t(R.string.rp_stop)) }
        }
        if (failed) Text(Loc.t(R.string.rp_failed), color = MaterialTheme.colorScheme.error)
    }
}
