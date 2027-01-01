package ps.mgtik.hotspot.domain.governance.maintenance

import ps.mgtik.hotspot.domain.governance.config.Inspection
import ps.mgtik.hotspot.domain.routerhealth.Level

/** [rule] و[key] يعرّفان البند عبر التقارير. */
data class ReportItem(val rule: String, val key: String, val title: String, val detail: String)

data class MaintenanceReport(
    val takenAtMs: Long,
    val snapshotAtMs: Long?,
    val items: List<ReportItem>,
    /** قواعد لم تُقيَّم أو قراءات تعذرت. */
    val notEvaluated: List<String>
)

data class ReportComparison(val appeared: List<ReportItem>, val resolved: List<ReportItem>)

object Reports {
    private const val HEALTH = "HEALTH"

    fun build(nowMs: Long, health: List<HealthLine>, inspection: Inspection?, snapshotAtMs: Long?, unread: List<String>): MaintenanceReport {
        val items = health.filter { it.level == Level.WARN || it.level == Level.CRIT }
            .map { ReportItem(HEALTH, it.title, it.title, it.value) } +
            inspection?.findings.orEmpty().map { ReportItem(it.rule, "${it.section.path} ${it.key}", it.title, it.evidence) }
        val skipped = inspection?.skipped ?: listOf("SNAPSHOT")
        return MaintenanceReport(nowMs, snapshotAtMs, items, skipped + unread.map { "$HEALTH:$it" })
    }

    /** لا يُعدّ البند محلولاً إذا لم تُقيَّم قاعدته في التقرير الحالي. */
    fun compare(previous: MaintenanceReport, current: MaintenanceReport): ReportComparison {
        fun id(i: ReportItem) = i.rule to i.key
        val before = previous.items.map(::id).toSet()
        val now = current.items.map(::id).toSet()
        val blind = current.notEvaluated.toSet()
        return ReportComparison(
            appeared = current.items.filter { id(it) !in before },
            resolved = previous.items.filter {
                id(it) !in now && it.rule !in blind && "${it.rule}:${it.key}" !in blind &&
                    !(it.rule != HEALTH && "SNAPSHOT" in blind)
            }
        )
    }

    fun asText(report: MaintenanceReport): String = buildString {
        appendLine("تقرير صيانة MGTik")
        if (report.items.isEmpty()) appendLine("لا ملاحظات في ما تم فحصه.")
        report.items.forEach { appendLine("• ${it.title}: ${it.detail} ${if (it.rule == HEALTH) "" else it.key}") }
        if (report.notEvaluated.isNotEmpty()) appendLine("لم يُقيَّم: ${report.notEvaluated.joinToString()}")
    }
}
