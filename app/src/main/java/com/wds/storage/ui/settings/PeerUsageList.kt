package com.wds.storage.ui.settings

import android.text.format.Formatter
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import com.wds.storage.Loc
import com.wds.storage.R
import com.wds.storage.WdsApplication
import com.wds.storage.iroh.PeerUsage
import kotlinx.coroutines.delay

@Composable
fun PeerUsageList() {
    val ctx = LocalContext.current
    var rows by remember { mutableStateOf(emptyList<Pair<String, PeerUsage.Total>>()) }
    LaunchedEffect(Unit) {
        val dao = (ctx.applicationContext as WdsApplication).container.db.deviceDao()
        while (true) {
            val devices = dao.allOnce()
            val since = System.currentTimeMillis() - 60_000
            rows = PeerUsage.totals.filterValues { it.last >= since }.map { (id, total) ->
                val d = devices.firstOrNull { it.fingerprint.equals(id, true) || it.id.equals(id, true) }
                (d?.name ?: id.take(8)) to total
            }.sortedBy { it.first }
            delay(2_000)
        }
    }
    Text(Loc.t(R.string.hs_peers), style = MaterialTheme.typography.titleSmall)
    if (rows.isEmpty()) Text(Loc.t(R.string.hs_none))
    for ((name, t) in rows) {
        Text(name)
        Text(
            Loc.t(R.string.hs_usage, Formatter.formatFileSize(ctx, t.down), Formatter.formatFileSize(ctx, t.up)),
            style = MaterialTheme.typography.bodySmall,
        )
    }
    Text(Loc.t(R.string.hs_note), style = MaterialTheme.typography.bodySmall)
}
