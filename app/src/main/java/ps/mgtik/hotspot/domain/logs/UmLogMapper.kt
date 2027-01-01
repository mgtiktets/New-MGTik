package ps.mgtik.hotspot.domain.logs

import ps.mgtik.hotspot.domain.model.LogEventKind
import ps.mgtik.hotspot.domain.model.UmLogEntry

/** يحوّل مدخلة UM Log المحللة إلى [LogEvent] موحّد. المستوى هنا تصنيف تطبيقي للنوع (ليس حقلاً من الراوتر). */
object UmLogMapper {
    fun levelOf(k: LogEventKind): EventLevel = when (k) {
        LogEventKind.SYSTEM_ERROR, LogEventKind.UM_ERROR -> EventLevel.ERROR
        LogEventKind.AUTH_FAILURE, LogEventKind.AUTH_REJECTED -> EventLevel.WARNING
        LogEventKind.UNCLASSIFIED -> EventLevel.UNKNOWN
        else -> EventLevel.INFO
    }

    fun toEvent(e: UmLogEntry, sequence: Int): LogEvent = LogEvent(
        id = "um:" + e.id, source = EventSource.USER_MANAGER, epochSeconds = e.epochSeconds, timeRaw = e.timeRaw.orEmpty(),
        topics = e.topics?.let { LoggingTopics.tokens(it) }.orEmpty(), level = levelOf(e.kind), message = e.message,
        username = e.username, ip = e.userAddress, service = null, typeRaw = e.typeRaw, kind = e.kind.name,
        sessionId = e.sessionId, sequence = sequence
    )

    /** [entries] الأحدث أولاً (كما يعيدها المحلل) ⇒ التسلسل الأعلى = الأحدث. */
    fun toEvents(entries: List<UmLogEntry>): List<LogEvent> = entries.mapIndexed { i, e -> toEvent(e, entries.size - 1 - i) }
}
