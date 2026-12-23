package com.wds.storage.ui.transfer

import com.wds.storage.R
import com.wds.storage.Loc
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.ui.platform.LocalDensity
import com.wds.storage.ui.common.GlassLargeTitle
import com.wds.storage.ui.common.GlassScreen
import com.wds.storage.ui.common.GlassTitleBar
import com.wds.storage.ui.common.LocalBottomBarPadding
import com.wds.storage.ui.common.glassTopInset
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import com.wds.storage.ui.common.GlassButton
import com.wds.storage.ui.common.GlassCard
import com.wds.storage.ui.common.GlassProgress
import com.wds.storage.ui.common.rememberGlassPalette
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.wds.storage.AppContainer
import com.wds.storage.database.TransferDirection
import com.wds.storage.database.TransferEntity
import com.wds.storage.database.TransferState
import com.wds.storage.ui.common.EmptyState
import com.wds.storage.ui.common.appViewModel
import com.wds.storage.ui.common.formatBytes
import com.wds.storage.ui.common.formatEta
import com.wds.storage.ui.common.formatSpeed
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class TransferViewModel(c: AppContainer) : ViewModel() {
    private val engine = c.transferEngine
    val devices = c.deviceRepository.devices
    val transfers: StateFlow<List<TransferEntity>> =
        c.transferDao.observeAll().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    fun pause(id: String) = viewModelScope.launch { engine.pause(id) }
    fun resume(id: String) = viewModelScope.launch { engine.resume(id) }
    fun cancel(id: String) = viewModelScope.launch { engine.cancel(id) }
    fun clearFinished() = viewModelScope.launch { engine.clearFinished() }
}

private fun stateLabel(s: String) = when (s) {
    TransferState.QUEUED -> Loc.t(R.string.waiting)
    TransferState.RUNNING -> Loc.t(R.string.transferring)
    TransferState.PAUSED -> Loc.t(R.string.paused)
    TransferState.WAITING -> Loc.t(R.string.waiting_to_reconnect_2)
    TransferState.COMPLETED -> Loc.t(R.string.done)
    TransferState.FAILED -> Loc.t(R.string.failed)
    TransferState.CANCELED -> Loc.t(R.string.cancelled)
    else -> s
}

@Composable
fun TransferScreen() {
    val devices by appViewModel<TransferViewModel>().devices.collectAsStateWithLifecycle(emptyList())
    val vm: TransferViewModel = appViewModel()
    val items by vm.transfers.collectAsStateWithLifecycle()
    val p = rememberGlassPalette()

    val listState = rememberLazyListState()
    val thresholdPx = with(LocalDensity.current) { 36.dp.toPx() }
    val titleProgress = {
        if (listState.firstVisibleItemIndex > 0) 1f else (listState.firstVisibleItemScrollOffset / thresholdPx).coerceIn(0f, 1f)
    }
    val tint = if (p.dark) 0.22f else 0.14f

    GlassScreen(
        overlay = {
            GlassTitleBar(
                title = Loc.t(R.string.transfers_2),
                progress = titleProgress,
                trailing = {
                    if (items.any { it.state in TransferState.terminal }) {
                        GlassButton(onClick = vm::clearFinished, primary = false) { Text(Loc.t(R.string.clear_finished)) }
                    }
                },
            )
        },
    ) {
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                contentPadding = PaddingValues(16.dp, glassTopInset(), 16.dp, LocalBottomBarPadding.current + 16.dp),
            ) {
                item { GlassLargeTitle(Loc.t(R.string.transfers_2)) }
                if (items.isEmpty()) item { EmptyState(Loc.t(R.string.no_transfers_in_progress)) }
                items(items, key = { it.id }) { t ->
                    val color = when (t.state) {
                        TransferState.COMPLETED -> p.green
                        TransferState.FAILED -> p.red
                        TransferState.PAUSED, TransferState.WAITING, TransferState.CANCELED -> p.inkSoft
                        else -> p.blue
                    }
                    GlassCard(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            val dir = when (t.direction) {
                                TransferDirection.UPLOAD -> Loc.t(R.string.upload)
                                TransferDirection.COPY -> Loc.t(R.string.copy)
                                TransferDirection.MOVE -> Loc.t(R.string.move)
                                else -> Loc.t(R.string.download)
                            }
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    t.displayName, style = MaterialTheme.typography.titleMedium,
                                    modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis,
                                )
                                Text(stateLabel(t.state), style = MaterialTheme.typography.bodySmall, color = p.readable(color), fontWeight = FontWeight.SemiBold)
                            }
                            GlassProgress(
                                if (t.totalBytes > 0) (t.transferredBytes.toFloat() / t.totalBytes).coerceIn(0f, 1f) else 0f,
                                color = color,
                            )
                            Text(
                                Loc.t(R.string.left, dir, formatBytes(t.transferredBytes), formatBytes(t.totalBytes), formatSpeed(t.speedBps), formatEta(t.totalBytes - t.transferredBytes, t.speedBps)),
                                style = MaterialTheme.typography.bodySmall, color = p.inkSoft,
                            )
                            devices.firstOrNull { it.id == t.deviceId }?.let { d ->
                                val vi = com.wds.storage.Loc.language() == "vi"
                                val state = if (d.isLocal || d.isOnline) "Online" else if (vi) "Ngoại tuyến" else "Offline"
                                Text((if (vi) "Thiết bị: " else "Device: ") + "${d.name} · $state", style = MaterialTheme.typography.bodySmall)
                            }
                            t.message?.let {
                                Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                when (t.state) {
                                    TransferState.PAUSED -> GlassButton({ vm.resume(t.id) }, primary = true) { Text(Loc.t(R.string.resume)) }
                                    TransferState.FAILED -> GlassButton({ vm.resume(t.id) }, primary = true) { Text(Loc.t(R.string.try_again)) }
                                    TransferState.WAITING -> {
                                        GlassButton({ vm.resume(t.id) }, primary = true) { Text(Loc.t(R.string.try_now)) }
                                        GlassButton({ vm.pause(t.id) }, primary = false) { Text(Loc.t(R.string.pause)) }
                                    }
                                    TransferState.QUEUED, TransferState.RUNNING ->
                                        GlassButton({ vm.pause(t.id) }, primary = false) { Text(Loc.t(R.string.pause)) }
                                }
                                if (t.state !in TransferState.terminal || t.state == TransferState.FAILED) {
                                    GlassButton({ vm.cancel(t.id) }, primary = false) { Text(Loc.t(R.string.cancel_2), color = p.readable(p.red, tint)) }
                                }
                            }
                        }
                    }
                }
            }
    }
}
