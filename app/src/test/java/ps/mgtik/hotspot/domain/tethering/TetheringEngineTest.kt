package ps.mgtik.hotspot.domain.tethering

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import ps.mgtik.hotspot.domain.tethering.AccountSource.HOTSPOT
import ps.mgtik.hotspot.domain.tethering.AccountSource.USER_MANAGER

class TetheringEngineTest {
    private val now = 1_000_000L
    private fun subject(name: String, source: AccountSource = HOTSPOT, profile: String? = "eco") =
        TetherSubject(UserRef(source, name), profile)
    private fun policy(id: String, target: PolicyTarget, action: TetherAction, order: Int = 0, expires: Long? = null) =
        TetherPolicy(id, id, target, action, order, expiresAtMs = expires)
    private fun resolve(s: TetherSubject, p: List<TetherPolicy>, settings: TetherSettings = TetherSettings()) =
        PolicyResolver.resolve(s, p, settings, now)

    private val blockAll = policy("all", PolicyTarget.Everyone, TetherAction.BLOCK)

    @Test fun defaultIsMonitorWithoutBlocking() {
        val d = resolve(subject("a"), emptyList())
        assertEquals(TetherAction.MONITOR, d.action)
        assertFalse(d.enforces)
    }

    @Test fun allowHotspotLeavesUserManagerBlocked() {
        val p = listOf(blockAll, policy("hs", PolicyTarget.Source(HOTSPOT), TetherAction.ALLOW))
        assertEquals(TetherAction.ALLOW, resolve(subject("a"), p).action)
        assertEquals(TetherAction.BLOCK, resolve(subject("a", USER_MANAGER), p).action)
    }

    @Test fun profileExclusionThenSingleUserOverride() {
        val p = listOf(
            blockAll,
            policy("vip", PolicyTarget.Profile(ProfileRef(HOTSPOT, "VIP")), TetherAction.EXCLUDE),
            policy("m", PolicyTarget.User(UserRef(HOTSPOT, "Mohammed")), TetherAction.MONITOR)
        )
        assertEquals(TetherAction.EXCLUDE, resolve(subject("x", profile = "VIP"), p).action)
        assertEquals(TetherAction.MONITOR, resolve(subject("Mohammed", profile = "vip"), p).action)
        assertEquals(TetherAction.BLOCK, resolve(subject("y"), p).action)
        assertEquals(TetherAction.BLOCK, resolve(subject("x", USER_MANAGER, "VIP"), p).action)
    }

    @Test fun expiredExceptionReturnsToInherited() {
        val p = listOf(blockAll, policy("tmp", PolicyTarget.User(UserRef(HOTSPOT, "a")), TetherAction.EXCLUDE, expires = now))
        assertEquals(TetherAction.BLOCK, resolve(subject("a"), p).action)
    }

    @Test fun sameLevelUsesOrderNotListPosition() {
        val t = PolicyTarget.User(UserRef(HOTSPOT, "a"))
        val p = listOf(policy("late", t, TetherAction.BLOCK, order = 2), policy("first", t, TetherAction.ALLOW, order = 1))
        assertEquals("first", resolve(subject("a"), p).winner?.id)
        assertEquals("first", resolve(subject("a"), p.reversed()).winner?.id)
    }

    @Test fun userGroupBeatsProfile() {
        val p = listOf(
            policy("prof", PolicyTarget.Profile(ProfileRef(HOTSPOT, "eco")), TetherAction.BLOCK),
            policy("grp", PolicyTarget.UserGroup(listOf(UserRef(HOTSPOT, "a"))), TetherAction.ALLOW)
        )
        val d = resolve(subject("a"), p)
        assertEquals("grp", d.winner?.id)
        assertEquals(listOf("prof"), d.overridden.map { it.id })
    }

    @Test fun unknownProfileIsFlagged() {
        val p = listOf(policy("prof", PolicyTarget.Profile(ProfileRef(HOTSPOT, "vip")), TetherAction.EXCLUDE))
        assertTrue(resolve(subject("a", profile = null), p).profileUnknown)
    }

    @Test fun unknownProfileNeverTriggersInheritedAutomaticBlock() {
        val p = listOf(
            policy("all", PolicyTarget.Everyone, TetherAction.BLOCK),
            policy("vip", PolicyTarget.Profile(ProfileRef(HOTSPOT, "vip")), TetherAction.ALLOW)
        )
        val decision = resolve(subject("a", profile = null), p)
        assertTrue(decision.profileUnknown)
        assertEquals(TetherAction.MONITOR, decision.action)
        assertFalse(decision.enforces)
        assertTrue(decision.alerts)
    }

    @Test fun explicitUserPolicyStillOverridesUnknownProfile() {
        val p = listOf(
            policy("vip", PolicyTarget.Profile(ProfileRef(HOTSPOT, "vip")), TetherAction.ALLOW),
            policy("user", PolicyTarget.User(UserRef(HOTSPOT, "a")), TetherAction.BLOCK)
        )
        val decision = resolve(subject("a", profile = null), p)
        assertFalse(decision.profileUnknown)
        assertEquals(TetherAction.BLOCK, decision.action)
        assertTrue(decision.enforces)
    }

    @Test fun disabledFeatureNeitherDetectsNorBlocks() {
        val d = resolve(subject("a"), listOf(blockAll), TetherSettings(enabled = false))
        assertFalse(d.detects)
        assertFalse(d.enforces)
    }

    @Test fun manyConnectionsAloneStaysLow() {
        assertEquals(SuspicionLevel.LOW, SuspicionScorer.score(TetherEvidence(false, true, 900)).level)
        assertEquals(SuspicionLevel.UNKNOWN, SuspicionScorer.score(TetherEvidence()).level)
        assertEquals(SuspicionLevel.HIGH, SuspicionScorer.score(TetherEvidence(true, true)).level)
    }
}
