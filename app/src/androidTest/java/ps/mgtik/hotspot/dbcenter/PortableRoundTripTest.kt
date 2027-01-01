package ps.mgtik.hotspot.dbcenter

import android.content.Context
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import ps.mgtik.hotspot.data.dbbackup.ChunkedAead
import ps.mgtik.hotspot.data.dbbackup.FileBackupVault
import ps.mgtik.hotspot.dbcenter.portable.*
import java.io.File
import java.security.SecureRandom
import javax.crypto.spec.SecretKeySpec

/**
 * «جهازان» حقيقيان داخل الاختبار: لكل جهاز قواعده ومجلداته وتفضيلاته ومخزن User Manager بمفتاح تشفير **مختلف** (يحاكي Keystore مختلفاً).
 * النسخة تُنشأ على A وتُستعاد على B بالملف وكلمة المرور فقط ⇒ برهان الاستقلال عن Keystore ودقة الاستعادة (المعرّفات، الحالات، العلاقات، التواريخ، الأنواع).
 */
@RunWith(AndroidJUnit4::class)
class PortableRoundTripTest {
    private lateinit var ctx: Context
    private lateinit var base: File
    private val pw = "pässwörd-for-tests-123".toCharArray()

    private val coreDdl = listOf(
        "CREATE TABLE room_master_table (id INTEGER PRIMARY KEY, identity_hash TEXT)",
        "INSERT OR REPLACE INTO room_master_table (id, identity_hash) VALUES (42, 'hash-A')",
        "CREATE TABLE batch (batch_id TEXT PRIMARY KEY NOT NULL, run_status TEXT NOT NULL, updated_at INTEGER NOT NULL, source TEXT, profile TEXT, requested INTEGER)",
        "CREATE TABLE batch_saga (batch_id TEXT PRIMARY KEY NOT NULL, completed_at INTEGER, FOREIGN KEY(batch_id) REFERENCES batch(batch_id) ON DELETE CASCADE)",
        "CREATE TABLE batch_item (batch_id TEXT NOT NULL, seq INTEGER NOT NULL, username TEXT, password TEXT, PRIMARY KEY(batch_id, seq), FOREIGN KEY(batch_id) REFERENCES batch(batch_id) ON DELETE CASCADE)",
        "CREATE INDEX idx_batch_status ON batch(run_status)",
        "CREATE TABLE hotspot_archive (archive_id INTEGER PRIMARY KEY AUTOINCREMENT, router_key TEXT, router_row_id TEXT, archived_at INTEGER, password TEXT, user_json TEXT)",
        "CREATE TABLE offline_command (id INTEGER PRIMARY KEY AUTOINCREMENT, payload TEXT, created_at INTEGER, state TEXT)"
    )
    private val cacheDdl = listOf(
        "CREATE TABLE room_master_table (id INTEGER PRIMARY KEY, identity_hash TEXT)",
        "INSERT OR REPLACE INTO room_master_table (id, identity_hash) VALUES (42, 'hash-C')",
        "CREATE TABLE um_backups (id TEXT PRIMARY KEY NOT NULL, created_at INTEGER)"
    )

