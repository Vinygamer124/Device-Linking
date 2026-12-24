package com.wds.storage.ui.remote

import com.wds.storage.R
import com.wds.storage.Loc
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
import com.wds.storage.remote.CapturePolicy
import com.wds.storage.database.DeviceEntity
import com.wds.storage.remote.RemoteAccessibilityService
import com.wds.storage.remote.ScreenLockAdmin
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
    val privAutoCapture: StateFlow<Boolean> = c.settings.privAutoCapture
    fun setPrivAutoCapture(on: Boolean) = c.settings.setPrivAutoCapture(on)
    val captureIdleSec: StateFlow<Int> = c.settings.captureIdleSec
    fun cycleCaptureIdle() = c.settings.setCaptureIdleSec(CapturePolicy.nextIdleChoice(c.settings.captureIdleSec.value))
    val capturePaused: StateFlow<Boolean> = c.remoteHost.capturePaused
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
    val locationAllowed: StateFlow<Set<String>> = c.settings.locationAllowed
    fun setLocationAllowed(fingerprint: String, on: Boolean) = c.settings.setLocationAllowed(fingerprint, on)
}

/** Màn hình trên máy BỊ điều khiển: bật trợ năng, bật ghi màn hình, chọn thiết bị nào được điều khiển. */
@Composable
fun RemoteHostScreen(onBack: () -> Unit) {
    val vm: RemoteHostViewModel = appViewModel()
    val consentToGrant = com.wds.storage.ui.common.rememberOwnerConsent()
    val locAllowed by vm.locationAllowed.collectAsStateWithLifecycle()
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
    val privAutoCapture by vm.privAutoCapture.collectAsStateWithLifecycle()
    val idleSec by vm.captureIdleSec.collectAsStateWithLifecycle()
    val capPaused by vm.capturePaused.collectAsStateWithLifecycle()
    // Quay lại từ app Shizuku (vừa bật dịch vụ hoặc cấp quyền) thì đọc lại trạng thái.
    LifecycleResumeEffect(Unit) {
        vm.privRefresh()
        onPauseOrDispose {}
    }
    val locSharing by vm.locationSharing.collectAsStateWithLifecycle()
    val locViewer by vm.locationViewer.collectAsStateWithLifecycle()
    fun hasBgLocation() = Build.VERSION.SDK_INT < 29 ||
        ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_BACKGROUND_LOCATION) == PackageManager.PERMISSION_GRANTED
    var adminOn by remember { mutableStateOf(ScreenLockAdmin.isActive(ctx)) }
    LifecycleResumeEffect(Unit) {
        adminOn = ScreenLockAdmin.isActive(ctx)
        onPauseOrDispose {}
    }
    val askAdmin = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        adminOn = ScreenLockAdmin.isActive(ctx)
    }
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
                title = Loc.t(R.string.remote_control),
                progress = { (scroll.value / thresholdPx).coerceIn(0f, 1f) },
                leading = { GlassIconButton(Icons.AutoMirrored.Filled.ArrowBack, Loc.t(R.string.back), onClick = onBack) },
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
        GlassLargeTitle(Loc.t(R.string.allow_remote_control))
        Text(
            Loc.t(R.string.let_a_paired_device_see_this),
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.padding(horizontal = 4.dp),
        )
        GlassGroup {
          Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        controller?.let {
            ViewerBanner(Loc.t(R.string.being_controlled_by_2), it)
        }
        HorizontalDivider()

        Text(Loc.t(R.string.s_1_accessibility), style = MaterialTheme.typography.titleMedium)
        Text(
            if (accessibility) Loc.t(R.string.enabled) else Loc.t(R.string.not_enabled_in_accessibility_find_remote),
            color = if (accessibility) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
        )
        if (!accessibility) {
            GlassPrimaryButton(onClick = {
                ctx.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }) { Text(Loc.t(R.string.open_accessibility_settings)) }
            Text(
                Loc.t(R.string.if_the_switch_is_greyed_out),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            GlassTonalButton(onClick = {
                ctx.startActivity(
                    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${ctx.packageName}"))
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            }) { Text(Loc.t(R.string.open_app_info)) }
        }
        HorizontalDivider()

        Text(Loc.t(R.string.admin_lock_title), style = MaterialTheme.typography.titleMedium)
        Text(
            Loc.t(R.string.admin_lock_explain),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (adminOn) {
            GlassTonalButton(onClick = { ScreenLockAdmin.disable(ctx); adminOn = false }) { Text(Loc.t(R.string.admin_lock_disable)) }
        } else {
            GlassPrimaryButton(onClick = { askAdmin.launch(ScreenLockAdmin.enableIntent(ctx)) }) { Text(Loc.t(R.string.admin_lock_enable)) }
        }
        HorizontalDivider()

        Text(Loc.t(R.string.s_2_screen_recording), style = MaterialTheme.typography.titleMedium)
        Text(
            if (sharing) Loc.t(R.string.recording_the_screen) else Loc.t(R.string.not_recording_the_system_will_ask),
            color = if (sharing) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
        )
        if (sharing) {
            GlassTonalButton(onClick = { ScreenCaptureService.stop(ctx) }) { Text(Loc.t(R.string.stop_screen_recording)) }
        } else {
            GlassPrimaryButton(onClick = {
                val hasAudio = Build.VERSION.SDK_INT < 29 ||
                    ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
                if (hasAudio) consent.launch(ScreenCaptureService.consentIntent(ctx))
                else askAudio.launch(Manifest.permission.RECORD_AUDIO)
            }) { Text(Loc.t(R.string.start_screen_recording)) }
        }
        Text(
            Loc.t(R.string.android_14_you_have_to_turn),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            Loc.t(R.string.audio_this_device_sends_the_sound),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (sharing && capPaused) Text(
            Loc.t(R.string.recording_is_paused_to_stay_cool),
            color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodySmall,
        )
        GlassTonalButton(onClick = { vm.cycleCaptureIdle() }) {
            Text(
                if (idleSec <= 0) Loc.t(R.string.pause_when_idle_never)
                else Loc.t(R.string.pause_when_idle_after, if (idleSec < 60) "${idleSec}s" else "${idleSec / 60} min"),
            )
        }
        Text(
            Loc.t(R.string.smart_pause_explain),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        HorizontalDivider()

        Text(Loc.t(R.string.advanced_shizuku_optional), style = MaterialTheme.typography.titleMedium)
        Text(
            when (privState) {
                PrivState.NOT_INSTALLED -> Loc.t(R.string.shizuku_isn_t_installed)
                PrivState.NOT_RUNNING -> Loc.t(R.string.installed_but_shizuku_isn_t_running)
                PrivState.NEED_PERMISSION -> Loc.t(R.string.shizuku_is_running_this_app_hasn)
                PrivState.IDLE -> Loc.t(R.string.ready_turn_on_the_switch_below)
                PrivState.CONNECTING -> Loc.t(R.string.connecting_to_the_privileged_service)
                PrivState.READY -> Loc.t(R.string.the_shizuku_service_is_ready)
                PrivState.UNSUPPORTED -> privError ?: Loc.t(R.string.shizuku_can_t_be_used_on)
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
                    Text(if (privState == PrivState.NOT_INSTALLED) Loc.t(R.string.get_shizuku) else Loc.t(R.string.open_shizuku))
                }
            PrivState.NEED_PERMISSION -> GlassPrimaryButton(onClick = { vm.privRequest() }) { Text(Loc.t(R.string.grant_shizuku_permission)) }
            else -> Unit
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                Loc.t(R.string.inject_touch_with_shizuku_instead_of),
                Modifier.weight(1f),
                color = if (privOn) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            )
            WdsSwitch(
                checked = privOn,
                enabled = privOn || privState == PrivState.IDLE || privState == PrivState.READY || privState == PrivState.CONNECTING,
                onCheckedChange = { on -> if (on) consentToGrant { vm.setPriv(true) } else vm.setPriv(false) },
            )
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                Loc.t(R.string.allow_permitted_devices_to_turn_this),
                Modifier.weight(1f),
                color = if (privScreenOff) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            )
            WdsSwitch(
                checked = privScreenOff,
                enabled = privScreenOff || privState == PrivState.IDLE || privState == PrivState.READY || privState == PrivState.CONNECTING,
                onCheckedChange = { on -> if (on) consentToGrant { vm.setPrivScreenOff(true) } else vm.setPrivScreenOff(false) },
            )
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                Loc.t(R.string.record_automatically_when_a_device_connects),
                Modifier.weight(1f),
                color = if (privAutoCapture) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            )
            WdsSwitch(
                checked = privAutoCapture,
                enabled = privAutoCapture || privState == PrivState.IDLE || privState == PrivState.READY || privState == PrivState.CONNECTING,
                onCheckedChange = { on -> if (on) consentToGrant { vm.setPrivAutoCapture(true) } else vm.setPrivAutoCapture(false) },
            )
        }
        Text(
            Loc.t(R.string.auto_record_explain),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (screenIsOff) Text(
            Loc.t(R.string.the_screen_is_turned_off_remotely),
            color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall,
        )
        Text(
            Loc.t(R.string.screen_off_the_device_stays_awake),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                Loc.t(R.string.allow_permitted_devices_to_lock_this),
                Modifier.weight(1f),
                color = if (privTouchLock) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            )
            WdsSwitch(
                checked = privTouchLock,
                enabled = privTouchLock || privState == PrivState.IDLE || privState == PrivState.READY || privState == PrivState.CONNECTING,
                onCheckedChange = { on -> if (on) consentToGrant { vm.setPrivTouchLock(true) } else vm.setPrivTouchLock(false) },
            )
        }
        if (touchIsLocked) Text(
            Loc.t(R.string.this_device_s_touch_is_locked),
            color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall,
        )
        Text(
            Loc.t(R.string.touch_lock_when_the_controller_taps),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            Loc.t(R.string.this_is_your_own_choice_on),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        HorizontalDivider()

        Text(Loc.t(R.string.or_wireframe_mode_no_screen_recording), style = MaterialTheme.typography.titleMedium)
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                if (tree) Loc.t(R.string.enabled_2) else Loc.t(R.string.disabled),
                Modifier.weight(1f),
                color = if (tree) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            )
            WdsSwitch(checked = tree, enabled = accessibility, onCheckedChange = { on -> if (on) consentToGrant { vm.setTree(true) } else vm.setTree(false) })
        }
        Text(
            Loc.t(R.string.no_recording_and_no_screen_recording),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        HorizontalDivider()

        Text(Loc.t(R.string.location_sharing_gps), style = MaterialTheme.typography.titleMedium)
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                if (locSharing) Loc.t(R.string.enabled_2) else Loc.t(R.string.disabled),
                Modifier.weight(1f),
                color = if (locSharing) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            )
            WdsSwitch(checked = locSharing, onCheckedChange = { on ->
                if (!on) vm.setLocationSharing(false)
                else consentToGrant {
                    if (vm.hasLocationPermission()) vm.setLocationSharing(true)
                    else askLocation.launch(Manifest.permission.ACCESS_FINE_LOCATION)
                }
            })
        }
        if (locSharing && !bgLocation) {
            Text(
                Loc.t(R.string.to_keep_locating_even_after_you),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error,
            )
            GlassPrimaryButton(onClick = {
                if (Build.VERSION.SDK_INT == 29) askBgLocation.launch(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
                else ctx.startActivity(
                    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${ctx.packageName}"))
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            }) { Text(Loc.t(R.string.always_allow_location)) }
            if (Build.VERSION.SDK_INT >= 30) Text(
                Loc.t(R.string.on_the_page_that_opens_permissions),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        devices.forEach { d ->
            val fp = d.fingerprint ?: return@forEach
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(Loc.t(R.string.can_view_location, d.name), Modifier.weight(1f))
                WdsSwitch(
                    checked = fp in locAllowed,
                    onCheckedChange = { on ->
                        if (on) consentToGrant { vm.setLocationAllowed(fp, true) } else vm.setLocationAllowed(fp, false)
                    },
                )
            }
        }
        locViewer?.let {
            ViewerBanner(Loc.t(R.string.location_being_viewed_by), it)
        }
        Text(
            Loc.t(R.string.let_the_devices_in_the_list),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        HorizontalDivider()

        Text(Loc.t(R.string.s_3_devices_allowed_to_control), style = MaterialTheme.typography.titleMedium)
        if (devices.isEmpty()) {
            Text(Loc.t(R.string.no_devices_are_paired_yet), style = MaterialTheme.typography.bodyMedium)
        }
        devices.forEach { d ->
            val fp = d.fingerprint ?: return@forEach
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(d.name, Modifier.weight(1f))
                WdsSwitch(
                    checked = fp in allowed,
                    onCheckedChange = { on -> if (on) consentToGrant { vm.setAllowed(fp, true) } else vm.setAllowed(fp, false) },
                )
            }
        }
        Text(
            Loc.t(R.string.devices_turned_on_here_can_see),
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
