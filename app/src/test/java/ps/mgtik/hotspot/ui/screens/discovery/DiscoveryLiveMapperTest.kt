package ps.mgtik.hotspot.ui.screens.discovery

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import ps.mgtik.hotspot.data.local.entity.NetDeviceEntity
import ps.mgtik.hotspot.data.local.entity.NetEvidenceEntity
import ps.mgtik.hotspot.data.local.entity.NetPresenceEntity

class DiscoveryLiveMapperTest {
    private val now = 1_800_000_000_000L
    private fun dev(
        key: String = "r|08:10:76:A1:44:9C", mac: String = "08:10:76:A1:44:9C", macClass: String = "UNICAST_GLOBAL", ip: String? = "10.0.0.5", port: String? = "ether3", sources: String = "ARP,BRIDGE_HOST",
        vendor: String? = "Netis Systems", vL: String = "HIGH", model: String? = null, mL: String = "UNKNOWN", kind: String? = "ACCESS_POINT", kL: String = "LOW",
        identifiedAt: Long = now - 60_000, conflict: Boolean = false, presence: String = "PRESENT", userKind: String? = null
    ) = NetDeviceEntity(key, "r", mac, macClass, ip, ip ?: "", "bridge", port, null, null, null, sources, false, now - 3 * 86_400_000L, now - 60_000, 0, presence, vendor, vL, model, mL, kind, kL, conflict, identifiedAt, null, userKind, null, now)
    private fun ev(field: String, source: String, value: String?, status: String = "DIRECT", raw: String? = null, strength: Double = 1.0) = NetEvidenceEntity(0, "k", field, source, value, status, strength, now - 60_000, raw)
    private fun attempt(proto: String, outcome: String, detail: String? = null) = NetEvidenceEntity(0, "k", "ATTEMPT", proto, detail, outcome, 12.0, now - 60_000, null)

    @Test fun `partial netis style device shows honest gaps and attempts from stored data`() {
        val ui = DiscoveryLiveMapper.device(dev(), listOf(
            ev("VENDOR", "OUI", "Netis Systems", raw = "MA-L 081076"), ev("SERVICES", "HTTP", "http-title=Wireless Access Point"),
            attempt("SNMP", "SKIPPED", "no user-provided community"), attempt("SSDP", "TIMEOUT"), attempt("HTTP", "AUTH_REJECTED", "HTTP 401")
        ), null, emptyList(), now)
        assertEquals(IdentState.PARTIAL, ui.ident); assertEquals(Conf.HIGH, ui.vendorConf); assertEquals(Conf.NONE, ui.modelConf); assertNull(ui.model)
        assertEquals("Netis Systems", ui.vendorRegistered)
        assertTrue(Reason.SNMP_SILENT in ui.missing && Reason.SSDP_SILENT in ui.missing && Reason.HTTP_LOGIN_ONLY in ui.missing && Reason.NO_DIRECT_MODEL in ui.missing)
        assertEquals(NextStep.PROVIDE_SNMP, ui.next)
        assertEquals(listOf(Outcome.SKIPPED, Outcome.TIMEOUT, Outcome.AUTH_REJECTED), ui.attempts.map { it.outcome })
        assertTrue(ui.evidence.any { it.proto == Proto.OUI && it.status == EvStatus.CONFIRMED })
        assertNull(ui.parentId); assertEquals(Proto.BRIDGE_HOST, ui.attachmentSource); assertEquals(ConnState.ONLINE, ui.conn)
    }

    @Test fun `never identified device is unknown and gets no invented attempts`() {
        val ui = DiscoveryLiveMapper.device(dev(vendor = null, vL = "UNKNOWN", kind = null, kL = "UNKNOWN", identifiedAt = 0), emptyList(), null, emptyList(), now)
        assertEquals(IdentState.UNKNOWN, ui.ident); assertTrue(ui.attempts.isEmpty() && ui.evidence.isEmpty())
    }

    @Test fun `all attempts failed without any evidence is identification failed`() {
        val ui = DiscoveryLiveMapper.device(dev(vendor = null, vL = "UNKNOWN", kind = null, kL = "UNKNOWN", macClass = "UNICAST_LOCAL"), listOf(attempt("SSDP", "TIMEOUT"), attempt("HTTP", "NOT_SUPPORTED")), null, emptyList(), now)
        assertEquals(IdentState.FAILED, ui.ident); assertEquals(MacKind.LOCAL_RANDOM, ui.macKind); assertTrue(Reason.ALL_FAILED in ui.missing && Reason.RANDOM_MAC in ui.missing)
    }

