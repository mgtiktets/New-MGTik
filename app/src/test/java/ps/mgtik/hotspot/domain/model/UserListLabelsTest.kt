package ps.mgtik.hotspot.domain.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class UserListLabelsTest {
    private val snap = UserUsageSnapshot(
        states = mapOf(
            "live" to UserUsageState.ACTIVE,
            "used" to UserUsageState.ACTIVE,
            "new" to UserUsageState.UNUSED,
            "exp" to UserUsageState.EXPIRED,
            "dis" to UserUsageState.DISABLED
        ),
        activeToday = null,
        readAtMillis = 0,
        liveNow = setOf("live")
    )

    private fun l(name: String, st: UserRecordStatus = UserRecordStatus.ACTIVE, s: UserUsageSnapshot? = snap) =
        UserListLabels.of(name, st, s)

    @Test fun live_session_is_active_label() = assertEquals(UserListLabel.LIVE, l("LIVE"))
    @Test fun started_without_live_session_is_used() = assertEquals(UserListLabel.USED, l("used"))
    @Test fun never_used_is_new() = assertEquals(UserListLabel.NEW, l("new"))
    @Test fun expired_is_expired() = assertEquals(UserListLabel.EXPIRED, l("exp"))
    @Test fun disabled_on_router_or_locally() {
        assertEquals(UserListLabel.DISABLED, l("dis"))
        assertEquals(UserListLabel.DISABLED, l("new", UserRecordStatus.DISABLED))
    }
    @Test fun unknown_state_shows_no_label() {
        assertNull(l("ghost"))
        assertNull(l("new", s = null))
    }
    @Test fun local_expired_is_fallback_when_router_state_unknown() =
        assertEquals(UserListLabel.EXPIRED, l("ghost", UserRecordStatus.EXPIRED))
}
