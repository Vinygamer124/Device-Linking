package com.wds.storage.ui.theme

import com.wds.storage.ui.common.GlassConfig
import androidx.compose.runtime.remember
import androidx.annotation.StringRes
import com.wds.storage.Loc
import android.app.Activity
import android.content.Context
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LocalRippleConfiguration
import androidx.compose.material3.Surface
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.wds.storage.R

/**
 * Bảng màu hệ thống của iOS (System Colors + Grouped Background), có cả bản sáng và bản tối.
 * Nền tối KHÔNG phải một mảng đen: nền 000000, thẻ 1C1C1E, thẻ nổi 2C2C2E, vạch ngăn 38383A,
 * kèm màu nhấn sáng hơn (0A84FF, 30D158...) đúng như iOS.
 */
@Immutable
class IosColors(
    val dark: Boolean,
    val background: Color,        // systemGroupedBackground
    val card: Color,              // secondarySystemGroupedBackground
    val cardElevated: Color,      // tertiarySystemGroupedBackground / popover
    val fill: Color,              // systemFill: track, ô icon, chip chưa chọn
    val separator: Color,
    val label: Color,
    val secondaryLabel: Color,
    val tertiaryLabel: Color,
    val blue: Color,
    val green: Color,
    val orange: Color,
    val red: Color,
    val purple: Color,
    val teal: Color,
    val pink: Color,
    val indigo: Color,
    val yellow: Color,
    // Vật liệu kính (Liquid Glass) và màu ngữ nghĩa dùng chung, để màn hình không phải ghi màu cứng.
    val onAccent: Color,          // chữ/icon đặt trên nền màu nhấn đặc
    val glassTint: Color,         // lớp phủ của kính trên phần blur
    val glassFallback: Color,     // nền khi không blur được (API < 31 hoặc hộp thoại): alpha 0.85
    val glassSelected: Color,     // viên thuốc sáng quanh mục tab đang chọn
    val glassEdgeHi: Color,       // viền sáng ở mép trên/trái
    val glassEdgeLo: Color,       // viền mờ ở mép dưới/phải
    val shadow: Color,
    val onMedia: Color,           // icon/chữ nằm trên ảnh, video, trình xem (nền luôn tối)
    val mediaScrim: Color,        // lớp tối mờ đặt trên ảnh để icon nổi lên
    val mediaBackdrop: Color,     // nền trình xem ảnh/video và vùng video điều khiển từ xa
    val segmentThumb: Color,      // nút trượt của segmented control
)

private val LightIos = IosColors(
    dark = false,
    background = Color(0xFFF2F2F7),
    card = Color(0xFFFFFFFF),
    cardElevated = Color(0xFFFFFFFF),
    fill = Color(0xFFE9E9EB),
    separator = Color(0xFFD1D1D6),
    label = Color(0xFF000000),
    // 68686A: tối hơn iOS (8A8A8E) để chữ phụ đạt 4.5:1 trên cả thẻ trắng lẫn nền F2F2F7 (WCAG AA).
    secondaryLabel = Color(0xFF68686A),
    tertiaryLabel = Color(0xFF8E8E93),
    blue = Color(0xFF0088FF),
    green = Color(0xFF34C759),
    orange = Color(0xFFFF8D28),
    red = Color(0xFFFF383C),
    purple = Color(0xFFCB30E0),
    teal = Color(0xFF00C3D0),
    pink = Color(0xFFFF2D55),
    indigo = Color(0xFF6155F5),
    yellow = Color(0xFFFFCC00),
    onAccent = Color(0xFFFFFFFF),
    glassTint = Color(0xD1FFFFFF),
    glassFallback = Color(0xD9FFFFFF),
    glassSelected = Color(0x12000000),
    glassEdgeHi = Color(0xF2FFFFFF),
    glassEdgeLo = Color(0x12000000),
    shadow = Color(0xFF000000),
    onMedia = Color(0xFFFFFFFF),
    mediaScrim = Color(0x59000000),
    mediaBackdrop = Color(0xFF000000),
    segmentThumb = Color(0xFFFFFFFF),
)

