package com.wds.storage.ui.common

import android.os.SystemClock
import androidx.compose.foundation.background
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import com.wds.storage.ui.theme.Ios

object GlassConfig {
    /**
     * Blur sống của Haze: đẹp nhưng ghi lại toàn bộ nội dung mỗi khung hình nên vuốt bị giật, và không chạy dưới Android 12.
     * Đặt true nếu muốn thử lại trên máy mạnh (Android 12+).
     */
    const val LIVE_BLUR = false

    private val t0 = SystemClock.uptimeMillis()

    /** Hiệu ứng "vào" của widget chỉ chạy lúc mở màn hình, không chạy lại mỗi lần cuộn tới thẻ. */
    fun allowPop(): Boolean = SystemClock.uptimeMillis() - t0 < 1500
}

/**
 * Kính lỏng không blur: nền mờ đục ~88% (chữ phía sau không còn lộ ra) + vệt sáng cong ở nửa trên
 * + vệt ánh chéo mảnh, vẽ một lần rồi cache theo kích thước nên chi phí khi cuộn gần bằng 0.
 */
fun Modifier.liquidSurface(tint: Color = Color.Unspecified): Modifier = composed {
    val c = Ios.colors
    val base = if (tint != Color.Unspecified) tint.copy(alpha = 0.90f) else c.cardElevated.copy(alpha = 0.88f)
    val hi = Color.White.copy(alpha = if (c.dark) 0.16f else 0.60f)
    val sheen = Color.White.copy(alpha = if (c.dark) 0.10f else 0.35f)
    this.background(base).drawWithCache {
        val top = Brush.verticalGradient(listOf(hi, Color.Transparent), startY = 0f, endY = size.height * 0.6f)
        val diag = Brush.linearGradient(
            listOf(Color.Transparent, sheen, Color.Transparent),
            start = Offset(0f, size.height),
            end = Offset(size.width, 0f),
        )
        onDrawBehind {
            drawRect(top)
            drawRect(diag)
        }
    }
}
