package com.wds.storage

import android.app.Application
import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import com.wds.storage.chat.ChatManager
import com.wds.storage.database.AppDatabase
import com.wds.storage.device.DeviceRepository
import com.wds.storage.device.PairingManager
import com.wds.storage.device.PeerRequestHandler
import com.wds.storage.device.SettingsStore
import com.wds.storage.discovery.NsdDiscovery
import com.wds.storage.network.NetworkMonitor
import com.wds.storage.network.PeerClient
import com.wds.storage.network.PeerServer
import com.wds.storage.remote.RemoteControlClient
import com.wds.storage.remote.RemoteControlHost
import com.wds.storage.security.KeyBackup
import com.wds.storage.security.KeyVault
import com.wds.storage.security.TlsIdentity
import com.wds.storage.storage.BlobStore
import com.wds.storage.storage.CodecFactory
import com.wds.storage.storage.LocalStorage
import com.wds.storage.diagnostics.Diagnostics
import com.wds.storage.rendezvous.PeerDialer
import com.wds.storage.iroh.IrohNode
import com.wds.storage.service.ConnectionSupervisor
import com.wds.storage.service.ServiceController
import com.wds.storage.transfer.PushService
import com.wds.storage.transfer.TransferEngine
import com.wds.storage.ui.chat.ChatViewModel
import com.wds.storage.ui.devices.DevicesViewModel
import com.wds.storage.ui.files.FilesViewModel
import com.wds.storage.ui.pair.PairViewModel
import com.wds.storage.ui.remote.RemoteControlViewModel
import com.wds.storage.location.LocationClient
import com.wds.storage.location.LocationHost
import com.wds.storage.ui.remote.RemoteHostViewModel
import com.wds.storage.ui.settings.SettingsViewModel
import com.wds.storage.ui.settings.DataViewModel
import com.wds.storage.security.PinLock
import com.wds.storage.network.UsbDiscovery
import com.wds.storage.ui.transfer.TransferViewModel
import com.wds.storage.widget.WdsWidgets
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.launch

/** DI thủ công: đủ cho quy mô hiện tại, tránh thêm dependency. */
class AppContainer(private val app: Application) {
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val db = AppDatabase.create(app)
    val resolver get() = app.contentResolver
    val appContext: android.content.Context get() = app
    val pinLock = PinLock(app)
    val settings = SettingsStore(app)
    val localStorage = LocalStorage(app)
    val network = NetworkMonitor(app)
    val identity = TlsIdentity(app)
    val iroh = IrohNode(identity, appScope)
    val peerClient = PeerClient(iroh)
    val dialer = PeerDialer(peerClient)
    val diagnostics = Diagnostics(dialer)
    val chat = ChatManager(app, appScope, db.deviceDao(), db.messageDao(), dialer)
    val privGate = com.wds.storage.priv.ShizukuGate(app, settings)
    val hostMute = com.wds.storage.remote.HostMute(app)
    val btAssist = com.wds.storage.bt.BtAssist(app, settings)
    val tcpAssist = com.wds.storage.bt.TcpAssist(settings)
    val remoteHost = RemoteControlHost(app, settings, privGate, hostMute, btAssist, tcpAssist)
    val remoteClient = RemoteControlClient(dialer, db.deviceDao(), btAssist, tcpAssist)
    val locationHost = LocationHost(app, settings)
    val locationClient = LocationClient(dialer, db.deviceDao())
    /** Kiểm tra bản mới trên GitHub Releases (kho lấy từ BuildConfig.UPDATE_REPO; trống = tắt). */
    val updates = com.wds.storage.update.UpdateChecker(app, BuildConfig.UPDATE_REPO)
    val deviceRepository = DeviceRepository(db.deviceDao(), db.blobDao(), localStorage, settings, dialer, db.messageDao())
    init {
        deviceRepository.batteryReader = {
            // Broadcast "sticky": không cần đăng ký receiver, đọc được giá trị mới nhất ngay.
            val i = app.registerReceiver(null, android.content.IntentFilter(android.content.Intent.ACTION_BATTERY_CHANGED))
            val level = i?.getIntExtra(android.os.BatteryManager.EXTRA_LEVEL, -1) ?: -1
            val scale = i?.getIntExtra(android.os.BatteryManager.EXTRA_SCALE, 100) ?: 100
            val status = i?.getIntExtra(android.os.BatteryManager.EXTRA_STATUS, -1) ?: -1
            val pct = if (level >= 0 && scale > 0) level * 100 / scale else -1
            pct to (status == android.os.BatteryManager.BATTERY_STATUS_CHARGING || status == android.os.BatteryManager.BATTERY_STATUS_FULL)
        }
    }
    val discovery = NsdDiscovery(app, settings.deviceId, appScope) { identity.fingerprint }
    val fileDao get() = db.fileDao()
    val transferDao get() = db.transferDao()

    val blobStore = BlobStore(
        localStorage.blobDir(), db.blobDao(), { deviceRepository.localStatus().second },
        ownerLimit = { if (it == identity.fingerprint) 0L else settings.settings.value.perDeviceQuotaBytes },
    )

    val vault = KeyVault()
    val codecs = CodecFactory(vault)
    val keyBackup = KeyBackup(db.fileDao(), db.replicaDao(), codecs)

    val transferEngine = TransferEngine(
        appScope, app.contentResolver, db.fileDao(), db.transferDao(), db.deviceDao(), db.replicaDao(),
        deviceRepository, dialer, blobStore, codecs, identity, settings, network,
    )
    val previews = com.wds.storage.ui.files.PreviewStore(app, transferEngine)