private val DarkIos = IosColors(
    dark = true,
    background = Color(0xFF000000),
    card = Color(0xFF1C1C1E),
    cardElevated = Color(0xFF2C2C2E),
    fill = Color(0xFF3A3A3C),
    separator = Color(0xFF38383A),
    label = Color(0xFFFFFFFF),
    secondaryLabel = Color(0xFF98989F),
    tertiaryLabel = Color(0xFF8E8E93),
    blue = Color(0xFF0091FF),
    green = Color(0xFF30D158),
    orange = Color(0xFFFF9230),
    red = Color(0xFFFF4245),
    purple = Color(0xFFDB34F2),
    teal = Color(0xFF00D2E0),
    pink = Color(0xFFFF375F),
    indigo = Color(0xFF6D7CFF),
    yellow = Color(0xFFFFD600),
    onAccent = Color(0xFFFFFFFF),
    glassTint = Color(0xB31C1C1E),
    glassFallback = Color(0xD92C2C2E),
    glassSelected = Color(0x2EFFFFFF),
    glassEdgeHi = Color(0x66FFFFFF),
    glassEdgeLo = Color(0x14FFFFFF),
    shadow = Color(0xFF000000),
    onMedia = Color(0xFFFFFFFF),
    mediaScrim = Color(0x73000000),
    mediaBackdrop = Color(0xFF000000),
    segmentThumb = Color(0xFF636366),
)

val LocalIosColors = staticCompositionLocalOf { LightIos }

/** Truy cập nhanh: `Ios.colors.blue`... */
object Ios {
    val colors: IosColors
        @Composable @ReadOnlyComposable get() = LocalIosColors.current
}

private fun scheme(c: IosColors): ColorScheme {
    val tintBg = c.blue.copy(alpha = if (c.dark) 0.22f else 0.14f)
    val base = if (c.dark) darkColorScheme() else lightColorScheme()
    return base.copy(
        primary = c.blue,
        onPrimary = c.onAccent,
        primaryContainer = tintBg,
        onPrimaryContainer = c.blue,
        secondary = c.secondaryLabel,
        onSecondary = c.onAccent,
        secondaryContainer = tintBg,
        onSecondaryContainer = c.blue,
        tertiary = c.green,
        onTertiary = c.onAccent,
        background = c.background,
        onBackground = c.label,
        surface = c.background,
        onSurface = c.label,
        surfaceVariant = c.fill,
        onSurfaceVariant = c.secondaryLabel,
        surfaceTint = Color.Transparent,
        surfaceContainerLowest = c.background,
        surfaceContainerLow = c.card,
        surfaceContainer = c.cardElevated,
        surfaceContainerHigh = c.cardElevated,
        surfaceContainerHighest = c.card,
        outline = c.separator,
        outlineVariant = c.separator,
        error = c.red,
        onError = c.onAccent,
        errorContainer = c.red.copy(alpha = 0.16f),
        onErrorContainer = c.red,
    )
}

/** SF Pro Display (font biến thiên 400–700), đã có đủ chữ tiếng Việt. */
@OptIn(ExperimentalTextApi::class)
val SfProDisplay = FontFamily(
    Font(R.font.sf_pro_display, FontWeight.Normal, variationSettings = FontVariation.Settings(FontVariation.weight(400))),
    Font(R.font.sf_pro_display, FontWeight.Medium, variationSettings = FontVariation.Settings(FontVariation.weight(500))),
    Font(R.font.sf_pro_display, FontWeight.SemiBold, variationSettings = FontVariation.Settings(FontVariation.weight(600))),
    Font(R.font.sf_pro_display, FontWeight.Bold, variationSettings = FontVariation.Settings(FontVariation.weight(700))),
)

/** Chữ đậm: đẩy mọi độ đậm lên một bậc, kể cả chỗ tự đặt fontWeight. */
@OptIn(ExperimentalTextApi::class)
private val SfProDisplayBold = FontFamily(
    Font(R.font.sf_pro_display, FontWeight.Normal, variationSettings = FontVariation.Settings(FontVariation.weight(560))),
    Font(R.font.sf_pro_display, FontWeight.Medium, variationSettings = FontVariation.Settings(FontVariation.weight(620))),
    Font(R.font.sf_pro_display, FontWeight.SemiBold, variationSettings = FontVariation.Settings(FontVariation.weight(700))),
    Font(R.font.sf_pro_display, FontWeight.Bold, variationSettings = FontVariation.Settings(FontVariation.weight(700))),
)

private fun ts(size: Int, line: Int, weight: FontWeight, tracking: Double = 0.0) = TextStyle(
    fontFamily = SfProDisplay,
    fontWeight = weight,
    fontSize = size.sp,
    lineHeight = line.sp,
    letterSpacing = tracking.sp,
)

