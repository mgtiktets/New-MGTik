package ps.mgtik.hotspot.domain.notification

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import ps.mgtik.hotspot.domain.model.NotificationLevel

class NotificationRetentionTest {
    @Test fun excessIsZeroUpToTheCap() {
        assertEquals(0, NotificationRetention.excess(0))
        assertEquals(0, NotificationRetention.excess(NotificationRetention.MAX_EVENTS))
    }

    @Test fun excessCountsOverflow() {
        assertEquals(100, NotificationRetention.excess(600, max = 500))
    }

    @Test fun ageCutoffIsNinetyDaysBack() {
        val now = 1_800_000_000_000L
        assertEquals(now - 90L * 24 * 60 * 60 * 1000, NotificationRetention.ageCutoff(now))
    }

    @Test fun levelsAreOrderedBySeverityAndOnlyCriticalIsProtected() {
        val ps = NotificationLevel.values().map { it.priority }
        assertEquals(ps.sorted(), ps)
        assertEquals(listOf(NotificationLevel.CRITICAL), NotificationLevel.values().filter { it.isCritical })
        assertTrue(NotificationLevel.ERROR.priority > NotificationLevel.WARNING.priority)
    }
}
