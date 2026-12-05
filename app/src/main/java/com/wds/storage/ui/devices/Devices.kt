package com.wds.storage.ui.devices

import com.wds.storage.ui.common.GlassDropdownMenu
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.ui.platform.LocalDensity
import com.wds.storage.ui.common.GlassLargeTitle
import com.wds.storage.ui.common.GlassScreen
import com.wds.storage.ui.common.GlassTitleBar
import com.wds.storage.ui.common.LocalBottomBarPadding
import com.wds.storage.ui.common.glassTopInset
import com.wds.storage.ui.common.popIn
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.ui.draw.clip
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import com.wds.storage.ui.common.rememberGlassPalette
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Cast
import androidx.compose.material.icons.filled.ChatBubble
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.wds.storage.AppContainer
import com.wds.storage.database.DeviceEntity
import com.wds.storage.ui.common.BrandAvatar
import com.wds.storage.ui.common.ConfirmWithPin
import com.wds.storage.ui.common.GlassButton
import com.wds.storage.ui.common.GlassCard
import com.wds.storage.ui.common.GlassProgress
import com.wds.storage.ui.common.GlassTile
import com.wds.storage.ui.common.GlassIconButton
import com.wds.storage.ui.common.SectionLabel
import com.wds.storage.ui.widgets.WidgetActions
import com.wds.storage.ui.widgets.WidgetData
import com.wds.storage.ui.widgets.WidgetPickerDialog
import com.wds.storage.ui.widgets.WidgetPrefs
import com.wds.storage.ui.widgets.WidgetRow
import com.wds.storage.ui.widgets.buildWidgetRows
import androidx.compose.material.icons.filled.Tune
import com.wds.storage.ui.common.StatusDot
import com.wds.storage.ui.common.brandOf
import com.wds.storage.ui.common.UnrestrictedCard
import com.wds.storage.ui.common.appViewModel
import com.wds.storage.ui.common.formatBytes
import com.wds.storage.ui.common.formatSpeed
import com.wds.storage.ui.location.LocationActivity
import com.wds.storage.ui.remote.RemoteControlActivity
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** Tổng hợp dung lượng của các máy KHÁC đang online (không cộng máy này). */
data class DeviceSummary(
    val total: Long = 0,
    val used: Long = 0,
    val onlineRemote: Int = 0,
    val totalRemote: Int = 0,
    val network: String = "",
)

class DevicesViewModel(private val c: AppContainer) : ViewModel() {
    private val repo = c.deviceRepository
    val devices: StateFlow<List<DeviceEntity>> =
        repo.devices.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val summary: StateFlow<DeviceSummary> = combine(repo.devices, c.network.state) { list, net ->
        val remote = list.filter { !it.isLocal }
        val online = remote.filter { it.isOnline }
        val total = online.sumOf { it.totalBytes ?: 0L }
        val used = online.sumOf { (it.totalBytes ?: 0L) - (it.freeBytes ?: 0L) }.coerceAtLeast(0)
        DeviceSummary(total, used, online.size, remote.size, net.transport)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), DeviceSummary())

    val backgroundOn: StateFlow<Boolean> = c.settings.settings
        .map { it.backgroundService }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)

    val transfers = c.transferDao.observeAll()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    val files = c.fileDao.search("")
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    val encrypted = c.fileDao.observeEncryptedCount()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), 0)

    /** Số tin nhắn chưa đọc theo từng máy (id máy → số tin). */
    val unread = c.chat.unread
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyMap())

    fun setBackground(on: Boolean) = c.settings.update { it.copy(backgroundService = on) }

    /** Id thiết bị đang kiểm tra kết nối. */
    val busy = MutableStateFlow<Set<String>>(emptySet())
    val message = MutableStateFlow<String?>(null)

    fun connect(id: String) = viewModelScope.launch {
        busy.value += id
        val ok = repo.refreshStatus(id)
        busy.value -= id
        message.value = if (ok) null else "Không kết nối được. Kiểm tra thiết bị còn mở app và cùng mạng."
    }

    /** Hỏi lại trạng thái (dung lượng + pin) của mọi máy đang online, song song. */
    suspend fun refreshOnline() = coroutineScope {
        devices.value.filter { !it.isLocal && it.isOnline }.forEach { d ->
            launch { repo.refreshStatus(d.id, markOffline = false) }
        }
    }

    fun disconnect(id: String) = viewModelScope.launch { repo.disconnect(id) }
    fun remove(id: String) = viewModelScope.launch { repo.remove(id) }
}

