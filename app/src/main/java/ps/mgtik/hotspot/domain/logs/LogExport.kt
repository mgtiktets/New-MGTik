package ps.mgtik.hotspot.domain.logs

/** تصدير الأحداث (المرشَّحة) إلى CSV (دالة نقية). الأصل أولاً: الرسالة كما قُرئت، لا استنتاج. */
object LogExport {
    private val HEADER = listOf("time", "router_time", "source", "level", "topics", "type", "user", "ip", "session", "message")

    /**
     * خلية CSV: تُحاط بعلامات اقتباس عند وجود فاصلة/سطر/اقتباس. ما يبدأ بـ `= + - @` يُسبق بـ `'` كي لا يُنفَّذ كصيغة عند فتحه في جدول بيانات
     * (رسائل السجل نص خارجي غير موثوق).
     */
    fun cell(raw: String): String {
        val safe = if (raw.isNotEmpty() && raw[0] in "=+-@\t\r") "'$raw" else raw
        return if (safe.any { it == ',' || it == '"' || it == '\n' || it == '\r' }) "\"" + safe.replace("\"", "\"\"") + "\"" else safe
    }

    fun csv(events: List<LogEvent>, timeText: (LogEvent) -> String): String = buildString {
        append(HEADER.joinToString(",")).append("\r\n")
        for (e in events) {
            listOf(
                timeText(e), e.timeRaw, e.source.name, e.level.name, e.topics.joinToString(","), e.typeRaw.orEmpty(),
                e.username.orEmpty(), e.ip.orEmpty(), e.sessionId.orEmpty(), e.message
            ).joinTo(this, ",") { cell(it) }
            append("\r\n")
        }
    }
}
