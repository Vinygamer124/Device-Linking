package com.wds.storage.ui.widgets

import androidx.annotation.StringRes
import com.wds.storage.R
import com.wds.storage.Loc
import com.wds.storage.ui.common.GlassAlertDialog
import com.wds.storage.ui.common.GlassTextButton
import android.content.Context
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.BatteryChargingFull
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.PieChart
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.SignalCellularAlt
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.SwapVert
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.wds.storage.database.DeviceEntity
import com.wds.storage.database.FileEntity
import com.wds.storage.database.TransferDirection
import com.wds.storage.database.TransferEntity
import com.wds.storage.database.TransferState
import com.wds.storage.ui.common.BrandAvatar
import com.wds.storage.ui.common.FileCategory
import com.wds.storage.ui.common.GlassCard
import com.wds.storage.ui.common.GlassProgress
import com.wds.storage.ui.common.GlassTile
import com.wds.storage.ui.common.StatusDot
import com.wds.storage.ui.common.WdsSwitch
import com.wds.storage.ui.common.brandOf
import com.wds.storage.ui.common.formatBytes
import com.wds.storage.ui.common.formatEta
import com.wds.storage.ui.common.formatRelative
import com.wds.storage.ui.common.formatSpeed
import com.wds.storage.ui.common.iosClickable
import com.wds.storage.ui.common.rememberGlassPalette
import kotlinx.coroutines.delay

// ---------------------------------------------------------------------------------------------
// Danh mục widget
// ---------------------------------------------------------------------------------------------

enum class WidgetSize(@StringRes val labelRes: Int) {
    SMALL(R.string.small), MEDIUM(R.string.medium), LARGE(R.string.large);

    val label: String get() = Loc.t(labelRes)
}

/** Mọi loại widget. Thứ tự khai báo = thứ tự hiển thị trên màn hình chính. */
enum class WidgetKind(
    val id: String,
    @StringRes val titleRes: Int,
    @StringRes val descRes: Int,
    val size: WidgetSize,
    val icon: ImageVector,
    val defaultOn: Boolean,
) {
    STORAGE("storage", R.string.storage, R.string.used_free_circle_for_online_devices, WidgetSize.SMALL, Icons.Filled.Storage, true),
    BATTERY("battery", R.string.battery_label, R.string.battery_of_paired_devices, WidgetSize.SMALL, Icons.Filled.BatteryChargingFull, true),
    NETWORK("network", R.string.network, R.string.connection_type_and_number_of_devices, WidgetSize.SMALL, Icons.Filled.Wifi, true),
    SPEED("speed", R.string.speed, R.string.live_transfer_speed_with_a_graph, WidgetSize.SMALL, Icons.Filled.Speed, true),
    QUICK("quick", R.string.quick_actions, R.string.pair_files_transfers_settings, WidgetSize.MEDIUM, Icons.Filled.Bolt, true),
    TRANSFER("transfer", R.string.transferring, R.string.progress_of_the_current_file_transfer, WidgetSize.MEDIUM, Icons.Filled.SwapVert, true),
    DEVICES("devices", R.string.devices, R.string.a_strip_of_device_icons_and, WidgetSize.MEDIUM, Icons.Filled.PhoneAndroid, true),
    CATEGORY("category", R.string.file_types, R.string.storage_breakdown_by_video_photos_docume, WidgetSize.LARGE, Icons.Filled.PieChart, true),
    RECENT("recent", R.string.recent_files, R.string.newly_added_files, WidgetSize.LARGE, Icons.Filled.Schedule, true),
    SECURITY("security", R.string.encryption, R.string.number_of_aes_256_encrypted_files, WidgetSize.SMALL, Icons.Filled.Lock, false),
    FILES("files", R.string.files, R.string.total_number_of_files_and_storage, WidgetSize.SMALL, Icons.Filled.Folder, false);

    val title: String get() = Loc.t(titleRes)
    val desc: String get() = Loc.t(descRes)
}

