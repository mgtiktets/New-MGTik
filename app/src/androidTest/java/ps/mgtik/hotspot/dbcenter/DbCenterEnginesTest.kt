package ps.mgtik.hotspot.dbcenter

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.*
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import ps.mgtik.hotspot.data.dbbackup.ChunkedAead
import ps.mgtik.hotspot.data.dbbackup.FileBackupVault
import java.io.File
import javax.crypto.spec.SecretKeySpec

/**
 * اختبارات فعلية على SQLite الجهاز (WAL حقيقي): تنظيف ونسخ واستعادة وتصدير وصيانة وتحليل.
 * المخططات هنا نسخ طبق الأصل لأعمدة الجداول الحقيقية التي تستعملها القواعد (الأسماء مطابقة لكيانات Room).
 * يشترط تشغيلها بـ connectedAndroidTest؛ لا تعمل على JVM لأنها تعتمد SQLite الجهاز.
 */
@RunWith(AndroidJUnit4::class)
class DbCenterEnginesTest {
    private lateinit var ctx: Context
    private lateinit var root: File
    private lateinit var core: SupportSQLiteOpenHelper
    private lateinit var ops: SupportSQLiteOpenHelper
    private lateinit var dbs: ManagedDatabases
    private val inspector = SqliteInspector()
    private lateinit var backups: LocalBackupEngine
    private lateinit var cleanup: CleanupEngine
    private var now = 1_800_000_000_000L
    private val day = 86_400_000L

    private fun helper(name: String, ddl: List<String>): SupportSQLiteOpenHelper {
        val cb = object : SupportSQLiteOpenHelper.Callback(1) {
            override fun onConfigure(db: SupportSQLiteDatabase) { db.setForeignKeyConstraintsEnabled(true) }
            override fun onCreate(db: SupportSQLiteDatabase) { ddl.forEach { db.execSQL(it) } }
            override fun onUpgrade(db: SupportSQLiteDatabase, o: Int, n: Int) {}
        }
        val h = FrameworkSQLiteOpenHelperFactory().create(SupportSQLiteOpenHelper.Configuration.builder(ctx).name(File(root, name).path).callback(cb).build())
        h.setWriteAheadLoggingEnabled(true)
        return h
    }

    @Before fun setUp() {
        ctx = ApplicationProvider.getApplicationContext()
        root = File(ctx.cacheDir, "dbc_test_${System.nanoTime()}").apply { mkdirs() }
        core = helper("mgtik_core.db", listOf(
            "CREATE TABLE room_master_table (id INTEGER PRIMARY KEY, identity_hash TEXT)",
            "INSERT OR REPLACE INTO room_master_table (id, identity_hash) VALUES (42, 'hash-A')",
            "CREATE TABLE audit_log (id INTEGER PRIMARY KEY AUTOINCREMENT, occurred_at INTEGER NOT NULL, severity TEXT NOT NULL, action TEXT NOT NULL)",
            "CREATE TABLE notification_event (id TEXT PRIMARY KEY NOT NULL, occurred_at INTEGER NOT NULL, level TEXT NOT NULL, synced INTEGER NOT NULL, title TEXT)",
            "CREATE TABLE batch (batch_id TEXT PRIMARY KEY NOT NULL, run_status TEXT NOT NULL, updated_at INTEGER NOT NULL, source TEXT, profile TEXT, requested INTEGER)",
            "CREATE TABLE batch_saga (batch_id TEXT PRIMARY KEY NOT NULL, completed_at INTEGER, FOREIGN KEY(batch_id) REFERENCES batch(batch_id) ON DELETE CASCADE)",
            "CREATE TABLE batch_item (batch_id TEXT NOT NULL, seq INTEGER NOT NULL, username TEXT, password TEXT, PRIMARY KEY(batch_id, seq), FOREIGN KEY(batch_id) REFERENCES batch(batch_id) ON DELETE CASCADE)",
            "CREATE TABLE hotspot_archive (archive_id INTEGER PRIMARY KEY AUTOINCREMENT, router_key TEXT, router_row_id TEXT, archived_at INTEGER, password TEXT, user_json TEXT)",
            "CREATE TABLE offline_command (id INTEGER PRIMARY KEY AUTOINCREMENT, payload TEXT, created_at INTEGER)"
        ))
        ops = helper("mgtik_ops.db", listOf(
            "CREATE TABLE ops_issues (fingerprint TEXT PRIMARY KEY NOT NULL, status TEXT NOT NULL, last_seen_ms INTEGER NOT NULL, title TEXT, occurrences INTEGER)",
            "CREATE TABLE ops_issue_versions (fingerprint TEXT NOT NULL, app_version TEXT NOT NULL, PRIMARY KEY(fingerprint, app_version))",
            "CREATE TABLE ops_issue_timeline (id INTEGER PRIMARY KEY AUTOINCREMENT, fingerprint TEXT NOT NULL, timestamp_ms INTEGER)"
        ))
        dbs = ManagedDatabases(listOf(
            ManagedDb(DbId.CORE, File(root, "mgtik_core.db"), handle = { core.writableDatabase }),
            ManagedDb(DbId.OPS, File(root, "mgtik_ops.db"), handle = { ops.writableDatabase })
        ))
        val vault = FileBackupVault(File(root, "vault"), File(root, "tmp"), ChunkedAead(SecretKeySpec(ByteArray(32) { (it * 7).toByte() }, "AES")))
        backups = LocalBackupEngine(dbs, inspector, vault, File(root, "manifests"), "test", clock = { now })
        cleanup = CleanupEngine(dbs, inspector, InMemoryRetentionStore(), clock = { now },
            safetyBackup = { db, tables -> backups.create(db, BackupKind.SAFETY_BEFORE_CLEANUP, tables).id })
    }

