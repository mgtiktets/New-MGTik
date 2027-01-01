package ps.mgtik.hotspot.ops.diagnostics

import ps.mgtik.hotspot.ops.core.OpsEvent
import java.time.Instant

/** تقرير نصي كامل لمشكلة، جاهز للنسخ. المدخلات منقّاة أصلاً (مخزّنة بعد التنقية)، ولا يضيف المنسّق أسراراً. */
object IssueReportFormatter {

    fun format(
        issue: IssueSummary,
        latest: OpsEvent?,
        diagnosis: Diagnosis?,
        causeText: String?,
        stepTexts: List<String>,
        confidenceText: String?,
        versionCounts: Map<String, Int>,
        trend: Trend?,
        related: List<OpsEvent>
    ): String = buildString {
        appendLine("== MGTik Issue Report ==")
        appendLine("title: ${issue.title}")
        appendLine("fingerprint: ${issue.fingerprint}")
        appendLine("category: ${issue.category.name} (${issue.category.domain.name})")
        appendLine("severity: ${issue.severity.name}   status: ${issue.status.name}   trend: ${trend?.name ?: "-"}")
        appendLine("occurrences: ${issue.occurrences}")
        appendLine("first_seen: ${Instant.ofEpochMilli(issue.firstSeenMs)}")
        appendLine("last_seen: ${Instant.ofEpochMilli(issue.lastSeenMs)}")
        if (versionCounts.isNotEmpty()) appendLine("versions: " + versionCounts.entries.joinToString(", ") { "${it.key}=${it.value}" })
        issue.note?.takeIf { it.isNotBlank() }?.let { appendLine("note: $it") }
        if (diagnosis != null) {
            appendLine()
            appendLine("-- Diagnosis --")
            appendLine("cause: ${causeText ?: diagnosis.causeCode} [${confidenceText ?: diagnosis.confidence.name}]")
            diagnosis.evidence.forEach { appendLine("evidence: ${it.kind} = ${it.value}") }
            stepTexts.forEachIndexed { i, s -> appendLine("step ${i + 1}: $s") }
        }
        if (latest != null) {
            appendLine()
            appendLine("-- Latest event --")
            appendLine("id: ${latest.id}  time: ${Instant.ofEpochMilli(latest.timestampMs)}")
            appendLine("source: ${latest.source}  kind: ${latest.kind}  status: ${latest.status}")
            appendLine("operation: ${latest.operation}")
            latest.module?.let { appendLine("module: $it") }
            latest.target?.let { appendLine("target: $it") }
            latest.transport?.let { appendLine("transport: $it") }
            latest.correlationId?.let { appendLine("correlation_id: $it") }
            latest.errorCode?.let { appendLine("error_code: $it") }
            latest.errorMessage?.let { appendLine("error_message: $it") }
            latest.appVersion?.let { appendLine("app_version: $it") }
            latest.stackTrace?.let { appendLine("stack:"); appendLine(it) }
            latest.responseBody?.takeIf { latest.kind.name == "CRASH" }?.let { appendLine("context:"); appendLine(it) }
        }
        if (related.isNotEmpty()) {
            appendLine()
            appendLine("-- Related events (same correlation_id) --")
            related.forEach { appendLine("${Instant.ofEpochMilli(it.timestampMs)} ${it.source} ${it.kind} ${it.severity} ${it.status} ${it.operation}" + (it.errorCode?.let { c -> " code=$c" } ?: "")) }
        }
    }
}
