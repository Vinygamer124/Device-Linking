package io.github.liquidglass.internal

import android.graphics.Bitmap
import android.util.Log
import android.view.TextureView
import android.view.ViewTreeObserver
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionOnScreen
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.viewinterop.AndroidView
import io.github.liquidglass.LiquidGlassState
import io.github.liquidglass.LiquidGlassStyle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.withContext

private class Coordinates {
    var glass: LayoutCoordinates? = null
}

/**
 * Android 12 and below (or forced): capture the source behind this pane, then blur and refract it
 * with OpenGL ES. Captures run only when the window draws, and unchanged pixels are not uploaded,
 * so an idle screen stops rendering.
 */
@Composable
internal fun OpenGlGlassLayer(
    state: LiquidGlassState,
    style: LiquidGlassStyle,
    cornerRadius: Dp,
    touch: () -> Triple<Float, Float, Float>,
    modifier: Modifier,
    merge: () -> MergeShape = { MergeShape() },
) {
    var ready by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    if (failed) {
        TintGlassLayer(style, cornerRadius, modifier)
        return
    }

    val density = LocalDensity.current
    val layoutDirection = LocalLayoutDirection.current
    val view = LocalView.current
    val captureLayer = rememberGraphicsLayer()
    val surface = remember { GlassSurface(onFirstFrame = { ready = true }, onFailure = { failed = true; io.github.liquidglass.LiquidGlassDiagnostics.note("OpenGL failure -> tint fallback") }) }
    val coordinates = remember { Coordinates() }
    val frames = remember { Channel<Unit>(Channel.CONFLATED) }
    var size by remember { mutableStateOf(IntSize.Zero) }
    val currentStyle by rememberUpdatedState(style)
    val currentTouch by rememberUpdatedState(touch)
    val currentMerge by rememberUpdatedState(merge)

    DisposableEffect(view) {
        val listener = ViewTreeObserver.OnPreDrawListener {
            frames.trySend(Unit)
            true
        }
        view.viewTreeObserver.addOnPreDrawListener(listener)
        onDispose { view.viewTreeObserver.removeOnPreDrawListener(listener) }
    }

    // A capture is also due when the source first records, or the pane or blur changes.
    LaunchedEffect(state) {
        snapshotFlow { Triple(state.sourceRecorded, size, currentStyle.blurRadius) }
            .collectLatest { frames.trySend(Unit) }
    }

    // Uniforms follow size, style and touch without recapturing the backdrop.
    LaunchedEffect(density, cornerRadius) {
        snapshotFlow {
            val (x, y, strength) = currentTouch()
            val shape = currentMerge()
            // [size] is the pane including its margin; the optics describe the element inside it.
            OpticsUniforms.from(
                currentStyle, size.width - shape.pad * 2, size.height - shape.pad * 2, density.density,
                with(density) { cornerRadius.toPx() }, x, y, strength, shape,
            )
        }.collectLatest { if (it.width > 0f && it.height > 0f) surface.setUniforms(it) }
    }

    LaunchedEffect(state, density, layoutDirection) {
        var previous: Bitmap? = null
        var previousRegion: CaptureRegion? = null
        var previousSize = IntSize.Zero
        for (frame in frames) {
            if (!state.sourceRecorded) continue
            val source = state.sourceCoordinates?.takeIf { it.isAttached } ?: continue
            val glass = coordinates.glass?.takeIf { it.isAttached } ?: continue
            if (size.width <= 0 || size.height <= 0) continue
            val paneSize = size
            val offset = glass.positionOnScreen() - source.positionOnScreen()
            val sigma = OpticsUniforms.sigmaFor(currentStyle.blurRadius.value * density.density)
            val region = CaptureRegion.of(
                offset.x, offset.y, paneSize.width, paneSize.height, source.size.width, source.size.height, sigma,
            ) ?: continue

            val (bitmap, changed) = try {
                captureLayer.record(density, layoutDirection, IntSize(region.width, region.height)) {
                    translate(-region.left.toFloat(), -region.top.toFloat()) { drawLayer(state.sourceLayer) }
                }
                val captured = captureLayer.toImageBitmap().asAndroidBitmap()
                withContext(Dispatchers.Default) {
                    val software = if (captured.config == Bitmap.Config.ARGB_8888) {
                        captured
                    } else {
                        checkNotNull(captured.copy(Bitmap.Config.ARGB_8888, false)) { "Bitmap copy failed" }
                    }
                    software to (previous?.sameAs(software) != true)
                }
            } catch (error: IllegalStateException) {
                Log.e("LiquidGlass", "Backdrop capture failed, using the tint fallback", error)
                failed = true
                break
            } catch (error: IllegalArgumentException) {
                Log.e("LiquidGlass", "Backdrop capture failed, using the tint fallback", error)
                failed = true
                break
            }
            if (changed || region != previousRegion || paneSize != previousSize) {
                surface.setBackdrop(bitmap, region.originX, region.originY, paneSize.width, paneSize.height)
                previousSize = paneSize
                previous = bitmap
                previousRegion = region
            }
            // Each capture is a GPU readback per surface: cap it at about 30 per second.
            // The conflated channel keeps the latest request, so the final frame is never lost.
            delay(io.github.liquidglass.LiquidGlassPerf.captureDelayMs)
        }
    }

    Box(
        modifier
            .onSizeChanged { size = it }
            .onGloballyPositioned {
                coordinates.glass = it
                frames.trySend(Unit)
            },
    ) {
        if (!ready) TintGlassLayer(style, cornerRadius, Modifier.matchParentSize().padding(with(density) { currentMerge().pad.toDp() }))
        AndroidView(
            factory = { context ->
                TextureView(context).apply {
                    isOpaque = false
                    surfaceTextureListener = surface
                }
            },
            modifier = Modifier.matchParentSize(),
        )
    }
}
