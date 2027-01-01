package ps.mgtik.hotspot.discovery

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import ps.mgtik.hotspot.discovery.core.*
import ps.mgtik.hotspot.discovery.run.*

class ScopeFilterTest {
    private val ds = DeviceMerger.merge("r", listOf(
        RawRecord(SourceKind.ARP, "08:10:76:A1:44:01", "192.168.88.10", "bridge", active = true), RawRecord(SourceKind.BRIDGE_HOST, "08:10:76:A1:44:01", null, "ether2", bridge = "bridge"),
        RawRecord(SourceKind.ARP, "08:10:76:A1:44:02", "192.168.89.20", "wlan1", active = true),
        RawRecord(SourceKind.ARP, "08:10:76:A1:44:03", "10.1.1.1", "ether5", active = true)
    )).devices

    @Test fun `cidr matching and validation`() {
        assertTrue(ScopeFilter.cidrContains("192.168.88.0/24", "192.168.88.200")); assertFalse(ScopeFilter.cidrContains("192.168.88.0/24", "192.168.89.1"))
        assertTrue(ScopeFilter.cidrContains("192.168.0.0/16", "192.168.89.1")); assertTrue(ScopeFilter.cidrContains("0.0.0.0/0", "8.8.8.8")); assertTrue(ScopeFilter.cidrContains("10.1.1.1/32", "10.1.1.1"))
        assertFalse(ScopeFilter.cidrContains("bad", "10.1.1.1")); assertFalse(ScopeFilter.cidrContains("10.0.0.0/8", "999.1.1.1"))
        assertTrue(ScopeFilter.validCidr("192.168.88.0/24")); for (b in listOf("192.168.88.0", "300.1.1.1/24", "1.1.1.1/33", "", null)) assertFalse(b.toString(), ScopeFilter.validCidr(b))
    }

    @Test fun `scope modes select the right devices and force only when scoped`() {
        val needs: (MergedDevice) -> Boolean = { it.mac.endsWith("02") }
        assertEquals(3 to false, ScopeFilter.select(ds, DiscoveryScope(), needs).let { it.first.size to it.second })
        val r = ScopeFilter.select(ds, DiscoveryScope(ScopeMode.RANGE, cidr = "192.168.88.0/24"), needs); assertEquals(listOf("08:10:76:A1:44:01"), r.first.map { it.mac }); assertTrue(r.second)
        assertEquals(listOf("08:10:76:A1:44:01"), ScopeFilter.select(ds, DiscoveryScope(ScopeMode.INTERFACE, iface = "ether2"), needs).first.map { it.mac })
        assertEquals(listOf("08:10:76:A1:44:02"), ScopeFilter.select(ds, DiscoveryScope(ScopeMode.UNKNOWN_ONLY), needs).first.map { it.mac })
        assertEquals(2, ScopeFilter.select(ds, DiscoveryScope(ScopeMode.REFRESH), needs).first.size)
        assertTrue(ScopeFilter.select(ds, DiscoveryScope(ScopeMode.RANGE, cidr = null), needs).first.isEmpty())
    }
}
