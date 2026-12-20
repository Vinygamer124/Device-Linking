package com.wds.storage.remote

import android.os.SystemClock
import com.wds.storage.bt.BtChannel
import kotlinx.coroutines.channels.Channel

/**
 * Per-session state of the controlled device's two paths: the Iroh/Wi-Fi stream and the optional Bluetooth side link.
 * Wi-Fi is always the preferred path; Bluetooth carries a reduced-quality stream only while Wi-Fi is stalled.
 */
class RcHostPaths {
    /** Item for the Wi-Fi writer: a unit plus whether it must be booked in the congestion log. */
    class WifiItem(val unit: RcUnit, val counted: Boolean, val epoch: Int)

    /** Small on purpose: if the Wi-Fi writer is blocked the dispatcher must notice at once instead of buffering seconds of video. */
    val wifiQ = Channel<WifiItem>(3)

    @Volatile var bt: BtChannel? = null

    /** true = video currently goes over Bluetooth. */
    @Volatile var onBt = false

    /** Bumped on every path switch; acks carrying an older epoch are ignored so a switch cannot poison the latency estimate. */
    @Volatile var epoch = 0

    /** Last message of any kind received over Wi-Fi from the controller (it sends something at least every 500 ms). */
    @Volatile var lastWifiRxAt = SystemClock.uptimeMillis()

    @Volatile var wifiGoodSince = 0L
}
