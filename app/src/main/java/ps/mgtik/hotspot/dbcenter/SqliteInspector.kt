package ps.mgtik.hotspot.dbcenter

import android.database.Cursor
import androidx.sqlite.db.SupportSQLiteDatabase
import java.io.File

/**
 * قراءة بنية وأحجام قواعد SQLite الحية. كل الاستعلامات للقراءة فقط وخفيفة:
 *  - الحجم الفعلي لكل جدول عبر dbstat إن كانت متاحة في SQLite الجهاز (ليست مضمونة على أندرويد)،
 *    وإلا تقدير بأخذ عينة (≤ [SAMPLE_ROWS] صفاً) وضربها بعدد الصفوف؛ ويُعلَّم [TableStat.sizeExact] = false.
 *  - لا نمسح الجدول كله لتقدير الحجم (أجهزة محدودة الموارد).
 */
class SqliteInspector {

    fun quote(identifier: String): String = "\"" + identifier.replace("\"", "\"\"") + "\""

    /** الجداول المعرّفة من المستخدم (بدون جداول SQLite/Room/android الداخلية). */
    fun userTables(db: SupportSQLiteDatabase): List<String> = db.query(
        "SELECT name FROM sqlite_master WHERE type = 'table' AND name NOT LIKE 'sqlite_%' AND name NOT IN ('android_metadata','room_master_table','room_table_modification_log') ORDER BY name"
    ).useAll { it.getString(0) }

    fun columns(db: SupportSQLiteDatabase, table: String): List<String> =
        db.query("PRAGMA table_info(${quote(table)})").useAll { it.getString(it.getColumnIndexOrThrow("name")) }

    fun tableExists(db: SupportSQLiteDatabase, table: String): Boolean =
        db.query("SELECT 1 FROM sqlite_master WHERE type='table' AND name = ?", arrayOf(table)).use { it.moveToFirst() }

    fun count(db: SupportSQLiteDatabase, table: String): Long =
        db.query("SELECT COUNT(*) FROM ${quote(table)}").use { if (it.moveToFirst()) it.getLong(0) else 0L }

    fun pragmaLong(db: SupportSQLiteDatabase, name: String): Long =
        db.query("PRAGMA $name").use { if (it.moveToFirst()) it.getLong(0) else 0L }

    fun pragmaString(db: SupportSQLiteDatabase, name: String): String =
        db.query("PRAGMA $name").use { if (it.moveToFirst()) it.getString(0) else "" }

    /** هوية مخطط Room (تتغير مع أي تغيير بنيوي): أساس فحص توافق الاستعادة. */
    fun identityHash(db: SupportSQLiteDatabase): String? =
        if (!tableExists(db, "room_master_table")) null
        else db.query("SELECT identity_hash FROM room_master_table WHERE id = 42").use { if (it.moveToFirst()) it.getString(0) else null }

    /** كل خطأ FK (المفتاح الأجنبي) الحالي: [table, rowid, parent, fkIndex]. للقراءة فقط. */
    fun foreignKeyViolations(db: SupportSQLiteDatabase, limit: Int = 1000): List<ForeignKeyViolation> =
        db.query("PRAGMA foreign_key_check").useAll {
            ForeignKeyViolation(it.getString(0), if (it.isNull(1)) null else it.getLong(1), it.getString(2))
        }.take(limit)

    /** فحص سريع (quick_check) أو كامل (integrity_check). يُرجع [] إن كانت القاعدة سليمة. */
    fun integrityProblems(db: SupportSQLiteDatabase, full: Boolean, max: Int = 20): List<String> {
        val rows = db.query("PRAGMA ${if (full) "integrity_check" else "quick_check"}($max)").useAll { it.getString(0) }
        return if (rows.size == 1 && rows[0].equals("ok", ignoreCase = true)) emptyList() else rows
    }

    /** أعمدة FK بلا فهرس يبدأ بها (فرصة تحسين حقيقية: حذف الأب يمسح جدول الابن). */
    fun unindexedForeignKeys(db: SupportSQLiteDatabase, table: String): List<String> {
        val fkCols = db.query("PRAGMA foreign_key_list(${quote(table)})").useAll { it.getString(it.getColumnIndexOrThrow("from")) }.distinct()
        if (fkCols.isEmpty()) return emptyList()
        val pkCols = db.query("PRAGMA table_info(${quote(table)})").useAll {
            it.getString(it.getColumnIndexOrThrow("name")) to it.getInt(it.getColumnIndexOrThrow("pk"))
        }.filter { it.second == 1 }.map { it.first }
        val leading = HashSet<String>()
        db.query("PRAGMA index_list(${quote(table)})").useAll { it.getString(it.getColumnIndexOrThrow("name")) }.forEach { idx ->
            db.query("PRAGMA index_info(${quote(idx)})").use { c ->
                while (c.moveToNext()) { if (c.getInt(c.getColumnIndexOrThrow("seqno")) == 0) leading += c.getString(c.getColumnIndexOrThrow("name")) }
            }
        }
        // PK مفرد على العمود نفسه يكفي كفهرس (rowid alias أو PK index)
        return fkCols.filter { it !in leading && !(pkCols.size == 1 && pkCols[0] == it) }
    }

