package ps.mgtik.hotspot.domain.network

import org.junit.Assert.assertEquals
import org.junit.Test
import ps.mgtik.hotspot.domain.network.BalanceBuilder.Method
import ps.mgtik.hotspot.domain.network.BalanceBuilder.Refusal

class BalanceBuilderTest {
    private val lines = listOf(
        BalanceBuilder.Line("ether1", "10.0.1.1", 100),
        BalanceBuilder.Line("ether2", "10.0.2.1", 50),
        BalanceBuilder.Line("ether3", "10.0.3.1", 50)
    )

    private fun build(m: Method, raw: NetRaw = NetRaw()) =
        BalanceBuilder.build(m, lines, "bridgeLocal", "172.16.1.0/24", raw)

    private fun values(m: Method, key: String) =
        (build(m) as BalanceBuilder.Result.Preview).add.mapNotNull { it.params[key] }

    @Test fun pccFollowsWeights() = assertEquals(
        (0..3).map { "both-addresses-and-ports:4/$it" }, values(Method.PCC, "per-connection-classifier"))

    @Test fun nthCountsDown() = assertEquals(listOf("4,1", "3,1", "2,1", "1,1"), values(Method.NTH, "nth"))

    @Test fun refusesExistingBalancer() = assertEquals(
        BalanceBuilder.Result.Refused(Refusal.EXISTING_BALANCER),
        build(Method.PCC, NetRaw(mangle = listOf(mapOf("nth" to "2,1")))))

    @Test fun keepsExistingMasquerade() {
        val raw = NetRaw(nat = listOf(mapOf("action" to "masquerade", "out-interface" to "ether1")))
        val add = (build(Method.PCC, raw) as BalanceBuilder.Result.Preview).add
        assertEquals(2, add.count { it.menu == "/ip/firewall/nat" })
    }

    @Test fun refusesRouterOs7Routes() = assertEquals(
        BalanceBuilder.Result.Refused(Refusal.ROUTEROS_7),
        build(Method.PCC, NetRaw(routes = listOf(mapOf("dst-address" to "0.0.0.0/0", "routing-table" to "main")))))
}
