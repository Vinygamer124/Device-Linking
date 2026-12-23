package com.wds.storage.ui.settings

import com.wds.storage.R
import com.wds.storage.Loc
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.ui.platform.LocalDensity
import com.wds.storage.ui.common.GlassIconButton
import com.wds.storage.ui.common.GlassLargeTitle
import com.wds.storage.ui.common.GlassScreen
import com.wds.storage.ui.common.GlassTitleBar
import com.wds.storage.ui.common.LocalBottomBarPadding
import com.wds.storage.ui.common.glassTopInset
import com.wds.storage.ui.common.GlassTonalButton
import com.wds.storage.ui.common.GlassTextButton
import com.wds.storage.ui.common.GlassCard
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.wds.storage.AppContainer
import com.wds.storage.ui.common.ConfirmWithPin
import com.wds.storage.ui.common.appViewModel
import com.wds.storage.ui.common.formatBytes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

data class OwnerRow(val fingerprint: String, val label: String, val blobs: Int, val bytes: Long, val isSelf: Boolean, val isPaired: Boolean)

class DataViewModel(private val c: AppContainer) : ViewModel() {
    val cacheBytes = MutableStateFlow(0L)
    val message = MutableStateFlow<String?>(null)

    /** Dữ liệu đang nằm trên máy này, gom theo chủ sở hữu (thiết bị đã ghép nối). */
    val rows: StateFlow<List<OwnerRow>> = combine(
        c.db.blobDao().observeOwnerUsage(),
        c.deviceRepository.devices,
    ) { usage, devices ->
        val self = runCatching { c.identity.fingerprint }.getOrNull()
        val byFp = devices.filter { !it.isLocal && it.fingerprint != null }.associateBy { it.fingerprint!! }
        usage.map { u ->
            if (u.ownerFingerprint == self) {
                OwnerRow(u.ownerFingerprint, Loc.t(R.string.your_own_files_this_device), u.blobs, u.bytes, true, false)
            } else {
                OwnerRow(u.ownerFingerprint, byFp[u.ownerFingerprint]?.name ?: Loc.t(R.string.unpaired_device), u.blobs, u.bytes, false, u.ownerFingerprint in byFp)
            }
        }.sortedByDescending { it.bytes }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private fun cacheDirs(): List<File> = listOfNotNull(c.appContext.cacheDir, c.appContext.externalCacheDir)

    private fun sizeOf(f: File): Long =
        if (f.isDirectory) (f.listFiles()?.sumOf { sizeOf(it) } ?: 0L) else f.length()

    fun refreshCache() {
        viewModelScope.launch {
            cacheBytes.value = withContext(Dispatchers.IO) { cacheDirs().sumOf { sizeOf(it) } }
        }
    }

    fun clearCache() {
        viewModelScope.launch {
            withContext(Dispatchers.IO) { cacheDirs().forEach { d -> d.listFiles()?.forEach { it.deleteRecursively() } } }
            message.value = Loc.t(R.string.cache_cleared)
            refreshCache()
        }
    }

    /**
     * Xóa dữ liệu của một thiết bị ĐÃ HUỶ GHÉP NỐI. Dữ liệu của máy còn ghép nối thì chỉ chính máy đó xoá được
     * (qua blob_delete), máy lưu trữ không được tự xoá.
     */
    fun deleteOwner(fingerprint: String) {
        viewModelScope.launch {
            if (c.deviceRepository.isPaired(fingerprint)) return@launch
            val n = withContext(Dispatchers.IO) {
                val list = c.db.blobDao().byOwner(fingerprint)
                list.forEach { c.blobStore.delete(fingerprint, it.blobId) }
                list.size
            }
            c.deviceRepository.refreshLocal()
            message.value = Loc.t(R.string.cleared_data_blocks, n)
        }
    }
}

@Composable
fun DataScreen(onBack: (() -> Unit)? = null) {
    val vm: DataViewModel = appViewModel()
    val cache by vm.cacheBytes.collectAsStateWithLifecycle()
    val rows by vm.rows.collectAsStateWithLifecycle()
    val message by vm.message.collectAsStateWithLifecycle()
    var deleting by remember { mutableStateOf<OwnerRow?>(null) }
    LaunchedEffect(Unit) { vm.refreshCache() }

    val scroll = rememberScrollState()
    val thresholdPx = with(LocalDensity.current) { 36.dp.toPx() }
    GlassScreen(
        overlay = {
            GlassTitleBar(
                title = Loc.t(R.string.data),
                progress = { (scroll.value / thresholdPx).coerceIn(0f, 1f) },
                leading = {
                    if (onBack != null) GlassIconButton(Icons.AutoMirrored.Filled.ArrowBack, Loc.t(R.string.back), onClick = onBack)
                },
            )
        },
    ) {
    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(scroll)
            .padding(start = 16.dp, end = 16.dp, top = glassTopInset(), bottom = LocalBottomBarPadding.current + 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        GlassLargeTitle(Loc.t(R.string.data))
        message?.let { Text(it, color = MaterialTheme.colorScheme.primary) }

        GlassCard(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(Loc.t(R.string.cache), style = MaterialTheme.typography.titleMedium)
                Text(
                    Loc.t(R.string.in_use_temporary_data_only_clearing, formatBytes(cache)),
                    style = MaterialTheme.typography.bodySmall,
                )
                GlassTonalButton(onClick = { vm.clearCache() }, enabled = cache > 0) { Text(Loc.t(R.string.clear_cache)) }
            }
        }

        Text(Loc.t(R.string.data_from_other_devices_stored_on), style = MaterialTheme.typography.titleMedium)
        if (rows.isEmpty()) Text(Loc.t(R.string.no_data_yet), style = MaterialTheme.typography.bodySmall)
        rows.forEach { r ->
            GlassCard(Modifier.fillMaxWidth()) {
                Row(Modifier.padding(20.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(r.label, style = MaterialTheme.typography.titleMedium)
                        Text(Loc.t(R.string.blocks, r.blobs, formatBytes(r.bytes)), style = MaterialTheme.typography.bodySmall)
                    }
                    if (r.isSelf) {
                        Text(Loc.t(R.string.manage_in_the_files_tab), style = MaterialTheme.typography.bodySmall)
                    } else if (r.isPaired) {
                        Text(Loc.t(R.string.only_owner_can_delete), style = MaterialTheme.typography.bodySmall)
                    } else {
                        GlassTonalButton(onClick = { deleting = r }) { Text(Loc.t(R.string.delete_2)) }
                    }
                }
            }
        }
    }
    }

    deleting?.let { r ->
        ConfirmWithPin(
            title = Loc.t(R.string.delete_the_data_for, r.label),
            message = Loc.t(R.string.delete_blocks_that_this_device_has, r.blobs, formatBytes(r.bytes)),
            onDismiss = { deleting = null },
            onConfirm = { vm.deleteOwner(r.fingerprint); deleting = null },
        )
    }
}