/** Thang chữ theo Dynamic Type của iOS (Large Title 34, Title 28/22/20, Headline 17, Body 17, ... Caption 11). */
private fun iosTypography(family: FontFamily) = Typography(
    displayLarge = ts(57, 64, FontWeight.Bold, -0.4).copy(fontFamily = family),
    displayMedium = ts(45, 52, FontWeight.Bold, -0.3).copy(fontFamily = family),
    displaySmall = ts(36, 44, FontWeight.Bold, 0.3).copy(fontFamily = family),
    headlineLarge = ts(34, 41, FontWeight.Bold, 0.4).copy(fontFamily = family),      // Large Title
    headlineMedium = ts(28, 34, FontWeight.Bold, 0.4).copy(fontFamily = family),     // Title 1
    headlineSmall = ts(22, 28, FontWeight.Bold, 0.35).copy(fontFamily = family),     // Title 2
    titleLarge = ts(20, 25, FontWeight.SemiBold, 0.38).copy(fontFamily = family),    // Title 3
    titleMedium = ts(17, 22, FontWeight.SemiBold, -0.4).copy(fontFamily = family),   // Headline
    titleSmall = ts(15, 20, FontWeight.SemiBold, -0.24).copy(fontFamily = family),   // Subhead semibold
    bodyLarge = ts(17, 22, FontWeight.Normal, -0.4).copy(fontFamily = family),       // Body
    bodyMedium = ts(15, 20, FontWeight.Normal, -0.24).copy(fontFamily = family),     // Subhead
    bodySmall = ts(13, 18, FontWeight.Normal, -0.08).copy(fontFamily = family),      // Footnote
    labelLarge = ts(15, 20, FontWeight.Medium, -0.24).copy(fontFamily = family),
    labelMedium = ts(12, 16, FontWeight.Medium, 0.0).copy(fontFamily = family),      // Caption 1
    labelSmall = ts(11, 13, FontWeight.Medium, 0.06).copy(fontFamily = family),      // Caption 2
)

private val IosShapes = Shapes(
    extraSmall = RoundedCornerShape(12.dp),
    small = RoundedCornerShape(14.dp),
    medium = RoundedCornerShape(22.dp),
    large = RoundedCornerShape(26.dp),
    extraLarge = RoundedCornerShape(34.dp), // hộp thoại, bottom sheet
)

/** Chọn giao diện của app: theo hệ thống, luôn sáng hoặc luôn tối. */
enum class ThemeMode(@StringRes val labelRes: Int) {
    SYSTEM(R.string.system),
    LIGHT(R.string.light_2),
    DARK(R.string.dark);

    val label: String get() = Loc.t(labelRes)
}

/** Lưu lựa chọn giao diện (SharedPreferences "wds_theme"); mọi Activity cùng đọc một luồng nên đổi là áp dụng ngay. */
object ThemePrefs {
    private const val FILE = "wds_theme"
    private const val KEY = "mode"
    private var flow: MutableStateFlow<ThemeMode>? = null

    private fun read(ctx: Context): ThemeMode {
        val name = ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE).getString(KEY, null)
        return ThemeMode.entries.firstOrNull { it.name == name } ?: ThemeMode.SYSTEM
    }

    fun state(ctx: Context): StateFlow<ThemeMode> = synchronized(this) {
        flow ?: MutableStateFlow(read(ctx.applicationContext)).also { flow = it }
    }

    fun set(ctx: Context, mode: ThemeMode) {
        val app = ctx.applicationContext
        app.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().putString(KEY, mode.name).apply()
        synchronized(this) {
            val f = flow
            if (f == null) flow = MutableStateFlow(mode) else f.value = mode
        }
    }
}

/** Tỉ lệ tương phản WCAG giữa hai màu đặc (không tính alpha). */
fun Color.contrastWith(other: Color): Float {
    val a = luminance()
    val b = other.luminance()
    return (maxOf(a, b) + 0.05f) / (minOf(a, b) + 0.05f)
}

/** Nhích màu này về phía đen (nền sáng) hoặc trắng (nền tối) cho tới khi đủ [min]:1 so với [bg]. */
fun Color.ensureContrast(bg: Color, min: Float = 4.5f): Color {
    val toward = if (bg.luminance() > 0.5f) Color.Black else Color.White
    var c = this
    var i = 0
    while (c.contrastWith(bg) < min && i < 20) {
        i++
        c = lerp(this, toward, i * 0.05f)
    }
    return c
}

