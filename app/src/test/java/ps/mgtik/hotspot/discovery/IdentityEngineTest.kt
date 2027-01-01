package ps.mgtik.hotspot.discovery

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import ps.mgtik.hotspot.discovery.core.DeviceMerger
import ps.mgtik.hotspot.discovery.core.MacClass
import ps.mgtik.hotspot.discovery.core.RawRecord
import ps.mgtik.hotspot.discovery.core.SourceKind
import ps.mgtik.hotspot.discovery.id.*
import ps.mgtik.hotspot.discovery.vendor.VendorLookup
import ps.mgtik.hotspot.discovery.vendor.OuiRegistry

class IdentityEngineTest {
    private val now = 1_800_000_000_000L
    private val engine = ConfidenceEngine { now }
    private fun f(field: Field, v: String?, src: EvSource, st: FactStatus = FactStatus.DIRECT, strength: Double = 1.0, at: Long = 0L) = Fact(field, v, st, src, strength, at)
    private fun kind(vararg facts: Fact) = Classifier().classify(facts.toList())

    // ───── التصنيف ─────
    @Test fun `vendor alone never classifies`() {
        val c = kind(f(Field.VENDOR, "Netis Systems", EvSource.OUI), f(Field.VENDOR, "TP-Link", EvSource.NEIGHBOR))
        assertTrue(c.candidates.isEmpty()); assertNull(c.top)
    }

    @Test fun `mikrotik boards map to ap switch and router without cross firing`() {
        assertEquals(DeviceKind.ACCESS_POINT, kind(f(Field.MODEL, "cAP lite", EvSource.NEIGHBOR)).top!!.kind)
        assertEquals(DeviceKind.ACCESS_POINT, kind(f(Field.MODEL, "RBcAPGi-5acD2nD", EvSource.NEIGHBOR)).top!!.kind)
        assertEquals(DeviceKind.SWITCH, kind(f(Field.MODEL, "CRS109-8G-1S-2HnD", EvSource.NEIGHBOR)).top!!.kind)
        assertEquals(DeviceKind.ROUTER, kind(f(Field.MODEL, "RB760iGS", EvSource.NEIGHBOR)).top!!.kind)
        assertEquals(1, kind(f(Field.MODEL, "cAP lite", EvSource.NEIGHBOR)).candidates.size)
    }

    @Test fun `neighbor system capabilities distinguish access points and bridges`() {
        assertEquals(DeviceKind.ACCESS_POINT, kind(f(Field.SERVICES, "caps=bridge,wlan-ap,router", EvSource.NEIGHBOR)).top!!.kind)
        assertEquals(DeviceKind.SWITCH, kind(f(Field.SERVICES, "caps=bridge", EvSource.NEIGHBOR)).top!!.kind)
        assertTrue(kind(f(Field.SERVICES, "caps=bridge,router", EvSource.NEIGHBOR)).candidates.none { it.kind == DeviceKind.SWITCH })
    }

    @Test fun `independent evidence raises score by noisy or and conflicting kinds are both kept`() {
        val one = kind(f(Field.SERVICES, "http-title=Camera Login", EvSource.HTTP)).top!!.score
        val two = kind(f(Field.SERVICES, "http-title=Camera Login", EvSource.HTTP), f(Field.SERVICES, "_rtsp._tcp.local", EvSource.MDNS)).top!!.score
        assertTrue(two > one && two <= 1.0)
        val mixed = kind(f(Field.SERVICES, "upnp:deviceType=...InternetGatewayDevice:1", EvSource.SSDP), f(Field.SERVICES, "http-title=Access Point", EvSource.HTTP))
        assertEquals(setOf(DeviceKind.ROUTER, DeviceKind.ACCESS_POINT), mixed.candidates.map { it.kind }.toSet())
    }

    @Test fun `hostname heuristics are weak and source scoped`() {
        val c = kind(f(Field.HOSTNAME, "Galaxy-A14", EvSource.DHCP)); assertEquals(DeviceKind.SMARTPHONE, c.top!!.kind); assertTrue(c.top!!.score < 0.5)
        assertTrue(kind(f(Field.HOSTNAME, "Galaxy-A14", EvSource.SNMP)).candidates.isEmpty())
    }

