package ps.mgtik.hotspot.ui.viewmodel

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UmUsersFilteringTest {
    @Test fun no_filters_can_use_the_current_page() {
        assertFalse(
            requiresFullUserSnapshot(
                query = "",
                filter = UmUsersFilter.ALL,
                profileFilter = null,
                subscriptionFilter = UmSubscriptionFilter.ALL
            )
        )
    }

    @Test fun text_status_profile_and_subscription_filters_require_the_full_snapshot() {
        assertTrue(requiresFullUserSnapshot("ali", UmUsersFilter.ALL, null, UmSubscriptionFilter.ALL))
        assertTrue(requiresFullUserSnapshot("", UmUsersFilter.DISABLED, null, UmSubscriptionFilter.ALL))
        assertTrue(requiresFullUserSnapshot("", UmUsersFilter.ALL, "gold", UmSubscriptionFilter.ALL))
        assertTrue(requiresFullUserSnapshot("", UmUsersFilter.ALL, null, UmSubscriptionFilter.ACTIVE))
    }
}
