package com.wds.storage.ui.files

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ScreenRotation
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.wds.storage.Loc
import com.wds.storage.R
import com.wds.storage.ui.common.GlassLabel
import com.wds.storage.ui.theme.Ios
import io.github.liquidglass.LiquidGlassState

/** Thanh trên của trình xem, dùng chung cho ảnh và video: đóng, tên tệp, xoay màn hình, số thứ tự. */
@Composable
internal fun MediaTopBar(
    glass: LiquidGlassState,
    title: String,
    counter: String?,
    onClose: () -> Unit,
    onRotate: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val ink = Ios.colors.onMedia
    Row(
        modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        GlassLabel(glass, Modifier.size(48.dp), onClick = onClose) {
            Icon(Icons.Filled.Close, contentDescription = Loc.t(R.string.close), tint = ink)
        }
        Box(Modifier.weight(1f)) {
            GlassLabel(glass, Modifier.height(48.dp)) {
                Text(
                    title, color = ink, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier.padding(horizontal = 18.dp),
                )
            }
        }
        GlassLabel(glass, Modifier.size(48.dp), onClick = onRotate) {
            Icon(Icons.Filled.ScreenRotation, contentDescription = Loc.t(R.string.rotate_screen), tint = ink)
        }
        if (counter != null) {
            GlassLabel(glass, Modifier.height(48.dp)) {
                Text(counter, color = ink, style = MaterialTheme.typography.labelMedium,
                    modifier = Modifier.padding(horizontal = 16.dp))
            }
        }
    }
}
