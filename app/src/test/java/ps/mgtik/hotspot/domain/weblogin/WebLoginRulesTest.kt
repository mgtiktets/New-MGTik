package ps.mgtik.hotspot.domain.weblogin

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import ps.mgtik.hotspot.domain.dbbackup.DbBackupException
import ps.mgtik.hotspot.domain.dbbackup.DbErr
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class WebLoginRulesTest {
    private fun tmp(): File = java.nio.file.Files.createTempDirectory("wl").toFile()

    private fun codeOf(block: () -> Unit): String? = try { block(); null } catch (e: DbBackupException) { e.code }

    /** يبني مجلد مصدر + ZIP صحيح عبر الدالة الإنتاجية. */
    private fun buildZip(dir: File, files: Map<String, String>): Pair<File, WlManifest> {
        val src = File(dir, "src").also { it.mkdirs() }
        files.forEach { (p, c) -> File(src, p).also { it.parentFile.mkdirs() }.writeText(c) }
        val m = WlManifest("flash/hotspot", "10.0.0.1", 1_700_000_000_000, files.keys.sorted().map { WlFile(it, File(src, it).length(), WebLoginRules.sha256Hex(File(src, it))) })
        val zip = File(dir, "out.zip")
        WebLoginRules.writeZip(zip, m, src)
        return zip to m
    }

    @Test fun normalizeDir_acceptsSimpleAndNested_rejectsUnsafe() {
        assertEquals("hotspot", WebLoginRules.normalizeDir(" /hotspot/ "))
        assertEquals("flash/hotspot", WebLoginRules.normalizeDir("flash/hotspot"))
        assertNull(WebLoginRules.normalizeDir(""))
        assertNull(WebLoginRules.normalizeDir("/"))
        assertNull(WebLoginRules.normalizeDir("a/../b"))
        assertNull(WebLoginRules.normalizeDir("a//b"))
        assertNull(WebLoginRules.normalizeDir("a\\b"))
        assertNull(WebLoginRules.normalizeDir("a\"b"))
        assertNull(WebLoginRules.normalizeDir("x".repeat(129)))
    }

    @Test fun isSafeRelative_blocksTraversalAndAbsolute() {
        assertTrue(WebLoginRules.isSafeRelative("login.html"))
        assertTrue(WebLoginRules.isSafeRelative("img/logo.png"))
        assertFalse(WebLoginRules.isSafeRelative("../x"))
        assertFalse(WebLoginRules.isSafeRelative("/etc/x"))
        assertFalse(WebLoginRules.isSafeRelative("a/./b"))
        assertFalse(WebLoginRules.isSafeRelative("a\tb"))
        assertFalse(WebLoginRules.isSafeRelative(""))
    }

    @Test fun parentDirs_parentsFirst() {
        assertEquals(listOf("a", "a/b"), WebLoginRules.parentDirs("a/b/c.html"))
        assertEquals(emptyList<String>(), WebLoginRules.parentDirs("c.html"))
    }

    @Test fun zipName_isSafeAndStable() {
        val n = WebLoginRules.zipName("192.168.88.1", "flash/hotspot", 2026, 12, 14, 9, 5, 7)
        assertEquals("weblogin-192-168-88-1-flash-hotspot-20261214-090507.zip", n)
        assertTrue(WebLoginRules.isSafeZipName(n))
        assertFalse(WebLoginRules.isSafeZipName("../x.zip"))
        assertFalse(WebLoginRules.isSafeZipName("a/b.zip"))
        assertFalse(WebLoginRules.isSafeZipName("x.txt"))
    }

    @Test fun select_filtersByPrefix_skipsDirsAndOtherFolders() {
        val listing = listOf(
            RouterEntry("hotspot", "directory", null),
            RouterEntry("hotspot/login.html", "html file", 1200),
            RouterEntry("hotspot/img", "directory", null),
            RouterEntry("hotspot/img/logo.png", ".png file", 5000),
            RouterEntry("hotspot-old/login.html", "html file", 1),
            RouterEntry("other.backup", "backup", 9)
        )
        val s = WebLoginRules.select("hotspot", listing)
        assertTrue(s.dirFound)
        assertEquals(listOf("hotspot/img/logo.png", "hotspot/login.html"), s.files.map { it.name })
        assertEquals(listOf("img"), s.directories)
    }

    @Test fun select_missingDir_notFound() {
        val s = WebLoginRules.select("hotspot", listOf(RouterEntry("a.backup", "backup", 1)))
        assertFalse(s.dirFound)
        assertTrue(s.files.isEmpty())
        assertEquals(WlErr.EMPTY, codeOf { WebLoginRules.checkLimits(s.files) })
    }

    @Test fun select_unknownSize_orUnsafePath_isRejected() {
        assertEquals(DbErr.VERIFY, codeOf { WebLoginRules.select("hotspot", listOf(RouterEntry("hotspot/a.html", "html file", null))) })
        assertEquals(WlErr.BAD_PATH, codeOf { WebLoginRules.select("hotspot", listOf(RouterEntry("hotspot/../a.html", "html file", 1))) })
    }

    @Test fun checkLimits_enforced() {
        assertEquals(WlErr.TOO_LARGE, codeOf { WebLoginRules.checkLimits(listOf(RouterEntry("h/a", "x", WebLoginRules.MAX_FILE_BYTES + 1))) })
        val many = (0..WebLoginRules.MAX_FILES).map { RouterEntry("h/$it", "x", 1) }
        assertEquals(WlErr.TOO_LARGE, codeOf { WebLoginRules.checkLimits(many) })
        WebLoginRules.checkLimits(listOf(RouterEntry("h/a.html", "x", 10)))
    }

    @Test fun manifest_roundTrip_andRejectsGarbage() {
        val m = WlManifest("hotspot", "r1", 5, listOf(WlFile("login.html", 3, "a".repeat(64))))
        assertEquals(m, WebLoginRules.parseManifest(WebLoginRules.encodeManifest(m)))
        assertEquals(DbErr.CORRUPT, codeOf { WebLoginRules.parseManifest("garbage") })
        assertEquals(DbErr.CORRUPT, codeOf { WebLoginRules.parseManifest(WebLoginRules.encodeManifest(m).replace("a".repeat(64), "zz")) })
        assertEquals(WlErr.BAD_PATH, codeOf { WebLoginRules.parseManifest(WebLoginRules.encodeManifest(m.copy(files = listOf(WlFile("../x", 1, "a".repeat(64)))))) })
        assertEquals(WlErr.EMPTY, codeOf { WebLoginRules.parseManifest(WebLoginRules.encodeManifest(m.copy(files = emptyList()))) })
    }

    @Test fun verifyZip_acceptsGoodArchive() {
        val d = tmp()
        val (zip, m) = buildZip(d, mapOf("login.html" to "<html>hi</html>", "img/logo.png" to "PNGDATA"))
        assertEquals(m, WebLoginRules.verifyZip(zip))
        d.deleteRecursively()
    }

    @Test fun verifyZip_rejectsMissingEmptyAndNotZip() {
        val d = tmp()
        assertEquals(DbErr.NOT_FOUND, codeOf { WebLoginRules.verifyZip(File(d, "none.zip")) })
        val junk = File(d, "junk.zip").also { it.writeText("not a zip at all") }
        assertEquals(DbErr.CORRUPT, codeOf { WebLoginRules.verifyZip(junk) })
        d.deleteRecursively()
    }

    @Test fun verifyZip_detectsTruncation() {
        val d = tmp()
        val (zip, _) = buildZip(d, mapOf("login.html" to "<html>" + "x".repeat(5000) + "</html>"))
        val bytes = zip.readBytes()
        zip.writeBytes(bytes.copyOf(bytes.size / 2))
        assertEquals(DbErr.CORRUPT, codeOf { WebLoginRules.verifyZip(zip) })
        d.deleteRecursively()
    }

    @Test fun verifyZip_detectsContentTamperedAfterManifest() {
        val d = tmp()
        val src = File(d, "src").also { it.mkdirs() }
        File(src, "login.html").writeText("<html>real</html>")
        val m = WlManifest("hotspot", "h", 1, listOf(WlFile("login.html", File(src, "login.html").length(), WebLoginRules.sha256Hex(File(src, "login.html")))))
        File(src, "login.html").writeText("<html>evil</html>")   // نفس الطول، محتوى مختلف
        val zip = File(d, "t.zip")
        WebLoginRules.writeZip(zip, m, src)
        assertEquals(DbErr.CORRUPT, codeOf { WebLoginRules.verifyZip(zip) })
        d.deleteRecursively()
    }

    @Test fun verifyZip_rejectsZipSlipAndForeignEntries() {
        val d = tmp()
        val m = WlManifest("hotspot", "h", 1, listOf(WlFile("login.html", 1, "a".repeat(64))))
        val slip = File(d, "slip.zip")
        ZipOutputStream(slip.outputStream()).use { z ->
            z.putNextEntry(ZipEntry(WebLoginRules.MANIFEST)); z.write(WebLoginRules.encodeManifest(m).toByteArray()); z.closeEntry()
            z.putNextEntry(ZipEntry("files/../../evil.html")); z.write("x".toByteArray()); z.closeEntry()
        }
        assertEquals(WlErr.BAD_PATH, codeOf { WebLoginRules.verifyZip(slip) })
        val foreign = File(d, "foreign.zip")
        ZipOutputStream(foreign.outputStream()).use { z ->
            z.putNextEntry(ZipEntry(WebLoginRules.MANIFEST)); z.write(WebLoginRules.encodeManifest(m).toByteArray()); z.closeEntry()
            z.putNextEntry(ZipEntry("other/login.html")); z.write("x".toByteArray()); z.closeEntry()
        }
        assertEquals(DbErr.CORRUPT, codeOf { WebLoginRules.verifyZip(foreign) })
        d.deleteRecursively()
    }

    @Test fun verifyZip_rejectsMissingManifestAndMissingFiles() {
        val d = tmp()
        val noManifest = File(d, "nm.zip")
        ZipOutputStream(noManifest.outputStream()).use { z -> z.putNextEntry(ZipEntry("files/login.html")); z.write("x".toByteArray()); z.closeEntry() }
        assertEquals(DbErr.CORRUPT, codeOf { WebLoginRules.verifyZip(noManifest) })
        val m = WlManifest("hotspot", "h", 1, listOf(WlFile("login.html", 1, "a".repeat(64))))
        val missing = File(d, "missing.zip")
        ZipOutputStream(missing.outputStream()).use { z -> z.putNextEntry(ZipEntry(WebLoginRules.MANIFEST)); z.write(WebLoginRules.encodeManifest(m).toByteArray()); z.closeEntry() }
        assertEquals(DbErr.CORRUPT, codeOf { WebLoginRules.verifyZip(missing) })
        d.deleteRecursively()
    }

    @Test fun verifyZip_requiresAnHtmlPage() {
        val d = tmp()
        val (zip, _) = buildZip(d, mapOf("img/logo.png" to "PNG"))
        assertEquals(WlErr.NO_LOGIN_PAGE, codeOf { WebLoginRules.verifyZip(zip) })
        d.deleteRecursively()
    }

    @Test fun timeline_roundTrip_sortsNewestFirst_skipsBadLines_andCaps() {
        val a = WlTimelineEntry("1", 100, WlKind.BACKUP, WlStatus.SUCCESS, "hotspot", "a.zip", 10, 2, 5, null)
        val b = WlTimelineEntry("2", 200, WlKind.RESTORE, WlStatus.FAILED, "hotspot", "a.zip", 10, 2, 5, "line1\nline2\tx")
        val text = WebLoginRules.encodeTimeline(listOf(a, b)) + "\nbroken line\n"
        val back = WebLoginRules.decodeTimeline(text)
        assertEquals(listOf("2", "1"), back.map { it.id })
        assertEquals("line1 line2 x", back.first().detail)
        var list = emptyList<WlTimelineEntry>()
        repeat(WebLoginRules.MAX_TIMELINE + 5) { list = WebLoginRules.append(list, a.copy(id = "i$it", at = it.toLong())) }
        assertEquals(WebLoginRules.MAX_TIMELINE, list.size)
        assertEquals("i${WebLoginRules.MAX_TIMELINE + 4}", list.first().id)
    }

    @Test fun hasLocalRoom_needsThreeTimesPlusMargin() {
        assertTrue(WebLoginRules.hasLocalRoom(10L * 1024 * 1024, 1024 * 1024))
        assertFalse(WebLoginRules.hasLocalRoom(2L * 1024 * 1024, 1024 * 1024))
    }
}
