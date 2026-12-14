package com.wds.storage.ui.common

import com.wds.storage.R
import com.wds.storage.Loc
import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.luminance
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** Hãng thiết bị (Samsung, Xiaomi…) kèm màu nhận diện. */
data class Brand(val name: String, val color: Color)

private val UNKNOWN: Brand get() = Brand(Loc.t(R.string.other), Color(0xFF78909C))

private val BRANDS: List<Pair<Brand, Regex>> = listOf(
    Brand("Samsung", Color(0xFF1428A0)) to Regex("samsung|galaxy|\\bsm-[a-z0-9]"),
    Brand("Xiaomi", Color(0xFFFF6900)) to Regex("xiaomi|redmi|\\bpoco\\b|\\bmi \\w"),
    Brand("Apple", Color(0xFF424242)) to Regex("iphone|ipad|apple"),
    Brand("Google", Color(0xFF1A73E8)) to Regex("pixel|google"),
    Brand("realme", Color(0xFFF2C500)) to Regex("realme|\\brmx\\d"),
    Brand("OPPO", Color(0xFF1D8A5B)) to Regex("oppo|\\bcph\\d|\\breno\\b"),
    Brand("vivo", Color(0xFF415FFF)) to Regex("vivo|\\bv\\d{4}"),
    Brand("OnePlus", Color(0xFFEB0028)) to Regex("oneplus|one plus"),
    Brand("Honor", Color(0xFF00A0E9)) to Regex("honor"),
    Brand("Huawei", Color(0xFFCF0A2C)) to Regex("huawei"),
    Brand("Sony", Color(0xFF212121)) to Regex("sony|xperia"),
    Brand("Motorola", Color(0xFF5C6BC0)) to Regex("motorola|\\bmoto\\b"),
    Brand("Nokia", Color(0xFF005AFF)) to Regex("nokia|hmd"),
    Brand("ASUS", Color(0xFF00539B)) to Regex("asus|rog phone|zenfone"),
    Brand("Lenovo", Color(0xFFE2231A)) to Regex("lenovo"),
    Brand("Tecno", Color(0xFF0072CE)) to Regex("tecno|infinix|itel"),
    Brand("VinSmart", Color(0xFF00A651)) to Regex("vsmart|vinsmart"),
)

/**
 * App chỉ lưu tên máy (mặc định là Build.MODEL), không lưu hãng, nên đoán hãng từ tên.
 * Máy này thì dùng thêm Build.MANUFACTURER cho chính xác.
 */
fun brandOf(deviceName: String, isLocal: Boolean): Brand {
    val text = (if (isLocal) "${Build.MANUFACTURER} $deviceName" else deviceName).lowercase()
    BRANDS.firstOrNull { it.second.containsMatchIn(text) }?.let { return it.first }
    if (isLocal && Build.MANUFACTURER.isNotBlank()) {
        return Brand(Build.MANUFACTURER.replaceFirstChar { it.uppercase() }, UNKNOWN.color)
    }
    return UNKNOWN
}

/** Biểu tượng hãng kiểu icon app iOS: ô bo tròn nền màu hãng, chữ cái đầu. */
@Composable
fun BrandAvatar(brand: Brand, size: Dp = 40.dp, modifier: Modifier = Modifier) {
    val shape = RoundedCornerShape(size * 0.28f)
    val light = brand.color.luminance() > 0.6f
    Box(
        modifier.size(size).clip(shape).background(brand.color),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            brand.name.take(1).uppercase(),
            color = if (light) Color(0xFF1C1C1E) else Color.White,
            fontWeight = FontWeight.SemiBold,
            style = MaterialTheme.typography.titleMedium,
        )
    }
}

/** Chấm trạng thái: xanh lá = online, vòng xám rỗng = offline. */
@Composable
fun StatusDot(online: Boolean, modifier: Modifier = Modifier) {
    val p = rememberGlassPalette()
    Box(
        modifier.size(8.dp).clip(CircleShape)
            .let { if (online) it.background(p.green) else it.border(1.5.dp, p.inkSoft, CircleShape) },
    )
}
