package ps.mgtik.hotspot.ops.work

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.first
import ps.mgtik.hotspot.R
import ps.mgtik.hotspot.data.local.prefs.AppPreferences
import ps.mgtik.hotspot.data.notification.SystemNotifier
import ps.mgtik.hotspot.domain.model.NotificationLevel
import ps.mgtik.hotspot.domain.model.NotificationTarget
import ps.mgtik.hotspot.domain.repository.IRouterStateManager
import ps.mgtik.hotspot.ops.core.AlertKind
import ps.mgtik.hotspot.ops.core.OpsAlert
import ps.mgtik.hotspot.ops.core.OpsAlertRules
import ps.mgtik.hotspot.ops.core.OpsAttention
import ps.mgtik.hotspot.ops.core.OpsSeverity
import ps.mgtik.hotspot.ops.data.IssueFilter
import ps.mgtik.hotspot.ops.data.OpsJobsRepository
import ps.mgtik.hotspot.ops.data.RoomIssueStore
import javax.inject.Inject
import javax.inject.Singleton

/**
 * يقيّم قواعد [OpsAlertRules] ويرسل إشعاراً واحداً مجمَّعاً (لا إشعاراً لكل بند). يعمل من [OpsAlertWorker] كل ≈15 دقيقة.
 * حالة الراوتر تُعدّ موثوقة فقط إن فُحصت خلال آخر 30 دقيقة: عملية أقلعها العامل للتو لم تتصل بعد، وحالتها الابتدائية ليست انقطاعاً.
 */
@Singleton
class OpsAlertEvaluator @Inject constructor(
    @ApplicationContext private val context: Context,
    private val routerState: IRouterStateManager,
    private val issues: RoomIssueStore,
    private val jobs: OpsJobsRepository,
    private val notifier: SystemNotifier,
    private val store: OpsAlertStateStore,
    private val prefs: AppPreferences
) {
    /** يرجع عدد البنود التي أُشعر بها. */
    suspend fun evaluate(nowMs: Long = System.currentTimeMillis()): Int {
        if (!prefs.opsAlerts.value) { store.save(emptyMap()); return 0 }
        val status = routerState.status.value
        val routerProblem = OpsAttention.routerNeedsAttention(status) && status.lastCheckedAtMillis > nowMs - FRESH_STATUS_MS
        val open = issues.observeIssues(IssueFilter(minSeverity = OpsSeverity.ERROR, sinceMs = nowMs - OpsAlertRules.ISSUE_ACTIVE_WINDOW_MS, limit = 10)).first()
        val board = jobs.board { nowMs }.first()

        val decision = OpsAlertRules.decide(OpsAlertRules.candidates(routerProblem, board, open, nowMs), store.load(), nowMs)
        store.save(decision.newState)
        if (decision.toNotify.isEmpty()) return 0

        val level = if (decision.toNotify.any { it.severity >= OpsSeverity.ERROR }) NotificationLevel.ERROR else NotificationLevel.WARNING
        notifier.show(
            eventId = EVENT_ID,
            title = context.getString(R.string.ops_alert_title_fmt, decision.toNotify.size),
            message = decision.toNotify.joinToString("\n") { line(it) },
            targetType = NotificationTarget.OPS, targetId = null, level = level
        )
        return decision.toNotify.size
    }

    private fun line(a: OpsAlert): String = when (a.kind) {
        AlertKind.ROUTER_DOWN -> context.getString(R.string.ops_alert_router_down)
        AlertKind.JOB -> {
            val name = a.job?.let { context.getString(jobTitleRes(it)) }.orEmpty()
            if (a.stale) context.getString(R.string.ops_now_job_stale_fmt, name) else context.getString(R.string.ops_now_job_retry_fmt, name, a.count)
        }
        AlertKind.ISSUE -> a.title.orEmpty()
    }

    private companion object { const val EVENT_ID = "ops_alerts"; const val FRESH_STATUS_MS = 30 * 60_000L }
}
