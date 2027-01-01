package ps.mgtik.hotspot.domain.access

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AccessRulesTest {
    private val device = BlockTarget("AA:BB:CC:00:00:01", "10.0.0.5")
    private val safe = Protected(setOf("11:11:11:11:11:11"), setOf("10.0.0.1"), setOf("10.0.0.2"), setOf("22:22:22:22:22:22"), emptySet())
    private fun check(t: BlockTarget, type: BlockType = BlockType.INTERNET, p: Protected = safe) =
        AccessRules.check(t, type, emptyList(), p)

    @Test fun operatorAndRouterAreProtected() {
        assertEquals(BlockRefusal.OPERATOR, check(BlockTarget(null, "10.0.0.2")))
        assertEquals(BlockRefusal.OPERATOR, check(BlockTarget("22:22:22:22:22:22", "10.0.0.9")))
        assertEquals(BlockRefusal.ROUTER_ITSELF, check(BlockTarget("11:11:11:11:11:11", null)))
        assertEquals(BlockRefusal.OPERATOR_UNKNOWN, check(device, p = safe.copy(operatorIps = emptySet())))
        assertNull(check(device))
    }

    @Test fun layer2BlockNeedsMac() {
        assertEquals(BlockRefusal.MAC_REQUIRED, check(BlockTarget(null, "10.0.0.5"), BlockType.FULL))
    }

    @Test fun rulesMatchMacNotIp() {
        val rule = AccessRules.rules(device, BlockType.INTERNET, emptyList(), 0).single()
        assertEquals("AA:BB:CC:00:00:01", rule.attrs["src-mac-address"])
        assertNull(rule.attrs["src-address"])
        assertEquals("!mgtik-dac-local", rule.attrs["dst-address-list"])
    }

    @Test fun fullAddsBridgeAndHotspotBinding() {
        val paths = AccessRules.rules(device, BlockType.FULL, emptyList(), 0).map { it.path }
        assertTrue(AccessRules.BRIDGE in paths && AccessRules.BINDING in paths)
    }

    @Test fun commentRoundTripKeepsFixedStamp() {
        val c = AccessRules.comment(device.key, BlockType.NETWORK, 0)
        assertTrue(c.endsWith("|000000000000"))
        assertEquals(ActiveBlock(device.key, BlockType.NETWORK, 0), AccessRules.parse(c))
        assertNull(AccessRules.parse("other"))
    }

    @Test fun expiryAcceptsBothDateFormatsAndRollsOver() {
        assertEquals(202701010030L, AccessRules.expiry("dec/31/2026", "23:30:00", 60))
        assertEquals(202701010030L, AccessRules.expiry("2026-12-31", "23:30:00", 60))
        assertNull(AccessRules.endOfDay("2026-13-01"))
    }

    @Test fun servicesAreValidated() {
        assertEquals("443", AccessRules.service("tcp:443")?.get("dst-port"))
        assertEquals("1.2.3.0/24", AccessRules.service("1.2.3.0/24")?.get("dst-address"))
        assertNull(AccessRules.service("tcp:99999"))
    }

    @Test fun ipv6MirrorsMacRulesOnly() {
        fun v6(t: BlockTarget, services: List<String> = emptyList(), type: BlockType = BlockType.INTERNET) =
            AccessRules.rules(t, type, services, 0, ipv6 = true).filter { it.path == AccessRules.FILTER6 }
        assertEquals(1, v6(device).size)
        assertEquals(1, v6(device, listOf("tcp:443", "1.2.3.0/24"), BlockType.SERVICES).size)
        assertTrue(v6(BlockTarget(null, "10.0.0.5")).isEmpty())
        assertTrue("/ipv6" !in AccessRules.expiryScript(false))
        assertTrue("/ipv6 firewall filter" in AccessRules.expiryScript(true))
    }
}
