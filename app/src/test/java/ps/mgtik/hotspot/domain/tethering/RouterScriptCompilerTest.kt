package ps.mgtik.hotspot.domain.tethering

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.TimeZone

class RouterScriptCompilerTest {
    private val utc = TimeZone.getTimeZone("UTC")
    private fun install(p: List<TetherPolicy>, s: TetherSettings = TetherSettings()) =
        RouterScriptCompiler.install(p, s, 1000, utc)
    private fun user(name: String, action: TetherAction) =
        TetherPolicy(name, name, PolicyTarget.User(UserRef(AccountSource.HOTSPOT, name)), action)

    @Test fun userRuleIsEvaluatedBeforeGlobal() {
        val all = TetherPolicy("g", "g", PolicyTarget.Everyone, TetherAction.BLOCK)
        val s = install(listOf(all, user("ahmad", TetherAction.EXCLUDE)))
        assertTrue(s.indexOf("\"ahmad\"") < s.indexOf("&& true"))
    }

    @Test fun nameCannotInjectCommands() {
        assertEquals("a\\\"\\\$x\\?\\\\", RouterScriptCompiler.escape("a\"\$x?\\\n"))
    }

    @Test fun userManagerPathOnlyWhenNeeded() {
        assertFalse(install(listOf(user("a", TetherAction.BLOCK))).contains("user-manager"))
    }

    @Test fun expiredPolicyIsNotCompiled() {
        assertFalse(install(listOf(user("old", TetherAction.BLOCK).copy(expiresAtMs = 500))).contains("\"old\""))
    }

    @Test fun profilePolicyWithUnknownProfileFailsSafeToMonitor() {
        val policies = listOf(
            TetherPolicy("all", "all", PolicyTarget.Everyone, TetherAction.BLOCK),
            TetherPolicy("vip", "vip", PolicyTarget.Profile(ProfileRef(AccountSource.HOTSPOT, "vip")), TetherAction.ALLOW)
        )
        val script = install(policies)
        assertTrue(script.contains(":local rank 0"))
        assertTrue(script.contains("rank <= 4"))
        assertTrue(script.contains(":set act \"M\""))
    }

    @Test fun userSpecificPolicyKeepsHigherPrecedenceThanUnknownProfileFallback() {
        val policies = listOf(
            TetherPolicy("vip", "vip", PolicyTarget.Profile(ProfileRef(AccountSource.HOTSPOT, "vip")), TetherAction.ALLOW),
            user("ahmad", TetherAction.BLOCK)
        )
        val script = install(policies)
        assertTrue(script.contains(":set rank 6"))
        assertTrue(script.contains("rank <= 4"))
    }

    @Test fun persistentEventsKeepSourceUserProfileAndAppliedAction() {
        val script = install(listOf(user("ahmad", TetherAction.BLOCK)))
        assertTrue(script.contains("local eventKey"))
        assertTrue(script.contains("\$p"))
        assertTrue(script.contains("\$act"))
        assertTrue(script.contains("comment=\$eventKey"))
    }

    @Test fun disabledFeatureOnlyUninstalls() {
        assertEquals(RouterScriptCompiler.uninstall, install(emptyList(), TetherSettings(enabled = false)))
    }

    @Test fun routerZoneComesFromRouterClock() {
        // 2027-01-01 00:00:00 UTC، وساعة الراوتر تقول 03:01
        val zone = RouterScriptCompiler.routerZone(202701010301L, 1_798_761_600_000L)
        assertEquals(3 * 3_600_000, zone.rawOffset)
    }
}
