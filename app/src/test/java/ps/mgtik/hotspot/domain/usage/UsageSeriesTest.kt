package ps.mgtik.hotspot.domain.usage

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class UsageSeriesTest {
    private val H = 3_600_000L
    private val D = 86_400_000L
    private fun hourRow(startSec: Long, down: Long, obs: Long = H, unobs: Long = 0) = UsageBucketRow(BucketKind.HOUR, startSec, down, 0, obs, unobs)
    private fun dayRow(day: Long, down: Long, obs: Long = D, unobs: Long = 0) = UsageBucketRow(BucketKind.DAY, day, down, 0, obs, unobs)

    @Test fun last24HoursHasExactly24PointsOldestFirstAndMissingIsNotZeroData() {
        val now = 100 * H + 30 * 60_000L // 04:30 اليوم الخامس
        val rows = listOf(hourRow(100 * 3600L, 50, obs = 30 * 60_000L), hourRow(99 * 3600L, 0))
        val pts = UsageSeries.last24Hours(rows, now, 0)
        assertEquals(24, pts.size)
        assertEquals(100 * 3600L, pts.last().start)
        assertEquals(BucketStatus.COMPLETE, pts.last().status) // الجارية: مرصودة 30 من 30 دقيقة منقضية
        assertEquals(BucketStatus.COMPLETE, pts[22].status)    // صفر حقيقي (مرصود)
        assertEquals(0L, pts[22].downloadBytes)
        assertEquals(BucketStatus.MISSING, pts[0].status)      // لا صف = مفقود لا صفر
    }

    @Test fun partialWhenGapOrLowCoverage() {
        assertEquals(BucketStatus.PARTIAL, UsageSeries.status(hourRow(0, 5, obs = H / 2), H))
        assertEquals(BucketStatus.PARTIAL, UsageSeries.status(hourRow(0, 5, obs = H, unobs = 1000), H))
        assertEquals(BucketStatus.PARTIAL, UsageSeries.status(hourRow(0, 5, obs = 0, unobs = H), H))
        assertEquals(BucketStatus.MISSING, UsageSeries.status(null, H))
    }

    @Test fun last7DaysEndsToday() {
        val now = 20 * D + 5 * H
        val pts = UsageSeries.last7Days(listOf(dayRow(20, 10, obs = 5 * H)), now, 0)
        assertEquals(7, pts.size)
        assertEquals(20L, pts.last().start)
        assertEquals(BucketStatus.COMPLETE, pts.last().status)
        assertEquals(14L, pts.first().start)
    }

    @Test fun monthListsDaysOnlyUpToTodayInCurrentMonth() {
        val d = LocalDate.of(2026, 12, 9)
        val now = d.toEpochDay() * D + 12 * H
        assertEquals(9, UsageSeries.month(emptyList(), 2026, 12, now, 0).size)
        assertEquals(31, UsageSeries.month(emptyList(), 2026, 10, now, 0).size)
        assertTrue(UsageSeries.month(emptyList(), 2027, 1, now, 0).isEmpty())
    }

    @Test fun summaryIgnoresMissingDaysInAverageAndFindsPeak() {
        val pts = listOf(
            UsagePoint(1, 100, 0, BucketStatus.COMPLETE),
            UsagePoint(2, 0, 0, BucketStatus.MISSING),
            UsagePoint(3, 300, 0, BucketStatus.PARTIAL)
        )
        val s = UsageSeries.summarize(pts)
        assertEquals(400L, s.totalBytes)
        assertEquals(200L, s.averageBytes) // 400/2 لا 400/3
        assertEquals(3L, s.peak!!.start)
        assertEquals(1, s.incompletePoints)
        assertEquals(2, s.pointsWithData)
    }

    @Test fun summaryOfAllMissingHasNoAverageNorPeak() {
        val s = UsageSeries.summarize(listOf(UsagePoint(1, 0, 0, BucketStatus.MISSING)))
        assertNull(s.averageBytes)
        assertNull(s.peak)
        assertEquals(0L, s.totalBytes)
    }

    @Test fun metricSelectionWorks() {
        val p = UsagePoint(1, 10, 3, BucketStatus.COMPLETE)
        assertEquals(10L, UsageSeries.valueOf(p, UsageMetric.DOWNLOAD))
        assertEquals(3L, UsageSeries.valueOf(p, UsageMetric.UPLOAD))
        assertEquals(13L, UsageSeries.valueOf(p, UsageMetric.TOTAL))
    }

    private fun d(year: Int, month: Int, day: Int) = LocalDate.of(year, month, day).toEpochDay()

    @Test fun monthComparisonUsesSameNumberOfDaysFromPreviousMonth() {
        val now = d(2026, 12, 3) * D + 12 * H // اليوم 3 من ديسمبر → المقارنة بأول 3 أيام من نوفمبر
        val rows = listOf(
            dayRow(d(2026, 12, 1), 100), dayRow(d(2026, 12, 2), 100), dayRow(d(2026, 12, 3), 100, obs = 12 * H),
            dayRow(d(2026, 11, 1), 50), dayRow(d(2026, 11, 2), 50), dayRow(d(2026, 11, 3), 50),
            dayRow(d(2026, 11, 4), 9_999) // خارج النطاق المقارَن
        )
        val c = UsageSeries.compareWithPreviousMonth(rows, 2026, 12, now, 0, UsageMetric.DOWNLOAD)!!
        assertEquals(3, c.days)
        assertEquals(300L, c.currentBytes)
        assertEquals(150L, c.previousBytes)
        assertEquals(100.0, c.percentChange!!, 0.0001)
        assertTrue(c.comparable)
    }

    @Test fun monthComparisonIsNotComparableWhenDaysAreMissing() {
        val now = d(2026, 12, 2) * D + 12 * H
        val rows = listOf(dayRow(d(2026, 12, 1), 10), dayRow(d(2026, 12, 2), 10, obs = 12 * H), dayRow(d(2026, 11, 1), 10))
        val c = UsageSeries.compareWithPreviousMonth(rows, 2026, 12, now, 0, UsageMetric.DOWNLOAD)!!
        assertEquals(false, c.comparable)
        assertEquals(20L, c.currentBytes)
        assertEquals(10L, c.previousBytes)
    }

    @Test fun monthComparisonHasNoPercentWhenPreviousIsAbsentOrZero() {
        val now = d(2026, 12, 2) * D + 12 * H
        val none = UsageSeries.compareWithPreviousMonth(listOf(dayRow(d(2026, 12, 1), 10)), 2026, 12, now, 0, UsageMetric.DOWNLOAD)!!
        assertNull(none.percentChange)
        val zero = UsageSeries.compareWithPreviousMonth(listOf(dayRow(d(2026, 12, 1), 10), dayRow(d(2026, 11, 1), 0), dayRow(d(2026, 11, 2), 0)), 2026, 12, now, 0, UsageMetric.DOWNLOAD)!!
        assertNull(zero.percentChange)
    }

    @Test fun pastMonthComparesFullMonthAgainstPreviousSameSpan() {
        val now = d(2026, 12, 20) * D
        val c = UsageSeries.compareWithPreviousMonth(emptyList(), 2026, 10, now, 0, UsageMetric.DOWNLOAD)!!
        assertEquals(31, c.days) // أكتوبر كاملاً
    }
}
