package ps.mgtik.hotspot.discovery

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import ps.mgtik.hotspot.discovery.core.Mac
import ps.mgtik.hotspot.discovery.core.MacClass
import ps.mgtik.hotspot.discovery.core.RecordParsers
import ps.mgtik.hotspot.discovery.core.SourceKind

class MacAndParsersTest {
    @Test fun `normalize accepts common formats and rejects garbage`() {
        assertEquals("08:10:76:A1:44:9C", Mac.normalize("08:10:76:a1:44:9c"))
        assertEquals("08:10:76:A1:44:9C", Mac.normalize("08-10-76-A1-44-9C"))
        assertEquals("08:10:76:A1:44:9C", Mac.normalize("0810.76a1.449c"))
        assertEquals("08:10:76:A1:44:9C", Mac.normalize(" 081076A1449C "))
        assertNull(Mac.normalize("08:10:76:A1:44")); assertNull(Mac.normalize("ZZ:10:76:A1:44:9C")); assertNull(Mac.normalize(null)); assertNull(Mac.normalize(""))
    }

    @Test fun `classify uses IG and UL bits`() {
        assertEquals(MacClass.UNICAST_GLOBAL, Mac.classify("08:10:76:A1:44:9C"))
        assertEquals(MacClass.UNICAST_LOCAL, Mac.classify("9A:2F:5C:71:0D:E8")) // 0x9A: بتّ 0x02 مضبوط
        assertEquals(MacClass.UNICAST_LOCAL, Mac.classify("02:00:00:00:00:01"))
        assertEquals(MacClass.MULTICAST, Mac.classify("01:00:5E:00:00:01"))
        assertEquals(MacClass.INVALID, Mac.classify("FF:FF:FF:FF:FF:FF"))
        assertEquals(MacClass.INVALID, Mac.classify("00:00:00:00:00:00"))
        assertEquals(MacClass.INVALID, Mac.classify("nonsense"))
    }

    @Test fun `arp parser ignores disabled and invalid and keeps incomplete without mac`() {
        assertNull(RecordParsers.arp(mapOf("address" to "192.168.88.5", "mac-address" to "08:10:76:A1:44:9C", "disabled" to "true")))
        assertNull(RecordParsers.arp(mapOf("address" to "192.168.88.5", "invalid" to "true")))
        assertNull(RecordParsers.arp(mapOf("address" to "192.168.88.6", "mac-address" to "08:10:76:A1:44:9D", "dynamic" to "false")))
        val inc = RecordParsers.arp(mapOf("address" to "192.168.88.9", "interface" to "bridge", "complete" to "false"))!!
        assertNull(inc.mac); assertEquals(false, inc.active)
        val ok = RecordParsers.arp(mapOf("address" to "192.168.88.5", "mac-address" to "08:10:76:a1:44:9c", "interface" to "bridge", "complete" to "true", "dynamic" to "true"))!!
        assertEquals("08:10:76:A1:44:9C", ok.mac); assertEquals(true, ok.active); assertEquals(SourceKind.ARP, ok.source)
    }

    @Test fun `lease parser prefers active fields and maps status`() {
        val r = RecordParsers.lease(mapOf(
            "address" to "192.168.88.200", "mac-address" to "AA:AA:AA:AA:AA:AA", "active-address" to "192.168.88.50",
            "active-mac-address" to "F0:25:B7:19:C2:04", "host-name" to "Galaxy-A14", "status" to "bound", "server" to "dhcp1", "client-id" to "1:f0:25:b7:19:c2:4"
        ))!!
        assertEquals("F0:25:B7:19:C2:04", r.mac); assertEquals("192.168.88.50", r.ip); assertEquals(true, r.active); assertEquals("Galaxy-A14", r.hostname)
        val waiting = RecordParsers.lease(mapOf("address" to "192.168.88.60", "mac-address" to "F0:25:B7:19:C2:05", "status" to "waiting"))!!
        assertEquals(false, waiting.active)
    }

    @Test fun `bridge host skips router own entries`() {
        assertNull(RecordParsers.bridgeHost(mapOf("mac-address" to "48:8F:5A:3C:11:20", "local" to "true", "on-interface" to "ether2")))
        val h = RecordParsers.bridgeHost(mapOf("mac-address" to "08:10:76:A1:44:9C", "on-interface" to "ether3", "bridge" to "bridge", "local" to "false", "dynamic" to "true", "age" to "00:00:10"))!!
        assertEquals("ether3", h.iface); assertEquals("bridge", h.bridge); assertNull(h.ip)
        assertNull(RecordParsers.bridgeHost(mapOf("mac-address" to "08:10:76:A1:44:9D", "on-interface" to "ether4", "local" to "false", "dynamic" to "false")))
    }

    @Test fun `neighbor parser keeps announced identity and platform`() {
        val n = RecordParsers.neighbor(mapOf("mac-address" to "C4:AD:34:0B:7E:51", "address" to "192.168.88.11", "identity" to "cap-lobby", "platform" to "MikroTik", "board" to "cAP lite", "interface" to "ether2", "interface-name" to "ether5", "discovered-by" to "lldp,mndp"))!!
        assertEquals("cap-lobby", n.hostname); assertEquals("cAP lite", n.extra["board"]); assertEquals("ether2", n.extra["interface"]); assertEquals("lldp,mndp", n.extra["discovered-by"]); assertEquals("ether5", n.extra["interface-name"])
        assertNull(RecordParsers.neighbor(mapOf("identity" to "x")))
    }

    @Test fun `isUsableKey accepts global and local but not multicast`() {
        assertTrue(Mac.isUsableKey("08:10:76:A1:44:9C")); assertTrue(Mac.isUsableKey("9A:2F:5C:71:0D:E8"))
        assertFalse(Mac.isUsableKey("01:00:5E:00:00:01"))
    }
}
