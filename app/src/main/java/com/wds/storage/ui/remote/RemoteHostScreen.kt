package com.wds.storage.ui.remote

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.ui.platform.LocalDensity
import com.wds.storage.ui.common.GlassGroup
import com.wds.storage.ui.common.GlassIconButton
import com.wds.storage.ui.common.GlassLargeTitle
import com.wds.storage.ui.common.GlassScreen
import com.wds.storage.ui.common.GlassTitleBar
import com.wds.storage.ui.common.LocalBottomBarPadding
import com.wds.storage.ui.common.glassTopInset
import com.wds.storage.ui.common.GlassTonalButton
import com.wds.storage.ui.common.GlassTextButton
import com.wds.storage.ui.common.GlassPrimaryButton
import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import com.wds.storage.ui.common.WdsSwitch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.wds.storage.AppContainer
import com.wds.storage.priv.PrivState
import com.wds.storage.database.DeviceEntity
import com.wds.storage.remote.RemoteAccessibilityService
import com.wds.storage.remote.ScreenCaptureService
import com.wds.storage.ui.common.appViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

class RemoteHostViewModel(private val c: AppContainer) : ViewModel() {
    /** Các thiết bị đã ghép nối (không tính máy này). */
    val devices: StateFlow<List<DeviceEntity>> = c.deviceRepository.devices
        .map { list -> list.filter { !it.isLocal && it.fingerprint != null } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val allowed: StateFlow<Set<String>> = c.settings.remoteAllowed
    val accessibility: StateFlow<Boolean> = RemoteAccessibilityService.connected
    val sharing: StateFlow<Boolean> = c.remoteHost.sharing
    val controller: StateFlow<String?> = c.remoteHost.activeController
    val tree: StateFlow<Boolean> = c.remoteHost.treeSharing

    val privState: StateFlow<PrivState> = c.privGate.state
    val privError: StateFlow<String?> = c.privGate.error
    val privOn: StateFlow<Boolean> = c.settings.privTouch
    fun setPriv(on: Boolean) = c.settings.setPrivTouch(on)
    val privScreenOff: StateFlow<Boolean> = c.settings.privScreenOff
    fun setPrivScreenOff(on: Boolean) = c.settings.setPrivScreenOff(on)
    val privTouchLock: StateFlow<Boolean> = c.settings.privTouchLock
    fun setPrivTouchLock(on: Boolean) = c.settings.setPrivTouchLock(on)
    val touchLocked: StateFlow<Boolean> = c.privGate.touchLocked
    val screenOff: StateFlow<Boolean> = c.privGate.screenOff
    fun privRequest() = c.privGate.requestPermission()
    fun privOpen() = c.privGate.openShizuku()
    fun privRefresh() = c.privGate.refresh()

    val locationSharing: StateFlow<Boolean> = c.locationHost.sharing
    val locationViewer: StateFlow<String?> = c.locationHost.activeViewer
    fun hasLocationPermission(): Boolean = c.locationHost.hasPermission()
    fun setLocationSharing(on: Boolean) {
        c.locationHost.setSharing(on)
        // App đang hiển thị nên được phép: gọi lại để service nâng loại lên "location" (nếu đã tồn tại thì chỉ cập nhật loại).
        if (on) com.wds.storage.service.ServiceController.startService(c.appContext)
    }

    fun setTree(on: Boolean) {
        c.remoteHost.treeSharing.value = on
    }

    fun setAllowed(fingerprint: String, on: Boolean) = c.settings.setRemoteAllowed(fingerprint, on)
}

/** Màn hình trên máy BỊ điều khiển: bật trợ năng, bật ghi màn hình, chọn thiết bị nào được điều khiển. */
@Composable
fun RemoteHostScreen(onBack: () -> Unit) {
    val vm: RemoteHostViewModel = appViewModel()
    val ctx = LocalContext.current
    val devices by vm.devices.collectAsStateWithLifecycle()
    val allowed by vm.allowed.collectAsStateWithLifecycle()
    val accessibility by vm.accessibility.collectAsStateWithLifecycle()
    val sharing by vm.sharing.collectAsStateWithLifecycle()
    val controller by vm.controller.collectAsStateWithLifecycle()
    val tree by vm.tree.collectAsStateWithLifecycle()
    val privState by vm.privState.collectAsStateWithLifecycle()
    val privError by vm.privError.collectAsStateWithLifecycle()
    val privOn by vm.privOn.collectAsStateWithLifecycle()
    val privScreenOff by vm.privScreenOff.collectAsStateWithLifecycle()
    val screenIsOff by vm.screenOff.collectAsStateWithLifecycle()
    val privTouchLock by vm.privTouchLock.collectAsStateWithLifecycle()
    val touchIsLocked by vm.touchLocked.collectAsStateWithLifecycle()
    // Quay lại từ app Shizuku (vừa bật dịch vụ hoặc cấp quyền) thì đọc lại trạng thái.
    LifecycleResumeEffect(Unit) {
        vm.privRefresh()
        onPauseOrDispose {}
    }
    val locSharing by vm.locationSharing.collectAsStateWithLifecycle()
    val locViewer by vm.locationViewer.collectAsStateWithLifecycle()
    fun hasBgLocation() = Build.VERSION.SDK_INT < 29 ||
        ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_BACKGROUND_LOCATION) == PackageManager.PERMISSION_GRANTED
    var bgLocation by remember { mutableStateOf(hasBgLocation()) }
    LifecycleResumeEffect(Unit) {
        bgLocation = hasBgLocation()
        onPauseOrDispose {}
    }
    val askBgLocation = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { bgLocation = hasBgLocation() }
    val askLocation = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        vm.setLocationSharing(granted)
    }

    val consent = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        val data = r.data
        if (r.resultCode == Activity.RESULT_OK && data != null) ScreenCaptureService.start(ctx, r.resultCode, data)
    }

    // Âm thanh cần quyền Ghi âm (Android 10+); từ chối thì vẫn chia sẻ hình như cũ, chỉ không có tiếng.
    val askAudio = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        consent.launch(ScreenCaptureService.consentIntent(ctx))
    }

    val scroll = rememberScrollState()
    val thresholdPx = with(LocalDensity.current) { 36.dp.toPx() }
    GlassScreen(
        overlay = {
            GlassTitleBar(
                title = "Điều khiển từ xa",
                progress = { (scroll.value / thresholdPx).coerceIn(0f, 1f) },
                leading = { GlassIconButton(Icons.AutoMirrored.Filled.ArrowBack, "Quay lại", onClick = onBack) },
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
        GlassLargeTitle("Cho phép điều khiển từ xa")
        Text(
            "Cho một thiết bị đã ghép nối xem màn hình máy này và điều khiển bằng cảm ứng. Cần đủ ba thứ: trợ năng đang bật (hoặc bật cảm ứng Shizuku ở bên dưới), " +
                "đang ghi màn hình, và thiết bị đó nằm trong danh sách được phép. Bạn dừng được bất cứ lúc nào.",
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.padding(horizontal = 4.dp),
        )
        GlassGroup {
          Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        controller?.let {
            ViewerBanner("Đang được điều khiển bởi", it)
        }
        HorizontalDivider()

        Text("1. Trợ năng", style = MaterialTheme.typography.titleMedium)
        Text(
            if (accessibility) "Đã bật." else "Chưa bật. Trong Trợ năng, tìm \"Điều khiển từ xa\" (của app Device Linking) và bật.",
            color = if (accessibility) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
        )
        if (!accessibility) {
            GlassPrimaryButton(onClick = {
                ctx.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }) { Text("Mở cài đặt trợ năng") }
            Text(
                "Nếu công tắc bị mờ (Android 13 trở lên, app cài ngoài cửa hàng): mở Thông tin ứng dụng, bấm dấu ⋮ rồi chọn " +
                    "\"Cho phép cài đặt bị hạn chế\", sau đó quay lại bật trợ năng.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            GlassTonalButton(onClick = {
                ctx.startActivity(
                    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${ctx.packageName}"))
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            }) { Text("Mở thông tin ứng dụng") }
        }
        HorizontalDivider()

        Text("2. Ghi màn hình", style = MaterialTheme.typography.titleMedium)
        Text(
            if (sharing) "Đang ghi màn hình." else "Chưa ghi. Hệ thống sẽ hỏi xác nhận; hãy chọn chia sẻ toàn màn hình.",
            color = if (sharing) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
        )
        if (sharing) {
            GlassTonalButton(onClick = { ScreenCaptureService.stop(ctx) }) { Text("Dừng ghi màn hình") }
        } else {
            GlassPrimaryButton(onClick = {
                val hasAudio = Build.VERSION.SDK_INT < 29 ||
                    ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
                if (hasAudio) consent.launch(ScreenCaptureService.consentIntent(ctx))
                else askAudio.launch(Manifest.permission.RECORD_AUDIO)
            }) { Text("Bật ghi màn hình") }
        }
        Text(
            "Android 14 trở lên: mỗi lần dừng là phải bật lại. Màn hình chia sẻ hiện cả thông báo, mật khẩu đang nhập " +
                "và nội dung riêng tư. Ứng dụng đặt cờ chặn chụp màn hình (ví dụ app ngân hàng) sẽ hiện màn đen.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            "Âm thanh: máy này truyền cả tiếng đang phát cho bên xem (Android 10 trở lên, cần quyền Ghi âm). " +
                "Bạn có thể tắt tiếng hoặc giảm âm lượng máy này, bên xem vẫn nghe. " +
                "Ứng dụng chặn bắt âm thanh (một số app nhạc/gọi điện) sẽ im lặng.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        HorizontalDivider()

        Text("Nâng cao: Shizuku (tuỳ chọn)", style = MaterialTheme.typography.titleMedium)
        Text(
            when (privState) {
                PrivState.NOT_INSTALLED -> "Chưa cài Shizuku."
                PrivState.NOT_RUNNING -> "Đã cài nhưng Shizuku chưa chạy. Mở Shizuku và khởi động (cần bật lại sau mỗi lần khởi động máy nếu không root)."
                PrivState.NEED_PERMISSION -> "Shizuku đang chạy. App này chưa được cấp quyền."
                PrivState.IDLE -> "Sẵn sàng. Bật công tắc bên dưới để dùng."
                PrivState.CONNECTING -> "Đang kết nối dịch vụ đặc quyền…"
                PrivState.READY -> "Dịch vụ Shizuku đã sẵn sàng."
                PrivState.UNSUPPORTED -> privError ?: "Máy này không dùng được Shizuku."
            },
            color = when (privState) {
                PrivState.READY -> MaterialTheme.colorScheme.primary
                PrivState.UNSUPPORTED -> MaterialTheme.colorScheme.error
                else -> MaterialTheme.colorScheme.onSurfaceVariant
            },
        )
        when (privState) {
            PrivState.NOT_INSTALLED, PrivState.NOT_RUNNING ->
                GlassTonalButton(onClick = { vm.privOpen() }) {
                    Text(if (privState == PrivState.NOT_INSTALLED) "Tải Shizuku" else "Mở Shizuku")
                }
            PrivState.NEED_PERMISSION -> GlassPrimaryButton(onClick = { vm.privRequest() }) { Text("Cấp quyền Shizuku") }
            else -> Unit
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                "Chèn cảm ứng bằng Shizuku thay cho trợ năng",
                Modifier.weight(1f),
                color = if (privOn) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            )
            WdsSwitch(
                checked = privOn,
                enabled = privOn || privState == PrivState.IDLE || privState == PrivState.READY || privState == PrivState.CONNECTING,
                onCheckedChange = { vm.setPriv(it) },
            )
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                "Cho thiết bị được phép tắt màn hình máy này từ xa",
                Modifier.weight(1f),
                color = if (privScreenOff) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            )
            WdsSwitch(
                checked = privScreenOff,
                enabled = privScreenOff || privState == PrivState.IDLE || privState == PrivState.READY || privState == PrivState.CONNECTING,
                onCheckedChange = { vm.setPrivScreenOff(it) },
            )
        }
        if (screenIsOff) Text(
            "Màn hình đang bị tắt từ xa. Bấm nút nguồn để bật lại ngay.",
            color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall,
        )
        Text(
            "Tắt màn hình: máy vẫn thức, không khoá, vẫn ghi hình và nhận cảm ứng (như scrcpy). Công tắc này riêng, mặc định tắt. " +
                "Máy rung 1 lần mỗi khi bị tắt màn hình. Màn hình tự bật lại khi phiên kết thúc, khi mất kết nối quá 15 giây, " +
                "khi bạn tắt công tắc, hoặc bấm nút nguồn. Một số máy có thể làm hình ghi bị đứng khi màn hình tắt; nếu vậy hãy bật lại.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                "Cho thiết bị được phép khoá cảm ứng vật lý máy này (chống loạn cảm ứng)",
                Modifier.weight(1f),
                color = if (privTouchLock) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            )
            WdsSwitch(
                checked = privTouchLock,
                enabled = privTouchLock || privState == PrivState.IDLE || privState == PrivState.READY || privState == PrivState.CONNECTING,
                onCheckedChange = { vm.setPrivTouchLock(it) },
            )
        }
        if (touchIsLocked) Text(
            "Cảm ứng máy này đang bị khoá từ xa. Tự mở khi phiên kết thúc hoặc mất kết nối quá 20 giây.",
            color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall,
        )
        Text(
            "Khoá cảm ứng: bên điều khiển bấm \"Khoá cảm ứng\" thì máy này bỏ qua mọi chạm thật bằng ngón tay (hết loạn cảm ứng), " +
                "còn chạm từ xa vẫn hoạt động. Dùng Shizuku để giữ độc quyền thiết bị cảm ứng; nút nguồn/âm lượng vẫn dùng được. " +
                "Công tắc riêng, mặc định tắt. Đừng đặt ngón tay lên màn hình đúng lúc khoá/mở khoá. Một số máy/ROM có thể chặn việc này.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            "Đây là lựa chọn của riêng bạn trên máy này: không thiết bị nào bật được từ xa. Khi bật, thiết bị được phép (danh sách bên dưới) " +
                "chạm bằng quyền shell, nên nhiều ngón, vuốt nhanh và game mượt hơn trợ năng. Tắt công tắc là ngắt ngay và quay về trợ năng. " +
                "Vẫn cần đang ghi màn hình; thông báo và rung khi có thiết bị kết nối không đổi. Nếu không có trợ năng, nhãn đỏ nổi " +
                "sẽ không hiện, chỉ còn thông báo.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        HorizontalDivider()

        Text("Hoặc: chế độ khung dây (không ghi màn hình)", style = MaterialTheme.typography.titleMedium)
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                if (tree) "Đang bật." else "Đang tắt.",
                Modifier.weight(1f),
                color = if (tree) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            )
            WdsSwitch(checked = tree, enabled = accessibility, onCheckedChange = { vm.setTree(it) })
        }
        Text(
            "Không ghi hình và không cần hộp thoại ghi màn hình: thiết bị được phép chỉ thấy chữ và vị trí các nút trên màn hình " +
                "(vẽ lại thành khung) và vẫn chạm điều khiển được. Ô mật khẩu bị che. Game, video, ảnh gần như không có phần tử " +
                "giao diện nên sẽ hiện trống. Cần bật trợ năng (bước 1) và thiết bị phải nằm trong danh sách bên dưới. " +
                "Tắt công tắc này là ngắt phiên ngay; khi có thiết bị kết nối, màn hình hiện nhãn đỏ và máy báo rung.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        HorizontalDivider()

        Text("Chia sẻ vị trí (GPS)", style = MaterialTheme.typography.titleMedium)
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                if (locSharing) "Đang bật." else "Đang tắt.",
                Modifier.weight(1f),
                color = if (locSharing) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            )
            WdsSwitch(checked = locSharing, onCheckedChange = { on ->
                if (!on) vm.setLocationSharing(false)
                else if (vm.hasLocationPermission()) vm.setLocationSharing(true)
                else askLocation.launch(Manifest.permission.ACCESS_FINE_LOCATION)
            })
        }
        if (locSharing && !bgLocation) {
            Text(
                "Để vẫn định vị được khi bạn thoát app / vuốt tắt app, hãy đặt quyền Vị trí thành \"Luôn cho phép\".",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error,
            )
            GlassPrimaryButton(onClick = {
                if (Build.VERSION.SDK_INT == 29) askBgLocation.launch(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
                else ctx.startActivity(
                    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${ctx.packageName}"))
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            }) { Text("Luôn cho phép vị trí") }
            if (Build.VERSION.SDK_INT >= 30) Text(
                "Trong trang mở ra: Quyền → Vị trí → Luôn cho phép (và bật \"Dùng vị trí chính xác\").",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        locViewer?.let {
            ViewerBanner("Đang được xem vị trí bởi", it)
        }
        Text(
            "Cho thiết bị trong danh sách bên dưới xem vị trí máy này trên bản đồ. Định vị chỉ chạy lúc họ đang mở màn hình \"Xem vị trí\" " +
                "và tắt ngay khi họ thoát; máy hiện thông báo trong lúc có người xem. Công tắc tự tắt khi khởi động lại app. " +
                "Muốn theo dõi ổn định khi tắt màn hình, nên bật \"không hạn chế\" (chạy nền) cho app.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        HorizontalDivider()

        Text("3. Thiết bị được phép điều khiển", style = MaterialTheme.typography.titleMedium)
        if (devices.isEmpty()) {
            Text("Chưa có thiết bị nào được ghép nối.", style = MaterialTheme.typography.bodyMedium)
        }
        devices.forEach { d ->
            val fp = d.fingerprint ?: return@forEach
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(d.name, Modifier.weight(1f))
                WdsSwitch(checked = fp in allowed, onCheckedChange = { vm.setAllowed(fp, it) })
            }
        }
        Text(
            "Thiết bị được bật ở đây có thể thấy và chạm vào mọi thứ trên màn hình khi bạn đang chia sẻ. " +
                "Chỉ bật cho máy của chính bạn. Gỡ ghép nối một thiết bị cũng thu hồi quyền này.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
          }
        }
    }
    }
}

/** Thẻ báo "đang có thiết bị xem/điều khiển": chữ cái đầu của tên máy, tiêu đề + tên, chấm đỏ nhấp nháy bên phải. */
@Composable
private fun ViewerBanner(title: String, name: String) {
    val scheme = MaterialTheme.colorScheme
    val pulse by rememberInfiniteTransition(label = "viewer-pulse").animateFloat(
        initialValue = 1f, targetValue = 0.25f,
        animationSpec = infiniteRepeatable(tween(900), RepeatMode.Reverse), label = "viewer-pulse-alpha",
    )
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(scheme.errorContainer).padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(40.dp).background(scheme.error, CircleShape), contentAlignment = Alignment.Center) {
            Text(name.trim().take(1).uppercase().ifEmpty { "?" }, color = scheme.onError, style = MaterialTheme.typography.titleMedium)
        }
        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
            Text(title, style = MaterialTheme.typography.labelMedium, color = scheme.onErrorContainer.copy(alpha = 0.8f))
            Text(
                name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold,
                color = scheme.onErrorContainer, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
        Box(Modifier.size(10.dp).alpha(pulse).background(scheme.error, CircleShape))
    }
}
