package ps.mgtik.hotspot.domain.logs

/** استنتاج تحليلي: يُعرض دائماً منفصلاً عن الأحداث الأصلية ومعلَّماً بأنه مشتق من أحداث مقروءة. */
sealed interface LogInsight {
    data class Repeated(val sample: LogEvent, val count: Int, val firstSeen: Long?, val lastSeen: Long?) : LogInsight
    data class AuthFailureSpike(val windowSeconds: Long, val current: Int, val baselinePerWindow: Double) : LogInsight
}

data class LogOverviewStats(
    val total: Int, val system: Int, val userManager: Int,
    val errors: Int, val warnings: Int,
    val authOk: Int, val authFail: Int, val sessionEvents: Int,
    val lastEpoch: Long?, val perHour: Double?
)

data class PeriodComparison(val current: Int, val previous: Int) {
    val delta: Int get() = current - previous
}

object LogAnalytics {
    private val IPV4 = Regex("""\b\d{1,3}(?:\.\d{1,3}){3}\b""")
    private val MAC = Regex("""\b[0-9A-Fa-f]{2}(?:[:-][0-9A-Fa-f]{2}){5}\b""")
    private val DIGITS = Regex("""\d+""")
    private val SPACES = Regex("""\s+""")
    private val UM_FAIL_KINDS = setOf("AUTH_FAILURE", "AUTH_REJECTED")
    private val SESSION_KINDS = setOf("SESSION_START", "SESSION_END", "SESSION_DROPPED", "SESSION_INFO")

    /** رسالة بلا عناوين وأرقام متغيرة، لتجميع الأسطر المتشابهة. */
    fun normalizeMessage(m: String): String =
        m.lowercase().replace(MAC, "<mac>").replace(IPV4, "<ip>").replace(DIGITS, "#").replace(SPACES, " ").trim()

    fun isAuthFailure(e: LogEvent): Boolean =
        (e.source == EventSource.USER_MANAGER && e.kind in UM_FAIL_KINDS) ||
            (e.source == EventSource.SYSTEM && e.message.lowercase().contains("login failed"))

    fun overview(events: List<LogEvent>): LogOverviewStats {
        val times = events.mapNotNull { it.epochSeconds }
        val last = times.maxOrNull()
        val first = times.minOrNull()
        val perHour = if (last != null && first != null && last > first && times.size > 1) times.size * 3_600.0 / (last - first) else null
        return LogOverviewStats(
            total = events.size,
            system = events.count { it.source == EventSource.SYSTEM },
            userManager = events.count { it.source == EventSource.USER_MANAGER },
            errors = events.count { it.level == EventLevel.ERROR || it.level == EventLevel.CRITICAL },
            warnings = events.count { it.level == EventLevel.WARNING },
            authOk = events.count { it.source == EventSource.USER_MANAGER && it.kind == "AUTH_SUCCESS" },
            authFail = events.count { it.source == EventSource.USER_MANAGER && it.kind in UM_FAIL_KINDS },
            sessionEvents = events.count { it.source == EventSource.USER_MANAGER && it.kind in SESSION_KINDS },
            lastEpoch = last, perHour = perHour
        )
    }

    fun repeated(events: List<LogEvent>, minCount: Int = 3, limit: Int = 10): List<LogInsight.Repeated> =
        events.groupBy { it.source.name + "|" + normalizeMessage(it.message) }
            .values.filter { it.size >= minCount }
            .map { g ->
                val times = g.mapNotNull { it.epochSeconds }
                LogInsight.Repeated(g.maxByOrNull { it.sequence }!!, g.size, times.minOrNull(), times.maxOrNull())
            }
            .sortedByDescending { it.count }.take(limit)

    /** ارتفاع فشل المصادقة: نافذة أخيرة مقابل متوسط النوافذ السابقة (حتى 6). null = لا ارتفاع أو بيانات لا تكفي. */
    fun authFailureSpike(events: List<LogEvent>, windowSeconds: Long = 600L, factor: Double = 3.0, minCount: Int = 5): LogInsight.AuthFailureSpike? {
        val end = events.mapNotNull { it.epochSeconds }.maxOrNull() ?: return null
        val start = events.mapNotNull { it.epochSeconds }.minOrNull() ?: return null
        val fails = events.filter { isAuthFailure(it) && it.epochSeconds != null }
        val current = fails.count { it.epochSeconds!! > end - windowSeconds }
        val usable = minOf(6, ((end - start) / windowSeconds).toInt() - 1)
        if (usable < 1) return null
        val priorStart = end - windowSeconds * (usable + 1)
        val prior = fails.count { it.epochSeconds!! > priorStart && it.epochSeconds!! <= end - windowSeconds }
        val baseline = prior.toDouble() / usable
        return if (current >= minCount && current >= factor * maxOf(baseline, 1.0)) LogInsight.AuthFailureSpike(windowSeconds, current, baseline) else null
    }

    /** مقارنة عدد الأحداث (المطابقة للمرشح) بين الفترة الأخيرة والتي قبلها بالطول نفسه، بمحور [nowEpoch]. */
    fun comparePeriods(events: List<LogEvent>, nowEpoch: Long, periodSeconds: Long): PeriodComparison {
        val cur = events.count { val t = it.epochSeconds; t != null && t > nowEpoch - periodSeconds && t <= nowEpoch }
        val prev = events.count { val t = it.epochSeconds; t != null && t > nowEpoch - 2 * periodSeconds && t <= nowEpoch - periodSeconds }
        return PeriodComparison(cur, prev)
    }

    /**
     * أحداث مصدرٍ ما موجودة لكن لا وقت حقيقياً لأي منها (مثلاً فشلت قراءة ساعة الراوتر): كل ما يعتمد على الزمن
     * (مرشح الفترة، المقارنة، ارتفاع الفشل، المعدل) سيكون فارغاً، فتُعرض الواجهة تنبيهاً بدل نتيجة فارغة غامضة.
     */
    fun timeUnavailable(events: List<LogEvent>, source: EventSource): Boolean {
        val of = events.filter { it.source == source }
        return of.isNotEmpty() && of.none { it.epochSeconds != null }
    }
}
