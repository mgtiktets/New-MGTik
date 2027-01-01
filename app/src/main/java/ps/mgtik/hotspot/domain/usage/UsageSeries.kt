package ps.mgtik.hotspot.domain.usage

import java.time.LocalDate

/** حالة بيانات الخانة: COMPLETE مرصودة بالكامل، PARTIAL تخلّلها نقص، MISSING لا بيانات (ليست صفراً). */
enum class BucketStatus { COMPLETE, PARTIAL, MISSING }

/** نقطة رسم. [start] = بداية الخانة (ساعة: epoch ثوانٍ UTC، يوم: رقم اليوم المحلي). */
data class UsagePoint(
    val start: Long,
    val downloadBytes: Long,
    val uploadBytes: Long,
    val status: BucketStatus
) {
    val totalBytes: Long get() = downloadBytes + uploadBytes
    val hasData: Boolean get() = status != BucketStatus.MISSING
}

enum class UsageMetric { DOWNLOAD, UPLOAD, TOTAL }

data class UsageSummary(
    val totalBytes: Long,
    val peak: UsagePoint?,
    /** متوسط الخانة (يوم) على الخانات التي لها بيانات فقط؛ null إن لم توجد. الخانات المفقودة لا تُحسب أصفاراً. */
    val averageBytes: Long?,
    val pointsWithData: Int,
    val incompletePoints: Int
)

/** نتيجة [UsageSeries.compareWithPreviousMonth]. [percentChange] null = لا مقارنة ذات معنى (بيانات ناقصة أو السابق صفر). */
data class MonthComparison(
    val days: Int,
    val currentBytes: Long,
    val previousBytes: Long,
    val currentHasData: Boolean,
    val previousHasData: Boolean,
    val comparable: Boolean,
    val percentChange: Double?
)

/**
 * UsageSeries - بناء السلاسل المعروضة من الخانات المخزَّنة (دوال نقية): 24 ساعة، 7 أيام، أيام شهر، مع تمييز الصفر الحقيقي عن المفقود.
 * الخانة الجارية (لم تكتمل بعد) تُقيَّم نسبةً لما انقضى منها لا لطولها الكامل.
 */
object UsageSeries {
    private const val HOUR_MS = 3_600_000L
    private const val DAY_MS = 86_400_000L
    /** أقل نسبة رصد لاعتبار الخانة مكتملة (يتسامح مع تأخر أول/آخر جمع داخلها). */
    private const val COMPLETE_RATIO = 0.9

    fun status(row: UsageBucketRow?, expectedMs: Long): BucketStatus = when {
        row == null -> BucketStatus.MISSING
        row.observedMs == 0L && row.unobservedMs == 0L -> BucketStatus.MISSING
        row.observedMs == 0L -> BucketStatus.PARTIAL // فجوة فقط: بيانات كتلة مؤجَّلة لا رصد
        row.unobservedMs == 0L && row.observedMs >= expectedMs * COMPLETE_RATIO -> BucketStatus.COMPLETE
        else -> BucketStatus.PARTIAL
    }

    /** آخر 24 ساعة منتهية بالساعة الجارية (الأقدم أولاً). */
    fun last24Hours(rows: List<UsageBucketRow>, nowMs: Long, offsetSeconds: Long): List<UsagePoint> {
        val byHour = rows.filter { it.kind == BucketKind.HOUR }.associateBy { it.bucket }
        val currentStart = UsageBucketing.hourStartEpochSec(nowMs, offsetSeconds)
        return (23 downTo 0).map { i ->
            val start = currentStart - i * 3600L
            val row = byHour[start]
            val elapsed = if (i == 0) (nowMs - start * 1000L).coerceIn(1L, HOUR_MS) else HOUR_MS
            point(start, row, elapsed)
        }
    }

    /** آخر 7 أيام محلية منتهية باليوم الجاري (الأقدم أولاً). */
    fun last7Days(rows: List<UsageBucketRow>, nowMs: Long, offsetSeconds: Long): List<UsagePoint> {
        val today = UsageBucketing.localDay(nowMs, offsetSeconds)
        return daysRange(rows, today - 6, today, nowMs, offsetSeconds)
    }