    /** تحقق قبل استخدام قاعدة تنظيف: الجدول وكل الأعمدة المذكورة موجودة فعلاً. يُرجع سبب الفشل أو null. */
    fun verifyRule(db: SupportSQLiteDatabase, rule: CleanupRule): String? {
        if (!tableExists(db, rule.table)) return "table ${rule.table} missing"
        val cols = columns(db, rule.table).toSet()
        val needed = HashSet<String>().apply {
            add(rule.column); addAll(rule.sampleColumns)
            guardColumns(rule.guardSql).forEach { add(it) }
        }
        val missing = needed - cols
        return if (missing.isEmpty()) null else "columns missing in ${rule.table}: ${missing.joinToString()}"
    }

    // ───── الأحجام ─────

    fun dbStat(db: SupportSQLiteDatabase, id: DbId, file: File): DbStat {
        val pageSize = pragmaLong(db, "page_size").toInt()
        val pageCount = pragmaLong(db, "page_count")
        val free = pragmaLong(db, "freelist_count")
        val wal = File(file.path + "-wal").takeIf { it.isFile }?.length() ?: 0L
        val tables = tableStats(db, id, pageSize)
        return DbStat(id, file.length(), wal, pageSize, pageCount, free, pragmaLong(db, "user_version").toInt(), pragmaString(db, "journal_mode"), tables)
    }

    private fun tableStats(db: SupportSQLiteDatabase, id: DbId, pageSize: Int): List<TableStat> {
        val names = userTables(db)
        val dbstat = dbstatSizes(db)           // null إن لم تتوفر
        return names.map { name ->
            val rows = count(db, name)
            val (bytes, exact, idx) = if (dbstat != null) {
                val own = dbstat.tableBytes[name] ?: 0L
                Triple(own, true, dbstat.indexBytesByTable[name] ?: 0L)
            } else Triple(estimateBytes(db, name, rows), false, 0L)
            TableStat(id, name, rows, bytes, exact, idx, TableCatalog.profile(id, name) != null)
        }.sortedByDescending { it.bytes + it.indexBytes }
    }

    private class DbstatResult(val tableBytes: Map<String, Long>, val indexBytesByTable: Map<String, Long>)

    private fun dbstatSizes(db: SupportSQLiteDatabase): DbstatResult? = try {
        val owner = HashMap<String, String>() // index -> table
        db.query("SELECT name, tbl_name FROM sqlite_master WHERE type='index'").use { while (it.moveToNext()) owner[it.getString(0)] = it.getString(1) }
        val t = HashMap<String, Long>(); val ix = HashMap<String, Long>()
        db.query("SELECT name, SUM(pgsize) FROM dbstat GROUP BY name").use { c ->
            while (c.moveToNext()) {
                val n = c.getString(0); val sz = c.getLong(1)
                val parent = owner[n]
                if (parent != null) ix[parent] = (ix[parent] ?: 0L) + sz else t[n] = (t[n] ?: 0L) + sz
            }
        }
        DbstatResult(t, ix)
    } catch (e: Exception) { null }

    /** تقدير: متوسط حجم الصف من عينة ثابتة × عدد الصفوف. حد أدنى صفحة واحدة إن وُجدت صفوف. */
    private fun estimateBytes(db: SupportSQLiteDatabase, table: String, rows: Long): Long {
        if (rows == 0L) return 0L
        val cols = columns(db, table)
        if (cols.isEmpty()) return 0L
        val expr = cols.joinToString(" + ") { "COALESCE(LENGTH(CAST(${quote(it)} AS BLOB)), 0) + 1" }
        val avg = db.query("SELECT AVG(sz) FROM (SELECT ($expr) AS sz FROM ${quote(table)} LIMIT $SAMPLE_ROWS)").use { if (it.moveToFirst()) it.getDouble(0) else 0.0 }
        return (avg * rows).toLong()
    }

    data class ForeignKeyViolation(val table: String, val rowId: Long?, val parent: String)

    companion object {
        const val SAMPLE_ROWS = 200

        private val GUARD_COLUMN = Regex("[A-Za-z_][A-Za-z0-9_]*")
        private val SQL_WORDS = setOf("AND", "OR", "NOT", "IN", "IS", "NULL", "LIKE", "GLOB", "BETWEEN")

        /** يستخرج أسماء الأعمدة من شرط حارس ثابت (خارج النصوص المقتبسة والأرقام). */
        fun guardColumns(guard: String?): Set<String> {
            if (guard == null) return emptySet()
            val noStrings = guard.replace(Regex("'[^']*'"), " ").replace(Regex("\\([^)]*\\)")) { m -> m.value.replace(',', ' ') }
            return GUARD_COLUMN.findAll(noStrings).map { it.value }.filter { it.uppercase() !in SQL_WORDS && !it.all { ch -> ch.isDigit() } }.toSet()
        }
    }
}

internal inline fun <T> Cursor.useAll(map: (Cursor) -> T): List<T> = use { c ->
    val out = ArrayList<T>()
    while (c.moveToNext()) out += map(c)
    out
}
