package ps.mgtik.hotspot.ops.data

import ps.mgtik.hotspot.ops.core.OpsEventSink
import ps.mgtik.hotspot.ops.core.OpsRetentionPolicy
import ps.mgtik.hotspot.ops.core.OpsSeverity
import ps.mgtik.hotspot.ops.core.OpsSource
import ps.mgtik.hotspot.ops.export.DiagnosticPackage
import ps.mgtik.hotspot.ops.export.PackageMeta
import ps.mgtik.hotspot.ops.export.PackageOptions
import ps.mgtik.hotspot.ops.export.PackageResult

data class LogStats(val events: Int, val bytes: Long, val oldestMs: Long?, val errorEvents: Int, val issues: Int)

enum class ExportFormat(val extension: String, val mime: String) { JSON("json", "application/json"), TXT("txt", "text/plain") }

/** نطاق التصدير: نافذة زمنية وحد أدنى للخطورة. المصادر كلها دائماً (لا تصدير جزئي يخفي طبقة). */
data class ExportScope(val windowMs: Long, val minSeverity: OpsSeverity = OpsSeverity.DEBUG, val maxEvents: Int = 5_000, val includeBodies: Boolean = true)

/**
 * إدارة السجلات: إحصاءات، تنظيف يدوي بسياسة الاحتفاظ نفسها، مسح، وتصدير. لا تكتب أحداثاً ولا تعدّل أحداثاً قائمة.
 * المسح قرار صريح من المستخدم (يُطلب تأكيده في الواجهة)؛ ملخصات المشكلات تُمسح معه فقط في [clearAll].
 */
class OpsLogAdmin(
    private val events: OpsEventDao,
    private val issues: OpsIssueDao,
    private val sink: OpsEventSink,
    private val tx: TxRunner = NoTx
) {
    suspend fun stats() = LogStats(
        events = events.count(), bytes = events.sumSize(), oldestMs = events.oldestTimestamp(),
        errorEvents = events.countFrom(OpsSeverity.ERROR.ordinal), issues = issues.countAll()
    )

    suspend fun pruneNow(policy: OpsRetentionPolicy, nowMs: Long): Int = sink.prune(policy, nowMs)

    /** يمسح الأحداث فقط؛ ملخصات المشكلات (تاريخ الحالات والملاحظات) تبقى. */
    suspend fun clearEvents(): Int = events.deleteAllEvents()

    suspend fun clearAll(): Int = tx.run {
        val n = events.deleteAllEvents()
        issues.deleteAllIssues(); issues.deleteOrphanVersions(); issues.deleteOrphanTimeline()
        n
    }

    suspend fun export(format: ExportFormat, scope: ExportScope, meta: PackageMeta, nowMs: Long): PackageResult {
        val since = nowMs - scope.windowMs
        val evs = events.exportEvents(since, scope.minSeverity.ordinal, OpsSource.entries.map { it.name }, scope.maxEvents).map { it.toModel() }
        val iss = issues.listSince(since, ISSUE_LIMIT).map { it.toModel() }
        val opt = PackageOptions(includeBodies = scope.includeBodies)
        return if (format == ExportFormat.JSON) DiagnosticPackage.json(meta, iss, evs, opt) else DiagnosticPackage.text(meta, iss, evs, opt)
    }

    private companion object { const val ISSUE_LIMIT = 500 }
}
