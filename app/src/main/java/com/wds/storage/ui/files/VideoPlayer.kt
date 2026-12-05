package com.wds.storage.ui.files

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
internal fun VideoPlayer(file: File) {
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
                error = "Không phát được video này (${e.errorCodeName}). " +
                    "Máy có thể thiếu bộ giải mã cho định dạng này."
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

    Box(Modifier.fillMaxSize()) {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { c ->
                PlayerView(c).apply {
                    this.player = player
                    useController = true
                    controllerShowTimeoutMs = 2_500
                }
            },
            update = { it.player = player },
            onRelease = { it.player = null },
        )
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
