package ps.mgtik.hotspot.dbcenter

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import ps.mgtik.hotspot.dbcenter.portable.*

class PortableCodecTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun preferencesKeepTheirExactTypes() {
        val src = mapOf("s" to "نص عربي", "b" to true, "i" to 7, "l" to 7_000_000_000L, "f" to 1.5f, "set" to setOf("b", "a"), "empty" to "")
        val back = PrefsCodec.decode(PrefsCodec.encode(src))
        assertEquals(src, back)
        assertTrue(back["i"] is Int); assertTrue(back["l"] is Long); assertTrue(back["f"] is Float)
    }

    @Test fun zipSlipAndUnsafeNamesAreRejectedButArabicNamesAreAllowed() {
        listOf("../evil", "a/../../evil", "/abs", "a\\b", "a//b", "", ".", "a/./b", "x\u0000y").forEach { assertFalse(it, EntryNames.isSafeRelative(it)) }
        listOf("logo.png", "قالب/صورة الخلفية.png", "dir/sub/file name.txt").forEach { assertTrue(it, EntryNames.isSafeRelative(it)) }
        val root = tmp.newFolder("root")
        assertTrue(EntryNames.resolveInside(root, "قالب/x.png").canonicalPath.startsWith(root.canonicalPath))
        try { EntryNames.resolveInside(root, "../x"); fail() } catch (e: IllegalArgumentException) {}
    }

    @Test fun everyRoomTableBelongsToExactlyOneGroup() {
        val all = TableCatalog.profiles.map { it.db to it.table }
        val owners = all.associateWith { (db, t) -> DataGroup.entries.filter { g -> g.tables[db]?.contains(t) == true } }
        owners.forEach { (k, v) -> assertEquals("$k must belong to exactly one group", 1, v.size) }
        DataGroup.entries.forEach { g -> g.tables.forEach { (db, ts) -> ts.forEach { assertNotNull("$it is not a catalog table", TableCatalog.profile(db, it)) } } }
    }

    @Test fun includedAndExcludedPreferencesNeverOverlapAndExclusionsAreExplained() {
        assertTrue(PortablePolicy.INCLUDED_PREFS.intersect(PortablePolicy.EXCLUDED_PREFS.toSet()).isEmpty())
        assertTrue(PortablePolicy.EXCLUDED.all { it.noteAr.isNotBlank() && it.noteEn.isNotBlank() })
        assertTrue(PortablePolicy.EXCLUDED.any { it.id == "router_config" && it.cls == TransferClass.REDISCOVERED_AFTER_LOGIN })
        assertTrue(PortablePolicy.EXCLUDED.any { it.cls == TransferClass.DEVICE_BOUND_EXCLUDED })
    }

    @Test fun hotspotAllowedAppsPoliciesAreIncludedInPortablePreferences() {
        assertTrue("hotspot_allowed_apps_profiles" in PortablePolicy.INCLUDED_PREFS)
        assertFalse("hotspot_allowed_apps_runtime" in PortablePolicy.INCLUDED_PREFS)
        assertTrue("hotspot_allowed_apps_runtime" in PortablePolicy.EXCLUDED_PREFS)
    }

    @Test fun sensitiveTablesAreDeclaredSoTheReportCanWarn() {
        assertTrue("batch_item" in PortablePolicy.secretTables()); assertTrue("hotspot_archive" in PortablePolicy.secretTables())
    }

    @Test fun sha256Stable() { assertEquals("e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855", Hashing.sha256(ByteArray(0))) }
}
