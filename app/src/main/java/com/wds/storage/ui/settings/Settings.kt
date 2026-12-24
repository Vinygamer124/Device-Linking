package com.wds.storage.ui.settings

import com.wds.storage.ui.common.GlassConfig
import android.content.ContextWrapper
import android.app.Activity
import com.wds.storage.R
import com.wds.storage.Loc
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cast
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material3.Icon
import androidx.compose.ui.platform.LocalDensity
import com.wds.storage.ui.common.GlassDivider
import com.wds.storage.ui.common.GlassGroup
import com.wds.storage.update.UpdateStatus
import com.wds.storage.update.ui.UpdateBanner
import com.wds.storage.ui.common.GlassLargeTitle
import com.wds.storage.ui.common.GlassRow
import com.wds.storage.ui.common.GlassScreen
import com.wds.storage.ui.common.GlassSegmented
import com.wds.storage.ui.common.GlassTitleBar
import com.wds.storage.ui.common.LocalBottomBarPadding
import com.wds.storage.ui.common.SectionLabel
import com.wds.storage.ui.common.glassTopInset
import com.wds.storage.ui.common.rememberGlassPalette
import com.wds.storage.ui.common.GlassAlertDialog
import com.wds.storage.ui.common.GlassTonalButton
import com.wds.storage.ui.common.GlassTextButton
import com.wds.storage.ui.common.GlassPrimaryButton
import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.ui.text.input.PasswordVisualTransformation
import com.wds.storage.security.KeyBackup
import com.wds.storage.ui.common.formatDate
import com.wds.storage.ui.common.ConfirmWithPin
import com.wds.storage.ui.common.UnrestrictedCard
import com.wds.storage.ui.common.PinSetupDialog
import com.wds.storage.ui.common.rememberPinLock
import com.wds.storage.network.UsbLink
import kotlinx.coroutines.delay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.withContext
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import com.wds.storage.ui.common.WdsSwitch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.wds.storage.AppContainer
import com.wds.storage.database.DeviceEntity
import com.wds.storage.rendezvous.RdvState
import com.wds.storage.rendezvous.Route
import com.wds.storage.device.AppSettings
import com.wds.storage.ui.common.appViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

private const val GB = 1024L * 1024 * 1024

@OptIn(ExperimentalCoroutinesApi::class)
class SettingsViewModel(private val c: AppContainer) : ViewModel() {
    val rdvState = c.iroh.state

    // ----- Cập nhật (GitHub Releases)
    val updateStatus = c.updates.status
    val updatesEnabled = c.updates.enabled
    fun checkUpdate() { viewModelScope.launch { c.updates.check(notify = false) } }

    // ----- Chẩn đoán hiệu năng
    val diagLines = MutableStateFlow<List<String>>(emptyList())
    val diagBusy = MutableStateFlow(false)
    val pairedDevices: StateFlow<List<DeviceEntity>> = c.deviceRepository.devices
        .map { l -> l.filter { !it.isLocal } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private fun diag(block: suspend () -> String) = viewModelScope.launch {
        if (diagBusy.value) return@launch
        diagBusy.value = true
        val line = try { block() } catch (e: Exception) { Loc.t(R.string.error, e.message ?: e.javaClass.simpleName) }
        diagLines.value = (listOf(line) + diagLines.value).take(8)
        diagBusy.value = false
    }

    fun benchCrypto() = diag {
        val r = c.diagnostics.crypto()
        Loc.t(R.string.this_device_aes_256_gcm_0f).format(r.aesGcmMiBps, r.sha256MiBps)
    }

    fun benchPeer(d: DeviceEntity) = diag {
        val r = c.diagnostics.peer(d)
        val route = when (r.route) {
            com.wds.storage.rendezvous.Route.LAN -> "LAN"
            com.wds.storage.rendezvous.Route.DIRECT -> Loc.t(R.string.nat_hole_punching)
            com.wds.storage.rendezvous.Route.RELAY -> "relay"
            com.wds.storage.rendezvous.Route.USB -> "USB"
            null -> "?"
        }
        Loc.t(R.string.speed_line, d.name, route, r.upMiBps, r.downMiBps)
    }
    val routes = c.dialer.routes
    val deviceNames: StateFlow<Map<String, String>> = c.deviceRepository.devices
        .map { l -> l.filter { !it.isLocal }.associate { it.id to it.name } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyMap())

    val settings: StateFlow<AppSettings> = c.settings.settings

    /** Bluetooth side link for remote control (opt-in). */
    val btAssist: StateFlow<Boolean> = c.settings.btAssist
    fun setBtAssist(on: Boolean) = c.settings.setBtAssist(on)

    /** LAN / USB / hotspot side links for remote control (on by default). */
    val tcpAssist: StateFlow<Boolean> = c.settings.tcpAssist
    fun setTcpAssist(on: Boolean) = c.settings.setTcpAssist(on)
    val pairedCount: StateFlow<Int> = c.deviceRepository.devices
        .map { list -> list.count { !it.isLocal } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), 0)

