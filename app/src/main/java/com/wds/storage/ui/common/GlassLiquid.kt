package com.wds.storage.ui.common

import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import android.content.Context
import android.os.SystemClock
import androidx.compose.foundation.background
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import com.wds.storage.ui.theme.Ios

object GlassConfig {
    val LIQUID_BETA = true
    val LIVE_BLUR = false

    /** Tiết kiệm hiệu năng: kính chụp nền thưa hơn. */
    var SAVER by mutableStateOf(android.os.Build.VERSION.SDK_INT <= 32)
        private set
    /** Tự đổi màu chữ theo nền (đọc pixel định kỳ). */
    var ADAPT by mutableStateOf(true)
        private set
    /** Cầu giọt nước giữa các phần tử. */
    var LINK by mutableStateOf(true)
        private set

    fun setPerf(ctx: Context, saver: Boolean = SAVER, adapt: Boolean = ADAPT, link: Boolean = LINK) {
        SAVER = saver; ADAPT = adapt; LINK = link
        io.github.liquidglass.LiquidGlassPerf.captureDelayMs = if (saver) 66L else 32L
        ctx.getSharedPreferences("wds_theme", Context.MODE_PRIVATE).edit()
            .putBoolean("glass_saver", saver).putBoolean("glass_adapt", adapt).putBoolean("glass_link", link).apply()
    }

    /** 0 = trong (Clear), 1 = đục (Tinted). */
    var OPACITY by mutableStateOf(0.25f)
        private set

    fun setOpacity(ctx: Context, v: Float) {
        OPACITY = v
        ctx.getSharedPreferences("wds_theme", Context.MODE_PRIVATE).edit().putFloat("glass_opacity", v).apply()
    }

    fun load(ctx: Context) {
        OPACITY = ctx.getSharedPreferences("wds_theme", Context.MODE_PRIVATE).getFloat("glass_opacity", 0.25f)
        val p = ctx.getSharedPreferences("wds_theme", Context.MODE_PRIVATE)
        setPerf(ctx, p.getBoolean("glass_saver", SAVER), p.getBoolean("glass_adapt", true), p.getBoolean("glass_link", true))
    }

    private val t0 = SystemClock.uptimeMillis()

    /** Hiệu ứng "vào" của widget chỉ chạy lúc mở màn hình, không chạy lại mỗi lần cuộn tới thẻ. */
    fun allowPop(): Boolean = SystemClock.uptimeMillis() - t0 < 1500
}

/**
 * Kính lỏng không blur: nền trong mờ đều, chỉ có một lớp sáng rất nhẹ từ mép trên.
 * Độ "kính" đến từ viền phản quang (xem liquidGlass), không dùng vệt ánh chéo.
 */
fun Modifier.liquidSurface(tint: Color = Color.Unspecified): Modifier = composed {
    val c = Ios.colors
    val base = if (tint != Color.Unspecified) tint.copy(alpha = 0.90f)
        else c.cardElevated.copy(alpha = if (c.dark) 0.84f else 0.90f)
    val hi = Color.White.copy(alpha = if (c.dark) 0.07f else 0.35f)
    this.background(base).drawWithCache {
        val top = Brush.verticalGradient(listOf(hi, Color.Transparent), startY = 0f, endY = size.height * 0.45f)
        onDrawBehind { drawRect(top) }
    }
}
