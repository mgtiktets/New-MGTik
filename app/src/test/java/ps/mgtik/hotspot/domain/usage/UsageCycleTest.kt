package ps.mgtik.hotspot.domain.usage

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** سيناريوهات كاملة من القراءة إلى الخانات: مثال الوثيقة، منع التكرار، الاستمرارية بعد إعادة التشغيل، والفجوات. */
class UsageCycleTest {
    private val H = 3_600_000L
    private val M = 60_000L

    private class FakeStore : UsageStore {
        var cps = HashMap<String, Checkpoint>()
        var st: UsageState? = null
        val buckets = HashMap<Pair<BucketKind, Long>, UsageBucketRow>()
        override suspend fun checkpoints(): Map<String, Checkpoint> = HashMap(cps)
        override suspend fun state(): UsageState? = st
        override suspend fun apply(checkpoints: List<Checkpoint>, increments: List<BucketIncrement>, state: UsageState,
                                   hourCutoffEpochSec: Long, dayCutoff: Long, checkpointCutoffMs: Long) {
            checkpoints.forEach { cps[it.key] = it }
            for (i in increments) {
                val k = i.kind to i.bucket
                val o = buckets[k]
                buckets[k] = UsageBucketRow(i.kind, i.bucket, (o?.downloadBytes ?: 0) + i.downloadBytes, (o?.uploadBytes ?: 0) + i.uploadBytes,
                    (o?.observedMs ?: 0) + i.observedMs, (o?.unobservedMs ?: 0) + i.unobservedMs)
            }
            buckets.keys.removeAll { (kind, b) -> (kind == BucketKind.HOUR && b < hourCutoffEpochSec) || (kind == BucketKind.DAY && b < dayCutoff) }
            cps.values.removeAll { it.lastSeenMs < checkpointCutoffMs }
            st = state
        }
        fun total(kind: BucketKind) = buckets.values.filter { it.kind == kind }.sumOf { it.downloadBytes }
    }

    private fun rd(down: Long, live: Boolean = true, key: String = "s") =
        SessionReading(key, "u", 0, down, live, startedEpochSec = 0L)

    private fun cycle(store: FakeStore, at: Long, vararg reads: SessionReading) =
        runBlocking { UsageCycle.run(store, reads.toList(), at, 0L, 0L, 100L) }

    @Test fun documentExampleYields160NotSum() {
        val s = FakeStore()
        // 10:00 أساس، ثم 11:00/12:00/13:00 (فترات ساعة سليمة)
        cycle(s, 10 * H, rd(100)); cycle(s, 11 * H, rd(150)); cycle(s, 12 * H, rd(230)); cycle(s, 13 * H, rd(260))
        assertEquals(160L, s.total(BucketKind.HOUR))
        assertEquals(160L, s.total(BucketKind.DAY))
        val hours = s.buckets.values.filter { it.kind == BucketKind.HOUR }.sortedBy { it.bucket }.map { it.downloadBytes }
        assertEquals(listOf(50L, 80L, 30L), hours) // 10–11، 11–12، 12–13
    }

    @Test fun firstCollectionOnlySetsBaselineAndWritesNoBuckets() {
        val s = FakeStore()
        val out = cycle(s, 10 * H, rd(999)) as UsageCycleOutcome.Applied
        assertTrue(out.firstEver)
        assertTrue(s.buckets.isEmpty())
        assertEquals(10 * H, s.st!!.lastCollectionMs)
    }

    @Test fun replayingTheSameSampleDoesNotDoubleCount() {
        val s = FakeStore()
        cycle(s, 10 * H, rd(100)); cycle(s, 11 * H, rd(150))
        val again = cycle(s, 11 * H, rd(150))
        assertTrue(again is UsageCycleOutcome.StaleSample)
        val older = cycle(s, 10 * H + 30 * M, rd(500))
        assertTrue(older is UsageCycleOutcome.StaleSample)
        assertEquals(50L, s.total(BucketKind.HOUR))
    }

