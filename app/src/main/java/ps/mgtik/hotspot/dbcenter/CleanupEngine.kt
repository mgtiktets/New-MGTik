package ps.mgtik.hotspot.dbcenter

import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.delay
import kotlinx.coroutines.yield

/** تخزين سياسات الاحتفاظ القابلة للضبط (أيام أو عدد صفوف لكل قاعدة). القيمة تُقيَّد دائماً بحدّ القاعدة الأدنى. */
interface RetentionStore {
    fun get(ruleId: String): Int?
    fun set(ruleId: String, value: Int)
    fun reset(ruleId: String)
}

class InMemoryRetentionStore : RetentionStore {
    private val m = HashMap<String, Int>()
    override fun get(ruleId: String) = m[ruleId]
    override fun set(ruleId: String, value: Int) { m[ruleId] = value }
    override fun reset(ruleId: String) { m.remove(ruleId) }
}

/**
 * محرك التنظيف الذكي. مبادئه:
 *  - لا يعمل إلا عبر قوالب [TableCatalog.rules] (جداول PROTECTED لا قوالب لها أصلاً ⇒ لا مسار لحذفها من هنا).
 *  - معاينة قبل التنفيذ: عدد الصفوف وأحجامها التقديرية وعينة من أقدم المستهدفات وأثر الـ CASCADE.
 *  - الحذف على دفعات صغيرة ([CHUNK]) كل دفعة معاملة قصيرة مع تنازل للمعالج ⇒ لا يحجب التطبيق.
 *  - القاعدة غير القابلة لإعادة البناء تُنسخ انتقائياً (جداول القاعدة وأبنائها) قبل التنفيذ إن طلبت القاعدة ذلك.
 */
