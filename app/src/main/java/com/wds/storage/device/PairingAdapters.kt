package com.wds.storage.device

import com.wds.storage.network.PairChannel
import com.wds.storage.network.PeerClient
import com.wds.storage.network.localIpv4Addresses
import com.wds.storage.rendezvous.PeerDialer
import com.wds.storage.security.TlsIdentity

class AppPairingEnv(
    private val identity: TlsIdentity,
    private val repo: DeviceRepository,
    private val settings: SettingsStore,
) : PairingEnv {
    override val fingerprint get() = identity.fingerprint
    override val deviceId get() = settings.deviceId
    override val deviceName get() = settings.settings.value.deviceName
    override val confirmPairing get() = settings.settings.value.confirmPairing
    override fun lanAddresses() = localIpv4Addresses()
    override fun qrUri(payload: QrPayload) = payload.toUri()
    override fun now() = System.currentTimeMillis()
    override suspend fun addPaired(id: String, name: String, fingerprint: String, host: String?, port: Int) {
        repo.addPaired(id, name, fingerprint, host, port)
    }
}

class AppPairingConnector(private val client: PeerClient, private val dialer: PeerDialer) : PairingConnector {
    override val remoteEnabled get() = dialer.remoteEnabled
    override suspend fun connect(host: String, port: Int, fingerprint: String): PairChannel =
        client.connect(host, port, fingerprint)
    override suspend fun connectRemote(deviceId: String, fingerprint: String): PairChannel =
        dialer.connectRemote(deviceId, fingerprint)
}