    @Test fun `rule set rejects vendor only rules and parses text format`() {
        try { RuleSet(listOf(ClassRule("bad", DeviceKind.ACCESS_POINT, 0.9, listOf(Cond(Field.VENDOR, Op.CONTAINS, "netis"))))); throw AssertionError("expected") } catch (_: IllegalArgumentException) {}
        val rs = RuleSet.parse("# c\nx-cam|CAMERA|0.7|SERVICES:CONTAINS:ipcam@HTTP;!MODEL:PRESENT|test\n")
        assertEquals(1, rs.rules.size)
        val c = Classifier(rs)
        assertEquals(DeviceKind.CAMERA, c.classify(listOf(f(Field.SERVICES, "http-title=ipcam", EvSource.HTTP))).top!!.kind)
        assertTrue(c.classify(listOf(f(Field.SERVICES, "http-title=ipcam", EvSource.HTTP), f(Field.MODEL, "X", EvSource.SSDP))).candidates.isEmpty())
    }

    // ───── الثقة ─────
    @Test fun `registry only vendor is high but never confirmed and model stays unknown`() {
        val a = engine.assess(listOf(f(Field.VENDOR, "Netis Systems", EvSource.OUI)))
        assertEquals(Level.HIGH, a.vendor.level); assertTrue(a.vendor.why.contains(Why.REGISTRY_ONLY))
        assertEquals(Level.UNKNOWN, a.model.level); assertNull(a.model.value); assertEquals(Level.UNKNOWN, a.kind.level)
    }

    @Test fun `self announced direct evidence confirms only its own field`() {
        val a = engine.assess(listOf(f(Field.MODEL, "cAP lite", EvSource.NEIGHBOR), f(Field.VENDOR, "Routerboard.com", EvSource.OUI)))
        assertEquals(Level.CONFIRMED, a.model.level); assertEquals(Level.HIGH, a.vendor.level); assertEquals(Level.UNKNOWN, a.kind.level)
    }

    @Test fun `vendor aliases agree instead of conflicting`() {
        val a = engine.assess(listOf(f(Field.VENDOR, "Routerboard.com", EvSource.OUI), f(Field.VENDOR, "MikroTik", EvSource.NEIGHBOR)))
        assertFalse(a.vendor.conflict); assertEquals(Level.CONFIRMED, a.vendor.level); assertEquals(1, a.vendor.candidates.size)
    }

    @Test fun `conflicting strong evidence is kept not resolved`() {
        val a = engine.assess(listOf(f(Field.VENDOR, "Apple, Inc.", EvSource.OUI), f(Field.VENDOR, "Microsoft", EvSource.SSDP)))
        assertTrue(a.vendor.conflict); assertNull(a.vendor.value); assertTrue(a.vendor.level.rank <= Level.LOW.rank)
        assertEquals(2, a.vendor.candidates.size); assertTrue(a.vendor.why.contains(Why.CONFLICT)); assertTrue(a.hasConflict)
    }

    @Test fun `weak minority evidence does not create a conflict but stays listed`() {
        val a = engine.assess(listOf(f(Field.KIND, "ROUTER", EvSource.RULE, FactStatus.INFERRED, 0.85), f(Field.KIND, "ACCESS_POINT", EvSource.RULE, FactStatus.INFERRED, 0.35)))
        assertFalse(a.kind.conflict); assertEquals("ROUTER", a.kind.value); assertEquals(2, a.kind.candidates.size); assertTrue(a.kind.level != Level.CONFIRMED)
    }

    @Test fun `derived kind never reaches confirmed and unavailable facts count for nothing`() {
        val a = engine.assess(listOf(f(Field.KIND, "PRINTER", EvSource.RULE, FactStatus.INFERRED, 1.0), f(Field.MODEL, null, EvSource.SNMP, FactStatus.UNAVAILABLE)))
        assertEquals(Level.HIGH, a.kind.level); assertEquals(Level.UNKNOWN, a.model.level)
    }

    @Test fun `old evidence loses weight and is flagged stale`() {
        val fresh = engine.assess(listOf(f(Field.VENDOR, "X Corp", EvSource.MDNS, at = now))).vendor
        val old = engine.assess(listOf(f(Field.VENDOR, "X Corp", EvSource.MDNS, at = now - 120L * 86_400_000))).vendor
        assertTrue(old.score < fresh.score); assertTrue(old.why.contains(Why.STALE_EVIDENCE))
    }

    // ───── جهاز كامل ─────
    private class Fake(override val protocol: String, val result: () -> ProbeResult) : IdentificationProbe { override fun probe(target: ProbeTarget) = result() }
    private fun dev(mac: String, host: String? = null, neighbor: Map<String, String> = emptyMap(), id: String? = null) = DeviceMerger.merge("r1", listOfNotNull(
        RawRecord(SourceKind.DHCP_LEASE, mac, "192.168.88.10", "dhcp1", hostname = host, active = true),
        if (neighbor.isNotEmpty() || id != null) RawRecord(SourceKind.NEIGHBOR, mac, "192.168.88.10", "bridge", hostname = id, extra = neighbor) else null
    )).devices.single()
    private val netis = VendorLookup.Found("Netis Systems", OuiRegistry.MA_L, "081076")

