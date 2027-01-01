package ps.mgtik.hotspot.discovery

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import ps.mgtik.hotspot.data.discovery.ActiveNetworkScanParser
import ps.mgtik.hotspot.data.discovery.ActiveNetworkScanPolicy

class ActiveNetworkScanTest {
    private fun row(vararg fields: Pair<String, String>) =
        JsonObject(fields.associate { it.first to JsonPrimitive(it.second) })

    @Test fun `active scan scope is bounded to 256 addresses`() {
        assertTrue(ActiveNetworkScanPolicy.isAllowedCidr("172.16.1.0/24"))
        assertTrue(ActiveNetworkScanPolicy.isAllowedCidr("172.16.1.7/32"))
        assertFalse(ActiveNetworkScanPolicy.isAllowedCidr("172.16.0.0/23"))
        assertFalse(ActiveNetworkScanPolicy.isAllowedCidr("0.0.0.0/0"))
        assertFalse(ActiveNetworkScanPolicy.isAllowedCidr("300.16.1.0/24"))
        assertFalse(ActiveNetworkScanPolicy.isAllowedCidr("172.16.1.0"))
    }

    @Test fun `duration is explicitly bounded`() {
        assertTrue(ActiveNetworkScanPolicy.isAllowedDuration(8))
        assertTrue(ActiveNetworkScanPolicy.isAllowedDuration(5))
        assertTrue(ActiveNetworkScanPolicy.isAllowedDuration(12))
        assertFalse(ActiveNetworkScanPolicy.isAllowedDuration(4))
        assertFalse(ActiveNetworkScanPolicy.isAllowedDuration(13))
    }

    @Test fun `parser keeps only unique responding addresses inside requested range`() {
        val hosts = ActiveNetworkScanParser.parse(
            "172.16.1.0/24",
            listOf(
                row("address" to "172.16.1.1"),
                row("address" to "172.16.1.20", "mac-address" to "AA:BB:CC:DD:EE:01", "time" to "2ms", "dns" to "printer.lan"),
                row("address" to "172.16.1.20", "mac-address" to "AA:BB:CC:DD:EE:01"),
                row("address" to "172.16.2.20", "mac-address" to "AA:BB:CC:DD:EE:02"),
                row("mac-address" to "AA:BB:CC:DD:EE:03")
            )
        )
        assertEquals(listOf("172.16.1.1", "172.16.1.20"), hosts.map { it.address })
        assertEquals(null, hosts.first().macAddress)
        assertEquals("AA:BB:CC:DD:EE:01", hosts[1].macAddress)
        assertEquals("2ms", hosts[1].responseTime)
        assertEquals("printer.lan", hosts[1].dnsName)
    }

    @Test fun `parser refuses broad or invalid scan scope`() {
        assertTrue(ActiveNetworkScanParser.parse("172.16.0.0/23", emptyList()).isEmpty())
        assertTrue(ActiveNetworkScanParser.parse("bad", emptyList()).isEmpty())
    }
}
