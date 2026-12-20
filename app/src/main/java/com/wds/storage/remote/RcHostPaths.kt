package com.wds.storage.remote

import android.os.SystemClock
import com.wds.storage.bt.SecureChannel
import kotlinx.coroutines.channels.Channel
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Per-session state of the controlled device's paths: the Iroh/QUIC main stream plus any number of side links
 * (Bluetooth, and one TCP link per shared network: LAN, USB cable, hotspot, Ethernet).
 * The main stream is always preferred; while it is stalled the video goes over the best live side link
 * (lowest [SecureChannel.priority]), and returns to the main stream once it has been stable for a while.
 */
class RcHostPaths {
    /** Item for the Wi-Fi writer: a unit plus whether it must be booked in the congestion log. */
    class WifiItem(val unit: RcUnit, val counted: Boolean, val epoch: Int)

    /** Small on purpose: if the Wi-Fi writer is blocked the dispatcher must notice at once instead of buffering seconds of video. */
    val wifiQ = Channel<WifiItem>(3)

    /** Every side link that finished its handshake and has not died yet (any order). */
    val links = CopyOnWriteArrayList<SecureChannel>()

    /** Set when the session ends: a link that finishes its handshake afterwards must close itself instead of lingering. */
    @Volatile var closed = false

    /** The side link that currently carries the video; null = the main (Iroh/Wi-Fi) stream does. */
    @Volatile var active: SecureChannel? = null

    val onSide: Boolean get() = active != null

    /** Bumped on every path switch; acks carrying an older epoch are ignored so a switch cannot poison the latency estimate. */
    @Volatile var epoch = 0

    /** Last message of any kind received over the main stream from the controller (it sends something at least every 500 ms). */
    @Volatile var lastWifiRxAt = SystemClock.uptimeMillis()

    @Volatile var wifiGoodSince = 0L

    /** Live side links that delivered something within [freshMs], best (lowest priority number) first. */
    fun fresh(now: Long, freshMs: Long): List<SecureChannel> =
        links.filter { !it.closed && now - it.lastRxAt < freshMs }.sortedBy { it.priority }
}
