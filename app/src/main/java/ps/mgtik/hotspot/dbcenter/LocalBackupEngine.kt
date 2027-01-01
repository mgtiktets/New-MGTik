package ps.mgtik.hotspot.dbcenter

import android.database.sqlite.SQLiteDatabase
import kotlinx.coroutines.yield
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import ps.mgtik.hotspot.domain.dbbackup.BackupVault
import java.io.File
import java.util.UUID

/**
 * النسخ الاحتياطي المحلي لقواعد Room (مختلف وظيفياً عن التصدير: النسخة قابلة للاستعادة حرفياً، والتصدير للقراءة/النقل).
 *
 * آلية اللقطة (تعمل على SQLite 3.22 في API 28 ولا تحتاج VACUUM INTO):
 *  1. اتصال مستقل بملف مؤقت جديد، و`ATTACH` للقاعدة الحية كـ src.
 *  2. معاملة قراءة واحدة على src ⇒ لقطة متسقة (WAL: لا تحجب كتابة التطبيق؛ غير WAL: تحجبها لثوانٍ قليلة فقط).
 *  3. نسخ DDL الجداول ثم البيانات ثم الفهارس، ونسخ room_master_table (هوية المخطط) وuser_version.
 *  4. فحص quick_check ومطابقة عدد الصفوف مع ما قُرئ داخل المعاملة نفسها.
 *  5. تشفير الملف (AES-GCM مقاطع، مفتاح Keystore) عبر [BackupVault] وتحقق مستقل من البصمة، ثم تصفير الملف الصريح.
 * لا إغلاق للقاعدة الحية ولا لمس لملفها.
 */
