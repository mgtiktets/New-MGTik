package ps.mgtik.hotspot.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.stateIn
import ps.mgtik.hotspot.ops.core.OpsEvent
import ps.mgtik.hotspot.ops.core.OpsRecorder
import ps.mgtik.hotspot.ops.core.OpsRecorderStats
import ps.mgtik.hotspot.ops.core.OpsSeverity
import ps.mgtik.hotspot.ops.core.JobStatus
import ps.mgtik.hotspot.ops.data.IssueFilter
import ps.mgtik.hotspot.ops.data.OpsJobsRepository
import ps.mgtik.hotspot.ops.data.OpsEventDao
import ps.mgtik.hotspot.ops.data.RoomIssueStore
import ps.mgtik.hotspot.ops.diagnostics.IssueStatus
import ps.mgtik.hotspot.ops.diagnostics.IssueSummary
import ps.mgtik.hotspot.ops.data.toModel
import ps.mgtik.hotspot.ops.monitor.RouterOpsObserver
import javax.inject.Inject

data class OpsSummaryState(
    val errors24h: Int = 0,
    val critical24h: Int = 0,
    val lastEvent: OpsEvent? = null,
    val recorder: OpsRecorderStats = OpsRecorderStats(),
    val failed24h: Int = 0,
    val avgLatencyMs: Long? = null,
    val pending: Int = 0,
    val stalled: Int = 0,
    val cloudEvents24h: Int = 0,
    val cloudFailed24h: Int = 0,
    val lastIssue: IssueSummary? = null,
    /** مشكلات مفتوحة بخطورة ERROR فما فوق (الأحدث أولاً)، تغذّي قائمة «يحتاج تدخّلك». */
    val attentionIssues: List<IssueSummary> = emptyList(),
    val jobs: List<JobStatus> = emptyList()
)

/** مؤشرات الملخص التشغيلي من قاعدة الأحداث المحلية (استعلامات Room تفاعلية، بلا أي طلب للراوتر). */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class OpsSummaryViewModel @Inject constructor(dao: OpsEventDao, recorder: OpsRecorder, observer: RouterOpsObserver, issues: RoomIssueStore, jobs: OpsJobsRepository, private val prefs: ps.mgtik.hotspot.data.local.prefs.AppPreferences) : ViewModel() {

    /** التنبيهات الاستباقية (إشعار مجمَّع): مفتاح الإيقاف في تبويب «الآن». */
    val alertsEnabled: StateFlow<Boolean> = prefs.opsAlerts
    fun setAlertsEnabled(enabled: Boolean) = prefs.setOpsAlerts(enabled)


    // نافذة "آخر 24 ساعة" تُجدَّد كل دقيقة دون إعادة تحميل الشاشة
    private val since = flow { while (true) { emit(System.currentTimeMillis() - DAY_MS); delay(60_000) } }

    // طلب معلّق لا يولّد أي حدث جديد، فيُعاد حساب مدته دورياً ما دام جارياً
    private val pendingTicks = observer.pending.transformLatest { list ->
        emit(list)
        while (list.isNotEmpty()) { delay(2_000); emit(list) }
    }

    val state: StateFlow<OpsSummaryState> = since.flatMapLatest { s ->
        combine(
            dao.observeCountSince(OpsSeverity.ERROR.ordinal, s),
            dao.observeCountSince(OpsSeverity.CRITICAL.ordinal, s),
            dao.observeLatest(),
            recorder.stats,
            dao.observeFailedRequestsSince(s),
            dao.observeAvgLatencySince(s),
            pendingTicks,
            dao.observeCloudCountSince(s),
            dao.observeCloudFailedSince(s),
            issues.observeIssues(IssueFilter(statuses = IssueStatus.entries.toSet(), limit = 1)),
            issues.observeIssues(IssueFilter(minSeverity = OpsSeverity.ERROR, limit = ATTENTION_LIMIT)),
            jobs.board()
        ) { a ->
            val pending = a[6] as List<*>
            val now = System.currentTimeMillis()
            OpsSummaryState(
                a[0] as Int, a[1] as Int, (a[2] as ps.mgtik.hotspot.ops.data.OpsEventEntity?)?.toModel(), a[3] as OpsRecorderStats,
                a[4] as Int, (a[5] as Double?)?.toLong(), pending.size,
                pending.count { (it as ps.mgtik.hotspot.ops.monitor.PendingCall).elapsedMs(now) >= ps.mgtik.hotspot.ops.monitor.MonitorThresholds.STALLED_MS },
                a[7] as Int, a[8] as Int,
                (a[9] as List<*>).firstOrNull() as IssueSummary?,
                (a[10] as List<*>).filterIsInstance<IssueSummary>(),
                (a[11] as List<*>).filterIsInstance<JobStatus>()
            )
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), OpsSummaryState())

    private companion object { const val DAY_MS = 24L * 3600 * 1000; const val ATTENTION_LIMIT = 5 }
}
