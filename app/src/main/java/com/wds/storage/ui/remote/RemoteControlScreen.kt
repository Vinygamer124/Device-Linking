package com.wds.storage.ui.remote

import androidx.compose.ui.graphics.toArgb
import com.wds.storage.ui.common.iosClickable
import com.wds.storage.ui.theme.Ios
import com.wds.storage.ui.common.GlassAlertDialog
import com.wds.storage.ui.common.GlassTonalButton
import com.wds.storage.ui.common.GlassTextButton
import com.wds.storage.ui.common.GlassPrimaryButton
import android.os.SystemClock
import android.view.SurfaceHolder
import android.view.SurfaceView
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Backspace
import androidx.compose.material.icons.automirrored.filled.ExitToApp
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.BlurOn
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CropSquare
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.SpeakerPhone
import androidx.compose.material.icons.filled.HighQuality
import androidx.compose.material.icons.filled.Keyboard
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.RadioButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import android.widget.Toast
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.wds.storage.AppContainer
import com.wds.storage.network.jsonOf
import com.wds.storage.remote.RcException
import com.wds.storage.remote.RcMotionBlur
import com.wds.storage.remote.RcNode
import com.wds.storage.remote.RcTree
import com.wds.storage.remote.Rc
import com.wds.storage.remote.RcPlayer
import com.wds.storage.remote.RcQuality
import com.wds.storage.remote.RcSession
import com.wds.storage.remote.RemoteGeometry
import com.wds.storage.ui.common.appViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

sealed interface RcUiState {
    object Connecting : RcUiState
    object Streaming : RcUiState
    data class Failed(val message: String) : RcUiState
    data class Ended(val message: String) : RcUiState
}

class RemoteControlViewModel(private val c: AppContainer) : ViewModel() {
    private val _state = MutableStateFlow<RcUiState>(RcUiState.Connecting)
    val state: StateFlow<RcUiState> = _state

    /** Chế độ khung dây: true khi máy kia trả `mode = tree`; [tree] là ảnh chụp giao diện mới nhất. */
    private val _treeMode = MutableStateFlow(false)
    val treeMode: StateFlow<Boolean> = _treeMode
    private val _tree = MutableStateFlow<RcTree?>(null)
    val tree: StateFlow<RcTree?> = _tree

    /** Giải mã + phát hình và tiếng của máy kia (giải mã phần cứng, vẽ thẳng lên Surface). */
    val player = RcPlayer()

    /** Mức chất lượng đã chọn (id của [RcQuality]) và bật/tắt nghe âm thanh; nhớ cho lần sau. */
    val quality: StateFlow<String> = c.settings.remoteQuality
    val audioOn: StateFlow<Boolean> = c.settings.remoteAudio

    /** Motion Blur (id của [RcMotionBlur]); xử lý hoàn toàn trên máy này, máy kia không biết. */
    val motionBlur: StateFlow<String> = c.settings.remoteMotionBlur

    /** Máy kia đang bị tắt màn hình (theo thông báo của chính nó) và một lời nhắn ngắn cần hiện cho người dùng. */
    private val _screenOff = MutableStateFlow(false)
    val screenOff: StateFlow<Boolean> = _screenOff
    /** Cảm ứng vật lý máy kia đang bị khoá (chống loạn cảm ứng) và loa máy kia đang bị tắt (chỉ máy này nghe). */
    private val _touchLocked = MutableStateFlow(false)
    val touchLocked: StateFlow<Boolean> = _touchLocked
    val hostMuted: StateFlow<Boolean> = c.settings.remoteHostMute
    private val _notice = MutableStateFlow<String?>(null)
    val notice: StateFlow<String?> = _notice

    fun clearNotice() {
        _notice.value = null
    }

    private var session: RcSession? = null
    private var job: Job? = null
    private var connectedTo: String? = null
    private var connectedMode = "video"

