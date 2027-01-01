package ps.mgtik.hotspot.domain.network

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import ps.mgtik.hotspot.domain.network.NetworkPlans as P
import ps.mgtik.hotspot.domain.network.NetworkPlans.Request
import ps.mgtik.hotspot.domain.network.NetworkServices as N

class NetworkServicesFlexTest {
    private fun row(vararg p: Pair<String, String>): Row = mapOf(*p)
    private val tables = mapOf(
        "/interface" to listOf(row("name" to "ether3")),
        N.POOL to listOf(row(".id" to "*1", "name" to "lan", "ranges" to "192.168.50.10-192.168.50.99"))
    )
    private val dhcp = Request.Dhcp("ether3", "192.168.50.1/24", "", "8.8.8.8", pool = "lan")

    @Test fun existingPoolIsReusedAndValidated() {
        val plan = P.plan(dhcp, tables)
        assertTrue(plan.errors.toString(), plan.executable)
        assertTrue(plan.steps.none { it.path == N.POOL })
        assertEquals("lan", plan.steps.filterIsInstance<P.Step.Add>().single { it.path == N.DHCP }.values["address-pool"])
        assertFalse(P.plan(dhcp.copy(pool = "missing"), tables).executable)
        assertFalse(P.plan(dhcp.copy(gateway = "10.0.0.1/24"), tables).executable)
    }

    @Test fun providerDnsAloneIsAccepted() {
        val request = Request.Dns("", true, "2048")
        assertTrue(P.plan(request, mapOf(N.DNS to listOf(row("dynamic-servers" to "10.0.0.1")))).executable)
        assertFalse(P.plan(request, mapOf(N.DNS to listOf(row("servers" to "")))).executable)
    }

    @Test fun radiusAccountingFollowsTheChoiceWhenAlreadyEnabled() {
        fun steps(current: String, wanted: Boolean) = P.plan(
            Request.Radius("10.0.0.2", "x", ppp = true, hotspot = false, accounting = wanted),
            mapOf(N.PPP_AAA to listOf(row("use-radius" to "true", "accounting" to current)))
        ).steps.filterIsInstance<P.Step.Set>().map { it.values["accounting"] }
        assertEquals(listOf("yes"), steps("false", true))
        assertEquals(listOf("no"), steps("true", false))
        assertTrue(steps("true", true).isEmpty())
    }
}
