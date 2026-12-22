package com.wds.storage.ui.settings

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.wds.storage.Loc
import com.wds.storage.R
import com.wds.storage.ui.common.*
import io.github.liquidglass.liquidGlassSource
import io.github.liquidglass.rememberLiquidGlassState

@Composable
fun LiquidGlassPage(onClose: () -> Unit) {
    val ctx = LocalContext.current
    val glass = rememberLiquidGlassState()
    Dialog(onClose, DialogProperties(usePlatformDefaultWidth = false)) {
        Column(
            Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)
                .verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                GlassButton(onClick = onClose) { Text("‹") }
                Spacer(Modifier.width(16.dp))
                Text("Liquid Glass", style = MaterialTheme.typography.titleLarge)
            }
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
    }
}
