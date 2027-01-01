package ps.mgtik.hotspot.ui.screens

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.Surface
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import ps.mgtik.hotspot.R
import ps.mgtik.hotspot.domain.advertising.*
import ps.mgtik.hotspot.ui.theme.Dimens
import java.util.Locale

private val PALETTE = listOf("#FFFFFF", "#000000", "#222222", "#B71C1C", "#E65100", "#F9A825", "#2E7D32", "#1565C0", "#6A1B9A", "#1E1E2E")

private fun parseOrNull(hex: String): Color? =
    if (AdValidator.isColor(hex)) Color(android.graphics.Color.parseColor(hex)) else null

@Composable
internal fun StyleSectionTitle(@StringRes res: Int) {
    Text(stringResource(res), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
}

@Composable
internal fun ChipLine(content: @Composable () -> Unit) {
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) { content() }
}

@Composable
internal fun ColorField(@StringRes label: Int, value: String, onChange: (String) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
            Box(
                Modifier.size(40.dp).background(parseOrNull(value) ?: Color.Transparent, RoundedCornerShape(8.dp))
                    .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(8.dp))
            )
            OutlinedTextField(
                value = value,
                onValueChange = { v -> onChange(v.uppercase(Locale.US).filter { it == '#' || it in '0'..'9' || it in 'A'..'F' }.take(7)) },
                label = { Text(stringResource(label)) },
                isError = !AdValidator.isColor(value),
                singleLine = true,
                modifier = Modifier.weight(1f)
            )
        }
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            PALETTE.forEach { c ->
                Box(
                    Modifier.size(26.dp).background(Color(android.graphics.Color.parseColor(c)), RoundedCornerShape(6.dp))
                        .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(6.dp))
                        .clickable { onChange(c) }
                )
            }
        }
    }
}

@Composable
internal fun IntSlider(@StringRes label: Int, value: Int, range: IntRange, onChange: (Int) -> Unit, unit: String = "") {
    Column {
        Text(stringResource(label) + ": " + value + unit, style = MaterialTheme.typography.bodySmall)
        Slider(
            value = value.coerceIn(range).toFloat(),
            onValueChange = { onChange(Math.round(it)) },
            valueRange = range.first.toFloat()..range.last.toFloat()
        )
    }
}

