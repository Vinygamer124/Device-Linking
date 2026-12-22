package io.github.liquidglass

import android.os.Build
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import io.github.liquidglass.internal.CaptureSourceElement

/** The rendering pipeline behind a glass surface. */
public enum class LiquidGlassEngine {
    /** [Haze] on Android 13+, [OpenGl] on older releases. */
    Auto,

    /** Haze backdrop blur with an AGSL lens. Falls back to [OpenGl] below Android 13. */
    Haze,

    /** Library-owned backdrop capture with an OpenGL ES 2.0 blur and lens. */
    OpenGl,

    /** No backdrop sampling: a flat translucent surface, for reduced-effects settings. */
    Tint,
}

internal fun resolveEngine(requested: LiquidGlassEngine, sdk: Int): LiquidGlassEngine =
    if (requested == LiquidGlassEngine.Tint) LiquidGlassEngine.Tint else LiquidGlassEngine.OpenGl

/**
 * Connects the content marked with [liquidGlassSource] to the glass surfaces drawn above it.
 * Create it with [rememberLiquidGlassState].
 */
@Stable
public class LiquidGlassState internal constructor(
    /** The resolved engine; never [LiquidGlassEngine.Auto]. */
    public val engine: LiquidGlassEngine,
    internal val sourceLayer: GraphicsLayer,
) {
    internal var sourceCoordinates: LayoutCoordinates? = null
    internal var sourceRecorded: Boolean by mutableStateOf(false)
    internal var drawCount: Int = 0
    internal var lastDrawWidth: Int = 0
    internal var lastDrawHeight: Int = 0
    internal var lastOnScreen: Boolean = true
    internal var lastHadBackground: Boolean = false

    init {
        LiquidGlassDiagnostics.register(this)
    }
}

/** Creates and remembers a [LiquidGlassState]. */
@Composable
public fun rememberLiquidGlassState(
    engine: LiquidGlassEngine = LiquidGlassEngine.Auto,
): LiquidGlassState {
    val resolved = resolveEngine(engine, Build.VERSION.SDK_INT)
    return key(resolved) {
        val layer = rememberGraphicsLayer()
        remember { LiquidGlassState(resolved, layer) }
    }
}

/**
 * Marks the content that glass surfaces refract. Apply it to a sibling drawn *behind* the glass,
 * never to an ancestor of a glass surface, and give the content an opaque background.
 * Anything the source does not paint is captured as transparent black, so pass [background] to paint the
 * opaque backdrop (colour, gradients) inside the recording. It is drawn behind the content, on screen too, unless
 * [drawOnScreen] is false: then the background only feeds the glass and the content is drawn normally.
 */
public fun Modifier.liquidGlassSource(
    state: LiquidGlassState,
    background: (androidx.compose.ui.graphics.drawscope.DrawScope.() -> Unit)? = null,
    drawOnScreen: Boolean = true,
): Modifier =
    when (state.engine) {
        LiquidGlassEngine.OpenGl ->
            onGloballyPositioned { state.sourceCoordinates = it }.then(CaptureSourceElement(state, background, drawOnScreen))
        else -> this
    }
