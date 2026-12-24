package com.wds.storage.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.wds.storage.WdsApplication

/**
 * Sau khi khởi động máy, nếu người dùng đã bật "Chạy nền" thì bật lại service để máy này phục vụ các máy khác.
 * Gọi startForegroundService trực tiếp trong onReceive (đang có ngoại lệ cho BOOT_COMPLETED);
 * loại connectedDevice không nằm trong danh sách bị cấm khởi chạy từ BOOT_COMPLETED ở Android 14+.
 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED) return
        val app = context.applicationContext as WdsApplication
        // Khởi động lại máy thì ngừng chia sẻ vị trí; chủ máy phải tự bật lại.
        app.container.locationHost.setSharing(false)
        if (app.container.settings.settings.value.backgroundService) {
            ServiceController.startService(context.applicationContext)
        }
    }
}
