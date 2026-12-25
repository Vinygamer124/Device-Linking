package com.wds.storage.ui.settings

import androidx.compose.ui.draw.drawBehind
import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.IntentCompat
import com.wds.storage.Loc
import com.wds.storage.fs.hasStorageAccess
import com.wds.storage.remote.RemoteAccessibilityService
import com.wds.storage.remote.ScreenLockAdmin
import com.wds.storage.ui.common.*

private fun s(vi: String, en: String) = if (Loc.language() == "vi") vi else en

/** Một quyền: hoặc xin bằng hộp thoại hệ thống ([runtime]), hoặc mở màn hình cài đặt ([screen]). */
class AppPermission(
    val title: String,
    val hint: String,
    val granted: Boolean,
    val runtime: List<String> = emptyList(),
    val screen: Intent? = null,
)

@SuppressLint("BatteryLife")
fun appPermissions(ctx: Context): List<AppPermission> {
    fun has(p: String) = ctx.checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED
    val pkg = Uri.parse("package:${ctx.packageName}")
    fun dangerous(title: String, hint: String, vararg p: String) =
        AppPermission(title, hint, p.all(::has), runtime = p.toList())
    val service = ComponentName(ctx, RemoteAccessibilityService::class.java)
    val accessibility = Settings.Secure.getString(ctx.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
        .orEmpty().split(':').any { ComponentName.unflattenFromString(it) == service }
    return buildList {
        add(dangerous(s("Máy ảnh", "Camera"), s("Quét mã QR và các tính năng camera", "QR scanning and camera features"), Manifest.permission.CAMERA))
        add(dangerous("Micro", s("Truyền âm thanh khi điều khiển từ xa", "Audio during remote control"), Manifest.permission.RECORD_AUDIO))
        if (Build.VERSION.SDK_INT >= 31) add(dangerous(s("Thiết bị ở gần", "Nearby devices"), "Bluetooth", Manifest.permission.BLUETOOTH_CONNECT))
        // Android 12+ phải xin chính xác kèm gần đúng.
        val fine = Manifest.permission.ACCESS_FINE_LOCATION
        add(AppPermission(s("Vị trí", "Location"), s("Chia sẻ vị trí", "Location sharing"), has(fine),
            runtime = listOf(fine, Manifest.permission.ACCESS_COARSE_LOCATION)))
        if (Build.VERSION.SDK_INT >= 29) add(dangerous(s("Vị trí mọi lúc", "Location all the time"),
            s("Cấp “Vị trí” trước, rồi chọn “Luôn cho phép”", "Grant Location first, then “Allow all the time”"),
            Manifest.permission.ACCESS_BACKGROUND_LOCATION))
        if (Build.VERSION.SDK_INT >= 33) add(dangerous(s("Thông báo", "Notifications"), s("Tiến độ và cảnh báo", "Progress and alerts"), Manifest.permission.POST_NOTIFICATIONS))
        add(AppPermission(s("Trợ năng", "Accessibility"),
            s("Để máy đã ghép điều khiển máy này. Nếu bị chặn: Thông tin ứng dụng → ⋮ → Cho phép cài đặt bị hạn chế",
                "Lets a paired phone control this one. If blocked: App info → ⋮ → Allow restricted settings"),
            accessibility, screen = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)))
        add(AppPermission(s("Quản trị thiết bị", "Device admin"),
            s("Chỉ để khoá màn hình. Muốn gỡ app phải tắt quyền này trước", "Screen lock only. Turn off before uninstalling"),
            ScreenLockAdmin.isActive(ctx), screen = ScreenLockAdmin.enableIntent(ctx)))
        if (Build.VERSION.SDK_INT >= 30) {
            add(AppPermission(s("Truy cập tất cả tệp", "All files access"), s("Xem và chép bộ nhớ trong", "Browse and copy storage"),
                hasStorageAccess(ctx), screen = Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, pkg)))
            add(AppPermission(s("Không xoá quyền khi không dùng", "Keep permissions when unused"),
                s("Tắt mục “Xoá quyền / tạm dừng ứng dụng nếu không sử dụng”", "Turn off “Pause app activity if unused”"),
                ctx.packageManager.isAutoRevokeWhitelisted, screen = IntentCompat.createManageUnusedAppRestrictionsIntent(ctx, ctx.packageName)))
        } else add(dangerous(s("Bộ nhớ", "Storage"), s("Xem và chép bộ nhớ trong", "Browse and copy storage"), Manifest.permission.WRITE_EXTERNAL_STORAGE))
        add(AppPermission(s("Pin không hạn chế", "Unrestricted battery"), s("Giữ app chạy nền", "Keep running in background"),
            ctx.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(ctx.packageName),
            screen = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, pkg)))
    }
}

@Composable
fun PermissionsPage(onClose: () -> Unit) {
    val ctx = LocalContext.current
    var tick by remember { mutableStateOf(0) }
    val owner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    DisposableEffect(owner) {
        val o = androidx.lifecycle.LifecycleEventObserver { _, e -> if (e == androidx.lifecycle.Lifecycle.Event.ON_RESUME) tick++ }
        owner.lifecycle.addObserver(o)
        onDispose { owner.lifecycle.removeObserver(o) }
    }
    val details = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${ctx.packageName}"))
    val screen = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { tick++ }
    val request = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        tick++
        // Đã từ chối hẳn thì hộp thoại không hiện nữa: đưa người dùng tới Thông tin ứng dụng.
        val activity = generateSequence(ctx) { (it as? android.content.ContextWrapper)?.baseContext }
            .filterIsInstance<Activity>().firstOrNull()
        if (activity != null && result.any { !it.value && !activity.shouldShowRequestPermissionRationale(it.key) })
            runCatching { screen.launch(details) }
    }
    val list = remember(tick) { appPermissions(ctx) }

    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        GlassScreen(overlay = {
            GlassTitleBar(title = s("Cấp quyền", "Permissions"), progress = { 1f },
                leading = { GlassIconButton(Icons.Filled.ChevronLeft, s("Quay lại", "Back"), onClick = onClose) })
        }) {
            val pageColor = MaterialTheme.colorScheme.background
            Column(
                Modifier.fillMaxSize().drawBehind { drawRect(pageColor) }.verticalScroll(rememberScrollState())
                    .padding(start = 16.dp, end = 16.dp, top = glassTopInset() + 16.dp, bottom = 32.dp).navigationBarsPadding(),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(s("Đã cấp ", "Granted ") + "${list.count { it.granted }}/${list.size}", style = MaterialTheme.typography.titleLarge)
                GlassGroup {
                    list.forEachIndexed { i, p ->
                        if (i > 0) GlassDivider(inset = 16.dp)
                        GlassRow(
                            title = p.title,
                            subtitle = p.hint,
                            onClick = {
                                if (!p.granted) {
                                    if (p.screen != null) runCatching { screen.launch(p.screen) }.onFailure { screen.launch(details) }
                                    else request.launch(p.runtime.toTypedArray())
                                }
                            },
                            trailing = {
                                if (p.granted) Icon(Icons.Filled.CheckCircle, s("Đã cấp", "Granted"), tint = Color(0xFF34C759))
                                else Icon(Icons.Filled.ChevronRight, s("Chưa cấp", "Not granted"), tint = Color(0xFFFF9500))
                            },
                        )
                    }
                }
            }
        }
    }
}
