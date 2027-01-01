package ps.mgtik.hotspot.dbcenter

import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.yield
import java.io.BufferedWriter
import java.io.File
import java.io.OutputStreamWriter
import java.text.SimpleDateFormat
import java.util.Base64
import java.util.Date
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * التصدير: نسخة **للقراءة أو النقل** (JSON/CSV/SQL) وليست نسخة احتياطية قابلة للاستعادة داخل التطبيق (لا مصادقة ولا فحص مخطط).
 *  - الأعمدة الحساسة (كلمات المرور، أجسام الطلبات…) تُحذف من الناتج ما لم يطلب المستخدم تضمينها صراحة.
 *  - القراءة على صفحات صغيرة بحسب rowid ⇒ لا مؤشر طويل مفتوح ولا ذاكرة كبيرة، ويُتنازل للمعالج بين الصفحات.
 *  - CSV لعدة جداول يُغلَّف في ZIP (ملف لكل جدول)؛ JSON وSQL ملف واحد.
 */
class ExportEngine(
    private val dbs: ManagedDatabases,
    private val inspector: SqliteInspector,
    private val clock: () -> Long = { System.currentTimeMillis() }
) {
    private fun visibleColumns(db: SupportSQLiteDatabase, id: DbId, table: String, includeSensitive: Boolean): List<String> {
        val hidden = if (includeSensitive) emptySet() else (TableCatalog.profile(id, table)?.sensitiveColumns ?: emptyList()).toSet()
        return inspector.columns(db, table).filter { it !in hidden }
    }

    private fun sinceClause(id: DbId, table: String, since: Long?): Pair<String, Array<Any>>? {
        if (since == null) return null
        val p = TableCatalog.profile(id, table) ?: return null
        val col = p.timeColumn ?: return null
        val v = when (p.timeUnit) { TimeUnit.MILLIS -> since; TimeUnit.EPOCH_SECONDS -> since / 1000; TimeUnit.DAY_NUMBER -> since / 86_400_000L }
        return "${inspector.quote(col)} >= ?" to arrayOf<Any>(v)
    }

    fun preview(req: ExportRequest): ExportPreview {
        val managed = dbs[req.db]; val db = managed.db
        val existing = inspector.userTables(db)
        val tables = if (req.tables.isEmpty()) existing else req.tables.filter { it in existing }
        if (tables.isEmpty()) throw DbCenterException(DbCenterException.Code.INVALID_REQUEST, "no matching tables to export")
        val notes = ArrayList<LText>()
        val rows = LinkedHashMap<String, Long>()
        val sensitive = LinkedHashMap<String, List<String>>()
        val stat = inspector.dbStat(db, req.db, managed.file)
        var bytes = 0L
        for (t in tables) {
            val clause = sinceClause(req.db, t, req.sinceMillis)
            if (req.sinceMillis != null && clause == null) notes += LText("$t: لا عمود زمني معتمد، سيُصدَّر كاملاً.", "$t: no supported time column; exported in full.")
            val n = if (clause != null) db.query("SELECT COUNT(*) FROM ${inspector.quote(t)} WHERE ${clause.first}", clause.second).use { if (it.moveToFirst()) it.getLong(0) else 0L } else inspector.count(db, t)
            rows[t] = n
            TableCatalog.profile(req.db, t)?.sensitiveColumns?.takeIf { it.isNotEmpty() }?.let { sensitive[t] = it }
            stat.tables.firstOrNull { it.table == t }?.let { s -> if (s.rows > 0) bytes += (s.bytes / s.rows) * n * FORMAT_FACTOR(req.format) / 10 }
        }
        if (!req.includeSensitive && sensitive.isNotEmpty()) notes += LText("الأعمدة الحساسة ستُحذف من الناتج.", "Sensitive columns will be omitted from the output.")
        if (req.includeSensitive && sensitive.isNotEmpty()) notes += LText("تنبيه: الملف سيحوي بيانات حساسة بنص صريح.", "Warning: the file will contain sensitive data in plain text.")
        if (req.format != ExportFormat.SQL) notes += LText("هذا تصدير للقراءة/النقل وليس نسخة احتياطية قابلة للاستعادة.", "This is a read/transfer export, not a restorable backup.")
        return ExportPreview(req, rows, bytes, sensitive, fileName(req, tables), notes)
    }

    private fun FORMAT_FACTOR(f: ExportFormat): Int = when (f) { ExportFormat.JSON -> 15; ExportFormat.CSV -> 11; ExportFormat.SQL -> 14 }  // ×0.1 تقريبي

    private fun fileName(req: ExportRequest, tables: List<String>): String {
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date(clock()))
        val scope = if (req.tables.isEmpty()) "full" else if (tables.size == 1) tables[0] else "${tables.size}tables"
        val ext = if (req.format == ExportFormat.CSV && tables.size > 1) "zip" else req.format.ext
        return "mgtik_${req.db.name.lowercase()}_${scope}_$stamp.$ext"
    }

    suspend fun export(req: ExportRequest, outDir: File, report: (DbProgress) -> Unit = {}): ExportResult {
        val pv = preview(req)
        outDir.mkdirs()
        val out = File(outDir, pv.suggestedFileName)
        val part = File(outDir, pv.suggestedFileName + ".part")
        val db = dbs[req.db].db
        val tables = pv.rowsByTable.keys.toList()
        var total = 0L
        try {
            if (req.format == ExportFormat.CSV && tables.size > 1) {
                ZipOutputStream(part.outputStream().buffered()).use { zip ->
                    for (t in tables) {
                        zip.putNextEntry(ZipEntry("$t.csv"))
                        val w = BufferedWriter(OutputStreamWriter(zip, Charsets.UTF_8))
                        total += writeCsv(db, req, t, w, report); w.flush(); zip.closeEntry()
                    }
                }
            } else part.bufferedWriter(Charsets.UTF_8).use { w ->
                val n = when (req.format) {
                    ExportFormat.CSV -> writeCsv(db, req, tables[0], w, report)
                    ExportFormat.JSON -> writeJson(db, req, tables, w, report)
                    ExportFormat.SQL -> writeSql(db, req, tables, w, report)
                }
                total += n
            }
            if (!part.renameTo(out)) { out.writeBytes(part.readBytes()); part.delete() }
        } catch (e: Exception) { part.delete(); throw e }
        return ExportResult(out, total, out.length(), req.format)
    }

    private inline fun pages(db: SupportSQLiteDatabase, req: ExportRequest, table: String, cols: List<String>, crossinline each: (android.database.Cursor) -> Unit): Long {
        val clause = sinceClause(req.db, table, req.sinceMillis)
        val colSql = cols.joinToString(", ") { inspector.quote(it) }
        var last = Long.MIN_VALUE; var n = 0L
        while (true) {
            val where = "rowid > ?" + (clause?.let { " AND ${it.first}" } ?: "")
            val args = arrayOf<Any>(last, *(clause?.second ?: emptyArray()))
            var got = 0
            db.query("SELECT rowid AS __rid, $colSql FROM ${inspector.quote(table)} WHERE $where ORDER BY rowid LIMIT $PAGE", args).use { c ->
                while (c.moveToNext()) { last = c.getLong(0); each(c); got++ }
            }
            n += got
            if (got < PAGE) return n
        }
    }

    private fun cell(c: android.database.Cursor, i: Int): Any? = when (c.getType(i)) {
        android.database.Cursor.FIELD_TYPE_NULL -> null
        android.database.Cursor.FIELD_TYPE_INTEGER -> c.getLong(i)
        android.database.Cursor.FIELD_TYPE_FLOAT -> c.getDouble(i)
        android.database.Cursor.FIELD_TYPE_BLOB -> c.getBlob(i)
        else -> c.getString(i)
    }

    private suspend fun writeCsv(db: SupportSQLiteDatabase, req: ExportRequest, t: String, w: java.io.Writer, report: (DbProgress) -> Unit): Long {
        val cols = visibleColumns(db, req.db, t, req.includeSensitive)
        w.write('\uFEFF'.toString())   // BOM ليفتحه Excel بالعربية صحيحاً
        w.write(cols.joinToString(",") { csv(it) } + "\r\n")
        report(DbProgress("export:$t", db = req.db))
        val n = pages(db, req, t, cols) { c -> w.write((1..cols.size).joinToString(",") { csv(cell(c, it)) } + "\r\n") }
        yield(); return n
    }

    private fun csv(v: Any?): String {
        val s = when (v) { null -> ""; is ByteArray -> "base64:" + Base64.getEncoder().encodeToString(v); else -> v.toString() }
        // حماية من حقن الصيغ عند فتح الملف في Excel
        val safe = if (s.isNotEmpty() && s[0] in "=+-@" && v is String) "'$s" else s
        return if (safe.any { it == ',' || it == '"' || it == '\n' || it == '\r' }) "\"" + safe.replace("\"", "\"\"") + "\"" else safe
    }

    private suspend fun writeJson(db: SupportSQLiteDatabase, req: ExportRequest, tables: List<String>, w: java.io.Writer, report: (DbProgress) -> Unit): Long {
        var total = 0L
        w.write("{\"meta\":{\"database\":${js(req.db.fileName)},\"exportedAt\":${clock()},\"format\":\"mgtik-db-export/1\",\"restorable\":false},\"tables\":{")
        tables.forEachIndexed { ti, t ->
            val cols = visibleColumns(db, req.db, t, req.includeSensitive)
            if (ti > 0) w.write(",")
            w.write("${js(t)}:[")
            var first = true
            report(DbProgress("export:$t", ti.toLong(), tables.size.toLong(), req.db))
            total += pages(db, req, t, cols) { c ->
                if (!first) w.write(","); first = false
                w.write("{" + cols.indices.joinToString(",") { i -> js(cols[i]) + ":" + jv(cell(c, i + 1)) } + "}")
            }
            w.write("]"); yield()
        }
        w.write("}}")
        return total
    }

    private suspend fun writeSql(db: SupportSQLiteDatabase, req: ExportRequest, tables: List<String>, w: java.io.Writer, report: (DbProgress) -> Unit): Long {
        var total = 0L
        w.write("-- MGTik export of ${req.db.fileName}; not a restorable app backup\nPRAGMA foreign_keys=OFF;\nBEGIN TRANSACTION;\n")
        tables.forEachIndexed { ti, t ->
            val cols = visibleColumns(db, req.db, t, req.includeSensitive)
            val ddl = db.query("SELECT sql FROM sqlite_master WHERE type='table' AND name = ?", arrayOf(t)).use { if (it.moveToFirst()) it.getString(0) else null }
            if (ddl != null && cols.size == inspector.columns(db, t).size) w.write("$ddl;\n")
            else w.write("-- columns omitted for $t; table structure not emitted\nCREATE TABLE IF NOT EXISTS ${inspector.quote(t)} (${cols.joinToString(", ") { inspector.quote(it) }});\n")
            val head = "INSERT INTO ${inspector.quote(t)} (${cols.joinToString(", ") { inspector.quote(it) }}) VALUES ("
            report(DbProgress("export:$t", ti.toLong(), tables.size.toLong(), req.db))
            total += pages(db, req, t, cols) { c -> w.write(head + cols.indices.joinToString(", ") { i -> sqlv(cell(c, i + 1)) } + ");\n") }
            yield()
        }
        w.write("COMMIT;\n")
        return total
    }

    private fun js(s: String): String {
        val b = StringBuilder("\"")
        for (ch in s) when {
            ch == '"' -> b.append("\\\""); ch == '\\' -> b.append("\\\\"); ch == '\n' -> b.append("\\n"); ch == '\r' -> b.append("\\r"); ch == '\t' -> b.append("\\t")
            ch < ' ' -> b.append(String.format("\\u%04x", ch.code)); else -> b.append(ch)
        }
        return b.append('"').toString()
    }

    private fun jv(v: Any?): String = when (v) {
        null -> "null"; is Long -> v.toString()
        is Double -> if (v.isNaN() || v.isInfinite()) "null" else v.toString()
        is ByteArray -> js("base64:" + Base64.getEncoder().encodeToString(v)); else -> js(v.toString())
    }

    private fun sqlv(v: Any?): String = when (v) {
        null -> "NULL"; is Long -> v.toString(); is Double -> v.toString()
        is ByteArray -> "X'" + v.joinToString("") { "%02x".format(it) } + "'"; else -> "'" + v.toString().replace("'", "''") + "'"
    }

    private companion object { const val PAGE = 1000 }
}