    @After fun tearDown() { core.close(); ops.close(); root.deleteRecursively() }

    private val c get() = core.writableDatabase
    private fun scalar(sql: String): Long = c.query(sql).use { it.moveToFirst(); it.getLong(0) }

    private fun seedBatches(finishedOld: Int = 10, runningOld: Int = 3, finishedRecent: Int = 4) {
        c.beginTransaction()
        try {
            fun add(prefix: String, i: Int, status: String, ageDays: Long) {
                val id = "$prefix$i"
                c.execSQL("INSERT INTO batch VALUES (?, ?, ?, 'HOTSPOT', 'p1', 5)", arrayOf(id, status, now - ageDays * day))
                c.execSQL("INSERT INTO batch_saga VALUES (?, ?)", arrayOf(id, now))
                repeat(2) { s -> c.execSQL("INSERT INTO batch_item VALUES (?, ?, ?, ?)", arrayOf(id, s, "u$i$s", "pw-secret-$i$s")) }
            }
            repeat(finishedOld) { add("fo", it, "COMPLETED", 400) }
            repeat(runningOld) { add("ro", it, "RUNNING", 400) }
            repeat(finishedRecent) { add("fr", it, "COMPLETED", 1) }
            c.setTransactionSuccessful()
        } finally { c.endTransaction() }
        repeat(5) { c.execSQL("INSERT INTO hotspot_archive (router_key, router_row_id, archived_at, password, user_json) VALUES ('r1', ?, ?, 'archived-pw', '{}')", arrayOf("*$it", now - 900 * day)) }
        repeat(3) { c.execSQL("INSERT INTO offline_command (payload, created_at) VALUES ('cmd', ?)", arrayOf(now - 900 * day)) }
    }

    // ───────────── التنظيف ─────────────

