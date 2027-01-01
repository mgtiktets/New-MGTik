package ps.mgtik.hotspot.domain.usecase

import org.junit.Assert.assertEquals
import org.junit.Test
import ps.mgtik.hotspot.domain.model.RouterUserSnapshot
import ps.mgtik.hotspot.domain.model.UserProfileAssignment
import ps.mgtik.hotspot.domain.model.UserProfileState

class UserProfileAssignmentsTest {

    @Test fun v7_states_map_to_display_states() {
        assertEquals(UserProfileState.ACTIVE, UserProfileState.fromV7("running"))
        assertEquals(UserProfileState.ACTIVE, UserProfileState.fromV7("running-active"))
        assertEquals(UserProfileState.WAITING, UserProfileState.fromV7("waiting"))
        assertEquals(UserProfileState.USED, UserProfileState.fromV7("used"))
        assertEquals(UserProfileState.ENDED, UserProfileState.fromV7(" Ended "))
    }

    @Test fun missing_or_unknown_state_is_not_guessed() {
        assertEquals(UserProfileState.UNKNOWN, UserProfileState.fromV7(null))
        assertEquals(UserProfileState.UNKNOWN, UserProfileState.fromV7("something-new"))
    }

    @Test fun ordering_active_then_waiting_then_history_newest_first() {
        // ترتيب الراوتر: الأقدم أولاً
        val raw = listOf(
            UserProfileAssignment("old", UserProfileState.USED),
            UserProfileAssignment("mid", UserProfileState.ENDED),
            UserProfileAssignment("now", UserProfileState.ACTIVE),
            UserProfileAssignment("next", UserProfileState.WAITING)
        )
        assertEquals(listOf("now", "next", "mid", "old"), UserDetailRules.orderedAssignments(raw).map { it.profile })
    }

    @Test fun duplicates_are_kept_and_empty_is_empty() {
        val raw = listOf(UserProfileAssignment("p", UserProfileState.USED), UserProfileAssignment("p", UserProfileState.WAITING))
        assertEquals(2, UserDetailRules.orderedAssignments(raw).size)
        assertEquals(emptyList<UserProfileAssignment>(), UserDetailRules.orderedAssignments(emptyList()))
    }

    // v6: الحالة مشتقة من الحدود والاستهلاك
    // وجود الباقة في actual-profile يعني أنها جارية؛ «بانتظار البدء» لا تُخمَّن من غياب الاستهلاك
    @Test fun v6_no_usage_is_not_guessed_as_waiting() {
        val snap = RouterUserSnapshot(profile = "p", limitUptimeSeconds = 3600, usedUptimeSeconds = 0, usedBytes = 0)
        assertEquals(UserProfileState.ACTIVE, UserDetailRules.currentProfileState(snap))
    }

    @Test fun v6_partial_usage_is_active() {
        val snap = RouterUserSnapshot(profile = "p", limitUptimeSeconds = 3600, usedUptimeSeconds = 600, usedBytes = 1000)
        assertEquals(UserProfileState.ACTIVE, UserDetailRules.currentProfileState(snap))
    }

    @Test fun v6_exhausted_limit_is_used() {
        val time = RouterUserSnapshot(profile = "p", limitUptimeSeconds = 3600, usedUptimeSeconds = 3600, usedBytes = 5)
        val data = RouterUserSnapshot(profile = "p", limitTransferBytes = 100, usedUptimeSeconds = 5, usedBytes = 100)
        assertEquals(UserProfileState.USED, UserDetailRules.currentProfileState(time))
        assertEquals(UserProfileState.USED, UserDetailRules.currentProfileState(data))
    }

    @Test fun v6_disabled_alone_does_not_mean_used() {
        val snap = RouterUserSnapshot(profile = "p", disabled = true, usedUptimeSeconds = 10, usedBytes = 10)
        assertEquals(UserProfileState.ACTIVE, UserDetailRules.currentProfileState(snap))
    }
}
