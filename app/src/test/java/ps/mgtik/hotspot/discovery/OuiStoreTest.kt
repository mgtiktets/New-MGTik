package ps.mgtik.hotspot.discovery

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import ps.mgtik.hotspot.discovery.vendor.*
import java.io.File
import java.io.StringReader

class OuiStoreTest {
    private fun tmp(): File = java.nio.file.Files.createTempDirectory("ouitest").toFile()
    private val assets = File("src/main/assets/oui").let { if (it.isDirectory) it else File("app/src/main/assets/oui") }
    private fun csvOf(vararg rows: Triple<String, String, String>) = "Registry,Assignment,Organization Name,Organization Address\n" + rows.joinToString("") { "${it.first},${it.second},\"${it.third}\",\n" }
    private fun many(n: Int, base: Int = 0x100000) = (0 until n).map { Triple("MA-L", "%06X".format(base + it * 2), "Org $it") }.toTypedArray()

    private class Fake(val answers: MutableMap<String, FetchResult>) : HttpFetcher {
        val seen = ArrayList<Triple<String, String?, String?>>()
        override fun fetch(url: String, etag: String?, lastModified: String?): FetchResult { seen += Triple(url, etag, lastModified); return answers[url] ?: FetchResult.Failed("no route") }
    }
    private val src = listOf(OuiSourceSpec("oui.csv", "u-l", true), OuiSourceSpec("mam.csv", "u-m", false))

    @Test fun `index matches in memory database for every real entry and random probes`() {
        val entries = IeeeCsv.parse(File(assets, "oui.csv").reader()).entries + IeeeCsv.parse(File(assets, "iab.csv").reader()).entries
        assertTrue(entries.size > 39_000)
        val dir = tmp(); val f = File(dir, "x.idx"); OuiIndex.build(entries, f)
        val db = OuiDatabase.of(entries); val ix = OuiIndex.open(f)
        assertEquals(db.counts, ix.counts)
        val rnd = java.util.Random(7)
        repeat(3000) {
            val e = entries[rnd.nextInt(entries.size)]
            val mac = (e.prefix + "0123456789AB").take(12).chunked(2).joinToString(":").let { if (e.registry == OuiRegistry.MA_L) it else it }
            assertEquals(db.lookup(mac), ix.lookup(mac))
        }
        repeat(3000) { val mac = (0 until 6).joinToString(":") { "%02X".format(rnd.nextInt(256)) }; assertEquals(db.lookup(mac), ix.lookup(mac)) }
        ix.close()
    }

    @Test fun `bundled data installs and resolves real registry entries without network`() {
        val dir = tmp(); val st = OuiStore(dir)
        val m = st.installBundled(mapOf("oui.csv" to File(assets, "oui.csv").readBytes(), "iab.csv" to File(assets, "iab.csv").readBytes()), "bundled snapshot")
        assertEquals(35087, m.files["oui.csv"]!!.entries); assertTrue(m.files["iab.csv"]!!.entries > 4000); assertEquals("bundled", m.origin)
        st.open()!!.use { ix ->
            val a = ix.lookup("10:E9:92:00:00:01") as VendorLookup.Found; assertEquals("INGRAM MICRO SERVICES", a.organization); assertEquals(OuiRegistry.MA_L, a.registry)
            val b = ix.lookup("40:D8:55:0D:70:01") as VendorLookup.Found; assertEquals("Avant Technologies", b.organization); assertEquals(OuiRegistry.MA_S, b.registry)
            assertTrue(ix.lookup("00:50:C2:FF:F0:01") is VendorLookup.SubBlockNotLoaded || ix.lookup("00:50:C2:FF:F0:01") is VendorLookup.Found)
            assertEquals(VendorLookup.LocalAddress, ix.lookup("9A:2F:5C:71:0D:E8"))
            val t0 = System.nanoTime(); repeat(20_000) { ix.lookup("10:E9:92:%02X:00:01".format(it and 255)) }
            assertTrue("20k lookups took too long", (System.nanoTime() - t0) / 1e9 < 5.0)
        }
        assertNotNull(st.meta()); assertEquals(m.contentSha256, st.meta()!!.contentSha256)
    }

