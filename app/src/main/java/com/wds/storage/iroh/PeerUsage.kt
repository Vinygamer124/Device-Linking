package com.wds.storage.iroh

import java.util.concurrent.ConcurrentHashMap

/** Đếm byte đã trao đổi qua app với từng máy (khoá = EndpointId). */
object PeerUsage {
    data class Total(val down: Long, val up: Long, val last: Long)

    val totals = ConcurrentHashMap<String, Total>()

    fun add(peer: String, down: Long, up: Long) {
        val now = System.currentTimeMillis()
        totals.merge(peer.lowercase(), Total(down, up, now)) { a, b -> Total(a.down + b.down, a.up + b.up, now) }
    }
}
