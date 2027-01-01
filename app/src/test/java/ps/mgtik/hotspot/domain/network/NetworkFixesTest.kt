package ps.mgtik.hotspot.domain.network

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NetworkFixesTest {
    private fun iface(name: String, running: Boolean = true) =
        mapOf(".id" to "*$name", "name" to name, "type" to "ether", "running" to "$running", "disabled" to "false")

    private fun pcc(i: Int, extra: Map<String, String> = emptyMap()) = mapOf(
        ".id" to "*P$i", "chain" to "prerouting", "action" to "mark-connection", "new-connection-mark" to "c$i",
        "per-connection-classifier" to "both-addresses:2/$i", "connection-mark" to "no-mark", "in-interface" to "lan",
        "bytes" to "10", "hotspot" to "auth"
    ) + extra

    private fun snap(rules: List<Row>, wan2Running: Boolean = true) = NetAnalyzer.analyze(
        NetRaw(
            interfaces = listOf(iface("w1"), iface("w2", wan2Running), iface("w3"), iface("lan")),
            addresses = listOf(mapOf("address" to "192.168.88.1/24", "interface" to "lan")),
            dhcpClients = listOf(mapOf("interface" to "w1"), mapOf("interface" to "w2"), mapOf("interface" to "w3")),
            routes = listOf(1, 2).map { mapOf("dst-address" to "0.0.0.0/0", "routing-mark" to "to$it", "gateway" to "w$it") },
            mangle = rules + listOf(1, 2).map { mapOf("action" to "mark-routing", "connection-mark" to "c${it - 1}", "new-routing-mark" to "to$it") }
        ), "192.168.88.1", 1_000
    )

    @Test fun planKeepsEveryMatcherAndClassifierType() {
        val three = listOf(pcc(0), pcc(1))
        val add = (WanPlanner.plan(snap(three), "lan", setOf("w2"), "t") as WanPlanner.Plan.Apply).add.single()
        assertEquals("auth", add["hotspot"])
        assertFalse("bytes" in add)
    }

    @Test fun differingMatchersAreRefused() {
        val rules = listOf(pcc(0), pcc(1, mapOf("src-address" to "10.0.0.0/24")))
        assertEquals(WanPlanner.Plan.Refused(WanPlanner.Refusal.UNSAFE_BALANCER), WanPlanner.plan(snap(rules), "lan", setOf("w2"), "t"))
    }

    @Test fun lastInternetPathIsDetected() {
        val s = snap(emptyList())
        assertFalse(NetSafety.cutsLastInternet(s, emptyMap(), "w1"))
        assertTrue(NetSafety.cutsLastInternet(s, mapOf("w2" to WanState.NO_INTERNET, "w3" to WanState.LINK_DOWN), "w1"))
        assertFalse(NetSafety.cutsLastInternet(s, emptyMap(), "lan"))
    }

    @Test fun dnsCheckOnlyForLanAddress() {
        assertTrue(NetSafety.isLanAddress(snap(emptyList()), "192.168.88.1"))
        assertFalse(NetSafety.isLanAddress(snap(emptyList()), "router.example.com"))
    }

    @Test fun wanSideArpIsNotALanDevice() {
        val lan = LanAnalyzer.analyze(
            LanRaw(
                arp = listOf(
                    mapOf("mac-address" to "AA:00:00:00:00:01", "address" to "10.0.0.1", "interface" to "w1", "complete" to "true"),
                    mapOf("mac-address" to "AA:00:00:00:00:02", "address" to "192.168.88.5", "interface" to "lan", "complete" to "true")
                ),
                wanInterfaces = setOf("w1")
            )
        )
        assertEquals(listOf("AA:00:00:00:00:02"), lan.devices.map { it.mac })
        assertEquals(setOf("AA:00:00:00:00:01"), lan.wanMacs)
    }

    @Test fun linkDownOnFirstReadRaisesAnEvent() {
        val state = NetMonitor.step(MonitorState(), snap(emptyList(), wan2Running = false), emptyMap())
        assertTrue(state.events.any { it.iface == "w2" && it.wanState == WanState.LINK_DOWN })
    }

    private fun codes(raw: NetRaw): List<FindingCode> =
        NetAdvisor.diagnose(NetMonitor.step(MonitorState(), NetAnalyzer.analyze(raw, "192.168.88.1", 1_000), emptyMap()), null, emptyMap()).map { it.code }

    private val oneWan = NetRaw(
        interfaces = listOf(iface("w1"), iface("lan")),
        addresses = listOf(mapOf("address" to "192.168.88.1/24", "interface" to "lan")),
        dhcpClients = listOf(mapOf("interface" to "w1"))
    )

    @Test fun srcNatOnProviderPortCountsAsNat() {
        assertTrue(FindingCode.WAN_NO_NAT in codes(oneWan))
        val nat = listOf(mapOf("chain" to "srcnat", "action" to "src-nat", "out-interface" to "w1"))
        assertFalse(FindingCode.WAN_NO_NAT in codes(oneWan.copy(srcNat = nat)))
    }

    @Test fun disabledBalancerDoesNotConflictWithFasttrack() {
        val raw = oneWan.copy(fasttrack = listOf(mapOf("action" to "fasttrack-connection")))
        assertTrue(FindingCode.FASTTRACK_WITH_BALANCER in codes(raw.copy(mangle = listOf(pcc(0)))))
        assertFalse(FindingCode.FASTTRACK_WITH_BALANCER in codes(raw.copy(mangle = listOf(pcc(0, mapOf("disabled" to "true"))))))
    }
}