    /** Gọi lặp lại với cùng id thì bỏ qua nếu đang chạy (xoay màn hình, tạo lại giao diện). */
    fun connect(deviceId: String, mode: String = "video", force: Boolean = false) {
        if (!force && connectedTo == deviceId && connectedMode == mode && job?.isActive == true) return
        session?.close()
        connectedTo = deviceId
        connectedMode = mode
        _tree.value = null
        _screenOff.value = false
        _touchLocked.value = false
        player.reset()
        _state.value = RcUiState.Connecting
        job = viewModelScope.launch {
            val s = try {
                c.remoteClient.open(deviceId, mode)
            } catch (e: CancellationException) {
                throw e
            } catch (e: RcException) {
                _state.value = RcUiState.Failed(describeDenied(e.code))
                return@launch
            } catch (e: Exception) {
                _state.value = RcUiState.Failed("Không kết nối được: ${e.message ?: e.javaClass.simpleName}")
                return@launch
            }
            session = s
            _treeMode.value = s.mode == "tree"
            s.onNote = { note ->
                when (note) {
                    "screen:off" -> _screenOff.value = true
                    "screen:on" -> _screenOff.value = false
                    "screen:denied" -> _notice.value = "Máy kia chưa cho tắt màn hình. Trên máy kia: Cho phép điều khiển từ xa → Nâng cao: Shizuku → bật \"tắt màn hình từ xa\"."
                    "screen:error" -> _notice.value = "Máy kia không đổi được trạng thái màn hình (máy hoặc bản Android không hỗ trợ)."
                    "touch:locked" -> _touchLocked.value = true
                    "touch:unlocked" -> _touchLocked.value = false
                    "touch:denied" -> _notice.value = "Máy kia chưa cho khoá cảm ứng. Trên máy kia: Điều khiển từ xa → Nâng cao: Shizuku → bật \"khoá cảm ứng từ xa\"."
                    "mute:error" -> _notice.value = "Máy kia không tắt được loa (đang ở chế độ Không làm phiền hoặc máy chặn đổi âm lượng)."
                    else -> if (note.startsWith("touch:error")) _notice.value = when (note.substringAfterLast(':')) {
                        "7" -> "Không tìm thấy màn hình cảm ứng trong /dev/input của máy kia."
                        "8" -> "Máy kia không cho khoá cảm ứng kiểu này (SELinux hoặc kernel chặn)."
                        "9" -> "Không mở được thiết bị cảm ứng của máy kia."
                        else -> "Shizuku trên máy kia chưa sẵn sàng."
                    }
                }
            }
            if (s.mode == "tree") {
                s.onTree = { _tree.value = it }
            } else {
                player.onNeedKey = { s.send(jsonOf("t" to "idr")) }
                player.setMotionBlur(RcMotionBlur.byId(c.settings.remoteMotionBlur.value).shutter)
                val muted = !c.settings.remoteAudio.value
                player.setMuted(muted)
                s.send(jsonOf("t" to "quality", "q" to c.settings.remoteQuality.value))
                if (muted) s.send(jsonOf("t" to "audio", "on" to false))
                // Nhớ lựa chọn "chỉ máy này nghe" từ lần trước.
                if (c.settings.remoteHostMute.value) s.send(jsonOf("t" to "hostmute", "on" to true))
            }
            _state.value = RcUiState.Streaming
            val reason = s.pump(player)
            player.reset()
            _state.value = RcUiState.Ended(describeEnd(reason))
        }
    }

    /** [slot] là số thứ tự ngón (0 until [Rc.MAX_POINTERS]) để máy kia ghép các tin của cùng một ngón. */
    fun touch(action: String, slot: Int, x: Float, y: Float) {
        session?.send(
            jsonOf(
                "t" to "touch", "a" to action, "p" to slot,
                "x" to x.toDouble(), "y" to y.toDouble(), "ts" to SystemClock.uptimeMillis(),
            )
        )
    }

    /** Chọn chất lượng: gửi ngay cho máy kia (đổi băng thông/độ phân giải tức thì) và nhớ cho lần sau. */
    fun setQuality(q: RcQuality) {
        c.settings.setRemoteQuality(q.id)
        session?.send(jsonOf("t" to "quality", "q" to q.id))
    }

