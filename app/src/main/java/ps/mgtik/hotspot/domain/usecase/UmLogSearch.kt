package ps.mgtik.hotspot.domain.usecase

import ps.mgtik.hotspot.domain.model.LogCategory
import ps.mgtik.hotspot.domain.model.LogEventKind
import ps.mgtik.hotspot.domain.model.LogServerFilter
import ps.mgtik.hotspot.domain.model.UmLogEntry
import ps.mgtik.hotspot.domain.model.UmLogRaw
import java.time.ZoneId

/**
 * معايير بحث سجلات User Manager. لا شيء منها يُنفَّذ إلا بضغط المستخدم على «بحث».
 * - [username] و[rawType]: مساواة تامة؛ تُدفع إلى الراوتر متى ثبت اسم الحقل على هذا الراوتر (طلب مرشَّح)، وإلا تُطبَّق محلياً.
 * - الباقي (كلمة، تصنيف، نوع الحدث المصنَّف، فترة): محلي بعد القراءة، لأن RouterOS API لا يوفّر مقارنة نصية جزئية
 *   ولا مقارنة زمنية مثبتة على v6.49.23، والتصنيف استنتاج من التطبيق لا حقل في الراوتر.
 */
data class UmLogQuery(
    val username: String? = null,
    val rawType: String? = null,
    val keyword: String? = null,
    val category: LogCategory? = null,
    val kind: LogEventKind? = null,
    val period: LogPeriod = LogPeriod.ALL
) {
    /** المعايير بعد التنظيف (الفراغ = غير محدد)، ليُقارَن بها ما نُفِّذ فعلاً. */
    fun normalized() = copy(
        username = username?.trim()?.takeIf { it.isNotEmpty() },
        rawType = rawType?.trim()?.takeIf { it.isNotEmpty() },
        keyword = keyword?.trim()?.takeIf { it.isNotEmpty() }
    )

    /** عدد المعايير المحددة؛ 0 = لا بحث (قراءة كل السجل ممنوعة من الواجهة). */
    val activeCount: Int get() = normalized().let { q ->
        listOfNotNull(q.username, q.rawType, q.keyword, q.category, q.kind, q.period.takeIf { it != LogPeriod.ALL }).size
    }
}

/** نتيجة بحث: [entries] الأحدث أولاً بعد كل المرشحات. */
data class UmLogSearchResult(
    val entries: List<UmLogEntry>,
    /** عدد المطابقات قبل سقف [UmLogSearch.MAX_RESULTS]. */
    val matched: Int,
    /** عدد الصفوف التي نقلها الراوتر فعلاً لهذا البحث. */
    val totalRead: Int,
    val truncated: Boolean,
    val source: String,
    val readAtMillis: Long,
    /** المرشحات التي نفّذها الراوتر نفسه. */
    val routerFiltered: Set<LogServerFilter>,
    /** false = الفترة طُلبت ولم تُطبَّق لتعذّر قراءة ساعة الراوتر. */
    val periodApplied: Boolean,
    val query: UmLogQuery
)

object UmLogSearch {
    const val MAX_RESULTS = 2_000

    /** تحويل الصفوف الخام إلى نتيجة بحث: يُحلَّل كل ما نُقل (بلا اقتطاع مسبق) ثم تُطبَّق المرشحات المتبقية محلياً. */
    fun run(raw: UmLogRaw, query: UmLogQuery, nowEpochSeconds: Long, readAtMillis: Long, zone: ZoneId): UmLogSearchResult {
        val q = query.normalized()
        val batch = UmLogParser.parse(raw, nowEpochSeconds, readAtMillis, maxEntries = Int.MAX_VALUE)
        val periodApplied = q.period == LogPeriod.ALL || batch.timesResolved
        val range = if (periodApplied) q.period.range(nowEpochSeconds, zone) else null
        val kw = q.keyword?.lowercase()
        val matches = batch.entries.filter { e ->
            (q.username == null || LogServerFilter.USER in raw.appliedOnRouter || e.username.equals(q.username, ignoreCase = true)) &&
                (q.rawType == null || LogServerFilter.TYPE in raw.appliedOnRouter || e.typeRaw.equals(q.rawType, ignoreCase = true)) &&
                (q.category == null || e.category == q.category) &&
                (q.kind == null || e.kind == q.kind) &&
                (range == null || e.epochSeconds?.let { it in range } == true) &&
                (kw == null || listOf(e.username, e.message, e.userAddress, e.callingStationId, e.sessionId).any { it?.lowercase()?.contains(kw) == true })
        }
        return UmLogSearchResult(
            entries = matches.take(MAX_RESULTS), matched = matches.size, totalRead = raw.rows.size,
            truncated = matches.size > MAX_RESULTS, source = raw.source, readAtMillis = readAtMillis,
            routerFiltered = raw.appliedOnRouter, periodApplied = periodApplied, query = q
        )
    }
}
