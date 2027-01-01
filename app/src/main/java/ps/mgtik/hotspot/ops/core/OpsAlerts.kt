package ps.mgtik.hotspot.ops.core

import ps.mgtik.hotspot.ops.diagnostics.IssueLifecycle
import ps.mgtik.hotspot.ops.diagnostics.IssueSummary

enum class AlertKind { ROUTER_DOWN, JOB, ISSUE }

/** تنبيه مرشَّح. [minAgeMs] أقل مدة يجب أن يستمر فيها الشرط قبل الإشعار (يمنع إنذار انقطاع عابر). */
data class OpsAlert(
    val key: String,
    val kind: AlertKind,
    val severity: OpsSeverity,
    val minAgeMs: Long = 0,
    val job: OpsJob? = null,
    val stale: Boolean = false,
    val count: Int = 0,
    val title: String? = null
)

/** [firstSeenMs] أول مرة رُصد فيها الشرط وهو مستمر، و[notifiedMs] آخر إشعار عنه. */
data class AlertState(val firstSeenMs: Long, val notifiedMs: Long?)

data class AlertDecision(val toNotify: List<OpsAlert>, val newState: Map<String, AlertState>)

/**
 * قواعد التنبيه الاستباقي (نقية). ثلاث قواعد فقط، كلها من حقائق مسجّلة لا تخمين:
 * راوتر منقطع مدة طويلة، مهمة خلفية متوقفة أو تعيد المحاولة مراراً، ومشكلة ERROR فما فوق ما زالت تتكرر.
 * المهام الفاشلة فعلاً تصل عبر قاعدة المشكلات (حدثها kind=ERROR) فلا تُكرَّر.
 * لا قاعدة لـ CPU/الذاكرة: لا يوجد تاريخ للقراءات، والقيمة اللحظية وحدها لا تثبت حملاً مستمراً.
 */
object OpsAlertRules {
    const val ROUTER_DOWN_MIN_AGE_MS = 10 * 60_000L
    const val COOLDOWN_MS = 6 * 3_600_000L
    const val ISSUE_ACTIVE_WINDOW_MS = 2 * 3_600_000L
    const val MAX_ISSUE_ALERTS = 3

    fun candidates(routerProblem: Boolean, jobs: List<JobStatus>, issues: List<IssueSummary>, nowMs: Long): List<OpsAlert> {
        val out = ArrayList<OpsAlert>()
        if (routerProblem) out += OpsAlert("router_down", AlertKind.ROUTER_DOWN, OpsSeverity.ERROR, minAgeMs = ROUTER_DOWN_MIN_AGE_MS)
        jobs.filter { it.needsAttention && it.health != JobHealth.FAILING }.forEach {
            out += OpsAlert("job:${it.job.id}", AlertKind.JOB, OpsSeverity.WARN, job = it.job, stale = it.health == JobHealth.STALE, count = it.consecutiveFailures)
        }
        issues.filter { it.severity >= OpsSeverity.ERROR && it.status in IssueLifecycle.OPEN && nowMs - it.lastSeenMs <= ISSUE_ACTIVE_WINDOW_MS }
            .sortedWith(compareByDescending<IssueSummary> { it.severity.ordinal }.thenByDescending { it.lastSeenMs })
            .take(MAX_ISSUE_ALERTS)
            .forEach { out += OpsAlert("issue:${it.fingerprint}", AlertKind.ISSUE, it.severity, title = it.title) }
        return out
    }

    /**
     * يقرّر ما يُرسَل الآن: يُرسَل المرشَّح إن استمر بما يكفي ولم يُشعَر به خلال [cooldownMs].
     * ما اختفى من المرشَّحين يسقط من الحالة، فإن عاد لاحقاً عُدّ جديداً وأُنذر به.
     */
    fun decide(candidates: List<OpsAlert>, previous: Map<String, AlertState>, nowMs: Long, cooldownMs: Long = COOLDOWN_MS): AlertDecision {
        val next = LinkedHashMap<String, AlertState>()
        val notify = ArrayList<OpsAlert>()
        for (c in candidates) {
            val st = previous[c.key] ?: AlertState(nowMs, null)
            val aged = nowMs - st.firstSeenMs >= c.minAgeMs
            val cooled = st.notifiedMs?.let { nowMs - it >= cooldownMs } ?: true
            if (aged && cooled) { notify += c; next[c.key] = st.copy(notifiedMs = nowMs) } else next[c.key] = st
        }
        return AlertDecision(notify, next)
    }
}

/** ترميز حالة التنبيهات نصاً (سطر لكل مفتاح: key TAB first TAB notified). تالف الصف يُتجاهل. */
object AlertStateCodec {
    fun encode(state: Map<String, AlertState>): String =
        state.entries.joinToString("\n") { (k, v) -> "$k\t${v.firstSeenMs}\t${v.notifiedMs ?: ""}" }

    fun decode(text: String?): Map<String, AlertState> {
        if (text.isNullOrBlank()) return emptyMap()
        val out = LinkedHashMap<String, AlertState>()
        for (line in text.lineSequence()) {
            val p = line.split('\t')
            if (p.size < 3 || p[0].isEmpty()) continue
            val first = p[1].toLongOrNull() ?: continue
            out[p[0]] = AlertState(first, p[2].toLongOrNull())
        }
        return out
    }
}
