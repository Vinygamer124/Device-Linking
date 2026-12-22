package com.wds.storage.ui.common

import androidx.compose.foundation.layout.BoxScope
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
    content: @Composable BoxScope.() -> Unit,
) {
    LiquidGlass(
        state = state,
        modifier = modifier.elastic(shine = 0.5f, corner = corner),
        style = style,
        cornerRadius = corner,
        onClick = onClick,
        mergeable = true,
        content = content,
    )
}
