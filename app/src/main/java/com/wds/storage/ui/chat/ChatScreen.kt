package com.wds.storage.ui.chat

import com.wds.storage.ui.common.elastic
import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Mic
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.core.content.ContextCompat
import com.wds.storage.chat.ChatExtras
import com.wds.storage.ui.common.liquidGlass
import kotlinx.coroutines.delay
import com.wds.storage.R
import com.wds.storage.Loc
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.wds.storage.AppContainer
import com.wds.storage.chat.ChatManager
import com.wds.storage.database.DeviceEntity
import com.wds.storage.database.MessageEntity
import com.wds.storage.database.MessageState
import com.wds.storage.ui.common.GlassAlertDialog
import com.wds.storage.ui.common.GlassTextButton
import com.wds.storage.ui.common.appViewModel
import com.wds.storage.ui.theme.Ios
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date

@OptIn(ExperimentalCoroutinesApi::class)
class ChatViewModel(private val c: AppContainer) : ViewModel() {
    private val current = MutableStateFlow<String?>(null)

    val messages: StateFlow<List<MessageEntity>> = current
        .flatMapLatest { id -> if (id == null) flowOf(emptyList()) else c.chat.observe(id) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val device: StateFlow<DeviceEntity?> = current
        .flatMapLatest { id ->
            if (id == null) flowOf(null) else c.deviceRepository.devices.map { list -> list.firstOrNull { it.id == id } }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    fun attach(deviceId: String) {
        current.value = deviceId
    }

    /** Màn hình đang hiện: tin đến không báo thông báo nữa và được đánh dấu đã đọc. */
    fun setVisible(deviceId: String, visible: Boolean) {
        if (visible) {
            c.chat.openDeviceId = deviceId
            viewModelScope.launch { c.chat.markRead(deviceId) }
        } else if (c.chat.openDeviceId == deviceId) {
            c.chat.openDeviceId = null
        }
    }

    fun send(text: String) {
        val id = current.value ?: return
        viewModelScope.launch { c.chat.send(id, text) }
    }

    fun retry(messageId: String) {
        viewModelScope.launch { c.chat.retry(messageId) }
    }

    fun delete(messageId: String) {
        viewModelScope.launch { c.chat.delete(messageId) }
    }

    fun clear() {
        val id = current.value ?: return
        viewModelScope.launch { c.chat.clear(id) }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ChatScreen(deviceId: String, onBack: () -> Unit) {
    val vm: ChatViewModel = appViewModel()
    LaunchedEffect(deviceId) { vm.attach(deviceId) }
    val messages by vm.messages.collectAsStateWithLifecycle()
    val device by vm.device.collectAsStateWithLifecycle()

    // Chỉ coi là "đang mở chat" khi màn hình thật sự hiện (không phải khi app ra nền).
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner, deviceId) {
        val obs = LifecycleEventObserver { _, e ->
            when (e) {
                Lifecycle.Event.ON_RESUME -> vm.setVisible(deviceId, true)
                Lifecycle.Event.ON_PAUSE -> vm.setVisible(deviceId, false)
                else -> Unit
            }
        }
        owner.lifecycle.addObserver(obs)
        if (owner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) vm.setVisible(deviceId, true)
        onDispose {
            owner.lifecycle.removeObserver(obs)
            vm.setVisible(deviceId, false)
        }
    }
    // Tin mới đến lúc đang xem thì đánh dấu đã đọc luôn.
    LaunchedEffect(messages.size) {
        if (messages.any { !it.isRead }) vm.setVisible(deviceId, true)
    }

    var text by remember { mutableStateOf("") }
    var confirmClear by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf<MessageEntity?>(null) }
    var editAvatar by remember { mutableStateOf(false) }
    val ctx = LocalContext.current
    var mine by remember { mutableStateOf(ChatExtras.avatar(ctx, "me")) }
    val peer = remember(messages.size) { ChatExtras.avatar(ctx, deviceId) }
    val recorder = remember { VoiceRecorder(ctx) }
    var recording by remember { mutableStateOf(false) }
    var seconds by remember { mutableStateOf(0) }
    fun finish(keep: Boolean) {
        recording = false
        recorder.stop(seconds, keep)?.let { vm.send(it) }
    }
    fun record() { seconds = 0; recording = recorder.start() }
    val askMic = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { if (it) record() }
    LaunchedEffect(recording) {
        while (recording) {
            delay(1000)
            seconds++
            if (seconds >= 25) finish(true)
        }
    }
    DisposableEffect(Unit) { onDispose { recorder.stop(0, false) } }
    val listState = rememberLazyListState()
    LaunchedEffect(messages.size) {
        if (messages.isNotEmpty()) listState.animateScrollToItem(messages.size - 1)
    }
    val c = Ios.colors
    val name = device?.name ?: Loc.t(R.string.messages)

    Column(Modifier.fillMaxSize().background(c.card).statusBarsPadding().navigationBarsPadding().imePadding()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.Top) {
            RoundButton(Icons.AutoMirrored.Filled.ArrowBack, Loc.t(R.string.back), onClick = onBack)
            Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                Avatar(peer, name, 54)
                Text(name, style = MaterialTheme.typography.titleSmall, maxLines = 1)
                Text(
                    if (device?.isOnline == true) "Online" else Loc.t(R.string.offline_messages_will_be_sent_automatica),
                    style = MaterialTheme.typography.labelSmall, color = c.secondaryLabel,
                )
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Avatar(mine, "A", 44, Modifier.clickable { editAvatar = true })
                if (messages.isNotEmpty()) RoundButton(Icons.Filled.DeleteSweep, Loc.t(R.string.delete_conversation)) { confirmClear = true }
            }
        }

        LazyColumn(
            state = listState,
            modifier = Modifier.weight(1f).fillMaxWidth(),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
        ) {
            if (messages.isEmpty()) item {
                Text(Loc.t(R.string.no_messages_yet_sent_messages_are), Modifier.padding(32.dp), color = c.secondaryLabel)
            }
            itemsIndexed(messages, key = { _, m -> m.id }) { i, m ->
                val prev = messages.getOrNull(i - 1)
                val next = messages.getOrNull(i + 1)
                if (prev == null || m.ts - prev.ts > 15 * 60_000) Text(
                    DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(m.ts)),
                    Modifier.fillMaxWidth().padding(vertical = 10.dp), textAlign = TextAlign.Center,
                    style = MaterialTheme.typography.labelSmall, color = c.secondaryLabel,
                )
                val last = next == null || next.outgoing != m.outgoing
                Bubble(
                    m, last,
                    onClick = { if (m.outgoing && m.state != MessageState.SENT) vm.retry(m.id) },
                    onLongClick = { deleting = m },
                )
            }
        }

