package ps.mgtik.hotspot.dbcenter

import java.io.File

/** قياسات حجم تاريخية بسيطة (سطر لكل قياس: وقت،قاعدة،بايت) لحساب معدل النمو؛ تُسجَّل مرة كل 6 ساعات على الأكثر. */
class GrowthTracker(private val file: File, private val clock: () -> Long = { System.currentTimeMillis() }) {
    init { file.parentFile?.mkdirs() }

    fun record(stats: Collection<DbStat>) {
        val now = clock()
        val last = readAll().groupBy { it.second }.mapValues { e -> e.value.maxOf { it.first } }
        val fresh = stats.filter { s -> last[s.db.name]?.let { now - it >= MIN_GAP_MS } ?: true }
        if (fresh.isEmpty()) return
        file.appendText(fresh.joinToString("") { "$now,${it.db.name},${it.totalBytes}\n" })
        if (file.length() > MAX_BYTES) {
            val keep = readAll().filter { now - it.first <= KEEP_MS }
            file.writeText(keep.joinToString("") { "${it.first},${it.second},${it.third}\n" })
        }
    }

    /** بايت/يوم خلال آخر 30 يوماً؛ null إن لم يتوفر مدى زمني ≥ يوم واحد. */
    fun bytesPerDay(db: DbId): Long? {
        val now = clock()
        val pts = readAll().filter { it.second == db.name && now - it.first <= WINDOW_MS }.sortedBy { it.first }
        if (pts.size < 2) return null
        val span = pts.last().first - pts.first().first
        if (span < DAY_MS) return null
        return ((pts.last().third - pts.first().third) * DAY_MS) / span
    }

    private fun readAll(): List<Triple<Long, String, Long>> = if (!file.isFile) emptyList() else file.readLines().mapNotNull { l ->
        val p = l.split(','); if (p.size != 3) null else runCatching { Triple(p[0].toLong(), p[1], p[2].toLong()) }.getOrNull()
    }

    private companion object {
        const val DAY_MS = 86_400_000L; const val MIN_GAP_MS = 6 * 3_600_000L; const val WINDOW_MS = 30 * DAY_MS; const val KEEP_MS = 90 * DAY_MS; const val MAX_BYTES = 64 * 1024L
    }
}

data class AnalysisOptions(val checkIntegrity: Boolean = true, val lastBackupAt: Map<DbId, Long?> = emptyMap())

data class AnalysisReport(
    val at: Long,
    val stats: Map<DbId, DbStat>,
    val health: HealthReport,
    val growthBytesPerDay: Map<DbId, Long?>,
    val lastBackupAt: Map<DbId, Long?>
) {
    val totalBytes: Long get() = stats.values.sumOf { it.totalBytes }
    val totalRows: Long get() = stats.values.sumOf { it.totalRows }
    /** مساحة حسب فئة البيانات (من الكتالوج؛ الجداول غير المعروفة تُحسب «غير مصنّفة»). */
    fun bytesByClass(): Map<DataClass?, Long> = stats.values.flatMap { it.tables }.groupBy { TableCatalog.profile(it.db, it.table)?.dataClass }.mapValues { e -> e.value.sumOf { it.bytes + it.indexBytes } }
}

/**
 * المحلل الذكي: يستخرج نتائج فعلية من القواعد الحية (لا قيم ثابتة) ويشرح لكل نتيجة السبب والأثر المتوقع.
 * لا يُغيّر شيئاً أبداً (قراءة فقط).
 */