    /** Chọn mức Motion Blur: chỉ đổi cách vẽ ở máy này, không gửi gì cho máy kia. */
    fun setMotionBlur(m: RcMotionBlur) {
        c.settings.setRemoteMotionBlur(m.id)
        player.setMotionBlur(m.shutter)
    }

    /** Bật/tắt nghe âm thanh: tắt thì máy kia cũng ngừng gửi tiếng (đỡ tốn mạng). */
    fun setAudio(on: Boolean) {
        c.settings.setRemoteAudio(on)
        player.setMuted(!on)
        session?.send(jsonOf("t" to "audio", "on" to on))
    }

    fun key(name: String) {
        session?.send(jsonOf("t" to "key", "k" to name))
    }

    /** Xin máy kia tắt/bật màn hình vật lý (máy kia vẫn thức, vẫn ghi và nhận cảm ứng). Kết quả về qua [screenOff] / [notice]. */
    fun toggleScreenOff() {
        session?.send(jsonOf("t" to "screen", "off" to !_screenOff.value))
    }

    /** Khoá/mở khoá cảm ứng vật lý máy kia. Trạng thái thật về qua [touchLocked] khi máy kia xác nhận. */
    fun toggleTouchLock() {
        session?.send(jsonOf("t" to "touchlock", "on" to !_touchLocked.value))
    }

    /** Tắt/bật loa máy kia để chỉ máy này nghe; nhớ cho lần sau. */
    fun setHostMute(on: Boolean) {
        c.settings.setRemoteHostMute(on)
        session?.send(jsonOf("t" to "hostmute", "on" to on))
    }

    fun text(s: String, backspace: Int = 0) {
        session?.send(jsonOf("t" to "text", "s" to s, "bs" to backspace))
    }

    override fun onCleared() {
        session?.close()
        player.release()
        super.onCleared()
    }

    private fun describeDenied(code: String): String = when (code) {
        "not_allowed" -> "Máy kia chưa cho phép máy này điều khiển.\nTrên máy kia: Cài đặt → Điều khiển từ xa → bật cho thiết bị này."
        "not_sharing" -> "Máy kia chưa bật ghi màn hình.\nTrên máy kia: Cài đặt → Điều khiển từ xa → Bật ghi màn hình."
        "no_accessibility" -> "Máy kia chưa bật trợ năng (hoặc cảm ứng Shizuku).\nTrên máy kia: Cài đặt → Điều khiển từ xa → Mở cài đặt trợ năng."
        "tree_off" -> "Máy kia chưa bật chế độ khung dây.\nTrên máy kia: Cài đặt → Điều khiển từ xa → bật \"chế độ khung dây\"."
        "busy" -> "Máy kia đang được một thiết bị khác điều khiển."
        "not_paired" -> "Máy kia không còn ghép nối với máy này. Hãy ghép nối lại."
        "unknown_device" -> "Không tìm thấy thiết bị này trong danh sách."
        else -> "Máy kia từ chối ($code)."
    }

    private fun describeEnd(reason: String): String = when (reason) {
        "capture_stopped" -> "Máy kia đã dừng chia sẻ màn hình."
        "closed" -> "Đã ngắt kết nối."
        "disconnected" -> "Mất kết nối với máy kia."
        else -> "Phiên điều khiển đã kết thúc."
    }
}

