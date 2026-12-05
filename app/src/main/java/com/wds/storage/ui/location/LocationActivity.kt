package com.wds.storage.ui.location

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material3.Icon
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import com.wds.storage.ui.common.GlassButton
import com.wds.storage.ui.common.StatusDot
import com.wds.storage.ui.common.glass
import androidx.compose.material3.MaterialTheme
import com.wds.storage.ui.common.WdsSwitch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.wds.storage.WdsApplication
import com.wds.storage.location.LocationException
import com.wds.storage.location.LocationFix
import com.wds.storage.location.LocationSession
import com.wds.storage.ui.theme.WdsTheme
import org.osmdroid.config.Configuration
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.Marker
import org.osmdroid.views.overlay.Polygon
import java.io.File
import java.io.IOException
import java.util.Locale

/**
 * Màn hình xem vị trí thời gian thực của một thiết bị đã ghép nối, vẽ trên bản đồ OpenStreetMap (osmdroid).
 * Phiên chỉ mở khi người dùng bấm vào đây và đóng ngay khi rời màn hình (onStop), nên máy kia không phát vị trí lúc không ai xem.
 */
class LocationActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val deviceId = intent.getStringExtra(EXTRA_DEVICE_ID)
        if (deviceId == null) {
            finish()
            return
        }
        // OSM yêu cầu User-Agent riêng của app; bộ nhớ đệm ô bản đồ để trong cacheDir nên không cần quyền lưu trữ.
        Configuration.getInstance().apply {
            userAgentValue = packageName
            osmdroidBasePath = File(cacheDir, "osmdroid")
            osmdroidTileCache = File(cacheDir, "osmdroid/tiles")
        }
        val name = intent.getStringExtra(EXTRA_NAME).orEmpty()
        setContent { WdsTheme { LocationScreen(deviceId, name, onExit = { finish() }) } }
    }

    override fun onStop() {
        // Rời màn hình (về Home, khoá máy…) là dừng theo dõi; DisposableEffect sẽ đóng phiên.
        if (!isChangingConfigurations) finish()
        super.onStop()
    }

    companion object {
        private const val EXTRA_DEVICE_ID = "device_id"
        private const val EXTRA_NAME = "name"

        fun intent(ctx: Context, deviceId: String, name: String): Intent =
            Intent(ctx, LocationActivity::class.java).putExtra(EXTRA_DEVICE_ID, deviceId).putExtra(EXTRA_NAME, name)
    }
}

private fun reasonText(code: String): String = when (code) {
    "not_allowed" -> "Máy kia chưa cho phép thiết bị này xem vị trí. Trên máy kia: Cài đặt → Điều khiển từ xa → bật tên máy này trong danh sách."
    "not_sharing" -> "Máy kia chưa bật chia sẻ vị trí (Cài đặt → Điều khiển từ xa → Chia sẻ vị trí)."
    "no_permission" -> "Máy kia chưa cấp quyền vị trí cho app."
    "gps_off" -> "Dịch vụ vị trí của máy kia đang tắt."
    "stopped" -> "Máy kia đã dừng chia sẻ vị trí."
    "disconnected" -> "Mất kết nối với máy kia."
    else -> "Không mở được phiên vị trí ($code)."
}