    @Test fun `update downloads then uses conditional requests and keeps provenance`() {
        val dir = tmp(); val st = OuiStore(dir, clock = { 1_000L }, minEntries = mapOf("oui.csv" to 10))
        val fake = Fake(mutableMapOf("u-l" to FetchResult.Ok(csvOf(*many(50)).toByteArray(), "\"e1\"", "Mon, 01 Jan 2026"), "u-m" to FetchResult.Failed("HTTP 500")))
        val r1 = st.update(fake, src)
        assertEquals(FileUpdate.UPDATED, r1.perFile["oui.csv"]!!.first); assertEquals(FileUpdate.FAILED, r1.perFile["mam.csv"]!!.first); assertTrue(r1.rebuilt)
        val m1 = st.meta()!!; assertEquals("ieee", m1.origin); assertEquals("\"e1\"", m1.files["oui.csv"]!!.etag); assertEquals("u-l", m1.files["oui.csv"]!!.url); assertEquals(50, m1.totalEntries)
        fake.answers["u-l"] = FetchResult.NotModified
        val r2 = st.update(fake, src)
        assertEquals(FileUpdate.NOT_MODIFIED, r2.perFile["oui.csv"]!!.first); assertFalse(r2.rebuilt)
        assertEquals("\"e1\"", fake.seen.last { it.first == "u-l" }.second); assertEquals(m1.contentSha256, st.meta()!!.contentSha256)
        fake.answers["u-l"] = FetchResult.Ok(csvOf(*many(60)).toByteArray(), "\"e2\"", null)
        st.update(fake, src); assertNotEquals(m1.contentSha256, st.meta()!!.contentSha256); assertEquals(60, st.meta()!!.totalEntries)
    }

    @Test fun `failed rejected or tiny updates never damage the working database`() {
        val dir = tmp(); val st = OuiStore(dir, minEntries = mapOf("oui.csv" to 10))
        val fake = Fake(mutableMapOf("u-l" to FetchResult.Ok(csvOf(*many(100)).toByteArray(), null, null)))
        st.update(fake, listOf(src[0]))
        val sha = st.meta()!!.contentSha256
        fake.answers["u-l"] = FetchResult.Failed("offline"); assertTrue(st.update(fake, listOf(src[0])).allFailed)
        fake.answers["u-l"] = FetchResult.Ok(csvOf(*many(3)).toByteArray(), null, null); assertEquals(FileUpdate.REJECTED, st.update(fake, listOf(src[0])).perFile["oui.csv"]!!.first)
        fake.answers["u-l"] = FetchResult.Ok(csvOf(*many(80)).toByteArray(), null, null); val shr = st.update(fake, listOf(src[0]))
        assertEquals(FileUpdate.REJECTED, shr.perFile["oui.csv"]!!.first); assertTrue(shr.perFile["oui.csv"]!!.second!!.contains("shrank"))
        fake.answers["u-l"] = FetchResult.Ok("<html>not csv</html>".toByteArray(), null, null); assertEquals(FileUpdate.REJECTED, st.update(fake, listOf(src[0])).perFile["oui.csv"]!!.first)
        assertEquals(sha, st.meta()!!.contentSha256)
        st.open()!!.use { assertTrue(it.lookup("10:00:00:00:00:01") is VendorLookup.Found || it.size == 100) }
    }

    @Test fun `corrupt index is treated as not installed and manual import validates`() {
        val dir = tmp(); val st = OuiStore(dir, minEntries = mapOf("oui.csv" to 5))
        assertEquals(FileUpdate.UPDATED, st.importFile("oui.csv", csvOf(*many(20)).toByteArray()).first)
        assertNotNull(st.open()?.also { it.close() })
        st.indexFile.writeBytes(byteArrayOf(1, 2, 3, 4, 5)); assertNull(st.open())
        assertEquals(FileUpdate.REJECTED, st.importFile("oui.csv", "garbage".toByteArray()).first)
    }

    @Test fun `registered sub block without ma-m data stays honest in the index`() {
        val dir = tmp(); val f = File(dir, "i.idx")
        OuiIndex.build(IeeeCsv.parse(StringReader(csvOf(Triple("MA-L", "70B3D5", "IEEE Registration Authority")))).entries, f)
        OuiIndex.open(f).use { assertTrue(it.lookup("70:B3:D5:11:22:33") is VendorLookup.SubBlockNotLoaded) }
    }
}
