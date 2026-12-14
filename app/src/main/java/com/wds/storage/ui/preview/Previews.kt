package com.wds.storage.ui.preview

import com.wds.storage.R
import com.wds.storage.Loc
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
        Text(Loc.t(R.string.devices), style = MaterialTheme.typography.headlineLarge)
        Text(Loc.t(R.string.secondary_text_on_a_grouped_background), color = Ios.colors.secondaryLabel, style = MaterialTheme.typography.bodyMedium)
        GlassCard(Modifier.padding(0.dp)) {
            Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(Loc.t(R.string.s_28dp_rounded_card), style = MaterialTheme.typography.titleMedium)
                Text(Loc.t(R.string.text_with_no_color_set_must), style = MaterialTheme.typography.bodyMedium)
                Text(Loc.t(R.string.secondary_text), style = MaterialTheme.typography.bodySmall, color = p.inkSoft)
                GlassProgress(0.6f)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    GlassPrimaryButton(onClick = {}) { Text(Loc.t(R.string.primary_2)) }
                    GlassTonalButton(onClick = {}) { Text("Tinted") }
                    GlassTextButton(onClick = {}) { Text(Loc.t(R.string.text)) }
                }
                Row { WdsSwitch(true, {}); WdsSwitch(false, {}) }
            }
        }
        GlassSegmented(listOf(Loc.t(R.string.system), Loc.t(R.string.light_2), Loc.t(R.string.dark)), 1, {})
        GlassGroup {
            GlassRow(Loc.t(R.string.remote_control), icon = Icons.Filled.Storage, iconTint = p.indigo, subtitle = Loc.t(R.string.let_other_devices_control_this_one),
                trailing = { Icon(Icons.Filled.ChevronRight, null, tint = p.inkTertiary) })
            GlassDivider()
            GlassRow(Loc.t(R.string.data), icon = Icons.Filled.Settings, iconTint = p.orange)
        }
        GlassMiniPlayer("anh-ky-niem.mp4", "42% · 8,1 MB/s", 0.42f, onPause = {}, onClick = {})
        GlassNavBar(
            items = listOf(
                GlassNavItem("devices", Loc.t(R.string.devices), Icons.Filled.PhoneAndroid),
                GlassNavItem("files", Loc.t(R.string.files), Icons.Filled.Folder),
                GlassNavItem("transfer", Loc.t(R.string.transfers), Icons.Filled.SwapVert),
                GlassNavItem("settings", Loc.t(R.string.settings), Icons.Filled.Settings),
            ),
            selectedRoute = "devices", onSelect = {},
            action = GlassNavAction(Icons.Filled.QrCodeScanner, Loc.t(R.string.pair)) {},
        )
    }
}

@Preview(name = "Light", showBackground = true, heightDp = 900)
@Composable
private fun GalleryLight() = WdsTheme(forceDark = false) { Gallery() }

@Preview(name = "Dark", uiMode = UI_MODE_NIGHT_YES, showBackground = true, heightDp = 900)
@Composable
private fun GalleryDark() = WdsTheme(forceDark = true) { Gallery() }