    fun update(t: (AppSettings) -> AppSettings) = c.settings.update(t)
    fun removeAllPaired() = viewModelScope.launch { c.deviceRepository.removeAllRemote() }

    // ----- Sao lưu khóa
    val busy = MutableStateFlow(false)
    val message = MutableStateFlow<String?>(null)
    val encryptedCount: StateFlow<Int> = c.fileDao.observeEncryptedCount()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), 0)
    val unbackedCount: StateFlow<Int> = settings
        .flatMapLatest { c.fileDao.observeEncryptedAfter(it.lastBackupAt) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), 0)

    private fun runBusy(block: suspend () -> String) = viewModelScope.launch {
        busy.value = true
        message.value = null
        message.value = try {
            block()
        } catch (e: IOException) {
            e.message ?: Loc.t(R.string.unknown_error)
        } catch (e: Exception) {
            e.message ?: e.javaClass.simpleName
        } finally {
            busy.value = false
        }
    }

    fun exportKeys(uri: Uri, passphrase: String) = runBusy {
        val data = c.keyBackup.export(passphrase.toCharArray())
        withContext(Dispatchers.IO) {
            (c.resolver.openOutputStream(uri, "wt") ?: throw IOException(Loc.t(R.string.couldn_t_write_the_backup_file)))
                .use { it.write(data) }
        }
        c.settings.update { it.copy(lastBackupAt = System.currentTimeMillis()) }
        Loc.t(R.string.key_backup_saved_keep_this_file)
    }

    fun importKeys(uri: Uri, passphrase: String) = runBusy {
        val data = withContext(Dispatchers.IO) {
            val s = c.resolver.openInputStream(uri) ?: throw IOException(Loc.t(R.string.couldn_t_read_the_backup_file))
            s.use { it.readBytes() }
        }
        if (data.size > 64 * 1024 * 1024) throw IOException(Loc.t(R.string.the_file_is_too_large_to))
        val n = c.keyBackup.import(passphrase.toCharArray(), data)
        Loc.t(R.string.restored_files_pair_again_with_the, n)
    }

    fun claimAll() = runBusy { c.transferEngine.claimAll() }
}

