package com.wds.storage.ui.location

import com.wds.storage.ui.common.elastic
import androidx.annotation.StringRes
import com.wds.storage.R
import com.wds.storage.Loc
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
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.Navigation
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.size
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import android.net.Uri
import com.wds.storage.ui.common.rememberGlassPalette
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
import com.wds.storage.location.OfflineTiles
import com.wds.storage.ui.theme.WdsTheme
import org.osmdroid.config.Configuration
import org.osmdroid.tileprovider.tilesource.OnlineTileSourceBase
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.util.MapTileIndex
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.Overlay
import org.osmdroid.views.overlay.Polygon
import java.io.File
import java.io.IOException
import java.util.Locale

/**
 * Màn hình xem vị trí thời gian thực của một thiết bị đã ghép nối, vẽ trên bản đồ OpenStreetMap (osmdroid).
 * Phiên chỉ mở khi người dùng bấm vào đây và đóng ngay khi rời màn hình (onStop), nên máy kia không phát vị trí lúc không ai xem.
 */
class LocationActivity : ComponentActivity() {
    override fun attachBaseContext(newBase: android.content.Context) {
        super.attachBaseContext(newBase)
        com.wds.storage.ui.theme.DisplayPrefs.overrideFor(newBase)?.let(::applyOverrideConfiguration)
    }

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
    "notifications_off" -> Loc.t(R.string.other_device_notifications_off)
    "not_allowed" -> Loc.t(R.string.the_other_device_hasn_t_allowed_3)
    "not_sharing" -> Loc.t(R.string.the_other_device_hasn_t_turned)
    "no_permission" -> Loc.t(R.string.the_other_device_hasn_t_granted)
    "gps_off" -> Loc.t(R.string.location_services_are_off_on_the)
    "stopped" -> Loc.t(R.string.the_other_device_stopped_sharing_its)
    "disconnected" -> Loc.t(R.string.lost_connection_to_the_other_device)
    else -> Loc.t(R.string.couldn_t_open_the_location_session, code)
}