    @Test fun `conflict needs review and neighbor model is confirmed identity`() {
        assertEquals(IdentState.NEEDS_REVIEW, DiscoveryLiveMapper.device(dev(conflict = true), emptyList(), null, emptyList(), now).ident)
        val ok = DiscoveryLiveMapper.device(dev(vendor = "MikroTik", vL = "CONFIRMED", model = "cAP lite", mL = "CONFIRMED", kL = "HIGH"), listOf(ev("MODEL", "NEIGHBOR", "cAP lite", raw = "board")), null, emptyList(), now)
        assertEquals(IdentState.IDENTIFIED, ok.ident); assertEquals(Conf.CONFIRMED, ok.modelConf); assertTrue(Reason.LLDP_DIRECT in ok.reasons)
    }

    @Test fun `presence and disappearance map to connection state and user kind is confirmed`() {
        val off = NetPresenceEntity("k", "OFFLINE", now - 600_000, "10.0.0.5", 5, now - 600_000, true, now, "", false, 0, now)
        assertEquals(ConnState.OFFLINE, DiscoveryLiveMapper.device(dev(), emptyList(), off, emptyList(), now).conn)
        assertEquals(ConnState.DISAPPEARED, DiscoveryLiveMapper.device(dev(presence = "DISAPPEARED"), emptyList(), null, emptyList(), now).conn)
        val u = DiscoveryLiveMapper.device(dev(userKind = "CAMERA"), emptyList(), null, emptyList(), now); assertEquals(Kind.CAMERA, u.kind); assertEquals(Conf.CONFIRMED, u.kindConf)
    }

    @Test fun `bridge host is attachment evidence not a direct topology edge`() {
        val learned = DiscoveryLiveMapper.device(dev(), emptyList(), null, emptyList(), now)
        assertNull(learned.parentId)
        assertEquals("ether3", learned.attachmentPort)
        assertEquals(Proto.BRIDGE_HOST, learned.attachmentSource)
    }

    @Test fun `neighbor discovery proves direct adjacency and preserves remote port`() {
        val row = dev(port = null, sources = "ARP,NEIGHBOR")
        val facts = listOf(
            ev("SERVICES", "NEIGHBOR", "ether2", raw = "neighbor-interface"),
            ev("SERVICES", "NEIGHBOR", "ge-0/0/1", raw = "remote-interface"),
            ev("SERVICES", "NEIGHBOR", "lldp", raw = "discovered-by")
        )
        val ui = DiscoveryLiveMapper.device(row, facts, null, emptyList(), now)
        assertEquals(DiscoveryLiveMapper.ROUTER_ID, ui.parentId)
        assertEquals(Proto.NEIGHBOR, ui.linkSource)
        assertEquals("ether2", ui.iface)
        assertEquals("ge-0/0/1", ui.remoteInterface)
        assertEquals("lldp", ui.linkDetail)
        assertEquals(1, ui.linkAgeMin)
        assertEquals(Kind.ROUTER, DiscoveryLiveMapper.routerNode("192.168.88.1", "Router").kind)
    }

    @Test fun `vendor records come only from stored oui evidence`() {
        val a = dev(); val b = dev(key = "r|9A:2F:5C:71:0D:E8", mac = "9A:2F:5C:71:0D:E8", macClass = "UNICAST_LOCAL", vendor = null, vL = "UNKNOWN")
        val recs = DiscoveryLiveMapper.vendorRecords(listOf(a, b), mapOf(a.deviceKey to listOf(ev("VENDOR", "OUI", "Netis Systems", raw = "MA-L 081076"), ev("VENDOR", "NEIGHBOR", "Other Maker", raw = "platform"))), "IEEE", "2026-12-25")
        assertEquals(VendorVerify.VERIFIED, recs[0].verify); assertEquals("MA-L", recs[0].block); assertEquals("Other Maker", recs[0].actualMaker); assertTrue(recs[0].differs)
        assertEquals(VendorVerify.NOT_ALLOCATED, recs[1].verify); assertEquals(MacKind.LOCAL_RANDOM, recs[1].macKind); assertNull(recs[1].registeredName)
    }

    @Test fun `unavailable and attempt rows never become facts`() {
        val f = DiscoveryLiveMapper.facts(listOf(attempt("SSDP", "TIMEOUT"), ev("VENDOR", "OUI", null, status = "UNAVAILABLE"), ev("VENDOR", "OUI", "X", raw = "MA-L 1")))
        assertEquals(2, f.size); assertFalse(f.any { it.value == "TIMEOUT" })
    }
}