    /** كل أيام شهر ([year]/[month] 1..12). الأيام المستقبلية تُحذف من النهاية فلا تُعرض خانات لم تأتِ بعد. */
    fun month(rows: List<UsageBucketRow>, year: Int, month: Int, nowMs: Long, offsetSeconds: Long): List<UsagePoint> {
        val first = LocalDate.of(year, month, 1)
        val firstDay = first.toEpochDay()
        val lastDay = first.plusMonths(1).toEpochDay() - 1
        val today = UsageBucketing.localDay(nowMs, offsetSeconds)
        val end = minOf(lastDay, today)
        return if (end < firstDay) emptyList() else daysRange(rows, firstDay, end, nowMs, offsetSeconds)
    }

    /**
     * مقارنة عادلة: أيام الشهر المحدد المنقضية (حتى اليوم إن كان الجاري، أو كله إن كان ماضياً) مقابل **نفس عدد الأيام** من الشهر السابق له.
     * النسبة تُحسب فقط إن كان للطرفين بيانات والسابق > 0؛ و[comparable] false إن كان في أي من الفترتين أيام بلا بيانات (المقارنة تقريبية).
     */
    fun compareWithPreviousMonth(
        rows: List<UsageBucketRow>, year: Int, month: Int, nowMs: Long, offsetSeconds: Long, metric: UsageMetric
    ): MonthComparison? {
        val cur = month(rows, year, month, nowMs, offsetSeconds)
        if (cur.isEmpty()) return null
        val span = cur.size
        val prevFirst = LocalDate.of(year, month, 1).minusMonths(1)
        val prevAll = daysRange(rows, prevFirst.toEpochDay(), prevFirst.toEpochDay() + minOf(span, prevFirst.lengthOfMonth()) - 1, Long.MAX_VALUE / 4, offsetSeconds)
        val curTotal = cur.filter { it.hasData }.sumOf { valueOf(it, metric) }
        val prevTotal = prevAll.filter { it.hasData }.sumOf { valueOf(it, metric) }
        val curHas = cur.any { it.hasData }
        val prevHas = prevAll.any { it.hasData }
        val comparable = cur.all { it.hasData } && prevAll.size == span && prevAll.all { it.hasData }
        val percent = if (curHas && prevHas && prevTotal > 0L) ((curTotal - prevTotal) * 100.0 / prevTotal) else null
        return MonthComparison(span, curTotal, prevTotal, curHas, prevHas, comparable, percent)
    }

    private fun daysRange(rows: List<UsageBucketRow>, fromDay: Long, toDay: Long, nowMs: Long, offsetSeconds: Long): List<UsagePoint> {
        val byDay = rows.filter { it.kind == BucketKind.DAY }.associateBy { it.bucket }
        val today = UsageBucketing.localDay(nowMs, offsetSeconds)
        return (fromDay..toDay).map { day ->
            val elapsed = if (day == today) (nowMs - UsageBucketing.dayStartMs(day, offsetSeconds)).coerceIn(1L, DAY_MS) else DAY_MS
            point(day, byDay[day], elapsed)
        }
    }

    private fun point(start: Long, row: UsageBucketRow?, expectedMs: Long) =
        UsagePoint(start, row?.downloadBytes ?: 0L, row?.uploadBytes ?: 0L, status(row, expectedMs))

    fun valueOf(p: UsagePoint, metric: UsageMetric): Long = when (metric) {
        UsageMetric.DOWNLOAD -> p.downloadBytes
        UsageMetric.UPLOAD -> p.uploadBytes
        UsageMetric.TOTAL -> p.totalBytes
    }

    fun summarize(points: List<UsagePoint>, metric: UsageMetric = UsageMetric.DOWNLOAD): UsageSummary {
        val withData = points.filter { it.hasData }
        val total = withData.sumOf { valueOf(it, metric) }
        return UsageSummary(
            totalBytes = total,
            peak = withData.maxByOrNull { valueOf(it, metric) }?.takeIf { valueOf(it, metric) > 0L },
            averageBytes = if (withData.isEmpty()) null else total / withData.size,
            pointsWithData = withData.size,
            incompletePoints = points.count { it.status == BucketStatus.PARTIAL }
        )
    }
}