@Composable
fun SettingsScreen(onOpenData: () -> Unit = {}, onOpenRemoteHost: () -> Unit = {}) {
    val vm: SettingsViewModel = appViewModel()
    val s by vm.settings.collectAsStateWithLifecycle()
    val paired by vm.pairedCount.collectAsStateWithLifecycle()

    var name by remember { mutableStateOf(s.deviceName) }
    var quota by remember { mutableStateOf(if (s.quotaBytes > 0) (s.quotaBytes / GB).toString() else "") }
    LaunchedEffect(s.deviceName) { name = s.deviceName }
    var peerQuota by remember { mutableStateOf(if (s.perDeviceQuotaBytes > 0) (s.perDeviceQuotaBytes / GB).toString() else "") }
    var confirmRemoveAll by remember { mutableStateOf(false) }
    if (confirmRemoveAll) {
        ConfirmWithPin(
            title = Loc.t(R.string.remove_all_paired_devices),
            message = Loc.t(R.string.these_devices_will_no_longer_be),
            confirmLabel = Loc.t(R.string.remove_all),
            onDismiss = { confirmRemoveAll = false },
            onConfirm = { vm.removeAllPaired(); confirmRemoveAll = false },
        )
    }

    var advanced by remember { mutableStateOf(false) }

    val ctx = LocalContext.current
    val scroll = rememberScrollState()
    val thresholdPx = with(LocalDensity.current) { 36.dp.toPx() }
    val titleProgress = { (scroll.value / thresholdPx).coerceIn(0f, 1f) }
    val pal = rememberGlassPalette()

    GlassScreen(overlay = { GlassTitleBar(title = Loc.t(R.string.settings), progress = titleProgress) }) {
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(scroll)
                .padding(start = 16.dp, end = 16.dp, top = glassTopInset(), bottom = LocalBottomBarPadding.current + 16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            GlassLargeTitle(Loc.t(R.string.settings))

            GlassGroup {
                var permissions by rememberSaveable { mutableStateOf(false) }
                val missing = remember(permissions) { appPermissions(ctx).count { !it.granted } }
                val vi = Loc.language() == "vi"
                GlassRow(
                    title = if (vi) "Cấp quyền" else "Permissions",
                    subtitle = if (missing == 0) (if (vi) "Đã cấp đầy đủ" else "All granted")
                    else (if (vi) "Còn thiếu $missing quyền" else "$missing missing"),
                    onClick = { permissions = true },
                    trailing = { Icon(Icons.Filled.ChevronRight, contentDescription = null, tint = pal.inkTertiary) },
                )
                if (permissions) PermissionsPage { permissions = false }
            }

            // ----- Giao diện
            SectionLabel(Loc.t(R.string.appearance))
            GlassGroup {
                var appearancePage by rememberSaveable { mutableStateOf(false) }
                GlassRow(
                    title = Loc.t(R.string.appearance),
                    subtitle = Loc.t(R.string.appearance_row_hint),
                    onClick = { appearancePage = true },
                    trailing = { Icon(Icons.Filled.ChevronRight, contentDescription = null, tint = pal.inkTertiary) },
                )
                if (appearancePage) AppearancePage { appearancePage = false }
                if (com.wds.storage.diagnostics.CrashLog.exists(ctx)) {
                    GlassDivider(inset = 16.dp)
                    GlassRow(
                        title = Loc.t(R.string.crash_log),
                        subtitle = Loc.t(R.string.crash_log_hint),
                        trailing = {
                            com.wds.storage.ui.common.GlassButton(onClick = { com.wds.storage.diagnostics.CrashLog.share(ctx) }) {
                                Text(Loc.t(R.string.crash_log_share))
                            }
                        },
                    )
                }
            }

            // ----- Language
            SectionLabel(Loc.t(R.string.language))
            GlassGroup {
                var langIdx by remember { mutableStateOf(Loc.LANGUAGES.indexOf(Loc.language())) }
                val langScope = rememberCoroutineScope()
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(Loc.t(R.string.app_language), style = MaterialTheme.typography.bodyLarge)
                    GlassSegmented(
                        options = listOf("English", "Tiếng Việt"),
                        selected = langIdx,
                        onSelect = { i ->
                            langIdx = i
                            // Để viên trượt chạy xong rồi mới đổi chữ: đổi ngay giữa animation là nguyên nhân gây giật.
                            langScope.launch {
                                delay(320)
                                Loc.set(ctx, Loc.LANGUAGES[i])
                            }
                        },
                    )
                    Text(Loc.t(R.string.language_hint), style = MaterialTheme.typography.bodySmall)
                }
            }

            // ----- Cơ bản
            SectionLabel(Loc.t(R.string.this_device_2))
            GlassGroup {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    OutlinedTextField(
                        name,
                        { name = it; if (it.isNotBlank()) vm.update { cur -> cur.copy(deviceName = it.trim()) } },
                        label = { Text(Loc.t(R.string.this_device_s_name)) }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        quota,
                        { v ->
                            val digits = v.filter(Char::isDigit).take(6)
                            quota = digits
                            vm.update { cur -> cur.copy(quotaBytes = (digits.toLongOrNull() ?: 0L) * GB) }
                        },
                        label = { Text(Loc.t(R.string.offering_limit_gb_empty_unlimited)) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        peerQuota,
                        { v ->
                            val digits = v.filter(Char::isDigit).take(6)
                            peerQuota = digits
                            vm.update { cur -> cur.copy(perDeviceQuotaBytes = (digits.toLongOrNull() ?: 0L) * GB) }
                        },
                        label = { Text(Loc.t(R.string.per_device_limit_gb)) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
            UnrestrictedCard(s.backgroundService) { v -> vm.update { it.copy(backgroundService = v) } }
            GlassGroup {
                GlassRow(
                    title = Loc.t(R.string.remote_control),
                    subtitle = Loc.t(R.string.let_other_devices_control_this_device),
                    icon = Icons.Filled.Cast,
                    iconTint = pal.indigo,
                    onClick = onOpenRemoteHost,
                    trailing = { Icon(Icons.Filled.ChevronRight, contentDescription = null, tint = pal.inkTertiary) },
                )
                GlassDivider()
                GlassRow(
                    title = Loc.t(R.string.data),
                    subtitle = Loc.t(R.string.cache_data_from_other_devices),
                    icon = Icons.Filled.Storage,
                    iconTint = pal.orange,
                    onClick = onOpenData,
                    trailing = { Icon(Icons.Filled.ChevronRight, contentDescription = null, tint = pal.inkTertiary) },
                )
            }

            // ----- Cập nhật
            SectionLabel(Loc.t(R.string.updates))
            GlassGroup { Column(Modifier.padding(16.dp)) { UpdateSection(vm) } }

            // ----- Mạng
            SectionLabel(Loc.t(R.string.network))
            GlassGroup {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    ToggleRow(Loc.t(R.string.transfer_files_over_mobile_data), !s.wifiOnly) { v -> vm.update { it.copy(wifiOnly = !v) } }
                    ToggleRow(Loc.t(R.string.auto_load_preview_images_videos_over), s.thumbsOnMobile && !s.wifiOnly, enabled = !s.wifiOnly) { v ->
                        vm.update { it.copy(thumbsOnMobile = v) }
                    }
                    Text(
                        if (s.wifiOnly) {
                            Loc.t(R.string.using_wi_fi_ethernet_usb_only)
                        } else {
                            Loc.t(R.string.on_mobile_data_file_thumbnails_from)
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = pal.inkSoft,
                    )
                }
            }

            // ----- Bảo mật
            SectionLabel(Loc.t(R.string.security))
            GlassGroup {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    ToggleRow(Loc.t(R.string.ask_for_confirmation_when_a_device), s.confirmPairing) { v ->
                        vm.update { it.copy(confirmPairing = v) }
                    }
                    AppLockRow(s.appLock) { v -> vm.update { it.copy(appLock = v) } }
                    PinSection()
                }
            }
            GlassGroup { Column(Modifier.padding(16.dp)) { KeyBackupSection(vm, s.lastBackupAt) } }

            // ----- Nâng cao (thu gọn mặc định)
            GlassTextButton(onClick = { advanced = !advanced }, modifier = Modifier.fillMaxWidth()) {
                Text(if (advanced) Loc.t(R.string.hide_advanced_settings) else Loc.t(R.string.advanced_settings))
            }
            if (advanced) {
                GlassGroup {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        ToggleRow(Loc.t(R.string.auto_reconnect), s.autoConnect) { v -> vm.update { it.copy(autoConnect = v) } }
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text(Loc.t(R.string.paired_devices_2, paired), Modifier.weight(1f))
                            GlassTonalButton(onClick = { confirmRemoveAll = true }, enabled = paired > 0) { Text(Loc.t(R.string.delete_all)) }
                        }
                    }
                }
                GlassGroup { Column(Modifier.padding(16.dp)) { TransferSection(s.autoDeleteSource) { v -> vm.update { it.copy(autoDeleteSource = v) } } } }
                GlassGroup { Column(Modifier.padding(16.dp)) { UsbSection() } }
                GlassGroup { Column(Modifier.padding(16.dp)) { BackupLinksSection(vm) } }
                GlassGroup { Column(Modifier.padding(16.dp)) { BluetoothSection(vm) } }
                GlassGroup { Column(Modifier.padding(16.dp)) { RendezvousSection(vm) } }
                GlassGroup { Column(Modifier.padding(16.dp)) { DiagnosticsSection(vm) } }
            }
        }
    }
}