        Row(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (recording) RoundButton(Icons.Filled.Close, Loc.t(R.string.cancel)) { finish(false) }
            Row(
                Modifier.weight(1f).heightIn(min = 44.dp).clip(RoundedCornerShape(22.dp)).background(c.fill.copy(alpha = 0.6f))
                    .border(1.dp, c.separator.copy(alpha = 0.6f), RoundedCornerShape(22.dp)).padding(start = 16.dp, end = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (recording) Text("● 0:%02d / 0:25".format(seconds), Modifier.weight(1f), color = c.red)
                else BasicTextField(
                    value = text,
                    onValueChange = { text = it.take(ChatManager.MAX_CHARS) },
                    modifier = Modifier.weight(1f).padding(vertical = 11.dp),
                    textStyle = MaterialTheme.typography.bodyLarge.copy(color = c.label),
                    cursorBrush = SolidColor(c.blue),
                    maxLines = 5,
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                    decorationBox = { field ->
                        if (text.isEmpty()) Text(Loc.t(R.string.message), color = c.tertiaryLabel)
                        field()
                    },
                )
                val canSend = recording || text.isNotBlank()
                Box(
                    Modifier.size(36.dp).elastic(canSend).clip(CircleShape).background(if (canSend) c.blue else Color.Transparent).clickable {
                        if (recording) finish(true)
                        else if (text.isNotBlank()) { vm.send(text); text = "" }
                        else if (ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) record()
                        else askMic.launch(Manifest.permission.RECORD_AUDIO)
                    },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        if (canSend) Icons.Filled.ArrowUpward else Icons.Filled.Mic,
                        contentDescription = if (canSend) Loc.t(R.string.send) else Loc.t(R.string.voice_message),
                        tint = if (canSend) Color.White else c.secondaryLabel,
                    )
                }
            }
        }
    }

    if (editAvatar) AvatarEditor(mine) { code ->
        editAvatar = false
        if (code != null) { mine = code; ChatExtras.setAvatar(ctx, "me", code) }
    }
    if (confirmClear) {
        GlassAlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text(Loc.t(R.string.delete_conversation_2)) },
            text = { Text(Loc.t(R.string.only_deletes_on_this_device_messages)) },
            confirmButton = { GlassTextButton(onClick = { vm.clear(); confirmClear = false }) { Text(Loc.t(R.string.delete)) } },
            dismissButton = { GlassTextButton(onClick = { confirmClear = false }) { Text(Loc.t(R.string.cancel)) } },
        )
    }
    deleting?.let { m ->
        GlassAlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text(Loc.t(R.string.delete_this_message)) },
            text = { Text(Loc.t(R.string.only_deletes_on_this_device)) },
            confirmButton = { GlassTextButton(onClick = { vm.delete(m.id); deleting = null }) { Text(Loc.t(R.string.delete)) } },
            dismissButton = { GlassTextButton(onClick = { deleting = null }) { Text(Loc.t(R.string.cancel)) } },
        )
    }
}

