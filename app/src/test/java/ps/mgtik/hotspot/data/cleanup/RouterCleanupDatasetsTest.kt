package ps.mgtik.hotspot.data.cleanup

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import ps.mgtik.hotspot.data.hotspot.HotspotUser
import ps.mgtik.hotspot.domain.cleanup.*

class RouterCleanupDatasetsTest {
    private fun user(name: String, profile: String = "p1", disabled: Boolean = false, uptime: String = "0s", inB: Long = 0, outB: Long = 0, limitBytes: Long = 0, limitUptime: String = "") =
        HotspotUser(
            id = "*$name", name = name, profile = profile, disabled = disabled, comment = "", uptime = uptime, bytesIn = inB, bytesOut = outB,
            limitUptime = limitUptime, limitBytesTotal = limitBytes, server = "", password = "", address = "", macAddress = "", email = "",
            limitBytesIn = 0, limitBytesOut = 0
        )

    private fun state(ds: CleanupDataset, name: String) = ds.items.first { it.label == name }.state(CleanupField.HS_USER_STATE)

    @Test fun hotspotStates_disabledThenExpiredThenUnusedThenUsed() {
        val ds = RouterCleanupDatasets.hotspotUsers(
            listOf(
                user("dis", disabled = true, limitBytes = 10, inB = 50),
                user("exp", limitBytes = 10, outB = 50),
                user("new"),
                user("used", outB = 5)
            ), emptySet(), CleanupProtection(), 0L
        )
        assertEquals("DISABLED", state(ds, "dis"))
        assertEquals("EXPIRED", state(ds, "exp"))
        assertEquals("UNUSED", state(ds, "new"))
        assertEquals("USED", state(ds, "used"))
    }

    @Test fun liveAndProtectedUsersAreMarked_notDropped() {
        val ds = RouterCleanupDatasets.hotspotUsers(
            listOf(user("a"), user("b"), user("c", profile = "vip")), setOf("a"), CleanupProtection.parse("b", "VIP"), 0L
        )
        assertEquals(ProtectReason.LIVE_SESSION, ds.items.first { it.label == "a" }.protectedReason)
        assertEquals(ProtectReason.PROTECTED_USERNAME, ds.items.first { it.label == "b" }.protectedReason)
        assertEquals(ProtectReason.PROTECTED_PROFILE, ds.items.first { it.label == "c" }.protectedReason)
    }

    @Test fun filterEngine_selectsExpiredAndUnusedByProfile() {
        val ds = RouterCleanupDatasets.hotspotUsers(listOf(user("e1", "daily", outB = 99, limitBytes = 10), user("n1", "daily"), user("n2", "weekly")), emptySet(), CleanupProtection(), 0L)
        val f = FilterGroup(FilterLogic.AND, listOf(
            FilterCondition(CleanupField.HS_USER_STATE, CleanupOp.EQ, "UNUSED"), FilterCondition(CleanupField.HS_USER_PROFILE, CleanupOp.EQ, "daily")))
        assertEquals(listOf("n1"), CleanupFilterEngine.preview(ds, f).matched.map { it.label })
    }

    @Test fun usersWithoutIdOrName_areSkippedAndCounted() {
        val ds = RouterCleanupDatasets.hotspotUsers(listOf(user("ok").copy(id = ""), user("ok2")), null, CleanupProtection(), 0L)
        assertEquals(1, ds.skippedWithoutId); assertEquals(1, ds.items.size)
    }

    @Test fun logs_levelTopicAndAgeFilters() {
        val now = java.time.LocalDateTime.of(2026, 12, 5, 12, 0, 0).toEpochSecond(java.time.ZoneOffset.UTC)
        val rows = listOf(
            RouterLogRow("*1", "2026-12-01 10:00:00", "system,error", "disk failure"),
            RouterLogRow("*2", "2026-12-05 11:00:00", "hotspot,info", "login ok"),
            RouterLogRow("*3", "weird", "system,info", "no time")
        )
        val ds = RouterCleanupDatasets.logs(rows, now, 0L)
        assertEquals(3, ds.items.size)
        assertNull(ds.items[2].num(CleanupField.LOG_AGE))
        val old = FilterGroup(FilterLogic.AND, listOf(FilterCondition(CleanupField.LOG_AGE, CleanupOp.GT, "86400")))
        assertEquals(listOf("*1"), CleanupFilterEngine.preview(ds, old).matched.map { it.key })
        val err = FilterGroup(FilterLogic.AND, listOf(FilterCondition(CleanupField.LOG_LEVEL, CleanupOp.EQ, "ERROR")))
        assertEquals(listOf("*1"), CleanupFilterEngine.preview(ds, err).matched.map { it.key })
        val topic = FilterGroup(FilterLogic.AND, listOf(FilterCondition(CleanupField.LOG_TOPICS, CleanupOp.CONTAINS, "hotspot")))
        assertEquals(listOf("*2"), CleanupFilterEngine.preview(ds, topic).matched.map { it.key })
        assertNotNull(CleanupCompatibility.deleteSupport(CleanupTarget.ROUTER_LOGS))
        assertTrue(CleanupCompatibility.clearsWholeBuffer(CleanupTarget.ROUTER_LOGS))
    }
}
