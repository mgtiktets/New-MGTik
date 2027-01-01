package ps.mgtik.hotspot.domain.tethering

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.TimeZone

class EnforcementTest {
    private fun body(settings: TetherSettings) =
        RouterScriptCompiler.scriptBody(emptyList(), settings, 0, TimeZone.getTimeZone("UTC"))

    @Test fun ttlDropNeverRunsAfterThisRouterDecrements() {
        EnforcementPlanner.rules(0).filter { it.attrs["action"] == "drop" }.forEach {
            assertEquals(EnforcementPlanner.RAW, it.path)
            assertEquals("prerouting", it.attrs["chain"])
        }
    }

    @Test fun directTtlIsNeverDropped() {
        (0..2).forEach { hops ->
            val shared = EnforcementPlanner.sharedTtls(hops)
            EnforcementPlanner.directTtls(hops).forEach { assertFalse(it in shared) }
        }
    }

    @Test fun detectionPrecedesDrop() {
        val actions = EnforcementPlanner.rules(0).map { it.attrs["action"] }
        assertTrue(actions.indexOfLast { it == "add-src-to-address-list" } < actions.indexOfFirst { it == "drop" })
    }

    @Test fun autoBlockOnlyWhenEnabledAndRequiresMixedTtlEvidence() {
        val disabled = body(TetherSettings())
        val enabled = body(TetherSettings(autoBlock = true))
        assertFalse(disabled.contains("timeout=15m"))
        assertTrue(enabled.contains("timeout=15m"))
        assertTrue(enabled.contains(EnforcementPlanner.DIRECT_HIT_LIST))
    }

    @Test fun enforcementDoesNotInsertFilterAcceptRulesAroundFastTrack() {
        val script = RouterScriptCompiler.install(emptyList(), TetherSettings(), 0, TimeZone.getTimeZone("UTC"))
        assertFalse(script.contains("/ip firewall filter add"))
        assertFalse(EnforcementPlanner.rules(0).any { it.path == EnforcementPlanner.FILTER })
        assertTrue(script.contains("/ip firewall raw add"))
        assertTrue(script.contains("place-before=0"))
    }

    @Test fun commonDirectTtlsAreNotClassifiedAsForwarded() {
        (0..2).forEach { hops ->
            assertTrue(EnforcementPlanner.directTtls(hops).contains(255 - hops))
            assertTrue(EnforcementPlanner.sharedTtls(hops).contains(254 - hops))
        }
    }
}