@Composable
fun LocationScreen(deviceId: String, deviceName: String, onExit: () -> Unit) {
    val ctx = LocalContext.current
    val container = (ctx.applicationContext as WdsApplication).container
    var status by remember { mutableStateOf("Đang kết nối…") }
    var fix by remember { mutableStateOf<LocationFix?>(null) }
    var follow by remember { mutableStateOf(true) }
    var ended by remember { mutableStateOf(false) }
    var session by remember { mutableStateOf<LocationSession?>(null) }
    var centered by remember { mutableStateOf(false) }

    LaunchedEffect(deviceId) {
        try {
            val s = container.locationClient.open(deviceId)
            session = s
            status = "Đang xác định vị trí của máy kia…"
            val reason = s.run(
                onFix = { fix = it; status = "" },
                onWait = { if (fix == null) status = "Đang xác định vị trí (nếu lâu, máy kia nên ra chỗ thoáng hoặc bật Wi-Fi)…" },
            )
            ended = true
            status = reasonText(reason)
        } catch (e: LocationException) {
            ended = true
            status = reasonText(e.code)
        } catch (e: IOException) {
            ended = true
            status = "Không kết nối được tới máy kia."
        }
    }
    DisposableEffect(deviceId) { onDispose { session?.close() } }

    val map = remember {
        MapView(ctx).apply {
            setTileSource(TileSourceFactory.MAPNIK)
            setMultiTouchControls(true)
            controller.setZoom(4.0)
            controller.setCenter(GeoPoint(16.0, 106.0)) // Việt Nam, trước khi có toạ độ
        }
    }
    val marker = remember { Marker(map).apply { setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM) } }
    val circle = remember {
        Polygon(map).apply {
            fillPaint.color = 0x303B7BFF
            outlinePaint.color = 0xFF4C8DFF.toInt()
            outlinePaint.strokeWidth = 2f
        }
    }
    LaunchedEffect(Unit) {
        map.overlays.add(circle)
        map.overlays.add(marker)
    }

    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        val obs = LifecycleEventObserver { _, e ->
            when (e) {
                Lifecycle.Event.ON_RESUME -> map.onResume()
                Lifecycle.Event.ON_PAUSE -> map.onPause()
                else -> Unit
            }
        }
        lifecycle.addObserver(obs)
        onDispose {
            lifecycle.removeObserver(obs)
            map.onDetach()
        }
    }

    LaunchedEffect(fix) {
        val f = fix ?: return@LaunchedEffect
        val gp = GeoPoint(f.lat, f.lon)
        marker.position = gp
        circle.points = if (f.accuracy > 0) Polygon.pointsAsCircle(gp, f.accuracy) else emptyList()
        if (!centered) {
            centered = true
            map.controller.setZoom(17.0)
            map.controller.setCenter(gp)
        } else if (follow) {
            map.controller.animateTo(gp)
        }
        map.invalidate()
    }

    Box(Modifier.fillMaxSize()) {
        AndroidView(factory = { map }, modifier = Modifier.fillMaxSize())

        // Thanh trên: tên máy + trạng thái trực tiếp + nút thoát, nổi trên bản đồ như một viên kính.
        Column(
            Modifier.align(Alignment.TopCenter).systemBarsPadding().padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                Modifier.fillMaxWidth().mapPanel(CircleShape).padding(start = 20.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        if (deviceName.isBlank()) "Vị trí thiết bị" else deviceName,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        StatusDot(fix != null && !ended)
                        Text(
                            when {
                                ended -> "Đã ngắt"
                                fix != null -> "Trực tiếp"
                                else -> "Đang kết nối"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                GlassButton(onClick = onExit, primary = false) {
                    Icon(Icons.Filled.Close, contentDescription = null)
                    Text("Thoát")
                }
            }
            if (status.isNotEmpty()) {
                Text(
                    status,
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (ended) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.fillMaxWidth().mapPanel(RoundedCornerShape(22.dp)).padding(16.dp),
                )
            }
        }

        // Khối dưới: toạ độ, sai số, tốc độ, công tắc bám theo; ghi công OSM nằm ngay dưới.
        Column(
            Modifier.align(Alignment.BottomCenter).systemBarsPadding().padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            val f = fix
            if (f != null) {
                Column(
                    Modifier.fillMaxWidth().mapPanel(RoundedCornerShape(28.dp)).padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(
                        String.format(Locale.US, "%.6f, %.6f", f.lat, f.lon),
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        if (f.accuracy > 0) {
                            InfoChip("Sai số", "±${f.accuracy.toInt()} m", Modifier.weight(1f))
                        }
                        if (f.speed >= 0) {
                            InfoChip("Tốc độ", String.format(Locale.US, "%.0f km/h", f.speed * 3.6), Modifier.weight(1f))
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Tự bám theo", Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                        GlassButton(
                            onClick = { map.controller.animateTo(GeoPoint(f.lat, f.lon)) },
                            primary = false,
                        ) {
                            Icon(Icons.Filled.MyLocation, contentDescription = null)
                            Text("Về giữa")
                        }
                        WdsSwitch(checked = follow, onCheckedChange = { follow = it })
                    }
                }
            }
            Text(
                "© OpenStreetMap contributors",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.mapPanel(CircleShape).padding(horizontal = 12.dp, vertical = 4.dp),
            )
        }
    }
}

/** Tấm phẳng nổi trên bản đồ: nền đặc + viền mảnh nên chữ luôn đọc được trên mọi màu ô bản đồ. */
@Composable
private fun Modifier.mapPanel(shape: Shape): Modifier = this.glass(shape)

/** Ô nhỏ kiểu kính: nhãn mờ phía trên, giá trị đậm phía dưới. */
@Composable
private fun InfoChip(label: String, value: String, modifier: Modifier = Modifier) {
    Column(
        modifier.glass(RoundedCornerShape(18.dp)).padding(horizontal = 14.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
    }
}
