package ps.mgtik.hotspot.domain.backuppolicy

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import ps.mgtik.hotspot.domain.dbbackup.BackupRecord
import ps.mgtik.hotspot.domain.dbbackup.BackupStatus
import ps.mgtik.hotspot.domain.dbbackup.BackupType
import ps.mgtik.hotspot.domain.dbbackup.IntegrityState
import ps.mgtik.hotspot.domain.routerbackup.RouterBackupFile
import ps.mgtik.hotspot.domain.routerbackup.RouterFileKind
import java.time.ZoneId

class RetentionAndCatalogTest {
    private val day = 86_400_000L
    private val now = 1_800_000_000_000L
    private fun c(n: Int, ageDays: Int, verified: Boolean = true) = StoredCopy("r$n", "f$n", now - ageDays * day, 10, verified)

    @Test fun retention_keepsNewestN_deletesOldestFirst() {
        val copies = (1..10).map { c(it, it) }          // r1 أحدث … r10 أقدم
        val del = RetentionPlanner.select(copies, PolicyRetention(keepLast = 7), now).map { it.ref }.toSet()
        assertEquals(setOf("r8", "r9", "r10"), del)
    }

    @Test fun retention_ageLimitNeverDeletesNewestVerified() {
        val copies = listOf(c(1, 90), c(2, 120))         // كلاهما أقدم من 30 يوماً
        val del = RetentionPlanner.select(copies, PolicyRetention(keepLast = 5, keepDays = 30), now).map { it.ref }
        assertEquals(listOf("r2"), del)                  // الأحدث (r1) محمية
    }

    @Test fun retention_protectsNewestVerifiedEvenIfNewerOnesAreUnverified() {
        val copies = listOf(c(1, 1, verified = false), c(2, 2, verified = false), c(3, 3, verified = true), c(4, 4, verified = true))
        val del = RetentionPlanner.select(copies, PolicyRetention(keepLast = 1), now).map { it.ref }.toSet()
        assertFalse("r3" in del)                          // أحدث سليمة محمية رغم خروجها من حدّ العدد
        assertEquals(setOf("r2", "r4"), del)              // r1 باقية بحدّ العدد، r3 محمية
    }

    @Test fun retention_singleCopyNeverDeleted() {
        assertTrue(RetentionPlanner.select(listOf(c(1, 400)), PolicyRetention(keepLast = 1, keepDays = 1), now).isEmpty())
    }

    private fun um(name: String, type: BackupType = BackupType.SCHEDULED, slot: String? = null, status: BackupStatus = BackupStatus.READY, at: Long = now - day) =
        BackupRecord("id-$name", name, at, type, status, IntegrityState.VERIFIED, "sha", 500, routerOsVersion = "6.49.10", slotKey = slot, userCount = 40)

    private fun rf(name: String, kind: RouterFileKind, sec: Long?) = RouterBackupFile("*1", name, kind, 1000, sec, "")

    @Test fun catalog_groupsCopiesOfTheSameBackup_andKeepsKindsApart() {
        val p = BackupPolicy(id = "pabc12345", name = "daily")
        val items = BackupCatalog.build(
            um = listOf(um("um-1-1-1-1-scheduled-20261212-030000", slot = "pol-abc123-5")),
            router = listOf(rf("flash/bkp-abc123-cfg-1-1-1-1-20261212-030000.backup", RouterFileKind.BINARY, 1000), rf("manual.rsc", RouterFileKind.SCRIPT, 900)),
            local = listOf(
                LocalFileEntry("content://x/1", "bkp-abc123-cfg-1-1-1-1-20261212-030000.backup", 1000, now - day),
                LocalFileEntry("content://x/2", "bkp-abc123-um-1-1-1-1-scheduled-20261212-030000.umb", 500, now - day)
            ),
            failures = emptyList(), policies = listOf(p), rosByName = emptyMap(), routerNowSeconds = null, nowMillis = now, zone = ZoneId.of("UTC")
        )
        val cfg = items.first { it.kind == BackupKind.ROUTER_BINARY }
        assertEquals(setOf(CopyLocation.ROUTER, CopyLocation.LOCAL_FOLDER), cfg.copies.map { it.location }.toSet())   // نسخة واحدة منطقية بوجهتين
        assertEquals(ItemOrigin.POLICY, cfg.origin); assertEquals("pabc12345", cfg.policyId)
        val rsc = items.first { it.kind == BackupKind.ROUTER_SCRIPT }
        assertEquals(ItemOrigin.MANUAL, rsc.origin)
        assertNull(rsc.copy(CopyLocation.LOCAL_FOLDER))
        // UM: نسخة المخزن + المصدَّرة (اسمها ببادئة السياسة) تُجمَّعان
        val u = items.first { it.kind == BackupKind.UM_DATABASE }
        assertTrue(u.copy(CopyLocation.DEVICE_VAULT) != null)
        assertEquals("pabc12345", u.policyId)
    }

