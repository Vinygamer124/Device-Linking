package com.wds.storage.ui.settings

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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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
            Box(Modifier.fillMaxWidth().height(300.dp).clip(RoundedCornerShape(32.dp))) {
                Column(
                    Modifier.fillMaxSize().liquidGlassSource(glass)
                        .background(Brush.verticalGradient(listOf(Color(0xFF4A90E2), Color(0xFF2E7D4F), Color(0xFFE8E5DF))))
                        .padding(24.dp),
                    verticalArrangement = Arrangement.Bottom,
                ) {
                    Text("Device Linking", color = Color.Black, fontSize = 28.sp)
                    Text("Kéo thanh bên dưới để xem kính đổi độ đục. ".repeat(3), color = Color.Black)
                }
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
                GlassRow(title = Loc.t(R.string.glass_link), trailing = {
                    WdsSwitch(checked = GlassConfig.LINK, onCheckedChange = { GlassConfig.setPerf(ctx, link = it) })
                })
            }
        }
    }
}
