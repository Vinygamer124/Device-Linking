package com.wds.storage.device

import android.net.Uri
import com.wds.storage.security.Crypto

/** Nội dung mã QR ghép nối: wds://pair?v=1&id=..&n=..&h=ip1,ip2&p=port&fp=..&s=.. */
data class QrPayload(
    val deviceId: String,
    val name: String,
    val hosts: List<String>,
    val port: Int,
    val fingerprint: String,
    val secret: ByteArray,
) {
    fun toUri(): String = Uri.Builder()
        .scheme("wds").authority("pair")
        .appendQueryParameter("v", "1")
        .appendQueryParameter("id", deviceId)
        .appendQueryParameter("n", name)
        .appendQueryParameter("h", hosts.joinToString(","))
        .appendQueryParameter("p", port.toString())
        .appendQueryParameter("fp", fingerprint)
        .appendQueryParameter("s", Crypto.b64(secret))
        .build().toString()

    companion object {
        private val HEX64 = Regex("^[0-9a-f]{64}$")

        fun parse(raw: String): QrPayload? = runCatching {
            val u = Uri.parse(raw.trim())
            if (u.scheme != "wds" || u.host != "pair" || u.getQueryParameter("v") != "1") return null
            val fp = u.getQueryParameter("fp") ?: return null
            if (!HEX64.matches(fp)) return null
            val hosts = u.getQueryParameter("h")?.split(",")?.filter { it.isNotBlank() }.orEmpty()
            val port = u.getQueryParameter("p")?.toIntOrNull() ?: return null
            val secret = Crypto.unb64(u.getQueryParameter("s") ?: return null)
            if (hosts.isEmpty() || port !in 1..65535 || secret.size != 16) return null
            QrPayload(
                deviceId = u.getQueryParameter("id") ?: return null,
                name = u.getQueryParameter("n").orEmpty(),
                hosts = hosts, port = port, fingerprint = fp, secret = secret,
            )
        }.getOrNull()
    }
}
