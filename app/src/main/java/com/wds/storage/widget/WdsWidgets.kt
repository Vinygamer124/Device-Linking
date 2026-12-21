package com.wds.storage.widget

import com.wds.storage.Loc
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.SweepGradient
import android.os.Bundle
import android.view.View
import android.widget.RemoteViews
import com.wds.storage.MainActivity
import com.wds.storage.R
import com.wds.storage.WdsApplication
import com.wds.storage.database.DeviceEntity
import com.wds.storage.ui.common.formatBytes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/**
 * Widget màn hình chính. Hai widget dùng RemoteViews (không thêm thư viện): "Dung lượng" 2x2 và "Thiết bị" 4x2 co giãn.
 * Dữ liệu lấy từ bảng thiết bị; [WdsApplication] gọi [refreshAll] mỗi khi bảng đổi, cộng thêm chu kỳ 30 phút của hệ thống.
 * Bấm vào widget mở app.
 */
object WdsWidgets {

    private val providers = listOf(StorageWidgetProvider::class.java, DevicesWidgetProvider::class.java)

    fun hasWidgets(ctx: Context): Boolean {
        val m = AppWidgetManager.getInstance(ctx)
        return providers.any { m.getAppWidgetIds(ComponentName(ctx, it)).isNotEmpty() }
    }

    /** Dùng trong onUpdate của provider: đọc DB ở nền rồi vẽ lại, giữ receiver sống bằng goAsync. */
    fun updateAsync(ctx: Context, pending: BroadcastReceiver.PendingResult?) {
        val app = ctx.applicationContext as WdsApplication
        app.container.appScope.launch(Dispatchers.IO) {
            try {
                refreshAll(app, app.container.db.deviceDao().observeAll().first())
            } finally {
                pending?.finish()
            }
        }
    }

    fun refreshAll(ctx: Context, devices: List<DeviceEntity>) {
        val m = AppWidgetManager.getInstance(ctx)
        val pool = Pool.of(devices)
        m.getAppWidgetIds(ComponentName(ctx, StorageWidgetProvider::class.java)).forEach { id ->
            m.updateAppWidget(id, storageViews(ctx, pool))
        }
        m.getAppWidgetIds(ComponentName(ctx, DevicesWidgetProvider::class.java)).forEach { id ->
            m.updateAppWidget(id, devicesViews(ctx, devices, pool, maxRows(m, id)))
        }
    }

    // ------------------------------------------------------------------ Dữ liệu

    /** Dung lượng gộp của máy này và các máy đang online (máy offline chỉ có số liệu cũ nên không tính). */
    private class Pool(val total: Long, val free: Long, val online: Int, val remotes: Int) {
        val fraction: Float get() = if (total > 0) ((total - free).coerceAtLeast(0).toFloat() / total).coerceIn(0f, 1f) else 0f

        companion object {
            fun of(devices: List<DeviceEntity>): Pool {
                val counted = devices.filter { (it.isLocal || it.isOnline) && (it.totalBytes ?: 0L) > 0L }
                val remotes = devices.filter { !it.isLocal }
                return Pool(
                    total = counted.sumOf { it.totalBytes ?: 0L },
                    free = counted.sumOf { it.freeBytes ?: 0L },
                    online = remotes.count { it.isOnline },
                    remotes = remotes.size,
                )
            }
        }
    }

    // ------------------------------------------------------------------ Widget "Dung lượng" (2x2)

    private fun storageViews(ctx: Context, pool: Pool): RemoteViews {
        val v = RemoteViews(ctx.packageName, R.layout.widget_storage)
        v.setImageViewBitmap(R.id.ring, ringBitmap(pool.fraction))
        v.setTextViewText(R.id.percent, if (pool.total > 0) "${(pool.fraction * 100).roundToInt()}%" else "—")
        v.setTextViewText(
            R.id.sub,
            if (pool.total > 0) Loc.t(R.string.free_devices_online, formatBytes(pool.free), pool.online, pool.remotes)
            else Loc.t(R.string.no_data_yet_2),
        )
        v.setOnClickPendingIntent(R.id.widget_root, openApp(ctx, 1))
        return v
    }

