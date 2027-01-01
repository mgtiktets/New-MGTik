package ps.mgtik.hotspot.domain.notification

/**
 * NotificationRetention - سياسة الاحتفاظ بسجل الإشعارات المحلي (§4.2).
 * القيم المقترحة (500 حدث / 90 يوماً) بانتظار تأكيد المالك؛ تغييرها هنا فقط.
 * الحرجة (CRITICAL) لا تُحذف بالسقف ولا بالعمر.
 */
object NotificationRetention {
    const val MAX_EVENTS = 500
    const val MAX_AGE_DAYS = 90
    private const val DAY_MS = 24L * 60 * 60 * 1000

    /** عدد الأقدم غير الحرج الواجب حذفه ليعود المجموع إلى السقف (0 إن لم يتجاوزه). */
    fun excess(totalCount: Int, max: Int = MAX_EVENTS): Int = (totalCount - max).coerceAtLeast(0)

    /** الطابع الزمني الذي يُحذف ما قبله (غير الحرج). */
    fun ageCutoff(now: Long, days: Int = MAX_AGE_DAYS): Long = now - days * DAY_MS
}
