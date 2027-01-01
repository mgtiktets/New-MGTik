package ps.mgtik.hotspot.ui.designsystem

import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import ps.mgtik.hotspot.ui.theme.Dimens

/** أقصى عرض مريح لمحتوى القوائم/اللوحات على الأجهزة اللوحية. */
val MgtikMaxContentWidth: Dp = 840.dp

/** فئات عرض مبسّطة (بلا مكتبة إضافية): هاتف < 600dp، لوحي متوسط < 840dp، لوحي واسع بعدها. */
enum class MgtikWidthClass { Compact, Medium, Expanded }

@Composable
fun mgtikWidthClass(): MgtikWidthClass {
    val w = LocalConfiguration.current.screenWidthDp
    return when {
        w < 600 -> MgtikWidthClass.Compact
        w < 840 -> MgtikWidthClass.Medium
        else -> MgtikWidthClass.Expanded
    }
}

/**
 * حشوة أفقية تتكيّف مع العرض: على الهاتف هي حشوة الشاشة المعتادة، وعلى الأجهزة العريضة تُوسَّط الأعمدة
 * بعرض أقصى [MgtikMaxContentWidth] دون تغيير بنية القائمة (تُستعمل كبديل مباشر لـ ScreenHorizontalPadding).
 */
@Composable
fun mgtikAdaptiveHorizontalPadding(base: Dp = Dimens.ScreenHorizontalPadding): Dp {
    val w = LocalConfiguration.current.screenWidthDp.dp
    val side = (w - MgtikMaxContentWidth) / 2
    return if (side > base) side else base
}
