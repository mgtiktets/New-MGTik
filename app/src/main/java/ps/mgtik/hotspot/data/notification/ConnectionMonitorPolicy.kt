package ps.mgtik.hotspot.data.notification

/**
 * سياسة خدمة الاتصال الدائمة (نقية وقابلة للاختبار): فاصل جلب المتصلين الآن وعدّهم.
 * العادي كل [POLL_MS] (10 ثوانٍ من بدء الجلب إلى بدء التالي)؛ الفشل المتتالي يوسّع الفاصل كي لا نضغط على راوتر متعثر.
 */
object ConnectionMonitorPolicy {
    const val POLL_MS = 10_000L
    const val MAX_FAILURE_DELAY_MS = 60_000L
    /** حدّ أدنى بين جلبين حين يستغرق الجلب نفسه 10 ثوانٍ أو أكثر. */
    const val MIN_GAP_MS = 2_000L
    /** بعد هذا العدد من الإخفاقات المتتالية يُعرض «غير معروف» بدل آخر رقم قديم. */
    const val UNKNOWN_AFTER_FAILURES = 3

    /** الانتظار قبل الجلب التالي: [tookMs] مدة الجلب الأخير، [failures] عدد الإخفاقات المتتالية (0 = نجح). */
    fun nextDelayMs(tookMs: Long, failures: Int): Long =
        if (failures <= 0) (POLL_MS - tookMs.coerceAtLeast(0L)).coerceAtLeast(MIN_GAP_MS)
        else minOf(POLL_MS * (1L shl failures.coerceIn(1, 3)), MAX_FAILURE_DELAY_MS)

    /**
     * عدد المتصلين الآن في الإشعار = عدد عناصر القائمة الموحّدة (User Manager + Hotspot بلا عدّ مزدوج) نفسها التي تعدّها بطاقة Overview
     * وشاشة الجلسات النشطة ([LiveSnapshot.active])، فلا يختلف الرقمان.
     */
    fun connectedCount(snapshot: ps.mgtik.hotspot.domain.model.LiveSnapshot): Int = snapshot.active.size
}
