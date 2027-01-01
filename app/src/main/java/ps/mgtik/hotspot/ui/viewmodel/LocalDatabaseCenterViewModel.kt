package ps.mgtik.hotspot.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import ps.mgtik.hotspot.dbcenter.*
import ps.mgtik.hotspot.dbcenter.RestorePlan // يتقدّم على RestorePlan في حزمة viewmodel (BackupCenterViewModel)
import ps.mgtik.hotspot.dbcenter.portable.*
import java.io.File
import javax.inject.Inject

/** رسالة لمرة واحدة تُعرض في Snackbar. [kind] يحدد النص في الواجهة؛ [detail] نص تقني اختياري. */
data class DbcMessage(val kind: Kind, val detail: String? = null, val id: Long = System.nanoTime()) {
    enum class Kind { WRONG_PASSWORD, ARCHIVE_CORRUPT, PORTABLE_CREATED, PORTABLE_IMPORTED, PORTABLE_VERIFIED, PORTABLE_RESTORED, BAD_ARCHIVE_FILE, CLEANUP_DONE, BACKUP_DONE, VERIFY_OK, VERIFY_BAD, DELETED, RESTORE_DONE, EXPORT_DONE, MAINT_OK, MAINT_PROBLEM, BUSY, BLOCKED, NO_SPACE, SCHEMA, ROLLED_BACK, FAILED, NOTHING }
}

/** نسخة محمولة مفتوحة (بعد كلمة المرور) مع خيارات الاستعادة والخطة الحالية. */
data class PortableOpenState(
    val info: PortableBackupInfo, val manifest: PortableManifest, val selected: Set<DataGroup>,
    val plan: PortableRestorePlan? = null, val allowOtherAccount: Boolean = false, val confirmQueue: Boolean = false
)

data class DbcUi(
    val portable: List<PortableBackupInfo> = emptyList(),
    val portableOpen: PortableOpenState? = null,
    val portableResult: PortableRestoreResult? = null,
    val shareFile: File? = null,
    val loading: Boolean = true,
    val report: AnalysisReport? = null,
    val backups: List<LocalBackupRecord> = emptyList(),
    val suggestions: List<LocalBackupEngine.Suggestion> = emptyList(),
    val activity: List<ActivityEntry> = emptyList(),
    val busy: DbProgress? = null,
    val message: DbcMessage? = null,
    val cleanupPreview: CleanupPreview? = null,
    val cleanupValue: Int? = null,
    val restorePlan: RestorePlan? = null,
    val exportPreview: ExportPreview? = null,
    val exportResult: ExportResult? = null,
    val policy: LocalBackupPolicy = LocalBackupPolicy(),
    val retention: Map<String, Int> = emptyMap(),
    val lastOutcome: MaintenanceOutcome? = null,
    val eligibility: Map<DbId, OptimizeEngine.Eligibility> = emptyMap()
)

/**
 * حالة مركز قاعدة البيانات المحلية. كل العمليات تمر عبر [LocalDatabaseCenter] (قفل حصري + سجل نشاط + IO).
 * العمليات الطويلة تعمل في viewModelScope لكنها لا تُلغى بإغلاق الشاشة منطقياً: الاستعادة معاملة ذرّية تُكمل أو تتراجع كاملةً.
 */
@HiltViewModel
class LocalDatabaseCenterViewModel @Inject constructor(private val center: LocalDatabaseCenter) : ViewModel() {

    private val _ui = MutableStateFlow(DbcUi(policy = center.policy()))
    val ui: StateFlow<DbcUi> = _ui.asStateFlow()

    init {
        viewModelScope.launch { center.busy.collect { b -> _ui.update { it.copy(busy = b) } } }
        viewModelScope.launch { center.activityFeed.collect { a -> _ui.update { it.copy(activity = a) } } }
        viewModelScope.launch { center.recoverInterrupted(); center.refreshActivity(); withContext(Dispatchers.IO) { center.recoverPortableSwaps() } }
        refresh()
    }

