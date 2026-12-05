package com.wds.storage.ui.preview

import android.content.res.Configuration.UI_MODE_NIGHT_YES
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.SwapVert
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.wds.storage.ui.common.GlassCard
import com.wds.storage.ui.common.GlassDivider
import com.wds.storage.ui.common.GlassGroup
import com.wds.storage.ui.common.GlassMiniPlayer
import com.wds.storage.ui.common.GlassNavAction
import com.wds.storage.ui.common.GlassNavBar
import com.wds.storage.ui.common.GlassNavItem
import com.wds.storage.ui.common.GlassPrimaryButton
import com.wds.storage.ui.common.GlassProgress
import com.wds.storage.ui.common.GlassRow
import com.wds.storage.ui.common.GlassSegmented
import com.wds.storage.ui.common.GlassTextButton
import com.wds.storage.ui.common.GlassTonalButton
import com.wds.storage.ui.common.WdsSwitch
import com.wds.storage.ui.common.rememberGlassPalette
import com.wds.storage.ui.theme.Ios
import com.wds.storage.ui.theme.WdsTheme

/**
 * Bộ xem trước để soát tương phản ở cả hai chế độ (chữ phụ ≥ 4.5:1). Các màn hình thật cần ViewModel
 * nên được soát bằng cách chạy app ở Sáng và Tối (Cài đặt → Giao diện).
 */
@Composable
private fun Gallery() {
    val p = rememberGlassPalette()
    Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Thiết bị", style = MaterialTheme.typography.headlineLarge)
        Text("Chữ phụ trên nền Grouped", color = Ios.colors.secondaryLabel, style = MaterialTheme.typography.bodyMedium)
        GlassCard(Modifier.padding(0.dp)) {
            Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Thẻ bo 28dp", style = MaterialTheme.typography.titleMedium)
                Text("Text không đặt màu phải đọc được", style = MaterialTheme.typography.bodyMedium)
                Text("Chữ phụ", style = MaterialTheme.typography.bodySmall, color = p.inkSoft)
                GlassProgress(0.6f)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    GlassPrimaryButton(onClick = {}) { Text("Chính") }
                    GlassTonalButton(onClick = {}) { Text("Tinted") }
                    GlassTextButton(onClick = {}) { Text("Chữ") }
                }
                Row { WdsSwitch(true, {}); WdsSwitch(false, {}) }
            }
        }
        GlassSegmented(listOf("Hệ thống", "Sáng", "Tối"), 1, {})
        GlassGroup {
            GlassRow("Điều khiển từ xa", icon = Icons.Filled.Storage, iconTint = p.indigo, subtitle = "Cho thiết bị khác điều khiển",
                trailing = { Icon(Icons.Filled.ChevronRight, null, tint = p.inkTertiary) })
            GlassDivider()
            GlassRow("Dữ liệu", icon = Icons.Filled.Settings, iconTint = p.orange)
        }
        GlassMiniPlayer("anh-ky-niem.mp4", "42% · 8,1 MB/s", 0.42f, onPause = {}, onClick = {})
        GlassNavBar(
            items = listOf(
                GlassNavItem("devices", "Thiết bị", Icons.Filled.PhoneAndroid),
                GlassNavItem("files", "Tệp", Icons.Filled.Folder),
                GlassNavItem("transfer", "Truyền", Icons.Filled.SwapVert),
                GlassNavItem("settings", "Cài đặt", Icons.Filled.Settings),
            ),
            selectedRoute = "devices", onSelect = {},
            action = GlassNavAction(Icons.Filled.QrCodeScanner, "Ghép nối") {},
        )
    }
}

@Preview(name = "Sáng", showBackground = true, heightDp = 900)
@Composable
private fun GalleryLight() = WdsTheme(forceDark = false) { Gallery() }

@Preview(name = "Tối", uiMode = UI_MODE_NIGHT_YES, showBackground = true, heightDp = 900)
@Composable
private fun GalleryDark() = WdsTheme(forceDark = true) { Gallery() }
