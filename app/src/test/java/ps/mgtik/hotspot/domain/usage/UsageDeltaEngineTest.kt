package ps.mgtik.hotspot.domain.usage

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** القلب الرياضي: الفروق لا المجاميع، لا احتساب مزدوج، إعادة الضبط، الجلسات الجديدة/المنتهية. */
class UsageDeltaEngineTest {
    private fun r(key: String, up: Long, down: Long, live: Boolean = true, started: Long? = null) =
        SessionReading(key, "u", up, down, live, started)

    private fun run(prev: Map<String, Checkpoint>, reads: List<SessionReading>, now: Long, last: Long?) =
        UsageDeltaEngine.process(prev, reads, now, last)

    private fun state(res: UsageDeltaEngine.Result) = res.checkpoints.associateBy { it.key }

    @Test fun cumulativeCountersYieldDifferencesNotSums() {
        // مثال الوثيقة: 100 → 150 → 230 → 260 = 160 وليس 740
        var prev = emptyMap<String, Checkpoint>()
        var total = 0L
        var last: Long? = null
        // قراءة أولى = أساس (الجلسة بدأت قبل أول جمع)
        for ((i, c) in listOf(100L, 150L, 230L, 260L).withIndex()) {
            val res = run(prev, listOf(r("s", 0, c, started = 0L)), now = (i + 1) * 3_600_000L, last = last)
            total += res.delta.downloadBytes
            prev = state(res); last = (i + 1) * 3_600_000L
        }
        assertEquals(160L, total)
    }

    @Test fun equalCountersRecordNothing() {
        val cp = Checkpoint("s", "u", 5, 100, 0, false)
        val res = run(mapOf("s" to cp), listOf(r("s", 5, 100)), 1000, 500)
        assertTrue(res.delta.isZero)
    }

    @Test fun decreaseIsResetWithNewBaselineAndNoNegativeDelta() {
        val cp = Checkpoint("s", "u", 50, 1000, 0, false)
        val res = run(mapOf("s" to cp), listOf(r("s", 60, 20)), 1000, 500)
        assertEquals(10L, res.delta.uploadBytes) // الاتجاه الذي زاد يُحتسب
        assertEquals(0L, res.delta.downloadBytes) // الذي انخفض: لا فرق سالب
        assertEquals(1, res.resets)
        assertEquals(20L, state(res)["s"]!!.downloadBytes) // أساس جديد
    }

    @Test fun unknownSessionStartedBeforeLastCollectionIsBaselineOnly() {
        val res = run(emptyMap(), listOf(r("old", 10, 500, started = 100L)), nowMs(), last = 400_000L)
        assertTrue(res.delta.isZero)
        assertEquals(1, res.baselines)
        assertEquals(500L, state(res)["old"]!!.downloadBytes)
    }

    @Test fun unknownSessionStartedAfterLastCollectionIsCountedInFull() {
        val res = run(emptyMap(), listOf(r("new", 10, 500, started = 500L)), nowMs(), last = 400_000L)
        assertEquals(500L, res.delta.downloadBytes)
        assertEquals(10L, res.delta.uploadBytes)
    }

    @Test fun unknownStartTimeIsNeverCounted() {
        val res = run(emptyMap(), listOf(r("x", 10, 500, started = null)), nowMs(), last = 400_000L)
        assertTrue(res.delta.isZero)
    }

    @Test fun firstEverCollectionOnlySetsBaselines() {
        val res = run(emptyMap(), listOf(r("a", 1, 99, started = 1_000_000L)), nowMs(), last = null)
        assertTrue(res.delta.isZero)
        assertEquals(1, res.baselines)
    }

    @Test fun endedKnownSessionRecordsFinalDeltaThenSettles() {
        val cp = Checkpoint("s", "u", 0, 100, 0, false)
        val res = run(mapOf("s" to cp), listOf(r("s", 0, 160, live = false)), 1000, 500)
        assertEquals(60L, res.delta.downloadBytes)
        assertTrue(state(res)["s"]!!.settled)
        assertEquals(1, res.settledNow)
        // ظهورها مجدداً بعدّاد أكبر لا يُحتسب
        val again = run(state(res), listOf(r("s", 0, 999, live = false)), 2000, 1000)
        assertTrue(again.delta.isZero)
    }

    @Test fun endedUnknownOldSessionLeavesNoCheckpoint() {
        val res = run(emptyMap(), listOf(r("old", 1, 2, live = false, started = 10L)), nowMs(), last = 400_000L)
        assertTrue(res.delta.isZero)
        assertTrue(res.checkpoints.isEmpty())
    }

    @Test fun endedNewSessionIsCountedOnceAndStoredSettledToPreventDoubleCount() {
        val first = run(emptyMap(), listOf(r("n", 5, 70, live = false, started = 500L)), nowMs(), last = 400_000L)
        assertEquals(70L, first.delta.downloadBytes)
        assertTrue(state(first)["n"]!!.settled)
        // بعد الجمع التالي بحدود الهامش: لا تُحتسب ثانية
        val second = run(state(first), listOf(r("n", 5, 70, live = false, started = 500L)), nowMs() + 300_000L, last = 700_000L)
        assertTrue(second.delta.isZero)
    }

    @Test fun vanishedSessionKeepsItsCheckpointUntouched() {
        val cp = Checkpoint("gone", "u", 1, 2, 10, false)
        val res = run(mapOf("gone" to cp), emptyList(), 1000, 500)
        assertTrue(res.delta.isZero)
        assertNull(state(res)["gone"]) // لا تُعاد كتابتها؛ تبقى في المخزن كما هي حتى الاحتفاظ
    }

    @Test fun twoUsersAreSummedIndependently() {
        val prev = mapOf(
            "a" to Checkpoint("a", "u1", 0, 100, 0, false),
            "b" to Checkpoint("b", "u2", 0, 10, 0, false)
        )
        val res = run(prev, listOf(r("a", 0, 150), r("b", 0, 40)), 1000, 500)
        assertEquals(80L, res.delta.downloadBytes)
        assertFalse(res.delta.isZero)
    }

    private fun nowMs() = 1_000_000L
}
