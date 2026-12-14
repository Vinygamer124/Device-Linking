package com.wds.storage.update.ui

import com.wds.storage.R
import com.wds.storage.Loc
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.NewReleases
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.wds.storage.ui.common.iosClickable
import com.wds.storage.ui.common.rememberGlassPalette
import com.wds.storage.update.UpdateChecker
import com.wds.storage.update.UpdateInfo

/** Mở trang Release trong trình duyệt; lỗi (không có trình duyệt) thì bỏ qua. */
fun openRelease(ctx: android.content.Context, info: UpdateInfo) {
    runCatching { ctx.startActivity(UpdateChecker.viewIntent(info.url)) }
}

/** Thẻ nhắc có bản mới: bấm vào để mở trang Release trên GitHub, dấu × để ẩn tới khi có bản mới hơn. */
@Composable
fun UpdateBanner(info: UpdateInfo, onDismiss: (() -> Unit)?, modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    val p = rememberGlassPalette()
    Row(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(24.dp))
            .background(p.blue.copy(alpha = if (p.dark) 0.22f else 0.14f))
            .iosClickable { openRelease(ctx, info) }
            .padding(start = 14.dp, top = 12.dp, bottom = 12.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(Icons.Filled.NewReleases, contentDescription = null, tint = p.readable(p.blue, 0.14f), modifier = Modifier.size(26.dp))
        Column(Modifier.weight(1f)) {
            Text(Loc.t(R.string.new_update_available), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            Text(
                Loc.t(R.string.tap_to_open_the_release_page_2, info.title),
                style = MaterialTheme.typography.bodySmall, color = p.inkSoft, maxLines = 2, overflow = TextOverflow.Ellipsis,
            )
        }
        if (onDismiss != null) {
            IconButton(onClick = onDismiss, modifier = Modifier.size(40.dp)) {
                Icon(Icons.Filled.Close, contentDescription = Loc.t(R.string.hide), tint = p.inkSoft, modifier = Modifier.size(20.dp))
            }
        }
    }
}
