package com.wds.storage.ui.widgets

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

enum class WidgetSize(val label: String) { SMALL("Nhỏ"), MEDIUM("Vừa"), LARGE("Lớn") }

/** Mọi loại widget. Thứ tự khai báo = thứ tự hiển thị trên màn hình chính. */
enum class WidgetKind(
    val id: String,
    val title: String,
    val desc: String,
    val size: WidgetSize,
    val icon: ImageVector,
    val defaultOn: Boolean,
) {
    STORAGE("storage", "Dung lượng", "Vòng tròn dùng/trống của các máy online", WidgetSize.SMALL, Icons.Filled.Storage, true),
    BATTERY("battery", "Pin", "Pin của các máy đã ghép nối", WidgetSize.SMALL, Icons.Filled.BatteryChargingFull, true),
    NETWORK("network", "Mạng", "Kiểu kết nối và số máy online", WidgetSize.SMALL, Icons.Filled.Wifi, true),
    SPEED("speed", "Tốc độ", "Tốc độ truyền trực tiếp, kèm biểu đồ", WidgetSize.SMALL, Icons.Filled.Speed, true),
    QUICK("quick", "Thao tác nhanh", "Ghép nối, Tệp, Truyền, Cài đặt", WidgetSize.MEDIUM, Icons.Filled.Bolt, true),
    TRANSFER("transfer", "Đang truyền", "Tiến trình truyền tệp hiện tại", WidgetSize.MEDIUM, Icons.Filled.SwapVert, true),
    DEVICES("devices", "Thiết bị", "Dải biểu tượng các máy và trạng thái", WidgetSize.MEDIUM, Icons.Filled.PhoneAndroid, true),
    CATEGORY("category", "Loại tệp", "Phân bổ dung lượng theo Video/Ảnh/Tài liệu", WidgetSize.LARGE, Icons.Filled.PieChart, true),
    RECENT("recent", "Tệp gần đây", "Các tệp mới thêm", WidgetSize.LARGE, Icons.Filled.Schedule, true),
    SECURITY("security", "Mã hóa", "Số tệp đã mã hóa AES-256", WidgetSize.SMALL, Icons.Filled.Lock, false),
    FILES("files", "Tệp", "Tổng số tệp và dung lượng", WidgetSize.SMALL, Icons.Filled.Folder, false),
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
    SmallShell("Dung lượng", Icons.Filled.Storage, usageColor(f)) {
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
            if (d.totalBytes > 0) "Trống ${formatBytes((d.totalBytes - d.usedBytes).coerceAtLeast(0))}" else "Chưa có máy online",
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
    SmallShell("Pin", Icons.Filled.BatteryChargingFull, p.green) {
        if (list.isEmpty()) {
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                Text("Chưa có dữ liệu pin", style = MaterialTheme.typography.bodySmall, color = p.inkSoft)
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
    SmallShell("Mạng", if (isWifi) Icons.Filled.Wifi else Icons.Filled.SignalCellularAlt, p.indigo) {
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
            if (online) net else "Ngoại tuyến",
            style = MaterialTheme.typography.titleMedium,
            color = p.ink, maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
        Text(
            "${d.onlineRemote}/${d.totalRemote} máy online",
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
    SmallShell("Tốc độ", Icons.Filled.Speed, p.orange, onClick = a.onTransfer) {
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
    SmallShell("Mã hóa", Icons.Filled.Lock, p.green) {
        Spacer(Modifier.weight(1f))
        Text(d.encryptedCount.toString(), style = MaterialTheme.typography.headlineLarge, color = p.ink)
        Text("tệp đã mã hóa AES-256", style = MaterialTheme.typography.bodySmall, color = p.inkSoft, maxLines = 2)
    }
}

@Composable
private fun FilesCountWidget(d: WidgetData, a: WidgetActions) {
    val p = rememberGlassPalette()
    SmallShell("Tệp", Icons.Filled.Folder, p.orange, onClick = a.onFiles) {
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
    WidgetShell("Thao tác nhanh", Icons.Filled.Bolt, p.yellow, Modifier.fillMaxWidth()) {
        Spacer(Modifier.height(10.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            GlassTile(Icons.Filled.Add, "Ghép nối", false, Modifier.weight(1f), a.onPair, p.blue)
            GlassTile(Icons.Filled.Folder, "Tệp", false, Modifier.weight(1f), a.onFiles, p.orange)
            GlassTile(Icons.Filled.SwapVert, "Truyền", false, Modifier.weight(1f), a.onTransfer, p.green)
            GlassTile(Icons.Filled.Settings, "Cài đặt", false, Modifier.weight(1f), a.onSettings, p.inkSoft)
        }
    }
}

private fun directionLabel(dir: String) = when (dir) {
    TransferDirection.UPLOAD -> "Tải lên"
    TransferDirection.COPY -> "Sao chép"
    TransferDirection.MOVE -> "Di chuyển"
    else -> "Tải xuống"
}

@Composable
private fun TransferWidget(d: WidgetData, a: WidgetActions) {
    val p = rememberGlassPalette()
    val active = d.transfers.filter { it.state == TransferState.RUNNING }
        .ifEmpty { d.transfers.filter { it.state in setOf(TransferState.QUEUED, TransferState.WAITING, TransferState.PAUSED) } }
    val cur = active.firstOrNull()
    WidgetShell(
        "Đang truyền", Icons.Filled.SwapVert, p.green, Modifier.fillMaxWidth(),
        trailing = if (active.size > 1) "+${active.size - 1} nữa" else null,
        onClick = a.onTransfer,
    ) {
        Spacer(Modifier.height(10.dp))
        if (cur == null) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Icon(Icons.Filled.CheckCircle, contentDescription = null, tint = p.green, modifier = Modifier.size(28.dp))
                Column {
                    Text("Không có tiến trình nào", style = MaterialTheme.typography.titleMedium, color = p.ink)
                    Text("Mọi tệp đã truyền xong", style = MaterialTheme.typography.bodySmall, color = p.inkSoft)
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
        "Thiết bị", Icons.Filled.PhoneAndroid, p.blue, Modifier.fillMaxWidth(),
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
                        if (dev.isLocal) "Máy này" else dev.name,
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
        "Loại tệp", Icons.Filled.PieChart, p.purple, Modifier.fillMaxWidth(),
        trailing = "${d.files.size} tệp", onClick = a.onFiles,
    ) {
        Spacer(Modifier.height(8.dp))
        Text(formatBytes(total), style = MaterialTheme.typography.headlineMedium, color = p.ink)
        Spacer(Modifier.height(10.dp))
        if (total <= 0L) {
            Text("Chưa có tệp nào.", style = MaterialTheme.typography.bodySmall, color = p.inkSoft)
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
    WidgetShell("Tệp gần đây", Icons.Filled.Schedule, p.pink, Modifier.fillMaxWidth(), onClick = a.onFiles) {
        Spacer(Modifier.height(6.dp))
        if (recent.isEmpty()) {
            Text("Chưa có tệp nào.", style = MaterialTheme.typography.bodySmall, color = p.inkSoft, modifier = Modifier.padding(vertical = 8.dp))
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
        title = { Text("Widget màn hình chính") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                WidgetSize.entries.forEach { size ->
                    Text(
                        "Cỡ ${size.label.lowercase()}",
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
        confirmButton = { GlassTextButton(onClick = onDismiss) { Text("Xong", fontWeight = FontWeight.SemiBold) } },
        dismissButton = { GlassTextButton(onClick = { onChange(WidgetPrefs.defaults()) }) { Text("Mặc định") } },
    )
}