    fun refresh(checkIntegrity: Boolean = true) {
        viewModelScope.launch {
            _ui.update { it.copy(loading = true) }
            try {
                val r = center.overview(checkIntegrity)
                // قراءات الملفات وSQLite خارج الخيط الرئيسي
                val (bk, sg, el) = withContext(Dispatchers.IO) {
                    Triple(center.backupList(), center.backupSuggestions(), DbId.entries.associateWith { center.vacuumEligibility(it) })
                }
                val pt = withContext(Dispatchers.IO) { center.portableList() }
                _ui.update { it.copy(loading = false, report = r, backups = bk, suggestions = sg, eligibility = el, portable = pt,
                    retention = center.rules().associate { rule -> rule.id to center.retentionValue(rule) }, policy = center.policy()) }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { _ui.update { it.copy(loading = false) }; fail(e) }
        }
    }

    fun consumeMessage() = _ui.update { it.copy(message = null) }
    private fun say(kind: DbcMessage.Kind, detail: String? = null) = _ui.update { it.copy(message = DbcMessage(kind, detail)) }

    private fun fail(e: Throwable) {
        when (e) {
            is DbBusyException -> say(DbcMessage.Kind.BUSY, e.activePhase)
            is DbCenterException -> when (e.code) {
                DbCenterException.Code.BLOCKED_BY_POLICY, DbCenterException.Code.INVALID_REQUEST, DbCenterException.Code.UNSUPPORTED -> say(DbcMessage.Kind.BLOCKED, e.message)
                DbCenterException.Code.NO_SPACE -> say(DbcMessage.Kind.NO_SPACE, e.message)
                DbCenterException.Code.SCHEMA_MISMATCH -> say(DbcMessage.Kind.SCHEMA, e.message)
                DbCenterException.Code.ROLLED_BACK -> say(DbcMessage.Kind.ROLLED_BACK, e.message)
                else -> say(DbcMessage.Kind.FAILED, e.message)
            }
            else -> say(DbcMessage.Kind.FAILED, e.message)
        }
    }

    private fun launchOp(block: suspend () -> Unit) { viewModelScope.launch { try { block() } catch (e: CancellationException) { throw e } catch (e: Exception) { fail(e) } } }

    // ───── التنظيف ─────
    fun previewCleanup(ruleId: String, value: Int? = null) = launchOp {
        val p = center.previewCleanup(ruleId, value)
        _ui.update { it.copy(cleanupPreview = p, cleanupValue = value) }
    }
    fun dismissCleanup() = _ui.update { it.copy(cleanupPreview = null, cleanupValue = null) }
    fun setRetention(ruleId: String, value: Int) {
        val rule = TableCatalog.rule(ruleId) ?: return
        center.setRetention(rule, value)
        _ui.update { it.copy(retention = it.retention + (ruleId to center.retentionValue(rule))) }
        previewCleanup(ruleId, null)
    }
    fun confirmCleanup() {
        val p = _ui.value.cleanupPreview ?: return
        _ui.update { it.copy(cleanupPreview = null) }
        launchOp {
            val r = center.runCleanup(p.ruleId)
            say(if (r.deletedRows == 0L) DbcMessage.Kind.NOTHING else DbcMessage.Kind.CLEANUP_DONE, r.deletedRows.toString())
            refresh(checkIntegrity = false)
        }
    }
    fun cleanOrphans(o: CleanupEngine.OrphanCheck) = launchOp { val n = center.cleanOrphans(o); say(DbcMessage.Kind.CLEANUP_DONE, n.toString()); refresh(false) }
    fun orphanChecks() = center.cleanup.orphanChecks

    // ───── النسخ والاستعادة ─────
    fun createBackup(db: DbId, tables: List<String> = emptyList()) = launchOp {
        val r = center.createBackup(db, tables)
        say(DbcMessage.Kind.BACKUP_DONE, r.id); refresh(false)
    }
    fun verifyBackup(id: String) = launchOp {
        val r = center.verifyBackup(id)
        say(if (r.health == BackupHealth.VERIFIED) DbcMessage.Kind.VERIFY_OK else DbcMessage.Kind.VERIFY_BAD, r.health.name); refresh(false)
    }
    fun deleteBackup(id: String, force: Boolean = false) = launchOp { center.deleteBackup(id, force); say(DbcMessage.Kind.DELETED); refresh(false) }
    fun planRestore(id: String, tables: List<String>? = null) = launchOp { _ui.update { it.copy(restorePlan = center.planRestore(id, tables)) } }
    fun dismissRestore() = _ui.update { it.copy(restorePlan = null) }
    fun confirmRestore() {
        val plan = _ui.value.restorePlan ?: return
        _ui.update { it.copy(restorePlan = null) }
        launchOp { val r = center.restore(plan); say(DbcMessage.Kind.RESTORE_DONE, r.safetyBackupId); refresh(true) }
    }
    fun setPolicy(p: LocalBackupPolicy, appContext: android.content.Context) {
        center.setPolicy(p); LocalDbBackupScheduler.apply(appContext, p.enabled)
        _ui.update { it.copy(policy = p) }
    }

    // ───── النسخة المحمولة ─────
    private var opened: PortableBackupEngine.Opened? = null

    fun transferPreview(groups: Set<DataGroup>) = center.portableTransferPreview(groups)

    /** [password] تُصفَّر بعد الاستعمال؛ لا تُحفظ في أي حالة. */
    fun createPortable(groups: Set<DataGroup>, password: CharArray, label: String?) = launchOp {
        try { val r = center.portableCreate(PortableRequest(password, groups, label)); say(DbcMessage.Kind.PORTABLE_CREATED, r.file.name); refresh(false) }
        finally { password.fill('\u0000') }
    }

    fun importPortable(uri: android.net.Uri, context: android.content.Context) = launchOp {
        val tmp = withContext(Dispatchers.IO) {
            val f = File(context.cacheDir, "import-${System.nanoTime()}.tmp")
            context.contentResolver.openInputStream(uri)?.use { i -> f.outputStream().use { o -> i.copyTo(o) } } ?: throw DbCenterException(DbCenterException.Code.INVALID_REQUEST, "cannot read the selected file")
            f
        }
        try { val r = center.portableImport(tmp); say(DbcMessage.Kind.PORTABLE_IMPORTED, r.file.name); refresh(false) }
        catch (e: CorruptArchiveException) { say(DbcMessage.Kind.BAD_ARCHIVE_FILE) }
        finally { tmp.delete() }
    }

    fun verifyPortable(info: PortableBackupInfo, password: CharArray) = launchOp {
        try { if (center.portableVerify(info, password)) say(DbcMessage.Kind.PORTABLE_VERIFIED) else say(DbcMessage.Kind.WRONG_PASSWORD) }
        finally { password.fill('\u0000') }
    }

    fun openPortable(info: PortableBackupInfo, password: CharArray) = launchOp {
        try {
            closePortableInternal()
            val o = center.portableOpen(info, password)
            opened = o
            val all = o.manifest.groups.mapNotNull { n -> DataGroup.entries.firstOrNull { it.name == n } }.toSet()
            _ui.update { it.copy(portableOpen = PortableOpenState(info, o.manifest, all)) }
            planPortable()
        } catch (e: WrongPasswordException) { say(DbcMessage.Kind.WRONG_PASSWORD) }
        catch (e: CorruptArchiveException) { say(DbcMessage.Kind.ARCHIVE_CORRUPT, e.message) }
        finally { password.fill('\u0000') }
    }

    private fun currentRequest(st: PortableOpenState) = PortableRestoreRequest(st.selected, st.allowOtherAccount, st.confirmQueue)

    private fun planPortable() = launchOp {
        val o = opened ?: return@launchOp; val st = _ui.value.portableOpen ?: return@launchOp
        val plan = center.portablePlan(o, currentRequest(st))
        _ui.update { it.copy(portableOpen = it.portableOpen?.copy(plan = plan)) }
    }

    fun togglePortableGroup(g: DataGroup) { _ui.update { u -> u.copy(portableOpen = u.portableOpen?.let { it.copy(selected = if (g in it.selected) it.selected - g else it.selected + g, plan = null) }) }; planPortable() }
    fun selectAllPortableGroups() { _ui.update { u -> u.copy(portableOpen = u.portableOpen?.let { st -> st.copy(selected = st.manifest.groups.mapNotNull { n -> DataGroup.entries.firstOrNull { it.name == n } }.toSet(), plan = null) }) }; planPortable() }
    fun setPortableAllowOtherAccount(v: Boolean) { _ui.update { u -> u.copy(portableOpen = u.portableOpen?.copy(allowOtherAccount = v, plan = null)) }; planPortable() }
    fun setPortableConfirmQueue(v: Boolean) { _ui.update { u -> u.copy(portableOpen = u.portableOpen?.copy(confirmQueue = v)) } }

    fun restorePortable() {
        val o = opened ?: return; val st = _ui.value.portableOpen ?: return; val plan = st.plan ?: return
        launchOp {
            val r = center.portableRestore(o, plan, currentRequest(st))
            closePortableInternal()
            _ui.update { it.copy(portableOpen = null, portableResult = r) }
            say(DbcMessage.Kind.PORTABLE_RESTORED); refresh(true)
        }
    }

    private fun closePortableInternal() { opened?.let { o -> Thread { o.close() }.start() }; opened = null }
    fun closePortable() { closePortableInternal(); _ui.update { it.copy(portableOpen = null) } }
    fun dismissPortableResult() = _ui.update { it.copy(portableResult = null) }
    fun deletePortable(info: PortableBackupInfo) = launchOp { center.portableDelete(info); say(DbcMessage.Kind.DELETED); refresh(false) }
    fun sharePortable(info: PortableBackupInfo) = launchOp { val f = center.portablePrepareShare(info); _ui.update { it.copy(shareFile = f) } }
    fun consumeShare() { _ui.update { it.copy(shareFile = null) } }

    override fun onCleared() { closePortableInternal(); super.onCleared() }

    // ───── التصدير ─────
    fun previewExport(req: ExportRequest) = launchOp { _ui.update { it.copy(exportPreview = center.previewExport(req), exportResult = null) } }
    fun dismissExport() = _ui.update { it.copy(exportPreview = null) }
    fun runExport() {
        val req = _ui.value.exportPreview?.request ?: return
        _ui.update { it.copy(exportPreview = null) }
        launchOp { val r = center.exportData(req); _ui.update { it.copy(exportResult = r) }; say(DbcMessage.Kind.EXPORT_DONE, r.file.name) }
    }
    fun consumeExportResult() { center.purgeOldExports(); _ui.update { it.copy(exportResult = null) } }

    // ───── الصيانة ─────
    fun maintain(action: MaintenanceAction, db: DbId) = launchOp {
        if (action == MaintenanceAction.CREATE_BACKUP) { createBackup(db); return@launchOp }
        val o = center.maintain(action, db)
        _ui.update { it.copy(lastOutcome = o) }
        say(if (o.ok) DbcMessage.Kind.MAINT_OK else DbcMessage.Kind.MAINT_PROBLEM, o.detail)
        refresh(false)
    }
}