    /** جهاز كامل. */
    inner class Device(val name: String, keySeed: Int, val uid: String?) {
        val root = File(base, name).apply { mkdirs() }
        val core = helper("mgtik_core.db", coreDdl); val cache = helper("mgtik_local_cache.db", cacheDdl)
        val dbs = ManagedDatabases(listOf(
            ManagedDb(DbId.CORE, File(root, "mgtik_core.db"), handle = { core.writableDatabase }),
            ManagedDb(DbId.CACHE, File(root, "mgtik_local_cache.db"), handle = { cache.writableDatabase })
        ))
        val key = SecretKeySpec(ByteArray(32) { (it * keySeed).toByte() }, "AES")
        val umRoot = File(root, "um_backups").apply { mkdirs() }
        val vault = FileBackupVault(umRoot, File(root, "um_tmp"), ChunkedAead(key))
        val prefsMap = LinkedHashMap<String, Map<String, Any?>>()
        var failPrefsOn: String? = null
        val files = mapOf("template_assets" to File(root, "files/template_assets"), "template_definitions" to File(root, "files/template_definitions"),
            "weblogin_backups" to File(root, "files/weblogin_backups"), "ad_login_backups" to File(root, "nb/ad_login_backups"))
        val env = object : AppDataEnvironment {
            override val prefs = object : PrefsAccess {
                override fun exists(name: String) = prefsMap.containsKey(name)
                override fun dump(name: String) = prefsMap[name].orEmpty()
                override fun replace(name: String, values: Map<String, Any?>) { if (name == failPrefsOn) throw IllegalStateException("injected prefs failure"); prefsMap[name] = values }
            }
            override val fileRoots = files
            override val umVault = object : UmVaultAccess {
                override fun ids() = this@Device.umRoot.listFiles { f -> f.name.endsWith(".meta") }!!.map { it.name.removeSuffix(".meta") }
                override fun metaBytes(id: String) = File(umRoot, "$id.meta").takeIf { it.isFile }?.readBytes()
                override fun exportPlain(id: String, dest: File) = vault.openToFile(id, dest).sha256
                override fun has(id: String) = vault.exists(id)
                override fun importResealed(id: String, plain: File, meta: ByteArray?) { vault.seal(id, plain); meta?.let { File(umRoot, "$id.meta").writeBytes(it) } }
                override fun remove(id: String) { vault.delete(id); File(umRoot, "$id.meta").delete() }
            }
            override fun currentAccountUid() = uid
            override fun appVersion() = "9.9.9"
            override val workDir = File(root, "work").apply { mkdirs() }
        }
        val local = LocalBackupEngine(dbs, SqliteInspector(), FileBackupVault(File(root, "vault"), File(root, "vtmp"), ChunkedAead(key)), File(root, "manifests"), "9.9.9")
        val restoreLocal = LocalRestoreEngine(dbs, SqliteInspector(), local)
        val crypto = PortableCrypto(SecureRandom(), 1_000, allowWeakForTests = true)
        val portable = PortableBackupEngine(dbs, local, env, crypto, File(root, "portable"))
        val restore = PortableRestoreEngine(dbs, local, restoreLocal, env, File(root, "safety"))
        fun c(): SupportSQLiteDatabase = core.writableDatabase
        fun scalar(sql: String) = c().query(sql).use { it.moveToFirst(); it.getLong(0) }
        fun rows(table: String) = c().query("SELECT * FROM \"$table\" ORDER BY 1, 2").useAll { cur -> (0 until cur.columnCount).joinToString("|") { cur.getString(it).orEmpty() } }
        fun close() { core.close(); cache.close() }
        private fun helper(file: String, ddl: List<String>): SupportSQLiteOpenHelper {
            val cb = object : SupportSQLiteOpenHelper.Callback(1) {
                override fun onConfigure(db: SupportSQLiteDatabase) { db.setForeignKeyConstraintsEnabled(true) }
                override fun onCreate(db: SupportSQLiteDatabase) { ddl.forEach { db.execSQL(it) } }
                override fun onUpgrade(db: SupportSQLiteDatabase, o: Int, n: Int) {}
            }
            return FrameworkSQLiteOpenHelperFactory().create(SupportSQLiteOpenHelper.Configuration.builder(ctx).name(File(root, file).path).callback(cb).build()).also { it.setWriteAheadLoggingEnabled(true) }
        }
    }

    private lateinit var a: Device
    private lateinit var b: Device

    @Before fun setUp() {
        ctx = ApplicationProvider.getApplicationContext()
        base = File(ctx.cacheDir, "portable_test_${System.nanoTime()}").apply { mkdirs() }
        a = Device("A", keySeed = 7, uid = "acct-1"); b = Device("B", keySeed = 13, uid = "acct-1")
    }
    @After fun tearDown() { a.close(); b.close(); base.deleteRecursively() }

