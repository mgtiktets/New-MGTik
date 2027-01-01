package ps.mgtik.hotspot.dbcenter

import android.database.sqlite.SQLiteDatabase
import kotlinx.coroutines.yield
import java.io.File

/** مصدر استعادة لقاعدة واحدة: ملف SQLite عادي (لقطة) + وصفه. يأتي من نسخة محلية مفكوكة أو من أرشيف محمول مفكوك. */
internal class SnapshotSource(
    val db: DbId, val plain: File, val rowsByTable: Map<String, Long>, val identityHash: String?,
    val schemaVersion: Int, val isFull: Boolean
)

/** خطة استعادة قاعدة واحدة (بلا تنفيذ). */
data class DbRestorePlan(
    val db: DbId, val tables: List<RestoreTableImpact>, val blockers: List<LText>, val warnings: List<LText>
) {
    val canRestore: Boolean get() = blockers.isEmpty() && tables.any { it.schemaCompatible }
}

/**
 * الاستعادة الآمنة. لا نغلق القاعدة الحية ولا نستبدل ملفها (singletons Room مشتركة): الاستعادة **معاملة ذرّية واحدة** على الاتصال الحي.
 *
 *  1. planFor يقارن مخطط اللقطة بالحي ويحسب الأثر لكل جدول؛ لا يغيّر شيئاً.
 *  2. applyAtomic داخل معاملة: تعطيل FK مؤقتاً ← حذف الجداول واستبدالها ← فحص FK شامل مقارَن بما قبل ← مطابقة الأعداد ← COMMIT.
 *     أي فشل ⇒ ROLLBACK كامل. ثم إعادة تفعيل FK وفحص quick_check.
 *  - الجداول المرتبطة بمفاتيح أجنبية تُستعاد معاً (مكوّن متصل في رسم FK) كي لا تنشأ صفوف يتيمة أو تُحذف أبناء بالـ CASCADE.
 *  - الاستعادة الكاملة تتطلب تطابق هوية مخطط Room (identity_hash)؛ الاختلاف ⇒ رفض صريح (انظر [SchemaUpgrader]).
 *  - [plan]/[execute] للنسخ المحلية؛ الأرشيف المحمول يستعمل planFor/applyAtomic مباشرة ويدير نسخة الحماية والتراجع الشامل بنفسه.
 */
