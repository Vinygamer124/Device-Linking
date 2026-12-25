package com.wds.storage.ui.common

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.liquidglass.LiquidGlass
import io.github.liquidglass.LiquidGlassState
import io.github.liquidglass.LiquidGlassStyle

/** Glass label that follows the finger, stretches, lights up under it and springs back. */
@Composable
fun GlassLabel(
    state: LiquidGlassState,
    modifier: Modifier = Modifier,
    style: LiquidGlassStyle = LiquidGlassStyle.Clear,
    corner: Dp = 28.dp,
    onClick: (() -> Unit)? = null,
    elastic: Boolean = true,
    content: @Composable BoxScope.() -> Unit,
) {
    if (!GlassConfig.LIQUID_BETA) {
        // Liquid Glass tắt: nền tối trong đơn giản trên ảnh/video, đàn hồi giữ nguyên.
        Box(
            modifier.elastic(elastic, shine = 0.5f, corner = corner)
                .clip(RoundedCornerShape(corner))
                .background(Color.Black.copy(alpha = 0.45f))
                .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier),
            contentAlignment = Alignment.Center,
            content = content,
        )
        return
    }
    LiquidGlass(
        state = state,
        modifier = modifier.elastic(elastic, shine = 0.5f, corner = corner),
        style = style,
        cornerRadius = corner,
        onClick = onClick,
        mergeable = true,
        content = content,
    )
}
