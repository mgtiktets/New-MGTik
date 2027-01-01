package ps.mgtik.hotspot.domain.routerbackup

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import ps.mgtik.hotspot.domain.dbbackup.DbBackupException
import ps.mgtik.hotspot.domain.dbbackup.DbErr

class RouterBackupRulesTest {
    @Test fun kindOf_onlyBackupAndRsc_umbIsNeverRouterBackup() {
        assertEquals(RouterFileKind.BINARY, RouterBackupRules.kindOf("x.backup"))
        assertEquals(RouterFileKind.SCRIPT, RouterBackupRules.kindOf("flash/x.RSC"))
        assertNull(RouterBackupRules.kindOf("db.umb"))
        assertNull(RouterBackupRules.kindOf("noext"))
    }

    @Test fun sanitize_stripsExtensionAndUnsafeChars() {
        assertEquals("my-router", RouterBackupRules.sanitize("my router.backup"))
        assertEquals("mgtik", RouterBackupRules.sanitize("***"))
        assertTrue(RouterBackupRules.sanitize("a".repeat(100)).length <= RouterBackupRules.MAX_NAME)
    }

    @Test fun unique_neverReusesExistingName() {
        assertEquals("b-2", RouterBackupRules.unique("b", listOf("B")))
        assertEquals("b", RouterBackupRules.unique("b", listOf("x")))
    }

    @Test fun exportArgs_dependOnRouterOsMajor() {
        assertEquals(mapOf("file" to "n", "show-sensitive" to "yes"), RouterBackupRules.exportArgs("n", true, RosMajor.V7))
        assertEquals(mapOf("file" to "n"), RouterBackupRules.exportArgs("n", false, RosMajor.V7))
        assertEquals(mapOf("file" to "n"), RouterBackupRules.exportArgs("n", true, RosMajor.V6))
        assertEquals(mapOf("file" to "n", "hide-sensitive" to "yes"), RouterBackupRules.exportArgs("n", false, RosMajor.V6))
    }

    @Test fun majorOf_parsesVersionText() {
        assertEquals(RosMajor.V7, RouterBackupRules.majorOf("7.14.3 (stable)"))
        assertEquals(RosMajor.V6, RouterBackupRules.majorOf("6.49.10 (long-term)"))
        assertEquals(RosMajor.V6, RouterBackupRules.majorOf(""))
    }

    @Test fun backupArgs_passwordOnlyWhenGiven() {
        assertEquals(mapOf("name" to "n"), RouterBackupRules.backupArgs("n", null))
        assertEquals(mapOf("name" to "n"), RouterBackupRules.backupArgs("n", ""))
        assertEquals(mapOf("name" to "n", "password" to "p"), RouterBackupRules.backupArgs("n", "p"))
    }

    @Test fun classifyRouterMessage() {
        assertEquals(RbErr.PERMISSION, RouterBackupRules.classifyRouterMessage("not enough permissions (9)"))
        assertEquals(DbErr.NO_SPACE_ROUTER, RouterBackupRules.classifyRouterMessage("not enough space"))
        assertEquals(DbErr.ROUTER, RouterBackupRules.classifyRouterMessage("weird"))
    }

    @Test fun requireUploadable_rejectsWrongTypeAndHugeFiles() {
        assertEquals(RouterFileKind.BINARY, RouterBackupRules.requireUploadable("a.backup", 10))
        for ((n, sz, code) in listOf(Triple("a.umb", 1L, RbErr.BAD_TYPE), Triple("a.rsc", RouterBackupRules.MAX_UPLOAD_BYTES + 1, RbErr.TOO_LARGE), Triple("../a.rsc", 1L, RbErr.BAD_NAME))) {
            try { RouterBackupRules.requireUploadable(n, sz); fail("expected $code for $n") } catch (e: DbBackupException) { assertEquals(code, e.code) }
        }
    }

    @Test fun sort_newestFirst_unknownDateLast() {
        fun f(n: String, t: Long?) = RouterBackupFile("*1", n, RouterFileKind.BINARY, 1, t, "")
        val s = RouterBackupListing.sort(listOf(f("old", 10), f("none", null), f("new", 20)))
        assertEquals(listOf("new", "old", "none"), s.map { it.name })
        assertFalse(RouterBackupRules.hasRoomFor(5, 10)); assertTrue(RouterBackupRules.hasRoomFor(null, 10))
    }
}