class LocalRestoreEngine(
    private val dbs: ManagedDatabases,
    private val inspector: SqliteInspector,
    private val backups: LocalBackupEngine,
    private val clock: () -> Long = { System.currentTimeMillis() }
) {
    private class FkGraph(val edges: Map<String, Set<String>>) {
        fun component(seed: Collection<String>, allowed: Set<String>): Set<String> {
            val out = LinkedHashSet<String>(); val q = ArrayDeque(seed)
            while (q.isNotEmpty()) { val t = q.removeFirst(); if (t in allowed && out.add(t)) edges[t]?.forEach { q.add(it) } }
            return out
        }
    }

    private fun fkGraph(db: androidx.sqlite.db.SupportSQLiteDatabase, tables: List<String>): FkGraph {
        val e = HashMap<String, MutableSet<String>>()
        for (t in tables) db.query("PRAGMA foreign_key_list(${inspector.quote(t)})").useAll { it.getString(it.getColumnIndexOrThrow("table")) }.forEach { parent ->
            e.getOrPut(t) { LinkedHashSet() } += parent; e.getOrPut(parent) { LinkedHashSet() } += t   // غير موجّه: الأب والابن معاً
        }
        return FkGraph(e)
    }

    private fun readTables(d: SQLiteDatabase): Map<String, List<String>> {
        val names = d.rawQuery("SELECT name FROM sqlite_master WHERE type='table' AND name NOT LIKE 'sqlite_%' AND name NOT IN ('android_metadata')", null).useAll { it.getString(0) }
        return names.associateWith { n -> d.rawQuery("PRAGMA table_info(${inspector.quote(n)})", null).useAll { it.getString(it.getColumnIndexOrThrow("name")) } }
    }

    // ───── خطة لقطة ─────

    internal fun planFor(src: SnapshotSource, requested: List<String>? = null, upgraders: SchemaUpgraders = SchemaUpgraders.ADDITIVE): DbRestorePlan {
        val blockers = ArrayList<LText>(); val warnings = ArrayList<LText>()
        val managed = dbs[src.db]; val live = managed.db
        val bk = SQLiteDatabase.openDatabase(src.plain.absolutePath, null, SQLiteDatabase.OPEN_READONLY)
        try {
            val bkTables = readTables(bk).filterKeys { it != "room_master_table" }
            val liveNames = inspector.userTables(live)
            val liveCols = liveNames.associateWith { inspector.columns(live, it) }

            val seed = (requested ?: src.rowsByTable.keys.toList()).filter { it in bkTables }
            val graph = fkGraph(live, liveNames)
            val component = graph.component(seed, liveNames.toSet())
            val closure = component.filter { it in bkTables }.toSet()
            val missing = component - bkTables.keys
            if (missing.isNotEmpty()) blockers += LText("جداول مرتبطة بمفاتيح أجنبية غير موجودة في هذه النسخة: ${missing.joinToString()}. الاستعادة الجزئية ستترك صفوفاً يتيمة؛ استخدم نسخة تحويها.", "FK-related tables are missing from this backup: ${missing.joinToString()}. A partial restore would leave orphan rows; use a backup that contains them.")
            if (requested != null) (closure - seed.toSet()).takeIf { it.isNotEmpty() }?.let {
                warnings += LText("أُضيفت جداول مرتبطة بمفاتيح أجنبية لضمان الاتساق: ${it.joinToString()}", "Added FK-related tables to keep data consistent: ${it.joinToString()}")
            }
            val full = closure.size == bkTables.size && src.isFull
            val liveId = inspector.identityHash(live)
            val liveVersion = inspector.pragmaLong(live, "user_version").toInt()
            val schemaSame = src.identityHash == null || liveId == null || src.identityHash == liveId
            if (!schemaSame) {
                if (upgraders.canUpgrade(src.db, src.schemaVersion, liveVersion)) warnings += LText("مخطط النسخة (v${src.schemaVersion}) أقدم وسيُرقّى إلى v$liveVersion قبل التطبيق.", "Backup schema (v${src.schemaVersion}) is older and will be upgraded to v$liveVersion before applying.")
                else if (full) blockers += LText("مخطط ${src.db.fileName} في النسخة (v${src.schemaVersion}) يختلف عن مخطط التطبيق الحالي (v$liveVersion) ولا يوجد مُرقٍّ مسجَّل لهذا الانتقال؛ الاستعادة الكاملة مرفوضة.", "Schema of ${src.db.fileName} in the backup (v${src.schemaVersion}) differs from the app (v$liveVersion) and no upgrader is registered for this step; full restore is refused.")
            }
            val impacts = closure.map { t ->
                val compat = t in liveCols && liveCols[t] == bkTables[t]
                RestoreTableImpact(
                    t, if (t in liveCols) inspector.count(live, t) else 0L, src.rowsByTable[t] ?: 0L, compat,
                    if (compat) null else LText("أعمدة الجدول تختلف عن المخطط الحالي.", "Table columns differ from the current schema.")
                )
            }
            if (impacts.any { !it.schemaCompatible }) blockers += LText("جداول غير متوافقة: ${impacts.filter { !it.schemaCompatible }.joinToString { it.table }}.", "Incompatible tables: ${impacts.filter { !it.schemaCompatible }.joinToString { it.table }}.")
            impacts.filter { it.schemaCompatible && it.backupRows < it.currentRows }.forEach {
                warnings += LText("${it.table}: ستفقد ${it.currentRows - it.backupRows} صفاً أحدث من النسخة.", "${it.table}: ${it.currentRows - it.backupRows} rows newer than the backup will be replaced.")
            }
            return DbRestorePlan(src.db, impacts, blockers, warnings)
        } finally { bk.close() }
    }

    // ───── تطبيق ذرّي ─────

    internal class Applied(val rows: Long, val foreignKeysOk: Boolean)

    /** يطبّق [tables] من [plain] على القاعدة الحية بمعاملة واحدة، متحققاً من أعداد الصفوف [expected] ومن FK. لا ينشئ نسخة حماية (مسؤولية المستدعي). */
    internal suspend fun applyAtomic(db: DbId, plain: File, tables: List<String>, expected: Map<String, Long>, report: (DbProgress) -> Unit = {}): Applied {
        val managed = dbs[db]; val live = managed.db
        val priorFk = inspector.pragmaLong(live, "foreign_keys")
        var attached = false; var rows = 0L
        try {
            live.execSQL("ATTACH DATABASE '${plain.absolutePath.replace("'", "''")}' AS rbk"); attached = true
            if (priorFk == 1L) live.execSQL("PRAGMA foreign_keys = OFF")
            live.beginTransaction()
            try {
                val baseline = live.query("PRAGMA foreign_key_check").useAll { 1 }.size
                var done = 0L
                for (t in tables) {
                    val q = inspector.quote(t)
                    val cols = inspector.columns(live, t).joinToString(", ") { inspector.quote(it) }
                    live.execSQL("DELETE FROM main.$q")
                    live.execSQL("INSERT INTO main.$q ($cols) SELECT $cols FROM rbk.$q")
                    val now = inspector.count(live, t); val exp = expected[t] ?: 0L
                    if (now != exp) throw DbCenterException(DbCenterException.Code.ROLLED_BACK, "row count mismatch in $t after restore: expected=$exp actual=$now")
                    rows += now
                    report(DbProgress("restore:$t", ++done, tables.size.toLong(), db))
                }
                // فحص شامل (لا لكل جدول): الأبناء اليتامى لجدول مُستعاد لا يظهرون إلا في فحص الجداول التي تشير إليه.
                val after = live.query("PRAGMA foreign_key_check").useAll { 1 }.size
                if (after > baseline) throw DbCenterException(DbCenterException.Code.ROLLED_BACK, "restore would create ${after - baseline} foreign key violations; nothing was changed")
                live.setTransactionSuccessful()
            } finally { live.endTransaction() }
        } catch (e: DbCenterException) { throw e }
        catch (e: Exception) { throw DbCenterException(DbCenterException.Code.ROLLED_BACK, "restore failed and was rolled back: ${e.message}", e) }
        finally {
            if (priorFk == 1L) runCatching { live.execSQL("PRAGMA foreign_keys = ON") }
            if (attached) runCatching { live.execSQL("DETACH DATABASE rbk") }
        }
        managed.notifyRawWrite()
        yield()
        val problems = inspector.integrityProblems(live, full = false)
        if (problems.isNotEmpty()) throw DbCenterException(DbCenterException.Code.INTEGRITY_FAILED, "post-restore quick_check failed: ${problems.joinToString()}")
        val fkBad = live.query("PRAGMA foreign_key_check").useAll { 1 }.size
        return Applied(rows, fkBad == 0)
    }

    // ───── النسخ المحلية (Keystore): واجهة قائمة ─────

    fun plan(backupId: String, requested: List<String>? = null): RestorePlan {
        val rec = backups.get(backupId) ?: throw DbCenterException(DbCenterException.Code.BACKUP_NOT_FOUND, "backup $backupId not found")
        val blockers = ArrayList<LText>(); val warnings = ArrayList<LText>()
        when (rec.health) {
            BackupHealth.CORRUPT -> blockers += LText("النسخة تالفة ولا يمكن استعادتها.", "This backup is corrupt and cannot be restored.")
            BackupHealth.MISSING_FILE -> blockers += LText("ملف النسخة مفقود.", "The backup file is missing.")
            else -> {}
        }
        if (blockers.isNotEmpty()) return RestorePlan(rec, emptyList(), blockers, warnings)
        val plain = backups.openPlain(rec)
        try {
            val p = planFor(SnapshotSource(rec.db, plain, rec.rowsByTable, rec.identityHash, rec.schemaVersion, rec.isFull), requested)
            if (!rec.db.rebuildable) warnings += LText("بيانات دائمة: ستُنشأ نسخة حماية تلقائية من الحالة الحالية قبل التنفيذ.", "Permanent data: a safety backup of the current state is created automatically first.")
            if (backups.freeBytes() < dbs[rec.db].file.length() * 2 + 8L * 1024 * 1024) blockers += LText("المساحة الحرة لا تكفي لنسخة الحماية.", "Not enough free space for the safety backup.")
            return RestorePlan(rec, p.tables, p.blockers + blockers, p.warnings + warnings)
        } finally { backups.shred(plain) }
    }

    suspend fun execute(plan: RestorePlan, report: (DbProgress) -> Unit = {}): RestoreResult {
        if (!plan.canRestore) throw DbCenterException(DbCenterException.Code.BLOCKED_BY_POLICY, plan.blockers.firstOrNull()?.en ?: "restore plan is not executable")
        val started = clock()
        val rec = plan.backup
        val tables = plan.tables.filter { it.schemaCompatible }.map { it.table }

        report(DbProgress("safety-backup", db = rec.db))
        val safety = try { backups.create(rec.db, BackupKind.SAFETY_BEFORE_RESTORE, tables, note = "before restore of ${rec.id}") }
        catch (e: Exception) { throw DbCenterException(DbCenterException.Code.BLOCKED_BY_POLICY, "safety backup failed, restore cancelled: ${e.message}", e) }

        val plain = backups.openPlain(rec)
        try {
            val applied = try { applyAtomic(rec.db, plain, tables, rec.rowsByTable, report) }
            catch (e: DbCenterException) { if (e.code == DbCenterException.Code.INTEGRITY_FAILED) throw DbCenterException(e.code, "${e.message} — safety backup ${safety.id} is available", e) else throw e }
            return RestoreResult(rec.db, tables, applied.rows, safety.id, integrityOk = true, foreignKeysOk = applied.foreignKeysOk, durationMs = clock() - started)
        } finally { backups.shred(plain) }
    }
}

/**
 * آلية ترقية مخطط مدروسة: عند اختلاف مخطط النسخة (أقدم) عن الحالي يمكن تسجيل [Upgrader] لكل انتقال (قاعدة، من إصدار، إلى إصدار) يحوّل
 * ملف اللقطة (SQLite) قبل التطبيق. لا مُرقّيات مسجَّلة حالياً: الاستعادة تتطلب تطابق هوية المخطط، والباقي يُرفض بوضوح.
 */
fun interface Upgrader { fun upgrade(snapshot: File) }

class SchemaUpgraders(private val steps: Map<Triple<DbId, Int, Int>, Upgrader> = emptyMap()) {
    fun canUpgrade(db: DbId, from: Int, to: Int): Boolean = from < to && steps.containsKey(Triple(db, from, to))
    fun upgrade(db: DbId, from: Int, to: Int, snapshot: File) { steps.getValue(Triple(db, from, to)).upgrade(snapshot) }
    companion object {
        val NONE = SchemaUpgraders()

        /**
         * انتقالات أضافت جداول جديدة فقط: الاستعادة تنسخ جداول النسخة وحدها، فلا تحتاج اللقطة أي تعديل
         * وتبقى الجداول الأحدث كما هي. لا يُسجَّل هنا انتقال يغيّر جدولاً قائماً.
         */
        val ADDITIVE = SchemaUpgraders((3..8).associate { from -> Triple(DbId.CORE, from, 9) to Upgrader { } })
    }
}
