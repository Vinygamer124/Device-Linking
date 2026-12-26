package com.wds.storage.ui.settings

import androidx.compose.foundation.Image
import androidx.compose.ui.draw.alpha
import androidx.compose.runtime.remember
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.wds.storage.Loc
import com.wds.storage.R
import com.wds.storage.ui.common.*
import io.github.liquidglass.liquidGlassSource
import io.github.liquidglass.rememberLiquidGlassState

@Composable
fun LiquidGlassPage(onClose: () -> Unit) {
    val ctx = LocalContext.current
    val glass = rememberLiquidGlassState()
    FullScreenPage(onClose, spacing = 16.dp) { close ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                GlassButton(onClick = close) { Text("‹") }
                Spacer(Modifier.width(16.dp))
                Text("Liquid Glass", style = MaterialTheme.typography.titleLarge)
            }
            val on = GlassConfig.ENABLED
            GlassGroup {
                GlassRow(title = "Liquid Glass",
                    subtitle = if (Loc.language() == "vi") "Tắt để máy đỡ giật" else "Turn off to reduce lag",
                    trailing = { WdsSwitch(checked = on, onCheckedChange = { GlassConfig.setEnabled(ctx, it) }) })
            }
            // Khi tắt: phần còn lại xám đi và một lớp phủ chặn mọi thao tác chạm.
            Box {
            Column(Modifier.alpha(if (on) 1f else 0.35f), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Box(Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(32.dp))) {
                Image(
                    painterResource(R.drawable.glass_preview), contentDescription = null,
                    modifier = Modifier.fillMaxSize().liquidGlassSource(glass),
                    contentScale = ContentScale.Crop,
                )
                CompositionLocalProvider(LocalGlassState provides glass) {
                    LiquidBox(
                        Modifier.align(Alignment.BottomCenter).padding(20.dp).fillMaxWidth().height(56.dp),
                        contentAlignment = Alignment.Center,
                    ) { Text("Search") }
                }
            }
            GlassGroup {
                Column(Modifier.padding(16.dp)) {
                    Text(Loc.t(R.string.glass_opacity))
                    GlassSlider(value = GlassConfig.OPACITY, onValueChange = { GlassConfig.setOpacity(ctx, it) })
                }
                GlassDivider(inset = 16.dp)
                GlassRow(title = Loc.t(R.string.glass_saver), trailing = {
                    WdsSwitch(checked = GlassConfig.SAVER, onCheckedChange = { GlassConfig.setPerf(ctx, saver = it) })
                })
                GlassRow(title = Loc.t(R.string.glass_adapt), trailing = {
                    WdsSwitch(checked = GlassConfig.ADAPT, onCheckedChange = { GlassConfig.setPerf(ctx, adapt = it) })
                })
            }
            GlassGroup {
                Column(Modifier.padding(16.dp)) {
                    Text(Loc.t(R.string.glass_merge))
                    GlassSlider(GlassConfig.MERGE, { GlassConfig.setAdvanced(ctx, merge = it) }, valueRange = 0f..28f)
                    Text(Loc.t(R.string.glass_blur))
                    GlassSlider(GlassConfig.BLUR, { GlassConfig.setAdvanced(ctx, blur = it) })
                    Text(Loc.t(R.string.glass_elastic))
                    GlassSlider(GlassConfig.ELASTIC, { GlassConfig.setAdvanced(ctx, elastic = it) }, valueRange = 0f..2f)
                    Text(Loc.t(R.string.glass_shine))
                    GlassSlider(GlassConfig.SHINE, { GlassConfig.setAdvanced(ctx, shine = it) })
                }
                GlassDivider(inset = 16.dp)
                GlassButton(onClick = { GlassConfig.setAdvanced(ctx, 16f, 0.5f, 1f, 0.5f) }) { Text(Loc.t(R.string.glass_reset)) }
            }
            }
            if (!on) Box(Modifier.matchParentSize().clickable(
                interactionSource = remember { MutableInteractionSource() }, indication = null) {})
            }
    }
}
