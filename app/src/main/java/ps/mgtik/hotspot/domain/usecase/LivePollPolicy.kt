package ps.mgtik.hotspot.domain.usecase

/**
 * سياسة تباطؤ استطلاع الجلسات الحية (دالة نقية). كل استطلاع يقرأ جدول جلسات User Manager من الراوتر، وهو يكبر مع الزمن؛
 * على راوتر بطيء كان الاستطلاع الثابت كل [BASE_MS] يبقى يشغل الراوتر باستمرار ويُجوِّع القراءات الأخرى فتفشل بالمهلة.
 *
 * - الفاصل لا يقل عن ضعف زمن آخر قراءة (الراوتر يرتاح بقدر ما تعب).
 * - كل فشل متتالٍ يضاعف الفاصل (حتى ×8) ثم يعود لطبيعته بأول نجاح.
 * - سقف [MAX_MS] كي لا تبرد البيانات أكثر من اللازم. التحديث اليدوي يتجاوز الفاصل دائماً.
 */
object LivePollPolicy {
    const val BASE_MS = 15_000L
    const val MAX_MS = 120_000L

    fun nextDelayMs(lastFetchMs: Long, consecutiveFailures: Int, baseMs: Long = BASE_MS): Long {
        val adaptive = maxOf(baseMs, lastFetchMs.coerceAtLeast(0L) * 2)
        val factor = 1L shl consecutiveFailures.coerceIn(0, 3)
        return minOf(adaptive * factor, maxOf(MAX_MS, baseMs))
    }
}
