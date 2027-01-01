package ps.mgtik.hotspot.data.userman

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import ps.mgtik.hotspot.domain.model.LiveSession

class LiveSessionRegistryTest {
    private fun s(id: String, user: String, profile: String? = "P", up: Long = 0, down: Long = 0) =
        LiveSession(sessionId = id, username = user, address = "", macAddress = "", profile = profile, uptimeSeconds = null, uploadBytes = up, downloadBytes = down)

    @Test fun first_update_builds_entries_summary_and_version() {
        val r = LiveSessionRegistry.update(LiveRegistry(), listOf(s("*1", "ali", up = 10, down = 20), s("*2", "sara", "Q")), 1_000)
        assertEquals(1L, r.version); assertEquals(2, r.summary.sessionCount); assertEquals(2, r.summary.userCount)
        assertEquals(30L, r.summary.totalBytes); assertEquals(mapOf("P" to 1, "Q" to 1), r.summary.sessionsByProfile)
        assertEquals(1L, r.summary.version)
    }

    @Test fun same_user_with_two_sessions_counts_two_sessions_one_user() {
        val r = LiveSessionRegistry.update(LiveRegistry(), listOf(s("*1", "Ali"), s("*2", "ali")), 1)
        assertEquals(2, r.summary.sessionCount); assertEquals(1, r.summary.userCount)
    }

    @Test fun unchanged_read_keeps_version_and_first_seen_but_moves_last_seen() {
        val a = LiveSessionRegistry.update(LiveRegistry(), listOf(s("*1", "ali")), 1_000)
        val b = LiveSessionRegistry.update(a, listOf(s("*1", "ali")), 5_000)
        assertEquals(a.version, b.version); assertEquals(a.summary, b.summary)
        assertEquals(1_000L, b.entries.getValue("*1").firstSeenMs); assertEquals(5_000L, b.entries.getValue("*1").lastSeenMs)
    }

    @Test fun changed_counters_bump_version_and_recompute_summary() {
        val a = LiveSessionRegistry.update(LiveRegistry(), listOf(s("*1", "ali", up = 1)), 1)
        val b = LiveSessionRegistry.update(a, listOf(s("*1", "ali", up = 99)), 2)
        assertEquals(2L, b.version); assertEquals(99L, b.summary.totalBytes); assertEquals(2L, b.summary.version)
    }

    @Test fun session_missing_from_a_successful_read_leaves_the_registry() {
        val a = LiveSessionRegistry.update(LiveRegistry(), listOf(s("*1", "ali"), s("*2", "sara")), 1)
        val b = LiveSessionRegistry.update(a, listOf(s("*2", "sara")), 2)
        assertNull(b.entries["*1"]); assertEquals(1, b.summary.sessionCount); assertTrue(b.version > a.version)
        val empty = LiveSessionRegistry.update(b, emptyList(), 3)
        assertEquals(0, empty.summary.sessionCount); assertEquals(emptyList<LiveSession>(), empty.sessions)
    }

    @Test fun unknown_profile_is_not_attributed_to_any_package() {
        val r = LiveSessionRegistry.update(LiveRegistry(), listOf(s("*1", "ali", profile = null), s("*2", "sara", "P")), 1)
        assertEquals(mapOf("P" to 1), r.summary.sessionsByProfile); assertEquals(listOf("P"), r.summary.profileNames)
    }

    @Test fun session_order_is_stable() {
        val r = LiveSessionRegistry.update(LiveRegistry(), listOf(s("*3", "zed"), s("*2", "ali"), s("*1", "Ali")), 1)
        assertEquals(listOf("*1", "*2", "*3"), r.sessions.map { it.sessionId })
    }
}