/** Bật hay tắt đều phải xác thực bằng khoá màn hình của máy. */
@Composable
private fun AppLockRow(enabled: Boolean, onChange: (Boolean) -> Unit) {
    val ctx = LocalContext.current
    var wanted by rememberSaveable { mutableStateOf(enabled) }
    val auth = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        if (r.resultCode == android.app.Activity.RESULT_OK) {
            com.wds.storage.security.AppLock.markUnlocked()
            onChange(wanted)
        }
    }
    val intent = com.wds.storage.security.AppLock.credentialIntent(ctx)
    ToggleRow(Loc.t(R.string.app_lock), enabled, enabled = intent != null) { v ->
        wanted = v
        intent?.let(auth::launch)
    }
    if (intent == null) Text(Loc.t(R.string.app_lock_needs_screen_lock), style = MaterialTheme.typography.bodySmall)
}

@Composable
private fun KeyBackupSection(vm: SettingsViewModel, lastBackupAt: Long) {
    val encrypted by vm.encryptedCount.collectAsStateWithLifecycle()
    val unbacked by vm.unbackedCount.collectAsStateWithLifecycle()
    val busy by vm.busy.collectAsStateWithLifecycle()
    val message by vm.message.collectAsStateWithLifecycle()
    var exportUri by remember { mutableStateOf<Uri?>(null) }
    var importUri by remember { mutableStateOf<Uri?>(null) }

    val createLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) {
        exportUri = it
    }
    val openLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { importUri = it }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(Loc.t(R.string.encryption_key_backup), style = MaterialTheme.typography.titleMedium)
        Text(
            Loc.t(R.string.each_file_is_encrypted_with_aes),
            style = MaterialTheme.typography.bodySmall,
        )
        Text(
            Loc.t(R.string.encrypted_files, encrypted) +
                if (lastBackupAt == 0L) Loc.t(R.string.never_backed_up) else Loc.t(R.string.last_backup, formatDate(lastBackupAt)),
        )
        if (unbacked > 0) {
            Text(
                Loc.t(R.string.files_aren_t_in_any_backup, unbacked),
                color = MaterialTheme.colorScheme.error,
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            GlassPrimaryButton(
                enabled = !busy,
                onClick = {
                    val day = SimpleDateFormat("yyyyMMdd", Locale.US).format(Date())
                    createLauncher.launch("wds-keys-$day.wdskeys")
                },
            ) { Text(Loc.t(R.string.export_backup)) }
            GlassTonalButton(enabled = !busy, onClick = { openLauncher.launch(arrayOf("*/*")) }) { Text(Loc.t(R.string.import_backup)) }
        }
        GlassTonalButton(enabled = !busy, onClick = vm::claimAll) { Text(Loc.t(R.string.reclaim_file_ownership)) }
        Text(
            Loc.t(R.string.use_after_importing_a_backup_on),
            style = MaterialTheme.typography.bodySmall,
        )
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        message?.let { Text(it) }
    }

    exportUri?.let { uri ->
        PassphraseDialog(
            title = Loc.t(R.string.set_a_passphrase_for_the_backup),
            confirmTwice = true,
            onDismiss = { exportUri = null },
            onOk = { vm.exportKeys(uri, it); exportUri = null },
        )
    }
    importUri?.let { uri ->
        PassphraseDialog(
            title = Loc.t(R.string.enter_the_backup_s_passphrase),
            confirmTwice = false,
            onDismiss = { importUri = null },
            onOk = { vm.importKeys(uri, it); importUri = null },
        )
    }
}

