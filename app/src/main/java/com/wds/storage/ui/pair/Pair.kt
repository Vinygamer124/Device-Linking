package com.wds.storage.ui.pair

import com.wds.storage.R
import com.wds.storage.Loc
import androidx.compose.foundation.layout.fillMaxSize
import com.wds.storage.ui.common.GlassIconButton
import com.wds.storage.ui.common.GlassScreen
import com.wds.storage.ui.common.GlassSegmented
import com.wds.storage.ui.common.GlassTitleBar
import com.wds.storage.ui.common.LocalBottomBarPadding
import com.wds.storage.ui.common.glassTopInset
import com.wds.storage.ui.common.GlassAlertDialog
import com.wds.storage.ui.common.GlassTonalButton
import com.wds.storage.ui.common.GlassTextButton
import com.wds.storage.ui.common.GlassPrimaryButton
import com.wds.storage.ui.common.GlassCard
import android.app.Activity
import com.wds.storage.network.NetDiag
import android.view.WindowManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.ui.platform.LocalContext
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.google.zxing.BarcodeFormat
import com.journeyapps.barcodescanner.BarcodeEncoder
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import com.wds.storage.AppContainer
import com.wds.storage.device.HostState
import com.wds.storage.device.QrPayload
import com.wds.storage.discovery.DiscoveredDevice
import com.wds.storage.ui.common.EmptyState
import com.wds.storage.ui.common.appViewModel
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

sealed interface ClientState {
    data object Idle : ClientState
    data class Working(val text: String) : ClientState
    data class NeedCode(val deviceName: String) : ClientState
    data class ShowCode(val deviceName: String, val code: String) : ClientState
    data class Done(val deviceName: String) : ClientState
    data class Error(val text: String) : ClientState
}

class PairViewModel(c: AppContainer) : ViewModel() {
    private val pairing = c.pairing
    private val repo = c.deviceRepository

    val host: StateFlow<HostState> = pairing.hostState
    val client = MutableStateFlow<ClientState>(ClientState.Idle)

    /** Thiết bị NSD thấy nhưng chưa ghép nối. */
    val nearby: StateFlow<List<DiscoveredDevice>> = combine(c.discovery.devices, repo.devices) { found, devs ->
        val paired = devs.filter { !it.isLocal }.map { it.id }.toSet()
        found.filter { it.id !in paired }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private var codeDeferred: CompletableDeferred<String?>? = null

    fun startHosting() = pairing.startHosting()
    fun stopHosting() = pairing.stopHosting()
    fun respondConfirm(accept: Boolean) = pairing.respondConfirm(accept)

    fun submitPeerCode(code: String?) = pairing.submitPeerCode(code)

    fun onScanned(text: String) {
        viewModelScope.launch {
            client.value = ClientState.Working(Loc.t(R.string.pairing))
            val r = pairing.pairWithQr(text)
            client.value = r.fold(
                { ClientState.Done(it) },
                { ClientState.Error(it.message ?: Loc.t(R.string.pairing_failed)) },
            )
            if (r.isSuccess) QrPayload.parse(text)?.let { repo.refreshStatus(it.deviceId) }
        }
    }

    fun pairPin(dev: DiscoveredDevice) {
        viewModelScope.launch {
            client.value = ClientState.Working(Loc.t(R.string.connecting_to, dev.name))
            val r = pairing.pairWithPin(
                dev.host, dev.port, dev.id, dev.endpointId,
                askCode = {
                    val d = CompletableDeferred<String?>()
                    codeDeferred = d
                    client.value = ClientState.NeedCode(dev.name)
                    d.await()
                },
                showCode = { client.value = ClientState.ShowCode(dev.name, it) },
            )
            codeDeferred = null
            client.value = r.fold(
                { ClientState.Done(it) },
                { ClientState.Error(it.message ?: Loc.t(R.string.pairing_failed)) },
            )
            if (r.isSuccess) repo.refreshStatus(dev.id)
        }
    }

    fun submitCode(code: String?) { codeDeferred?.complete(code) }
    fun resetClient() { client.value = ClientState.Idle }
}

@Composable
fun PairScreen(onBack: () -> Unit) {
    val vm: PairViewModel = appViewModel()
    // Màn hình có mã QR (bí mật một lần) và PIN: chặn chụp màn hình/ghi hình/xem trước ở Recents.
    val activity = LocalContext.current as? Activity
    DisposableEffect(activity) {
        activity?.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        onDispose { activity?.window?.clearFlags(WindowManager.LayoutParams.FLAG_SECURE) }
    }
    var tab by remember { mutableIntStateOf(0) }
    val host by vm.host.collectAsStateWithLifecycle()
    val client by vm.client.collectAsStateWithLifecycle()

    // Chế độ chủ chỉ hoạt động khi màn hình này đang mở.
    DisposableEffect(Unit) {
        vm.startHosting()
        onDispose { vm.stopHosting() }
    }

    GlassScreen(
        overlay = {
            GlassTitleBar(
                title = Loc.t(R.string.pair_a_device),
                progress = { 1f },
                leading = {
                    GlassIconButton(Icons.AutoMirrored.Filled.ArrowBack, Loc.t(R.string.back), onClick = onBack)
                },
            )
        },
    ) {
        Column(Modifier.fillMaxSize().padding(top = glassTopInset())) {
            GlassSegmented(
                options = listOf(Loc.t(R.string.my_qr_code), Loc.t(R.string.scan_qr), Loc.t(R.string.enter_pin_2)),
                selected = tab,
                onSelect = { tab = it },
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            )
            Column(
                Modifier
                    .verticalScroll(rememberScrollState())
                    .padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = LocalBottomBarPadding.current + 16.dp),
            ) {
                when (tab) {
                    0 -> HostTab(host, onRetry = vm::startHosting)
                    1 -> ScanTab(client, onScanned = vm::onScanned)
                    else -> PinTab(vm, client)
                }
            }
        }
    }

