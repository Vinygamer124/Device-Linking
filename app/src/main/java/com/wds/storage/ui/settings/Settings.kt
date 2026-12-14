package com.wds.storage.ui.settings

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
import com.wds.storage.ui.theme.ThemeMode
import com.wds.storage.ui.theme.ThemePrefs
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
        val line = try { block() } catch (e: Exception) { "Lỗi: ${e.message ?: e.javaClass.simpleName}" }
        diagLines.value = (listOf(line) + diagLines.value).take(8)
        diagBusy.value = false
    }

    fun benchCrypto() = diag {
        val r = c.diagnostics.crypto()
        "Máy này: AES-256-GCM %.0f MiB/s, SHA-256 %.0f MiB/s (trần tốc độ mã hóa/băm)".format(r.aesGcmMiBps, r.sha256MiBps)
    }

    fun benchPeer(d: DeviceEntity) = diag {
        val r = c.diagnostics.peer(d)
        val route = when (r.route) {
            com.wds.storage.rendezvous.Route.LAN -> "LAN"
            com.wds.storage.rendezvous.Route.DIRECT -> "đục NAT"
            com.wds.storage.rendezvous.Route.RELAY -> "relay"
            com.wds.storage.rendezvous.Route.USB -> "USB"
            null -> "?"
        }
        "${d.name} ($route): gửi %.1f MiB/s, nhận %.1f MiB/s".format(r.upMiBps, r.downMiBps)
    }
    val routes = c.dialer.routes
    val deviceNames: StateFlow<Map<String, String>> = c.deviceRepository.devices
        .map { l -> l.filter { !it.isLocal }.associate { it.id to it.name } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyMap())

    val settings: StateFlow<AppSettings> = c.settings.settings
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
            e.message ?: "Lỗi không xác định"
        } catch (e: Exception) {
            e.message ?: e.javaClass.simpleName
        } finally {
            busy.value = false
        }
    }

    fun exportKeys(uri: Uri, passphrase: String) = runBusy {
        val data = c.keyBackup.export(passphrase.toCharArray())
        withContext(Dispatchers.IO) {
            (c.resolver.openOutputStream(uri, "wt") ?: throw IOException("Không ghi được tệp sao lưu"))
                .use { it.write(data) }
        }
        c.settings.update { it.copy(lastBackupAt = System.currentTimeMillis()) }
        "Đã lưu bản sao lưu khóa. Hãy cất tệp này ngoài điện thoại và nhớ passphrase."
    }

    fun importKeys(uri: Uri, passphrase: String) = runBusy {
        val data = withContext(Dispatchers.IO) {
            val s = c.resolver.openInputStream(uri) ?: throw IOException("Không đọc được tệp sao lưu")
            s.use { it.readBytes() }
        }
        if (data.size > 64 * 1024 * 1024) throw IOException("Tệp quá lớn để là bản sao lưu khóa")
        val n = c.keyBackup.import(passphrase.toCharArray(), data)
        "Đã khôi phục $n tệp. Hãy ghép nối lại với các thiết bị lưu trữ rồi bấm \"Nhận lại quyền sở hữu\"."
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
    var confirmRemoveAll by remember { mutableStateOf(false) }
    if (confirmRemoveAll) {
        ConfirmWithPin(
            title = "Gỡ tất cả thiết bị đã ghép nối?",
            message = "Các máy này sẽ không còn truy cập được vào máy bạn và bạn phải ghép nối lại từ đầu.",
            confirmLabel = "Gỡ tất cả",
            onDismiss = { confirmRemoveAll = false },
            onConfirm = { vm.removeAllPaired(); confirmRemoveAll = false },
        )
    }

    var advanced by remember { mutableStateOf(false) }

    val ctx = LocalContext.current
    val themeMode by ThemePrefs.state(ctx).collectAsStateWithLifecycle()
    val scroll = rememberScrollState()
    val thresholdPx = with(LocalDensity.current) { 36.dp.toPx() }
    val titleProgress = { (scroll.value / thresholdPx).coerceIn(0f, 1f) }
    val pal = rememberGlassPalette()

    GlassScreen(overlay = { GlassTitleBar(title = "Cài đặt", progress = titleProgress) }) {
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(scroll)
                .padding(start = 16.dp, end = 16.dp, top = glassTopInset(), bottom = LocalBottomBarPadding.current + 16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            GlassLargeTitle("Cài đặt")

            // ----- Giao diện
            SectionLabel("Giao diện")
            GlassGroup {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Giao diện: Hệ thống / Sáng / Tối", style = MaterialTheme.typography.bodyLarge)
                    GlassSegmented(
                        options = ThemeMode.entries.map { it.label },
                        selected = themeMode.ordinal,
                        onSelect = { ThemePrefs.set(ctx, ThemeMode.entries[it]) },
                    )
                }
            }

            // ----- Cơ bản
            SectionLabel("Thiết bị này")
            GlassGroup {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    OutlinedTextField(
                        name,
                        { name = it; if (it.isNotBlank()) vm.update { cur -> cur.copy(deviceName = it.trim()) } },
                        label = { Text("Tên thiết bị này") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        quota,
                        { v ->
                            val digits = v.filter(Char::isDigit).take(6)
                            quota = digits
                            vm.update { cur -> cur.copy(quotaBytes = (digits.toLongOrNull() ?: 0L) * GB) }
                        },
                        label = { Text("Giới hạn cung cấp (GB, trống = không giới hạn)") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
            UnrestrictedCard(s.backgroundService) { v -> vm.update { it.copy(backgroundService = v) } }
            GlassGroup {
                GlassRow(
                    title = "Điều khiển từ xa",
                    subtitle = "Cho thiết bị khác điều khiển máy này",
                    icon = Icons.Filled.Cast,
                    iconTint = pal.indigo,
                    onClick = onOpenRemoteHost,
                    trailing = { Icon(Icons.Filled.ChevronRight, contentDescription = null, tint = pal.inkTertiary) },
                )
                GlassDivider()
                GlassRow(
                    title = "Dữ liệu",
                    subtitle = "Bộ nhớ đệm, dữ liệu từ thiết bị khác",
                    icon = Icons.Filled.Storage,
                    iconTint = pal.orange,
                    onClick = onOpenData,
                    trailing = { Icon(Icons.Filled.ChevronRight, contentDescription = null, tint = pal.inkTertiary) },
                )
            }

            // ----- Cập nhật
            SectionLabel("Cập nhật")
            GlassGroup { Column(Modifier.padding(16.dp)) { UpdateSection(vm) } }

            // ----- Mạng
            SectionLabel("Mạng")
            GlassGroup {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    ToggleRow("Truyền tệp bằng dữ liệu di động", !s.wifiOnly) { v -> vm.update { it.copy(wifiOnly = !v) } }
                    ToggleRow("Tự tải ảnh/video xem trước bằng dữ liệu di động", s.thumbsOnMobile && !s.wifiOnly, enabled = !s.wifiOnly) { v ->
                        vm.update { it.copy(thumbsOnMobile = v) }
                    }
                    Text(
                        if (s.wifiOnly) {
                            "Đang chỉ dùng Wi-Fi/Ethernet/USB: truyền tệp và xem tệp từ máy khác sẽ chờ tới khi có Wi-Fi."
                        } else {
                            "Khi dùng dữ liệu di động, thumbnail của tệp ở máy khác không tự tải (tránh tốn dung lượng) " +
                                "trừ khi bật mục thứ hai; bấm vào tệp vẫn xem được."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = pal.inkSoft,
                    )
                }
            }

            // ----- Bảo mật
            SectionLabel("Bảo mật")
            GlassGroup {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    ToggleRow("Xác nhận khi có thiết bị yêu cầu ghép nối", s.confirmPairing) { v ->
                        vm.update { it.copy(confirmPairing = v) }
                    }
                    PinSection()
                }
            }
            GlassGroup { Column(Modifier.padding(16.dp)) { KeyBackupSection(vm, s.lastBackupAt) } }

            // ----- Nâng cao (thu gọn mặc định)
            GlassTextButton(onClick = { advanced = !advanced }, modifier = Modifier.fillMaxWidth()) {
                Text(if (advanced) "Ẩn cài đặt nâng cao ▲" else "Cài đặt nâng cao ▼")
            }
            if (advanced) {
                GlassGroup {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        ToggleRow("Tự động kết nối lại", s.autoConnect) { v -> vm.update { it.copy(autoConnect = v) } }
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text("Đã ghép nối: $paired thiết bị", Modifier.weight(1f))
                            GlassTonalButton(onClick = { confirmRemoveAll = true }, enabled = paired > 0) { Text("Xóa tất cả") }
                        }
                    }
                }
                GlassGroup { Column(Modifier.padding(16.dp)) { TransferSection(s.autoDeleteSource) { v -> vm.update { it.copy(autoDeleteSource = v) } } } }
                GlassGroup { Column(Modifier.padding(16.dp)) { UsbSection() } }
                GlassGroup { Column(Modifier.padding(16.dp)) { RendezvousSection(vm) } }
                GlassGroup { Column(Modifier.padding(16.dp)) { DiagnosticsSection(vm) } }
            }
        }
    }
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
        Text("Sao lưu khóa mã hóa", style = MaterialTheme.typography.titleMedium)
        Text(
            "Mỗi tệp được mã hóa bằng AES-256-GCM với khóa riêng, khóa này chỉ có trên máy này. " +
                "Mất máy hoặc gỡ app mà không có bản sao lưu thì dữ liệu không thể lấy lại.",
            style = MaterialTheme.typography.bodySmall,
        )
        Text(
            "Có $encrypted tệp mã hóa. " +
                if (lastBackupAt == 0L) "Chưa sao lưu lần nào." else "Sao lưu gần nhất: ${formatDate(lastBackupAt)}.",
        )
        if (unbacked > 0) {
            Text(
                "$unbacked tệp chưa nằm trong bản sao lưu nào. Hãy xuất bản sao lưu mới.",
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
            ) { Text("Xuất sao lưu") }
            GlassTonalButton(enabled = !busy, onClick = { openLauncher.launch(arrayOf("*/*")) }) { Text("Nhập sao lưu") }
        }
        GlassTonalButton(enabled = !busy, onClick = vm::claimAll) { Text("Nhận lại quyền sở hữu tệp") }
        Text(
            "Dùng sau khi nhập sao lưu trên máy mới và ghép nối lại với các thiết bị lưu trữ.",
            style = MaterialTheme.typography.bodySmall,
        )
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        message?.let { Text(it) }
    }

    exportUri?.let { uri ->
        PassphraseDialog(
            title = "Đặt passphrase cho bản sao lưu",
            confirmTwice = true,
            onDismiss = { exportUri = null },
            onOk = { vm.exportKeys(uri, it); exportUri = null },
        )
    }
    importUri?.let { uri ->
        PassphraseDialog(
            title = "Nhập passphrase của bản sao lưu",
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
                            Text("Tối thiểu ${KeyBackup.MIN_PASSPHRASE} ký tự. Nên dùng một cụm từ dài. Không thể khôi phục nếu quên.")
                        }
                    },
                )
                if (confirmTwice) {
                    OutlinedTextField(
                        again, { again = it }, singleLine = true, label = { Text("Nhập lại passphrase") },
                        visualTransformation = PasswordVisualTransformation(),
                    )
                }
                Text("Quá trình dẫn xuất khóa mất vài giây.", style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = { GlassTextButton(enabled = valid, onClick = { onOk(pass) }) { Text("Tiếp tục") } },
        dismissButton = { GlassTextButton(onClick = onDismiss) { Text("Hủy") } },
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
        Text("Kết nối khác mạng (Iroh)", style = MaterialTheme.typography.titleMedium)
        Text(
            "Máy tự tìm nhau bằng khóa công khai (EndpointId), tự đục NAT để nối trực tiếp, và dùng relay công cộng " +
                "của Iroh khi không đục được. Relay chỉ chuyển byte đã mã hóa đầu-cuối (QUIC/TLS 1.3); không đọc được nội dung. " +
                "Không cần máy chủ riêng. Ghép nối từ xa chỉ bằng QR.",
            style = MaterialTheme.typography.bodySmall,
        )
        Text(
            when (val st = state) {
                RdvState.Off -> "Trạng thái: tắt"
                RdvState.Connecting -> "Trạng thái: đang kết nối relay…"
                is RdvState.Online -> "Trạng thái: đã nối Iroh (mã máy ${st.publicAddr}…)"
                is RdvState.Error -> "Lỗi: ${st.message}"
            },
            style = MaterialTheme.typography.bodySmall,
            color = if (state is RdvState.Error) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
        )
        routes.forEach { (id, route) ->
            val name = names[id] ?: return@forEach
            Text(
                "$name: " + when (route) {
                    Route.LAN -> "cùng mạng LAN (trực tiếp)"
                    Route.DIRECT -> "trực tiếp qua Internet (đục NAT)"
                    Route.RELAY -> "qua relay (chậm hơn, tốn băng thông máy chủ)"
                    Route.USB -> "qua cáp USB (nhanh và ổn định nhất)"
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
        Text("Phiên bản $version", style = MaterialTheme.typography.titleMedium)
        Text(
            when {
                !vm.updatesEnabled -> "Chưa cấu hình kho GitHub nên không kiểm tra được (xem docs/updates.md)."
                st is UpdateStatus.Checking -> "Đang hỏi GitHub…"
                st is UpdateStatus.UpToDate -> "Đang dùng bản mới nhất."
                st is UpdateStatus.Available -> "Có bản mới: ${(st as UpdateStatus.Available).info.title}"
                st is UpdateStatus.Failed -> "Không kiểm tra được: ${(st as UpdateStatus.Failed).message}"
                else -> "Tự kiểm tra mỗi 6 giờ; có bản mới sẽ báo ở thanh thông báo, bấm vào để mở trang Release."
            },
            style = MaterialTheme.typography.bodySmall,
        )
        (st as? UpdateStatus.Available)?.let { UpdateBanner(it.info, onDismiss = null) }
        GlassTonalButton(onClick = vm::checkUpdate, enabled = vm.updatesEnabled && st !is UpdateStatus.Checking) { Text("Kiểm tra ngay") }
    }
}

@Composable
private fun DiagnosticsSection(vm: SettingsViewModel) {
    val lines by vm.diagLines.collectAsStateWithLifecycle()
    val busy by vm.diagBusy.collectAsStateWithLifecycle()
    val devices by vm.pairedDevices.collectAsStateWithLifecycle()
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Chẩn đoán hiệu năng", style = MaterialTheme.typography.titleMedium)
        Text(
            "Đo thật trên máy này. Tốc độ truyền tệp thực tế gần với giá trị nhỏ nhất trong: mã hóa, băm, mạng và ghi đĩa " +
                "của máy nhận. Phép đo mạng gửi/nhận 32 MiB và không ghi gì vào kho.",
            style = MaterialTheme.typography.bodySmall,
        )
        GlassTonalButton(onClick = vm::benchCrypto, enabled = !busy) { Text("Đo mã hóa/băm trên máy này") }
        devices.filter { it.isOnline }.forEach { d ->
            GlassTonalButton(onClick = { vm.benchPeer(d) }, enabled = !busy) { Text("Đo tốc độ mạng tới ${d.name}") }
        }
        if (busy) Text("Đang đo…", style = MaterialTheme.typography.labelMedium)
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
        Text("Mã PIN chống xóa nhầm", style = MaterialTheme.typography.titleMedium)
        Text(
            "Khi bật: gỡ thiết bị, xóa tệp, xóa dữ liệu của thiết bị khác và mở mục Quản lý bộ nhớ trong Cài đặt Android " +
                "đều phải nhập PIN. Nhập sai nhiều lần sẽ bị khóa tạm.",
            style = MaterialTheme.typography.bodySmall,
        )
        if (!enabled) {
            GlassPrimaryButton(onClick = { setup = true }) { Text("Đặt mã PIN") }
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                GlassTonalButton(onClick = { setup = true }) { Text("Đổi PIN") }
                GlassTonalButton(onClick = { disable = true }) { Text("Tắt PIN") }
            }
        }
    }
    if (setup) PinSetupDialog(onDismiss = { setup = false }, onDone = { setup = false })
    if (disable) {
        ConfirmWithPin(
            title = "Tắt mã PIN?",
            message = "Sau khi tắt, thao tác xóa chỉ còn hộp xác nhận.",
            confirmLabel = "Tắt PIN",
            onDismiss = { disable = false },
            onConfirm = { lock.clear(); disable = false },
        )
    }
}