    @Test fun batchCleanupKeepsRunningAndRecentAndCascadesChildren() = runBlocking {
        seedBatches()
        val rule = TableCatalog.rule("core.batches_finished")!!
        val pv = cleanup.preview(rule)
        assertNull(pv.blockedReason)
        assertEquals("10 batches + 10 sagas + 20 items", 40L, pv.rows)
        val res = cleanup.execute(rule)
        assertEquals(10L, res.deletedRows)
        assertEquals(7L, scalar("SELECT COUNT(*) FROM batch"))
        assertEquals(3L, scalar("SELECT COUNT(*) FROM batch WHERE run_status='RUNNING'"))
        assertEquals(7L, scalar("SELECT COUNT(*) FROM batch_saga"))
        assertEquals(14L, scalar("SELECT COUNT(*) FROM batch_item"))
        assertEquals("archive and queue untouched", 5L, scalar("SELECT COUNT(*) FROM hotspot_archive"))
        assertEquals(3L, scalar("SELECT COUNT(*) FROM offline_command"))
        assertTrue(c.query("PRAGMA foreign_key_check").use { !it.moveToFirst() })
        val safety = backups.get(res.safetyBackupId!!)!!
        assertEquals(BackupKind.SAFETY_BEFORE_CLEANUP, safety.kind)
        assertEquals(BackupHealth.VERIFIED, backups.verify(safety.id).health)
        assertEquals("safety backup holds the data as it was before cleanup", 17L, safety.rowsByTable["batch"])
    }

    @Test fun previewMatchesExecutionAndChunkingHandlesLargeTables() = runBlocking {
        c.beginTransaction()
        try { repeat(2300) { i -> c.execSQL("INSERT INTO audit_log (occurred_at, severity, action) VALUES (?, 'INFO', 'a$i')", arrayOf(now - 200 * day)) }; repeat(50) { c.execSQL("INSERT INTO audit_log (occurred_at, severity, action) VALUES (?, 'ERROR', 'e')", arrayOf(now - 500 * day)) }; c.setTransactionSuccessful() } finally { c.endTransaction() }
        val rule = TableCatalog.rule("core.audit_info")!!
        val pv = cleanup.preview(rule)
        assertEquals(2300L, pv.rows)
        val progress = ArrayList<Long>()
        val res = cleanup.execute(rule) { d, _ -> progress += d }
        assertEquals(pv.rows, res.deletedRows)
        assertTrue("progress reported per chunk", progress.size >= 5)
        assertEquals("non-INFO entries are never deleted whatever their age", 50L, scalar("SELECT COUNT(*) FROM audit_log"))
    }

    @Test fun notificationsKeepUnsyncedAndCritical() = runBlocking {
        val old = now - 100 * day
        c.execSQL("INSERT INTO notification_event VALUES ('a', ?, 'INFO', 1, 't')", arrayOf(old))
        c.execSQL("INSERT INTO notification_event VALUES ('b', ?, 'INFO', 0, 't')", arrayOf(old))
        c.execSQL("INSERT INTO notification_event VALUES ('c', ?, 'CRITICAL', 1, 't')", arrayOf(old))
        val res = cleanup.execute(TableCatalog.rule("core.notifications_done")!!)
        assertEquals(1L, res.deletedRows)
        assertEquals(listOf("b", "c"), c.query("SELECT id FROM notification_event ORDER BY id").useAll { it.getString(0) })
    }

    @Test fun retentionBelowRuleMinimumIsClamped() {
        val rule = TableCatalog.rule("core.batches_finished")!!
        cleanup.setValue(rule, 1)
        assertEquals(rule.minDays, cleanup.valueFor(rule))
    }

    @Test fun cleanupDoesNotBlockConcurrentWriter() = runBlocking {
        c.beginTransaction()
        try { repeat(6000) { c.execSQL("INSERT INTO audit_log (occurred_at, severity, action) VALUES (?, 'INFO', 'x')", arrayOf(now - 300 * day)) }; c.setTransactionSuccessful() } finally { c.endTransaction() }
        val writer = async(Dispatchers.IO) { var n = 0; while (n < 200) { c.execSQL("INSERT INTO notification_event VALUES (?, ?, 'INFO', 1, 't')", arrayOf("w$n", now)); n++; delay(2) }; n }
        val res = withContext(Dispatchers.IO) { cleanup.execute(TableCatalog.rule("core.audit_info")!!) }
        assertEquals(6000L, res.deletedRows)
        assertEquals(200, writer.await())
    }