    // Hộp thoại phía chủ: hiện trên mọi tab vì sự kiện đến bất cứ lúc nào.
    when (val h = host) {
        is HostState.PinChallenge -> GlassAlertDialog(
            onDismissRequest = {},
            title = { Text(Loc.t(R.string.enter_this_code_on, h.peerName)) },
            text = { Text(h.code, style = MaterialTheme.typography.displayMedium) },
            confirmButton = {},
        )
        is HostState.Confirm -> GlassAlertDialog(
            onDismissRequest = { vm.respondConfirm(false) },
            title = { Text(Loc.t(R.string.pair_with, h.peerName)) },
            text = { Text(Loc.t(R.string.this_device_just_scanned_your_qr)) },
            confirmButton = { GlassTextButton(onClick = { vm.respondConfirm(true) }) { Text(Loc.t(R.string.accept)) } },
            dismissButton = { GlassTextButton(onClick = { vm.respondConfirm(false) }) { Text(Loc.t(R.string.decline)) } },
        )
        is HostState.PinVerify -> {
            var code by remember { mutableStateOf("") }
            GlassAlertDialog(
                onDismissRequest = {},
                title = { Text(Loc.t(R.string.enter_the_code_shown_on, h.peerName)) },
                text = {
                    OutlinedTextField(
                        code, { code = it.filter(Char::isDigit).take(6) },
                        singleLine = true, label = { Text(Loc.t(R.string.s_6_digit_code)) },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                    )
                },
                confirmButton = {
                    GlassTextButton(onClick = { vm.submitPeerCode(code) }, enabled = code.length == 6) { Text(Loc.t(R.string.confirm)) }
                },
                dismissButton = { GlassTextButton(onClick = { vm.submitPeerCode(null) }) { Text(Loc.t(R.string.cancel_2)) } },
            )
        }
        else -> Unit
    }
}

