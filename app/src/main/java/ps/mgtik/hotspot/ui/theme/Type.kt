package ps.mgtik.hotspot.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

// ملاحظة: letterSpacing = 0 في كل الأنماط عمداً — أي تباعد موجب بين الأحرف يقطع اتصال الحروف العربية.
// أحجام الخط مرجعية للتطبيق كله؛ لا تستعمل fontSize مباشرة في الشاشات بل MaterialTheme.typography.
// letterSpacing = 0 في كل الأنماط عمداً (التباعد يقطع اتصال الحروف العربية). تُعرَّف الأنماط الـ15 كلها
// حتى لا يسقط أي نمط على افتراضيات M3 التي تضيف تباعداً بين الأحرف. ارتفاع السطر أوسع ليتسع للتشكيل ونزلات العربية.
private fun mgtikStyle(weight: FontWeight, size: Int, line: Int) = TextStyle(
    fontFamily = FontFamily.SansSerif, fontWeight = weight,
    fontSize = size.sp, lineHeight = line.sp, letterSpacing = 0.sp
)

val Typography = Typography(
    displayLarge = mgtikStyle(FontWeight.Bold, 32, 44),
    displayMedium = mgtikStyle(FontWeight.Bold, 28, 40),
    displaySmall = mgtikStyle(FontWeight.Bold, 24, 36),
    headlineLarge = mgtikStyle(FontWeight.Bold, 22, 32),
    headlineMedium = mgtikStyle(FontWeight.SemiBold, 20, 30),
    headlineSmall = mgtikStyle(FontWeight.SemiBold, 18, 28),
    titleLarge = mgtikStyle(FontWeight.Bold, 18, 28),
    titleMedium = mgtikStyle(FontWeight.SemiBold, 16, 24),
    titleSmall = mgtikStyle(FontWeight.SemiBold, 14, 22),
    bodyLarge = mgtikStyle(FontWeight.Normal, 16, 26),
    bodyMedium = mgtikStyle(FontWeight.Normal, 14, 22),
    bodySmall = mgtikStyle(FontWeight.Normal, 12, 19),
    labelLarge = mgtikStyle(FontWeight.SemiBold, 14, 20),
    labelMedium = mgtikStyle(FontWeight.Medium, 12, 18),
    labelSmall = mgtikStyle(FontWeight.Medium, 11, 16)
)