    @Test fun catalog_failuresAppearAsFailedItems_butUmVaultFailuresAreNotDuplicated() {
        val f = listOf(
            FailedEntry(now - 10, "p1", "daily", BackupKind.ROUTER_BINARY, CopyLocation.LOCAL_FOLDER, "disk full"),
            FailedEntry(now - 20, "p1", "daily", BackupKind.UM_DATABASE, CopyLocation.DEVICE_VAULT, "timeout")
        )
        val items = BackupCatalog.build(emptyList(), emptyList(), emptyList(), f, emptyList(), emptyMap(), null, now, ZoneId.of("UTC"))
        assertEquals(1, items.size)
        assertEquals(ItemStatus.FAILED, items[0].status); assertEquals("disk full", items[0].error)
    }

    @Test fun routerClock_usesRouterNowForAge() {
        // الملف أُنشئ قبل ساعتين بحسب ساعة الراوتر
        assertEquals(now - 7200_000L, RouterClock.toMillis(1_000_000L, 1_007_200L, now, ZoneId.of("UTC")))
    }

    @Test fun advisor_routerBinary_prefersRouterCopy_warnsReboot_andOldAge() {
        val item = CatalogItem("k", BackupKind.ROUTER_BINARY, "b", now - 40 * day, ItemOrigin.POLICY, "p", ItemStatus.OK, null,
            listOf(CatalogCopy(CopyLocation.ROUTER, "flash/b.backup", "b.backup", 10, null), CatalogCopy(CopyLocation.LOCAL_FOLDER, "u", "b.backup", 10, null)))
        val a = RestoreAdvisor.advise(item, "6.49.10", now)
        assertEquals(RestoreEffect.REPLACE_ROUTER_CONFIG, a.effect); assertEquals(CopyLocation.ROUTER, a.source)
        assertFalse(a.needsUpload); assertTrue(a.willReboot)
        assertTrue(RestoreWarning.REBOOT in a.warnings); assertTrue(RestoreWarning.OLD_BACKUP in a.warnings)
    }

    @Test fun advisor_localOnlyRouterBackup_needsUpload() {
        val item = CatalogItem("k", BackupKind.ROUTER_SCRIPT, "b", now, ItemOrigin.MANUAL, null, ItemStatus.OK, null, listOf(CatalogCopy(CopyLocation.LOCAL_FOLDER, "u", "b.rsc", 10, null)))
        val a = RestoreAdvisor.advise(item, null, now)
        assertTrue(a.needsUpload); assertEquals(RestoreEffect.MERGE_ROUTER_SCRIPT, a.effect); assertTrue(RestoreWarning.MAY_DUPLICATE in a.warnings)
    }

    @Test fun advisor_umNeedsVaultCopy_corruptAndFailedAreBlocked() {
        val localOnly = CatalogItem("k", BackupKind.UM_DATABASE, "b", now, ItemOrigin.POLICY, null, ItemStatus.OK, null, listOf(CatalogCopy(CopyLocation.LOCAL_FOLDER, "u", "b.umb", 10, null)))
        assertEquals(RestoreBlock.NO_USABLE_COPY, RestoreAdvisor.advise(localOnly, null, now).blocked)
        val corrupt = localOnly.copy(copies = listOf(CatalogCopy(CopyLocation.DEVICE_VAULT, "id", "b.umb", 10, null, corrupt = true)))
        assertEquals(RestoreBlock.CORRUPT, RestoreAdvisor.advise(corrupt, null, now).blocked)
        assertEquals(RestoreBlock.NOT_READY, RestoreAdvisor.advise(localOnly.copy(status = ItemStatus.FAILED), null, now).blocked)
        val ok = localOnly.copy(copies = listOf(CatalogCopy(CopyLocation.DEVICE_VAULT, "id", "b.umb", 10, null, verified = true)), rosVersion = "6.48.1")
        val a = RestoreAdvisor.advise(ok, "6.49.10 (long-term)", now)
        assertNull(a.blocked); assertTrue(RestoreWarning.VERSION_DIFFERS in a.warnings); assertEquals(RestoreEffect.REPLACE_UM_DATABASE, a.effect)
        assertEquals("6.49", RestoreAdvisor.majorMinor("6.49.10 (long-term)"))
    }
}