@Composable
private fun HostTab(host: HostState, onRetry: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        when (host) {
            is HostState.Active -> {
                val bitmap = remember(host.qrUri) {
                    BarcodeEncoder().encodeBitmap(host.qrUri, BarcodeFormat.QR_CODE, 720, 720)
                }
                val remaining by produceState(host.expiresAt - System.currentTimeMillis(), host) {
                    while (true) {
                        value = host.expiresAt - System.currentTimeMillis()
                        delay(1_000)
                    }
                }
                if (remaining > 0) {
                    Image(bitmap.asImageBitmap(), contentDescription = Loc.t(R.string.pairing_qr_code), modifier = Modifier.size(280.dp))
                    Text(Loc.t(R.string.expires_in_seconds_single_use, remaining / 1000))
                    NetDiag.last.collectAsStateWithLifecycle().value?.let { Text(Loc.t(R.string.server_error, it), color = MaterialTheme.colorScheme.error) }
                    Text(
                        Loc.t(R.string.on_the_other_phone_pair_scan),
                        style = MaterialTheme.typography.bodySmall,
                    )
                } else {
                    Text(Loc.t(R.string.the_qr_code_has_expired_2))
                    GlassPrimaryButton(onClick = onRetry) { Text(Loc.t(R.string.generate_new_code)) }
                }
            }
            is HostState.Success -> Text(Loc.t(R.string.paired_with, host.peerName), style = MaterialTheme.typography.titleMedium)
            is HostState.Failed -> {
                Text(host.reason, color = MaterialTheme.colorScheme.error)
                GlassPrimaryButton(onClick = onRetry) { Text(Loc.t(R.string.try_again)) }
            }
            is HostState.Idle -> Text(Loc.t(R.string.preparing))
            else -> Text(Loc.t(R.string.waiting_for_confirmation))
        }
    }
}

@Composable
private fun ScanTab(client: ClientState, onScanned: (String) -> Unit) {
    val launcher = rememberLauncherForActivityResult(ScanContract()) { res ->
        res.contents?.let(onScanned)
    }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(Loc.t(R.string.scan_the_qr_code_shown_on))
        GlassPrimaryButton(onClick = {
            launcher.launch(
                ScanOptions().setDesiredBarcodeFormats(ScanOptions.QR_CODE)
                    .setPrompt(Loc.t(R.string.scan_the_pairing_qr_code)).setBeepEnabled(false)
            )
        }) { Text(Loc.t(R.string.open_camera)) }
        ClientStatus(client)
    }
}

@Composable
private fun PinTab(vm: PairViewModel, client: ClientState) {
    val nearby by vm.nearby.collectAsStateWithLifecycle()
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(
            Loc.t(R.string.on_the_other_device_open_pair),
        )
        if (nearby.isEmpty()) {
            if (client !is ClientState.ShowCode && client !is ClientState.NeedCode && client !is ClientState.Working) EmptyState(Loc.t(R.string.no_devices_found_nearby_check_that))
        } else {
            nearby.forEach { d ->
                GlassCard(Modifier.fillMaxWidth()) {
                    Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(d.name, style = MaterialTheme.typography.titleSmall)
                            Text("${d.host}:${d.port}", style = MaterialTheme.typography.bodySmall)
                        }
                        GlassTonalButton(
                            onClick = { vm.pairPin(d) },
                            enabled = client !is ClientState.Working && client !is ClientState.NeedCode && client !is ClientState.ShowCode,
                        ) { Text(Loc.t(R.string.pair)) }
                    }
                }
            }
        }
        ClientStatus(client)
    }

    if (client is ClientState.NeedCode) {
        var code by remember { mutableStateOf("") }
        GlassAlertDialog(
            onDismissRequest = { vm.submitCode(null) },
            title = { Text(Loc.t(R.string.enter_the_code_shown_on, client.deviceName)) },
            text = {
                OutlinedTextField(
                    code, { code = it.filter(Char::isDigit).take(6) },
                    singleLine = true, label = { Text(Loc.t(R.string.s_6_digit_code)) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                )
            },
            confirmButton = {
                GlassTextButton(onClick = { vm.submitCode(code) }, enabled = code.length == 6) { Text(Loc.t(R.string.confirm)) }
            },
            dismissButton = { GlassTextButton(onClick = { vm.submitCode(null) }) { Text(Loc.t(R.string.cancel_2)) } },
        )
    }
}

@Composable
private fun ClientStatus(s: ClientState) {
    when (s) {
        is ClientState.Working -> Text(s.text)
        is ClientState.ShowCode -> {
            Text(Loc.t(R.string.enter_this_code_on, s.deviceName))
            Text(s.code, style = MaterialTheme.typography.displayMedium)
        }
        is ClientState.Done -> Text(Loc.t(R.string.paired_with, s.deviceName), style = MaterialTheme.typography.titleMedium)
        is ClientState.Error -> Text(s.text, color = MaterialTheme.colorScheme.error)
        else -> Unit
    }
}
