package com.wds.storage.ui.common

import com.wds.storage.R
import com.wds.storage.Loc
import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import com.wds.storage.ui.common.WdsSwitch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LifecycleResumeEffect

/**
 * MỘT công tắc duy nhất cho mọi thứ cần để máy này luôn online khi tắt màn hình:
 *   bật chạy nền (Foreground Service) -> xin quyền thông báo (Android 13+) -> xin miễn tối ưu pin
 *   bằng hộp thoại hệ thống "Cho phép luôn chạy nền?" (một lần bấm "Cho phép").
 * Tắt công tắc chỉ dừng chạy nền; quyền miễn tối ưu pin do hệ thống giữ (app không thu hồi được).
 *
 * hideWhenReady = true: ẩn cả thẻ khi mọi thứ đã sẵn sàng (dùng ở màn Thiết bị cho gọn).
 */
@Composable
fun UnrestrictedCard(
    backgroundOn: Boolean,
    hideWhenReady: Boolean = false,
    onBackgroundChange: (Boolean) -> Unit,
) {
    val ctx = LocalContext.current
    var ignoring by remember { mutableStateOf(false) }
    var notifGranted by remember { mutableStateOf(true) }

    fun refresh() {
        ignoring = ctx.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(ctx.packageName)
        notifGranted = Build.VERSION.SDK_INT < 33 ||
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
    }
    LifecycleResumeEffect(Unit) {
        refresh()
        onPauseOrDispose {}
    }

    val batteryLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { refresh() }
    val askBattery: () -> Unit = {
        if (!ignoring) {
            try {
                batteryLauncher.launch(
                    Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${ctx.packageName}"))
                )
            } catch (e: Exception) {
                // Một số ROM chặn hộp thoại trực tiếp: mở danh sách tối ưu pin thay thế.
                runCatching {
                    ctx.startActivity(
                        Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    )
                }
            }
        }
    }
    val notifLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        notifGranted = granted // từ chối vẫn chạy được, chỉ là thông báo bị ẩn khỏi khay
        askBattery()
    }

    val ready = backgroundOn && ignoring
    if (hideWhenReady && ready) return

    GlassCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(Loc.t(R.string.enable_unrestricted), style = MaterialTheme.typography.titleMedium)
                    Text(
                        when {
                            ready -> Loc.t(R.string.on_this_device_is_always_available)
                            backgroundOn -> Loc.t(R.string.almost_done_you_still_need_to)
                            else -> Loc.t(R.string.keep_this_device_online_even_when)
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                WdsSwitch(
                    checked = backgroundOn,
                    onCheckedChange = { on ->
                        onBackgroundChange(on)
                        if (on) {
                            if (Build.VERSION.SDK_INT >= 33 && !notifGranted) {
                                notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                            } else {
                                askBattery()
                            }
                        }
                    },
                )
            }
            if (backgroundOn && !ignoring) {
                GlassTextButton(onClick = askBattery) { Text(Loc.t(R.string.grant_permission)) }
            }
            if (backgroundOn && !notifGranted) {
                Text(
                    Loc.t(R.string.notification_permission_isn_t_granted_it),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
        }
    }
}
