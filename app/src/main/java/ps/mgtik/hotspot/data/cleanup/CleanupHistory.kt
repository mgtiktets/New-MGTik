package ps.mgtik.hotspot.data.cleanup

import kotlinx.coroutines.CancellationException
import ps.mgtik.hotspot.data.local.dao.CleanupHistoryDao
import ps.mgtik.hotspot.data.local.entity.CleanupRunEntity
import ps.mgtik.hotspot.data.local.entity.CleanupRunItemEntity
import ps.mgtik.hotspot.data.local.entity.RouterLogEventEntity
import ps.mgtik.hotspot.domain.cleanup.CleanupReport
import ps.mgtik.hotspot.domain.cleanup.OutcomeKind
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import javax.inject.Inject

enum class HistoryView { RUNS, IMPORTANT_LOGS, HOTSPOT_LOGS, UM_LOGS, EVIDENCE }

/** سجل العمليات والأدلة. ثانوي بعد سجل TSV الإلزامي: فشله لا يوقف عملية ولا يغيّر نتيجتها. */
class CleanupHistory @Inject constructor(private val dao: CleanupHistoryDao) {

    suspend fun begin(routerKey: String, target: String, filter: String, mode: String, selected: Int): CleanupRunEntity {
        val run = CleanupRunEntity(
            UUID.randomUUID().toString(), routerKey, target, if (filter.startsWith("schedule:")) "SCHEDULED" else "MANUAL",
            mode, filter.take(500), "RUNNING", System.currentTimeMillis(), null, selected, 0, 0, 0, 0, ""
        )
        safely { dao.putRun(run) }
        return run
    }

    suspend fun finish(run: CleanupRunEntity, report: CleanupReport) = safely {
        dao.putItems(report.results.mapIndexed { i, (item, o) -> CleanupRunItemEntity(run.runId, i, item.label, o.kind.name, o.detail.take(200)) })
        dao.putRun(run.copy(
            status = report.stopReason?.name ?: if (report.failed > 0) "PARTIAL" else "COMPLETED",
            finishedAt = System.currentTimeMillis(), selected = report.selected, deleted = report.deleted,
            failed = report.failed, skipped = report.skipped, notAttempted = report.notAttempted
        ))
    }

    suspend fun finishLogClear(run: CleanupRunEntity, result: LogsClearResult?, error: String?) = safely {
        val removed = result?.after?.let { (result.before - it).coerceAtLeast(0) } ?: 0
        val ok = result != null && result.restored && result.after != null
        dao.putRun(run.copy(
            status = if (result == null) "FAILED" else if (ok) "COMPLETED" else "PARTIAL",
            finishedAt = System.currentTimeMillis(), selected = result?.before ?: 0, deleted = removed,
            note = error ?: result?.let { "after=${it.after} restored=${it.restored}" }.orEmpty()
        ))
    }

    /** حذف ملفات الراوتر من مدير الملفات يظهر في سجل التنظيف نفسه. [results]: اسم الملف → هل تحقق حذفه. */
    suspend fun recordFiles(routerKey: String, startedAt: Long, results: List<Pair<String, Boolean>>) = safely {
        val id = UUID.randomUUID().toString()
        val deleted = results.count { it.second }
        dao.putItems(results.mapIndexed { i, (name, ok) -> CleanupRunItemEntity(id, i, name, (if (ok) OutcomeKind.DELETED else OutcomeKind.FAILED).name, "") })
        dao.putRun(
            CleanupRunEntity(
                id, routerKey, "ROUTER_FILES", "MANUAL", "DELETE", "", if (deleted == results.size) "COMPLETED" else "PARTIAL",
                startedAt, System.currentTimeMillis(), results.size, deleted, results.size - deleted, 0, 0, ""
            )
        )
    }

    suspend fun seenActive(routerKey: String, users: Collection<String>) = safely {
        dao.importCreated()
        val now = System.currentTimeMillis()
        users.toSet().forEach {
            dao.addSeen(routerKey, it, now)
            dao.touchSeen(routerKey, it, now)
        }
    }

    suspend fun text(view: HistoryView, routerKey: String): String = when (view) {
        HistoryView.RUNS -> dao.runs().map { r ->
            val head = "${date(r.startedAt)} ${r.target} ${r.source} ${r.status}\n" +
                "selected=${r.selected} deleted=${r.deleted} failed=${r.failed} skipped=${r.skipped} notAttempted=${r.notAttempted} ${r.note}"
            val problems = if (r.failed + r.skipped + r.notAttempted == 0) "" else
                dao.problemItems(r.runId).joinToString("") { "\n  ${it.label}: ${it.outcome} ${it.detail}" }
            head + problems
        }.joinToString("\n\n")
        HistoryView.IMPORTANT_LOGS -> logs(dao.importantLogs(routerKey))
        HistoryView.HOTSPOT_LOGS -> logs(dao.hotspotLogs(routerKey))
        HistoryView.UM_LOGS -> logs(dao.umLogs(routerKey))
        HistoryView.EVIDENCE -> {
            dao.importCreated()
            dao.evidence(routerKey).joinToString("\n") {
                "${it.username} · created=${it.createdAt?.let(::date) ?: "n/a"} · seen=${it.lastSeenAt?.let(::date) ?: "n/a"}"
            }
        }
    }

    private fun logs(rows: List<RouterLogEventEntity>) =
        rows.joinToString("\n") { "${it.timeRaw} (${date(it.archivedAt)}) [${it.importance}] ${it.topics}: ${it.message}" }

    private fun date(ms: Long) = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.ENGLISH).format(Date(ms))

    private suspend fun safely(block: suspend () -> Unit) {
        try { block() } catch (e: CancellationException) { throw e } catch (_: Exception) { }
    }
}
