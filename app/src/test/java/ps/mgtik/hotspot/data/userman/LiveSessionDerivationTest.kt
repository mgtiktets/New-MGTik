package ps.mgtik.hotspot.data.userman

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveSessionDerivationTest {
    private fun s(user: String, active: Boolean = true, started: String? = "2026-11-10 15:00:00", status: String = "start") =
        UmSession("*1", user, active, status, "10.0.0.2", "AA:BB", started, 0L, 0L, 0L)

    private val startSec = UmUnits.parseRouterDateTime("2026-11-10 15:00:00")!!

    @Test fun keeps_only_live_named_sessions() {
        val out = LiveSessionDerivation.fromRaw(listOf(s("a"), s("b", active = false), s("")), startSec + 60, 0L)
        assertEquals(listOf("a"), out.map { it.username })
    }

    @Test fun uptime_is_router_clock_difference_and_age_is_added() {
        val fresh = LiveSessionDerivation.fromRaw(listOf(s("a")), startSec + 60, nowMs = 1_000_000_000L)
        assertEquals(60L, fresh.single().uptimeSeconds)
        val cached = LiveSessionDerivation.fromRaw(listOf(s("a")), startSec + 60, nowMs = 1_000_000_000L, ageSeconds = 4)
        assertEquals(64L, cached.single().uptimeSeconds)
    }

    @Test fun unreadable_clock_or_start_leaves_session_untouched() {
        val noClock = LiveSessionDerivation.fromRaw(listOf(s("a")), null, 0L).single()
        assertEquals(0L, noClock.uptimeSeconds); assertTrue(noClock.startedEpochSeconds == null)
        val noStart = LiveSessionDerivation.fromRaw(listOf(s("a", started = null)), startSec, 0L).single()
        assertEquals(0L, noStart.uptimeSeconds)
    }
}