/** Lưu widget nào đang bật (SharedPreferences, không đụng tới cơ sở dữ liệu/cài đặt chính). */
object WidgetPrefs {
    private const val FILE = "wds_widgets"
    private const val KEY = "enabled_v1"

    fun defaults(): Set<String> = WidgetKind.entries.filter { it.defaultOn }.map { it.id }.toSet()

    fun load(ctx: Context): Set<String> =
        ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE).getString(KEY, null)
            ?.split(',')?.filter { it.isNotBlank() }?.toSet()
            ?: defaults()

    fun save(ctx: Context, enabled: Set<String>) {
        ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().putString(KEY, enabled.joinToString(",")).apply()
    }
}

/** Dữ liệu cấp cho mọi widget. */
class WidgetData(
    val devices: List<DeviceEntity>,
    val onlineRemote: Int,
    val totalRemote: Int,
    val totalBytes: Long,
    val usedBytes: Long,
    val network: String,
    val transfers: List<TransferEntity>,
    val files: List<FileEntity>,
    val encryptedCount: Int,
)

class WidgetActions(
    val onPair: () -> Unit,
    val onFiles: () -> Unit,
    val onTransfer: () -> Unit,
    val onSettings: () -> Unit,
)

/** Gom widget nhỏ liền kề thành từng cặp; vừa/lớn chiếm cả hàng. */
fun buildWidgetRows(enabled: Set<String>): List<List<WidgetKind>> {
    val rows = mutableListOf<List<WidgetKind>>()
    var pending: WidgetKind? = null
    for (k in WidgetKind.entries) {
        if (k.id !in enabled) continue
        if (k.size == WidgetSize.SMALL) {
            val first = pending
            if (first == null) pending = k else { rows += listOf(first, k); pending = null }
        } else {
            pending?.let { rows += listOf(it); pending = null }
            rows += listOf(k)
        }
    }
    pending?.let { rows += listOf(it) }
    return rows
}

/** Một hàng widget: 1–2 widget nhỏ cạnh nhau, hoặc 1 widget vừa/lớn. */
@Composable
fun WidgetRow(row: List<WidgetKind>, data: WidgetData, actions: WidgetActions) {
    if (row.first().size == WidgetSize.SMALL) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            row.forEach { k -> Box(Modifier.weight(1f).aspectRatio(1f)) { Widget(k, data, actions) } }
            if (row.size == 1) Spacer(Modifier.weight(1f))
        }
    } else {
        Widget(row.first(), data, actions)
    }
}

@Composable
fun Widget(kind: WidgetKind, d: WidgetData, a: WidgetActions) {
    when (kind) {
        WidgetKind.STORAGE -> StorageWidget(d)
        WidgetKind.BATTERY -> BatteryWidget(d)
        WidgetKind.NETWORK -> NetworkWidget(d)
        WidgetKind.SPEED -> SpeedWidget(d, a)
        WidgetKind.QUICK -> QuickActionsWidget(a)
        WidgetKind.TRANSFER -> TransferWidget(d, a)
        WidgetKind.DEVICES -> DevicesWidget(d)
        WidgetKind.CATEGORY -> CategoryWidget(d, a)
        WidgetKind.RECENT -> RecentFilesWidget(d, a)
        WidgetKind.SECURITY -> SecurityWidget(d)
        WidgetKind.FILES -> FilesCountWidget(d, a)
    }
}

// ---------------------------------------------------------------------------------------------
// Khung widget + vẽ
// ---------------------------------------------------------------------------------------------

private val WidgetShape = RoundedCornerShape(28.dp)

