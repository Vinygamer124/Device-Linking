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
    /** Người dùng tắt hẳn Liquid Glass để đỡ giật: chỉ còn làm mờ đơn giản, đàn hồi giữ nguyên. */
    var ENABLED by mutableStateOf(true)
        private set
    val LIQUID_BETA: Boolean get() = ENABLED

    fun setEnabled(ctx: Context, on: Boolean) {
        ENABLED = on
        ctx.getSharedPreferences("wds_theme", Context.MODE_PRIVATE).edit().putBoolean("glass_enabled", on).apply()
    }
    val LIVE_BLUR = false

    /** Tiết kiệm hiệu năng: kính chụp nền thưa hơn. */
    var SAVER by mutableStateOf(android.os.Build.VERSION.SDK_INT <= 32)
        private set
    /** Tự đổi màu chữ theo nền (đọc pixel định kỳ). */
    var ADAPT by mutableStateOf(true)
        private set
    /** Khoảng cách hai mảnh kính bắt đầu dính nhau (dp). */
    var MERGE by mutableStateOf(16f)
        private set
    var BLUR by mutableStateOf(0.5f)
        private set
    var ELASTIC by mutableStateOf(1f)
        private set
    var SHINE by mutableStateOf(0.5f)
        private set

    fun setAdvanced(ctx: Context, merge: Float = MERGE, blur: Float = BLUR, elastic: Float = ELASTIC, shine: Float = SHINE) {
        MERGE = merge; BLUR = blur; ELASTIC = elastic; SHINE = shine
        io.github.liquidglass.LiquidGlassPerf.mergeDp = merge
        ctx.getSharedPreferences("wds_theme", Context.MODE_PRIVATE).edit()
            .putFloat("glass_merge", merge).putFloat("glass_blur", blur)
            .putFloat("glass_elastic", elastic).putFloat("glass_shine", shine).apply()
    }

    fun setPerf(ctx: Context, saver: Boolean = SAVER, adapt: Boolean = ADAPT) {
        SAVER = saver; ADAPT = adapt
        io.github.liquidglass.LiquidGlassPerf.captureDelayMs = if (saver) 66L else 32L
        ctx.getSharedPreferences("wds_theme", Context.MODE_PRIVATE).edit()
            .putBoolean("glass_saver", saver).putBoolean("glass_adapt", adapt).apply()
    }

    /** 0 = trong (Clear), 1 = đục (Tinted). */
    var OPACITY by mutableStateOf(0.25f)
        private set

    fun setOpacity(ctx: Context, v: Float) {
        OPACITY = v
        ctx.getSharedPreferences("wds_theme", Context.MODE_PRIVATE).edit().putFloat("glass_opacity", v).apply()
    }

    fun load(ctx: Context) {
        ENABLED = ctx.getSharedPreferences("wds_theme", Context.MODE_PRIVATE).getBoolean("glass_enabled", true)
        OPACITY = ctx.getSharedPreferences("wds_theme", Context.MODE_PRIVATE).getFloat("glass_opacity", 0.25f)
        val p = ctx.getSharedPreferences("wds_theme", Context.MODE_PRIVATE)
        setPerf(ctx, p.getBoolean("glass_saver", SAVER), p.getBoolean("glass_adapt", true))
        setAdvanced(ctx, p.getFloat("glass_merge", 16f), p.getFloat("glass_blur", 0.5f), p.getFloat("glass_elastic", 1f), p.getFloat("glass_shine", 0.5f))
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