@Composable
private fun PassphraseDialog(title: String, confirmTwice: Boolean, onDismiss: () -> Unit, onOk: (String) -> Unit) {
    var pass by remember { mutableStateOf("") }
    var again by remember { mutableStateOf("") }
    val long = pass.length >= KeyBackup.MIN_PASSPHRASE
    val valid = long && (!confirmTwice || pass == again)
    GlassAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    pass, { pass = it }, singleLine = true, label = { Text("Passphrase") },
                    visualTransformation = PasswordVisualTransformation(),
                    supportingText = {
                        if (confirmTwice) {
                            Text(Loc.t(R.string.at_least_characters_a_long_phrase, KeyBackup.MIN_PASSPHRASE))
                        }
                    },
                )
                if (confirmTwice) {
                    OutlinedTextField(
                        again, { again = it }, singleLine = true, label = { Text(Loc.t(R.string.re_enter_passphrase)) },
                        visualTransformation = PasswordVisualTransformation(),
                    )
                }
                Text(Loc.t(R.string.key_derivation_takes_a_few_seconds), style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = { GlassTextButton(enabled = valid, onClick = { onOk(pass) }) { Text(Loc.t(R.string.continue_label)) } },
        dismissButton = { GlassTextButton(onClick = onDismiss) { Text(Loc.t(R.string.cancel_2)) } },
    )
}

@Composable
private fun ToggleRow(label: String, checked: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f))
        WdsSwitch(checked = checked, onCheckedChange = onChange, enabled = enabled)
    }
}