@Composable
private fun WidgetShell(
    title: String,
    icon: ImageVector,
    tint: Color,
    modifier: Modifier = Modifier,
    trailing: String? = null,
    onClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val p = rememberGlassPalette()
    GlassCard(modifier.let { if (onClick != null) it.iosClickable(onClick = onClick) else it }, WidgetShape) {
        Column(Modifier.fillMaxWidth().fillMaxHeightIfBounded().padding(18.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(16.dp))
                Text(
                    title,
                    color = tint,
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    modifier = Modifier.weight(1f),
                )
                if (trailing != null) {
                    Text(trailing, color = p.inkSoft, style = MaterialTheme.typography.bodySmall, maxLines = 1)
                }
            }
            content()
        }
    }
}

/** Widget nhỏ nằm trong ô vuông có sẵn chiều cao -> điền đầy; widget vừa/lớn tự co theo nội dung. */
private fun Modifier.fillMaxHeightIfBounded(): Modifier = this.then(Modifier.fillMaxHeight())

@Composable
private fun SmallShell(
    title: String,
    icon: ImageVector,
    tint: Color,
    onClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) = WidgetShell(title, icon, tint, Modifier.fillMaxWidth().fillMaxHeight(), onClick = onClick, content = content)

@Composable
private fun Ring(
    progress: Float,
    color: Color,
    modifier: Modifier = Modifier,
    stroke: Dp = 10.dp,
    content: @Composable () -> Unit = {},
) {
    val p = rememberGlassPalette()
    val anim by animateFloatAsState(progress.coerceIn(0f, 1f), tween(700), label = "ring")
    Box(modifier, contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxWidth().fillMaxHeight()) {
            val sw = stroke.toPx()
            val dia = size.minDimension - sw
            val tl = Offset((size.width - dia) / 2f, (size.height - dia) / 2f)
            val sz = Size(dia, dia)
            drawArc(p.cardHigh, 0f, 360f, false, tl, sz, style = Stroke(sw))
            if (anim > 0.001f) drawArc(color, -90f, 360f * anim, false, tl, sz, style = Stroke(sw, cap = StrokeCap.Round))
        }
        content()
    }
}

/** Màu theo mức đầy: <75% xanh, <90% cam, còn lại đỏ. */
@Composable
private fun usageColor(fraction: Float): Color {
    val p = rememberGlassPalette()
    return when {
        fraction >= 0.9f -> p.red
        fraction >= 0.75f -> p.orange
        else -> p.blue
    }
}

// ---------------------------------------------------------------------------------------------
// Widget nhỏ
// ---------------------------------------------------------------------------------------------

@Composable
private fun StorageWidget(d: WidgetData) {
    val p = rememberGlassPalette()
    val f = if (d.totalBytes > 0) d.usedBytes.toFloat() / d.totalBytes else 0f
    SmallShell(Loc.t(R.string.storage), Icons.Filled.Storage, usageColor(f)) {
        Box(Modifier.weight(1f).fillMaxWidth().padding(vertical = 6.dp), contentAlignment = Alignment.Center) {
            Ring(f, usageColor(f), Modifier.fillMaxHeight().aspectRatio(1f), stroke = 9.dp) {
                Text(
                    if (d.totalBytes > 0) "${(f * 100).toInt()}%" else "—",
                    style = MaterialTheme.typography.titleLarge,
                    color = p.ink,
                )
            }
        }
        Text(
            if (d.totalBytes > 0) Loc.t(R.string.free_2, formatBytes((d.totalBytes - d.usedBytes).coerceAtLeast(0))) else Loc.t(R.string.no_devices_online),
            style = MaterialTheme.typography.bodySmall,
            color = p.inkSoft,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun BatteryWidget(d: WidgetData) {
    val p = rememberGlassPalette()
    val list = d.devices.filter { !it.isLocal && it.batteryPct >= 0 }.take(3)
    SmallShell(Loc.t(R.string.battery_label), Icons.Filled.BatteryChargingFull, p.green) {
        if (list.isEmpty()) {
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                Text(Loc.t(R.string.no_battery_data_yet), style = MaterialTheme.typography.bodySmall, color = p.inkSoft)
            }
        } else {
            Column(Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.SpaceEvenly) {
                list.forEach { dev ->
                    val low = dev.batteryPct <= 15 && !dev.charging
                    val c = when {
                        dev.charging -> p.green
                        low -> p.red
                        else -> p.blue
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                dev.name,
                                modifier = Modifier.weight(1f),
                                style = MaterialTheme.typography.bodySmall,
                                color = p.ink,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                "${dev.batteryPct}%",
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.SemiBold,
                                color = if (dev.isOnline) c else p.inkSoft,
                            )
                        }
                        GlassProgress(dev.batteryPct / 100f, color = if (dev.isOnline) c else p.inkSoft)
                    }
                }
            }
        }
    }
}