class CleanupEngine(
    private val dbs: ManagedDatabases,
    private val inspector: SqliteInspector,
    private val retention: RetentionStore,
    private val clock: () -> Long = { System.currentTimeMillis() },
    /** يُنشئ نسخة أمان انتقائية ويُرجع معرّفها؛ null = لا نسخ (قاعدة قابلة لإعادة البناء). */
    private val safetyBackup: suspend (DbId, List<String>) -> String? = { _, _ -> null }
) {
    fun valueFor(rule: CleanupRule): Int {
        val stored = retention.get(rule.id)
        return when (rule.mode) {
            RuleMode.AGE -> (stored ?: rule.defaultDays).coerceAtLeast(rule.minDays)
            RuleMode.KEEP_LAST -> (stored ?: rule.defaultKeep).coerceAtLeast(rule.minKeep)
        }
    }

    fun setValue(rule: CleanupRule, value: Int) = retention.set(rule.id, when (rule.mode) {
        RuleMode.AGE -> value.coerceAtLeast(rule.minDays)
        RuleMode.KEEP_LAST -> value.coerceAtLeast(rule.minKeep)
    })

    private class Sql(val where: String, val args: Array<Any>, val cutoff: Long?)

    private fun sql(rule: CleanupRule, value: Int): Sql {
        val q = inspector.quote(rule.column)
        val guard = rule.guardSql?.let { " AND ($it)" }.orEmpty()
        return when (rule.mode) {
            RuleMode.AGE -> {
                val cutoff = TableCatalog.cutoff(rule.unit, value, clock())
                Sql("$q < ?$guard", arrayOf(cutoff), cutoff)
            }
            RuleMode.KEEP_LAST ->
                Sql("rowid NOT IN (SELECT rowid FROM ${inspector.quote(rule.table)} ORDER BY $q DESC LIMIT ?)", arrayOf(value.toLong()), null)
        }
    }

    fun preview(rule: CleanupRule, valueOverride: Int? = null, stats: DbStat? = null): CleanupPreview {
        val managed = dbs[rule.db]
        val db = managed.db
        val value = (valueOverride ?: valueFor(rule)).let { if (rule.mode == RuleMode.AGE) it.coerceAtLeast(rule.minDays) else it.coerceAtLeast(rule.minKeep) }
        inspector.verifyRule(db, rule)?.let {
            return CleanupPreview(rule.id, rule.db, rule.table, null, value.takeIf { rule.mode == RuleMode.AGE }, 0, 0, emptyList(),
                LText("القاعدة معطّلة: المخطط الفعلي يختلف عن الكتالوج ($it)", "Rule disabled: live schema differs from catalog ($it)"))
        }
        val s = sql(rule, value)
        val rows = db.query("SELECT COUNT(*) FROM ${inspector.quote(rule.table)} WHERE ${s.where}", s.args).use { if (it.moveToFirst()) it.getLong(0) else 0L }
        val stat = stats ?: inspector.dbStat(db, rule.db, managed.file)
        val own = stat.tables.firstOrNull { it.table == rule.table }
        var bytes = own?.let { if (it.rows > 0) (it.bytes + it.indexBytes) / it.rows * rows else 0L } ?: 0L
        var cascadeRows = 0L
        if (rows > 0) for (child in rule.cascadeTables) {
            val n = cascadeCount(db, rule.table, child, s)
            cascadeRows += n
            stat.tables.firstOrNull { it.table == child }?.let { if (it.rows > 0) bytes += (it.bytes + it.indexBytes) / it.rows * n }
        }
        val sample = if (rows == 0L) emptyList() else readSample(db, rule, s)
        return CleanupPreview(rule.id, rule.db, rule.table, s.cutoff, value.takeIf { rule.mode == RuleMode.AGE }, rows + cascadeRows, bytes, sample)
    }

    private fun readSample(db: SupportSQLiteDatabase, rule: CleanupRule, s: Sql): List<Map<String, String>> {
        if (rule.sampleColumns.isEmpty()) return emptyList()
        val cols = rule.sampleColumns.joinToString(", ") { inspector.quote(it) }
        return db.query("SELECT $cols FROM ${inspector.quote(rule.table)} WHERE ${s.where} ORDER BY ${inspector.quote(rule.column)} ASC LIMIT $SAMPLE", s.args).useAll { c ->
            rule.sampleColumns.indices.associate { i -> rule.sampleColumns[i] to (if (c.isNull(i)) "" else c.getString(i)) }
        }
    }

    /** صفوف الابن التي ستُحذف تبعاً: يُستنتج عمود الربط من foreign_key_list للابن (لا افتراض ثابت). */
    private fun cascadeCount(db: SupportSQLiteDatabase, parent: String, child: String, s: Sql): Long {
        val fk = fkLink(db, parent, child) ?: return 0L
        return db.query(
            "SELECT COUNT(*) FROM ${inspector.quote(child)} WHERE ${inspector.quote(fk.first)} IN (SELECT ${inspector.quote(fk.second)} FROM ${inspector.quote(parent)} WHERE ${s.where})", s.args
        ).use { if (it.moveToFirst()) it.getLong(0) else 0L }
    }

    private fun fkLink(db: SupportSQLiteDatabase, parent: String, child: String): Pair<String, String>? =
        db.query("PRAGMA foreign_key_list(${inspector.quote(child)})").useAll {
            Triple(it.getString(it.getColumnIndexOrThrow("table")), it.getString(it.getColumnIndexOrThrow("from")), it.getString(it.getColumnIndexOrThrow("to")))
        }.firstOrNull { it.first == parent }?.let { it.second to it.third }

    suspend fun execute(rule: CleanupRule, valueOverride: Int? = null, onProgress: (done: Long, total: Long) -> Unit = { _, _ -> }): CleanupResult {
        val started = clock()
        val managed = dbs[rule.db]
        val db = managed.db
        val value = valueOverride?.let { if (rule.mode == RuleMode.AGE) it.coerceAtLeast(rule.minDays) else it.coerceAtLeast(rule.minKeep) } ?: valueFor(rule)

        val p = preview(rule, value)
        if (p.blockedReason != null) throw DbCenterException(DbCenterException.Code.BLOCKED_BY_POLICY, p.blockedReason.en)
        val before = inspector.dbStat(db, rule.db, managed.file)
        if (p.rows == 0L) return CleanupResult(rule.id, rule.db, rule.table, 0, before.totalBytes, before.totalBytes, clock() - started, null)

        val backupId = if (rule.safetyBackup && !rule.db.rebuildable) safetyBackup(rule.db, listOf(rule.table) + rule.cascadeTables) else null
        val s = sql(rule, value)
        val warnings = ArrayList<String>()
        val fkOn = inspector.pragmaLong(db, "foreign_keys") == 1L
        var deleted = 0L
        val total = p.rows
        val delSql = "DELETE FROM ${inspector.quote(rule.table)} WHERE rowid IN (SELECT rowid FROM ${inspector.quote(rule.table)} WHERE ${s.where} LIMIT $CHUNK)"
        while (true) {
            if (!fkOn) for (child in rule.cascadeTables) deleteChildrenManually(db, rule.table, child, s)
            val n = db.compileStatement(delSql).use { st -> s.args.forEachIndexed { i, a -> st.bindLong(i + 1, (a as Number).toLong()) }; st.executeUpdateDelete() }
            if (n <= 0) break
            deleted += n
            onProgress(deleted, total)
            yield(); delay(PAUSE_MS)
        }
        postSteps(rule, db)?.let { warnings += it }
        managed.notifyRawWrite()
        val after = inspector.dbStat(db, rule.db, managed.file)
        return CleanupResult(rule.id, rule.db, rule.table, deleted, before.totalBytes, after.totalBytes, clock() - started, backupId, warnings)
    }

    private fun deleteChildrenManually(db: SupportSQLiteDatabase, parent: String, child: String, s: Sql) {
        val fk = fkLink(db, parent, child) ?: return
        val sqlText = "DELETE FROM ${inspector.quote(child)} WHERE ${inspector.quote(fk.first)} IN (SELECT ${inspector.quote(fk.second)} FROM ${inspector.quote(parent)} WHERE ${s.where} LIMIT $CHUNK)"
        db.compileStatement(sqlText).use { st -> s.args.forEachIndexed { i, a -> st.bindLong(i + 1, (a as Number).toLong()) }; st.executeUpdateDelete() }
    }

    /** خطوات لاحقة خاصة: جداول ops_* التابعة بلا FK تُنظَّف من اليتامى بعد حذف المشكلات. */
    private fun postSteps(rule: CleanupRule, db: SupportSQLiteDatabase): String? {
        if (rule.id != "ops.issues_resolved") return null
        val a = db.compileStatement("DELETE FROM ops_issue_versions WHERE fingerprint NOT IN (SELECT fingerprint FROM ops_issues)").use { it.executeUpdateDelete() }
        val b = db.compileStatement("DELETE FROM ops_issue_timeline WHERE fingerprint NOT IN (SELECT fingerprint FROM ops_issues)").use { it.executeUpdateDelete() }
        return "orphans removed: versions=$a timeline=$b"
    }

    // ───── اليتامى المنطقية (جداول بلا FK) ─────
    data class OrphanCheck(val db: DbId, val child: String, val childCol: String, val parent: String, val parentCol: String, val title: LText)

    val orphanChecks = listOf(
        OrphanCheck(DbId.OPS, "ops_issue_versions", "fingerprint", "ops_issues", "fingerprint", LText("نسخ مشكلات بلا مشكلة", "Issue versions without an issue")),
        OrphanCheck(DbId.OPS, "ops_issue_timeline", "fingerprint", "ops_issues", "fingerprint", LText("خط زمن بلا مشكلة", "Timeline entries without an issue"))
    )

    fun countOrphans(o: OrphanCheck): Long {
        val db = dbs[o.db].db
        if (!inspector.tableExists(db, o.child) || !inspector.tableExists(db, o.parent)) return 0L
        return db.query("SELECT COUNT(*) FROM ${inspector.quote(o.child)} WHERE ${inspector.quote(o.childCol)} NOT IN (SELECT ${inspector.quote(o.parentCol)} FROM ${inspector.quote(o.parent)})")
            .use { if (it.moveToFirst()) it.getLong(0) else 0L }
    }

    fun deleteOrphans(o: OrphanCheck): Long {
        val m = dbs[o.db]
        val n = m.db.compileStatement("DELETE FROM ${inspector.quote(o.child)} WHERE ${inspector.quote(o.childCol)} NOT IN (SELECT ${inspector.quote(o.parentCol)} FROM ${inspector.quote(o.parent)})").use { it.executeUpdateDelete() }
        m.notifyRawWrite()
        return n.toLong()
    }

    private companion object { const val CHUNK = 500; const val PAUSE_MS = 5L; const val SAMPLE = 5 }
}