@Composable
fun DevicesScreen(
    onPair: () -> Unit,
    onFiles: () -> Unit = {},
    onTransfer: () -> Unit = {},
    onSettings: () -> Unit = {},
    onChat: (String) -> Unit = {},
) {
    val vm: DevicesViewModel = appViewModel()
    val devices by vm.devices.collectAsStateWithLifecycle()
    val summary by vm.summary.collectAsStateWithLifecycle()
    val backgroundOn by vm.backgroundOn.collectAsStateWithLifecycle()
    val busy by vm.busy.collectAsStateWithLifecycle()
    val message by vm.message.collectAsStateWithLifecycle()
    val transfers by vm.transfers.collectAsStateWithLifecycle()
    val files by vm.files.collectAsStateWithLifecycle()
    val encrypted by vm.encrypted.collectAsStateWithLifecycle()
    val unread by vm.unread.collectAsStateWithLifecycle()
    var removing by remember { mutableStateOf<DeviceEntity?>(null) }
    val ctx = LocalContext.current
    var enabledWidgets by remember { mutableStateOf(WidgetPrefs.load(ctx)) }
    var picking by remember { mutableStateOf(false) }
    val widgetData = WidgetData(
        devices, summary.onlineRemote, summary.totalRemote, summary.total, summary.used,
        summary.network, transfers, files, encrypted,
    )
    val widgetActions = WidgetActions(onPair, onFiles, onTransfer, onSettings)
    // Đang xem tab này thì cập nhật pin/dung lượng của các máy online mỗi 15 giây; ra khỏi màn hình thì dừng.
    val lifecycleOwner = LocalLifecycleOwner.current
    LaunchedEffect(lifecycleOwner) {
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                vm.refreshOnline()
                delay(15_000)
            }
        }
    }
    if (picking) {
        WidgetPickerDialog(
            enabled = enabledWidgets,
            onChange = { enabledWidgets = it; WidgetPrefs.save(ctx, it) },
            onDismiss = { picking = false },
        )
    }
    removing?.let { dev ->
        ConfirmWithPin(
            title = "Gỡ \"${dev.name}\"?",
            message = "Thiết bị này sẽ không còn truy cập được vào máy bạn; muốn dùng lại phải ghép nối từ đầu.",
            confirmLabel = "Gỡ",
            onDismiss = { removing = null },
            onConfirm = { vm.remove(dev.id); removing = null },
        )
    }

    val listState = rememberLazyListState()
    val thresholdPx = with(LocalDensity.current) { 36.dp.toPx() }
    val titleProgress = {
        if (listState.firstVisibleItemIndex > 0) 1f else (listState.firstVisibleItemScrollOffset / thresholdPx).coerceIn(0f, 1f)
    }

    GlassScreen(
        overlay = {
            GlassTitleBar(
                title = "Thiết bị",
                progress = titleProgress,
                trailing = { GlassIconButton(Icons.Filled.Tune, "Chọn widget", onClick = { picking = true }) },
            )
        },
    ) {
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(16.dp, glassTopInset(), 16.dp, LocalBottomBarPadding.current + 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item { GlassLargeTitle("Thiết bị") }
            message?.let { m ->
                item { Text(m, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(horizontal = 4.dp)) }
            }
            // Chỉ hiện khi chưa bật xong; bật rồi thì biến mất cho gọn.
            item { UnrestrictedCard(backgroundOn, hideWhenReady = true, onBackgroundChange = vm::setBackground) }
            items(buildWidgetRows(enabledWidgets), key = { row -> row.joinToString { it.id } }) { row ->
                Box(Modifier.popIn()) { WidgetRow(row, widgetData, widgetActions) }
            }
            item { SectionLabel("Thiết bị đã ghép nối", Modifier.padding(top = 8.dp)) }
            if (devices.size <= 1) {
                item {
                    Text(
                        "Chưa có thiết bị nào được ghép nối. Bấm nút ghép nối ở cạnh thanh tab để thêm điện thoại khác.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 4.dp),
                    )
                }
            }
            items(devices, key = { it.id }) { d ->
                Box(Modifier.popIn()) {
                    DeviceCard(
                        d,
                        checking = d.id in busy,
                        onConnect = { vm.connect(d.id) },
                        onDisconnect = { vm.disconnect(d.id) },
                        onRemove = { removing = d },
                        onControl = { ctx.startActivity(RemoteControlActivity.intent(ctx, d.id)) },
                        onControlTree = { ctx.startActivity(RemoteControlActivity.intent(ctx, d.id, "tree")) },
                        onLocation = { ctx.startActivity(LocationActivity.intent(ctx, d.id, d.name)) },
                        unread = unread[d.id] ?: 0,
                        onChat = { onChat(d.id) },
                    )
                }
            }
        }
    }
}