@Composable
private fun TransferSection(autoDelete: Boolean, onChange: (Boolean) -> Unit) {
    var confirm by remember { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Truyền tệp", style = MaterialTheme.typography.titleMedium)
        ToggleRow("Tự xóa tệp gốc sau khi truyền và xác minh", autoDelete) { v ->
            if (v) confirm = true else onChange(false)
        }
        Text(
            "Chỉ xóa khi máy đích đã nhận đủ, đã băm lại dữ liệu trên đĩa của họ và khớp SHA-256, và tệp gốc ở máy này " +
                "vẫn y nguyên. Bất kỳ bước nào lỗi thì tệp gốc được giữ lại (lý do hiện ở tab Truyền). " +
                "Cần chọn tệp bằng trình chọn cho phép ghi; nguồn không cho phép thì tệp vẫn được gửi nhưng không bị xóa.",
            style = MaterialTheme.typography.bodySmall,
        )
    }
    if (confirm) {
        ConfirmWithPin(
            title = "Bật tự xóa tệp gốc?",
            message = "Từ giờ, tệp bạn gửi đi sẽ bị xóa khỏi máy này sau khi máy kia nhận đủ và xác minh nguyên vẹn.",
            confirmLabel = "Bật",
            onDismiss = { confirm = false },
            onConfirm = { onChange(true); confirm = false },
        )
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
        Text("Kết nối qua cáp USB", style = MaterialTheme.typography.titleMedium)
        Text(
            "Nối hai máy bằng cáp (đầu OTG), rồi trên MỘT máy bật Cài đặt → Kết nối → Chia sẻ kết nối → Chia sẻ qua USB. " +
                "Hai máy đã ghép nối sẽ tự thấy nhau trong vài giây và app ưu tiên đường này (nhanh, ổn định hơn Wi-Fi). " +
                "Máy còn lại phải nhận được mạng Ethernet qua USB; một số máy/ROM không hỗ trợ.",
            style = MaterialTheme.typography.bodySmall,
        )
        Text(
            if (links.isEmpty()) "Chưa thấy liên kết USB."
            else "Đang có liên kết USB: " + links.joinToString { "${it.name} ${it.address}" },
            style = MaterialTheme.typography.bodySmall,
        )
    }
}
