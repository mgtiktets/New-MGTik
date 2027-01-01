package ps.mgtik.hotspot.domain.usecase

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import ps.mgtik.hotspot.domain.usecase.HotspotProfileRules.Field
import ps.mgtik.hotspot.domain.usecase.HotspotProfileRules.Problem

class HotspotProfileRulesTest {
    private fun check(vararg p: Pair<Field, String>, names: Set<String> = emptySet(), isNew: Boolean = false) =
        HotspotProfileRules.validate(mapOf(*p), names, isNew)

    @Test fun rate_limit_formats() {
        listOf("", "2M/2M", "512k/1M", "1M", "2M/2M 4M/4M 1M/1M 8s/8s", "1.5M/2M").forEach { assertTrue(it, HotspotProfileRules.rateLimitOk(it)) }
        listOf("fast", "2M/", "2MB/2MB", "1/2/3 4 5 6 7").forEach { assertFalse(it, HotspotProfileRules.rateLimitOk(it)) }
    }

    @Test fun time_formats_and_none() {
        listOf("", "1d", "2h30m", "01:00:00", "3600", "0s").forEach { assertTrue(it, HotspotProfileRules.timeOk(it, false)) }
        assertFalse(HotspotProfileRules.timeOk("none", false)); assertTrue(HotspotProfileRules.timeOk("none", true))
        assertFalse(HotspotProfileRules.timeOk("1 day", true)); assertFalse(HotspotProfileRules.timeOk("5x", true))
    }

    @Test fun shared_users_range_and_unlimited() {
        assertTrue(HotspotProfileRules.sharedUsersOk("")); assertTrue(HotspotProfileRules.sharedUsersOk("unlimited")); assertTrue(HotspotProfileRules.sharedUsersOk("3"))
        assertFalse(HotspotProfileRules.sharedUsersOk("0")); assertFalse(HotspotProfileRules.sharedUsersOk("-1")); assertFalse(HotspotProfileRules.sharedUsersOk("2000000")); assertFalse(HotspotProfileRules.sharedUsersOk("abc"))
    }

    @Test fun new_profile_name_is_required_and_unique_case_insensitive() {
        assertEquals(Problem.REQUIRED, check(Field.NAME to " ", isNew = true)[Field.NAME])
        assertEquals(Problem.DUPLICATE, check(Field.NAME to "Gold", names = setOf("gold"), isNew = true)[Field.NAME])
        assertTrue(check(Field.NAME to "Silver", names = setOf("gold"), isNew = true).isEmpty())
    }

    @Test fun editing_does_not_validate_or_flag_the_unchangeable_name() {
        assertTrue(check(Field.NAME to "gold", names = setOf("gold"), isNew = false).isEmpty())
    }

    @Test fun yes_no_fields_and_multiple_errors_reported_together() {
        val e = check(Field.ADD_MAC_COOKIE to "maybe", Field.RATE_LIMIT to "x", Field.IDLE_TIMEOUT to "9z")
        assertEquals(setOf(Field.ADD_MAC_COOKIE, Field.RATE_LIMIT, Field.IDLE_TIMEOUT), e.keys)
    }
}