    /** Vòng tiến độ vẽ sẵn thành ảnh: xanh→xanh dương, chuyển cam→đỏ khi đầy trên 85%. Màu nền vòng là xám mờ nên hợp cả sáng lẫn tối. */
    private fun ringBitmap(fraction: Float): Bitmap {
        val size = 300
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val stroke = size * 0.11f
        val inset = stroke / 2f + 2f
        val box = RectF(inset, inset, size - inset, size - inset)
        val track = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE; strokeWidth = stroke; color = 0x33808080
        }
        c.drawArc(box, 0f, 360f, false, track)
        if (fraction > 0f) {
            val colors = if (fraction >= 0.85f) intArrayOf(0xFFFF9F0A.toInt(), 0xFFFF453A.toInt())
            else intArrayOf(0xFF64D2FF.toInt(), 0xFF0091FF.toInt())
            val arc = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE; strokeWidth = stroke; strokeCap = Paint.Cap.ROUND
                shader = SweepGradient(size / 2f, size / 2f, colors, floatArrayOf(0f, fraction.coerceAtLeast(0.02f)))
            }
            c.save()
            c.rotate(-90f, size / 2f, size / 2f) // bắt đầu từ 12 giờ
            c.drawArc(box, 0f, 360f * fraction, false, arc)
            c.restore()
        }
        return bmp
    }

    // ------------------------------------------------------------------ Widget "Thiết bị" (4x2, co giãn)

    private val rowIds = intArrayOf(R.id.row1, R.id.row2, R.id.row3, R.id.row4)
    private val dotIds = intArrayOf(R.id.dot1, R.id.dot2, R.id.dot3, R.id.dot4)
    private val nameIds = intArrayOf(R.id.name1, R.id.name2, R.id.name3, R.id.name4)
    private val freeIds = intArrayOf(R.id.free1, R.id.free2, R.id.free3, R.id.free4)
    private val batIds = intArrayOf(R.id.bat1, R.id.bat2, R.id.bat3, R.id.bat4)

    /** Số dòng vừa với chiều cao hiện tại của widget (phần đầu + lề ~42dp, mỗi dòng 25dp). */
    private fun maxRows(m: AppWidgetManager, id: Int): Int {
        val h = m.getAppWidgetOptions(id).getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 110)
        return ((h - 42) / 25).coerceIn(1, 4)
    }

    private fun devicesViews(ctx: Context, devices: List<DeviceEntity>, pool: Pool, maxRows: Int): RemoteViews {
        val v = RemoteViews(ctx.packageName, R.layout.widget_devices)
        val sorted = devices.sortedWith(
            compareByDescending<DeviceEntity> { it.isLocal }
                .thenByDescending { it.isOnline }
                .thenBy { it.name.lowercase() },
        )
        val shown = sorted.take(maxRows)
        val hidden = sorted.size - shown.size

        v.setViewVisibility(R.id.empty, if (sorted.isEmpty()) View.VISIBLE else View.GONE)
        v.setTextViewText(
            R.id.summary,
            if (pool.remotes == 0) "" else "${pool.online}/${pool.remotes} online" + if (hidden > 0) " · +$hidden" else "",
        )
        for (i in rowIds.indices) {
            val d = shown.getOrNull(i)
            if (d == null) {
                v.setViewVisibility(rowIds[i], View.GONE)
                continue
            }
            val live = d.isLocal || d.isOnline
            v.setViewVisibility(rowIds[i], View.VISIBLE)
            v.setImageViewResource(dotIds[i], if (live) R.drawable.widget_dot_online else R.drawable.widget_dot_offline)
            v.setTextViewText(nameIds[i], if (d.isLocal) Loc.t(R.string.this_device, d.name) else d.name)
            v.setTextViewText(
                freeIds[i],
                if (live && d.freeBytes != null) Loc.t(R.string.free_3, formatBytes(d.freeBytes)) else "offline",
            )
            v.setTextViewText(
                batIds[i],
                if (live && d.batteryPct >= 0) "${d.batteryPct}%" + if (d.charging) "⚡" else "" else "",
            )
        }
        v.setOnClickPendingIntent(R.id.widget_root, openApp(ctx, 2))
        return v
    }

    private fun openApp(ctx: Context, requestCode: Int): PendingIntent {
        val intent = Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        return PendingIntent.getActivity(ctx, requestCode, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }
}

class StorageWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) =
        WdsWidgets.updateAsync(context, goAsync())
}

class DevicesWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) =
        WdsWidgets.updateAsync(context, goAsync())

    /** Kéo giãn widget thì đổi số dòng hiển thị. */
    override fun onAppWidgetOptionsChanged(context: Context, manager: AppWidgetManager, id: Int, newOptions: Bundle) =
        WdsWidgets.updateAsync(context, goAsync())
}