private fun lerpIos(a: IosColors, b: IosColors, t: Float) = IosColors(
    dark = t > 0.5f,
    background = androidx.compose.ui.graphics.lerp(a.background, b.background, t),
    card = androidx.compose.ui.graphics.lerp(a.card, b.card, t),
    cardElevated = androidx.compose.ui.graphics.lerp(a.cardElevated, b.cardElevated, t),
    fill = androidx.compose.ui.graphics.lerp(a.fill, b.fill, t),
    separator = androidx.compose.ui.graphics.lerp(a.separator, b.separator, t),
    label = androidx.compose.ui.graphics.lerp(a.label, b.label, t),
    secondaryLabel = androidx.compose.ui.graphics.lerp(a.secondaryLabel, b.secondaryLabel, t),
    tertiaryLabel = androidx.compose.ui.graphics.lerp(a.tertiaryLabel, b.tertiaryLabel, t),
    blue = androidx.compose.ui.graphics.lerp(a.blue, b.blue, t),
    green = androidx.compose.ui.graphics.lerp(a.green, b.green, t),
    orange = androidx.compose.ui.graphics.lerp(a.orange, b.orange, t),
    red = androidx.compose.ui.graphics.lerp(a.red, b.red, t),
    purple = androidx.compose.ui.graphics.lerp(a.purple, b.purple, t),
    teal = androidx.compose.ui.graphics.lerp(a.teal, b.teal, t),
    pink = androidx.compose.ui.graphics.lerp(a.pink, b.pink, t),
    indigo = androidx.compose.ui.graphics.lerp(a.indigo, b.indigo, t),
    yellow = androidx.compose.ui.graphics.lerp(a.yellow, b.yellow, t),
    onAccent = androidx.compose.ui.graphics.lerp(a.onAccent, b.onAccent, t),
    glassTint = androidx.compose.ui.graphics.lerp(a.glassTint, b.glassTint, t),
    glassFallback = androidx.compose.ui.graphics.lerp(a.glassFallback, b.glassFallback, t),
    glassSelected = androidx.compose.ui.graphics.lerp(a.glassSelected, b.glassSelected, t),
    glassEdgeHi = androidx.compose.ui.graphics.lerp(a.glassEdgeHi, b.glassEdgeHi, t),
    glassEdgeLo = androidx.compose.ui.graphics.lerp(a.glassEdgeLo, b.glassEdgeLo, t),
    shadow = androidx.compose.ui.graphics.lerp(a.shadow, b.shadow, t),
    onMedia = androidx.compose.ui.graphics.lerp(a.onMedia, b.onMedia, t),
    mediaScrim = androidx.compose.ui.graphics.lerp(a.mediaScrim, b.mediaScrim, t),
    mediaBackdrop = androidx.compose.ui.graphics.lerp(a.mediaBackdrop, b.mediaBackdrop, t),
    segmentThumb = androidx.compose.ui.graphics.lerp(a.segmentThumb, b.segmentThumb, t),
)

/**
 * [forceDark] chỉ dùng cho @Preview; bình thường theo lựa chọn trong Cài đặt (Hệ thống / Sáng / Tối).
 * Gốc của cây là một Surface đặt contentColor = label, nên Text/Icon không ghi màu sẽ không còn rơi về
 * màu đen mặc định (nguyên nhân chữ trùng nền ở dark mode). Cả 4 Activity đều đi qua hàm này.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WdsTheme(forceDark: Boolean? = null, content: @Composable () -> Unit) {
    val ctx = LocalContext.current
    val mode = if (forceDark == null) ThemePrefs.state(ctx).collectAsState().value else ThemeMode.SYSTEM
    val dark = forceDark ?: when (mode) {
        ThemeMode.SYSTEM -> rememberAutoDark()
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }
    // Chuyển sáng/tối: pha màu dần thay vì đổi phụt một cái.
    val t by androidx.compose.animation.core.animateFloatAsState(
        if (dark) 1f else 0f,
        if (DisplayPrefs.reduceMotion) androidx.compose.animation.core.snap()
        else androidx.compose.animation.core.tween(420, easing = androidx.compose.animation.core.FastOutSlowInEasing),
        label = "theme",
    )
    val ios = when (t) { 0f -> LightIos; 1f -> DarkIos; else -> lerpIos(LightIos, DarkIos, t) }
    remember(ctx) { GlassConfig.load(ctx) }
    remember(ctx) { DisplayPrefs.load(ctx) }
    val bold = DisplayPrefs.bold
    val typography = remember(bold) { iosTypography(if (bold) SfProDisplayBold else SfProDisplay) }

    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as? Activity)?.window ?: return@SideEffect
            val controller = WindowCompat.getInsetsController(window, view)
            controller.isAppearanceLightStatusBars = !dark
            controller.isAppearanceLightNavigationBars = !dark
        }
    }

    CompositionLocalProvider(
        LocalIosColors provides ios,
        LocalRippleConfiguration provides null, // không ripple kiểu Material
    ) {
        MaterialTheme(
            colorScheme = scheme(ios),
            typography = typography,
            shapes = IosShapes,
        ) {
            Surface(Modifier.fillMaxSize(), color = ios.background, contentColor = ios.label, content = content)
        }
    }
}
