package ps.mgtik.hotspot.domain.support

/** سياق المحادثة للقوالب الديناميكية: تحية، اسم أول، أيام متبقية، وتوصية الصيغة الأنسب. دوال نقية. */
object SupportContext {
    /** تحية حسب ساعة اليوم (0..23): قبل الظهر صباح، وبعده مساء. */
    fun greeting(hour: Int): String = if (hour in 5..11) "صباح الخير" else "مساء الخير"

    /** أول كلمة من الاسم، أو null إن كان فارغاً. */
    fun firstName(fullName: String?): String? = fullName?.trim()?.split(Regex("\\s+"))?.firstOrNull()?.takeIf { it.isNotEmpty() }

    /** عدد الأيام (تقريباً للأعلى) حتى [expiryMillis]؛ 0 إن انقضى، null إن لم يُعرف. */
    fun daysLeft(expiryMillis: Long?, nowMillis: Long): Long? {
        if (expiryMillis == null) return null
        val d = expiryMillis - nowMillis
        return if (d <= 0) 0 else (d + DAY - 1) / DAY
    }

    private const val DAY = 24L * 60 * 60 * 1000

    /**
     * أي صيغة تُفتح افتراضياً (يغيّرها الموظف بنقرة): المشكلة المتكررة تستحق شرحاً تفصيلياً؛ ومتابعة بعد ردّ سابق على رسالة قصيرة من
     * العميل يكفيها رد مختصر؛ وغير ذلك العادية. لا تُختار صيغة غير موجودة في القالب.
     */
    fun recommendVariant(available: Set<String>, repeated: Boolean, firstReply: Boolean, lastCustomerMessageLength: Int): String {
        val pick = when {
            repeated && VariantKind.DETAILED in available -> VariantKind.DETAILED
            !firstReply && lastCustomerMessageLength in 1..40 && VariantKind.SHORT in available -> VariantKind.SHORT
            else -> VariantKind.STANDARD
        }
        return if (pick in available) pick else available.firstOrNull { it == VariantKind.STANDARD } ?: available.first()
    }
}
