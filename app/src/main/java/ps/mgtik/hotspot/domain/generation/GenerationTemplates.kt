package ps.mgtik.hotspot.domain.generation

import ps.mgtik.hotspot.domain.generation.HotspotGenerationPlanner.Options
import ps.mgtik.hotspot.domain.generation.HotspotGenerationPlanner.PasswordMode

/**
 * قوالب توليد جاهزة (ثابتة، غير قابلة للحذف) تضبط **نمط** الأسماء وكلمات المرور فقط.
 * لا تلمس قرارات العملية: العدد، الباقة، الخادم، التعليق، حدود المدة/الحجم؛ والبادئة تبقى (أو "user" إن كانت فارغة).
 * تختلف عن المفضلة (إعدادات المستخدم الكاملة باسم). التطبيق دمج فوق الخيارات الحالية لا استبدال لها.
 */
enum class GenerationTemplate {
    SERIAL_SIMPLE, RANDOM_NUMERIC_CARDS, SAME_AS_USERNAME_CARDS, ALNUM_STRONG;

    fun applyTo(o: Options): Options {
        val base = o.copy(prefix = o.prefix.ifBlank { "user" })
        return when (this) {
            SERIAL_SIMPLE -> base.copy(
                userType = HotspotGeneration.UserType.NUMERIC, randomNumbers = false, digits = 4,
                passwordMode = PasswordMode.RANDOM, passwordType = PasswordType.NUMERIC_ONLY, passwordLength = 6
            )
            RANDOM_NUMERIC_CARDS -> base.copy(
                userType = HotspotGeneration.UserType.NUMERIC, randomNumbers = true, digits = 8,
                passwordMode = PasswordMode.RANDOM, passwordType = PasswordType.NUMERIC_ONLY, passwordLength = 6
            )
            SAME_AS_USERNAME_CARDS -> base.copy(
                userType = HotspotGeneration.UserType.NUMERIC, randomNumbers = true, digits = 8,
                passwordMode = PasswordMode.SAME_AS_USERNAME
            )
            ALNUM_STRONG -> base.copy(
                userType = HotspotGeneration.UserType.ALPHANUMERIC, randomLength = 8,
                passwordMode = PasswordMode.RANDOM, passwordType = PasswordType.ALPHANUMERIC, passwordLength = 8
            )
        }
    }
}

/** آخر عمليات توليد نُفِّذت فعلاً (أحدثها أولاً) لإعادة استعمال إعداداتها. كلمة المرور الثابتة لا تُحفظ تلقائياً أبداً. */
object GenerationRecents {
    const val MAX = 10

    fun label(o: Options): String = listOf(o.profile, o.prefix).filter { it.isNotBlank() }.joinToString(" · ").ifBlank { "-" }

    /** إعداد مطابق (عدا العدد) يُستبدل بأحدث نسخة بدل التكرار. */
    fun push(
        current: List<GenerationFavorite>, options: Options, nowMs: Long,
        newId: () -> String = { java.util.UUID.randomUUID().toString() }
    ): List<GenerationFavorite> {
        val clean = options.copy(fixedPassword = "")
        val rest = current.filterNot { it.options.copy(count = 0) == clean.copy(count = 0) }
        return (listOf(GenerationFavorite(newId(), label(clean), clean, nowMs)) + rest).take(MAX)
    }
}