    private fun seedA() {
        val c = a.c()
        c.execSQL("INSERT INTO batch VALUES ('b-1', 'COMPLETED', 1700000000123, 'HOTSPOT', 'p1', 5)"); c.execSQL("INSERT INTO batch VALUES ('b-2', 'RUNNING', 1700000099999, 'UM', 'p2', 9)")
        c.execSQL("INSERT INTO batch_saga VALUES ('b-1', 1700000005555)")
        repeat(2) { c.execSQL("INSERT INTO batch_item VALUES ('b-1', $it, 'u$it', 'secret-$it')") }
        c.execSQL("INSERT INTO hotspot_archive (archive_id, router_key, router_row_id, archived_at, password, user_json) VALUES (500, 'r1', '*A1', 1600000000000, 'arch-pw', '{\"k\":1}')")
        c.execSQL("INSERT INTO offline_command (id, payload, created_at, state) VALUES (77, 'cmd', 1, 'PENDING')"); c.execSQL("INSERT INTO offline_command (id, payload, created_at, state) VALUES (78, 'cmd2', 2, 'NEEDS_REVIEW')")
        a.cache.writableDatabase.execSQL("INSERT INTO um_backups VALUES ('umb-1', 123)")
        a.prefsMap["mgtik_app_prefs"] = mapOf("theme" to "DARK", "n" to 3, "big" to 9_000_000_000L, "f" to 0.5f, "flag" to true, "tags" to setOf("x", "y"), "last_signed_in_uid" to "acct-1")
        a.prefsMap["cleanup_schedules"] = mapOf("every" to 7)
        File(a.files.getValue("template_assets"), "قالب").mkdirs(); File(a.files.getValue("template_assets"), "قالب/خلفية 1.png").writeBytes(ByteArray(5000) { it.toByte() })
        a.files.getValue("template_definitions").mkdirs(); File(a.files.getValue("template_definitions"), "t.json").writeText("{\"a\":1}")
        File(a.umRoot, "umb-1.meta").writeText("id=umb-1\nsha=x\n"); File(base, "um-plain.bin").writeBytes(ByteArray(3000) { (it % 251).toByte() }); a.vault.seal("umb-1", File(base, "um-plain.bin"))
    }

    /** مجموعات كل شيء عدا قاعدة العمليات (لا قاعدة ops في هذا الاختبار). */
    private val all = DataGroup.entries.filter { it != DataGroup.OPS_ALL }.toSet()

    private suspend fun backupFromA(groups: Set<DataGroup> = all): PortableBackupInfo = a.portable.create(PortableRequest(pw.copyOf(), groups, "test"))

    private fun transferToB(info: PortableBackupInfo): PortableBackupInfo = b.portable.importFile(info.file)   // «نقل الملف» فقط

    @Test fun fullRestoreOnAnotherDeviceReproducesEverythingExactly() = runBlocking {
        seedA()
        val info = backupFromA()
        a.c().execSQL("DELETE FROM batch")   // الجهاز الأول يتغيّر بعد النسخ؛ لا أثر على B
        val onB = transferToB(info)
        val opened = b.portable.open(onB, pw.copyOf())
        try {
            val req = PortableRestoreRequest(all, confirmQueueReplay = true)
            val plan = b.restore.plan(opened, req)
            assertTrue(plan.blockers.joinToString { it.en }, plan.canRestore)
            assertTrue("queue replay is surfaced as a warning", plan.warnings.any { it.en.contains("pending commands") })
            val r = b.restore.execute(opened, plan, req)
            assertEquals(2, r.umAdded + r.umSkipped + 1); assertTrue(r.restartRecommended)
        } finally { opened.close() }

        // قواعد البيانات: المعرّفات والحالات والتواريخ والعلاقات حرفياً
        assertEquals(2L, b.scalar("SELECT COUNT(*) FROM batch"))
        assertEquals("b-1|COMPLETED|1700000000123|HOTSPOT|p1|5", b.rows("batch")[0])
        assertEquals(1700000099999L, b.scalar("SELECT updated_at FROM batch WHERE batch_id='b-2'"))
        assertEquals("secret-1", b.c().query("SELECT password FROM batch_item WHERE batch_id='b-1' AND seq=1").use { it.moveToFirst(); it.getString(0) })
        assertEquals(500L, b.scalar("SELECT archive_id FROM hotspot_archive")); assertEquals(1600000000000L, b.scalar("SELECT archived_at FROM hotspot_archive"))
        assertEquals(listOf("77|cmd|1|PENDING", "78|cmd2|2|NEEDS_REVIEW"), b.rows("offline_command"))
        assertEquals(0L, b.c().query("PRAGMA foreign_key_check").use { if (it.moveToFirst()) 1L else 0L })
        assertEquals(1L, b.scalar("PRAGMA foreign_keys"))
        assertEquals(1L, b.scalar("SELECT COUNT(*) FROM sqlite_master WHERE type='index' AND name='idx_batch_status'"))
        assertEquals(1L, b.cache.writableDatabase.query("SELECT COUNT(*) FROM um_backups").use { it.moveToFirst(); it.getLong(0) })
        // التفضيلات بأنواعها
        assertEquals("DARK", b.prefsMap.getValue("mgtik_app_prefs")["theme"]); assertTrue(b.prefsMap.getValue("mgtik_app_prefs")["big"] is Long); assertTrue(b.prefsMap.getValue("mgtik_app_prefs")["f"] is Float)
        assertEquals(setOf("x", "y"), b.prefsMap.getValue("mgtik_app_prefs")["tags"]); assertEquals(7, b.prefsMap.getValue("cleanup_schedules")["every"])
        // الملفات (اسم عربي) وUser Manager مُعاد تشفيرها بمفتاح B
        assertArrayEquals(ByteArray(5000) { it.toByte() }, File(b.files.getValue("template_assets"), "قالب/خلفية 1.png").readBytes())
        assertEquals("{\"a\":1}", File(b.files.getValue("template_definitions"), "t.json").readText())
        val plainOnB = File(base, "um-on-b.bin"); b.vault.openToFile("umb-1", plainOnB)
        assertArrayEquals(File(base, "um-plain.bin").readBytes(), plainOnB.readBytes())
        assertEquals("id=umb-1\nsha=x\n", File(b.umRoot, "umb-1.meta").readText())
        // نسخ الحماية أُنشئت
        assertTrue(b.local.list().any { it.kind == BackupKind.SAFETY_BEFORE_RESTORE })
    }