@Composable
fun RemoteControlScreen(deviceId: String, mode: String, onExit: () -> Unit) {
    val vm: RemoteControlViewModel = appViewModel()
    LaunchedEffect(deviceId, mode) { vm.connect(deviceId, mode) }
    val state by vm.state.collectAsStateWithLifecycle()
    val videoSize by vm.player.videoSize.collectAsStateWithLifecycle()
    val treeMode by vm.treeMode.collectAsStateWithLifecycle()
    val tree by vm.tree.collectAsStateWithLifecycle()
    val quality by vm.quality.collectAsStateWithLifecycle()
    val audioOn by vm.audioOn.collectAsStateWithLifecycle()
    val blur by vm.motionBlur.collectAsStateWithLifecycle()
    val blurLevel by vm.player.blurLevel.collectAsStateWithLifecycle()
    val screenOff by vm.screenOff.collectAsStateWithLifecycle()
    val touchLocked by vm.touchLocked.collectAsStateWithLifecycle()
    val hostMuted by vm.hostMuted.collectAsStateWithLifecycle()
    val notice by vm.notice.collectAsStateWithLifecycle()
    val ctx = LocalContext.current
    LaunchedEffect(notice) {
        notice?.let {
            Toast.makeText(ctx, it, Toast.LENGTH_LONG).show()
            vm.clearNotice()
        }
    }
    var bar by remember { mutableStateOf(false) }
    var typing by remember { mutableStateOf(false) }
    var pickQuality by remember { mutableStateOf(false) }
    var pickBlur by remember { mutableStateOf(false) }

    // Đang phát hình: Back của máy này chỉ mở/đóng thanh công cụ (Back của máy kia nằm trong thanh công cụ).
    // Chưa phát hình (đang kết nối, lỗi, kết thúc): Back thoát luôn, vì lúc này không có thanh công cụ.
    BackHandler { if (state == RcUiState.Streaming) bar = !bar else onExit() }

    Box(Modifier.fillMaxSize().background(Ios.colors.mediaBackdrop)) {
        if (treeMode) tree?.let { RemoteWireframe(it, vm) } else videoSize?.let { RemoteSurface(it, vm) }

        when (val s = state) {
            RcUiState.Connecting -> Overlay {
                CircularProgressIndicator()
                Text("Đang kết nối…", color = Ios.colors.onMedia)
            }
            is RcUiState.Failed -> Overlay {
                Text(s.message, color = Ios.colors.onMedia, textAlign = TextAlign.Center)
                GlassPrimaryButton(onClick = { vm.connect(deviceId, mode, force = true) }) { Text("Thử lại") }
                GlassTonalButton(onClick = onExit) { Text("Thoát") }
            }
            is RcUiState.Ended -> Overlay {
                Text(s.message, color = Ios.colors.onMedia, textAlign = TextAlign.Center)
                GlassPrimaryButton(onClick = { vm.connect(deviceId, mode, force = true) }) { Text("Kết nối lại") }
                GlassTonalButton(onClick = onExit) { Text("Thoát") }
            }
            // Đang phát: không phủ lớp "Đang nhận hình…" nữa (nó chỉ nháy lên trong tích tắc mỗi lần đổi hình).
            RcUiState.Streaming -> Unit
        }

        if (state == RcUiState.Streaming) {
            Toolbar(
                expanded = bar,
                treeMode = treeMode,
                onToggle = { bar = !bar },
                onKey = { vm.key(it) },
                onType = { typing = true },
                onBackspace = { vm.text("", 1) },
                onQuality = { pickQuality = true },
                blurLabel = RcMotionBlur.byId(blur).label + if (blur != RcMotionBlur.OFF.id && blurLevel > 0) " (máy yếu: đã giảm)" else "",
                onBlur = { pickBlur = true },
                audioOn = audioOn,
                onAudio = { vm.setAudio(!audioOn) },
                screenOff = screenOff,
                onScreenOff = { vm.toggleScreenOff() },
                touchLocked = touchLocked,
                onTouchLock = { vm.toggleTouchLock() },
                hostMuted = hostMuted,
                onHostMute = { vm.setHostMute(!hostMuted) },
                onExit = onExit,
            )
        }
    }

    if (pickQuality) {
        GlassAlertDialog(
            onDismissRequest = { pickQuality = false },
            title = { Text("Chất lượng hình") },
            text = {
                Column {
                    RcQuality.values().forEach { q ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(selected = quality == q.id, onClick = { vm.setQuality(q); pickQuality = false })
                            Text(q.label)
                        }
                    }
                    Text(
                        "Mạng chậm thì app tự hạ băng thông để hình không bị trễ dồn; mạng khá lên thì tự tăng lại.",
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                }
            },
            confirmButton = { GlassTextButton(onClick = { pickQuality = false }) { Text("Đóng") } },
        )
    }

    if (pickBlur) {
        GlassAlertDialog(
            onDismissRequest = { pickBlur = false },
            title = { Text("Motion Blur") },
            text = {
                Column {
                    RcMotionBlur.values().forEach { m ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(selected = blur == m.id, onClick = { vm.setMotionBlur(m); pickBlur = false })
                            Text(m.label)
                        }
                    }
                    Text(
                        "Kiểu game: phần đang chuyển động bị kéo mờ theo hướng di chuyển, chỗ đứng yên (chữ, giao diện) vẫn nét. " +
                            "Chỉ xử lý trên máy này (GPU máy xem); máy kia không tốn thêm gì. Vận tốc được ước lượng từ hình " +
                            "nên có thể sai ở cảnh quá nhanh hoặc lặp hoa văn. Máy xem yếu: app tự đo và giảm chi tiết, nếu vẫn không theo kịp thì " +
                            "tự bỏ hẳn hiệu ứng (đổi mức hoặc kết nối lại để thử lại).",
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                }
            },
            confirmButton = { GlassTextButton(onClick = { pickBlur = false }) { Text("Đóng") } },
        )
    }

    if (typing) {
        var text by remember { mutableStateOf("") }
        GlassAlertDialog(
            onDismissRequest = { typing = false },
            title = { Text("Nhập chữ vào ô đang chọn trên máy kia") },
            text = {
                OutlinedTextField(text, { text = it.take(500) }, modifier = Modifier.padding(top = 4.dp))
            },
            confirmButton = {
                GlassTextButton(onClick = { if (text.isNotEmpty()) vm.text(text); typing = false }) { Text("Gửi") }
            },
            dismissButton = { GlassTextButton(onClick = { typing = false }) { Text("Huỷ") } },
        )
    }
}

