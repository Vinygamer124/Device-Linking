package com.wds.storage.device

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.os.Handler
import android.os.Looper
import androidx.core.content.ContextCompat
import com.wds.storage.Loc
import com.wds.storage.R
import com.wds.storage.security.OwnerAlerts

/** "Tìm điện thoại": reo to theo âm lượng báo thức (kể cả khi im lặng) tới khi bấm Dừng hoặc hết 30 giây. */
object Ringer {
    private const val CHANNEL = "wds_find"
    private const val ID = 7700
    private const val STOP = "com.wds.storage.STOP_RING"
    private const val MAX_MS = 30_000L
    private val main = Handler(Looper.getMainLooper())
    private var player: MediaPlayer? = null
    private var oldVolume = 0
    private var receiver: BroadcastReceiver? = null
    private var app: Context? = null
    private val timeout = Runnable { stop() }

    /** false nếu thông báo bị tắt: khi đó không reo vì chủ máy không có nút Dừng. */
    fun start(context: Context, from: String): Boolean {
        val c = context.applicationContext
        val nm = c.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, Loc.t(R.string.ring_title), NotificationManager.IMPORTANCE_HIGH))
        if (!OwnerAlerts.canNotify(c, CHANNEL)) return false
        main.post { play(c, from) }
        return true
    }

    private fun play(c: Context, from: String) {
        stop()
        app = c
        val audio = c.getSystemService(AudioManager::class.java)
        oldVolume = audio.getStreamVolume(AudioManager.STREAM_ALARM)
        runCatching { audio.setStreamVolume(AudioManager.STREAM_ALARM, audio.getStreamMaxVolume(AudioManager.STREAM_ALARM), 0) }
        player = runCatching {
            MediaPlayer().apply {
                setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).build())
                setDataSource(c, RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM) ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE))
                isLooping = true
                prepare()
                start()
            }
        }.getOrNull()
        val r = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) = stop()
        }
        ContextCompat.registerReceiver(c, r, IntentFilter(STOP), ContextCompat.RECEIVER_NOT_EXPORTED)
        receiver = r
        val off = PendingIntent.getBroadcast(c, ID, Intent(STOP).setPackage(c.packageName), PendingIntent.FLAG_IMMUTABLE)
        val n = Notification.Builder(c, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setContentTitle(Loc.t(R.string.ring_title))
            .setContentText(Loc.t(R.string.ring_from, from))
            .setContentIntent(off)
            .setDeleteIntent(off)
            .addAction(Notification.Action.Builder(null, Loc.t(R.string.ring_stop), off).build())
            .build()
        c.getSystemService(NotificationManager::class.java).notify(ID, n)
        main.postDelayed(timeout, MAX_MS)
    }

    private fun stop() {
        val c = app ?: return
        app = null
        main.removeCallbacks(timeout)
        runCatching { player?.release() }
        player = null
        runCatching { c.getSystemService(AudioManager::class.java).setStreamVolume(AudioManager.STREAM_ALARM, oldVolume, 0) }
        receiver?.let { runCatching { c.unregisterReceiver(it) } }
        receiver = null
        c.getSystemService(NotificationManager::class.java).cancel(ID)
    }
}
