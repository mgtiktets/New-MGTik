package ps.mgtik.hotspot.discovery

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import ps.mgtik.hotspot.discovery.core.DeviceMerger
import ps.mgtik.hotspot.discovery.core.RawRecord
import ps.mgtik.hotspot.discovery.core.SourceKind

class DeviceMergerTest {
    private val mac = "08:10:76:A1:44:9C"
    private fun arp(ip: String, m: String?, complete: Boolean = true) = RawRecord(SourceKind.ARP, m, ip, "bridge", active = complete)
    private fun lease(ip: String, m: String, host: String? = null, cid: String? = null, bound: Boolean = true) =
        RawRecord(SourceKind.DHCP_LEASE, m, ip, "dhcp1", hostname = host, clientId = cid, active = bound)
    private fun host(m: String, port: String) = RawRecord(SourceKind.BRIDGE_HOST, m, null, port, bridge = "bridge")

    @Test fun `device only in arp`() {
        val r = DeviceMerger.merge("r1", listOf(arp("192.168.88.10", mac)))
        assertEquals(1, r.devices.size); val d = r.devices[0]
        assertEquals(setOf(SourceKind.ARP), d.sources); assertEquals("192.168.88.10", d.primaryIp); assertNull(d.dhcpHostname)
    }

    @Test fun `device only in dhcp`() {
        val d = DeviceMerger.merge("r1", listOf(lease("192.168.88.10", mac, "host1"))).devices.single()
        assertEquals(setOf(SourceKind.DHCP_LEASE), d.sources); assertEquals("host1", d.dhcpHostname)
    }

    @Test fun `same device in several sources merges into one with separate l2 and l3 interfaces`() {
        val r = DeviceMerger.merge("r1", listOf(arp("192.168.88.10", mac), lease("192.168.88.10", mac, "ap1"), host(mac, "ether3")))
        val d = r.devices.single()
        assertEquals(setOf(SourceKind.ARP, SourceKind.DHCP_LEASE, SourceKind.BRIDGE_HOST), d.sources)
        assertEquals("bridge", d.l3Interface); assertEquals("ether3", d.port); assertEquals(3, r.stats.inputRecords)
    }

    @Test fun `ambiguous bridge and neighbor interfaces are not promoted to topology links`() {
        val a = RawRecord(SourceKind.BRIDGE_HOST, mac, null, "ether2", bridge = "br-lan")
        val b = RawRecord(SourceKind.BRIDGE_HOST, mac, null, "ether5", bridge = "br-lan")
        val n1 = RawRecord(SourceKind.NEIGHBOR, mac, null, "bridge", hostname = "ap-east", extra = mapOf("interface-name" to "ether1"))
        val n2 = RawRecord(SourceKind.NEIGHBOR, mac, null, "bridge", hostname = "ap-east", extra = mapOf("interface-name" to "ether3"))
        val d = DeviceMerger.merge("r1", listOf(a, b, n1, n2)).devices.single()
        assertNull(d.port)
        assertEquals("br-lan", d.bridge)
        assertNull(d.neighborInfo["interface-name"])
        assertEquals("ap-east", d.neighborIdentity)
    }

    @Test fun `duplicate records do not create duplicate devices`() {
        val r = DeviceMerger.merge("r1", listOf(arp("192.168.88.10", mac), arp("192.168.88.10", mac), arp("192.168.88.10", mac.lowercase())))
        assertEquals(1, r.devices.size)
    }

    @Test fun `device changing ip keeps one identity and prefers active lease address`() {
        val d = DeviceMerger.merge("r1", listOf(arp("192.168.88.10", mac), lease("192.168.88.77", mac, bound = true))).devices.single()
        assertEquals("192.168.88.77", d.primaryIp); assertEquals(setOf("192.168.88.10", "192.168.88.77"), d.ips)
    }

    @Test fun `no hostname device stays without hostname`() {
        val d = DeviceMerger.merge("r1", listOf(arp("192.168.88.10", mac), lease("192.168.88.10", mac))).devices.single()
        assertNull(d.dhcpHostname); assertNull(d.neighborIdentity)
    }

    @Test fun `ip alone never merges different macs and conflicts are flagged`() {
        val m2 = "E8:94:F6:2D:90:7A"
        val r = DeviceMerger.merge("r1", listOf(arp("192.168.88.10", mac), lease("192.168.88.10", m2, bound = false)))
        assertEquals(2, r.devices.size); assertTrue(r.devices.all { it.ipConflict }); assertEquals(1, r.stats.ipConflicts)
    }