@Composable
private fun RemoteSurface(videoSize: Pair<Int, Int>, vm: RemoteControlViewModel) {
    Box(Modifier.fillMaxSize()) {
        // Hình vẽ thẳng lên Surface bởi bộ giải mã phần cứng; nằm giữa khung theo kiểu Fit (giữ tỉ lệ).
        AndroidView(
            factory = { ctx ->
                SurfaceView(ctx).apply {
                    holder.addCallback(object : SurfaceHolder.Callback {
                        override fun surfaceCreated(h: SurfaceHolder) = vm.player.attachSurface(h.surface)
                        override fun surfaceChanged(h: SurfaceHolder, format: Int, w: Int, hh: Int) = Unit
                        override fun surfaceDestroyed(h: SurfaceHolder) = vm.player.attachSurface(null)
                    })
                }
            },
            modifier = Modifier.align(Alignment.Center).aspectRatio(videoSize.first.toFloat() / videoSize.second.toFloat()),
        )
        TouchLayer(videoSize, vm)
    }
}

/** Lớp bắt cảm ứng phủ toàn màn hình; [contentSize] là cỡ nội dung (hình hoặc màn hình khung dây) đặt giữa khung kiểu Fit. */
@Composable
private fun TouchLayer(contentSize: Pair<Int, Int>, vm: RemoteControlViewModel) {
    val current = rememberUpdatedState(contentSize)
    // Lớp bắt cảm ứng nằm trên cùng, phủ toàn màn hình (toạ độ chuẩn hoá theo vùng hình).
    Box(Modifier.fillMaxSize().pointerInput(Unit) {
        // Đa ngón: mỗi ngón được gán một khe 0 until MAX_POINTERS và gửi tin riêng (down/move/up kèm khe).
        awaitPointerEventScope {
            val slots = HashMap<Long, Int>() // id ngón của Compose -> khe
            val lastSent = LongArray(Rc.MAX_POINTERS)
            try {
                while (true) {
                    val ev = awaitPointerEvent()
                    val vw = size.width.toFloat()
                    val vh = size.height.toFloat()
                    fun map(x: Float, y: Float, clamp: Boolean) = RemoteGeometry.toNormalized(
                        x, y, vw, vh, current.value.first, current.value.second, clamp,
                    )
                    for (ch in ev.changes) {
                        val key = ch.id.value
                        val slot = slots[key]
                        if (slot == null) {
                            if (!(ch.pressed && !ch.previousPressed)) continue
                            val start = map(ch.position.x, ch.position.y, clamp = false) ?: continue // dải đen quanh ảnh
                            var free = -1
                            for (k in 0 until Rc.MAX_POINTERS) {
                                if (!slots.containsValue(k)) { free = k; break }
                            }
                            if (free < 0) continue // quá số ngón cho phép
                            slots[key] = free
                            lastSent[free] = SystemClock.uptimeMillis()
                            vm.touch("down", free, start.first, start.second)
                            ch.consume()
                            continue
                        }
                        val p = map(ch.position.x, ch.position.y, clamp = true)
                        if (!ch.pressed) {
                            slots.remove(key)
                            if (p != null) vm.touch("up", slot, p.first, p.second) else vm.touch("cancel", slot, 0f, 0f)
                            ch.consume()
                        } else if (p != null && ch.positionChanged()) {
                            val now = SystemClock.uptimeMillis()
                            if (now - lastSent[slot] >= MOVE_INTERVAL_MS) {
                                vm.touch("move", slot, p.first, p.second)
                                lastSent[slot] = now
                            }
                            ch.consume()
                        } else {
                            ch.consume()
                        }
                    }
                }
            } finally {
                // Giao diện bị huỷ khi các ngón còn đang chạm: nhả hết bên máy kia, tránh kẹt ngón.
                for (slot in slots.values) vm.touch("cancel", slot, 0f, 0f)
            }
        }
    })
}

