package ps.mgtik.hotspot.domain.usage

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class UsageBucketingTest {
    private val H = 3_600_000L

    private fun hours(inc: List<BucketIncrement>) = inc.filter { it.kind == BucketKind.HOUR }.sortedBy { it.bucket }
    private fun days(inc: List<BucketIncrement>) = inc.filter { it.kind == BucketKind.DAY }.sortedBy { it.bucket }

    @Test fun sumOfPiecesEqualsDeltaExactlyAcrossHours() {
        // فترة 10:50 → 12:20 (UTC، إزاحة 0): ثلاث ساعات
        val from = 10 * H + 50 * 60_000L
        val to = 12 * H + 20 * 60_000L
        val inc = UsageBucketing.distribute(from, to, UsageDelta(uploadBytes = 7, downloadBytes = 1_000_003), 0, gap = false)
        val h = hours(inc)
        assertEquals(3, h.size)
        assertEquals(1_000_003L, h.sumOf { it.downloadBytes })
        assertEquals(7L, h.sumOf { it.uploadBytes })
        assertEquals(to - from, h.sumOf { it.observedMs })
        assertTrue(h.all { it.unobservedMs == 0L })
    }

    @Test fun hoursSumToDayExactly() {
        val from = 22 * H
        val to = 26 * H // يعبر منتصف الليل
        val inc = UsageBucketing.distribute(from, to, UsageDelta(0, 4_000_001), 0, gap = false)
        assertEquals(inc.filter { it.kind == BucketKind.HOUR }.sumOf { it.downloadBytes }, inc.filter { it.kind == BucketKind.DAY }.sumOf { it.downloadBytes })
        assertEquals(2, days(inc).size)
    }

    @Test fun offsetShiftsHourAndDayBoundaries() {
        // إزاحة +3:30 (12600ث): 00:00 UTC = 03:30 محلياً → بداية الساعة المحلية 03:00 المحلية = 23:30 UTC السابقة
        val off = 12_600L
        val t = 0L
        assertEquals(-1_800L, UsageBucketing.hourStartEpochSec(t, off))
        assertEquals(0L, UsageBucketing.localDay(t, off))
        // 20:30 UTC = 00:00 محلياً من اليوم التالي
        assertEquals(1L, UsageBucketing.localDay(20 * H + 30 * 60_000L, off))
    }

    @Test fun zeroUsageStillRecordsObservedTimeSoItIsATrueZero() {
        val inc = UsageBucketing.distribute(0L, 5 * 60_000L, UsageDelta.ZERO, 0, gap = false)
        val h = hours(inc)
        assertEquals(1, h.size)
        assertEquals(5 * 60_000L, h[0].observedMs)
        assertEquals(0L, h[0].downloadBytes)
    }

    @Test fun gapIsLumpedAtDetectionHourAndMarkedUnobserved() {
        val from = 0L
        val to = 3 * H + 10 * 60_000L // فجوة ثلاث ساعات وعشر دقائق
        val inc = UsageBucketing.distribute(from, to, UsageDelta(0, 900), 0, gap = true)
        val h = hours(inc)
        assertEquals(4, h.size)
        assertEquals(900L, h.sumOf { it.downloadBytes })
        assertEquals(900L, h.last().downloadBytes)           // كتلة واحدة في ساعة الاكتشاف
        assertTrue(h.dropLast(1).all { it.downloadBytes == 0L })
        assertTrue(h.all { it.observedMs == 0L && it.unobservedMs > 0L })
        assertEquals(to - from, h.sumOf { it.unobservedMs })
    }

    @Test fun emptyOrReversedIntervalProducesNothing() {
        assertTrue(UsageBucketing.distribute(10, 10, UsageDelta(1, 1), 0, false).isEmpty())
        assertTrue(UsageBucketing.distribute(10, 5, UsageDelta(1, 1), 0, false).isEmpty())
    }

    @Test fun shareNeverLosesOrInventsBytes() {
        val out = UsageBucketing.share(1_000_000_007L, listOf(1L, 1L, 1L), 3L)
        assertEquals(1_000_000_007L, out.sum())
        val big = UsageBucketing.share(2_500_000_000_000L, listOf(3_600_000L, 1_000L), 3_601_000L)
        assertEquals(2_500_000_000_000L, big.sum())
    }
}
