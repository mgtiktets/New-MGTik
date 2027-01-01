package ps.mgtik.hotspot.data.notification

import org.junit.Assert.assertEquals
import org.junit.Test

class ConnectionMonitorPolicyTest {

    @Test fun success_keeps_ten_second_cadence_measured_from_start() {
        assertEquals(10_000L, ConnectionMonitorPolicy.nextDelayMs(tookMs = 0, failures = 0))
        assertEquals(7_500L, ConnectionMonitorPolicy.nextDelayMs(tookMs = 2_500, failures = 0))
    }

    @Test fun slow_read_never_hammers_the_router() {
        assertEquals(ConnectionMonitorPolicy.MIN_GAP_MS, ConnectionMonitorPolicy.nextDelayMs(tookMs = 10_000, failures = 0))
        assertEquals(ConnectionMonitorPolicy.MIN_GAP_MS, ConnectionMonitorPolicy.nextDelayMs(tookMs = 30_000, failures = 0))
    }

    @Test fun failures_back_off_then_cap_at_one_minute() {
        assertEquals(20_000L, ConnectionMonitorPolicy.nextDelayMs(5_000, failures = 1))
        assertEquals(40_000L, ConnectionMonitorPolicy.nextDelayMs(5_000, failures = 2))
        assertEquals(60_000L, ConnectionMonitorPolicy.nextDelayMs(5_000, failures = 3))
        assertEquals(60_000L, ConnectionMonitorPolicy.nextDelayMs(5_000, failures = 9))
    }

    private fun um(id: String, user: String, mac: String = "") = ps.mgtik.hotspot.domain.model.LiveSession(
        sessionId = id, username = user, address = "", macAddress = mac, profile = null, uptimeSeconds = null, uploadBytes = 0, downloadBytes = 0
    )

    private fun hs(id: String, user: String, mac: String = "") = ps.mgtik.hotspot.domain.model.ActiveSession(
        key = "hs:$id", kind = ps.mgtik.hotspot.domain.model.ActiveSessionKind.HOTSPOT, sourceId = id, username = user,
        address = "", macAddress = mac, profile = null, uptimeSeconds = null, startedEpochSeconds = null, uploadBytes = 0, downloadBytes = 0
    )

    @Test fun connected_count_equals_unified_active_list_size() {
        // user1 يظهر في UM وفي Hotspot (اتصال واحد)، وuser2 اتصال Hotspot مستقل: 2 لا 3
        val snap = ps.mgtik.hotspot.domain.model.LiveSnapshot(
            sessions = listOf(um("u1", "user1", "AA")),
            hotspot = listOf(hs("h1", "USER1", "AA"), hs("h2", "user2", "BB"))
        )
        assertEquals(2, ConnectionMonitorPolicy.connectedCount(snap))
        assertEquals(snap.active.size, ConnectionMonitorPolicy.connectedCount(snap))
    }

    @Test fun connected_count_is_user_manager_only_when_hotspot_unreadable() {
        val snap = ps.mgtik.hotspot.domain.model.LiveSnapshot(sessions = listOf(um("u1", "a"), um("u2", "b")), hotspot = null)
        assertEquals(2, ConnectionMonitorPolicy.connectedCount(snap))
        assertEquals(0, ConnectionMonitorPolicy.connectedCount(ps.mgtik.hotspot.domain.model.LiveSnapshot(emptyList(), hotspot = emptyList())))
    }
}