    val pairing: PairingManager by lazy {
        PairingManager(
            com.wds.storage.device.AppPairingEnv(identity, deviceRepository, settings),
            com.wds.storage.device.AppPairingConnector(peerClient, dialer),
        ) { server.port }
    }
    private val pushService = PushService(blobStore, dialer, db.deviceDao())
    private val requestHandler by lazy { PeerRequestHandler(deviceRepository, pairing, blobStore, pushService, remoteHost, locationHost, chat, com.wds.storage.fs.FsHost(app, settings)) }
    val server: PeerServer by lazy { PeerServer(iroh, appScope) { requestHandler.handle(it) } }
    val usb: UsbDiscovery by lazy { UsbDiscovery(appScope, settings.deviceId, db.deviceDao(), deviceRepository) { server.port } }

    val serviceController = ServiceController(app, appScope, settings, db.transferDao())
    val supervisor: ConnectionSupervisor by lazy {
        ConnectionSupervisor(
            appScope, network, deviceRepository, db.deviceDao(), discovery, transferEngine, settings, dialer,
        ) { server.port }
    }

    /** Khởi động Iroh (QUIC), quảng bá NSD, dọn blob dở và chạy lại giao dịch bị ngắt. */
    fun start() {
        appScope.launch(Dispatchers.IO) {
            identity.ensure()
            vault.ensure()
            val port = server.start(settings.lastServerPort)
            settings.saveServerPort(port)
            deviceRepository.ownPort = port
            discovery.register(port, settings.settings.value.deviceName)
            discovery.startDiscovery()
            appScope.launch {
                while (true) {
                    val granted = settings.remoteAllowed.value + settings.locationAllowed.value
                    val names = granted.mapNotNull { deviceRepository.nameOf(it) }
                    com.wds.storage.security.OwnerAlerts.remindIfDue(app, names)
                    kotlinx.coroutines.delay(60L * 60 * 1000)
                }
            }
            blobStore.cleanupStale(STALE_BLOB_MS)
            serviceController.start()
            usb.start()
            supervisor.start()
            launch {
                delay(UPDATE_FIRST_DELAY_MS) // để app dựng xong và có mạng rồi mới hỏi GitHub
                while (true) {
                    updates.checkIfDue() // skipped automatically if the last check was less than an hour ago
                    delay(UPDATE_POLL_MS)
                }
            }
            launch {
                delay(RECOVER_DELAY_MS) // chờ NSD cập nhật địa chỉ mới của các thiết bị
                transferEngine.recover()
            }
            discovery.devices.collect { found ->
                // Thiết bị đang nối qua USB thì giữ địa chỉ USB, không để NSD (Wi-Fi) ghi đè.
                deviceRepository.onDiscovered(found.filter { !usb.hasLink(it.id) }, settings.settings.value.autoConnect)
            }
        }
    }

    private companion object {
        const val STALE_BLOB_MS = 24L * 60 * 60 * 1000
        const val RECOVER_DELAY_MS = 3_000L
        const val UPDATE_FIRST_DELAY_MS = 20_000L
        const val UPDATE_POLL_MS = 30L * 60 * 1000
    }
}

class WdsApplication : Application() {
    lateinit var container: AppContainer
        private set

    val viewModelFactory: ViewModelProvider.Factory by lazy { AppViewModelFactory(container) }

    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(base)
        Loc.init(base) // language must be known before anything else builds a user-visible string
    }

    override fun onCreate() {
        super.onCreate()
        com.wds.storage.diagnostics.CrashLog.install(this)
        Loc.init(this)
        Loc.syncSystem()
        container = AppContainer(this)
        com.wds.storage.security.AppLock.install(this) { container.settings.settings.value.appLock }
        // Giữ bản ghi thiết bị cục bộ luôn khớp với cài đặt (tên, quota).
        container.appScope.launch {
            container.settings.settings.collect { container.deviceRepository.refreshLocal() }
        }
        // Widget màn hình chính: vẽ lại khi dữ liệu thiết bị đổi, tối đa mỗi 3 giây, và bỏ qua nếu chưa có widget nào.
        container.appScope.launch(Dispatchers.IO) {
            container.db.deviceDao().observeAll().conflate().collect { devices ->
                if (WdsWidgets.hasWidgets(this@WdsApplication)) WdsWidgets.refreshAll(this@WdsApplication, devices)
                delay(3_000)
            }
        }
        container.hostMute.restoreIfPending() // lần trước bị giết khi đang tắt loa từ xa thì trả âm lượng
        container.start()
        container.privGate.start()
        com.wds.storage.fs.FsQueue.kick(this) // chép tiếp việc còn dở
    }
}

@Suppress("UNCHECKED_CAST")
class AppViewModelFactory(private val c: AppContainer) : ViewModelProvider.Factory {
    override fun <T : ViewModel> create(modelClass: Class<T>): T = when (modelClass) {
        DevicesViewModel::class.java -> DevicesViewModel(c)
        FilesViewModel::class.java -> FilesViewModel(c)
        TransferViewModel::class.java -> TransferViewModel(c)
        SettingsViewModel::class.java -> SettingsViewModel(c)
        DataViewModel::class.java -> DataViewModel(c)
        PairViewModel::class.java -> PairViewModel(c)
        RemoteControlViewModel::class.java -> RemoteControlViewModel(c)
        RemoteHostViewModel::class.java -> RemoteHostViewModel(c)
        ChatViewModel::class.java -> ChatViewModel(c)
        else -> throw IllegalArgumentException("Unknown ViewModel: ${modelClass.name}")
    } as T
}
