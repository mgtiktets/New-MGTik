package ps.mgtik.hotspot.ops.core

import ps.mgtik.hotspot.domain.model.RouterConnectionState
import ps.mgtik.hotspot.domain.model.RouterStatus
import ps.mgtik.hotspot.ops.diagnostics.IssueSummary

enum class AttentionKind { ROUTER_DOWN, ISSUE, JOB_PROBLEM, STALLED, LOGGING_DEGRADED }

/** بند في قائمة «يحتاج تدخّلك». [issue] يُملأ لبند ISSUE، و[count] لبند STALLED. */
data class AttentionItem(val kind: AttentionKind, val severity: OpsSeverity, val count: Int = 0, val issue: IssueSummary? = null, val job: JobStatus? = null) {
    val key: String get() = issue?.fingerprint ?: job?.let { "JOB_${it.job.id}" } ?: kind.name
}

/**
 * يجمع ما يستحق انتباه المشغّل من حقائق موجودة فعلاً (حالة الراوتر، مشكلات مفتوحة، طلبات معلّقة، صحة التسجيل)؛ لا يخترع بنداً.
 * الترتيب: الأعلى خطورة أولاً، ثم ROUTER_DOWN، ثم المشكلات (الأحدث أولاً)، ثم المهام، ثم المعلّق، ثم التسجيل.
 */
object OpsAttention {

    /** الراوتر يحتاج انتباهاً إن فشل اتصاله أو انقطع، لا إن كان غير مهيأ أو في وضع عدم الاتصال أو خرج المستخدم منه صراحةً. */
    fun routerNeedsAttention(s: RouterStatus): Boolean {
        if (s.offlineMode || s.loggedOut) return false
        return s.state == RouterConnectionState.CONNECTION_FAILED || s.state == RouterConnectionState.DISCONNECTED
    }

    fun build(routerProblem: Boolean, stalled: Int, recorder: OpsRecorderStats, issues: List<IssueSummary>, limit: Int = 8, jobs: List<JobStatus> = emptyList()): List<AttentionItem> {
        val items = ArrayList<AttentionItem>()
        if (routerProblem) items += AttentionItem(AttentionKind.ROUTER_DOWN, OpsSeverity.ERROR)
        issues.sortedByDescending { it.lastSeenMs }.forEach { items += AttentionItem(AttentionKind.ISSUE, it.severity, issue = it) }
        // المهام الفاشلة فعلاً تظهر عبر مشكلاتها (حدث ERROR)، فلا تُكرَّر هنا؛ هنا المتوقفة والتي تعيد المحاولة مراراً
        jobs.filter { it.needsAttention && it.health != JobHealth.FAILING }.forEach {
            items += AttentionItem(AttentionKind.JOB_PROBLEM, OpsSeverity.WARN, count = it.consecutiveFailures, job = it)
        }
        if (stalled > 0) items += AttentionItem(AttentionKind.STALLED, OpsSeverity.WARN, count = stalled)
        if (recorder.failures > 0 || recorder.dropped > 0) items += AttentionItem(AttentionKind.LOGGING_DEGRADED, OpsSeverity.WARN)
        // sortedByDescending مستقر: ترتيب الإدراج أعلاه يبقى بين المتساوين في الخطورة
        return items.sortedByDescending { it.severity.ordinal }.take(limit)
    }
}
