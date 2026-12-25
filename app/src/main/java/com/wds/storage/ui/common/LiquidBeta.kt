package com.wds.storage.ui.common

import androidx.compose.runtime.*
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.wds.storage.ui.theme.Ios
import io.github.liquidglass.LiquidGlass
import io.github.liquidglass.LiquidGlassDefaults
import io.github.liquidglass.LiquidGlassState
import io.github.liquidglass.LiquidGlassStyle

/** Chỉ cấp cho lớp phủ nổi: kính nằm trong chính nguồn của nó sẽ tự chụp lại mình. */
val LocalGlassState = staticCompositionLocalOf<LiquidGlassState?> { null }

/** Nguồn kính của màn hình cho cửa sổ nổi (menu): cửa sổ riêng không nằm trong nguồn nên không tự chụp lại mình. */
val LocalMenuGlass = staticCompositionLocalOf<LiquidGlassState?> { null }
val LocalMenuBackdrop = staticCompositionLocalOf<Backdrop?> { null }

/** Kính nổi dạng viên thuốc/tròn. Bản beta dùng thư viện liquidglass, còn lại dùng kính cũ. */
@Composable
fun LiquidBox(
    modifier: Modifier,
    inner: Modifier = Modifier,
    elevation: Dp = 8.dp,
    contentAlignment: Alignment = Alignment.TopStart,
    overChildren: Boolean = false,
    content: @Composable BoxScope.() -> Unit,
) {
    val modifier = modifier.elastic(overChildren = overChildren, lit = GlassConfig.LIQUID_BETA)
    val state = LocalGlassState.current
    if (GlassConfig.LIQUID_BETA && state != null) {
        val c = Ios.colors
        val o = GlassConfig.OPACITY
        var bounds by remember { mutableStateOf<Rect?>(null) }
        val inverted = rememberBackdropInverted(state, c.dark) { bounds }
        val dark = c.dark != inverted
        val style = LiquidGlassStyle.Regular.copy(
            blurRadius = ((2f + 10f * o) * GlassConfig.BLUR * 2f).dp,
            tint = if (dark) Color(0xFF0B0D14).copy(alpha = 0.25f + 0.45f * o)
                else Color.White.copy(alpha = 0.30f + 0.45f * o),
            shadowRadius = elevation,
        )
        LiquidGlass(state, modifier.onGloballyPositioned { bounds = it.boundsInWindow() }, style, cornerRadius = LiquidGlassDefaults.Capsule, mergeable = true) {
            CompositionLocalProvider(LocalGlassInk provides if (inverted) (if (dark) Color.White else Color.Black) else null) {
                Box(inner, contentAlignment = contentAlignment, content = content)
            }
        }
    } else {
        Box(
            modifier.liquidGlass(androidx.compose.foundation.shape.CircleShape, shadowElevation = elevation).then(inner),
            contentAlignment = contentAlignment,
            content = content,
        )
    }
}
