package ps.mgtik.hotspot.domain.usage

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UsageCollectionPolicyTest {
    @Test fun smallFastReadsUseBaseInterval() {
        assertEquals(UsageCollectionPolicy.BASE_INTERVAL_MS, UsageCollectionPolicy.nextIntervalMs(800, 500))
        assertEquals(UsageCollectionPolicy.BASE_INTERVAL_MS, UsageCollectionPolicy.nextIntervalMs(null, null))
    }

    @Test fun largeOrSlowReadsBackOff() {
        assertEquals(UsageCollectionPolicy.MEDIUM_INTERVAL_MS, UsageCollectionPolicy.nextIntervalMs(500, 4_000))
        assertEquals(UsageCollectionPolicy.MEDIUM_INTERVAL_MS, UsageCollectionPolicy.nextIntervalMs(5_000, 100))
        assertEquals(UsageCollectionPolicy.MAX_INTERVAL_MS, UsageCollectionPolicy.nextIntervalMs(500, 12_000))
        assertEquals(UsageCollectionPolicy.MAX_INTERVAL_MS, UsageCollectionPolicy.nextIntervalMs(11_000, 10))
    }

    @Test fun gapDetection() {
        assertFalse(UsageCollectionPolicy.isGap(0, UsageCollectionPolicy.MAX_GAP_MS))
        assertTrue(UsageCollectionPolicy.isGap(0, UsageCollectionPolicy.MAX_GAP_MS + 1))
    }

    @Test fun retentionCutoffsAreOrdered() {
        val now = 1_800_000_000_000L
        assertTrue(UsageRetention.hourlyCutoffEpochSec(now, 0) < now / 1000)
        assertEquals(UsageBucketing.localDay(now, 0) - 400, UsageRetention.dailyCutoffDay(now, 0))
        assertEquals(now - 72 * 3_600_000L, UsageRetention.checkpointCutoffMs(now))
    }
}