@Composable
private fun DeviceCard(
    d: DeviceEntity,
    checking: Boolean,
    onConnect: () -> Unit,
    onDisconnect: () -> Unit,
    onRemove: () -> Unit,
    onControl: () -> Unit,
    onControlTree: () -> Unit,
    onLocation: () -> Unit,
    unread: Int,
    onChat: () -> Unit,
) {
    var menu by remember { mutableStateOf(false) }
    val brand = remember(d.name, d.isLocal) { brandOf(d.name, d.isLocal) }
    GlassCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                BrandAvatar(brand, 40.dp)
                Column(Modifier.weight(1f)) {
                    Text(
                        if (d.isLocal) "${d.name} (máy này)" else d.name,
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        StatusDot(d.isOnline)
                        val speed = if (d.isOnline && d.speedBps > 0) " · ${formatSpeed(d.speedBps)}" else ""
                        val chg = if (d.isOnline && !d.isLocal && d.charging && d.batteryPct >= 0) " · Đang sạc" else ""
                        Text(
                            "${brand.name} · ${if (d.isOnline) "Online" else "Offline"}$speed$chg",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                if (!d.isLocal && d.batteryPct >= 0) {
                    BatteryBadge(d.batteryPct, d.charging, stale = !d.isOnline)
                }
                if (!d.isLocal) {
                    Box {
                        IconButton(onClick = { menu = true }) {
                            Icon(Icons.Filled.MoreVert, contentDescription = "Tùy chọn")
                        }
                        GlassDropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                            if (d.isOnline) {
                                DropdownMenuItem(
                                    text = { Text("Làm mới") }, enabled = !checking,
                                    onClick = { menu = false; onConnect() },
                                )
                                DropdownMenuItem(
                                    text = { Text("Ngắt kết nối") },
                                    onClick = { menu = false; onDisconnect() },
                                )
                            }
                            DropdownMenuItem(
                                text = { Text("Gỡ thiết bị", color = MaterialTheme.colorScheme.error) },
                                onClick = { menu = false; onRemove() },
                            )
                        }
                    }
                }
            }

            val total = d.totalBytes
            val free = d.freeBytes
            if (total != null && total > 0 && free != null) {
                val frac = ((total - free).toFloat() / total).coerceIn(0f, 1f)
                val pp = rememberGlassPalette()
                GlassProgress(frac, color = if (frac >= 0.9f) pp.red else if (frac >= 0.75f) pp.orange else pp.blue)
            }
            Text(
                "Còn trống ${formatBytes(free)} / ${formatBytes(total)}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            if (!d.isLocal) {
                GlassTile(
                    Icons.Filled.ChatBubble,
                    if (unread > 0) "Nhắn tin ($unread mới)" else "Nhắn tin",
                    primary = unread > 0,
                    Modifier.fillMaxWidth(),
                    onChat,
                    rememberGlassPalette().green,
                )
                if (d.isOnline) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        GlassTile(Icons.Filled.Cast, "Điều khiển", primary = true, Modifier.weight(1f), onControl)
                        GlassTile(Icons.Filled.GridView, "Khung dây", primary = false, Modifier.weight(1f), onControlTree, rememberGlassPalette().purple)
                        GlassTile(Icons.Filled.LocationOn, "Vị trí GPS", primary = false, Modifier.weight(1f), onLocation, rememberGlassPalette().orange)
                    }
                } else {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            "Mở app trên máy đó (cùng Wi-Fi) rồi bấm Kết nối.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.weight(1f),
                        )
                        GlassButton(onClick = onConnect, enabled = !checking, primary = false) {
                            Text(if (checking) "Đang kết nối…" else "Kết nối")
                        }
                    }
                }
            }
        }
    }
}

/** Pin của máy kia kiểu iOS: xanh lá khi đang sạc, đỏ khi ≤15%, còn lại màu chữ; offline thì mờ đi (giá trị lần cuối). */
@Composable
private fun BatteryBadge(pct: Int, charging: Boolean, stale: Boolean) {
    val p = rememberGlassPalette()
    val low = pct <= 15 && !charging
    val fill = when {
        charging -> p.green
        low -> p.red
        else -> p.ink
    }.let { if (stale) it.copy(alpha = 0.4f) else it }
    val outline = p.inkSoft.copy(alpha = if (stale) 0.3f else 0.7f)
    val shape = RoundedCornerShape(4.dp)
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("$pct%", style = MaterialTheme.typography.labelLarge, color = p.inkSoft)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(width = 26.dp, height = 13.dp).clip(shape).border(1.dp, outline, shape).padding(1.5.dp),
            ) {
                Box(
                    Modifier.fillMaxHeight().fillMaxWidth(pct.coerceIn(0, 100) / 100f)
                        .clip(RoundedCornerShape(2.5.dp)).background(fill),
                )
            }
            Box(Modifier.size(width = 2.dp, height = 5.dp).clip(RoundedCornerShape(1.dp)).background(outline))
        }
    }
}
