package ps.mgtik.hotspot.domain.logs

/** مستوى الحدث: لسجل النظام يُشتق من وسوم topics (critical/error/warning/info/debug)، ولسجل UM من تصنيف النوع. */
enum class EventLevel { CRITICAL, ERROR, WARNING, INFO, DEBUG, UNKNOWN }

enum class EventSource { SYSTEM, USER_MANAGER, NETWORK }

/**
 * حدث أصلي كما قرأه التطبيق من الراوتر (لا استنتاج فيه). الحقول المستخرجة من نص الرسالة (username/ip في سجل النظام)
 * تُستخرج بنمط صريح ومحافظ فقط؛ وكل استنتاج تحليلي منفصل في [LogInsight].
 * [sequence] = ترتيب القراءة من الراوتر (الأقدم أولاً) لكسر تعادل الأوقات ولترتيب ما لا وقت له.
 * [kind] = اسم LogEventKind لأحداث UM (null لسجل النظام).
 */
data class LogEvent(
    val id: String,
    val source: EventSource,
    val epochSeconds: Long?,
    val timeRaw: String,
    val topics: List<String>,
    val level: EventLevel,
    val message: String,
    val username: String?,
    val ip: String?,
    val service: String?,
    val typeRaw: String?,
    val kind: String?,
    val sessionId: String?,
    val sequence: Int
)

object LogOrdering {
    /** الأحدث أولاً: ما له وقت بالوقت ثم التسلسل، وما بلا وقت بعده بعكس التسلسل (الراوتر يعيد الأقدم أولاً). */
    fun newestFirst(events: List<LogEvent>): List<LogEvent> {
        val withTime = events.filter { it.epochSeconds != null }
            .sortedWith(compareByDescending<LogEvent> { it.epochSeconds }.thenByDescending { it.sequence })
        val without = events.filter { it.epochSeconds == null }.sortedByDescending { it.sequence }
        return withTime + without
    }
}
