package ps.mgtik.hotspot.domain.network

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class WanTrafficTest {
    private fun s(rx: Long?, tx: Long?, type: String = "ether") = CounterSample(type, true, rx, tx)

    @Test fun ethernetAndPppoeRatesComeFromCounterDeltas() {
        val before = mapOf("ether1" to s(0, 0), "pppoe-out1" to s(1_000, 0, "pppoe-out"))
        val after = mapOf("ether1" to s(3_750_000, 0), "pppoe-out1" to s(1_251_000, 0, "pppoe-out"))
        val rows = WanTrafficMath.rows(listOf("ether1", "pppoe-out1"), emptySet(), before, after, 10.0)
        assertEquals(3_000_000L, rows[0].rxBps)
        assertEquals(1_000_000L, rows[1].rxBps)
        assertEquals(listOf(75, 25), rows.map { it.sharePercent })
    }

    @Test fun firstReadAndCounterResetHaveNoRate() {
        val now = mapOf("ether1" to s(10, 10))
        assertNull(WanTrafficMath.rows(listOf("ether1"), emptySet(), emptyMap(), now, 10.0)[0].rxBps)
        assertNull(WanTrafficMath.rows(listOf("ether1"), emptySet(), mapOf("ether1" to s(99, 99)), now, 10.0)[0].rxBps)
    }

    @Test fun pppoeCarrierIsNotCountedTwiceInShares() {
        val zero = s(0, 0)
        val before = mapOf("ether1" to zero, "pppoe-out1" to zero, "ether2" to zero)
        val after = mapOf("ether1" to s(100, 0), "pppoe-out1" to s(100, 0), "ether2" to s(100, 0))
        val rows = WanTrafficMath.rows(listOf("ether1", "pppoe-out1", "ether2"), setOf("ether1"), before, after, 1.0)
        assertEquals(listOf(null, 50, 50), rows.map { it.sharePercent })
    }

    @Test fun analyzerReportsPppoeInterfaceNotItsCarrierAsWan() {
        val raw = NetRaw(
            interfaces = listOf(
                mapOf("name" to "ether1", "type" to "ether"), mapOf("name" to "pppoe-out1", "type" to "pppoe-out"),
                mapOf("name" to "ether2", "type" to "ether")
            ),
            pppoeClients = listOf(mapOf("name" to "pppoe-out1", "interface" to "ether1")),
            dhcpClients = listOf(mapOf("interface" to "ether2"))
        )
        val wans = NetAnalyzer.analyze(raw, "192.168.88.1", 0).wans.map { it.iface }
        assertEquals(listOf("pppoe-out1", "ether2"), wans)
    }
}
