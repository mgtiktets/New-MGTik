package ps.mgtik.hotspot.domain.logs

/**
 * مرشح موحّد على الأحداث المقروءة. كل شروطه تُجمع بـ AND. [topicsAny]/[messageAny] تقريبية بطبيعتها (توصيف لا أدلة):
 * تُعرض في الواجهة بوصفها قوالب بحث لا تصنيفات رسمية.
 */
data class LogFilter(
    val text: String = "",
    val username: String = "",
    val ip: String = "",
    val source: EventSource? = null,
    val levels: Set<EventLevel> = emptySet(),
    val service: String = "",
    val kinds: Set<String> = emptySet(),
    val typeRaw: String = "",
    val topicsAny: Set<String> = emptySet(),
    val messageAny: Set<String> = emptySet(),
    val periodSeconds: Long? = null
) {
    val activeCount: Int
        get() = listOf(text.isNotBlank(), username.isNotBlank(), ip.isNotBlank(), source != null, levels.isNotEmpty(), service.isNotBlank(),
            kinds.isNotEmpty(), typeRaw.isNotBlank(), topicsAny.isNotEmpty(), messageAny.isNotEmpty(), periodSeconds != null).count { it }

    /** [referenceEpoch] = «الآن» بمحور الأحداث (آخر قراءة)؛ مطلوب فقط عند وجود [periodSeconds]. حدث بلا وقت لا يطابق شرطاً زمنياً. */
    fun matches(e: LogEvent, referenceEpoch: Long?): Boolean {
        if (source != null && e.source != source) return false
        if (levels.isNotEmpty() && e.level !in levels) return false
        if (kinds.isNotEmpty() && e.kind !in kinds) return false
        if (service.isNotBlank() && !e.topics.any { LoggingTopics.bare(it) == service.trim().lowercase() }) return false
        if (typeRaw.isNotBlank() && !e.typeRaw.orEmpty().equals(typeRaw.trim(), ignoreCase = true)) return false
        if (username.isNotBlank() && !e.username.orEmpty().equals(username.trim(), ignoreCase = true)) return false
        if (ip.isNotBlank() && !e.ip.orEmpty().contains(ip.trim())) return false
        if (topicsAny.isNotEmpty() && e.topics.none { LoggingTopics.bare(it) in topicsAny }) return false
        if (messageAny.isNotEmpty()) {
            val m = e.message.lowercase()
            if (messageAny.none { m.contains(it) }) return false
        }
        if (periodSeconds != null) {
            val ep = e.epochSeconds ?: return false
            val ref = referenceEpoch ?: return false
            if (ep < ref - periodSeconds) return false
        }
        if (text.isNotBlank()) {
            val q = text.trim().lowercase()
            val hay = listOf(e.message, e.topics.joinToString(","), e.username.orEmpty(), e.ip.orEmpty(), e.typeRaw.orEmpty()).joinToString("\n").lowercase()
            if (!hay.contains(q)) return false
        }
        return true
    }

    fun filterEvents(events: List<LogEvent>, referenceEpoch: Long?): List<LogEvent> =
        if (activeCount == 0) events else events.filter { matches(it, referenceEpoch) }
}

/** قوالب بحث جاهزة. System: توصيفات بالوسوم/الكلمات. User Manager: بأنواع LogEventKind المثبتة في المحلل. */
enum class LogPreset(val umOnly: Boolean = false) {
    CRITICAL_ERRORS, WARNINGS, CONNECTION_ERRORS, FIREWALL, CONFIG_CHANGES, LAST_HOUR,
    UM_AUTH_OK(true), UM_AUTH_FAIL(true), UM_SESSIONS(true), UM_EXPIRY(true);

    fun filter(): LogFilter = when (this) {
        CRITICAL_ERRORS -> LogFilter(source = EventSource.SYSTEM, levels = setOf(EventLevel.CRITICAL, EventLevel.ERROR))
        WARNINGS -> LogFilter(source = EventSource.SYSTEM, levels = setOf(EventLevel.WARNING))
        CONNECTION_ERRORS -> LogFilter(
            source = EventSource.SYSTEM, levels = setOf(EventLevel.CRITICAL, EventLevel.ERROR, EventLevel.WARNING),
            topicsAny = setOf("interface", "ppp", "pppoe", "wireless", "dhcp", "dns")
        )
        FIREWALL -> LogFilter(source = EventSource.SYSTEM, topicsAny = setOf("firewall"))
        CONFIG_CHANGES -> LogFilter(
            source = EventSource.SYSTEM, topicsAny = setOf("system"),
            messageAny = setOf("added by", "changed by", "removed by", "moved by", "enabled by", "disabled by")
        )
        LAST_HOUR -> LogFilter(periodSeconds = 3_600L)
        UM_AUTH_OK -> LogFilter(source = EventSource.USER_MANAGER, kinds = setOf("AUTH_SUCCESS"))
        UM_AUTH_FAIL -> LogFilter(source = EventSource.USER_MANAGER, kinds = setOf("AUTH_FAILURE", "AUTH_REJECTED"))
        UM_SESSIONS -> LogFilter(source = EventSource.USER_MANAGER, kinds = setOf("SESSION_START", "SESSION_END", "SESSION_DROPPED", "SESSION_INFO"))
        UM_EXPIRY -> LogFilter(source = EventSource.USER_MANAGER, kinds = setOf("PACKAGE_EXPIRED", "TIME_EXHAUSTED", "DATA_EXHAUSTED"))
    }
}
