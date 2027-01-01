package ps.mgtik.hotspot.ui.navigation

import ps.mgtik.hotspot.domain.logs.LogFilter

/**
 * تلميح لمرة واحدة لشاشة السجلات الذكية (Smart Logs Center): مرشح جاهز عند الفتح من Terminal.
 * Logs يملك سجلات الراوتر نفسها (/log وUM) وTerminal يملك سجل أوامره؛ هذا الجسر الوحيد بينهما، ولا يخزّن شيئاً ولا ينسخ سجلاً.
 */
object SmartLogsHint {
    @Volatile private var pending: LogFilter? = null

    /** تغييرات الإعداد تظهر في سجل النظام بموضوع `system`؛ [periodSeconds] نافذة تغطي لحظة التنفيذ مع هامش. */
    fun requestAround(startedAtMs: Long, nowMs: Long = System.currentTimeMillis()) {
        val seconds = ((nowMs - startedAtMs) / 1000 + MARGIN_SECONDS).coerceIn(MIN_SECONDS, MAX_SECONDS)
        pending = LogFilter(topicsAny = setOf("system"), periodSeconds = seconds)
    }

    /** من بطاقة جهاز في مركز الشبكة: السجلات التي تذكر عنوانه. */
    fun requestIp(ip: String) {
        pending = LogFilter(ip = ip)
    }

    /** يُستهلك مرة واحدة. */
    fun consume(): LogFilter? = pending.also { pending = null }

    private const val MARGIN_SECONDS = 120L
    private const val MIN_SECONDS = 300L
    private const val MAX_SECONDS = 24 * 3600L
}
