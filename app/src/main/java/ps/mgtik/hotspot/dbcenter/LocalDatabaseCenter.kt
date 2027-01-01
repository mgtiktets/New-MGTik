package ps.mgtik.hotspot.dbcenter

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import ps.mgtik.hotspot.dbcenter.portable.*
import java.io.File

/** سياسة النسخ المجدول (نسخ كامل للقاعدة الدائمة افتراضياً؛ الكاش لا يستحق نسخاً، وقاعدة العمليات اختيارية). */
data class LocalBackupPolicy(val enabled: Boolean = false, val intervalDays: Int = 1, val keepScheduled: Int = 5, val dbs: Set<DbId> = setOf(DbId.CORE))

class LocalBackupPolicyStore(private val prefs: SharedPreferences) {
    fun get() = LocalBackupPolicy(
        prefs.getBoolean("enabled", false), prefs.getInt("interval_days", 1).coerceIn(1, 30), prefs.getInt("keep", 5).coerceIn(1, 30),
        (prefs.getStringSet("dbs", setOf(DbId.CORE.name)) ?: emptySet()).mapNotNull { n -> DbId.entries.firstOrNull { it.name == n } }.toSet()
    )
    fun set(p: LocalBackupPolicy) = prefs.edit().putBoolean("enabled", p.enabled).putInt("interval_days", p.intervalDays).putInt("keep", p.keepScheduled).putStringSet("dbs", p.dbs.map { it.name }.toSet()).apply()
}

class PrefsRetentionStore(private val prefs: SharedPreferences) : RetentionStore {
    override fun get(ruleId: String): Int? = if (prefs.contains(ruleId)) prefs.getInt(ruleId, 0) else null
    override fun set(ruleId: String, value: Int) { prefs.edit().putInt(ruleId, value).apply() }
    override fun reset(ruleId: String) { prefs.edit().remove(ruleId).apply() }
}

/**
 * الواجهة الموحدة لمركز قاعدة البيانات المحلية. تجمع المحركات وتضمن لكل عملية:
 *  - قفلاً حصرياً (لا عمليتان معاً)، وتنفيذاً على Dispatchers.IO بعيداً عن الخيط الرئيسي؛
 *  - تسجيلاً في سجل النشاط (نجاح/فشل/إلغاء، المدة، الحجم قبل/بعد، الصفوف المتأثرة)؛
 *  - نسخة أمان تلقائية قبل التنظيف الخطر والاستعادة للقواعد غير القابلة لإعادة البناء.
 */
