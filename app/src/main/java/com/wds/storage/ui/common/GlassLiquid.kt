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
    /**
     * Blur sống của Haze: đẹp nhưng ghi lại toàn bộ nội dung mỗi khung hình nên vuốt bị giật, và không chạy dưới Android 12.
     * Mặc định tắt; bật trong Cài đặt > Giao diện (Android 12+).
     */
    var LIVE_BLUR by mutableStateOf(false)
        private set

    /** Bản beta: kính nổi dựng bằng thư viện liquidglass. */
    var LIQUID_BETA by mutableStateOf(true)
        private set

    fun setLiquidBeta(ctx: Context, on: Boolean) {
        LIQUID_BETA = on
        ctx.getSharedPreferences("wds_theme", Context.MODE_PRIVATE).edit().putBoolean("liquid_beta", on).apply()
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
        LIQUID_BETA = ctx.getSharedPreferences("wds_theme", Context.MODE_PRIVATE).getBoolean("liquid_beta", true)
        LIVE_BLUR = ctx.getSharedPreferences("wds_theme", Context.MODE_PRIVATE).getBoolean("live_blur_v2", false)
    }

    fun setLiveBlur(ctx: Context, on: Boolean) {
        LIVE_BLUR = on
        ctx.getSharedPreferences("wds_theme", Context.MODE_PRIVATE).edit().putBoolean("live_blur_v2", on).apply()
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
