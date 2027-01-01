package ps.mgtik.hotspot.domain.support

/**
 * PhoneNormalizer - توحيد رقم الهاتف إلى صيغة دولية ثابتة «+<رمز الدولة><الرقم>» (دالة نقية).
 *
 * المدخل نص حر (حقل contact في التذكرة): أرقام عربية/فارسية، فواصل، أقواس، بادئة 00 أو +، أو كلام حول الرقم.
 * يعيد null عند عدم وجود رقم موثوق (بريد إلكتروني، رقم قصير/طويل)، فلا يُربط عميل بتخمين.
 * لا يدمج أرقاماً مختلفة: +970… و+972… مفتاحان مختلفان حتى لو كانا لمشترك واحد (الدمج قرار يدوي).
 */
object PhoneNormalizer {
    const val DEFAULT_COUNTRY_CODE = "970"

    /** رموز دول تُعرَف بلا «+» أو «00» حين يكتبها الزائر في أول الرقم. */
    private val KNOWN_CODES = listOf("970", "972")
    private val PHONE_LIKE = Regex("""\+?\d[\d\s\-().]{6,}""")
    private const val MIN_DIGITS = 9
    private const val MAX_DIGITS = 15

    /** @param defaultCountryCode أرقام فقط (1–3 خانات) بلا «+»؛ قيمة غير صالحة ⇒ [DEFAULT_COUNTRY_CODE]. */
    fun normalize(raw: String?, defaultCountryCode: String = DEFAULT_COUNTRY_CODE): String? {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty() || '@' in text) return null
        val cc = cleanCountryCode(defaultCountryCode) ?: DEFAULT_COUNTRY_CODE

        val ascii = toAsciiDigits(text)
        val candidate = if (ascii.all { it.isDigit() || it in "+ -().\t" }) ascii else PHONE_LIKE.find(ascii)?.value ?: return null
        val hasPlus = candidate.trimStart().startsWith("+")
        val digits = candidate.filter(Char::isDigit)
        if (digits.isEmpty()) return null

        val known = (listOf(cc) + KNOWN_CODES).distinct()
        var intl = when {
            hasPlus -> digits
            digits.startsWith("00") -> digits.drop(2)
            digits.startsWith("0") -> cc + digits.drop(1)
            known.any { digits.startsWith(it) && digits.length >= it.length + 8 } -> digits
            else -> cc + digits
        }
        // «+970 (0)59…»: صفر الاتصال المحلي بعد رمز الدولة لا ينتمي للرقم الدولي
        known.firstOrNull { intl.startsWith(it + "0") }?.let { intl = it + intl.drop(it.length + 1) }

        return if (intl.length in MIN_DIGITS..MAX_DIGITS) "+$intl" else null
    }

    /** يعيد رمز الدولة أرقاماً فقط (1–3 خانات) بلا «+»/«00»، أو null إن لم يكن صالحاً. للإعدادات والتحقق من الإدخال. */
    fun cleanCountryCode(raw: String?): String? =
        toAsciiDigits(raw.orEmpty().trim()).removePrefix("+").removePrefix("00")
            .takeIf { it.length in 1..3 && it.all(Char::isDigit) && !it.startsWith("0") }

    /** مطابقة رقمين بعد التوحيد؛ أي رقم غير صالح ⇒ false (لا تطابق بالتخمين). */
    fun sameNumber(a: String?, b: String?, defaultCountryCode: String = DEFAULT_COUNTRY_CODE): Boolean {
        val na = normalize(a, defaultCountryCode) ?: return false
        return na == normalize(b, defaultCountryCode)
    }

    private fun toAsciiDigits(s: String): String = buildString(s.length) {
        for (c in s) append(
            when (c) {
                in '\u0660'..'\u0669' -> '0' + (c - '\u0660')
                in '\u06F0'..'\u06F9' -> '0' + (c - '\u06F0')
                else -> c
            }
        )
    }
}