    @Test fun `netis style device vendor known http family only gives partial identity with honest gaps`() {
        val d = dev("08:10:76:A1:44:9C")
        val ids = DeviceIdentifier(listOf(
            Fake("SNMP") { ProbeResult("SNMP", EvSource.SNMP, Outcome.SKIPPED, detail = "no user-provided community") },
            Fake("SSDP") { ProbeResult("SSDP", EvSource.SSDP, Outcome.TIMEOUT) },
            Fake("mDNS") { ProbeResult("mDNS", EvSource.MDNS, Outcome.NOT_SUPPORTED) },
            Fake("HTTP") { ProbeResult("HTTP", EvSource.HTTP, Outcome.AUTH_REJECTED, listOf(f(Field.SERVICES, "http-title=Wireless Access Point", EvSource.HTTP))) }
        ), engine = engine)
        val r = ids.identify(d, netis, ProbeTarget("192.168.88.10"), now)
        assertEquals(Level.HIGH, r.assessment.vendor.level); assertEquals("Netis Systems", r.assessment.vendor.value)
        assertEquals(Level.UNKNOWN, r.assessment.model.level)
        assertEquals("ACCESS_POINT", r.assessment.kind.value); assertTrue(r.assessment.kind.level.rank <= Level.LOW.rank)
        assertTrue(Missing.NO_HOSTNAME in r.explanation.missing && Missing.NO_MODEL_EVIDENCE in r.explanation.missing)
        assertTrue(Missing.SNMP_NOT_ATTEMPTED in r.explanation.missing && Missing.SSDP_SILENT in r.explanation.missing && Missing.HTTP_LOGIN_ONLY in r.explanation.missing)
        assertTrue(Step.PROVIDE_SNMP in r.explanation.next && Step.OPEN_ADMIN in r.explanation.next)
    }

    @Test fun `random mac without any evidence stays unknown with all attempts failed`() {
        val d = dev("9A:2F:5C:71:0D:E8")
        val ids = DeviceIdentifier(listOf(Fake("SSDP") { ProbeResult("SSDP", EvSource.SSDP, Outcome.TIMEOUT) }, Fake("HTTP") { ProbeResult("HTTP", EvSource.HTTP, Outcome.NOT_SUPPORTED) }), engine = engine)
        val r = ids.identify(d, VendorLookup.LocalAddress, ProbeTarget("192.168.88.10"), now)
        assertEquals(MacClass.UNICAST_LOCAL, d.macClass); assertNull(r.assessment.vendor.value); assertNull(r.assessment.kind.value)
        assertTrue(Missing.RANDOM_MAC in r.explanation.missing && Missing.ALL_ATTEMPTS_FAILED in r.explanation.missing && Step.MANUAL_CLASSIFY in r.explanation.next)
    }

    @Test fun `one failing probe does not stop the others and neighbor announcement confirms model`() {
        val d = dev("C4:AD:34:0B:7E:51", neighbor = mapOf("board" to "cAP lite", "platform" to "MikroTik"), id = "cap-lobby")
        val ids = DeviceIdentifier(listOf(
            Fake("SNMP") { throw IllegalStateException("boom") },
            Fake("HTTP") { ProbeResult("HTTP", EvSource.HTTP, Outcome.SUCCESS, listOf(f(Field.SERVICES, "http-status=200", EvSource.HTTP))) }
        ), engine = engine)
        val r = ids.identify(d, VendorLookup.Found("Routerboard.com", OuiRegistry.MA_L, "C4AD34"), ProbeTarget("192.168.88.10"), now)
        assertEquals(Outcome.ERROR, r.probes.first { it.protocol == "SNMP" }.outcome); assertEquals(Outcome.SUCCESS, r.probes.first { it.protocol == "HTTP" }.outcome)
        assertEquals(Level.CONFIRMED, r.assessment.model.level); assertEquals("cAP lite", r.assessment.model.value)
        assertEquals("ACCESS_POINT", r.assessment.kind.value); assertEquals(Level.CONFIRMED, r.assessment.vendor.level)
        assertEquals("cap-lobby", r.assessment.hostname.value)
    }

    @Test fun `no reachable ip skips every network probe`() {
        val r = DeviceIdentifier(listOf(Fake("HTTP") { throw AssertionError("must not run") }), engine = engine).identify(dev("08:10:76:A1:44:9C"), netis, null, now)
        assertTrue(r.probes.all { it.outcome == Outcome.SKIPPED })
    }
}