    @Test fun orphansWithoutForeignKeyAreFoundAndRemovedParentsKept() {
        val o = ops.writableDatabase
        o.execSQL("INSERT INTO ops_issues VALUES ('f1', 'NEW', ?, 't', 1)", arrayOf(now))
        o.execSQL("INSERT INTO ops_issue_versions VALUES ('f1', '1.0')"); o.execSQL("INSERT INTO ops_issue_versions VALUES ('ghost', '1.0')")
        o.execSQL("INSERT INTO ops_issue_timeline (fingerprint, timestamp_ms) VALUES ('ghost', 1)")
        val checks = cleanup.orphanChecks
        assertEquals(1L, cleanup.countOrphans(checks[0])); assertEquals(1L, cleanup.countOrphans(checks[1]))
        cleanup.deleteOrphans(checks[0]); cleanup.deleteOrphans(checks[1])
        assertEquals(1L, o.query("SELECT COUNT(*) FROM ops_issue_versions").use { it.moveToFirst(); it.getLong(0) })
        assertEquals(0L, o.query("SELECT COUNT(*) FROM ops_issue_timeline").use { it.moveToFirst(); it.getLong(0) })
    }

    // ───────────── النسخ والاستعادة ─────────────

    private fun snapshotOfData(): List<String> = listOf("batch", "batch_saga", "batch_item", "hotspot_archive", "offline_command").flatMap { t ->
        c.query("SELECT * FROM \"$t\" ORDER BY 1, 2").useAll { cur -> (0 until cur.columnCount).joinToString("|") { cur.getString(it).orEmpty() } }.map { "$t:$it" }
    }

    @Test fun backupVerifyRestoreRoundTripRestoresExactState() = runBlocking {
        seedBatches()
        val before = snapshotOfData()
        val b = backups.create(DbId.CORE, BackupKind.FULL)
        assertEquals(BackupHealth.VERIFIED, b.health); assertEquals("hash-A", b.identityHash)
        assertEquals(10L + 3 + 4, b.rowsByTable["batch"]); assertEquals(5L, b.rowsByTable["hotspot_archive"])

        c.execSQL("DELETE FROM batch"); c.execSQL("DELETE FROM hotspot_archive"); c.execSQL("INSERT INTO offline_command (payload, created_at) VALUES ('new', 1)")
        assertNotEquals(before, snapshotOfData())

        val restore = LocalRestoreEngine(dbs, inspector, backups, clock = { now })
        val plan = restore.plan(b.id)
        assertTrue(plan.blockers.joinToString { it.en }, plan.canRestore)
        assertTrue(plan.tables.first { it.table == "offline_command" }.currentRows != plan.tables.first { it.table == "offline_command" }.backupRows)
        val r = restore.execute(plan)
        assertTrue(r.integrityOk); assertTrue(r.foreignKeysOk)
        assertEquals(before, snapshotOfData())
        assertEquals("foreign keys re-enabled after restore", 1L, scalar("PRAGMA foreign_keys"))
        val safety = backups.get(r.safetyBackupId)!!
        assertEquals(BackupKind.SAFETY_BEFORE_RESTORE, safety.kind)
        assertEquals("safety backup captured the state right before restore", 4L, safety.rowsByTable["offline_command"])
    }

    @Test fun partialRestoreOfParentOnlyIsRefusedBecauseItWouldOrphanChildren() = runBlocking {
        seedBatches()
        val b = backups.create(DbId.CORE, BackupKind.SELECTIVE, listOf("batch"))
        val plan = LocalRestoreEngine(dbs, inspector, backups, clock = { now }).plan(b.id)
        assertFalse(plan.canRestore)
        assertTrue(plan.blockers.any { it.en.contains("batch_item") || it.en.contains("FK") })
    }