    @Test fun wrongPasswordAndTamperingNeverReachRestore() = runBlocking {
        seedA(); val info = transferToB(backupFromA())
        try { b.portable.open(info, "nope-nope-nope".toCharArray()); fail() } catch (e: WrongPasswordException) {}
        val bytes = info.file.readBytes(); bytes[bytes.size / 2] = (bytes[bytes.size / 2].toInt() xor 0x20).toByte(); info.file.writeBytes(bytes)
        try { b.portable.open(info, pw.copyOf()); fail() } catch (e: CorruptArchiveException) {}
        assertEquals("B untouched", 0L, b.scalar("SELECT COUNT(*) FROM batch"))
    }

    @Test fun differentAccountIsBlockedUntilExplicitlyConfirmed() = runBlocking {
        seedA(); val info = backupFromA()
        val other = Device("C", 21, uid = "acct-OTHER")
        try {
            val opened = other.portable.open(other.portable.importFile(info.file), pw.copyOf())
            try {
                assertFalse(other.restore.plan(opened, PortableRestoreRequest(all)).canRestore)
                val ok = other.restore.plan(opened, PortableRestoreRequest(all, allowOtherAccount = true))
                assertTrue(ok.blockers.joinToString { it.en }, ok.canRestore)
                other.restore.execute(opened, ok, PortableRestoreRequest(all, allowOtherAccount = true, confirmQueueReplay = true))
                assertEquals("cache must belong to the current account after restore", "acct-OTHER", other.prefsMap.getValue("mgtik_app_prefs")["last_signed_in_uid"])
            } finally { opened.close() }
        } finally { other.close() }
        val signedOut = Device("D", 5, uid = null)
        try { val o = signedOut.portable.open(signedOut.portable.importFile(info.file), pw.copyOf()); try { assertFalse(signedOut.restore.plan(o, PortableRestoreRequest(all)).canRestore) } finally { o.close() } } finally { signedOut.close() }
    }

    @Test fun pendingQueueRequiresExplicitConfirmation() = runBlocking {
        seedA(); val opened = b.portable.open(transferToB(backupFromA()), pw.copyOf())
        try {
            val req = PortableRestoreRequest(all)
            val plan = b.restore.plan(opened, req)
            try { b.restore.execute(opened, plan, req); fail("queue replay must be confirmed") } catch (e: DbCenterException) { assertEquals(DbCenterException.Code.BLOCKED_BY_POLICY, e.code) }
            assertEquals(0L, b.scalar("SELECT COUNT(*) FROM offline_command"))
        } finally { opened.close() }
    }

