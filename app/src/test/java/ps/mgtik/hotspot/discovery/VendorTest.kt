package ps.mgtik.hotspot.discovery

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import ps.mgtik.hotspot.discovery.vendor.ExternalOutcome
import ps.mgtik.hotspot.discovery.vendor.ExternalVendor
import ps.mgtik.hotspot.discovery.vendor.ExternalVendorSource
import ps.mgtik.hotspot.discovery.vendor.IeeeCsv
import ps.mgtik.hotspot.discovery.vendor.OuiDatabase
import ps.mgtik.hotspot.discovery.vendor.OuiRegistry
import ps.mgtik.hotspot.discovery.vendor.VendorLookup
import ps.mgtik.hotspot.discovery.vendor.VendorResolver
import java.io.IOException
import java.io.StringReader

/** كل البيانات هنا مصطنعة للاختبار (لا تمثل تخصيصات IEEE حقيقية). */
class VendorTest {
    private val csv = "\uFEFFRegistry,Assignment,Organization Name,Organization Address\r\n" +
        "MA-L,081076,Test Vendor A,\"1 Main St, Suite 2\r\nCity\"\r\n" +
        "MA-L,0C0C0C,\"Quote \"\"Q\"\" Corp\",Somewhere\r\n" +
        "MA-L,70B3D5,IEEE Registration Authority,445 Hoes Lane\r\n" +
        "MA-M,70B3D5A,Test Sub Vendor M,Addr\r\n" +
        "MA-S,70B3D5B12,Test Sub Vendor S,Addr\r\n" +
        "IAB,0050C2C34,Legacy IAB Org,Addr\r\n" +
        "CID,0A0A0A,Company Id Only,Addr\r\n" +
        "MA-L,BADHEX,Broken Row,Addr\r\n" +
        "MA-L,0123,Too Short,Addr\r\n"

    private fun db(): OuiDatabase = OuiDatabase.of(IeeeCsv.parse(StringReader(csv)).entries)

    @Test fun `parser handles bom quotes multiline cid and broken rows`() {
        val p = IeeeCsv.parse(StringReader(csv))
        assertEquals(6, p.entries.size); assertEquals(2, p.skipped)
        assertEquals("Test Vendor A", p.entries.first { it.prefix == "081076" }.organization)
        assertEquals("Quote \"Q\" Corp", p.entries.first { it.prefix == "0C0C0C" }.organization)
        assertTrue(p.entries.none { it.prefix == "0A0A0A" })
        assertEquals(OuiRegistry.MA_S, p.entries.first { it.prefix == "0050C2C34" }.registry)
    }

    @Test fun `known vendor resolves through ma-l`() {
        val r = db().lookup("08:10:76:AA:BB:CC")
        assertTrue(r is VendorLookup.Found); r as VendorLookup.Found
        assertEquals("Test Vendor A", r.organization); assertEquals(OuiRegistry.MA_L, r.registry)
    }

    @Test fun `longest match wins for sub allocated blocks`() {
        assertEquals("Test Sub Vendor S", (db().lookup("70:B3:D5:B1:23:45") as VendorLookup.Found).organization)
        assertEquals("Test Sub Vendor M", (db().lookup("70:B3:D5:A0:00:01") as VendorLookup.Found).organization)
        assertEquals("Legacy IAB Org", (db().lookup("00:50:C2:C3:40:01") as VendorLookup.Found).organization)
    }

    @Test fun `sub allocated block without ma-m or ma-s data is reported honestly`() {
        val onlyL = OuiDatabase.of(IeeeCsv.parse(StringReader(csv)).entries.filter { it.registry == OuiRegistry.MA_L })
        assertTrue(onlyL.lookup("70:B3:D5:99:99:99") is VendorLookup.SubBlockNotLoaded)
    }

