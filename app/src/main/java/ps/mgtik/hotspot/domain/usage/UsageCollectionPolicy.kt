package ps.mgtik.hotspot.domain.usage

/**
 * UsageCollectionPolicy - دورة الجمع التكيفية. جدول الجلسات يُقرأ كاملاً في كل قراءة (قيد RouterOS)، فالكلفة تتبع حجمه:
 * الأساس 5 دقائق، ويتباطأ الجمع حين تكبر القراءة (عدد الصفوف) أو تطول (مدة القراءة) كي لا يُثقل الراوتر ولا الهاتف.
 * الفجوة المسموحة بين جمعين سليمين [MAX_GAP_MS]؛ ما فوقها يُسجَّل «غير مكتمل».
 */
object UsageCollectionPolicy {
    const val BASE_INTERVAL_MS = 5 * 60_000L
    const val MEDIUM_INTERVAL_MS = 10 * 60_000L
    const val MAX_INTERVAL_MS = 15 * 60_000L
    const val MAX_GAP_MS = 40 * 60_000L

    fun nextIntervalMs(lastReadDurationMs: Long?, sessionRows: Int?): Long {
        val d = lastReadDurationMs ?: 0L
        val n = sessionRows ?: 0
        return when {
            n > 10_000 || d > 10_000 -> MAX_INTERVAL_MS
            n > 3_000 || d > 4_000 -> MEDIUM_INTERVAL_MS
            else -> BASE_INTERVAL_MS
        }
    }

    fun isGap(previousMs: Long, nowMs: Long): Boolean = nowMs - previousMs > MAX_GAP_MS
}