    @Test fun selectiveRestoreOfChosenTablePullsInItsForeignKeyGroup() = runBlocking {
        seedBatches()
        val b = backups.create(DbId.CORE, BackupKind.FULL)
        c.execSQL("DELETE FROM batch")
        val restore = LocalRestoreEngine(dbs, inspector, backups, clock = { now })
        val plan = restore.plan(b.id, listOf("batch"))
        assertTrue(plan.tables.map { it.table }.toSet().containsAll(setOf("batch", "batch_item", "batch_saga")))
        restore.execute(plan)
        assertEquals(17L, scalar("SELECT COUNT(*) FROM batch")); assertEquals(34L, scalar("SELECT COUNT(*) FROM batch_item"))
    }

    @Test fun schemaChangeBlocksRestoreAndLeavesDataUntouched() = runBlocking {
        seedBatches()
        val b = backups.create(DbId.CORE, BackupKind.FULL)
        c.execSQL("ALTER TABLE batch ADD COLUMN extra TEXT")
        val before = scalar("SELECT COUNT(*) FROM batch")
        val plan = LocalRestoreEngine(dbs, inspector, backups, clock = { now }).plan(b.id)
        assertFalse(plan.canRestore)
        assertEquals(before, scalar("SELECT COUNT(*) FROM batch"))
    }

    @Test fun differentIdentityHashRefusesFullRestore() = runBlocking {
        seedBatches()
        val b = backups.create(DbId.CORE, BackupKind.FULL)
        c.execSQL("UPDATE room_master_table SET identity_hash = 'hash-B' WHERE id = 42")
        val plan = LocalRestoreEngine(dbs, inspector, backups, clock = { now }).plan(b.id)
        assertFalse(plan.canRestore)
    }

    @Test fun tamperedBackupIsDetectedAndCannotBeRestored() = runBlocking {
        seedBatches()
        val b = backups.create(DbId.CORE, BackupKind.FULL)
        val file = File(root, "vault").walkTopDown().filter { it.isFile }.maxByOrNull { it.length() }!!
        val bytes = file.readBytes(); bytes[bytes.size / 2] = (bytes[bytes.size / 2].toInt() xor 0x55).toByte(); file.writeBytes(bytes)
        assertEquals(BackupHealth.CORRUPT, backups.verify(b.id).health)
        val plan = LocalRestoreEngine(dbs, inspector, backups, clock = { now }).plan(b.id)
        assertFalse(plan.canRestore)
    }

    @Test fun deletedBackupFileIsReportedMissing() = runBlocking {
        val b = backups.create(DbId.CORE, BackupKind.FULL)
        File(root, "vault").walkTopDown().filter { it.isFile }.forEach { it.delete() }
        assertEquals(BackupHealth.MISSING_FILE, backups.get(b.id)!!.health)
        assertTrue(backups.suggestions().any { it.backup.id == b.id })
    }

    @Test fun safetyBackupsAreProtectedFor7DaysThenDeletable() = runBlocking {
        seedBatches()
        val s = backups.create(DbId.CORE, BackupKind.SAFETY_BEFORE_RESTORE)
        try { backups.delete(s.id); fail("safety backup must be protected") } catch (e: DbCenterException) { assertEquals(DbCenterException.Code.BLOCKED_BY_POLICY, e.code) }
        now += 8 * day; backups.delete(s.id)
        assertNull(backups.get(s.id))
    }

    @Test fun backupSnapshotIsConsistentWhileWritesContinue() = runBlocking {
        seedBatches()
        val writer = async(Dispatchers.IO) { repeat(300) { i -> c.execSQL("INSERT INTO audit_log (occurred_at, severity, action) VALUES (?, 'INFO', 'w$i')", arrayOf(now)); delay(1) } }
        val b = backups.create(DbId.CORE, BackupKind.FULL)
        writer.await()
        val n = b.rowsByTable["audit_log"]!!
        assertTrue(n in 0..300)
        assertEquals(BackupHealth.VERIFIED, backups.verify(b.id).health)
    }

    // ───────────── التصدير ─────────────

