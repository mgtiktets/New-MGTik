package ps.mgtik.hotspot.domain.network

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NetworkDomainTest {
    private fun iface(name: String, running: Boolean = true, type: String = "ether") =
        mapOf(".id" to "*$name", "name" to name, "type" to type, "running" to "$running", "disabled" to "false")

    private fun pcc(i: Int, mark: String) = mapOf(
        ".id" to "*P$i", "chain" to "prerouting", "action" to "mark-connection", "new-connection-mark" to mark,
        "per-connection-classifier" to "both-addresses:2/$i", "connection-mark" to "no-mark", "in-interface" to "bridge"
    )

    private fun route(mark: String, via: String) = mapOf(
        "dst-address" to "0.0.0.0/0", "routing-mark" to mark, "gateway-status" to "10.0.0.1 reachable via  $via"
    )

    private val raw = NetRaw(
        interfaces = listOf(iface("ether1"), iface("ether2"), iface("ether3"), iface("bridge", type = "bridge")),
        addresses = listOf(mapOf("address" to "192.168.88.1/24", "interface" to "bridge")),
        dhcpClients = listOf(mapOf("interface" to "ether1"), mapOf("interface" to "ether2")),
        routes = listOf(route("to1", "ether1"), route("to2", "ether2")),
        mangle = listOf(
            pcc(0, "c1"), pcc(1, "c2"),
            mapOf("action" to "mark-routing", "connection-mark" to "c1", "new-routing-mark" to "to1"),
            mapOf("action" to "mark-routing", "connection-mark" to "c2", "new-routing-mark" to "to2")
        ),
        hotspots = listOf(mapOf(".id" to "*H", "name" to "hs1", "interface" to "bridge")),
        bridgePorts = listOf(mapOf("interface" to "ether3", "bridge" to "bridge"))
    )

    private val snapshot = NetAnalyzer.analyze(raw, "192.168.88.1", 1_000)

    @Test fun rolesComeFromEvidence() {
        val roles = snapshot.interfaces.associate { it.name to it.role }
        assertEquals(IfRole.WAN, roles["ether1"])
        assertEquals(IfRole.LAN, roles["bridge"])
        assertEquals(IfRole.LAN_PORT, roles["ether3"])
        assertEquals(setOf("bridge", "ether3"), snapshot.managementInterfaces)
        assertEquals("to2", snapshot.wans.first { it.iface == "ether2" }.routingTable)
    }

    @Test fun excludingOneWanPinsHotspotToTheOther() {
        val plan = WanPlanner.plan(snapshot, "bridge", setOf("ether2"), "t1") as WanPlanner.Plan.Apply
        assertEquals(listOf("c1"), plan.add.map { it["new-connection-mark"] })
        assertEquals("*P0", plan.add.single()["place-before"])
        assertTrue(plan.removeIds.isEmpty())
    }

    @Test fun cannotExcludeEveryWan() {
        val plan = WanPlanner.plan(snapshot, "bridge", setOf("ether1", "ether2"), "t")
        assertEquals(WanPlanner.Plan.Refused(WanPlanner.Refusal.NO_WAN_LEFT), plan)
    }

    @Test fun internetLossNeedsThreeConfirmations() {
        val up = snapshot.copy(interfaces = snapshot.interfaces.map { it.copy(address = "10.0.0.2/24") })
        var state = NetMonitor.step(MonitorState(), up, mapOf("ether1" to WanProbe(true, true)))
        repeat(2) { state = NetMonitor.step(state, up, mapOf("ether1" to WanProbe(true, false))) }
        assertEquals(WanState.ONLINE, state.wanStates["ether1"])
        state = NetMonitor.step(state, up, mapOf("ether1" to WanProbe(true, false)))
        assertEquals(WanState.NO_INTERNET, state.wanStates["ether1"])
        assertTrue(state.events.any { it.wanState == WanState.NO_INTERNET })
    }
}

class NetworkSmartTest {
    @Test fun poolSizeSumsRanges() {
        assertEquals(13L, LanAnalyzer.rangeSize("10.0.0.1-10.0.0.10,10.0.1.1-10.0.1.3"))
    }

    @Test fun conflictWhenArpDisagreesWithLease() {
        val lan = LanAnalyzer.analyze(
            LanRaw(
                leases = listOf(mapOf("status" to "bound", "active-address" to "10.0.0.5", "mac-address" to "AA:00:00:00:00:01")),
                arp = listOf(mapOf("address" to "10.0.0.5", "mac-address" to "AA:00:00:00:00:02", "complete" to "true"))
            )
        )
        assertEquals(listOf("10.0.0.5"), lan.conflicts)
    }
}
