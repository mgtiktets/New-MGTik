package ps.mgtik.hotspot.domain.network

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import ps.mgtik.hotspot.domain.network.NetworkPlans as P
import ps.mgtik.hotspot.domain.network.NetworkServices as NS

class DhcpReserveTest {
    private val mac = "AA:BB:CC:DD:EE:FF"
    private fun lease(id: String, mac: String, ip: String, dynamic: Boolean) =
        mapOf(".id" to id, "mac-address" to mac, "address" to ip, "server" to "dhcp1", "dynamic" to dynamic.toString())
    private fun tables(vararg leases: Map<String, String>) =
        mapOf(NS.DHCP to listOf(mapOf("name" to "dhcp1")), NS.DHCP_LEASE to leases.toList())
    private fun reserve(ip: String, t: Map<String, List<Row>>) = P.plan(P.Request.Reserve("dhcp1", mac, ip), t)
    private val connected = lease("*1", mac, "192.168.88.10", true)

    /** يحاكي make-static؛ معرّف العقد يتغير عمداً كي لا يعتمد التنفيذ على بقائه. */
    private inner class Router(val failSet: Boolean = false, val ignoreCommand: Boolean = false) : P.Io {
        val leases = mutableListOf(connected)
        override suspend fun print(path: String): List<Row> = leases.toList()
        override suspend fun add(path: String, values: Map<String, String>) = error("unused")
        override suspend fun command(path: String, values: Map<String, String>) {
            assertEquals(NS.MAKE_STATIC, path)
            if (!ignoreCommand) leases[0] = leases[0] + ("dynamic" to "false") + (".id" to "*9")
        }
        override suspend fun set(path: String, id: String?, values: Map<String, String>) {
            if (failSet) error("rejected")
            val i = leases.indexOfFirst { it[".id"] == id }
            leases[i] = leases[i] + values
        }
        override suspend fun remove(path: String, id: String) { leases.removeAll { it[".id"] == id } }
    }

    @Test fun connectedDeviceKeepsItsAddress() {
        val p = reserve("192.168.88.10", tables(connected))
        assertEquals(listOf(P.Step.MakeStatic("*1", mac, "dhcp1", null)), p.steps)
    }

    @Test fun refusesExistingStaticAndForeignAddress() {
        assertFalse(reserve("192.168.88.10", tables(lease("*1", mac, "192.168.88.10", false))).executable)
        val other = lease("*2", "11:22:33:44:55:66", "192.168.88.20", true)
        assertFalse(reserve("192.168.88.20", tables(connected, other)).executable)
    }

    @Test fun deviceWithoutLeaseIsAdded() {
        assertTrue(reserve("192.168.88.30", tables()).steps.single() is P.Step.Add)
    }

    @Test fun makesStaticThenChangesAddress() = runBlocking {
        val router = Router()
        assertTrue(P.execute(reserve("192.168.88.50", tables(connected)), router).ok)
        assertEquals("192.168.88.50", router.leases.single()["address"])
        assertEquals("false", router.leases.single()["dynamic"])
    }

    @Test fun failedAddressChangeRemovesTheStaticLease() = runBlocking {
        val router = Router(failSet = true)
        val outcome = P.execute(reserve("192.168.88.50", tables(connected)), router)
        assertFalse(outcome.ok)
        assertTrue(outcome.rollbackFailed.isEmpty())
        assertTrue(router.leases.isEmpty())
    }

    @Test fun silentlyIgnoredCommandIsReportedAndLeaseKept() = runBlocking {
        val router = Router(ignoreCommand = true)
        assertFalse(P.execute(reserve("192.168.88.10", tables(connected)), router).ok)
        assertEquals(listOf(connected), router.leases)
    }
}