    @Test fun exportOmitsSensitiveColumnsByDefaultAndProtectsAgainstFormulaInjection() = runBlocking {
        seedBatches()
        c.execSQL("INSERT INTO audit_log (occurred_at, severity, action) VALUES (1, 'INFO', '=HYPERLINK(\"x\")')")
        val ex = ExportEngine(dbs, inspector, clock = { now })
        val dir = File(root, "exports")
        val json = ex.export(ExportRequest(DbId.CORE, listOf("hotspot_archive"), ExportFormat.JSON), dir)
        val text = json.file.readText()
        assertFalse("password hidden", text.contains("archived-pw")); assertEquals(5L, json.rows)
        val withSecrets = ex.export(ExportRequest(DbId.CORE, listOf("hotspot_archive"), ExportFormat.JSON, includeSensitive = true), dir).file.readText()
        assertTrue(withSecrets.contains("archived-pw"))
        assertEquals(5, org.json.JSONObject(withSecrets).getJSONObject("tables").getJSONArray("hotspot_archive").length())
        val csv = ex.export(ExportRequest(DbId.CORE, listOf("audit_log"), ExportFormat.CSV), dir).file.readText()
        assertTrue(csv.contains("'=HYPERLINK"))
    }

    @Test fun sqlExportCanBeReplayedIntoAFreshDatabase() = runBlocking {
        seedBatches()
        val f = ExportEngine(dbs, inspector, clock = { now }).export(ExportRequest(DbId.CORE, listOf("batch", "batch_item"), ExportFormat.SQL, includeSensitive = true), File(root, "exports")).file
        val fresh = SQLiteDatabase.openOrCreateDatabase(File(root, "fresh.db"), null)
        try {
            f.readLines().filter { it.isNotBlank() && !it.startsWith("--") && !it.startsWith("PRAGMA") && it != "BEGIN TRANSACTION;" && it != "COMMIT;" }.forEach { fresh.execSQL(it.trimEnd(';')) }
            assertEquals(17L, fresh.rawQuery("SELECT COUNT(*) FROM batch", null).use { it.moveToFirst(); it.getLong(0) })
            assertEquals(34L, fresh.rawQuery("SELECT COUNT(*) FROM batch_item", null).use { it.moveToFirst(); it.getLong(0) })
        } finally { fresh.close() }
    }

    @Test fun exportPreviewReportsRowsAndRejectsUnknownTables() {
        seedBatches()
        val ex = ExportEngine(dbs, inspector, clock = { now })
        val pv = ex.preview(ExportRequest(DbId.CORE, listOf("batch"), ExportFormat.CSV))
        assertEquals(17L, pv.rowsByTable["batch"]); assertTrue(pv.suggestedFileName.endsWith(".csv"))
        try { ex.preview(ExportRequest(DbId.CORE, listOf("nope"), ExportFormat.JSON)); fail() } catch (e: DbCenterException) { assertEquals(DbCenterException.Code.INVALID_REQUEST, e.code) }
    }

    // ───────────── الصيانة والتحليل ─────────────

    @Test fun vacuumReallyShrinksTheFileAndIsRefusedWhenNotWorthIt() {
        val opt = OptimizeEngine(dbs, inspector, clock = { now })
        assertFalse(opt.vacuumEligibility(DbId.CORE).ok)
        c.beginTransaction()
        try { repeat(3000) { c.execSQL("INSERT INTO audit_log (occurred_at, severity, action) VALUES (?, 'INFO', ?)", arrayOf(1L, "x".repeat(2000))) }; c.setTransactionSuccessful() } finally { c.endTransaction() }
        c.execSQL("DELETE FROM audit_log")
        assertTrue(opt.vacuumEligibility(DbId.CORE).ok)
        val out = opt.run(MaintenanceAction.VACUUM, DbId.CORE)
        assertTrue(out.ok); assertTrue("file must shrink: ${out.bytesBefore} -> ${out.bytesAfter}", out.bytesAfter < out.bytesBefore)
        assertTrue(opt.run(MaintenanceAction.QUICK_CHECK, DbId.CORE).ok)
    }