/** Vẽ lại cây giao diện thành các ô có chữ (không có hình thật). Cùng kiểu Fit với [TouchLayer] nên toạ độ chạm khớp. */
@Composable
private fun RemoteWireframe(tree: RcTree, vm: RemoteControlViewModel) {
    val density = LocalDensity.current.density
    val paint = remember { android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG) }
    // Khung dây theo theme: nền và màu viền lấy từ bảng màu iOS nên đọc được ở cả sáng lẫn tối.
    val ios = Ios.colors
    val wireBg = ios.background
    val wireFocus = ios.orange
    val wireEdit = ios.green
    val wireClick = ios.blue
    val wireIdle = ios.secondaryLabel
    val wireLabel = ios.label.toArgb()
    val wireLabelIdle = ios.secondaryLabel.toArgb()
    Box(Modifier.fillMaxSize()) {
        Canvas(Modifier.fillMaxSize()) {
            val scale = minOf(size.width / tree.w, size.height / tree.h)
            val dw = tree.w * scale
            val dh = tree.h * scale
            val ox = (size.width - dw) / 2f
            val oy = (size.height - dh) / 2f
            drawRect(wireBg, Offset(ox, oy), Size(dw, dh))
            val canvas = drawContext.canvas.nativeCanvas
            for (n in tree.nodes) {
                val l = ox + n.l * scale
                val t = oy + n.t * scale
                val w = (n.r - n.l) * scale
                val h = (n.b - n.t) * scale
                val editable = n.flags and RcNode.EDITABLE != 0
                val clickable = n.flags and RcNode.CLICKABLE != 0
                val base = when {
                    n.flags and RcNode.FOCUSED != 0 -> wireFocus
                    editable -> wireEdit
                    clickable -> wireClick
                    else -> wireIdle
                }
                val alpha = if (n.flags and RcNode.DISABLED != 0) 0.4f else 1f
                if (editable || clickable) drawRect(base.copy(alpha = 0.16f * alpha), Offset(l, t), Size(w, h))
                drawRect(base.copy(alpha = alpha), Offset(l, t), Size(w, h), style = Stroke(width = if (n.flags and RcNode.FOCUSED != 0) 2f * density else 1f))
                if (n.text.isNotEmpty() && w > 6f && h > 6f) {
                    paint.textSize = (h * 0.5f).coerceIn(8f * density, 16f * density)
                    paint.color = if (clickable || editable) wireLabel else wireLabelIdle
                    paint.alpha = (255 * alpha).toInt()
                    val y = t + h / 2f - (paint.ascent() + paint.descent()) / 2f
                    canvas.save()
                    canvas.clipRect(l, t, l + w, t + h)
                    canvas.drawText(n.text, l + 3f * density, y, paint)
                    canvas.restore()
                }
            }
        }
        if (tree.nodes.isEmpty()) {
            Text(
                "Màn hình này không có phần tử giao diện để vẽ (game, video hoặc ảnh toàn màn hình).\nBạn vẫn chạm được.",
                color = Ios.colors.secondaryLabel,
                textAlign = TextAlign.Center,
                modifier = Modifier.align(Alignment.Center).padding(24.dp),
            )
        }
        TouchLayer(Pair(tree.w, tree.h), vm)
    }
}

