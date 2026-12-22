package com.wds.storage.ui.files

import com.wds.storage.R
import com.wds.storage.Loc
import android.net.Uri
import androidx.annotation.OptIn
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import com.wds.storage.ui.theme.Ios
import java.io.File
import android.graphics.Bitmap
import android.view.LayoutInflater
import android.view.TextureView
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material3.Icon
import com.wds.storage.ui.common.GlassSlider
import android.app.Activity
import android.content.ContextWrapper
import android.content.pm.ActivityInfo
import androidx.compose.material.icons.filled.ScreenRotation
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import com.wds.storage.ui.common.GlassConfig
import com.wds.storage.ui.common.GlassLabel
import io.github.liquidglass.LiquidGlass
import io.github.liquidglass.LiquidGlassEngine
import io.github.liquidglass.LiquidGlassStyle
import io.github.liquidglass.liquidGlassSource
import io.github.liquidglass.rememberLiquidGlassState
import kotlin.math.roundToInt
import kotlinx.coroutines.delay

/**
 * Trình phát video bằng Media3 ExoPlayer thay cho VideoView (MediaPlayer cũ):
 *  - đọc được nhiều container hơn (MKV, WebM, TS, MP4 phân mảnh...), tua chính xác hơn;
 *  - [DefaultRenderersFactory.setEnableDecoderFallback]: bộ giải mã đầu tiên khởi tạo lỗi (hay gặp với HEVC/AV1 trên máy
 *    yếu) thì tự thử bộ giải mã tiếp theo, kể cả bộ giải mã phần mềm của hệ thống, thay vì báo lỗi ngay;
 *  - EXTENSION_RENDERER_MODE_PREFER: nếu sau này thêm bộ giải mã mở rộng (FFmpeg) vào app, nó được ưu tiên tự động.
 * Tạm dừng khi app ra nền và giải phóng bộ giải mã khi rời màn hình.
 */
