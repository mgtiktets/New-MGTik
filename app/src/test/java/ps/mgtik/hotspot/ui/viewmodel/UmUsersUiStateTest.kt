package ps.mgtik.hotspot.ui.viewmodel

import org.junit.Assert.assertEquals
import org.junit.Test
import ps.mgtik.hotspot.data.userman.UmUser
import ps.mgtik.hotspot.domain.umengine.AggregateState

class UmUsersUiStateTest {
    private val users = listOf(
        UmUser(id = "1", name = "zara", disabled = false, packageName = "Gold", comment = "field team", password = null),
        UmUser(id = "2", name = "Ali", disabled = true, packageName = "Silver", comment = "night shift", password = null),
        UmUser(id = "3", name = "Basma", disabled = false, packageName = "Gold", comment = null, password = null)
    )

    @Test fun query_matches_username_comment_and_profile_case_insensitively() {
        assertEquals(listOf("Ali"), UmUsersUiState(users = users, query = "NIGHT").visibleUsers.map { it.name })
        assertEquals(listOf("zara"), UmUsersUiState(users = users, query = "FIELD").visibleUsers.map { it.name })
        assertEquals(listOf("Basma", "zara"), UmUsersUiState(users = users, query = "gold").visibleUsers.map { it.name })
    }

    @Test fun status_and_profile_filters_are_combined_before_sorting() {
        val state = UmUsersUiState(
            users = users,
            filter = UmUsersFilter.ENABLED,
            profileFilter = "gold"
        )
        assertEquals(listOf("Basma", "zara"), state.visibleUsers.map { it.name })
    }

    @Test fun subscription_filter_uses_aggregated_state_per_username() {
        val state = UmUsersUiState(
            users = users,
            subscriptionFilter = UmSubscriptionFilter.ACTIVE,
            assignmentStates = mapOf(
                "zara" to AggregateState.ACTIVE,
                "ali" to AggregateState.EXPIRED,
                "basma" to AggregateState.ACTIVE
            ),
            subscriptionStatesAvailable = true
        )
        assertEquals(listOf("Basma", "zara"), state.visibleUsers.map { it.name })
    }

    @Test fun unavailable_subscription_snapshot_does_not_hide_users() {
        val state = UmUsersUiState(
            users = users,
            subscriptionFilter = UmSubscriptionFilter.ACTIVE,
            subscriptionStatesAvailable = false
        )
        assertEquals(3, state.visibleUsers.size)
    }
}