@Composable
fun LocationScreen(deviceId: String, deviceName: String, onExit: () -> Unit) {
    val ctx = LocalContext.current
    val container = (ctx.applicationContext as WdsApplication).container
    var status by remember { mutableStateOf(Loc.t(R.string.connecting)) }
    var fix by remember { mutableStateOf<LocationFix?>(null) }
    var follow by remember { mutableStateOf(true) }
    var ended by remember { mutableStateOf(false) }
    var session by remember { mutableStateOf<LocationSession?>(null) }
    var centered by remember { mutableStateOf(false) }

    LaunchedEffect(deviceId) {
        try {
            val s = container.locationClient.open(deviceId)
            session = s
            status = Loc.t(R.string.locating_the_other_device)
            val reason = s.run(
                onFix = { fix = it; status = "" },
                onWait = { if (fix == null) status = Loc.t(R.string.locating_if_it_takes_long_the) },
            )
            ended = true
            status = reasonText(reason)
        } catch (e: LocationException) {
            ended = true
            status = reasonText(e.code)
        } catch (e: IOException) {
            ended = true
            status = Loc.t(R.string.couldn_t_connect_to_the_other)
        }
    }
    DisposableEffect(deviceId) { onDispose { session?.close() } }

    val pal = rememberGlassPalette()
    var styleIdx by remember { mutableStateOf(if (pal.dark) 1 else 0) }
    var showStyles by remember { mutableStateOf(false) }
    val style = MapStyles.all[styleIdx]

    // Nếu có app Offline Map, kiểu Sáng/Tối lấy ô offline trước; vùng chưa tải vẫn lấy từ mạng.
    val offline = remember { OfflineTiles.isAvailable(ctx) }
    val map = remember {
        val satellite = MapStyles.all.last().source.name()
        MapView(ctx, OfflineTiles.tileProvider(ctx, MapStyles.all[styleIdx].source, satellite)).apply {
            setTileSource(MapStyles.all[styleIdx].source)
            setMultiTouchControls(true)
            setTilesScaledToDpi(true) // chữ trên ô bản đồ đủ lớn trên màn hình độ phân giải cao
            zoomController.setVisibility(org.osmdroid.views.CustomZoomButtonsController.Visibility.NEVER) // dùng cử chỉ, bỏ nút +/- cũ
            controller.setZoom(4.0)
            controller.setCenter(GeoPoint(16.0, 106.0)) // Việt Nam, trước khi có toạ độ
        }
    }
    LaunchedEffect(styleIdx) {
        map.setTileSource(style.source)
        map.overlayManager.tilesOverlay.setColorFilter(if (style.invert) org.osmdroid.views.overlay.TilesOverlay.INVERT_COLORS else null)
        map.invalidate()
    }
    val puck = remember { PuckOverlay(ctx.resources.displayMetrics.density) }
    val circle = remember {
        Polygon(map).apply {
            fillPaint.color = 0x223B7BFF
            outlinePaint.color = 0x884C8DFF.toInt()
            outlinePaint.strokeWidth = 1.5f
        }
    }
    LaunchedEffect(Unit) {
        map.overlays.add(circle)
        map.overlays.add(puck)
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
        puck.position = gp
        puck.bearing = if (f.bearing >= 0 && f.speed > 0.8) f.bearing.toFloat() else -1f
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

        // Thanh trên: nút quay lại tròn + viên thuốc tên máy/trạng thái trực tiếp.
        Column(
            Modifier.align(Alignment.TopCenter).systemBarsPadding().padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                MapRoundButton(Icons.Filled.Close, Loc.t(R.string.exit), onClick = onExit)
                Row(
                    Modifier.weight(1f).mapPanel(CircleShape).padding(horizontal = 18.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            if (deviceName.isBlank()) Loc.t(R.string.device_location) else deviceName,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            when {
                                ended -> Loc.t(R.string.disconnected)
                                fix != null -> Loc.t(R.string.live)
                                else -> Loc.t(R.string.connecting)
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    StatusDot(fix != null && !ended)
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

        // Cột nút nổi bên phải: kiểu bản đồ, về giữa, mở ứng dụng bản đồ khác.
        Column(
            Modifier.align(Alignment.CenterEnd).systemBarsPadding().padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            horizontalAlignment = Alignment.End,
        ) {
            if (showStyles) {
                Row(Modifier.mapPanel(CircleShape).padding(4.dp), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                    MapStyles.all.forEachIndexed { i, st ->
                        val sel = i == styleIdx
                        Text(
                            st.label,
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = if (sel) FontWeight.SemiBold else FontWeight.Medium,
                            color = if (sel) pal.onInk else MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.clip(CircleShape)
                                .background(if (sel) pal.blueFill else Color.Transparent)
                                .clickable { styleIdx = i; showStyles = false }
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                        )
                    }
                }
            }
            MapRoundButton(Icons.Filled.Layers, Loc.t(R.string.map_style)) { showStyles = !showStyles }
            fix?.let { f ->
                MapRoundButton(Icons.Filled.MyLocation, Loc.t(R.string.re_center)) {
                    map.controller.animateTo(GeoPoint(f.lat, f.lon))
                    map.controller.setZoom(17.0)
                }
                MapRoundButton(Icons.Filled.Navigation, Loc.t(R.string.open_in_a_maps_app)) {
                    runCatching {
                        ctx.startActivity(
                            Intent(Intent.ACTION_VIEW, Uri.parse(String.format(Locale.US, "geo:%.6f,%.6f?q=%.6f,%.6f", f.lat, f.lon, f.lat, f.lon)))
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        )
                    }
                }
            }
        }

        // Khối dưới: toạ độ, sai số, tốc độ, công tắc bám theo; ghi công nguồn bản đồ nằm ngay dưới.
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
                        if (f.accuracy > 0) InfoChip(Loc.t(R.string.accuracy), "±${f.accuracy.toInt()} m", Modifier.weight(1f))
                        if (f.speed >= 0) InfoChip(Loc.t(R.string.speed), String.format(Locale.US, "%.0f km/h", f.speed * 3.6), Modifier.weight(1f))
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(Loc.t(R.string.follow_automatically), Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                        WdsSwitch(checked = follow, onCheckedChange = { follow = it })
                    }
                }
            }
            Text(
                if (offline && styleIdx != MapStyles.all.lastIndex) "Offline Map · ${style.attribution}" else style.attribution,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.mapPanel(CircleShape).padding(horizontal = 12.dp, vertical = 4.dp),
            )
        }
    }
}

/**
 * Kiểu bản đồ, đều KHÔNG cần khoá API: Esri World Street Map (sáng, hiện đại), OpenStreetMap đảo màu (tối, vẫn có nhãn) và ảnh vệ tinh Esri.
 * (CARTO đã yêu cầu API key nên bỏ.) [invert] = đảo màu ô bản đồ để thành nền tối.
 */
private class MapStyle(
    @StringRes private val labelRes: Int,
    private val attr: () -> String,
    val source: OnlineTileSourceBase,
    val invert: Boolean = false,
) {
    val label: String get() = Loc.t(labelRes)
    val attribution: String get() = attr()
}

private object MapStyles {
    private const val ESRI = "https://server.arcgisonline.com/ArcGIS/rest/services/"

    // Esri đặt thứ tự là z/y/x (ngược với OSM).
    private fun esri(name: String, service: String, maxZoom: Int, ext: String) = object : OnlineTileSourceBase(
        name, 0, maxZoom, 256, ext, arrayOf("$ESRI$service/MapServer/tile/"),
    ) {
        override fun getTileURLString(pMapTileIndex: Long): String =
            baseUrl + MapTileIndex.getZoom(pMapTileIndex) + "/" + MapTileIndex.getY(pMapTileIndex) + "/" + MapTileIndex.getX(pMapTileIndex)
    }

    private const val OSM_ATTR = "© OpenStreetMap contributors"

    val all = listOf(
        MapStyle(R.string.light_2, { "Esri, HERE, Garmin, $OSM_ATTR" }, esri("EsriStreet", "World_Street_Map", 19, ".jpg")),
        MapStyle(R.string.dark, { OSM_ATTR }, TileSourceFactory.MAPNIK, invert = true),
        MapStyle(R.string.satellite, { Loc.t(R.string.imagery_esri_maxar_earthstar_geographics) }, esri("EsriImagery", "World_Imagery", 19, ".jpg")),
    )
}

/**
 * Chấm vị trí kiểu hiện đại: chấm xanh viền trắng có bóng, vòng sóng lan toả mỗi 2 giây, và mũi tên chỉ hướng khi đang di chuyển.
 * Vẽ bằng Canvas nên sắc nét ở mọi mức zoom; chỉ chạy hoạt ảnh khi màn hình bản đồ đang hiển thị.
 */
private class PuckOverlay(private val density: Float) : Overlay() {
    var position: GeoPoint? = null
    /** Hướng (độ, 0 = Bắc) hoặc âm nếu không rõ. */
    var bearing = -1f
    private val pt = android.graphics.Point()
    private val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)

    override fun draw(c: android.graphics.Canvas, mapView: MapView, shadow: Boolean) {
        if (shadow) return
        val p = position ?: return
        mapView.projection.toPixels(p, pt)
        val x = pt.x.toFloat()
        val y = pt.y.toFloat()
        val r = 8f * density
        val t = (android.os.SystemClock.uptimeMillis() % 2000L) / 2000f
        paint.style = android.graphics.Paint.Style.FILL
        paint.color = android.graphics.Color.argb(((1f - t) * 90).toInt(), 59, 123, 255)
        c.drawCircle(x, y, r + t * 26f * density, paint)
        if (bearing >= 0f) {
            c.save()
            c.rotate(bearing, x, y)
            paint.color = 0xFF3B7BFF.toInt()
            val path = android.graphics.Path().apply {
                moveTo(x, y - r - 11f * density)
                lineTo(x - 6f * density, y - r - 1f * density)
                lineTo(x + 6f * density, y - r - 1f * density)
                close()
            }
            c.drawPath(path, paint)
            c.restore()
        }
        paint.color = android.graphics.Color.argb(60, 0, 0, 0)
        c.drawCircle(x, y + 1.5f * density, r + 3f * density, paint) // bóng
        paint.color = android.graphics.Color.WHITE
        c.drawCircle(x, y, r + 2.5f * density, paint)
        paint.color = 0xFF3B7BFF.toInt()
        c.drawCircle(x, y, r, paint)
        mapView.postInvalidateOnAnimation()
    }
}

/** Nút tròn nổi trên bản đồ. */
@Composable
private fun MapRoundButton(icon: ImageVector, description: String, onClick: () -> Unit) {
    Box(
        Modifier.size(46.dp).elastic().mapPanel(CircleShape).clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = description, modifier = Modifier.size(22.dp))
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
