package ps.mgtik.hotspot.domain.umengine

enum class EventType { LOGIN, LOGIN_FAILED, LOGOUT, EXPIRED, OTHER }

/** نوع الإثبات: حدث قرأناه حرفياً من Log، أو مستنتج من جلسة، أو غير مؤكد. لا تُنشأ أحداث افتراضية. */
enum class Evidence { LOG_NATIVE, SESSION_DERIVED, UNCONFIRMED }

data class ActivityEvent(
    val eventId: String,
    val username: String,
    val eventType: EventType,
    val eventTime: Long?,
    val source: String,
    val description: String,
    val relatedSessionId: String?,
    val evidence: Evidence
)

/** سطر سجل خام من RouterOS Log (وقت epoch إن حُوِّل بنجاح، وإلا null). */
data class RawLogEvent(val id: String, val timeEpoch: Long?, val topics: String, val message: String)

data class TimelineResult(
    val events: List<ActivityEvent>,
    /** أسطر سجل قُرئت لكن لا تذكر اسم المستخدم فلم تُنسب إليه (لا تخمين بالتوقيت). */
    val unattributedLogs: Int
)

object ActivityTimeline {
    /** نافذة اعتبار حدث مستنتج من جلسة هو نفسه حدث السجل الأصلي (ثوانٍ). */
    const val DEDUPE_WINDOW_SECONDS = 120L

    fun mentions(message: String, username: String): Boolean =
        username.isNotBlank() && Regex("(?<![A-Za-z0-9_.@-])" + Regex.escape(username) + "(?![A-Za-z0-9_.@-])", RegexOption.IGNORE_CASE).containsMatchIn(message)

    fun classify(message: String): EventType {
        val m = message.lowercase()
        return when {
            "fail" in m || "invalid" in m || "reject" in m || "denied" in m -> EventType.LOGIN_FAILED
            "logged out" in m || "logout" in m || "disconnect" in m -> EventType.LOGOUT
            "expire" in m -> EventType.EXPIRED
            "logged in" in m || "login" in m || "authorized" in m -> EventType.LOGIN
            else -> EventType.OTHER
        }
    }

    fun build(username: String, logs: List<RawLogEvent>, sessions: List<UserSession>): TimelineResult {
        val own = logs.filter { mentions(it.message, username) }
        val native = own.map {
            ActivityEvent("log:${it.id}", username, classify(it.message), it.timeEpoch, "router-log", it.message, null, Evidence.LOG_NATIVE)
        }
        val derived = sessions.flatMap { s ->
            val unconfirmed = s.kind == SessionKind.UNCONFIRMED_OPEN
            val ev = if (unconfirmed) Evidence.UNCONFIRMED else Evidence.SESSION_DERIVED
            buildList {
                s.raw.fromEpoch?.let { add(ActivityEvent("sess:${s.key}:start", username, EventType.LOGIN, it, "um-session", "Session started", s.key, ev)) }
                s.raw.tillEpoch?.let { add(ActivityEvent("sess:${s.key}:stop", username, EventType.LOGOUT, it, "um-session", s.raw.terminateCause?.let { c -> "Session ended ($c)" } ?: "Session ended", s.key, Evidence.SESSION_DERIVED)) }
            }
        }
        // حدث السجل الأصلي يغلب المستنتج المطابق له (نفس النوع، ضمن النافذة)، ويُربط بالجلسة بدل تكرار الحدث
        val nativeLinked = native.toMutableList()
        val keptDerived = derived.filter { d ->
            val idx = nativeLinked.indexOfFirst { n ->
                n.eventType == d.eventType && n.eventTime != null && d.eventTime != null && kotlin.math.abs(n.eventTime - d.eventTime) <= DEDUPE_WINDOW_SECONDS
            }
            if (idx >= 0) { nativeLinked[idx] = nativeLinked[idx].copy(relatedSessionId = d.relatedSessionId); false } else true
        }
        val all = (nativeLinked + keptDerived).sortedByDescending { it.eventTime ?: Long.MIN_VALUE }
        return TimelineResult(all, logs.size - own.size)
    }
}
