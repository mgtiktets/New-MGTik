package ps.mgtik.hotspot.domain.cleanup

/** نوع التصنيف المعروض في المعاينة. */
enum class BreakdownKind { STATE, PROFILE, AGE, LEVEL }

/** مفاتيح شرائح العمر (ترتيبها ثابت) + [UNKNOWN] لغير المقروء. */
object AgeBucket {
    const val D7 = "D7"
    const val D30 = "D30"
    const val D90 = "D90"
    const val D90P = "D90P"
    const val UNKNOWN = "UNKNOWN"
    val ordered = listOf(D7, D30, D90, D90P, UNKNOWN)

    fun of(ageSeconds: Long?): String = when {
        ageSeconds == null -> UNKNOWN
        ageSeconds < 7 * 86_400L -> D7
        ageSeconds < 30 * 86_400L -> D30
        ageSeconds < 90 * 86_400L -> D90
        else -> D90P
    }
}

data class BreakdownBucket(val key: String, val count: Int)

/** تصنيف واحد: [buckets] غير فارغة دائماً ومجموع عدّها = عدد العناصر القابلة للحذف. */
data class Breakdown(val kind: BreakdownKind, val buckets: List<BreakdownBucket>)

/** تحليل المعاينة: [usageBytes] مجموع الاستهلاك المرتبط بالعناصر القابلة للحذف (null = لا ينطبق على النوع). */
data class CleanupAnalysis(val eligibleCount: Int, val breakdowns: List<Breakdown>, val usageBytes: Long?)

/**
 * يحلل العناصر القابلة للحذف (غير المحمية) في المعاينة: تصنيف بالحالة/الباقة/العمر/المستوى بحسب النوع.
 * القيمة غير المقروءة تُصنَّف [AgeBucket.UNKNOWN] ولا تُنسب لفئة أخرى. نقي.
 */
object CleanupAnalyzer {
    const val UNKNOWN = "UNKNOWN"
    private const val MAX_PROFILES = 6

    fun analyze(preview: CleanupPreview): CleanupAnalysis {
        val items = preview.eligible
        val out = ArrayList<Breakdown>()
        when (preview.target) {
            CleanupTarget.USERS -> {
                out += byState(items, CleanupField.USER_STATE)
                out += byProfile(items, CleanupField.USER_PROFILE)
                out += byAge(items) { it.num(CleanupField.USER_LAST_SEEN_AGE) }
            }
            CleanupTarget.HOTSPOT_USERS -> {
                out += byState(items, CleanupField.HS_USER_STATE)
                out += byProfile(items, CleanupField.HS_USER_PROFILE)
            }
            CleanupTarget.SESSIONS -> out += byAge(items) { it.num(CleanupField.SESSION_ENDED_AGE) ?: it.num(CleanupField.SESSION_AGE) }
            CleanupTarget.ROUTER_LOGS -> {
                out += byLevel(items)
                out += byAge(items) { it.num(CleanupField.LOG_AGE) }
            }
            CleanupTarget.LOGS -> Unit
        }
        val usage = when (preview.target) {
            CleanupTarget.USERS -> items.sumOf { it.num(CleanupField.USER_TOTAL_BYTES) ?: 0L }
            CleanupTarget.SESSIONS -> items.sumOf { it.num(CleanupField.SESSION_BYTES) ?: 0L }
            CleanupTarget.HOTSPOT_USERS -> items.sumOf { it.num(CleanupField.HS_USER_TOTAL_BYTES) ?: 0L }
            else -> null
        }
        return CleanupAnalysis(items.size, out.filter { it.buckets.isNotEmpty() }, usage)
    }

    private fun byState(items: List<CleanupItem>, f: CleanupField): Breakdown =
        Breakdown(BreakdownKind.STATE, items.groupingBy { it.state(f) ?: UNKNOWN }.eachCount().map { BreakdownBucket(it.key, it.value) }.sortedByDescending { it.count })

    private fun byProfile(items: List<CleanupItem>, f: CleanupField): Breakdown {
        val all = items.groupingBy { it.text(f) ?: UNKNOWN }.eachCount().map { BreakdownBucket(it.key, it.value) }.sortedByDescending { it.count }
        return Breakdown(BreakdownKind.PROFILE, all.take(MAX_PROFILES))
    }

    private fun byLevel(items: List<CleanupItem>): Breakdown =
        Breakdown(BreakdownKind.LEVEL, items.groupingBy { it.state(CleanupField.LOG_LEVEL) ?: UNKNOWN }.eachCount().map { BreakdownBucket(it.key, it.value) }.sortedByDescending { it.count })

    private fun byAge(items: List<CleanupItem>, age: (CleanupItem) -> Long?): Breakdown {
        val counts = items.groupingBy { AgeBucket.of(age(it)) }.eachCount()
        return Breakdown(BreakdownKind.AGE, AgeBucket.ordered.mapNotNull { k -> counts[k]?.let { BreakdownBucket(k, it) } })
    }
}