    @Test fun `local multicast invalid and unallocated are distinguished`() {
        val d = db()
        assertEquals(VendorLookup.LocalAddress, d.lookup("0A:10:76:AA:BB:CC")) // بتّ U/L مضبوط رغم تطابق باقي OUI
        assertEquals(VendorLookup.NotADeviceAddress, d.lookup("01:10:76:AA:BB:CC"))
        assertEquals(VendorLookup.NotADeviceAddress, d.lookup("junk"))
        assertEquals(VendorLookup.NotAllocated, d.lookup("44:44:44:44:44:44"))
        assertEquals(VendorLookup.DatabaseEmpty, OuiDatabase.empty().lookup("08:10:76:AA:BB:CC"))
    }

    // ───── البحث الخارجي ─────
    private class FakeExternal(var answer: ExternalVendor? = null, var fail: Boolean = false) : ExternalVendorSource {
        override val name = "fake"
        var calls = 0; var lastQuery: String? = null
        override suspend fun query(oui: String): ExternalVendor? { calls++; lastQuery = oui; if (fail) throw IOException("offline"); return answer }
    }

    @Test fun `external lookup disabled by default and never sends anything`() = runBlocking {
        val ext = FakeExternal(ExternalVendor("X", "fake", 0))
        val r = VendorResolver({ db() }, ext).resolve("44:44:44:44:44:44")
        assertEquals(ExternalOutcome.Disabled, r.external); assertEquals(0, ext.calls)
    }

    @Test fun `external is skipped when local answers or address is not eligible`() = runBlocking {
        val ext = FakeExternal(ExternalVendor("X", "fake", 0))
        val res = VendorResolver({ db() }, ext, externalEnabled = { true })
        assertEquals(ExternalOutcome.NotNeeded, res.resolve("08:10:76:AA:BB:CC").external)
        assertEquals(ExternalOutcome.NotNeeded, res.resolve("9A:2F:5C:71:0D:E8").external)
        assertEquals(0, ext.calls)
    }

    @Test fun `external sends oui only and caches positive and negative results`() = runBlocking {
        var now = 1_000L
        val ext = FakeExternal(ExternalVendor("Found Co", "fake", 1_000L))
        val res = VendorResolver({ db() }, ext, externalEnabled = { true }, clock = { now })
        val r1 = res.resolve("44:44:44:AA:BB:CC").external as ExternalOutcome.Found
        assertEquals(false, r1.fromCache); assertEquals("444444", ext.lastQuery)
        val r2 = res.resolve("44:44:44:11:22:33").external as ExternalOutcome.Found
        assertEquals(true, r2.fromCache); assertEquals(1, ext.calls)
        ext.answer = null
        assertEquals(ExternalOutcome.NotFound(false), res.resolve("54:54:54:00:00:01").external)
        assertEquals(ExternalOutcome.NotFound(true), res.resolve("54:54:54:00:00:02").external)
        assertEquals(2, ext.calls)
        now += 8L * 24 * 60 * 60 * 1000 // انقضى TTL السالب (7 أيام)
        assertEquals(ExternalOutcome.NotFound(false), res.resolve("54:54:54:00:00:03").external)
        assertEquals(3, ext.calls)
    }

    @Test fun `internet failure never blocks local result and backs off`() = runBlocking {
        var now = 0L
        val ext = FakeExternal(fail = true)
        val res = VendorResolver({ db() }, ext, externalEnabled = { true }, clock = { now }, failureBackoffMs = 60_000L)
        val r1 = res.resolve("44:44:44:AA:BB:CC")
        assertEquals(VendorLookup.NotAllocated, r1.local); assertTrue(r1.external is ExternalOutcome.Failed)
        assertEquals(ExternalOutcome.BackingOff, res.resolve("44:44:44:00:00:09").external); assertEquals(1, ext.calls)
        now += 61_000L; ext.fail = false; ext.answer = ExternalVendor("Back Co", "fake", now)
        assertTrue(res.resolve("44:44:44:00:00:10").external is ExternalOutcome.Found)
    }
}
