package com.wds.storage

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import com.wds.storage.ui.settings.UsbGuidePage
import com.wds.storage.ui.theme.WdsTheme

/** Hiện trong bảng "Chọn một ứng dụng cho thiết bị USB": mở thẳng trang kiểm tra USB. */
class UsbAttachActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { WdsTheme { UsbGuidePage { finish() } } }
    }
}
