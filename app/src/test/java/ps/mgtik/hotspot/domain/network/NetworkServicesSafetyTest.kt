package ps.mgtik.hotspot.domain.network

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import ps.mgtik.hotspot.domain.network.NetworkPlans as P
import ps.mgtik.hotspot.domain.network.NetworkPlans.Request
import ps.mgtik.hotspot.domain.network.NetworkServices as N

class NetworkServicesSafetyTest {
    private fun row(vararg p: Pair<String, String>): Row = mapOf(*p)
    private val dhcp = Request.Dhcp("ether3", "192.168.50.1/24", "192.168.50.10-192.168.50.200", "192.168.50.1")
    private fun dnsTables(remote: String) = mapOf(
        "/interface" to listOf(row("name" to "ether3")),
        N.DNS to listOf(row("servers" to "1.1.1.1", "allow-remote-requests" to remote))
    )

    @Test fun routerAsDnsEnablesRemoteRequestsWithAcknowledgement() {
        val plan = P.plan(dhcp, dnsTables("false"))
        assertEquals("yes", plan.steps.filterIsInstance<P.Step.Set>().single { it.path == N.DNS }.values["allow-remote-requests"])
        assertNotNull(plan.critical)
        assertTrue(P.plan(dhcp, dnsTables("true")).steps.none { it.path == N.DNS })
        assertTrue(P.plan(dhcp.copy(dns = "8.8.8.8"), dnsTables("false")).steps.none { it.path == N.DNS })
    }

    @Test fun hotspotOnManagementInterfaceNeedsAcknowledgementAndCannotRestart() {
        val tables = mapOf(
            N.ADDRESS to listOf(row("address" to "10.0.0.1/24", "interface" to "ether3")),
            N.HOTSPOT to listOf(row(".id" to "*1", "name" to "h", "interface" to "ether3", "disabled" to "false"))
        )
        val management = setOf("10.0.0.9")
        assertNotNull(P.plan(Request.Toggle(N.Service.HOTSPOT, "*1", true), tables, management).critical)
        assertNotNull(P.plan(Request.Delete(N.HOTSPOT, "*1"), tables, management).critical)
        assertFalse(P.plan(Request.Restart(N.Service.HOTSPOT, "*1"), tables, management).executable)
        assertTrue(P.plan(Request.Restart(N.Service.HOTSPOT, "*1"), tables).executable)
    }

    /** راوتر يقبل الأمر ثم يعيد القيمة التي يحددها [stored]. */
    private fun editLease(wanted: String, stored: String?): P.Outcome = runBlocking {
        var current = row(".id" to "*1", "name" to "d", "lease-time" to "1h")
        val plan = P.plan(Request.Edit(N.DHCP, "*1", "lease-time", wanted), mapOf(N.DHCP to listOf(current)))
        val io = object : P.Io {
            override suspend fun print(path: String) = listOf(current)
            override suspend fun add(path: String, values: Map<String, String>) = error("unused")
            override suspend fun set(path: String, id: String?, values: Map<String, String>) {
                current = if (stored == null) current - "lease-time" else current + ("lease-time" to stored)
            }
            override suspend fun remove(path: String, id: String) = error("unused")
        }
        P.execute(plan, io)
    }

    @Test fun editsAreReadBack() {
        assertTrue(editLease("24h", "1d").ok)
        assertTrue(editLease("90m", "01:30:00").ok)
        assertFalse(editLease("2h", "1h").ok)
        val unread = editLease("2h", null)
        assertTrue(unread.ok)
        assertTrue("lease-time" in unread.message)
    }
}