class LocalBackupEngine(
    private val dbs: ManagedDatabases,
    private val inspector: SqliteInspector,
    private val vault: BackupVault,
    private val manifestDir: File,
    private val appVersion: String,
    private val clock: () -> Long = { System.currentTimeMillis() }
) {
    @Serializable
    private data class Manifest(
        val id: String, val db: String, val kind: String, val createdAt: Long, val tables: List<String>, val rows: Map<String, Long>,
        val sizeBytes: Long, val plainBytes: Long, val sha256: String, val schemaVersion: Int, val identityHash: String? = null,
        val appVersion: String, val health: String, val verifiedAt: Long? = null, val note: String? = null
    )

    private val json = Json { ignoreUnknownKeys = true }
    init { manifestDir.mkdirs() }

    private fun manifestFile(id: String) = File(manifestDir, "$id.json")

    private fun Manifest.toRecord(): LocalBackupRecord {
        val dbId = DbId.entries.firstOrNull { it.name == db }!!
        val stored = runCatching { BackupHealth.valueOf(health) }.getOrDefault(BackupHealth.UNVERIFIED)
        val h = if (!vault.exists(id)) BackupHealth.MISSING_FILE else stored
        return LocalBackupRecord(id, dbId, runCatching { BackupKind.valueOf(kind) }.getOrDefault(BackupKind.FULL), createdAt, tables, rows, sizeBytes, plainBytes, sha256, schemaVersion, identityHash, appVersion, h, verifiedAt, note)
    }

    private fun LocalBackupRecord.toManifest() = Manifest(id, db.name, kind.name, createdAt, tables, rowsByTable, sizeBytes, plainBytes, sha256, schemaVersion, identityHash, appVersion, health.name, verifiedAt, note)

    fun list(): List<LocalBackupRecord> = (manifestDir.listFiles { f -> f.name.endsWith(".json") } ?: emptyArray())
        .mapNotNull { f -> runCatching { json.decodeFromString<Manifest>(f.readText()).toRecord() }.getOrNull() }
        .sortedByDescending { it.createdAt }

    fun get(id: String): LocalBackupRecord? = manifestFile(id).takeIf { it.isFile }?.let { f -> runCatching { json.decodeFromString<Manifest>(f.readText()).toRecord() }.getOrNull() }

    private fun save(r: LocalBackupRecord) {
        val part = File(manifestDir, "${r.id}.json.part")
        part.writeText(json.encodeToString(r.toManifest()))
        if (!part.renameTo(manifestFile(r.id))) { manifestFile(r.id).writeText(part.readText()); part.delete() }
    }

    /** يُنشئ نسخة. [tables] فارغة = كل جداول القاعدة (FULL)؛ وإلا انتقائية (SELECTIVE ما لم يُحدد [kind] غير ذلك). */
    suspend fun create(db: DbId, kind: BackupKind, tables: List<String> = emptyList(), note: String? = null, report: (DbProgress) -> Unit = {}): LocalBackupRecord {
        val managed = dbs[db]
        val live = managed.db
        val all = inspector.userTables(live)
        val selected = if (tables.isEmpty()) all else tables.filter { it in all }.also {
            if (it.isEmpty()) throw DbCenterException(DbCenterException.Code.INVALID_REQUEST, "none of the requested tables exist in ${db.fileName}")
        }
        val effectiveKind = if (tables.isEmpty() || selected.size == all.size) (if (kind == BackupKind.SELECTIVE) BackupKind.FULL else kind) else (if (kind == BackupKind.FULL) BackupKind.SELECTIVE else kind)

        val need = managed.file.length() * 2 + MIN_FREE
        if (vault.freeBytes() < need) throw DbCenterException(DbCenterException.Code.NO_SPACE, "need ${need / 1024} KB free, have ${vault.freeBytes() / 1024} KB")

        val id = "${db.name.lowercase()}-${clock()}-${UUID.randomUUID().toString().take(6)}"
        val plain = vault.tempFile(id)
        try {
            val snap = snapshotTo(managed, selected, plain, report)
            report(DbProgress("encrypt", db = db))
            yield()
            val usedBefore = vault.usedBytes()
            val sealed = vault.seal(id, plain)
            val stored = (vault.usedBytes() - usedBefore).coerceAtLeast(0)
            val check = vault.verify(id)
            if (check.sha256 != sealed.sha256) {
                vault.delete(id)
                throw DbCenterException(DbCenterException.Code.VERIFY_FAILED, "stored backup digest differs from sealed digest")
            }
            val rec = LocalBackupRecord(id, db, effectiveKind, clock(), selected, snap.rows, stored, sealed.size, sealed.sha256,
                snap.userVersion, snap.identityHash, appVersion, BackupHealth.VERIFIED, clock(), note)
            save(rec)
            return rec
        } finally {
            vault.shred(plain)
        }
    }

    /** نتيجة لقطة قاعدة: أعداد الصفوف لكل جدول (بدون room_master_table) وإصدار المخطط وهوية Room. */
    internal class Snap(val rows: Map<String, Long>, val userVersion: Int, val identityHash: String?)

    private class Ddl(val type: String, val name: String, val table: String, val sql: String)

    /**
     * لقطة متسقة بمعاملة واحدة على الاتصال الحي نفسه (اتصال Room الأساسي): كتابة التطبيق تنتظر في طابور الاتصال (ثوانٍ قليلة على الأكثر)
     * بدل أن تفشل بـ SQLITE_BUSY كما لو فتحنا اتصالاً ثانياً بقفل كتابة. القراءة (WAL) لا تتوقف.
     * الوجهة تُجهَّز بمخططها أولاً باتصال منفصل ثم تُرفَق (ATTACH) فيُنسخ المحتوى بـ INSERT…SELECT داخل المعاملة.
     */
    internal suspend fun snapshotTo(managed: ManagedDb, tables: List<String>, dest: File, report: (DbProgress) -> Unit = {}): Snap {
        dest.parentFile?.mkdirs(); dest.delete()
        val live = managed.db
        val wanted = (tables + "room_master_table").toSet()
        val ddl = ArrayList<Ddl>()
        live.query("SELECT type, name, tbl_name, sql FROM sqlite_master WHERE sql IS NOT NULL AND name NOT LIKE 'sqlite_%'").use { c ->
            while (c.moveToNext()) ddl += Ddl(c.getString(0), c.getString(1), c.getString(2), c.getString(3))
        }
        val tableDdl = ddl.filter { it.type == "table" && it.name in wanted }
        val indexDdl = ddl.filter { it.type == "index" && it.table in wanted }

        SQLiteDatabase.openOrCreateDatabase(dest, null).use { d -> tableDdl.forEach { d.execSQL(it.sql) } }

        val counts = LinkedHashMap<String, Long>()
        live.execSQL("ATTACH DATABASE '${dest.absolutePath.replace("'", "''")}' AS bk")
        try {
            live.beginTransaction()
            try {
                var done = 0L
                for (t in tableDdl) {
                    val q = inspector.quote(t.name)
                    counts[t.name] = inspector.count(live, t.name)
                    live.execSQL("INSERT INTO bk.$q SELECT * FROM main.$q")
                    report(DbProgress("copy:${t.name}", ++done, tableDdl.size.toLong(), managed.id))
                }
                live.setTransactionSuccessful()
            } finally { live.endTransaction() }
        } finally {
            runCatching { live.execSQL("DETACH DATABASE bk") }
        }
        yield()
        val userVersion = inspector.pragmaLong(live, "user_version").toInt()
        val identity = inspector.identityHash(live)

        SQLiteDatabase.openDatabase(dest.absolutePath, null, SQLiteDatabase.OPEN_READWRITE).use { d ->
            indexDdl.forEach { runCatching { d.execSQL(it.sql) } }
            d.execSQL("PRAGMA user_version = $userVersion")
            val problems = d.rawQuery("PRAGMA quick_check(5)", null).useAll { it.getString(0) }
            if (!(problems.size == 1 && problems[0].equals("ok", true))) throw DbCenterException(DbCenterException.Code.VERIFY_FAILED, "snapshot failed quick_check: ${problems.joinToString()}")
            for ((t, n) in counts) {
                val m = longQuery(d, "SELECT COUNT(*) FROM ${inspector.quote(t)}")
                if (m != n) throw DbCenterException(DbCenterException.Code.VERIFY_FAILED, "row count mismatch in $t: source=$n snapshot=$m")
            }
        }
        counts.remove("room_master_table")
        return Snap(counts, userVersion, identity)
    }

    private fun longQuery(db: SQLiteDatabase, sql: String): Long = db.rawQuery(sql, null).use { if (it.moveToFirst()) it.getLong(0) else 0L }

    /** يتحقق من النسخة: المصادقة المشفّرة (كل المقاطع) + البصمة المخزنة + فتحها كقاعدة SQLite وفحصها. يحدّث حالتها في manifest. */
    fun verify(id: String): LocalBackupRecord {
        val rec = get(id) ?: throw DbCenterException(DbCenterException.Code.BACKUP_NOT_FOUND, "backup $id not found")
        if (!vault.exists(id)) { return rec }
        val tmp = vault.tempFile("verify-$id")
        var health = BackupHealth.VERIFIED
        try {
            val d = vault.openToFile(id, tmp)
            if (d.sha256 != rec.sha256) health = BackupHealth.CORRUPT
            else {
                val sdb = SQLiteDatabase.openDatabase(tmp.absolutePath, null, SQLiteDatabase.OPEN_READONLY)
                try {
                    val q = sdb.rawQuery("PRAGMA quick_check(5)", null).useAll { it.getString(0) }
                    if (!(q.size == 1 && q[0].equals("ok", true))) health = BackupHealth.CORRUPT
                } finally { sdb.close() }
            }
        } catch (e: ps.mgtik.hotspot.domain.dbbackup.DbBackupException) {
            health = BackupHealth.CORRUPT
        } catch (e: android.database.sqlite.SQLiteException) {
            health = BackupHealth.CORRUPT
        } finally { vault.shred(tmp) }
        val updated = rec.copy(health = health, verifiedAt = clock())
        save(updated)
        return updated
    }

    /** يفك النسخة إلى ملف مؤقت صريح (على المستدعي تصفيره) بعد التحقق من البصمة. */
    internal fun openPlain(rec: LocalBackupRecord): File {
        if (!vault.exists(rec.id)) throw DbCenterException(DbCenterException.Code.BACKUP_NOT_FOUND, "backup file missing for ${rec.id}")
        val tmp = vault.tempFile("restore-${rec.id}")
        try {
            val d = vault.openToFile(rec.id, tmp)
            if (d.sha256 != rec.sha256) { vault.shred(tmp); throw DbCenterException(DbCenterException.Code.BACKUP_CORRUPT, "backup digest mismatch") }
        } catch (e: ps.mgtik.hotspot.domain.dbbackup.DbBackupException) {
            vault.shred(tmp); throw DbCenterException(DbCenterException.Code.BACKUP_CORRUPT, e.message ?: "backup unreadable", e)
        }
        return tmp
    }

    internal fun shred(f: File) = vault.shred(f)

    fun delete(id: String, force: Boolean = false) {
        val rec = get(id)
        if (rec != null && !force && (rec.kind == BackupKind.SAFETY_BEFORE_RESTORE) && clock() - rec.createdAt < SAFETY_KEEP_MS)
            throw DbCenterException(DbCenterException.Code.BLOCKED_BY_POLICY, "safety backups are kept for 7 days")
        vault.delete(id)
        manifestFile(id).delete()
    }

    fun usedBytes(): Long = vault.usedBytes()
    fun freeBytes(): Long = vault.freeBytes()

    // ───── تصنيف وإدارة النسخ السابقة ─────
    data class Suggestion(val backup: LocalBackupRecord, val reason: LText)

    /** نسخ يُقترح حذفها: مكررة المحتوى (نفس البصمة)، أو زائدة عن عدد الاحتفاظ لكل قاعدة/نوع، أو تالفة/ملفها مفقود. لا حذف تلقائي. */
    fun suggestions(keepFull: Int = 5, keepSafety: Int = 3): List<Suggestion> {
        val all = list()
        val out = LinkedHashMap<String, Suggestion>()
        all.filter { it.health == BackupHealth.CORRUPT || it.health == BackupHealth.MISSING_FILE }.forEach {
            out[it.id] = Suggestion(it, LText("نسخة غير صالحة للاستعادة (${it.health}).", "Backup is not restorable (${it.health})."))
        }
        all.groupBy { it.db to it.sha256 }.values.filter { it.size > 1 }.forEach { g ->
            g.sortedByDescending { it.createdAt }.drop(1).forEach { out.putIfAbsent(it.id, Suggestion(it, LText("نسخة مطابقة تماماً لأحدث منها (نفس البصمة).", "Identical content to a newer backup (same digest)."))) }
        }
        val now = clock()
        all.filter { it.kind == BackupKind.FULL }.groupBy { it.db }.values.forEach { g ->
            g.sortedByDescending { it.createdAt }.drop(keepFull).forEach { out.putIfAbsent(it.id, Suggestion(it, LText("زائدة عن آخر $keepFull نسخ كاملة لهذه القاعدة.", "Beyond the latest $keepFull full backups of this database."))) }
        }
        all.filter { it.kind == BackupKind.SAFETY_BEFORE_RESTORE || it.kind == BackupKind.SAFETY_BEFORE_CLEANUP }.groupBy { it.db }.values.forEach { g ->
            g.sortedByDescending { it.createdAt }.drop(keepSafety).filter { now - it.createdAt >= SAFETY_KEEP_MS }
                .forEach { out.putIfAbsent(it.id, Suggestion(it, LText("نسخة أمان قديمة (أكثر من 7 أيام وخارج آخر $keepSafety).", "Old safety backup (over 7 days and outside the latest $keepSafety)."))) }
        }
        return out.values.toList()
    }

    fun lastVerifiedFull(db: DbId): LocalBackupRecord? = list().firstOrNull { it.db == db && it.isFull && it.health == BackupHealth.VERIFIED }

    private companion object { const val MIN_FREE = 8L * 1024 * 1024; const val SAFETY_KEEP_MS = 7L * 24 * 60 * 60 * 1000 }
}
