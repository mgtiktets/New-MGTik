package ps.mgtik.hotspot.domain.network

import org.junit.Assert.*
import org.junit.Test

class WanDiscoveryTest {
    private fun report(raw: NetRaw) = WanDiscovery.discover(NetAnalyzer.analyze(raw, "172.16.1.1", 0))
    private val ifaces = listOf(mapOf("name" to "ether1", "type" to "ether"), mapOf("name" to "isp", "type" to "pppoe-out"))
    private val pppoe = listOf(mapOf("name" to "isp", "interface" to "ether1"))

    @Test fun pppoeDependsOnCarrier() {
        val line = report(NetRaw(interfaces = ifaces, pppoeClients = pppoe)).lines.single()
        assertEquals(WanDiscovery.Kind.PPPOE, line.kind)
        assertEquals(listOf("ether1"), line.dependsOn)
        assertNull(line.sharePercent)
    }

    @Test fun incompletePccIsAConflictWithoutWeights() {
        val rule = mapOf(".id" to "*1", "per-connection-classifier" to "both-addresses:2/0", "new-connection-mark" to "a")
        val r = report(NetRaw(interfaces = ifaces, pppoeClients = pppoe, mangle = listOf(rule)))
        assertEquals(setOf(WanDiscovery.Method.PCC), r.methods)
        assertTrue(r.conflicts.any { "ناقصة" in it })
    }

    @Test fun flagsBrokenRoutesSeenOnRealRouter() {
        fun route(id: String, dst: String) = mapOf(".id" to id, "dst-address" to dst, "gateway" to "192.168.10.1",
            "gateway-status" to "192.168.10.1 unreachable", "routing-mark" to "to_wan1")
        val r = report(NetRaw(routes = listOf(route("*3", "0.0.0.0/32"))))
        assertTrue(r.conflicts.any { "0.0.0.0/32" in it })
        assertTrue(r.conflicts.any { "غير قابلة" in it })
    }
}
