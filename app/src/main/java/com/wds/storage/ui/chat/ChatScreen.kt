package com.wds.storage.ui.chat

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
    val listState = rememberLazyListState()
    LaunchedEffect(messages.size) {
        if (messages.isNotEmpty()) listState.animateScrollToItem(messages.size - 1)
    }

    Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().imePadding()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = Loc.t(R.string.back)) }
            Column(Modifier.weight(1f)) {
                Text(device?.name ?: Loc.t(R.string.messages), style = MaterialTheme.typography.titleMedium, maxLines = 1)
                Text(
                    if (device?.isOnline == true) "Online" else Loc.t(R.string.offline_messages_will_be_sent_automatica),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (messages.isNotEmpty()) {
                IconButton(onClick = { confirmClear = true }) {
                    Icon(Icons.Filled.DeleteSweep, contentDescription = Loc.t(R.string.delete_conversation))
                }
            }
        }

        if (messages.isEmpty()) {
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                Text(
                    Loc.t(R.string.no_messages_yet_sent_messages_are),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(32.dp),
                )
            }
        } else {
            LazyColumn(
                state = listState,
                modifier = Modifier.weight(1f).fillMaxWidth(),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                items(messages, key = { it.id }) { m ->
                    Bubble(
                        m,
                        onClick = { if (m.outgoing && m.state != MessageState.SENT) vm.retry(m.id) },
                        onLongClick = { deleting = m },
                    )
                }
            }
        }

        Row(
            Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.Bottom,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            OutlinedTextField(
                value = text,
                onValueChange = { text = it.take(ChatManager.MAX_CHARS) },
                modifier = Modifier.weight(1f),
                placeholder = { Text(Loc.t(R.string.message)) },
                maxLines = 5,
                shape = RoundedCornerShape(22.dp),
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
            )
            IconButton(
                onClick = {
                    val t = text.trim()
                    if (t.isNotEmpty()) {
                        vm.send(t)
                        text = ""
                    }
                },
                enabled = text.isNotBlank(),
            ) {
                Icon(
                    Icons.AutoMirrored.Filled.Send, contentDescription = Loc.t(R.string.send),
                    tint = if (text.isNotBlank()) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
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

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun Bubble(m: MessageEntity, onClick: () -> Unit, onLongClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val mine = m.outgoing
    val bg = if (mine) scheme.primary else scheme.surfaceVariant
    val fg = if (mine) scheme.onPrimary else scheme.onSurfaceVariant
    Column(
        Modifier.fillMaxWidth(),
        horizontalAlignment = if (mine) Alignment.End else Alignment.Start,
    ) {
        Box(
            Modifier
                .widthIn(max = 300.dp)
                .background(bg, RoundedCornerShape(18.dp))
                .combinedClickable(onClick = onClick, onLongClick = onLongClick)
                .padding(horizontal = 12.dp, vertical = 8.dp),
        ) {
            Text(m.body, color = fg, style = MaterialTheme.typography.bodyMedium)
        }
        val time = DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(m.ts))
        val note = when {
            !mine -> time
            m.state == MessageState.PENDING -> Loc.t(R.string.waiting_to_send_tap_to_retry, time)
            m.state == MessageState.FAILED -> Loc.t(R.string.couldn_t_send_tap_to_retry, time)
            else -> Loc.t(R.string.sent, time)
        }
        Text(
            note,
            style = MaterialTheme.typography.labelSmall,
            color = if (mine && m.state == MessageState.FAILED) scheme.error else scheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
        )
    }
}
