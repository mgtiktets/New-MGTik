package ps.mgtik.hotspot.discovery

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import ps.mgtik.hotspot.discovery.core.*
import ps.mgtik.hotspot.discovery.history.*
import ps.mgtik.hotspot.discovery.id.*
import ps.mgtik.hotspot.discovery.report.*
import ps.mgtik.hotspot.discovery.vendor.*

class HistoryAndReportTest {
    private fun dev(router: String, mac: String, ip: String) = DeviceMerger.merge(router, listOf(RawRecord(SourceKind.ARP, mac, ip, "bridge", active = true))).devices.single()
    private val A = "08:10:76:A1:44:9C"; private val B = "E8:94:F6:2D:90:7A"

    @Test fun `first seen ip change and no event for unchanged devices`() {
        val d1 = ChangeDetector.detect("r1", emptyList(), listOf(dev("r1", A, "10.0.0.5")), true, 100)
        assertEquals(listOf(EventType.FIRST_SEEN), d1.events.map { it.type })
        val same = ChangeDetector.detect("r1", d1.devices, listOf(dev("r1", A, "10.0.0.5")), true, 200); assertTrue(same.events.isEmpty())
        val moved = ChangeDetector.detect("r1", same.devices, listOf(dev("r1", A, "10.0.0.9")), true, 300)
        assertEquals(listOf(EventType.IP_CHANGED), moved.events.map { it.type }); assertEquals("10.0.0.5", moved.events[0].from); assertEquals("10.0.0.9", moved.events[0].to)
    }

    @Test fun `disappearance needs complete snapshots and a threshold and incomplete snapshots never count`() {
        var st = ChangeDetector.detect("r1", emptyList(), listOf(dev("r1", A, "10.0.0.5"), dev("r1", B, "10.0.0.6")), true, 1).devices
        st = ChangeDetector.detect("r1", st, listOf(dev("r1", A, "10.0.0.5")), snapshotComplete = false, now = 2).also { assertTrue(it.events.isEmpty()) }.devices
        st = ChangeDetector.detect("r1", st, emptyList(), snapshotComplete = false, now = 3).devices // انقطاع الراوتر: لا أحد يختفي
        assertTrue(st.all { it.presence == Presence.PRESENT && it.missingCount == 0 })
        val one = ChangeDetector.detect("r1", st, listOf(dev("r1", A, "10.0.0.5")), true, 4); assertTrue(one.events.isEmpty())
        val two = ChangeDetector.detect("r1", one.devices, listOf(dev("r1", A, "10.0.0.5")), true, 5)
        assertEquals(listOf(EventType.DISAPPEARED), two.events.map { it.type }); assertEquals("r1|$B", two.events[0].key)
        val again = ChangeDetector.detect("r1", two.devices, listOf(dev("r1", A, "10.0.0.5")), true, 6); assertTrue(again.events.isEmpty()) // لا تكرار
        val back = ChangeDetector.detect("r1", again.devices, listOf(dev("r1", A, "10.0.0.5"), dev("r1", B, "10.0.0.6")), true, 7)
        assertEquals(listOf(EventType.REAPPEARED), back.events.map { it.type })
    }

    @Test fun `devices of another router are never merged or touched`() {
        val r1 = ChangeDetector.detect("r1", emptyList(), listOf(dev("r1", A, "10.0.0.5")), true, 1).devices
        val r2 = ChangeDetector.detect("r2", r1, listOf(dev("r2", A, "10.0.0.5")), true, 2)
        assertEquals(listOf(EventType.FIRST_SEEN), r2.events.map { it.type }); assertEquals(setOf("r2|$A"), r2.devices.map { it.key }.toSet())
    }

    private fun assess(vendor: String, vL: EvSource, model: String?, mSrc: EvSource = EvSource.NEIGHBOR): IdentityAssessment =
        ConfidenceEngine().assess(listOfNotNull(Fact(Field.VENDOR, vendor, FactStatus.DIRECT, vL), model?.let { Fact(Field.MODEL, it, FactStatus.DIRECT, mSrc) }))