@Composable
internal fun SwitchLine(@StringRes label: Int, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(label), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

@Composable
internal fun FontAndAlign(font: AdFont, onFont: (AdFont) -> Unit) {
    Text(stringResource(R.string.ads_f_font), style = MaterialTheme.typography.bodySmall)
    ChipLine {
        AdFont.values().forEach { f ->
            FilterChip(selected = font == f, onClick = { onFont(f) }, label = { Text(stringResource(fontRes(f))) })
        }
    }
}


@Composable
internal fun ThemeRow(onPick: (AdTheme) -> Unit) {
    Text(stringResource(R.string.ads_theme_title), style = MaterialTheme.typography.bodySmall)
    ChipLine {
        AdTheme.values().forEach { t ->
            FilterChip(selected = false, onClick = { onPick(t) }, label = { Text(stringResource(themeRes(t))) })
        }
    }
}

/** محرر المظهر الموحّد: الحقول المعروضة تتبع نوع الإعلان؛ كل قيمة تُقيَّد بحدود [AdLimits] في المنزلقات والمدقق. */
@Composable
internal fun AppearanceEditor(kind: AdKind, a: AdAppearance, onChange: (AdAppearance) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
        ThemeRow { onChange(it.applyTo(a)) }
        StyleSectionTitle(R.string.ads_style_colors)
        ColorField(R.string.ads_c_bg, a.backgroundColor) { onChange(a.copy(backgroundColor = it)) }
        if (kind != AdKind.TICKER) {
            SwitchLine(R.string.ads_s_gradient, a.gradientTo != null) { on -> onChange(a.copy(gradientTo = if (on) (a.gradientTo ?: "#E3F2FD") else null)) }
            a.gradientTo?.let { g ->
                ColorField(R.string.ads_c_bg2, g) { onChange(a.copy(gradientTo = it)) }
                IntSlider(R.string.ads_s_angle, a.gradientAngle, AdLimits.GRADIENT_ANGLE, { onChange(a.copy(gradientAngle = it)) }, "\u00B0")
            }
            IntSlider(R.string.ads_s_opacity, a.backgroundOpacity, AdLimits.BACKGROUND_OPACITY, { onChange(a.copy(backgroundOpacity = it)) }, "%")
            ColorField(R.string.ads_c_title, a.titleColor) { onChange(a.copy(titleColor = it)) }
        }
        ColorField(R.string.ads_c_text, a.textColor) { onChange(a.copy(textColor = it)) }
        ColorField(R.string.ads_c_button, a.buttonColor) { onChange(a.copy(buttonColor = it)) }
        ColorField(R.string.ads_c_button_text, a.buttonTextColor) { onChange(a.copy(buttonTextColor = it)) }
        ColorField(R.string.ads_c_border, a.borderColor) { onChange(a.copy(borderColor = it)) }
        if (kind == AdKind.POPUP) {
            ColorField(R.string.ads_c_overlay, a.overlayColor) { onChange(a.copy(overlayColor = it)) }
            IntSlider(R.string.ads_s_overlay_opacity, a.overlayOpacity, AdLimits.OVERLAY_OPACITY, { onChange(a.copy(overlayOpacity = it)) }, "%")
        }

        StyleSectionTitle(R.string.ads_style_shape)
        IntSlider(R.string.ads_s_border_width, a.borderWidth, AdLimits.BORDER_WIDTH, { onChange(a.copy(borderWidth = it)) }, "px")
        if (kind != AdKind.TICKER) {
            IntSlider(R.string.ads_s_radius, a.borderRadius, AdLimits.RADIUS, { onChange(a.copy(borderRadius = it)) }, "px")
            IntSlider(R.string.ads_s_max_width, a.maxWidth, AdLimits.MAX_WIDTH, { onChange(a.copy(maxWidth = it)) }, "px")
            IntSlider(R.string.ads_s_padding, a.padding, AdLimits.PADDING, { onChange(a.copy(padding = it)) }, "px")
            SwitchLine(R.string.ads_s_shadow, a.shadow) { onChange(a.copy(shadow = it)) }
        } else {
            IntSlider(R.string.ads_s_bar_height, a.barHeight, AdLimits.BAR_HEIGHT, { onChange(a.copy(barHeight = it)) }, "px")
        }
        IntSlider(R.string.ads_s_button_radius, a.buttonRadius, AdLimits.RADIUS, { onChange(a.copy(buttonRadius = it)) }, "px")

        StyleSectionTitle(R.string.ads_style_text)
        FontAndAlign(a.fontFamily) { onChange(a.copy(fontFamily = it)) }
        if (kind != AdKind.TICKER) {
            Text(stringResource(R.string.ads_f_align), style = MaterialTheme.typography.bodySmall)
            ChipLine {
                AdAlign.values().forEach { al ->
                    FilterChip(selected = a.align == al, onClick = { onChange(a.copy(align = al)) }, label = { Text(stringResource(alignRes(al))) })
                }
            }
            IntSlider(R.string.ads_s_title_size, a.titleSize, AdLimits.TITLE_SIZE, { onChange(a.copy(titleSize = it)) }, "px")
            SwitchLine(R.string.ads_s_title_bold, a.titleBold) { onChange(a.copy(titleBold = it)) }
        }
        IntSlider(R.string.ads_s_text_size, a.textSize, AdLimits.TEXT_SIZE, { onChange(a.copy(textSize = it)) }, "px")
    }
}

/** تحذيرات المستشار: غير مانعة للحفظ. */
@Composable
internal fun AdvisorWarnings(warnings: List<AdAdvisor.Warning>) {
    if (warnings.isEmpty()) return
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        warnings.forEach { w ->
            val msg = when (w) {
                is AdAdvisor.Warning.LowContrast ->
                    stringResource(R.string.ads_warn_contrast, stringResource(whereRes(w.where)), String.format(Locale.US, "%.1f", w.ratio))
                is AdAdvisor.Warning.ExternalHosts -> stringResource(R.string.ads_warn_hosts, w.hosts.joinToString(", "))
                is AdAdvisor.Warning.NotDismissible -> stringResource(R.string.ads_warn_not_dismissible)
                is AdAdvisor.Warning.UsesDeviceClock -> stringResource(R.string.ads_warn_device_clock)
                is AdAdvisor.Warning.ShortAutoClose -> stringResource(R.string.ads_warn_short_autoclose)
                is AdAdvisor.Warning.PlaceholderContent -> stringResource(R.string.ads_warn_placeholder)
            }
            Surface(color = MaterialTheme.colorScheme.tertiaryContainer, shape = MaterialTheme.shapes.small, modifier = Modifier.fillMaxWidth()) {
                Text("\u26A0 " + msg, Modifier.padding(Dimens.SpaceMD), style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}