@Composable
private fun RoundButton(icon: ImageVector, label: String, onClick: () -> Unit) {
    Box(Modifier.size(44.dp).elastic().liquidGlass(CircleShape).clickable(onClick = onClick), contentAlignment = Alignment.Center) {
        Icon(icon, contentDescription = label)
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun Bubble(m: MessageEntity, last: Boolean, onClick: () -> Unit, onLongClick: () -> Unit) {
    val c = Ios.colors
    val mine = m.outgoing
    val bg = if (mine) c.blue else if (c.dark) Color(0xFF262628) else Color(0xFFE9E9EB)
    val fg = if (mine) Color.White else c.label
    Column(
        Modifier.fillMaxWidth().padding(bottom = if (last) 8.dp else 2.dp),
        horizontalAlignment = if (mine) Alignment.End else Alignment.Start,
    ) {
        Box(
            Modifier
                .widthIn(max = 290.dp)
                .drawBehind {
                    if (last) {
                        // Đuôi bong bóng kiểu iMessage.
                        val x = if (mine) size.width else 0f
                        val d = if (mine) 1.dp.toPx() else -1.dp.toPx()
                        val h = size.height
                        drawPath(Path().apply {
                            moveTo(x - 14 * d, h - 16.dp.toPx())
                            quadraticBezierTo(x - d, h - 3.dp.toPx(), x + 6 * d, h)
                            quadraticBezierTo(x - 6 * d, h + 1.dp.toPx(), x - 14 * d, h - 5.dp.toPx())
                            close()
                        }, bg)
                    }
                }
                .background(bg, RoundedCornerShape(20.dp))
                .combinedClickable(onClick = onClick, onLongClick = onLongClick)
                .padding(horizontal = 14.dp, vertical = 9.dp),
        ) {
            if (m.body.startsWith(ChatExtras.VOICE)) VoiceContent(m.id, m.body, fg)
            else Text(m.body, color = fg, style = MaterialTheme.typography.bodyLarge)
        }
        val time = DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(m.ts))
        val note = when {
            !mine -> null
            m.state == MessageState.PENDING -> Loc.t(R.string.waiting_to_send_tap_to_retry, time)
            m.state == MessageState.FAILED -> Loc.t(R.string.couldn_t_send_tap_to_retry, time)
            last -> Loc.t(R.string.sent, time)
            else -> null
        }
        if (note != null) Text(
            note,
            style = MaterialTheme.typography.labelSmall,
            color = if (m.state == MessageState.FAILED) c.red else c.secondaryLabel,
            modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp),
        )
    }
}