@OptIn(UnstableApi::class)
@Composable
internal fun VideoPlayer(
    file: File,
    title: String,
    counter: String?,
    onClose: () -> Unit,
    onPrevious: (() -> Unit)?,
    onNext: (() -> Unit)?,
) {
    val ctx = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var error by remember(file.path) { mutableStateOf<String?>(null) }

    val player = remember(file.path) {
        val renderers = DefaultRenderersFactory(ctx)
            .setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_PREFER)
            .setEnableDecoderFallback(true)
        ExoPlayer.Builder(ctx, renderers).build().apply {
            setMediaItem(MediaItem.fromUri(Uri.fromFile(file)))
            playWhenReady = true
            prepare()
        }
    }

    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onPlayerError(e: PlaybackException) {
                error = Loc.t(R.string.couldn_t_play_this_video_this, e.errorCodeName)
            }
        }
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) player.pause()
        }
        player.addListener(listener)
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            player.removeListener(listener)
            player.release()
        }
    }

    var playing by remember(player) { mutableStateOf(true) }
    var position by remember(player) { mutableLongStateOf(0L) }
    var duration by remember(player) { mutableLongStateOf(0L) }
    var controls by remember { mutableStateOf(true) }
    var touches by remember { mutableIntStateOf(0) }
    var holding by remember { mutableStateOf(false) }
    val activity = remember(ctx) { generateSequence(ctx) { (it as? ContextWrapper)?.baseContext }.filterIsInstance<Activity>().firstOrNull() }
    var landscape by remember { mutableStateOf(false) }
    DisposableEffect(activity) {
        onDispose { activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED }
    }
    var texture by remember { mutableStateOf<TextureView?>(null) }

    // The glass cannot sample the video view directly: copy its frames into a layer only the glass sees.
    val glass = rememberLiquidGlassState(if (GlassConfig.LIQUID_BETA) LiquidGlassEngine.Auto else LiquidGlassEngine.Tint)
    var frame by remember { mutableStateOf<Frame?>(null) }
    var origin by remember { mutableStateOf(Offset.Zero) }

    LaunchedEffect(player) {
        while (true) {
            playing = player.playWhenReady && player.playbackState != Player.STATE_ENDED
            position = player.currentPosition.coerceAtLeast(0L)
            duration = player.duration.coerceAtLeast(0L)
            delay(200)
        }
    }
    LaunchedEffect(controls, playing, touches, holding) {
        if (controls && playing && !holding) {
            delay(3_000)
            controls = false
        }
    }
    LaunchedEffect(texture, controls) {
        val view = texture ?: return@LaunchedEffect
        if (!controls || !GlassConfig.LIQUID_BETA) return@LaunchedEffect
        // Two buffers, so the one on screen is never overwritten.
        val buffers = arrayOfNulls<Bitmap>(2)
        var turn = 0
        val at = IntArray(2)
        while (true) {
            if (view.isAvailable && view.width > 1 && view.height > 1) {
                val w = view.width / 2
                val h = view.height / 2
                val bitmap = buffers[turn]?.takeIf { it.width == w && it.height == h }
                    ?: Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { buffers[turn] = it }
                view.getBitmap(bitmap)
                view.getLocationInWindow(at)
                frame = Frame(bitmap.asImageBitmap(), IntOffset(at[0], at[1]), IntSize(view.width, view.height))
                turn = 1 - turn
            }
            delay(33)
        }
    }

    Box(
        Modifier.fillMaxSize().pointerInput(Unit) {
            // Còn ngón tay trên màn hình thì không tự ẩn nút.
            awaitPointerEventScope {
                while (true) holding = awaitPointerEvent(PointerEventPass.Initial).changes.any { it.pressed }
            }
        },
    ) {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { c ->
                (LayoutInflater.from(c).inflate(R.layout.video_texture_view, null) as PlayerView).apply {
                    this.player = player
                    texture = videoSurfaceView as? TextureView
                }
            },
            update = { it.player = player },
            onRelease = {
                it.player = null
                texture = null
            },
        )
        Box(
            Modifier
                .fillMaxSize()
                .onGloballyPositioned { origin = it.positionInWindow() }
                .liquidGlassSource(
                    glass,
                    background = {
                        drawRect(Color.Black)
                        frame?.let {
                            drawImage(
                                it.image,
                                dstOffset = IntOffset(it.at.x - origin.x.roundToInt(), it.at.y - origin.y.roundToInt()),
                                dstSize = it.size,
                            )
                        }
                    },
                    drawOnScreen = false,
                ),
        )
        Box(
            Modifier.fillMaxSize().pointerInput(Unit) { detectTapGestures { controls = !controls } },
        )
        AnimatedVisibility(controls, Modifier.fillMaxSize(), enter = fadeIn(), exit = fadeOut()) {
            val ink = Ios.colors.onMedia
            Box(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(16.dp)) {
                Row(
                    Modifier.fillMaxWidth().align(Alignment.TopStart),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    GlassLabel(glass, Modifier.size(48.dp), onClick = onClose) {
                        Icon(Icons.Filled.Close, contentDescription = Loc.t(R.string.close), tint = ink)
                    }
                    Box(Modifier.weight(1f)) {
                        GlassLabel(glass, Modifier.height(48.dp)) {
                            Text(
                                title, color = ink, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                style = MaterialTheme.typography.titleSmall,
                                modifier = Modifier.padding(horizontal = 18.dp),
                            )
                        }
                    }
                    GlassLabel(glass, Modifier.size(48.dp), onClick = {
                        landscape = !landscape
                        activity?.requestedOrientation = if (landscape) ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                            else ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
                    }) {
                        Icon(Icons.Filled.ScreenRotation, contentDescription = Loc.t(R.string.rotate_screen), tint = ink)
                    }
                    if (counter != null) {
                        GlassLabel(glass, Modifier.height(48.dp)) {
                            Text(counter, color = ink, style = MaterialTheme.typography.labelMedium,
                                modifier = Modifier.padding(horizontal = 16.dp))
                        }
                    }
                }
                Row(
                    Modifier.align(Alignment.Center),
                    horizontalArrangement = Arrangement.spacedBy(28.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    GlassLabel(glass, Modifier.size(58.dp), corner = 100.dp,
                        onClick = { touches++; onPrevious?.invoke() ?: player.seekTo(0L) }) {
                        Icon(Icons.Filled.SkipPrevious, contentDescription = Loc.t(R.string.previous), tint = ink, modifier = Modifier.size(32.dp))
                    }
                    GlassLabel(glass, Modifier.size(82.dp), corner = 100.dp, onClick = {
                        touches++
                        if (player.playbackState == Player.STATE_ENDED) {
                            player.seekTo(0L)
                            player.play()
                        } else {
                            player.playWhenReady = !player.playWhenReady
                        }
                        playing = player.playWhenReady
                    }) {
                        Icon(
                            if (playing) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                            contentDescription = Loc.t(if (playing) R.string.pause else R.string.play),
                            tint = ink, modifier = Modifier.size(48.dp),
                        )
                    }
                    GlassLabel(glass, Modifier.size(58.dp), corner = 100.dp,
                        onClick = { touches++; onNext?.invoke() ?: player.seekTo(player.duration.coerceAtLeast(0L)) }) {
                        Icon(Icons.Filled.SkipNext, contentDescription = Loc.t(R.string.next_label), tint = ink, modifier = Modifier.size(32.dp))
                    }
                }
                // Not elastic: dragging here scrubs the video.
                LiquidGlass(
                    state = glass,
                    modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(64.dp),
                    style = LiquidGlassStyle.Clear,
                ) {
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 20.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(clock(position), color = ink, style = MaterialTheme.typography.labelMedium)
                        GlassSlider(
                            overMedia = true,
                            value = if (duration > 0L) (position.toFloat() / duration).coerceIn(0f, 1f) else 0f,
                            onValueChange = {
                                touches++
                                position = (it * duration).toLong()
                                player.seekTo(position)
                            },
                            modifier = Modifier.weight(1f),
                        )
                        Text(clock(duration), color = ink, style = MaterialTheme.typography.labelMedium)
                    }
                }
            }
        }
        error?.let {
            Text(
                it,
                modifier = Modifier.align(Alignment.Center).padding(32.dp),
                color = Ios.colors.onMedia,
                style = MaterialTheme.typography.bodyMedium,
                textAlign = TextAlign.Center,
            )
        }
    }
}

private class Frame(val image: ImageBitmap, val at: IntOffset, val size: IntSize)

private fun clock(ms: Long): String {
    val s = ms / 1000
    return "%d:%02d".format(s / 60, s % 60)
}
