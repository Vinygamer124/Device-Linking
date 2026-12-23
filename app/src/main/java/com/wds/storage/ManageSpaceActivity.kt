package com.wds.storage

import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.wds.storage.ui.common.PinEntryScreen
import com.wds.storage.ui.settings.DataScreen
import com.wds.storage.ui.theme.WdsTheme

/**
 * Cài đặt Android > Ứng dụng > Lưu trữ: nhờ manageSpaceActivity, nút "Xóa dữ liệu" được thay bằng
 * "Quản lý bộ nhớ" và mở màn hình này (có PIN nếu đã đặt). Nút "Xóa bộ nhớ đệm" của hệ thống vẫn còn
 * vì bộ nhớ đệm chỉ chứa dữ liệu tạm.
 */
class ManageSpaceActivity : ComponentActivity() {
    override fun attachBaseContext(newBase: android.content.Context) {
        super.attachBaseContext(newBase)
        com.wds.storage.ui.theme.DisplayPrefs.overrideFor(newBase)?.let(::applyOverrideConfiguration)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
        enableEdgeToEdge()
        val lock = (application as WdsApplication).container.pinLock
        setContent {
            WdsTheme {
                var unlocked by remember { mutableStateOf(!lock.isSet()) }
                Box(Modifier.fillMaxSize().navigationBarsPadding()) {
                    if (unlocked) {
                        DataScreen(onBack = { finish() })
                    } else {
                        PinEntryScreen(onUnlocked = { unlocked = true }, onCancel = { finish() })
                    }
                }
            }
        }
    }

    override fun onStop() {
        super.onStop()
        if (!isChangingConfigurations) finish() // rời màn hình là khóa lại
    }
}
