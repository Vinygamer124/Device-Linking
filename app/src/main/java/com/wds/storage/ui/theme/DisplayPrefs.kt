package com.wds.storage.ui.theme

import android.content.Context
import android.content.res.Configuration
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.snap
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlin.math.roundToInt

/**
 * Tuỳ chọn hiển thị: cỡ chữ, chữ đậm, thu phóng màn hình, giảm chuyển động (SharedPreferences "wds_theme").
 * Cỡ chữ và thu phóng đi vào Configuration của Activity (attachBaseContext) nên áp dụng cho cả hộp thoại và menu;
 * đổi hai giá trị này thì phải gọi Activity.recreate().
 */
object DisplayPrefs {
    private const val FILE = "wds_theme"

    /** Các nấc của thanh Cỡ chữ (hệ số nhân với cỡ chữ của hệ thống). */
    val TEXT_STEPS = listOf(0.85f, 0.9f, 0.95f, 1f, 1.1f, 1.2f, 1.3f)
    const val ZOOM_LARGE = 1.1f

    var textScale by mutableFloatStateOf(1f)
        private set
    var bold by mutableStateOf(false)
        private set
    var zoomed by mutableStateOf(false)
        private set
    var reduceMotion by mutableStateOf(false)
        private set

    private fun prefs(ctx: Context) = ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    fun load(ctx: Context) {
        val p = prefs(ctx)
        textScale = p.getFloat("text_scale", 1f)
        bold = p.getBoolean("bold_text", false)
        zoomed = p.getBoolean("display_zoom", false)
        reduceMotion = p.getBoolean("reduce_motion", false)
    }

    fun setTextScale(ctx: Context, v: Float) {
        textScale = v
        prefs(ctx).edit().putFloat("text_scale", v).apply()
    }

    fun setBold(ctx: Context, v: Boolean) {
        bold = v
        prefs(ctx).edit().putBoolean("bold_text", v).apply()
    }

    fun setZoomed(ctx: Context, v: Boolean) {
        zoomed = v
        prefs(ctx).edit().putBoolean("display_zoom", v).apply()
    }

    fun setReduceMotion(ctx: Context, v: Boolean) {
        reduceMotion = v
        prefs(ctx).edit().putBoolean("reduce_motion", v).apply()
    }

    /** Phần Configuration cần ghi đè so với hệ thống; null nếu đang dùng mặc định. */
    fun overrideFor(base: Context): Configuration? {
        load(base)
        if (textScale == 1f && !zoomed) return null
        val system = base.resources.configuration
        return Configuration().apply {
            fontScale = system.fontScale * textScale
            if (zoomed) {
                densityDpi = (system.densityDpi * ZOOM_LARGE).roundToInt()
                // dp to hơn thì màn hình chứa ít dp hơn. Không chia lại thì hộp thoại rộng/cao quá màn hình.
                val scale = system.densityDpi.toFloat() / densityDpi
                screenWidthDp = (system.screenWidthDp * scale).toInt()
                screenHeightDp = (system.screenHeightDp * scale).toInt()
                smallestScreenWidthDp = (system.smallestScreenWidthDp * scale).toInt()
            }
        }
    }
}

/** Spec cho chuyển động dịch chuyển/nảy: bật Giảm chuyển động thì nhảy thẳng tới đích. */
fun <T> motion(spec: FiniteAnimationSpec<T>): FiniteAnimationSpec<T> =
    if (DisplayPrefs.reduceMotion) snap() else spec