class DbAnalyzer(
    private val dbs: ManagedDatabases,
    private val inspector: SqliteInspector,
    private val cleanup: CleanupEngine,
    private val growth: GrowthTracker,
    private val clock: () -> Long = { System.currentTimeMillis() }
) {
    fun analyze(opts: AnalysisOptions = AnalysisOptions()): AnalysisReport {
        val now = clock()
        val stats = LinkedHashMap<DbId, DbStat>()
        val findings = ArrayList<Finding>()
        for (m in dbs.all) {
            val db = m.db
            val st = inspector.dbStat(db, m.id, m.file); stats[m.id] = st
            val tablesNow = st.tables.map { it.table }.toSet()

            if (opts.checkIntegrity) {
                val problems = inspector.integrityProblems(db, full = false)
                if (problems.isNotEmpty()) findings += f(m.id, null, FindingKind.INTEGRITY, Severity.CRITICAL,
                    LText("فشل فحص سلامة ${m.id.fileName}", "Integrity check failed for ${m.id.fileName}"),
                    LText("quick_check أرجع: ${problems.take(3).joinToString("; ")}", "quick_check returned: ${problems.take(3).joinToString("; ")}"),
                    LText("أنشئ نسخة فوراً إن أمكن ثم شغّل الفحص الكامل؛ قد يلزم إعادة بناء الفهارس.", "Back up now if possible, then run the full check; indexes may need rebuilding."),
                    action = MaintenanceAction.FULL_INTEGRITY_CHECK)
                val fk = inspector.foreignKeyViolations(db, 200)
                if (fk.isNotEmpty()) findings += f(m.id, fk.first().table, FindingKind.ORPHAN, Severity.WARNING,
                    LText("صفوف تخالف المفاتيح الأجنبية (${fk.size}+)", "Rows violating foreign keys (${fk.size}+)"),
                    LText("foreign_key_check وجد صفوفاً تشير إلى أب غير موجود، أولها في ${fk.first().table}.", "foreign_key_check found rows pointing to a missing parent, first in ${fk.first().table}."),
                    LText("لا يُحذف شيء تلقائياً: راجع السبب (استعادة جزئية سابقة؟) قبل المعالجة.", "Nothing is deleted automatically: review the cause (earlier partial restore?) first."),
                    rows = fk.size.toLong())
            }

            // انحراف المخطط عن الكتالوج
            val catalog = TableCatalog.profilesOf(m.id).map { it.table }.toSet()
            (tablesNow - catalog).forEach { t -> findings += f(m.id, t, FindingKind.UNKNOWN_TABLE, Severity.WARNING,
                LText("جدول غير مصنّف: $t", "Unclassified table: $t"),
                LText("الجدول غير مسجّل في كتالوج المركز لذا يُعامَل كمحمي بالكامل.", "Table is not in the center catalog, so it is treated as fully protected."),
                LText("أضفه إلى TableCatalog لتفعيل التحليل والتنظيف له.", "Add it to TableCatalog to enable analysis and cleanup.")) }
            (catalog - tablesNow).forEach { t -> findings += f(m.id, t, FindingKind.SCHEMA_DRIFT, Severity.WARNING,
                LText("جدول متوقع غير موجود: $t", "Expected table missing: $t"),
                LText("الكتالوج يعرّفه لكنه غير موجود في القاعدة الحية.", "Catalog defines it but the live database lacks it."),
                LText("تحقق من إصدار المخطط أو حدّث الكتالوج.", "Check the schema version or update the catalog.")) }

            if (st.freeBytes >= FRAG_MIN_BYTES && st.fragmentation >= FRAG_RATIO) findings += f(m.id, null, FindingKind.FRAGMENTATION,
                if (st.freeBytes >= 20L * 1024 * 1024) Severity.WARNING else Severity.INFO,
                LText("مساحة محجوزة غير مستخدمة في ${m.id.fileName}", "Reserved but unused space in ${m.id.fileName}"),
                LText("${st.freeBytes / 1024} KB (${(st.fragmentation * 100).toInt()}%) صفحات حرة داخل الملف بعد حذف سابق؛ لا تُعاد لنظام التشغيل دون VACUUM.", "${st.freeBytes / 1024} KB (${(st.fragmentation * 100).toInt()}%) free pages inside the file after past deletions; not returned to the OS without VACUUM."),
                LText("VACUUM يصغّر الملف بنحو ${st.freeBytes / 1024} KB (عملية ثقيلة تحجب الكتابة مؤقتاً).", "VACUUM shrinks the file by about ${st.freeBytes / 1024} KB (heavy; briefly blocks writes)."),
                bytes = st.freeBytes, action = MaintenanceAction.VACUUM)

            if (st.walBytes >= WAL_BIG) findings += f(m.id, null, FindingKind.WAL_SIZE, Severity.INFO,
                LText("ملف WAL كبير (${st.walBytes / 1024} KB)", "Large WAL file (${st.walBytes / 1024} KB)"),
                LText("ملف -wal لم يُدمج في القاعدة بعد.", "The -wal file has not been checkpointed into the database yet."),
                LText("checkpoint يعيد الملف للصفر ويحرر مساحة فورية.", "A checkpoint resets the file and frees space immediately."),
                bytes = st.walBytes, action = MaintenanceAction.WAL_CHECKPOINT)

            // قواعد التنظيف على الحالة الفعلية
            for (rule in TableCatalog.rulesOf(m.id)) {
                if (rule.table !in tablesNow) continue
                val p = cleanup.preview(rule, stats = st)
                if (p.blockedReason != null) { findings += f(m.id, rule.table, FindingKind.SCHEMA_DRIFT, Severity.WARNING, LText("قاعدة تنظيف معطّلة: ${rule.id}", "Cleanup rule disabled: ${rule.id}"), p.blockedReason, LText("حدّث الكتالوج.", "Update the catalog.")); continue }
                if (p.rows < MIN_ROWS && p.estimatedBytes < MIN_RULE_BYTES) continue
                val prof = TableCatalog.profile(m.id, rule.table)
                val kind = when (prof?.dataClass) { DataClass.TRANSIENT_LOG -> FindingKind.EXPIRED_TRANSIENT; DataClass.REBUILDABLE_MIRROR -> FindingKind.UNUSED_ACCUMULATION; else -> FindingKind.OVER_RETENTION }
                val horizon = p.retentionDays?.let { LText("أقدم من $it يوماً", "older than $it days") } ?: LText("زائدة عن الحد المحفوظ", "beyond the kept amount")
                findings += f(m.id, rule.table, kind, if (p.estimatedBytes >= 5L * 1024 * 1024) Severity.WARNING else Severity.INFO,
                    LText("${rule.title.ar}: ${p.rows} سجل", "${rule.title.en}: ${p.rows} rows"),
                    LText("${rule.why.ar} (${horizon.ar}).", "${rule.why.en} (${horizon.en})."),
                    LText("${rule.impact.ar} المتوقع تحريره ≈ ${p.estimatedBytes / 1024} KB.", "${rule.impact.en} Expected to free ≈ ${p.estimatedBytes / 1024} KB."),
                    rows = p.rows, bytes = p.estimatedBytes, rule = rule.id)
            }

            // اليتامى المنطقية
            for (o in cleanup.orphanChecks.filter { it.db == m.id }) {
                val n = cleanup.countOrphans(o)
                if (n > 0) findings += f(m.id, o.child, FindingKind.ORPHAN, Severity.INFO, LText("${o.title.ar}: $n", "${o.title.en}: $n"),
                    LText("صفوف ${o.child} تشير إلى ${o.parent} غير موجود (الجدول بلا مفتاح أجنبي).", "Rows in ${o.child} point to a missing ${o.parent} (no FK on this table)."),
                    LText("حذفها آمن: لا أب لها لتُعرض تحته.", "Safe to delete: they have no parent to be shown under."), rows = n)
            }

            // تكرارات (قراءة فقط)
            for (prof in TableCatalog.profilesOf(m.id).filter { it.naturalKey.isNotEmpty() && it.table in tablesNow }) {
                val key = prof.naturalKey.joinToString(", ") { inspector.quote(it) }
                val groups = runCatching { db.query("SELECT COUNT(*) FROM (SELECT 1 FROM ${inspector.quote(prof.table)} GROUP BY $key HAVING COUNT(*) > 1)").use { if (it.moveToFirst()) it.getLong(0) else 0L } }.getOrDefault(0L)
                if (groups > 0) findings += f(m.id, prof.table, FindingKind.DUPLICATE, Severity.INFO,
                    LText("مفاتيح مكررة في ${prof.title.ar}: $groups", "Duplicate keys in ${prof.title.en}: $groups"),
                    LText("مجموعات تتكرر فيها (${prof.naturalKey.joinToString()}). في الأرشيف قد تكون لقطات تاريخية مشروعة.", "Groups repeating (${prof.naturalKey.joinToString()}). In an archive these may be legitimate historical snapshots."),
                    LText("للمراجعة فقط: لا حذف تلقائي لبيانات الأرشيف.", "Review only: archive data is never auto-deleted."), rows = groups)
            }

            // جداول كبيرة بلا قالب تنظيف
            val ruleTables = TableCatalog.rulesOf(m.id).map { it.table }.toSet()
            st.tables.filter { it.table !in ruleTables && st.fileBytes > 0 && (it.bytes + it.indexBytes) >= LARGE_MIN && (it.bytes + it.indexBytes).toDouble() / st.fileBytes >= LARGE_SHARE }.forEach { t ->
                val prof = TableCatalog.profile(m.id, t.table)
                findings += f(m.id, t.table, FindingKind.LARGE_TABLE, Severity.INFO,
                    LText("جدول كبير: ${prof?.title?.ar ?: t.table}", "Large table: ${prof?.title?.en ?: t.table}"),
                    LText("يشغل ${((t.bytes + t.indexBytes) * 100 / st.fileBytes)}% من الملف (${t.rows} صفاً).", "Uses ${((t.bytes + t.indexBytes) * 100 / st.fileBytes)}% of the file (${t.rows} rows)."),
                    LText(if (prof?.protection == Protection.PROTECTED) "بيانات محمية: لا تنظيف؛ فكّر بتصدير ثم أرشفة خارجية." else "لا قالب تنظيف له؛ راجع سياسة الاحتفاظ.", if (prof?.protection == Protection.PROTECTED) "Protected data: no cleanup; consider exporting to external storage." else "No cleanup template; review retention."),
                    bytes = 0)
            }

            // فرص فهرسة (توصية فقط)
            for (t in tablesNow) {
                val cols = inspector.unindexedForeignKeys(db, t)
                if (cols.isNotEmpty() && inspector.count(db, t) > INDEX_MIN_ROWS) findings += f(m.id, t, FindingKind.INDEX_OPPORTUNITY, Severity.INFO,
                    LText("مفتاح أجنبي بلا فهرس في $t", "Foreign key without index in $t"),
                    LText("الأعمدة ${cols.joinToString()} تُستخدم في FK دون فهرس؛ حذف الأب يمسح الجدول كاملاً.", "Columns ${cols.joinToString()} are FK columns without an index; deleting a parent scans the whole table."),
                    LText("يتطلب تعديل الكيان ورفع الإصدار (Room يرفض فهرساً يدوياً)؛ توصية للمطوّر.", "Requires an entity change and version bump (Room rejects a manual index); developer recommendation."))
            }

            // النسخ
            if (!m.id.rebuildable && m.id == DbId.CORE) {
                val last = opts.lastBackupAt[m.id]
                if (last == null) findings += f(m.id, null, FindingKind.NO_BACKUP, Severity.WARNING,
                    LText("لا توجد نسخة احتياطية للقاعدة الدائمة", "No backup of the permanent database"),
                    LText("mgtik_core.db تحوي الأرشيف والعملاء والدفعات وكلمات مرور الكروت ولا تُسترجع من السحابة.", "mgtik_core.db holds archives, customers, batches and voucher passwords that cannot be recovered from the cloud."),
                    LText("نسخة كاملة تحميها من فقد البيانات.", "A full backup protects against data loss."), action = MaintenanceAction.CREATE_BACKUP)
                else if (now - last > STALE_BACKUP_MS) findings += f(m.id, null, FindingKind.STALE_BACKUP, Severity.WARNING,
                    LText("آخر نسخة للقاعدة الدائمة قديمة", "Last permanent-database backup is old"),
                    LText("مرّ ${(now - last) / 86_400_000L} يوماً على آخر نسخة.", "${(now - last) / 86_400_000L} days since the last backup."),
                    LText("نسخة جديدة تقلّص نافذة الفقد.", "A fresh backup shrinks the loss window."), action = MaintenanceAction.CREATE_BACKUP)
            }
        }
        growth.record(stats.values)
        val sorted = findings.sortedWith(compareByDescending<Finding> { it.severity.ordinal }.thenByDescending { it.reclaimableBytes })
        val warn = sorted.count { it.severity == Severity.WARNING }; val crit = sorted.count { it.severity == Severity.CRITICAL }; val info = sorted.count { it.severity == Severity.INFO }
        val score = (100 - minOf(crit, 2) * 30 - minOf(warn * 8, 40) - minOf(info, 5)).coerceIn(0, 100)
        val level = if (crit > 0) HealthLevel.CRITICAL else if (warn > 0) HealthLevel.ATTENTION else HealthLevel.GOOD
        return AnalysisReport(now, stats, HealthReport(level, score, sorted), DbId.entries.associateWith { growth.bytesPerDay(it) }, DbId.entries.associateWith { opts.lastBackupAt[it] })
    }

    private var seq = 0
    private fun f(
        db: DbId, table: String?, kind: FindingKind, sev: Severity, title: LText, reason: LText, expected: LText,
        rows: Long = 0, bytes: Long = 0, rule: String? = null, action: MaintenanceAction? = null
    ) = Finding("${db.name}-${kind.name}-${table ?: "db"}-${rule ?: (seq++)}", db, table, kind, sev, title, reason, expected, rows, bytes, rule, action)

    private companion object {
        const val FRAG_MIN_BYTES = 1L * 1024 * 1024; const val FRAG_RATIO = 0.20
        const val WAL_BIG = 4L * 1024 * 1024
        const val MIN_ROWS = 20L; const val MIN_RULE_BYTES = 64L * 1024
        const val LARGE_MIN = 2L * 1024 * 1024; const val LARGE_SHARE = 0.40
        const val INDEX_MIN_ROWS = 1000L
        const val STALE_BACKUP_MS = 7L * 86_400_000L
    }
}
