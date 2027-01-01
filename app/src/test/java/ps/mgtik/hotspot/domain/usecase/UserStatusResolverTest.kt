package ps.mgtik.hotspot.domain.usecase

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import ps.mgtik.hotspot.domain.model.RouterUserSnapshot

class UserStatusResolverTest {
    private val used = RouterUserSnapshot(usedUptimeSeconds = 10, usedBytes = 10)

    @Test fun no_data_means_no_status() = assertNull(UserStatusResolver.resolve(false, false, null, null))

    @Test fun pending_beats_usage_but_not_suspension() {
        assertEquals(UserStatus.PENDING, UserStatusResolver.resolve(false, true, used))
        assertEquals(UserStatus.SUSPENDED, UserStatusResolver.resolve(true, true, used))
    }

    @Test fun unread_counters_are_not_treated_as_never_used() {
        assertEquals(UserStatus.ACTIVE, UserStatusResolver.resolve(false, false, RouterUserSnapshot()))
    }

    @Test fun connection_status_needs_a_successful_sessions_read() {
        assertEquals(ConnectionStatus.UNKNOWN, ConnectionStatus.of(false, true))
        assertEquals(ConnectionStatus.ONLINE, ConnectionStatus.of(true, true))
        assertEquals(ConnectionStatus.OFFLINE, ConnectionStatus.of(true, false))
    }
}
