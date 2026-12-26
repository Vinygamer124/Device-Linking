package io.github.liquidglass.internal

import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import kotlin.math.roundToInt

/**
 * Thay cho `layer.record { }` trong drawWithContent. Bản ngầm định đưa cho scope mới một Density trỏ ngược lại chính nó,
 * nên toPx() bên trong có thể đệ quy tới tràn ngăn xếp (StackOverflowError trên Android 13+). Ở đây Density được truyền
 * tường minh, và scope ngoài được trỏ sang lớp đang ghi để drawContent() vẫn vẽ vào đúng lớp.
 */
internal fun ContentDrawScope.recordSafe(
    layer: GraphicsLayer,
    size: IntSize = IntSize(this.size.width.roundToInt(), this.size.height.roundToInt()),
    block: DrawScope.() -> Unit,
) {
    val outer = drawContext
    layer.record(Density(density, fontScale), layoutDirection, size) {
        val canvas = outer.canvas
        val outerLayer = outer.graphicsLayer
        outer.canvas = drawContext.canvas
        outer.graphicsLayer = drawContext.graphicsLayer
        try {
            block()
        } finally {
            outer.canvas = canvas
            outer.graphicsLayer = outerLayer
        }
    }
}