    @Test fun stateSurvivesRestartBecauseItLivesInTheStore() {
        val s = FakeStore()
        cycle(s, 10 * H, rd(100)); cycle(s, 11 * H, rd(150))
        // "إعادة تشغيل": نفس المخزن، حالة المحرك لا ذاكرة له
        cycle(s, 12 * H, rd(230))
        assertEquals(130L, s.total(BucketKind.HOUR))
    }

    @Test fun longOutageIsFlaggedIncompleteAndLumpedNotSpreadAsZeros() {
        val s = FakeStore()
        cycle(s, 10 * H, rd(100))
        val out = cycle(s, 14 * H, rd(500)) as UsageCycleOutcome.Applied // فجوة 4 ساعات
        assertTrue(out.gap)
        val hours = s.buckets.values.filter { it.kind == BucketKind.HOUR }.sortedBy { it.bucket }
        assertEquals(400L, hours.sumOf { it.downloadBytes })
        assertEquals(400L, hours.last().downloadBytes)
        assertTrue(hours.all { it.observedMs == 0L && it.unobservedMs > 0L })
        // لا تظهر أصفاراً مكتملة: كلها PARTIAL
        assertTrue(hours.all { UsageSeries.status(it, H) == BucketStatus.PARTIAL })
    }

    @Test fun sessionEndingAndNewSessionInSameCycleAreBothAccountedOnce() {
        val s = FakeStore()
        cycle(s, 10 * H, rd(100, key = "a"))
        // a تنتهي بـ 160، وجلسة b تبدأ بعد آخر جمع (started=10H+1M) بـ 40
        val bNew = SessionReading("b", "u", 0, 40, true, startedEpochSec = (10 * H + M) / 1000)
        cycle(s, 11 * H, rd(160, live = false, key = "a"), bNew)
        assertEquals(100L, s.total(BucketKind.HOUR)) // 60 + 40
        // الدورة التالية: a مسوّاة، b تنمو 40→70
        cycle(s, 12 * H, rd(999, live = false, key = "a"), SessionReading("b", "u", 0, 70, true, (10 * H + M) / 1000))
        assertEquals(130L, s.total(BucketKind.HOUR))
    }

    @Test fun counterResetMidwayNeverGoesNegative() {
        val s = FakeStore()
        cycle(s, 10 * H, rd(1000)); cycle(s, 11 * H, rd(1200)); cycle(s, 12 * H, rd(50)); cycle(s, 13 * H, rd(80))
        assertEquals(200L + 30L, s.total(BucketKind.HOUR)) // 200، ثم إعادة ضبط (0)، ثم 30
    }

    @Test fun usageCrossingMidnightSplitsAcrossDaysButTotalIsExact() {
        val s = FakeStore()
        cycle(s, 23 * H + 50 * M, rd(0)); cycle(s, 24 * H + 10 * M, rd(2_000)) // 23:50 → 00:10 (فترة سليمة 20 دقيقة تعبر منتصف الليل)
        val days = s.buckets.values.filter { it.kind == BucketKind.DAY }.sortedBy { it.bucket }
        assertEquals(2, days.size)
        assertEquals(2_000L, days.sumOf { it.downloadBytes })
        assertEquals(1_000L, days[0].downloadBytes)
    }

    @Test fun retentionPrunesOldHourlyButKeepsDaily() {
        val s = FakeStore()
        cycle(s, 0L, rd(0))
        cycle(s, 30 * M, rd(10))
        // بعد 5 أيام: الساعي القديم يُحذف واليومي يبقى
        cycle(s, 5 * 24 * H, rd(10))
        cycle(s, 5 * 24 * H + 5 * M, rd(20))
        assertTrue(s.buckets.keys.none { it.first == BucketKind.HOUR && it.second == 0L })
        assertTrue(s.buckets.keys.any { it.first == BucketKind.DAY && it.second == 0L })
    }
}