    @Test fun selectiveRestoreTouchesOnlyTheChosenGroupsAndKeepsFkGroupsTogether() = runBlocking {
        seedA(); val opened = b.portable.open(transferToB(backupFromA()), pw.copyOf())
        b.c().execSQL("INSERT INTO offline_command (id, payload, created_at, state) VALUES (1, 'keep-me', 1, 'PENDING')")
        b.prefsMap["cleanup_schedules"] = mapOf("every" to 99)
        try {
            val req = PortableRestoreRequest(setOf(DataGroup.CORE_BATCHES))
            val plan = b.restore.plan(opened, req)
            assertTrue(plan.dbPlans.single().tables.map { it.table }.containsAll(listOf("batch", "batch_saga", "batch_item")))
            b.restore.execute(opened, plan, req)
        } finally { opened.close() }
        assertEquals(2L, b.scalar("SELECT COUNT(*) FROM batch")); assertEquals(2L, b.scalar("SELECT COUNT(*) FROM batch_item"))
        assertEquals("queue was not part of the selection", listOf("1|keep-me|1|PENDING"), b.rows("offline_command"))
        assertEquals("preferences were not part of the selection", 99, b.prefsMap.getValue("cleanup_schedules")["every"])
        assertEquals(0L, b.scalar("SELECT COUNT(*) FROM hotspot_archive"))
    }

    @Test fun failureMidwayRollsEverythingBack() = runBlocking {
        seedA(); val opened = b.portable.open(transferToB(backupFromA()), pw.copyOf())
        // حالة B قبل الاستعادة
        b.c().execSQL("INSERT INTO batch VALUES ('mine', 'COMPLETED', 5, 'X', 'p', 1)"); b.c().execSQL("INSERT INTO hotspot_archive (archive_id, router_key, router_row_id, archived_at, password, user_json) VALUES (9, 'k', 'r', 1, 'p', '{}')")
        File(b.files.getValue("template_assets"), "old.txt").apply { parentFile!!.mkdirs() }.writeText("old")
        b.prefsMap["mgtik_app_prefs"] = mapOf("theme" to "LIGHT"); b.prefsMap["cleanup_schedules"] = mapOf("every" to 1)
        val dbBefore = b.rows("batch") + b.rows("hotspot_archive")
        b.failPrefsOn = "cleanup_schedules"            // يفشل بعد تبديل المجلدات وتطبيق prefs الأولى
        try {
            val req = PortableRestoreRequest(all, confirmQueueReplay = true)
            val plan = b.restore.plan(opened, req)
            try { b.restore.execute(opened, plan, req); fail("must fail") } catch (e: DbCenterException) { assertEquals(DbCenterException.Code.ROLLED_BACK, e.code); assertTrue(e.message!!, e.message!!.contains("rolled back")) }
        } finally { opened.close(); b.failPrefsOn = null }
        assertEquals(dbBefore, b.rows("batch") + b.rows("hotspot_archive"))
        assertEquals("old", File(b.files.getValue("template_assets"), "old.txt").readText()); assertFalse(File(b.files.getValue("template_assets"), "قالب").exists())
        assertEquals("LIGHT", b.prefsMap.getValue("mgtik_app_prefs")["theme"]); assertEquals(1, b.prefsMap.getValue("cleanup_schedules")["every"])
        assertFalse("UM backups added during the failed run were removed", b.vault.exists("umb-1"))
    }

    @Test fun incompatibleSecondDatabaseBlocksBeforeAnyChange() = runBlocking {
        seedA(); val opened = b.portable.open(transferToB(backupFromA()), pw.copyOf())
        b.c().execSQL("INSERT INTO batch VALUES ('mine', 'COMPLETED', 5, 'X', 'p', 1)")
        b.cache.writableDatabase.execSQL("DROP TABLE um_backups"); b.cache.writableDatabase.execSQL("CREATE TABLE um_backups (id TEXT PRIMARY KEY NOT NULL, created_at INTEGER, extra TEXT)")  // CACHE يصبح غير متوافق
        val before = b.rows("batch")
        try {
            val req = PortableRestoreRequest(all, confirmQueueReplay = true)
            val plan = b.restore.plan(opened, req)
            assertFalse("incompatible cache schema is a blocker", plan.canRestore)
        } finally { opened.close() }
        assertEquals(before, b.rows("batch"))
    }

    @Test fun portableArchiveContainsNoPlaintextOfSecretsOrNames() = runBlocking {
        seedA(); val info = backupFromA()
        val raw = String(info.file.readBytes(), Charsets.ISO_8859_1)
        listOf("secret-0", "arch-pw", "hotspot_archive", "PENDING", "خلفية").forEach { assertFalse("$it must not appear in the encrypted file", raw.contains(it)) }
    }

    @Test fun importRejectsFilesThatAreNotBackups() {
        val junk = File(base, "junk.mgpb").apply { writeText("not a backup at all") }
        try { b.portable.importFile(junk); fail() } catch (e: CorruptArchiveException) {}
    }
}
