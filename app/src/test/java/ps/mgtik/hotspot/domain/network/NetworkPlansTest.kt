package ps.mgtik.hotspot.domain.network

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import ps.mgtik.hotspot.domain.network.NetworkPlans as P
import ps.mgtik.hotspot.domain.network.NetworkPlans.Request
import ps.mgtik.hotspot.domain.network.NetworkServices as N

class NetworkPlansTest {
    private fun row(vararg p: Pair<String, String>): Row = mapOf(*p)

    private class Fake(start: Map<String, List<Row>>, var failAddOn: String? = null, var applyThenFail: Boolean = false) : P.Io {
        val db = start.mapValues { it.value.toMutableList() }.toMutableMap()
        private var next = 100
        override suspend fun print(path: String) = db[path].orEmpty().toList()
        override suspend fun add(path: String, values: Map<String, String>) {
            if (path == failAddOn && !applyThenFail) error("rejected")
            db.getOrPut(path) { mutableListOf() }.add(values + (".id" to "*${next++}"))
            if (path == failAddOn) error("reply lost")
        }
        override suspend fun set(path: String, id: String?, values: Map<String, String>) {
            val list = db.getValue(path)
            val i = if (id == null) 0 else list.indexOfFirst { it[".id"] == id }
            list[i] = list[i] + values
        }
        override suspend fun remove(path: String, id: String) { db.getValue(path).removeAll { it[".id"] == id } }
    }

    private val base = mapOf("/interface" to listOf(row("name" to "ether3"), row("name" to "ether4")))
    private val dhcp = Request.Dhcp("ether3", "192.168.50.1/24", "192.168.50.10-192.168.50.200", "192.168.50.1")

    @Test fun dhcpWizardBuildsAndApplies() = runBlocking {
        val plan = P.plan(dhcp, base)
        assertEquals(listOf(N.ADDRESS, N.POOL, N.DHCP_NETWORK, N.DHCP), plan.steps.map { it.path })
        assertEquals("192.168.50.0/24", (plan.steps[2] as P.Step.Add).values["address"])
        val io = Fake(base)
        assertTrue(P.execute(plan, io).ok)
        assertEquals(1, io.db.getValue(N.DHCP).size)
    }

    @Test fun failureRollsBackEvenWhenTheReplyWasLost() = runBlocking {
        for (lost in listOf(false, true)) {
            val io = Fake(base, failAddOn = N.DHCP, applyThenFail = lost)
            val out = P.execute(P.plan(dhcp, base), io)
            assertFalse(out.ok)
            assertTrue(out.rollbackFailed.isEmpty())
            assertTrue(io.db.values.filter { it != io.db["/interface"] }.all { it.isEmpty() })
        }
    }

    @Test fun conflictsBlockThePlan() {
        val tables = base + (N.ADDRESS to listOf(row("address" to "192.168.50.254/24", "interface" to "ether4")))
        val plan = P.plan(dhcp, tables)
        assertFalse(plan.executable)
        assertTrue(plan.steps.isEmpty())
    }

    @Test fun hotspotOnManagementInterfaceIsRefused() {
        val tables = base + (N.ADDRESS to listOf(row("address" to "192.168.50.1/24", "interface" to "ether3")))
        val request = Request.Hotspot("hs", "ether3", "192.168.50.1/24", "192.168.50.10-192.168.50.200", "", "", true, false)
        assertTrue(P.plan(request, tables).executable)
        assertFalse(P.plan(request, tables, setOf("192.168.50.9")).executable)
    }

    @Test fun secretIsNeverShownAndRadiusIsRequired() {
        val plan = P.plan(Request.Radius("10.0.0.2", "topsecret", ppp = true, hotspot = false), base)
        assertTrue(plan.executable)
        assertFalse(plan.preview().joinToString().contains("topsecret"))
        assertFalse(P.plan(Request.Pppoe("isp", "ether3", "10.9.0.1", "10.9.0.2-10.9.0.99", "", "", true), base).executable)
        assertTrue(P.plan(Request.Pppoe("isp", "ether3", "10.9.0.1", "10.9.0.2-10.9.0.99", "", "", false), base).executable)
    }

    @Test fun toggleShowsImpactAndRestartSetsTwice() = runBlocking {
        val tables = base + (N.DHCP to listOf(row(".id" to "*1", "name" to "d", "interface" to "ether3", "disabled" to "false"))) +
            (N.HOTSPOT to listOf(row(".id" to "*2", "name" to "h", "interface" to "ether3", "profile" to "p")))
        assertTrue(P.plan(Request.Toggle(N.Service.DHCP, "*1", true), tables).warnings.any { "HOTSPOT" in it })
        val restart = P.plan(Request.Restart(N.Service.DHCP, "*1"), tables)
        assertEquals(2, restart.steps.size)
        val io = Fake(tables)
        assertTrue(P.execute(restart, io).ok)
        assertEquals("no", io.db.getValue(N.DHCP).single()["disabled"])
    }

    @Test fun suggestedSubnetSkipsUsedOnes() {
        val (gateway, _) = P.suggestSubnet(mapOf(N.ADDRESS to listOf(row("address" to "192.168.50.1/24"))))
        assertEquals("192.168.51.1/24", gateway)
    }
}