@Composable
private fun RendezvousSection(vm: SettingsViewModel) {
    val state by vm.rdvState.collectAsStateWithLifecycle()
    val routes by vm.routes.collectAsStateWithLifecycle()
    val names by vm.deviceNames.collectAsStateWithLifecycle()

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(Loc.t(R.string.connect_across_networks_iroh), style = MaterialTheme.typography.titleMedium)
        Text(
            Loc.t(R.string.devices_find_each_other_by_public),
            style = MaterialTheme.typography.bodySmall,
        )
        Text(
            when (val st = state) {
                RdvState.Off -> Loc.t(R.string.status_off)
                RdvState.Connecting -> Loc.t(R.string.status_connecting_to_relay)
                is RdvState.Online -> Loc.t(R.string.status_connected_to_iroh_device_id, st.publicAddr)
                is RdvState.Error -> Loc.t(R.string.error, st.message)
            },
            style = MaterialTheme.typography.bodySmall,
            color = if (state is RdvState.Error) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
        )
        routes.forEach { (id, route) ->
            val name = names[id] ?: return@forEach
            Text(
                "$name: " + when (route) {
                    Route.LAN -> Loc.t(R.string.same_lan_direct)
                    Route.DIRECT -> Loc.t(R.string.direct_over_the_internet_nat_hole)
                    Route.RELAY -> Loc.t(R.string.via_relay_slower_uses_server_bandwidth)
                    Route.USB -> Loc.t(R.string.via_usb_cable_fastest_and_most)
                },
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}

@Composable
private fun UpdateSection(vm: SettingsViewModel) {
    val ctx = LocalContext.current
    val st by vm.updateStatus.collectAsStateWithLifecycle()
    val version = remember {
        runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }.getOrNull() ?: "?"
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(Loc.t(R.string.version, version), style = MaterialTheme.typography.titleMedium)
        Text(
            when {
                !vm.updatesEnabled -> Loc.t(R.string.the_github_repository_isn_t_configured)
                st is UpdateStatus.Checking -> Loc.t(R.string.asking_github)
                st is UpdateStatus.UpToDate -> (st as UpdateStatus.UpToDate).let { u ->
                    if (!u.comparable) Loc.t(R.string.update_unknown_tag, u.latestTag)
                    else Loc.t(R.string.up_to_date_detail, u.installedName, u.installedCode, u.latestTag)
                }
                st is UpdateStatus.Available -> Loc.t(R.string.new_version, (st as UpdateStatus.Available).info.title)
                st is UpdateStatus.Failed -> Loc.t(R.string.couldn_t_check, (st as UpdateStatus.Failed).message)
                else -> Loc.t(R.string.checks_automatically_every_hour_and_when)
            },
            style = MaterialTheme.typography.bodySmall,
        )
        (st as? UpdateStatus.Available)?.let { UpdateBanner(it.info, onDismiss = null) }
        GlassTonalButton(onClick = vm::checkUpdate, enabled = vm.updatesEnabled && st !is UpdateStatus.Checking) { Text(Loc.t(R.string.check_now)) }
    }
}

@Composable
private fun DiagnosticsSection(vm: SettingsViewModel) {
    val lines by vm.diagLines.collectAsStateWithLifecycle()
    val busy by vm.diagBusy.collectAsStateWithLifecycle()
    val devices by vm.pairedDevices.collectAsStateWithLifecycle()
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(Loc.t(R.string.performance_diagnostics), style = MaterialTheme.typography.titleMedium)
        Text(
            Loc.t(R.string.measured_for_real_on_this_device),
            style = MaterialTheme.typography.bodySmall,
        )
        GlassTonalButton(onClick = vm::benchCrypto, enabled = !busy) { Text(Loc.t(R.string.measure_encryption_hashing_on_this_devic)) }
        devices.filter { it.isOnline }.forEach { d ->
            GlassTonalButton(onClick = { vm.benchPeer(d) }, enabled = !busy) { Text(Loc.t(R.string.measure_network_speed_to, d.name)) }
        }
        if (busy) Text(Loc.t(R.string.measuring), style = MaterialTheme.typography.labelMedium)
        lines.forEach { Text(it, style = MaterialTheme.typography.bodySmall) }
    }
}