class LocalDatabaseCenter(
    val dbs: ManagedDatabases,
    val inspector: SqliteInspector,
    private val guard: DbCenterGuard,
    private val activity: ActivityLog,
    val cleanup: CleanupEngine,
    private val analyzer: DbAnalyzer,
    val backups: LocalBackupEngine,
    private val restoreEngine: LocalRestoreEngine,
    private val exportEngine: ExportEngine,
    private val optimizer: OptimizeEngine,
    private val exportDir: File,
    private val policyStore: LocalBackupPolicyStore,
    private val portable: PortableBackupEngine,
    private val portableRestore: PortableRestoreEngine,
    private val portableCrypto: PortableCrypto,
    private val clock: () -> Long = { System.currentTimeMillis() }
) {
    val busy: StateFlow<DbProgress?> get() = guard.active
    private val _activity = MutableStateFlow<List<ActivityEntry>>(emptyList())
    val activityFeed: StateFlow<List<ActivityEntry>> = _activity.asStateFlow()

    private data class Done<T>(val value: T, val rows: Long? = null, val freed: Long? = null, val before: Long? = null, val after: Long? = null, val detail: String? = null, val warn: Boolean = false)

    private suspend fun <T> tracked(type: ActivityType, db: DbId?, title: String, phase: String, block: suspend ((DbProgress) -> Unit) -> Done<T>): T =
        withContext(Dispatchers.IO) {
            guard.exclusive(phase) { report ->
                val h = activity.begin(type, db, title)
                try {
                    val d = block(report)
                    activity.finish(h, if (d.warn) ActivityResult.WARNING else ActivityResult.SUCCESS, d.before, d.after, d.rows, d.freed, d.detail)
                    d.value
                } catch (e: CancellationException) {
                    activity.finish(h, ActivityResult.CANCELLED); throw e
                } catch (e: Exception) {
                    activity.finish(h, ActivityResult.FAILED, detail = "${e::class.simpleName}: ${e.message}"); throw e
                } finally { _activity.value = activity.recent(ACTIVITY_LIMIT) }
            }
        }

    suspend fun refreshActivity() = withContext(Dispatchers.IO) { _activity.value = activity.recent(ACTIVITY_LIMIT) }
    suspend fun recoverInterrupted(): Int = withContext(Dispatchers.IO) { activity.recoverInterrupted().also { _activity.value = activity.recent(ACTIVITY_LIMIT) } }

    // ───── النظرة العامة والتحليل (قراءة فقط) ─────
    fun lastBackupAt(): Map<DbId, Long?> = backups.list().filter { it.isFull && it.health != BackupHealth.CORRUPT && it.health != BackupHealth.MISSING_FILE }
        .groupBy { it.db }.let { g -> DbId.entries.associateWith { g[it]?.maxOf { b -> b.createdAt } } }

    suspend fun overview(checkIntegrity: Boolean = true): AnalysisReport = withContext(Dispatchers.IO) { analyzer.analyze(AnalysisOptions(checkIntegrity, lastBackupAt())) }

    // ───── التنظيف ─────
    fun rules(db: DbId? = null): List<CleanupRule> = if (db == null) TableCatalog.rules else TableCatalog.rulesOf(db)
    fun retentionValue(rule: CleanupRule): Int = cleanup.valueFor(rule)
    fun setRetention(rule: CleanupRule, value: Int) = cleanup.setValue(rule, value)
    suspend fun previewCleanup(ruleId: String, value: Int? = null): CleanupPreview = withContext(Dispatchers.IO) {
        cleanup.preview(TableCatalog.rule(ruleId) ?: throw DbCenterException(DbCenterException.Code.INVALID_REQUEST, "unknown rule $ruleId"), value)
    }

    suspend fun runCleanup(ruleId: String, value: Int? = null, onProgress: (Long, Long) -> Unit = { _, _ -> }): CleanupResult {
        val rule = TableCatalog.rule(ruleId) ?: throw DbCenterException(DbCenterException.Code.INVALID_REQUEST, "unknown rule $ruleId")
        return tracked(ActivityType.CLEANUP, rule.db, rule.title.ar, "cleanup:${rule.id}") { report ->
            val pv = cleanup.preview(rule, value)
            val r = cleanup.execute(rule, value) { d, t -> onProgress(d, t); report(DbProgress("cleanup:${rule.table}", d, t, rule.db)) }
            Done(r, rows = r.deletedRows, freed = pv.estimatedBytes, before = r.bytesBefore, after = r.bytesAfter,
                detail = "table=${rule.table} rule=${rule.id}" + (r.safetyBackupId?.let { " safety=$it" } ?: "") + (if (r.warnings.isNotEmpty()) " | ${r.warnings.joinToString()}" else ""), warn = r.warnings.isNotEmpty())
        }
    }

    suspend fun cleanOrphans(check: CleanupEngine.OrphanCheck): Long = tracked(ActivityType.CLEANUP, check.db, check.title.ar, "orphans:${check.child}") { report ->
        val managed = dbs[check.db]
        val before = inspector.dbStat(managed.db, check.db, managed.file).totalBytes
        val candidates = cleanup.countOrphans(check)
        if (candidates <= 0L) return@tracked Done(0L, rows = 0L, before = before, after = before, detail = "no orphans in ${check.child}")

        // هذه جداول تشغيلية غير قابلة لإعادة البناء؛ لا حذف قبل نسخة أمان قابلة للاستعادة.
        val safety = backups.create(
            check.db,
            BackupKind.SAFETY_BEFORE_CLEANUP,
            listOf(check.child),
            note = "before orphan cleanup: ${check.child}",
            report = report
        )
        val deleted = cleanup.deleteOrphans(check)
        managed.notifyRawWrite()
        val after = inspector.dbStat(managed.db, check.db, managed.file).totalBytes
        Done(deleted, rows = deleted, before = before, after = after, detail = "orphans in ${check.child}; safety=${safety.id}")
    }

    // ───── النسخ الاحتياطي ─────
    fun backupList(): List<LocalBackupRecord> = backups.list()
    fun backupSuggestions() = backups.suggestions()
    suspend fun createBackup(db: DbId, tables: List<String> = emptyList(), note: String? = null, kind: BackupKind = BackupKind.FULL): LocalBackupRecord =
        tracked(ActivityType.BACKUP, db, "backup ${db.fileName}", "backup:${db.name}") { report ->
            val r = backups.create(db, kind, tables, note, report)
            Done(r, rows = r.totalRows, after = r.sizeBytes, detail = "id=${r.id} tables=${r.tables.size} kind=${r.kind}")
        }
    suspend fun verifyBackup(id: String): LocalBackupRecord = tracked(ActivityType.BACKUP_VERIFY, backups.get(id)?.db, "verify $id", "verify:$id") {
        val r = backups.verify(id); Done(r, detail = "health=${r.health}", warn = r.health != BackupHealth.VERIFIED)
    }
    suspend fun deleteBackup(id: String, force: Boolean = false) = tracked(ActivityType.BACKUP_DELETE, backups.get(id)?.db, "delete backup $id", "delete:$id") {
        backups.delete(id, force); Done(Unit, detail = id)
    }

    // ───── الاستعادة ─────
    suspend fun planRestore(backupId: String, tables: List<String>? = null): RestorePlan = withContext(Dispatchers.IO) { restoreEngine.plan(backupId, tables) }
    suspend fun restore(plan: RestorePlan): RestoreResult = tracked(ActivityType.RESTORE, plan.backup.db, "restore ${plan.backup.db.fileName} from ${plan.backup.id}", "restore:${plan.backup.db.name}") { report ->
        val r = restoreEngine.execute(plan, report)
        Done(r, rows = r.rowsRestored, detail = "tables=${r.restoredTables.size} safety=${r.safetyBackupId} fkOk=${r.foreignKeysOk}", warn = !r.foreignKeysOk)
    }

    // ───── التصدير ─────
    suspend fun previewExport(req: ExportRequest): ExportPreview = withContext(Dispatchers.IO) { exportEngine.preview(req) }
    suspend fun exportData(req: ExportRequest): ExportResult = tracked(ActivityType.EXPORT, req.db, "export ${req.db.fileName} (${req.format})", "export:${req.db.name}") { report ->
        val r = exportEngine.export(req, exportDir, report)
        Done(r, rows = r.rows, after = r.bytes, detail = r.file.name)
    }
    /** ملفات التصدير الأقدم من يوم تُحذف (تُنشأ للمشاركة فقط، ليست نسخاً). */
    fun purgeOldExports(maxAgeMs: Long = 24L * 3_600_000L) { exportDir.listFiles()?.filter { clock() - it.lastModified() > maxAgeMs }?.forEach { it.delete() } }

    // ───── الصيانة ─────
    fun vacuumEligibility(db: DbId) = optimizer.vacuumEligibility(db)
    suspend fun maintain(action: MaintenanceAction, db: DbId): MaintenanceOutcome {
        val type = if (action == MaintenanceAction.QUICK_CHECK || action == MaintenanceAction.FULL_INTEGRITY_CHECK) ActivityType.INTEGRITY_CHECK else ActivityType.MAINTENANCE
        return tracked(type, db, "${action.name} ${db.fileName}", "maintain:${db.name}") {
            val o = optimizer.run(action, db)
            Done(o, before = o.bytesBefore, after = o.bytesAfter, freed = o.savedBytes, detail = o.detail, warn = !o.ok)
        }
    }

    // ───── النسخة المحمولة (.mgpb): شاملة، بكلمة مرور، مستقلة عن Keystore ─────
    fun portableList(): List<PortableBackupInfo> = portable.list()
    fun portableTransferPreview(groups: Set<DataGroup>): List<TransferLine> = portable.transferReport(groups)

    suspend fun portableCreate(req: PortableRequest): PortableBackupInfo =
        tracked(ActivityType.BACKUP, null, "portable backup (${req.groups.size} groups)", "backup:portable") { report ->
            val r = portable.create(req, report)
            Done(r, after = r.sizeBytes, detail = "file=${r.file.name} groups=${r.header.groups.joinToString()}")
        }

    /** إدخال ملف نسخة قادم من جهاز آخر؛ يتحقق من الرأس فقط (لا كلمة مرور بعد). */
    suspend fun portableImport(source: File): PortableBackupInfo = tracked(ActivityType.IMPORT, null, "import ${source.name}", "import:portable") {
        val r = portable.importFile(source); Done(r, after = r.sizeBytes, detail = r.file.name)
    }

    suspend fun portableDelete(info: PortableBackupInfo) = tracked(ActivityType.BACKUP_DELETE, null, "delete ${info.file.name}", "delete:portable") { portable.delete(info); Done(Unit, detail = info.file.name) }

    /** تحقق كامل من سلامة الملف وكلمة المرور دون فتح محتواه للمستخدم. */
    suspend fun portableVerify(info: PortableBackupInfo, password: CharArray): Boolean = tracked(ActivityType.BACKUP_VERIFY, null, "verify ${info.file.name}", "verify:portable") {
        try { portableCrypto.verify(info.file, password); Done(true, detail = "ok") }
        catch (e: WrongPasswordException) { Done(false, detail = "wrong password", warn = true) }
        catch (e: CorruptArchiveException) { Done(false, detail = "corrupt: ${e.message}", warn = true) }
    }

    /** يفتح النسخة (فك + تحقق من كل المداخل) لعرض محتوياتها وتخطيط الاستعادة. على المستدعي إغلاقها. */
    suspend fun portableOpen(info: PortableBackupInfo, password: CharArray): PortableBackupEngine.Opened = withContext(Dispatchers.IO) { portable.open(info, password) }
    suspend fun portablePlan(opened: PortableBackupEngine.Opened, request: PortableRestoreRequest): PortableRestorePlan = withContext(Dispatchers.IO) { portableRestore.plan(opened, request) }
    suspend fun portableRestore(opened: PortableBackupEngine.Opened, plan: PortableRestorePlan, request: PortableRestoreRequest): PortableRestoreResult =
        tracked(ActivityType.RESTORE, null, "portable restore (${plan.groups.size} groups)", "restore:portable") { report ->
            val r = portableRestore.execute(opened, plan, request, report)
            Done(r, rows = r.rows, detail = "dbs=${r.restoredTables.keys.joinToString { it.name }} files=${r.files} prefs=${r.prefsFiles} um+${r.umAdded}/skip ${r.umSkipped} safety=${r.safetyBackupIds.joinToString()}")
        }

    /** نسخة للمشاركة تحت cacheDir/exports (مسار FileProvider)؛ تُحذف تلقائياً مع [purgeOldExports]. */
    suspend fun portablePrepareShare(info: PortableBackupInfo): File = withContext(Dispatchers.IO) {
        exportDir.mkdirs(); File(exportDir, info.file.name).also { info.file.copyTo(it, overwrite = true) }
    }
    fun recoverPortableSwaps() { portableRestore.recoverFileSwaps(); portableRestore.purgeSafety() }

    // ───── النسخ المجدول ─────
    fun policy() = policyStore.get()
    fun setPolicy(p: LocalBackupPolicy) = policyStore.set(p)

    /** موعد استحقاق النسخة المجدولة لكل قاعدة مختارة؛ null = لم تُنسخ بعد (مستحقة). القاعدة الوحيدة للاستحقاق. */
    fun scheduledDueTimes(): Map<DbId, Long?> {
        val p = policyStore.get()
        val all = backups.list()
        return p.dbs.associateWith { db ->
            all.filter { it.db == db && it.note == SCHEDULED_NOTE && it.health != BackupHealth.CORRUPT }.maxOfOrNull { it.createdAt }
                ?.let { it + p.intervalDays * 86_400_000L }
        }
    }

    /** يُنفَّذ من العامل الدوري: ينشئ نسخة لكل قاعدة مستحقة ثم يقلّم المجدولة الزائدة فقط (لا يلمس نسخ المستخدم). يُرجع false إن كان المركز مشغولاً. */
    suspend fun runScheduledBackups(): Boolean {
        val p = policyStore.get()
        if (!p.enabled) return true
        for (db in p.dbs) {
            val due = scheduledDueTimes()[db]
            if (due != null && clock() < due) continue
            try { createBackup(db, note = SCHEDULED_NOTE) } catch (e: DbBusyException) { return false } catch (e: Exception) { continue }
            backups.list().filter { it.db == db && it.note == SCHEDULED_NOTE }.sortedByDescending { it.createdAt }.drop(p.keepScheduled).forEach { runCatching { backups.delete(it.id, force = true) } }
        }
        return true
    }

    companion object { const val SCHEDULED_NOTE = "scheduled"; private const val ACTIVITY_LIMIT = 300 }
}