    @Test fun `identity change is recorded only between solid values and conflicts once`() {
        val base = StoredDevice("r1|$A", "10.0.0.5", 1, 1, 0, Presence.PRESENT, null)
        val (s1, e1) = ChangeDetector.applyIdentity(base, assess("Netis", EvSource.OUI, "N2"), 10); assertTrue(e1.isEmpty())
        val (s2, e2) = ChangeDetector.applyIdentity(s1, assess("Netis", EvSource.OUI, "N4"), 20)
        assertEquals(listOf("model"), e2.map { it.field }); assertEquals("N2", e2[0].from); assertEquals("N4", e2[0].to)
        val weak = ConfidenceEngine().assess(listOf(Fact(Field.MODEL, "Other", FactStatus.INFERRED, EvSource.HTTP, 0.3)))
        assertTrue(ChangeDetector.applyIdentity(s2, weak, 30).second.isEmpty())
        val conflict = ConfidenceEngine().assess(listOf(Fact(Field.VENDOR, "Apple", FactStatus.DIRECT, EvSource.OUI), Fact(Field.VENDOR, "Microsoft", FactStatus.DIRECT, EvSource.SSDP)))
        val (s3, e3) = ChangeDetector.applyIdentity(s2, conflict, 40); assertEquals(listOf(EventType.CONFLICT_DETECTED), e3.map { it.type })
        assertTrue(ChangeDetector.applyIdentity(s3, conflict, 50).second.isEmpty())
    }

    @Test fun `acceptance report compares with ground truth and never hides unknowns`() {
        val d = dev("r1", A, "10.0.0.5")
        val facts = listOf(Fact(Field.VENDOR, "Netis Systems", FactStatus.DIRECT, EvSource.OUI))
        val a = ConfidenceEngine().assess(facts)
        val probes = listOf(ProbeResult("SNMP", EvSource.SNMP, Outcome.SKIPPED, detail = "no user-provided community"), ProbeResult("HTTP", EvSource.HTTP, Outcome.AUTH_REJECTED, detail = "HTTP 401"))
        val rep = IdentificationReport(d.key, facts, probes, Classifier().classify(facts), a, Explainer.explain(a, probes, d.macClass, false))
        val v = AcceptanceReport.verdict(d, rep, GroundTruth(A, vendor = "Netis", model = "N2", kind = DeviceKind.ACCESS_POINT, label = "Netis N2 (مكتب)"))
        assertEquals(Match.CORRECT, v.vendor.match); assertEquals(Match.NOT_IDENTIFIED, v.model.match); assertEquals(Match.NOT_IDENTIFIED, v.kind.match)
        val wrong = AcceptanceReport.verdict(d, rep, GroundTruth(A, vendor = "TP-Link")); assertEquals(Match.WRONG, wrong.vendor.match)
        val md = AcceptanceReport.markdown("اختبار ميداني", listOf(v), listOf("الراوتر: r1"))
        assertTrue(md.contains("Netis N2") && md.contains("✅ صحيح") && md.contains("⚪ لم يُحدَّد") && md.contains("SNMP: SKIPPED") && md.contains("لا يوجد Hostname"))
        assertTrue(md.contains("لم تُحاوَل بيانات دخول"))
        val none = AcceptanceReport.verdict(d, null, null); assertEquals(Match.NO_TRUTH, none.vendor.match); assertEquals(null, none.vendor.value)
    }

    @Test fun `external source sends oui only and parses plain text and error codes`() = runBlocking {
        val paths = ArrayList<String>()
        val srv = TestHttpServer { ex -> paths += ex.requestURI.toString(); val p = ex.requestURI.path.trim('/')
            when (p) { "08:10:76" -> { val b = "Acme Net Ltd".toByteArray(); ex.sendResponseHeaders(200, b.size.toLong()); ex.responseBody.write(b) }; "AA:BB:CC" -> ex.sendResponseHeaders(404, -1); else -> ex.sendResponseHeaders(429, -1) }
        }
        try {
            val src = HttpExternalVendorSource("http://127.0.0.1:${srv.port}/{oui}", "test", 2000) { 42L }
            val v = src.query("081076")!!; assertEquals("Acme Net Ltd", v.organization); assertEquals("test", v.sourceName); assertEquals(42L, v.fetchedAtMillis)
            assertEquals(null, src.query("AABBCC"))
            try { src.query("111111"); throw AssertionError("expected") } catch (_: java.io.IOException) {}
            try { src.query("081076AABBCC"); throw AssertionError("expected") } catch (_: IllegalArgumentException) {}
            assertTrue(paths.all { it.matches(Regex("/[0-9A-F]{2}:[0-9A-F]{2}:[0-9A-F]{2}")) }) // لا MAC كاملاً يُرسل أبداً
        } finally { srv.stop() }
    }
}
