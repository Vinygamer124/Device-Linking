package io.github.liquidglass.internal

import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import io.github.liquidglass.LiquidGlassState
import kotlin.math.roundToInt

/** Records the source into a layer that glass surfaces can replay into a bitmap. */
internal data class CaptureSourceElement(
    private val state: LiquidGlassState,
    private val background: (DrawScope.() -> Unit)?,
    private val drawOnScreen: Boolean = true,
) : ModifierNodeElement<CaptureSourceNode>() {
    override fun create(): CaptureSourceNode = CaptureSourceNode(state, background, drawOnScreen)
    override fun update(node: CaptureSourceNode) {
        node.state = state
        node.background = background
        node.drawOnScreen = drawOnScreen
    }
}

internal class CaptureSourceNode(
    var state: LiquidGlassState,
    var background: (DrawScope.() -> Unit)?,
    var drawOnScreen: Boolean = true,
) : Modifier.Node(), DrawModifierNode {
    override fun ContentDrawScope.draw() {
        // The background is part of the recording: a transparent source would be blurred as black.
        // Explicit density: the implicit overload hands the new scope a Density that delegates back to itself, so any
        // toPx() inside [background] overflowed the stack.
        val pixels = IntSize(size.width.roundToInt().coerceAtLeast(1), size.height.roundToInt().coerceAtLeast(1))
        state.sourceLayer.record(Density(density, fontScale), layoutDirection, pixels) {
            background?.invoke(this)
            // record(density, ...) does not redirect the outer scope, so drawContent() would still paint on screen
            // and then be covered by the opaque layer. Point the outer scope at the layer while it records.
            val outer = this@draw.drawContext
            val screenCanvas = outer.canvas
            val screenLayer = outer.graphicsLayer
            outer.canvas = drawContext.canvas
            outer.graphicsLayer = drawContext.graphicsLayer
            try {
                this@draw.drawContent()
            } finally {
                outer.canvas = screenCanvas
                outer.graphicsLayer = screenLayer
            }
        }
        // Without drawOnScreen the background only feeds the glass; the content is drawn directly.
        if (drawOnScreen) drawLayer(state.sourceLayer) else drawContent()
        state.drawCount++
        state.lastDrawWidth = pixels.width
        state.lastDrawHeight = pixels.height
        state.lastOnScreen = drawOnScreen
        state.lastHadBackground = background != null
        if (!state.sourceRecorded) state.sourceRecorded = true
    }

    override fun onDetach() {
        state.sourceRecorded = false
        state.sourceCoordinates = null
    }
}