@Composable
private fun NetworkWidget(d: WidgetData) {
    val p = rememberGlassPalette()
    val net = d.network.trim()
    val isWifi = net.contains("wi", ignoreCase = true)
    val online = net.isNotEmpty()
    SmallShell(Loc.t(R.string.network), if (isWifi) Icons.Filled.Wifi else Icons.Filled.SignalCellularAlt, p.indigo) {
        Spacer(Modifier.weight(1f))
        Box(
            Modifier.size(44.dp).clip(CircleShape).background(p.indigo.copy(alpha = if (p.dark) 0.25f else 0.14f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                if (isWifi) Icons.Filled.Wifi else Icons.Filled.SignalCellularAlt,
                contentDescription = null, tint = p.indigo, modifier = Modifier.size(24.dp),
            )
        }
        Spacer(Modifier.height(10.dp))
        Text(
            if (online) net else Loc.t(R.string.offline),
            style = MaterialTheme.typography.titleMedium,
            color = p.ink, maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
        Text(
            Loc.t(R.string.devices_online_2, d.onlineRemote, d.totalRemote),
            style = MaterialTheme.typography.bodySmall, color = p.inkSoft, maxLines = 1,
        )
    }
}

@Composable
private fun SpeedWidget(d: WidgetData, a: WidgetActions) {
    val p = rememberGlassPalette()
    val current = d.transfers.filter { it.state == TransferState.RUNNING }.sumOf { it.speedBps }
    val latest by rememberUpdatedState(current)
    val samples = remember { mutableStateListOf<Long>().apply { repeat(20) { add(0L) } } }
    LaunchedEffect(Unit) {
        while (true) {
            samples.add(latest)
            while (samples.size > 20) samples.removeAt(0)
            delay(1_000)
        }
    }
    SmallShell(Loc.t(R.string.speed), Icons.Filled.Speed, p.orange, onClick = a.onTransfer) {
        Spacer(Modifier.weight(1f))
        Text(
            formatSpeed(current),
            style = MaterialTheme.typography.titleLarge,
            color = p.ink, maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(8.dp))
        val peak = (samples.maxOrNull() ?: 0L).coerceAtLeast(1L).toFloat()
        val bar = p.orange
        val track = p.cardHigh
        Canvas(Modifier.fillMaxWidth().height(34.dp)) {
            val n = samples.size
            val gap = 3.dp.toPx()
            val w = (size.width - gap * (n - 1)) / n
            samples.forEachIndexed { i, v ->
                val h = (size.height * (v / peak)).coerceAtLeast(3.dp.toPx())
                drawRoundRect(
                    color = if (v > 0) bar else track,
                    topLeft = Offset(i * (w + gap), size.height - h),
                    size = Size(w, h),
                    cornerRadius = CornerRadius(w / 2f, w / 2f),
                )
            }
        }
    }
}

@Composable
private fun SecurityWidget(d: WidgetData) {
    val p = rememberGlassPalette()
    SmallShell(Loc.t(R.string.encryption), Icons.Filled.Lock, p.green) {
        Spacer(Modifier.weight(1f))
        Text(d.encryptedCount.toString(), style = MaterialTheme.typography.headlineLarge, color = p.ink)
        Text(Loc.t(R.string.aes_256_encrypted_files), style = MaterialTheme.typography.bodySmall, color = p.inkSoft, maxLines = 2)
    }
}

@Composable
private fun FilesCountWidget(d: WidgetData, a: WidgetActions) {
    val p = rememberGlassPalette()
    SmallShell(Loc.t(R.string.files), Icons.Filled.Folder, p.orange, onClick = a.onFiles) {
        Spacer(Modifier.weight(1f))
        Text(d.files.size.toString(), style = MaterialTheme.typography.headlineLarge, color = p.ink)
        Text(
            formatBytes(d.files.sumOf { it.size }),
            style = MaterialTheme.typography.bodySmall, color = p.inkSoft, maxLines = 1,
        )
    }
}

// ---------------------------------------------------------------------------------------------
// Widget vừa
// ---------------------------------------------------------------------------------------------

@Composable
private fun QuickActionsWidget(a: WidgetActions) {
    val p = rememberGlassPalette()
    WidgetShell(Loc.t(R.string.quick_actions), Icons.Filled.Bolt, p.yellow, Modifier.fillMaxWidth()) {
        Spacer(Modifier.height(10.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            GlassTile(Icons.Filled.Add, Loc.t(R.string.pair), false, Modifier.weight(1f), a.onPair, p.blue)
            GlassTile(Icons.Filled.Folder, Loc.t(R.string.files), false, Modifier.weight(1f), a.onFiles, p.orange)
            GlassTile(Icons.Filled.SwapVert, Loc.t(R.string.transfers), false, Modifier.weight(1f), a.onTransfer, p.green)
            GlassTile(Icons.Filled.Settings, Loc.t(R.string.settings), false, Modifier.weight(1f), a.onSettings, p.inkSoft)
        }
    }
}

private fun directionLabel(dir: String) = when (dir) {
    TransferDirection.UPLOAD -> Loc.t(R.string.upload)
    TransferDirection.COPY -> Loc.t(R.string.copy)
    TransferDirection.MOVE -> Loc.t(R.string.move)
    else -> Loc.t(R.string.download)
}

@Composable
private fun TransferWidget(d: WidgetData, a: WidgetActions) {
    val p = rememberGlassPalette()
    val active = d.transfers.filter { it.state == TransferState.RUNNING }
        .ifEmpty { d.transfers.filter { it.state in setOf(TransferState.QUEUED, TransferState.WAITING, TransferState.PAUSED) } }
    val cur = active.firstOrNull()
    WidgetShell(
        Loc.t(R.string.transferring), Icons.Filled.SwapVert, p.green, Modifier.fillMaxWidth(),
        trailing = if (active.size > 1) Loc.t(R.string.more, active.size - 1) else null,
        onClick = a.onTransfer,
    ) {
        Spacer(Modifier.height(10.dp))
        if (cur == null) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Icon(Icons.Filled.CheckCircle, contentDescription = null, tint = p.green, modifier = Modifier.size(28.dp))
                Column {
                    Text(Loc.t(R.string.no_transfers_in_progress_2), style = MaterialTheme.typography.titleMedium, color = p.ink)
                    Text(Loc.t(R.string.all_files_have_finished_transferring), style = MaterialTheme.typography.bodySmall, color = p.inkSoft)
                }
            }
        } else {
            val f = if (cur.totalBytes > 0) cur.transferredBytes.toFloat() / cur.totalBytes else 0f
            Text(
                "${directionLabel(cur.direction)} · ${cur.displayName}",
                style = MaterialTheme.typography.titleSmall, color = p.ink, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(8.dp))
            GlassProgress(f, color = p.green)
            Spacer(Modifier.height(6.dp))
            Row {
                Text(
                    "${(f * 100).toInt()}% · ${formatBytes(cur.transferredBytes)} / ${formatBytes(cur.totalBytes)}",
                    style = MaterialTheme.typography.bodySmall, color = p.inkSoft, modifier = Modifier.weight(1f), maxLines = 1,
                )
                Text(
                    "${formatSpeed(cur.speedBps)} · ${formatEta(cur.totalBytes - cur.transferredBytes, cur.speedBps)}",
                    style = MaterialTheme.typography.bodySmall, color = p.inkSoft, maxLines = 1,
                )
            }
        }
    }
}

@Composable
private fun DevicesWidget(d: WidgetData) {
    val p = rememberGlassPalette()
    WidgetShell(
        Loc.t(R.string.devices), Icons.Filled.PhoneAndroid, p.blue, Modifier.fillMaxWidth(),
        trailing = "${d.onlineRemote}/${d.totalRemote} online",
    ) {
        Spacer(Modifier.height(12.dp))
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            d.devices.forEach { dev ->
                val brand = remember(dev.name, dev.isLocal) { brandOf(dev.name, dev.isLocal) }
                Column(Modifier.width(62.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Box {
                        BrandAvatar(brand, 48.dp)
                        Box(
                            Modifier.align(Alignment.BottomEnd).size(16.dp).clip(CircleShape).background(p.card),
                            contentAlignment = Alignment.Center,
                        ) { StatusDot(dev.isOnline) }
                    }
                    Text(
                        if (dev.isLocal) Loc.t(R.string.this_device_3) else dev.name,
                        style = MaterialTheme.typography.labelMedium, color = p.ink,
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        if (!dev.isLocal && dev.batteryPct >= 0) "${dev.batteryPct}%" else if (dev.isOnline) "Online" else "Offline",
                        style = MaterialTheme.typography.labelSmall, color = p.inkSoft, maxLines = 1,
                    )
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------------------------
// Widget lớn
// ---------------------------------------------------------------------------------------------

private fun categoryIcon(c: FileCategory): ImageVector = when (c) {
    FileCategory.VIDEO -> Icons.Filled.Videocam
    FileCategory.IMAGE -> Icons.Filled.Image
    FileCategory.DOCUMENT -> Icons.Filled.Description
    else -> Icons.Filled.AttachFile
}

@Composable
private fun categoryColor(c: FileCategory): Color {
    val p = rememberGlassPalette()
    return when (c) {
        FileCategory.VIDEO -> p.purple
        FileCategory.IMAGE -> p.orange
        FileCategory.DOCUMENT -> p.blue
        else -> p.inkSoft
    }
}

@Composable
private fun CategoryWidget(d: WidgetData, a: WidgetActions) {
    val p = rememberGlassPalette()
    val cats = listOf(FileCategory.VIDEO, FileCategory.IMAGE, FileCategory.DOCUMENT, FileCategory.OTHER)
    val sums = remember(d.files) {
        val m = cats.associateWith { 0L }.toMutableMap()
        val n = cats.associateWith { 0 }.toMutableMap()
        d.files.forEach { f ->
            val c = FileCategory.of(f.mimeType)
            m[c] = (m[c] ?: 0L) + f.size
            n[c] = (n[c] ?: 0) + 1
        }
        m to n
    }
    val total = sums.first.values.sum()
    WidgetShell(
        Loc.t(R.string.file_types), Icons.Filled.PieChart, p.purple, Modifier.fillMaxWidth(),
        trailing = Loc.t(R.string.files_3, d.files.size), onClick = a.onFiles,
    ) {
        Spacer(Modifier.height(8.dp))
        Text(formatBytes(total), style = MaterialTheme.typography.headlineMedium, color = p.ink)
        Spacer(Modifier.height(10.dp))
        if (total <= 0L) {
            Text(Loc.t(R.string.no_files_yet), style = MaterialTheme.typography.bodySmall, color = p.inkSoft)
        } else {
            Row(Modifier.fillMaxWidth().height(12.dp).clip(CircleShape), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                cats.forEach { c ->
                    val v = sums.first[c] ?: 0L
                    if (v > 0) Box(Modifier.weight(v.toFloat() / total).fillMaxHeight().background(categoryColor(c)))
                }
            }
            Spacer(Modifier.height(12.dp))
            cats.forEach { c ->
                Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(10.dp).clip(CircleShape).background(categoryColor(c)))
                    Spacer(Modifier.width(10.dp))
                    Text(c.label, style = MaterialTheme.typography.bodyMedium, color = p.ink, modifier = Modifier.weight(1f))
                    Text(
                        "${sums.second[c] ?: 0} · ${formatBytes(sums.first[c] ?: 0L)}",
                        style = MaterialTheme.typography.bodySmall, color = p.inkSoft,
                    )
                }
            }
        }
    }
}

@Composable
private fun RecentFilesWidget(d: WidgetData, a: WidgetActions) {
    val p = rememberGlassPalette()
    val recent = remember(d.files) { d.files.sortedByDescending { it.createdAt }.take(4) }
    WidgetShell(Loc.t(R.string.recent_files), Icons.Filled.Schedule, p.pink, Modifier.fillMaxWidth(), onClick = a.onFiles) {
        Spacer(Modifier.height(6.dp))
        if (recent.isEmpty()) {
            Text(Loc.t(R.string.no_files_yet), style = MaterialTheme.typography.bodySmall, color = p.inkSoft, modifier = Modifier.padding(vertical = 8.dp))
        }
        recent.forEachIndexed { i, f ->
            val c = FileCategory.of(f.mimeType)
            val col = categoryColor(c)
            if (i > 0) HorizontalDivider(Modifier.padding(start = 46.dp), thickness = 0.5.dp, color = p.line)
            Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier.size(34.dp).clip(RoundedCornerShape(8.dp)).background(col.copy(alpha = if (p.dark) 0.25f else 0.14f)),
                    contentAlignment = Alignment.Center,
                ) { Icon(categoryIcon(c), contentDescription = null, tint = col, modifier = Modifier.size(20.dp)) }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(f.originalName, style = MaterialTheme.typography.bodyLarge, color = p.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        "${formatBytes(f.size)} · ${formatRelative(f.createdAt)}",
                        style = MaterialTheme.typography.bodySmall, color = p.inkSoft, maxLines = 1,
                    )
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------------------------
// Hộp thoại chọn widget
// ---------------------------------------------------------------------------------------------

@Composable
fun WidgetPickerDialog(
    enabled: Set<String>,
    onChange: (Set<String>) -> Unit,
    onDismiss: () -> Unit,
) {
    val p = rememberGlassPalette()
    GlassAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(Loc.t(R.string.home_screen_widgets)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                WidgetSize.entries.forEach { size ->
                    Text(
                        Loc.t(R.string.size, size.label.lowercase()),
                        style = MaterialTheme.typography.bodySmall, color = p.inkSoft, fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(top = 10.dp, bottom = 2.dp),
                    )
                    WidgetKind.entries.filter { it.size == size }.forEach { k ->
                        Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                            Box(
                                Modifier.size(34.dp).clip(RoundedCornerShape(8.dp)).background(p.accentSoft),
                                contentAlignment = Alignment.Center,
                            ) { Icon(k.icon, contentDescription = null, tint = p.blue, modifier = Modifier.size(20.dp)) }
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(k.title, style = MaterialTheme.typography.bodyLarge, color = p.ink)
                                Text(k.desc, style = MaterialTheme.typography.bodySmall, color = p.inkSoft)
                            }
                            WdsSwitch(checked = k.id in enabled, onCheckedChange = { on ->
                                onChange(if (on) enabled + k.id else enabled - k.id)
                            })
                        }
                    }
                }
            }
        },
        confirmButton = { GlassTextButton(onClick = onDismiss) { Text(Loc.t(R.string.done_label), fontWeight = FontWeight.SemiBold) } },
        dismissButton = { GlassTextButton(onClick = { onChange(WidgetPrefs.defaults()) }) { Text(Loc.t(R.string.default_label)) } },
    )
}
