package ps.mgtik.hotspot.domain.usecase

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import ps.mgtik.hotspot.domain.model.RouterUserSnapshot

class UsageSummaryRulesTest {

    private val gb = 1_073_741_824L
    private val mb = 1_048_576L

    @Test
    fun `remaining is limit minus period usage and percent is floored`() {
        val m = UsageSummaryRules.data(RouterUserSnapshot(limitTransferBytes = gb, usedBytes = 300 * mb))
        assertEquals(300 * mb, m.used)
        assertEquals(gb - 300 * mb, m.remaining)
        assertEquals(gb, m.limit)
        assertEquals(29, m.percent) // 29.29% لا تُقرَّب إلى 30
        assertFalse(m.exhausted)
    }

    @Test
    fun `nearly exhausted never shows 100 percent while something remains`() {
        val m = UsageSummaryRules.data(RouterUserSnapshot(limitTransferBytes = 1000, usedBytes = 996))
        assertEquals(4L, m.remaining)
        assertEquals(99, m.percent)
        assertFalse(m.exhausted)
    }

    @Test
    fun `exactly at the limit is exhausted with zero remaining`() {
        val m = UsageSummaryRules.data(RouterUserSnapshot(limitTransferBytes = gb, usedBytes = gb))
        assertEquals(0L, m.remaining)
        assertEquals(100, m.percent)
        assertTrue(m.exhausted)
    }

    @Test
    fun `over the limit clamps remaining at zero and percent at 100`() {
        val m = UsageSummaryRules.data(RouterUserSnapshot(limitTransferBytes = gb, usedBytes = gb + 5 * mb))
        assertEquals(0L, m.remaining)
        assertEquals(100, m.percent)
        assertTrue(m.exhausted)
    }

    @Test
    fun `no limit means unlimited remaining and no percent but usage is kept`() {
        val m = UsageSummaryRules.data(RouterUserSnapshot(limitTransferBytes = null, usedBytes = 5 * mb))
        assertEquals(5 * mb, m.used)
        assertNull(m.limit)
        assertNull(m.remaining)
        assertNull(m.percent)
        assertFalse(m.exhausted)
    }

    @Test
    fun `zero limit is treated as no limit not as exhausted`() {
        val m = UsageSummaryRules.data(RouterUserSnapshot(limitTransferBytes = 0L, usedBytes = 5 * mb))
        assertNull(m.limit)
        assertNull(m.percent)
        assertFalse(m.exhausted)
    }

    @Test
    fun `unread counters give unknown remaining not a made-up full quota`() {
        val m = UsageSummaryRules.data(RouterUserSnapshot(limitTransferBytes = gb, usedBytes = null))
        assertNull(m.used)
        assertNull(m.remaining)
        assertNull(m.percent)
        assertFalse(m.exhausted)
    }

    @Test
    fun `all-time totals never enter remaining`() {
        val s = RouterUserSnapshot(limitTransferBytes = gb, usedBytes = 100 * mb, totalBytes = 5 * gb)
        assertEquals(gb - 100 * mb, UsageSummaryRules.data(s).remaining)
    }

    @Test
    fun `time meter uses uptime limit and period uptime`() {
        val m = UsageSummaryRules.time(RouterUserSnapshot(limitUptimeSeconds = 36_000, usedUptimeSeconds = 9_000))
        assertEquals(27_000L, m.remaining)
        assertEquals(25, m.percent)
    }

    @Test
    fun `download and upload meters are independent`() {
        val s = RouterUserSnapshot(
            limitDownloadBytes = 10 * mb, usedDownloadBytes = 10 * mb,
            limitUploadBytes = 20 * mb, usedUploadBytes = 5 * mb
        )
        val d = UsageSummaryRules.download(s)
        val u = UsageSummaryRules.upload(s)
        assertTrue(d.exhausted); assertEquals(0L, d.remaining)
        assertFalse(u.exhausted); assertEquals(15 * mb, u.remaining); assertEquals(25, u.percent)
    }

    @Test
    fun `summary agrees with the access rules that block the user`() {
        val s = RouterUserSnapshot(
            limitTransferBytes = gb, usedBytes = gb,
            limitUptimeSeconds = 3600, usedUptimeSeconds = 100
        )
        val blocks = UserAccessRules.blocks(s, null, java.time.Instant.EPOCH)
        assertEquals(UsageSummaryRules.data(s).exhausted, AccessBlock.TRANSFER_EXHAUSTED in blocks)
        assertEquals(UsageSummaryRules.time(s).exhausted, AccessBlock.UPTIME_EXHAUSTED in blocks)
        assertEquals(UserAccessRules.remainingBytes(s), UsageSummaryRules.data(s).remaining)
        assertEquals(UserAccessRules.remainingUptimeSeconds(s), UsageSummaryRules.time(s).remaining)
    }
}

class UsageLevelTest {
    private fun lvl(used: Long, limit: Long?) =
        UsageSummaryRules.level(UsageSummaryRules.data(RouterUserSnapshot(limitTransferBytes = limit, usedBytes = used)))

    @Test
    fun `levels follow thresholds and exhaustion is critical`() {
        assertEquals(UsageLevel.NORMAL, lvl(74, 100))
        assertEquals(UsageLevel.WARNING, lvl(75, 100))
        assertEquals(UsageLevel.WARNING, lvl(89, 100))
        assertEquals(UsageLevel.CRITICAL, lvl(90, 100))
        assertEquals(UsageLevel.CRITICAL, lvl(100, 100))
        assertEquals(UsageLevel.CRITICAL, lvl(150, 100))
    }

    @Test
    fun `no limit or unread gives no level`() {
        assertNull(lvl(50, null))
        assertNull(UsageSummaryRules.level(UsageSummaryRules.data(RouterUserSnapshot(limitTransferBytes = 100, usedBytes = null))))
    }
}
