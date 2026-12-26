package com.wds.storage.ui.devices

import com.wds.storage.R
import com.wds.storage.Loc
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
import androidx.compose.foundation.layout.height
import androidx.compose.ui.graphics.Color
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
import com.wds.storage.ui.common.WdsSwitch
import com.wds.storage.ui.common.iosClickable
import androidx.compose.foundation.shape.CircleShape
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

    /** Trạng thái màn hình các máy khác (từ câu trả lời "status") và các máy đang chờ đổi trạng thái màn hình. */
    val screens: StateFlow<Map<String, com.wds.storage.device.ScreenInfo>> = repo.screens
    val screenBusy = MutableStateFlow<Set<String>>(emptySet())

    /** Bản mới trên GitHub (null nếu không có) và tag đã bị người dùng tắt thẻ nhắc. */
    val update: StateFlow<com.wds.storage.update.UpdateInfo?> = c.updates.available
    val dismissedTag: StateFlow<String?> = c.updates.dismissedTag
    fun dismissUpdate(info: com.wds.storage.update.UpdateInfo) = c.updates.dismiss(info)

    fun ring(id: String) = viewModelScope.launch { message.value = repo.ring(id) }

    fun setScreen(id: String, off: Boolean) = viewModelScope.launch {
        screenBusy.value += id
        val err = repo.setScreen(id, off)
        message.value = err
        if (err == null) repo.refreshStatus(id, markOffline = false)
        screenBusy.value -= id
    }

    fun setBackground(on: Boolean) = c.settings.update { it.copy(backgroundService = on) }

    /** Id thiết bị đang kiểm tra kết nối. */
    val busy = MutableStateFlow<Set<String>>(emptySet())
    val message = MutableStateFlow<String?>(null)

    fun connect(id: String) = viewModelScope.launch {
        busy.value += id
        val ok = repo.refreshStatus(id)
        busy.value -= id
        message.value = if (ok) null else Loc.t(R.string.couldn_t_connect_check_that_the)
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
    val screens by vm.screens.collectAsStateWithLifecycle()
    val screenBusy by vm.screenBusy.collectAsStateWithLifecycle()
    val update by vm.update.collectAsStateWithLifecycle()
    val dismissedTag by vm.dismissedTag.collectAsStateWithLifecycle()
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
            title = Loc.t(R.string.remove, dev.name),
            message = Loc.t(R.string.this_device_will_no_longer_be),
            confirmLabel = Loc.t(R.string.remove_2),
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
                title = Loc.t(R.string.devices),
                progress = titleProgress,
                trailing = { GlassIconButton(Icons.Filled.Tune, Loc.t(R.string.choose_widget), onClick = { picking = true }) },
            )
        },
    ) {
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(16.dp, glassTopInset(), 16.dp, LocalBottomBarPadding.current + 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item { GlassLargeTitle(Loc.t(R.string.devices)) }
            message?.let { m ->
                item { Text(m, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(horizontal = 4.dp)) }
            }
            update?.let { u ->
                if (u.tag != dismissedTag) item(key = "update") {
                    com.wds.storage.update.ui.UpdateBanner(u, onDismiss = { vm.dismissUpdate(u) })
                }
            }
            // Chỉ hiện khi chưa bật xong; bật rồi thì biến mất cho gọn.
            item { UnrestrictedCard(backgroundOn, hideWhenReady = true, onBackgroundChange = vm::setBackground) }
            items(buildWidgetRows(enabledWidgets), key = { row -> row.joinToString { it.id } }) { row ->
                Box(Modifier.popIn()) { WidgetRow(row, widgetData, widgetActions) }
            }
            item { SectionLabel(Loc.t(R.string.paired_devices), Modifier.padding(top = 8.dp)) }
            if (devices.size <= 1) {
                item {
                    Text(
                        Loc.t(R.string.no_devices_are_paired_yet_tap),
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
                        screen = screens[d.id],
                        screenBusy = d.id in screenBusy,
                        onScreen = { off -> vm.setScreen(d.id, off) },
                        onRing = { vm.ring(d.id) },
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
    screen: com.wds.storage.device.ScreenInfo?,
    screenBusy: Boolean,
    onScreen: (off: Boolean) -> Unit,
    onRing: () -> Unit,
) {
    var menu by remember { mutableStateOf(false) }
    val brand = remember(d.name, d.isLocal) { brandOf(d.name, d.isLocal) }
    GlassCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                BrandAvatar(brand, 40.dp)
                Column(Modifier.weight(1f)) {
                    Text(
                        if (d.isLocal) Loc.t(R.string.this_device, d.name) else d.name,
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        StatusDot(d.isOnline)
                        val speed = if (d.isOnline && d.speedBps > 0) " · ${formatSpeed(d.speedBps)}" else ""
                        val chg = if (d.isOnline && !d.isLocal && d.charging && d.batteryPct >= 0) Loc.t(R.string.charging) else ""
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
                            Icon(Icons.Filled.MoreVert, contentDescription = Loc.t(R.string.options))
                        }
                        GlassDropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                            if (d.isOnline) {
                                DropdownMenuItem(
                                    text = { Text(Loc.t(R.string.refresh)) }, enabled = !checking,
                                    onClick = { menu = false; onConnect() },
                                )
                                DropdownMenuItem(
                                    text = { Text(Loc.t(R.string.ring_find)) },
                                    onClick = { menu = false; onRing() },
                                )
                                DropdownMenuItem(
                                    text = { Text(Loc.t(R.string.disconnect)) },
                                    onClick = { menu = false; onDisconnect() },
                                )
                            }
                            DropdownMenuItem(
                                text = { Text(Loc.t(R.string.remove_device), color = MaterialTheme.colorScheme.error) },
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
                GlassProgress(frac, color = if (frac >= 0.9f) pp.red else if (frac >= 0.75f) pp.orange else Color.Unspecified)
            }
            Text(
                Loc.t(R.string.free_of, formatBytes(free), formatBytes(total)),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            if (!d.isLocal) {
                if (d.isOnline) {
                    if (screen != null) ScreenRow(screen, screenBusy, onScreen)
                    val pal = rememberGlassPalette()
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        ActionItem(Icons.Filled.ChatBubble, Loc.t(R.string.message_2), pal.green, Modifier.weight(1f), badge = unread, onClick = onChat)
                        ActionItem(Icons.Filled.Cast, Loc.t(R.string.control), pal.blue, Modifier.weight(1f), onClick = onControl)
                        ActionItem(Icons.Filled.GridView, Loc.t(R.string.wireframe), pal.purple, Modifier.weight(1f), onClick = onControlTree)
                        ActionItem(Icons.Filled.LocationOn, Loc.t(R.string.location), pal.orange, Modifier.weight(1f), onClick = onLocation)
                    }
                } else {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            Loc.t(R.string.open_the_app_on_that_device),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.weight(1f),
                        )
                        GlassButton(onClick = onConnect, enabled = !checking, primary = false) {
                            Text(if (checking) Loc.t(R.string.connecting) else Loc.t(R.string.connect))
                        }
                    }
                }
            }
        }
    }
}

/** Một thao tác nhanh kiểu Control Center: chấm tròn xám nhạt chứa icon cùng màu chữ, nhãn trung tính bên dưới, huy hiệu số nếu có. */
@Composable
private fun ActionItem(
    icon: ImageVector,
    label: String,
    tint: androidx.compose.ui.graphics.Color,
    modifier: Modifier = Modifier,
    badge: Int = 0,
    onClick: () -> Unit,
) {
    val p = rememberGlassPalette()
    Column(
        modifier.iosClickable(onClick = onClick).clip(RoundedCornerShape(16.dp)).padding(vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box {
            Box(Modifier.size(46.dp).clip(CircleShape).background(p.cardHigh), contentAlignment = Alignment.Center) {
                Icon(icon, contentDescription = null, tint = p.ink, modifier = Modifier.size(22.dp))
            }
            if (badge > 0) {
                Box(
                    Modifier.align(Alignment.TopEnd).clip(CircleShape).background(p.red).padding(horizontal = 5.dp, vertical = 1.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(if (badge > 99) "99+" else "$badge", color = p.onInk, style = MaterialTheme.typography.labelSmall)
                }
            }
        }
        Text(label, style = MaterialTheme.typography.labelMedium, color = p.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/**
 * Hàng "Màn hình" kiểu danh sách Cài đặt iOS: vạch ngăn mảnh phía trên, tiêu đề + dòng phụ bên trái, công tắc bên phải.
 * Không còn khung xám lồng trong thẻ, không chấm màu; công tắc bị khoá thì cả công tắc mờ đi nhưng rãnh vẫn thấy rõ.
 */
@Composable
private fun ScreenRow(info: com.wds.storage.device.ScreenInfo, busy: Boolean, onScreen: (off: Boolean) -> Unit) {
    val p = rememberGlassPalette()
    val on = info.mode == 0
    val state = when (info.mode) {
        0 -> Loc.t(R.string.on)
        2 -> Loc.t(R.string.turned_off_remotely)
        else -> Loc.t(R.string.off_2)
    }
    val allowed = if (on) info.canOff else info.canOn
    val hint = when {
        allowed -> state
        on -> Loc.t(R.string.the_other_device_needs_to_enable, state)
        else -> Loc.t(R.string.the_other_device_hasn_t_allowed_2, state)
    }
    Column(Modifier.fillMaxWidth()) {
        Box(Modifier.fillMaxWidth().height(0.5.dp).background(p.line))
        Row(
            Modifier.fillMaxWidth().padding(vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(Modifier.weight(1f)) {
                Text(Loc.t(R.string.screen), style = MaterialTheme.typography.bodyLarge, color = p.ink)
                Text(hint, style = MaterialTheme.typography.bodySmall, color = p.inkSoft, maxLines = 2)
            }
            if (busy) androidx.compose.material3.CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp, color = p.inkSoft)
            else WdsSwitch(checked = on, enabled = allowed, onCheckedChange = { turnOn -> onScreen(!turnOn) })
        }
        Box(Modifier.fillMaxWidth().height(0.5.dp).background(p.line))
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
