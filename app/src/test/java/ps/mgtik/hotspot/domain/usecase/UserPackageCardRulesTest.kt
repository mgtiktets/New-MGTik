package ps.mgtik.hotspot.domain.usecase

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import ps.mgtik.hotspot.domain.model.RouterUserSnapshot
import ps.mgtik.hotspot.domain.model.UserProfileAssignment
import ps.mgtik.hotspot.domain.model.UserProfileState

class UserPackageCardRulesTest {

    private fun a(name: String, st: UserProfileState, uptime: Long? = 3600, transfer: Long? = 1000L) =
        UserProfileAssignment(name, st, limitUptimeSeconds = uptime, limitTransferBytes = transfer, limitationsResolved = true)

    @Test fun single_package_gets_its_own_usage_and_percent() {
        val s = RouterUserSnapshot(usedUptimeSeconds = 1800, usedBytes = 500, assignmentsRead = true,
            profileAssignments = listOf(a("PlusDailyProfile", UserProfileState.ACTIVE)))
        val c = UserPackageCardRules.build(s).single()
        assertTrue(c.usageAttributed)
        assertEquals(50, c.time!!.percent); assertEquals(1800L, c.time!!.remaining)
        assertEquals(50, c.transfer!!.percent); assertEquals(500L, c.transfer!!.remaining)
    }

    @Test fun three_packages_are_three_cards_and_usage_is_not_attributed() {
        val s = RouterUserSnapshot(usedUptimeSeconds = 3600, usedBytes = 1000, assignmentsRead = true,
            profileAssignments = listOf(a("PlusDailyProfile", UserProfileState.USED), a("PlusDailyProfile", UserProfileState.ACTIVE), a("PlusDailyProfile", UserProfileState.WAITING)))
        val cards = UserPackageCardRules.build(s)
        assertEquals(3, cards.size)
        assertEquals(listOf(UserProfileState.ACTIVE, UserProfileState.WAITING, UserProfileState.USED), cards.map { it.state })
        assertTrue(cards.all { !it.usageAttributed && it.time!!.used == null && it.time!!.percent == null })
        assertTrue(cards.all { !it.stateDerived })
    }

    @Test fun unread_package_definition_shows_no_meters() {
        val s = RouterUserSnapshot(usedUptimeSeconds = 10, profileAssignments = listOf(UserProfileAssignment("p", UserProfileState.ACTIVE)))
        val c = UserPackageCardRules.build(s).single()
        assertNull(c.time); assertNull(c.transfer); assertFalse(c.limitationsResolved)
    }

    @Test fun exhausted_limit_is_exhausted_level() {
        val s = RouterUserSnapshot(usedUptimeSeconds = 7200, usedBytes = 10, profileAssignments = listOf(a("p", UserProfileState.USED)))
        val m = UserPackageCardRules.build(s).single().time!!
        assertTrue(m.exhausted); assertEquals(UserPackageCardRules.Level.EXHAUSTED, UserPackageCardRules.level(m))
    }

    @Test fun no_limit_means_unlimited_not_a_percent() {
        val s = RouterUserSnapshot(usedUptimeSeconds = 10, usedBytes = 10, profileAssignments = listOf(a("p", UserProfileState.ACTIVE, uptime = null, transfer = null)))
        val c = UserPackageCardRules.build(s).single()
        assertTrue(c.time!!.unlimited); assertNull(c.time!!.percent); assertNull(UserPackageCardRules.level(c.time!!))
    }
}