    @Test fun integrityCheckReportsForeignKeyViolations() {
        seedBatches()
        c.execSQL("PRAGMA foreign_keys=OFF"); c.execSQL("DELETE FROM batch WHERE batch_id='fo0'"); c.execSQL("PRAGMA foreign_keys=ON")
        val out = OptimizeEngine(dbs, inspector, clock = { now }).run(MaintenanceAction.QUICK_CHECK, DbId.CORE)
        assertFalse(out.ok); assertTrue(out.detail.contains("foreign keys"))
    }

    @Test fun analyzerFindsExpiredRowsMissingBackupAndOrphansThenSettlesAfterCleanupAndBackup() = runBlocking {
        c.beginTransaction()
        try { repeat(400) { c.execSQL("INSERT INTO audit_log (occurred_at, severity, action) VALUES (?, 'INFO', 'old')", arrayOf(now - 365 * day)) }; c.setTransactionSuccessful() } finally { c.endTransaction() }
        ops.writableDatabase.execSQL("INSERT INTO ops_issue_timeline (fingerprint, timestamp_ms) VALUES ('ghost', 1)")
        val analyzer = DbAnalyzer(dbs, inspector, cleanup, GrowthTracker(File(root, "growth.csv"), clock = { now }), clock = { now })
        val r1 = analyzer.analyze(AnalysisOptions(true, emptyMap()))
        val kinds = r1.health.findings.map { it.kind }
        assertTrue(FindingKind.EXPIRED_TRANSIENT in kinds); assertTrue(FindingKind.NO_BACKUP in kinds); assertTrue(FindingKind.ORPHAN in kinds)
        val audit = r1.health.findings.first { it.cleanupRuleId == "core.audit_info" }
        assertEquals(400L, audit.affectedRows); assertTrue(audit.reason.en.isNotBlank() && audit.expected.en.isNotBlank())
        assertNotEquals(HealthLevel.GOOD, r1.health.level)

        cleanup.execute(TableCatalog.rule("core.audit_info")!!)
        cleanup.deleteOrphans(cleanup.orphanChecks[1])
        val bk = backups.create(DbId.CORE, BackupKind.FULL)
        val r2 = analyzer.analyze(AnalysisOptions(true, mapOf(DbId.CORE to bk.createdAt)))
        assertTrue(r2.health.findings.none { it.cleanupRuleId == "core.audit_info" })
        assertTrue(r2.health.findings.none { it.kind == FindingKind.NO_BACKUP })
        assertTrue(r2.health.score >= r1.health.score)
    }

    @Test fun inspectorSizesAreConsistentWithRowsAndUnknownTablesAreReported() {
        seedBatches()
        c.execSQL("CREATE TABLE mystery (a TEXT)"); c.execSQL("INSERT INTO mystery VALUES ('x')")
        val st = inspector.dbStat(c, DbId.CORE, File(root, "mgtik_core.db"))
        assertTrue(st.fileBytes > 0 && st.pageSize > 0)
        assertEquals(17L, st.tables.first { it.table == "batch" }.rows)
        assertFalse(st.tables.first { it.table == "mystery" }.inCatalog)
        val rep = DbAnalyzer(dbs, inspector, cleanup, GrowthTracker(File(root, "g.csv"), clock = { now }), clock = { now }).analyze(AnalysisOptions(false))
        assertTrue(rep.health.findings.any { it.kind == FindingKind.UNKNOWN_TABLE && it.table == "mystery" })
    }

    // ───────────── القفل الحصري ─────────────

    @Test fun onlyOneOperationRunsAtATime() = runBlocking {
        val guard = DbCenterGuard()
        val started = CompletableDeferred<Unit>(); val release = CompletableDeferred<Unit>()
        val first = async(Dispatchers.IO) { guard.exclusive("restore:CORE") { started.complete(Unit); release.await() } }
        started.await()
        try { guard.exclusive("cleanup") { }; fail("second operation must be rejected") } catch (e: DbBusyException) { assertEquals("restore:CORE", e.activePhase) }
        release.complete(Unit); first.await()
        guard.exclusive("after") { }
    }
}