private const val MOVE_INTERVAL_MS = 10L

@Composable
private fun Overlay(content: @Composable () -> Unit) {
    Box(Modifier.fillMaxSize().background(Ios.colors.mediaBackdrop.copy(alpha = 0.65f)), contentAlignment = Alignment.Center) {
        Column(
            Modifier.padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) { content() }
    }
}

/** Một ô chức năng trong bảng công cụ. [sub] là dòng phụ nhỏ (vd. mức hiện tại), [active] tô nổi ô đang bật. */
private data class Tool(
    val icon: ImageVector,
    val label: String,
    val sub: String? = null,
    val active: Boolean = false,
    val onClick: () -> Unit,
)

private data class ToolGroup(val title: String, val tools: List<Tool>)

/**
 * Bảng công cụ nổi, tự đổi bố cục theo hướng màn hình:
 *  - Ngang: bảng dọc sát mép phải, lưới 3 cột, ô thấp và gộp nhóm để vừa màn hình thấp (vẫn cuộn được nếu cần).
 *  - Dọc: bảng nằm sát đáy, lưới 4 cột nên thao tác bằng một tay ở vùng ngón cái.
 * Thu gọn lại chỉ còn một nút tròn nhỏ ở mép phải. Các nhóm: Điều hướng / Nhập liệu / Hình & âm thanh;
 * "Thoát" và "Ẩn" nằm ở đầu bảng để không lẫn với chức năng điều khiển.
 */
