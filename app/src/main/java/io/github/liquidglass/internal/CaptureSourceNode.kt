package io.github.liquidglass.internal

import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.invalidateDraw
import io.github.liquidglass.LiquidGlassState

/** Records the source into a layer that glass surfaces can replay into a bitmap. */
internal data class CaptureSourceElement(
    private val state: LiquidGlassState,
    private val background: (DrawScope.() -> Unit)?,
) : ModifierNodeElement<CaptureSourceNode>() {
    override fun create(): CaptureSourceNode = CaptureSourceNode(state, background)
    override fun update(node: CaptureSourceNode) {
        node.state = state
        node.background = background
        node.invalidateDraw()
    }
}

internal class CaptureSourceNode(
    var state: LiquidGlassState,
    var background: (DrawScope.() -> Unit)?,
) : Modifier.Node(), DrawModifierNode {
    override fun ContentDrawScope.draw() {
        // The background is part of the recording: a transparent source would be blurred as black.
        state.sourceLayer.record {
            background?.invoke(this)
            this@draw.drawContent()
        }
        drawLayer(state.sourceLayer)
        if (!state.sourceRecorded) state.sourceRecorded = true
    }

    override fun onDetach() {
        state.sourceRecorded = false
        state.sourceCoordinates = null
    }
}
