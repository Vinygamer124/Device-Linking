package com.wds.storage.remote

import android.content.Context
import android.os.Build
import android.util.DisplayMetrics
import android.view.WindowManager

/** Kích thước thật của màn hình theo hướng hiện tại (pixel), gồm cả vùng thanh hệ thống. */
fun realScreenSize(ctx: Context): Pair<Int, Int> {
    val wm = ctx.getSystemService(WindowManager::class.java)
    if (Build.VERSION.SDK_INT >= 30) {
        val b = wm.maximumWindowMetrics.bounds
        return Pair(b.width(), b.height())
    }
    val dm = DisplayMetrics()
    @Suppress("DEPRECATION")
    wm.defaultDisplay.getRealMetrics(dm)
    return Pair(dm.widthPixels, dm.heightPixels)
}
