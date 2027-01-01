package ps.mgtik.hotspot.domain.logs

/** تقرير نصي لحدث واحد للنسخ/المشاركة: الأصلي أولاً كما قُرئ، ولا استنتاج فيه. */
object LogReport {
    fun build(e: LogEvent, timeText: String, sourceLabel: String, levelLabel: String, neighbors: List<LogEvent> = emptyList(), neighborTime: (LogEvent) -> String = { it.timeRaw }): String = buildString {
        appendLine("[$sourceLabel] $levelLabel")
        appendLine("time: $timeText" + if (e.timeRaw.isNotBlank() && e.timeRaw != timeText) " (router: ${e.timeRaw})" else "")
        if (e.topics.isNotEmpty()) appendLine("topics: ${e.topics.joinToString(",")}")
        e.typeRaw?.let { appendLine("type: $it") }
        e.username?.let { appendLine("user: $it") }
        e.ip?.let { appendLine("ip: $it") }
        e.sessionId?.let { appendLine("session: $it") }
        appendLine("message: ${e.message}")
        if (neighbors.isNotEmpty()) {
            appendLine("--- nearby ---")
            neighbors.forEach { appendLine("${neighborTime(it)} | ${it.message.take(160)}") }
        }
    }.trimEnd()
}
