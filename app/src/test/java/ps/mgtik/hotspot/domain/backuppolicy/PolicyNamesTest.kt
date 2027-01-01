package ps.mgtik.hotspot.domain.backuppolicy

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import ps.mgtik.hotspot.domain.routerbackup.RouterBackupRules
import ps.mgtik.hotspot.domain.routerbackup.RouterStorage
import ps.mgtik.hotspot.domain.routerbackup.RouterStorageRules
import ps.mgtik.hotspot.domain.routerbackup.StorageKind

class PolicyNamesTest {
    private val utc = ZoneId.of("UTC")
    private val at = LocalDateTime.of(2026, 12, 13, 3, 5, 9)

    @Test fun routerBase_fitsRouterNameLimit_evenForLongHostnames() {
        val n = PolicyNames.routerBase("pabc12345", BackupKind.ROUTER_BINARY, "very-long-router-hostname.example.com", at)
        assertTrue(n.length <= RouterBackupRules.MAX_NAME)
        assertTrue(n.startsWith("bkp-abc123-cfg-"))
        assertTrue(n.endsWith("20261213-030509"))          // الطابع الزمني لا يُقصّ أبداً
        assertEquals("man-rsc-192-168-88-1-20261213-030509", PolicyNames.routerBase(null, BackupKind.ROUTER_SCRIPT, "192.168.88.1", at))
    }

    @Test fun owns_matchesOnlyThePolicysOwnFilesOfThatKind() {
        assertTrue(PolicyNames.owns("pabc12345", BackupKind.ROUTER_BINARY, "flash/bk/bkp-abc123-cfg-1-1-1-1-20261213-030509.backup"))
        assertFalse(PolicyNames.owns("pabc12345", BackupKind.ROUTER_SCRIPT, "bkp-abc123-cfg-x-20261213-030509.rsc"))     // نوع آخر
        assertFalse(PolicyNames.owns("pabc12345", BackupKind.ROUTER_BINARY, "bkp-zzz999-cfg-x-20261213-030509.backup"))  // سياسة أخرى
        assertFalse(PolicyNames.owns("pabc12345", BackupKind.ROUTER_BINARY, "my-own-manual.backup"))                      // ملف المستخدم
        assertFalse(PolicyNames.owns("pabc12345", BackupKind.ROUTER_BINARY, "bkp-abc123-cfg-x-20261213-030509.rsc"))     // امتداد آخر
        assertTrue(PolicyNames.owns("pabc12345", BackupKind.UM_DATABASE, "bkp-abc123-um-1-1-1-1-scheduled-20261213-030000.umb"))
        assertFalse(PolicyNames.owns(null, BackupKind.UM_DATABASE, "bkp-abc123-um-x.umb"))
    }

    @Test fun parseStamp_readsCreationTimeFromName() {
        val expected = LocalDateTime.of(2026, 12, 13, 3, 5, 9).toInstant(ZoneOffset.UTC).toEpochMilli()
        assertEquals(expected, PolicyNames.parseStamp("flash/bkp-abc123-cfg-1-1-1-1-20261213-030509.backup", utc))
        assertEquals(expected, PolicyNames.parseStamp("bkp-abc123-um-1-1-1-1-scheduled-20261213-030509.umb", utc))
        assertNull(PolicyNames.parseStamp("manual.backup", utc))
        assertNull(PolicyNames.parseStamp("x-20261399-250000.backup", utc))
    }

    @Test fun uniqueLocal_neverReusesAName() {
        assertEquals("a.backup", PolicyNames.uniqueLocal("a.backup", listOf("b.backup")))
        assertEquals("a-2.backup", PolicyNames.uniqueLocal("a.backup", listOf("A.BACKUP")))
        assertEquals("a-3.backup", PolicyNames.uniqueLocal("a.backup", listOf("a.backup", "a-2.backup")))
    }

    @Test fun resolveUnit_findsUnitByPrefix_andRejectsMissingUnitsAndUnexpectedRootFolders() {
        val units = listOf(RouterStorage("", StorageKind.INTERNAL, null, null, volatile = true), RouterStorage("flash", StorageKind.FLASH, 100, 200), RouterStorage("usb1", StorageKind.EXTERNAL, 5, 9))
        assertEquals("flash", RouterStorageRules.resolveUnit("flash/backups/mgtik", units)?.path)
        assertEquals("usb1", RouterStorageRules.resolveUnit("usb1", units)?.path)
        assertNull(RouterStorageRules.resolveUnit("", units))
        assertNull(RouterStorageRules.resolveUnit("usb2/x", units))                 // وحدة أُزيلت: لا كتابة بصمت على الجذر
        assertNull(RouterStorageRules.resolveUnit("backups", units))                // مجلد جذر غير مأذون
        assertEquals("", RouterStorageRules.resolveUnit("backups", units, rootSubfolderOk = true)?.path)
        assertNull(RouterStorageRules.resolveUnit("flashy/x", units))               // بادئة نصية لا حدّ مجلد
    }
}