@Composable
private fun PinSection() {
    val lock = rememberPinLock()
    val enabled by lock.enabled.collectAsStateWithLifecycle()
    var setup by remember { mutableStateOf(false) }
    var disable by remember { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(Loc.t(R.string.pin_to_prevent_accidental_deletion), style = MaterialTheme.typography.titleMedium)
        Text(
            Loc.t(R.string.when_on_removing_devices_deleting_files),
            style = MaterialTheme.typography.bodySmall,
        )
        if (!enabled) {
            GlassPrimaryButton(onClick = { setup = true }) { Text(Loc.t(R.string.set_pin)) }
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                GlassTonalButton(onClick = { setup = true }) { Text(Loc.t(R.string.change_pin_2)) }
                GlassTonalButton(onClick = { disable = true }) { Text(Loc.t(R.string.turn_off_pin)) }
            }
        }
    }
    if (setup) PinSetupDialog(onDismiss = { setup = false }, onDone = { setup = false })
    if (disable) {
        ConfirmWithPin(
            title = Loc.t(R.string.turn_off_the_pin),
            message = Loc.t(R.string.after_turning_it_off_delete_actions),
            confirmLabel = Loc.t(R.string.turn_off_pin),
            onDismiss = { disable = false },
            onConfirm = { lock.clear(); disable = false },
        )
    }
}

@Composable
private fun TransferSection(autoDelete: Boolean, onChange: (Boolean) -> Unit) {
    var confirm by remember { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(Loc.t(R.string.file_transfer), style = MaterialTheme.typography.titleMedium)
        ToggleRow(Loc.t(R.string.auto_delete_the_original_after_transfer), autoDelete) { v ->
            if (v) confirm = true else onChange(false)
        }
        Text(
            Loc.t(R.string.only_deletes_when_the_target_device),
            style = MaterialTheme.typography.bodySmall,
        )
    }
    if (confirm) {
        ConfirmWithPin(
            title = Loc.t(R.string.turn_on_auto_delete_of_originals),
            message = Loc.t(R.string.from_now_on_files_you_send),
            confirmLabel = Loc.t(R.string.turn_on),
            onDismiss = { confirm = false },
            onConfirm = { onChange(true); confirm = false },
        )
    }
}

@Composable
private fun BackupLinksSection(vm: SettingsViewModel) {
    val on by vm.tcpAssist.collectAsStateWithLifecycle()
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(Loc.t(R.string.backup_links_title), style = MaterialTheme.typography.titleMedium)
        ToggleRow(Loc.t(R.string.backup_links_toggle), on) { v -> vm.setTcpAssist(v) }
        Text(Loc.t(R.string.backup_links_desc), style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun BluetoothSection(vm: SettingsViewModel) {
    val ctx = LocalContext.current
    val on by vm.btAssist.collectAsStateWithLifecycle()
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted -> vm.setBtAssist(granted) }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(Loc.t(R.string.bluetooth_backup_title), style = MaterialTheme.typography.titleMedium)
        ToggleRow(Loc.t(R.string.bluetooth_backup_toggle), on) { v ->
            if (!v) vm.setBtAssist(false)
            else if (Build.VERSION.SDK_INT >= 31 &&
                ContextCompat.checkSelfPermission(ctx, Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED
            ) launcher.launch(Manifest.permission.BLUETOOTH_CONNECT)
            else vm.setBtAssist(true)
        }
        Text(Loc.t(R.string.bluetooth_backup_desc), style = MaterialTheme.typography.bodySmall)
        GlassTextButton(onClick = { ctx.startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }) {
            Text(Loc.t(R.string.open_bluetooth_settings))
        }
    }
}

@Composable
private fun UsbSection() {
    var links by remember { mutableStateOf(emptyList<UsbLink.Iface>()) }
    LaunchedEffect(Unit) {
        while (true) {
            links = withContext(Dispatchers.IO) { UsbLink.interfaces() }
            delay(2_000)
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(Loc.t(R.string.connect_over_usb_cable), style = MaterialTheme.typography.titleMedium)
        Text(
            Loc.t(R.string.connect_the_two_devices_with_a),
            style = MaterialTheme.typography.bodySmall,
        )
        Text(
            if (links.isEmpty()) Loc.t(R.string.no_usb_link_found_yet)
            else Loc.t(R.string.usb_link_active) + links.joinToString { "${it.name} ${it.address}" },
            style = MaterialTheme.typography.bodySmall,
        )
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
