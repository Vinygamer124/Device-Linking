package com.wds.storage.ui.settings

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.ui.res.painterResource
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.Image
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.wds.storage.Loc
import com.wds.storage.R
import com.wds.storage.ui.common.*
import com.wds.storage.ui.theme.DisplayPrefs
import com.wds.storage.ui.theme.Ios
import com.wds.storage.ui.theme.ThemeMode
import com.wds.storage.ui.theme.ThemePrefs
import kotlin.math.abs
import kotlin.math.roundToInt

/** Trang Giao diện kiểu iOS: Sáng/Tối/Tự động, Liquid Glass, chữ, thu phóng, giảm chuyển động. */
@Composable
fun AppearancePage(onClose: () -> Unit) {
    val ctx = LocalContext.current
    val mode by ThemePrefs.state(ctx).collectAsStateWithLifecycle()
    val dark = Ios.colors.dark
    var glassPage by rememberSaveable { mutableStateOf(false) }
    var textPage by rememberSaveable { mutableStateOf(false) }
    var schedulePage by rememberSaveable { mutableStateOf(false) }

    FullPage(Loc.t(R.string.appearance), onClose) {
        SectionLabel(Loc.t(R.string.appearance))
        GlassGroup {
            Row(Modifier.fillMaxWidth().padding(vertical = 16.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
                ThemeCard(Loc.t(R.string.light_2), darkPreview = false, selected = !dark) { ThemePrefs.set(ctx, ThemeMode.LIGHT) }
                ThemeCard(Loc.t(R.string.dark), darkPreview = true, selected = dark) { ThemePrefs.set(ctx, ThemeMode.DARK) }
            }
            GlassDivider(inset = 16.dp)
            GlassRow(title = Loc.t(R.string.appearance_automatic), trailing = {
                WdsSwitch(checked = mode == ThemeMode.SYSTEM, onCheckedChange = { auto ->
                    ThemePrefs.set(ctx, if (auto) ThemeMode.SYSTEM else if (dark) ThemeMode.DARK else ThemeMode.LIGHT)
                })
            })
            // Bật "Tự động" thì bung thêm hàng Tùy chọn như iOS.
            androidx.compose.animation.AnimatedVisibility(visible = mode == ThemeMode.SYSTEM) {
                Column {
                    GlassDivider(inset = 16.dp)
                    GlassRow(
                        title = if (Loc.language() == "vi") "Tùy chọn" else "Options",
                        onClick = { schedulePage = true },
                        trailing = { ValueChevron(autoLabel(Loc.language() == "vi")) },
                    )
                }
            }
        }
        Footnote(Loc.t(R.string.appearance_automatic_hint))

        SectionLabel(Loc.t(R.string.app_icon))
        GlassGroup { AppIconPicker() }
        Footnote(Loc.t(R.string.app_icon_hint))

        GlassGroup {
            val o = GlassConfig.OPACITY
            val value = if (!GlassConfig.ENABLED) (if (Loc.language() == "vi") "Tắt" else "Off") else Loc.t(
                if (o < 0.2f) R.string.glass_value_clear else if (o <= 0.4f) R.string.glass_value_default else R.string.glass_value_tinted,
            )
            GlassRow(title = Loc.t(R.string.liquid_beta), onClick = { glassPage = true }, trailing = { ValueChevron(value) })
        }
        Footnote(Loc.t(R.string.liquid_glass_footnote))

        GlassGroup {
            GlassRow(
                title = Loc.t(R.string.text_size),
                onClick = { textPage = true },
                trailing = { ValueChevron("${(DisplayPrefs.textScale * 100).roundToInt()}%") },
            )
            GlassDivider(inset = 16.dp)
            GlassRow(title = Loc.t(R.string.bold_text), trailing = {
                WdsSwitch(checked = DisplayPrefs.bold, onCheckedChange = { DisplayPrefs.setBold(ctx, it) })
            })
        }

        GlassGroup {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(Loc.t(R.string.display_zoom), style = MaterialTheme.typography.bodyLarge)
                GlassSegmented(
                    options = listOf(Loc.t(R.string.zoom_default), Loc.t(R.string.zoom_larger)),
                    selected = if (DisplayPrefs.zoomed) 1 else 0,
                    onSelect = {
                        if ((it == 1) != DisplayPrefs.zoomed) {
                            DisplayPrefs.setZoomed(ctx, it == 1)
                            ctx.findActivity()?.recreate()
                        }
                    },
                )
            }
        }
        Footnote(Loc.t(R.string.display_zoom_hint))

        SectionLabel(Loc.t(R.string.accessibility_options))
        GlassGroup {
            GlassRow(title = Loc.t(R.string.reduce_motion), trailing = {
                WdsSwitch(checked = DisplayPrefs.reduceMotion, onCheckedChange = { DisplayPrefs.setReduceMotion(ctx, it) })
            })
            GlassDivider(inset = 16.dp)
            GlassRow(title = Loc.t(R.string.more_accessibility), onClick = {
                runCatching { ctx.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
            })
        }
        Footnote(Loc.t(R.string.reduce_motion_hint))
    }

    // Menu Liquid Glass hiện có, giữ nguyên.
    if (glassPage) LiquidGlassPage { glassPage = false }
    if (schedulePage) SchedulePage { schedulePage = false }
    if (textPage) TextSizePage { textPage = false }
}

@Composable
private fun TextSizePage(onClose: () -> Unit) {
    val ctx = LocalContext.current
    val steps = DisplayPrefs.TEXT_STEPS
    val saved = DisplayPrefs.textScale
    var index by remember { mutableFloatStateOf(steps.indices.minBy { abs(steps[it] - saved) }.toFloat()) }
    val picked = steps[index.roundToInt().coerceIn(steps.indices)]

    FullPage(Loc.t(R.string.text_size), onClose) {
        // Xem trước ngay; chỉ áp dụng cả app khi thả tay (phải tạo lại màn hình).
        val density = LocalDensity.current
        val previewSize = 17.sp * (picked / saved)
        GlassGroup {
            Text(
                Loc.t(R.string.text_size_sample),
                Modifier.padding(16.dp),
                fontSize = previewSize,
                lineHeight = previewSize * 1.35f,
            )
        }
        GlassGroup {
            Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("A", fontSize = (13f / density.fontScale).sp)
                GlassSlider(
                    value = index,
                    onValueChange = { index = it.roundToInt().toFloat() },
                    modifier = Modifier.weight(1f).padding(horizontal = 12.dp),
                    valueRange = 0f..(steps.size - 1).toFloat(),
                    onValueChangeFinished = {
                        val next = steps[index.roundToInt().coerceIn(steps.indices)]
                        if (next != DisplayPrefs.textScale) {
                            DisplayPrefs.setTextScale(ctx, next)
                            ctx.findActivity()?.recreate()
                        }
                    },
                )
                Text("A", fontSize = (24f / density.fontScale).sp)
            }
        }
        Footnote(Loc.t(R.string.text_size_hint))
    }
}