    @Test fun `incomplete arp without mac is attached only when ip owner is unique else unresolved`() {
        val withOwner = DeviceMerger.merge("r1", listOf(lease("192.168.88.10", mac), arp("192.168.88.10", null, complete = false)))
        assertEquals(1, withOwner.devices.size); assertEquals(0, withOwner.unresolved.size)
        assertEquals(setOf(SourceKind.DHCP_LEASE, SourceKind.ARP), withOwner.devices[0].sources)
        val orphan = DeviceMerger.merge("r1", listOf(arp("192.168.88.99", null, complete = false)))
        assertEquals(0, orphan.devices.size); assertEquals(1, orphan.unresolved.size)
        val ambiguous = DeviceMerger.merge("r1", listOf(lease("192.168.88.10", mac, bound = false), lease("192.168.88.10", "E8:94:F6:2D:90:7A", bound = false), arp("192.168.88.10", null, false)))
        assertEquals(1, ambiguous.unresolved.size)
    }

    @Test fun `multicast and broadcast macs are dropped and counted`() {
        val r = DeviceMerger.merge("r1", listOf(arp("224.0.0.1", "01:00:5E:00:00:01"), arp("192.168.88.255", "FF:FF:FF:FF:FF:FF"), arp("192.168.88.10", mac)))
        assertEquals(1, r.devices.size); assertEquals(2, r.stats.droppedInvalidMac)
    }

    @Test fun `random mac is flagged and never merged with another mac but shared stable client id is a link candidate`() {
        val a = "9A:2F:5C:71:0D:E8"; val b = "DA:11:40:9E:03:6B"
        val r = DeviceMerger.merge("r1", listOf(lease("192.168.88.34", a, cid = "ff:aa:bb:cc:dd:01:02"), lease("192.168.88.35", b, cid = "FF:AA:BB:CC:DD:01:02")))
        assertEquals(2, r.devices.size); assertTrue(r.devices.all { it.randomizedMac })
        assertEquals(1, r.linkCandidates.size)
        assertEquals(setOf("r1|$a", "r1|$b"), setOf(r.linkCandidates[0].first, r.linkCandidates[0].second))
    }

    @Test fun `mac derived client id is not a link signal`() {
        val a = "9A:2F:5C:71:0D:E8"; val b = "DA:11:40:9E:03:6B"
        val r = DeviceMerger.merge("r1", listOf(lease("192.168.88.34", a, cid = "1:9a:2f:5c:71:d:e8"), lease("192.168.88.35", b, cid = "1:da:11:40:9e:3:6b")))
        assertTrue(r.linkCandidates.isEmpty())
        assertTrue(DeviceMerger.isMacDerivedClientId("1:9a:2f:5c:71:d:e8", a)); assertFalse(DeviceMerger.isMacDerivedClientId("ff:1:2", a))
    }

    @Test fun `different routers never share identity keys`() {
        val k1 = DeviceMerger.merge("r1", listOf(arp("192.168.88.10", mac))).devices.single().key
        val k2 = DeviceMerger.merge("r2", listOf(arp("192.168.88.10", mac))).devices.single().key
        assertNotEquals(k1, k2)
    }

    @Test fun `neighbor identity is kept apart from dhcp hostname`() {
        val n = RawRecord(SourceKind.NEIGHBOR, mac, "192.168.88.10", "bridge", hostname = "cap-lobby", extra = mapOf("board" to "cAP lite"))
        val d = DeviceMerger.merge("r1", listOf(n, lease("192.168.88.10", mac, "dhcp-name"))).devices.single()
        assertEquals("cap-lobby", d.neighborIdentity); assertEquals("dhcp-name", d.dhcpHostname); assertEquals("cAP lite", d.neighborInfo["board"])
    }

    @Test fun `large input merges deterministically`() {
        val recs = (1..3000).flatMap { i ->
            val m = "02:00:00:%02X:%02X:%02X".format(i shr 16 and 0xff, i shr 8 and 0xff, i and 0xff)
            listOf(arp("10.0.${i / 250}.${i % 250 + 1}", m), lease("10.0.${i / 250}.${i % 250 + 1}", m, "h$i"), host(m, "ether${i % 4}"))
        }
        val a = DeviceMerger.merge("r1", recs); val b = DeviceMerger.merge("r1", recs.reversed())
        assertEquals(3000, a.devices.size); assertEquals(a.devices.map { it.key }, b.devices.map { it.key })
    }
}
