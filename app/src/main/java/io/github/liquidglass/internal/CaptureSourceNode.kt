package io.github.liquidglass.internal

import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import io.github.liquidglass.LiquidGlassState

/** Records the source into a layer that glass surfaces can replay into a bitmap. */
internal data class CaptureSourceElement(private val state: LiquidGlassState) :
    ModifierNodeElement<CaptureSourceNode>() {
    override fun create(): CaptureSourceNode = CaptureSourceNode(state)
    override fun update(node: CaptureSourceNode) {
        node.state = state
    }
}

internal class CaptureSourceNode(var state: LiquidGlassState) : Modifier.Node(), DrawModifierNode {
    override fun ContentDrawScope.draw() {
        state.sourceLayer.record { this@draw.drawContent() }
        drawLayer(state.sourceLayer)
        if (!state.sourceRecorded) state.sourceRecorded = true
    }

    override fun onDetach() {
        state.sourceRecorded = false
        state.sourceCoordinates = null
    }
}
