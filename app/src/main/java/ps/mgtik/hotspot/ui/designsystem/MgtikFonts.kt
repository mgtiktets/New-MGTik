package ps.mgtik.hotspot.ui.designsystem

import android.content.Context
import androidx.compose.material3.Typography
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight

/**
 * خطوط MGTik: IBM Plex Sans Arabic للعربية وInter للإنجليزية، تُحمَّل من assets/fonts.
 * إن غاب أي ملف خط يُستعمل خط النظام بدل الانهيار (انظر assets/fonts/README.txt).
 * العائلة تتبع لغة التطبيق الحالية؛ وهو يحوي الأرقام واللاتينية فيعرض أسماء المستخدمين اللاتينية داخل الواجهة العربية.
 */
@Composable
fun rememberMgtikFontFamily(): FontFamily {
    val context = LocalContext.current
    val lang = LocalConfiguration.current.locales[0].language
    val arabic = lang == "ar"
    return remember(context, arabic) { loadFontFamily(context, if (arabic) "IBMPlexSansArabic" else "Inter") }
}

private val FONT_WEIGHTS = listOf(
    "Regular" to FontWeight.Normal,
    "Medium" to FontWeight.Medium,
    "SemiBold" to FontWeight.SemiBold,
    "Bold" to FontWeight.Bold
)

internal fun loadFontFamily(context: Context, base: String): FontFamily {
    val files = runCatching { context.assets.list("fonts")?.toSet() }.getOrNull() ?: return FontFamily.SansSerif
    val fonts = FONT_WEIGHTS.mapNotNull { (name, weight) ->
        listOf("ttf", "otf").map { "$base-$name.$it" }.firstOrNull { it in files }?.let { file ->
            Font(assetManager = context.assets, path = "fonts/$file", weight = weight)
        }
    }
    return if (fonts.isEmpty()) FontFamily.SansSerif else FontFamily(fonts)
}

/** يطبّق عائلة خط واحدة على كل أنماط Typography (الأحجام والأوزان تبقى كما عُرّفت في Type.kt). */
fun Typography.withFontFamily(family: FontFamily): Typography {
    fun TextStyle.f() = copy(fontFamily = family)
    return copy(
        displayLarge = displayLarge.f(), displayMedium = displayMedium.f(), displaySmall = displaySmall.f(),
        headlineLarge = headlineLarge.f(), headlineMedium = headlineMedium.f(), headlineSmall = headlineSmall.f(),
        titleLarge = titleLarge.f(), titleMedium = titleMedium.f(), titleSmall = titleSmall.f(),
        bodyLarge = bodyLarge.f(), bodyMedium = bodyMedium.f(), bodySmall = bodySmall.f(),
        labelLarge = labelLarge.f(), labelMedium = labelMedium.f(), labelSmall = labelSmall.f()
    )
}

/** الخط الموحّد للقيم التقنية (أسماء المستخدمين، كلمات المرور، المعرّفات، السجلات): عرض ثابت يسهّل القراءة والنسخ. */
val MgtikMono: FontFamily = FontFamily.Monospace
