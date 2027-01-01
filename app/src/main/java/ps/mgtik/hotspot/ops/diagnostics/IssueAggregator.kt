package ps.mgtik.hotspot.ops.diagnostics

import ps.mgtik.hotspot.ops.core.OpsEvent
import ps.mgtik.hotspot.ops.core.OpsSeverity
import ps.mgtik.hotspot.ops.core.OpsSource

/** مشكلة مجمَّعة (كل الأحداث ذات البصمة الواحدة). */
data class IssueSummary(
    val fingerprint: String,
    val title: String,
    val category: IssueCategory,
    val severity: OpsSeverity,
    val source: OpsSource,
    val firstSeenMs: Long,
    val lastSeenMs: Long,
    val occurrences: Int,
    val status: IssueStatus,
    val lastMessage: String?,
    val statusChangedMs: Long,
    val note: String? = null
)

/** سطر في خط زمن المشكلة (تغيّر الحالة). `from` فارغ عند الإنشاء. */
data class IssueTimelineEntry(val fingerprint: String, val timestampMs: Long, val from: IssueStatus?, val to: IssueStatus, val reason: String)

data class AggregationResult(val issue: IssueSummary, val timeline: IssueTimelineEntry?)

object IssueAggregator {

    const val REASON_CREATED = "created"
    const val REASON_REGRESSION = "regression"
    const val REASON_MANUAL = "manual"

    /** يطبّق حدثاً على المشكلة القائمة (أو ينشئها). الحدث التاريخي لا يتغير؛ يتغير ملخص المشكلة فقط. */
    fun apply(existing: IssueSummary?, e: OpsEvent, fingerprint: String): AggregationResult {
        val category = IssueClassifier.categorize(e)
        val sev = IssueClassifier.severityOf(category, e.severity)
        if (existing == null) {
            val s = IssueSummary(
                fingerprint, IssueTitle.of(e), category, sev, e.source, e.timestampMs, e.timestampMs, 1, IssueStatus.NEW,
                e.errorMessage?.take(300), e.timestampMs
            )
            return AggregationResult(s, IssueTimelineEntry(fingerprint, e.timestampMs, null, IssueStatus.NEW, REASON_CREATED))
        }
        val next = IssueLifecycle.onOccurrence(existing.status)
        val changed = next != existing.status
        val updated = existing.copy(
            // أحداث قديمة تصل متأخرة (استيراد ملف انهيار) لا تحرّك lastSeen للخلف
            firstSeenMs = minOf(existing.firstSeenMs, e.timestampMs),
            lastSeenMs = maxOf(existing.lastSeenMs, e.timestampMs),
            occurrences = existing.occurrences + 1,
            severity = if (sev.ordinal > existing.severity.ordinal) sev else existing.severity,
            status = next,
            statusChangedMs = if (changed) e.timestampMs else existing.statusChangedMs,
            lastMessage = if (e.timestampMs >= existing.lastSeenMs) e.errorMessage?.take(300) ?: existing.lastMessage else existing.lastMessage
        )
        return AggregationResult(updated, if (changed) IssueTimelineEntry(existing.fingerprint, e.timestampMs, existing.status, next, REASON_REGRESSION) else null)
    }

    /** تغيير يدوي للحالة؛ يرجع null إن كان الانتقال غير مسموح. */
    fun changeStatus(issue: IssueSummary, to: IssueStatus, nowMs: Long): AggregationResult? {
        if (!IssueLifecycle.canTransition(issue.status, to)) return null
        return AggregationResult(issue.copy(status = to, statusChangedMs = nowMs), IssueTimelineEntry(issue.fingerprint, nowMs, issue.status, to, REASON_MANUAL))
    }
}

object IssueTitle {
    fun of(e: OpsEvent): String {
        val stack = e.stackTrace
        if (!stack.isNullOrBlank()) {
            val lines = stack.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.toList()
            val cls = IssueFingerprint.exceptionClass(lines.firstOrNull { !it.startsWith("at ") } ?: lines.first()).substringAfterLast('.')
            val frame = lines.firstOrNull { it.startsWith("at ${IssueFingerprint.APP_PACKAGE_PREFIX}") }?.let(IssueFingerprint::normalizeFrame)
                ?.substringBefore('(')?.split('.')?.takeLast(2)?.joinToString(".")
            return (if (frame != null) "$cls @ $frame" else cls).take(160)
        }
        val code = e.errorCode?.let { " [$it]" }.orEmpty()
        return (e.operation + code).take(160)
    }
}