@Composable
private fun FullPage(title: String, onClose: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    FullScreenPage(onClose, spacing = 12.dp) { close ->
        Row(verticalAlignment = Alignment.CenterVertically) {
            GlassButton(onClick = close) { Text("‹") }
            Spacer(Modifier.width(16.dp))
            Text(title, style = MaterialTheme.typography.titleLarge)
        }
        content()
    }
}

@Composable
private fun Footnote(text: String) {
    Text(text, Modifier.padding(horizontal = 16.dp), style = MaterialTheme.typography.bodySmall, color = Ios.colors.secondaryLabel)
}

@Composable
private fun ValueChevron(value: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(value, color = Ios.colors.secondaryLabel)
        Icon(Icons.Filled.ChevronRight, contentDescription = null, tint = Ios.colors.tertiaryLabel)
    }
}

@Composable
private fun AppIconPicker() {
    val ctx = LocalContext.current
    var selected by remember { mutableStateOf(AppIcon.current(ctx)) }
    Row(Modifier.fillMaxWidth().padding(vertical = 12.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
        AppIcon.entries.forEach { icon ->
            val on = icon == selected
            Column(
                Modifier.clip(RoundedCornerShape(16.dp)).selectable(selected = on, role = Role.RadioButton) {
                    if (!on) runCatching { AppIcon.set(ctx, icon) }.onSuccess { selected = icon }
                }.padding(8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                // Lớp adaptive icon rộng 108, launcher chỉ hiện 72 ở giữa nên phóng 1,5 lần rồi cắt.
                Box(Modifier.size(60.dp).clip(RoundedCornerShape(14.dp)), contentAlignment = Alignment.Center) {
                    Image(painterResource(icon.background), contentDescription = null, Modifier.requiredSize(90.dp))
                    Image(painterResource(icon.foreground), contentDescription = null, Modifier.requiredSize(90.dp))
                }
                Text(Loc.t(icon.label))
                Box(
                    Modifier.size(22.dp).clip(CircleShape).then(
                        if (on) Modifier.background(Ios.colors.blue)
                        else Modifier.border(BorderStroke(1.5.dp, Ios.colors.tertiaryLabel), CircleShape),
                    ),
                    contentAlignment = Alignment.Center,
                ) {
                    if (on) Icon(Icons.Filled.Check, contentDescription = null, tint = Ios.colors.onAccent, modifier = Modifier.size(16.dp))
                }
            }
        }
    }
}

/** Thẻ xem trước: một điện thoại thu nhỏ (vẽ bằng gradient) kèm nút chọn tròn. */
@Composable
private fun ThemeCard(label: String, darkPreview: Boolean, selected: Boolean, onClick: () -> Unit) {
    val c = Ios.colors
    Column(
        Modifier.clip(RoundedCornerShape(16.dp)).clickable(role = Role.RadioButton, onClick = onClick).padding(8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        val wall = if (darkPreview) listOf(Color(0xFF101B4D), Color(0xFF0B6E78), Color(0xFF05142E))
        else listOf(Color(0xFFBFE9F5), Color(0xFF5CC8D6), Color(0xFF4A7BE0))
        Column(
            Modifier.size(72.dp, 148.dp).clip(RoundedCornerShape(14.dp)).background(Brush.linearGradient(wall)).padding(6.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text("09:41", color = Color.White, style = MaterialTheme.typography.titleMedium, maxLines = 1)
            Spacer(Modifier.height(20.dp))
            repeat(2) {
                Box(Modifier.fillMaxWidth().height(20.dp).clip(RoundedCornerShape(6.dp)).background(Color.White.copy(alpha = 0.3f)))
            }
        }
        Text(label)
        Box(
            Modifier.size(22.dp).clip(CircleShape)
                .then(if (selected) Modifier.background(c.blue) else Modifier.border(BorderStroke(1.5.dp, c.tertiaryLabel), CircleShape)),
            contentAlignment = Alignment.Center,
        ) {
            if (selected) Icon(Icons.Filled.Check, contentDescription = null, tint = c.onAccent, modifier = Modifier.size(16.dp))
        }
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
