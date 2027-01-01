package ps.mgtik.hotspot.ops.data

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import ps.mgtik.hotspot.ops.core.OpsEvent
import ps.mgtik.hotspot.ops.core.OpsSeverity
import ps.mgtik.hotspot.ops.diagnostics.IssueAggregator
import ps.mgtik.hotspot.ops.diagnostics.IssueCategory
import ps.mgtik.hotspot.ops.diagnostics.IssueLifecycle
import ps.mgtik.hotspot.ops.diagnostics.IssueStatus
import ps.mgtik.hotspot.ops.diagnostics.IssueSummary
import ps.mgtik.hotspot.ops.diagnostics.IssueTimelineEntry
import ps.mgtik.hotspot.ops.diagnostics.IssueTrend
import ps.mgtik.hotspot.ops.diagnostics.Trend

/** غلاف معاملة قابل للاستبدال: في الإنتاج `db.withTransaction`، وفي الاختبارات تنفيذ مباشر. */
interface TxRunner { suspend fun <T> run(block: suspend () -> T): T }
object NoTx : TxRunner { override suspend fun <T> run(block: suspend () -> T): T = block() }

/** ما يحتاجه [RoomOpsEventSink] لتحديث ملخصات المشكلات مع كل دفعة أحداث. */
interface IssueRecorder {
    suspend fun onEvents(events: List<OpsEvent>)
    suspend fun prune(nowMs: Long): Int
}

data class IssueFilter(
    val statuses: Set<IssueStatus> = IssueLifecycle.OPEN,
    val categories: Set<IssueCategory> = IssueCategory.entries.toSet(),
    val minSeverity: OpsSeverity = OpsSeverity.DEBUG,
    val sinceMs: Long = 0,
    val query: String? = null,
    val limit: Int = 200
)

data class IssueDetail(
    val issue: IssueSummary,
    val versions: List<Pair<String, Int>>,
    val timeline: List<IssueTimelineEntry>,
    val latest: OpsEvent?,
    val recent: List<OpsEvent>,
    val related: List<OpsEvent>,
    val trend: Trend,
    val recentCount: Int,
    val previousCount: Int
)

class RoomIssueStore(
    private val issues: OpsIssueDao,
    private val events: OpsEventDao,
    private val tx: TxRunner = NoTx
) : IssueRecorder {

    override suspend fun onEvents(events: List<OpsEvent>) {
        // المعاملة تحيط الدفعة كلها: لا تبقى مشكلة نصف محدّثة. داخل الدفعة نقرأ من الذاكرة أولاً لتفادي قراءات مكررة.
        val cache = HashMap<String, IssueSummary>()
        for (e in events) {
            val fp = e.fingerprint ?: continue
            val existing = cache[fp] ?: issues.get(fp)?.toModel()
            val r = IssueAggregator.apply(existing, e, fp)
            cache[fp] = r.issue
            issues.put(r.issue.toEntity())
            r.timeline?.let { issues.addTimeline(it.toEntity()) }
            val v = e.appVersion?.takeIf { it.isNotBlank() } ?: UNKNOWN_VERSION
            issues.putVersion(IssueVersionEntity(fp, v, (issues.versionCount(fp, v) ?: 0) + 1))
        }
    }

    override suspend fun prune(nowMs: Long): Int {
        val n = issues.deleteOlderThan(nowMs - ISSUE_RETENTION_MS)
        if (n > 0) { issues.deleteOrphanVersions(); issues.deleteOrphanTimeline() }
        return n
    }

    fun observeIssues(f: IssueFilter): Flow<List<IssueSummary>> {
        // قوائم IN الفارغة تعطي نتيجة فارغة: يُفسَّر "لا اختيار" على أنه لا نتائج، والواجهة ترسل الكل عند عدم التقييد
        return issues.observeFiltered(
            f.statuses.map { it.name }, f.categories.map { it.name }, f.minSeverity.ordinal, f.sinceMs, escapeLike(f.query), f.limit
        ).map { list -> list.map { it.toModel() } }
    }

    fun observeIssue(fp: String): Flow<IssueSummary?> = issues.observe(fp).map { it?.toModel() }
    fun observeOpenCount(): Flow<Int> = issues.observeCountByStatus(IssueLifecycle.OPEN.map { it.name })

    suspend fun detail(fp: String, nowMs: Long, windowMs: Long = DAY_MS): IssueDetail? {
        val issue = issues.get(fp)?.toModel() ?: return null
        val recentEvents = events.eventsForFingerprint(fp, RECENT_LIMIT).map { it.toModel() }
        val latest = recentEvents.firstOrNull()
        val corr = latest?.correlationId
        val related = if (corr != null) events.byCorrelation(corr, RELATED_LIMIT).map { it.toModel() } else emptyList()
        val recent = events.countForFingerprint(fp, nowMs - windowMs, nowMs + 1)
        val previous = events.countForFingerprint(fp, nowMs - 2 * windowMs, nowMs - windowMs)
        return IssueDetail(
            issue, issues.versions(fp).map { it.appVersion to it.count }, issues.timeline(fp).map { it.toModel() },
            latest, recentEvents, related, IssueTrend.of(recent, previous), recent, previous
        )
    }

    /** تغيير يدوي للحالة بمعاملة واحدة (تحديث الملخص + سطر الخط الزمني). يرجع false إن لم توجد المشكلة أو كان الانتقال غير مسموح. */
    suspend fun changeStatus(fp: String, to: IssueStatus, nowMs: Long): Boolean = tx.run {
        val cur = issues.get(fp)?.toModel() ?: return@run false
        val r = IssueAggregator.changeStatus(cur, to, nowMs) ?: return@run false
        issues.put(r.issue.toEntity())
        r.timeline?.let { issues.addTimeline(it.toEntity()) }
        true
    }

    suspend fun setNote(fp: String, note: String?): Boolean = issues.setNote(fp, note?.trim()?.take(2000)?.ifEmpty { null }) > 0

    companion object {
        const val UNKNOWN_VERSION = "unknown"
        const val DAY_MS = 24L * 3600 * 1000
        const val ISSUE_RETENTION_MS = 90L * DAY_MS
        private const val RECENT_LIMIT = 20
        private const val RELATED_LIMIT = 100

        /** يهرّب % و_ و\ حتى يُعامَل نص المستخدم حرفياً مع ESCAPE '\'. */
        fun escapeLike(q: String?): String? = q?.trim()?.takeIf { it.isNotEmpty() }?.replace("\\", "\\\\")?.replace("%", "\\%")?.replace("_", "\\_")
    }
}