@Composable
private fun Toolbar(
    expanded: Boolean,
    treeMode: Boolean,
    onToggle: () -> Unit,
    onKey: (String) -> Unit,
    onType: () -> Unit,
    onBackspace: () -> Unit,
    onQuality: () -> Unit,
    blurLabel: String,
    onBlur: () -> Unit,
    audioOn: Boolean,
    onAudio: () -> Unit,
    screenOff: Boolean,
    onScreenOff: () -> Unit,
    touchLocked: Boolean,
    onTouchLock: () -> Unit,
    hostMuted: Boolean,
    onHostMute: () -> Unit,
    onExit: () -> Unit,
) {
    BoxWithConstraints(Modifier.fillMaxSize().safeDrawingPadding().padding(8.dp)) {
        val landscape = maxWidth > maxHeight
        if (!expanded) {
            Surface(
                onClick = onToggle,
                modifier = Modifier.align(Alignment.CenterEnd).size(44.dp),
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.5f),
                tonalElevation = 4.dp,
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(Icons.Filled.Menu, contentDescription = "Mở bảng công cụ", Modifier.size(22.dp))
                }
            }
            return@BoxWithConstraints
        }

        val groups = buildList {
            add(
                ToolGroup(
                    "Điều hướng",
                    listOf(
                        Tool(Icons.AutoMirrored.Filled.ArrowBack, "Quay lại") { onKey("back") },
                        Tool(Icons.Filled.Home, "Home") { onKey("home") },
                        Tool(Icons.Filled.CropSquare, "Đa nhiệm") { onKey("recents") },
                        Tool(Icons.Filled.Notifications, "Thông báo") { onKey("notifications") },
                    ),
                )
            )
            add(
                ToolGroup(
                    "Nhập liệu",
                    listOf(
                        Tool(Icons.Filled.Keyboard, "Nhập chữ", onClick = onType),
                        Tool(Icons.AutoMirrored.Filled.Backspace, "Xóa lùi", onClick = onBackspace),
                    ),
                )
            )
            if (!treeMode) {
                add(
                    ToolGroup(
                        "Máy được điều khiển",
                        listOf(
                            Tool(
                                Icons.Filled.PowerSettingsNew, "Màn hình",
                                sub = if (screenOff) "Đang tắt" else "Đang bật", active = screenOff, onClick = onScreenOff,
                            ),
                            Tool(
                                if (touchLocked) Icons.Filled.Lock else Icons.Filled.LockOpen, "Khoá cảm ứng",
                                sub = if (touchLocked) "Đã khoá" else "Mở", active = touchLocked, onClick = onTouchLock,
                            ),
                            Tool(
                                Icons.Filled.SpeakerPhone, "Loa máy kia",
                                sub = if (hostMuted) "Đã tắt" else "Đang bật", active = hostMuted, onClick = onHostMute,
                            ),
                        ),
                    )
                )
                add(
                    ToolGroup(
                        "Hình & âm thanh",
                        listOf(
                            Tool(Icons.Filled.HighQuality, "Chất lượng", onClick = onQuality),
                            Tool(Icons.Filled.BlurOn, "Motion Blur", sub = blurLabel, onClick = onBlur),
                            Tool(
                                if (audioOn) Icons.AutoMirrored.Filled.VolumeUp else Icons.AutoMirrored.Filled.VolumeOff,
                                "Tôi nghe", sub = if (audioOn) "Bật" else "Tắt", active = audioOn, onClick = onAudio,
                            ),
                        ),
                    )
                )
            }
        }
        // Ngang: màn hình thấp nên gộp nhóm, lưới 3 cột, ô thấp hơn để cả bảng vừa không cần cuộn.
        val shown = if (landscape && groups.size >= 2) {
            listOf(ToolGroup("Điều hướng & nhập liệu", groups[0].tools + groups[1].tools)) + groups.drop(2)
        } else groups
        val cols = if (landscape) 3 else 4
        val tileHeight = if (landscape) 54.dp else 62.dp

        Surface(
            modifier = (if (landscape) {
                Modifier.align(Alignment.CenterEnd).width(216.dp).heightIn(max = maxHeight)
            } else {
                Modifier.align(Alignment.BottomCenter).fillMaxWidth().heightIn(max = maxHeight * 0.62f)
            }),
            shape = RoundedCornerShape(28.dp),
            color = MaterialTheme.colorScheme.surface.copy(alpha = 0.97f),
            tonalElevation = 6.dp,
        ) {
            Column(
                Modifier.verticalScroll(rememberScrollState()).padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "Điều khiển", style = MaterialTheme.typography.titleSmall,
                        modifier = Modifier.weight(1f).padding(start = 4.dp),
                    )
                    IconButton(onClick = onExit, modifier = Modifier.size(36.dp)) {
                        Icon(
                            Icons.AutoMirrored.Filled.ExitToApp, contentDescription = "Thoát",
                            tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(22.dp),
                        )
                    }
                    IconButton(onClick = onToggle, modifier = Modifier.size(36.dp)) {
                        Icon(Icons.Filled.Close, contentDescription = "Ẩn bảng", modifier = Modifier.size(22.dp))
                    }
                }
                shown.forEach { g ->
                    Text(
                        g.title, style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(start = 4.dp, top = 2.dp),
                    )
                    g.tools.chunked(cols).forEach { row ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            row.forEach { t -> ToolTile(t, tileHeight, Modifier.weight(1f)) }
                            repeat(cols - row.size) { Spacer(Modifier.weight(1f)) }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ToolTile(t: Tool, height: Dp, modifier: Modifier = Modifier) {
    val scheme = MaterialTheme.colorScheme
    val bg = if (t.active) scheme.primaryContainer else scheme.surfaceVariant.copy(alpha = 0.6f)
    val fg = if (t.active) scheme.onPrimaryContainer else scheme.onSurface
    Column(
        modifier
            .height(height)
            .clip(RoundedCornerShape(18.dp))
            .background(bg)
            .iosClickable(onClick = t.onClick)
            .padding(horizontal = 2.dp, vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(t.icon, contentDescription = null, tint = fg, modifier = Modifier.size(24.dp))
        Text(t.label, color = fg, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        t.sub?.let {
            Text(it, color = fg.copy(alpha = 0.7f), fontSize = 9.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}
