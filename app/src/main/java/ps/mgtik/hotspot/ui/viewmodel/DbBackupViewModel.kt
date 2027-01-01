package ps.mgtik.hotspot.ui.viewmodel

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import ps.mgtik.hotspot.data.dbbackup.*
import ps.mgtik.hotspot.domain.dbbackup.*
import ps.mgtik.hotspot.domain.model.RouterConnectionState
import ps.mgtik.hotspot.domain.repository.IRouterStateManager
import javax.inject.Inject

/** نطاق على مستوى العملية: استعادة/نسخ جارٍ لا يُقطع بمغادرة الشاشة (قطع الاستعادة وسط التنفيذ أخطر من إكمالها). */
object DbBackupScope { val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default) }

enum class Notice { BACKUP_DONE, BACKUP_EXISTS, UPLOAD_DONE, UPLOAD_PARTIAL, RESTORE_DONE, DELETED, EXPORTED, IMPORTED, OPTIMIZED, HEALTH_OK, HEALTH_BAD, ERROR }

data class UiNotice(val kind: Notice, val arg: String? = null, val code: String? = null)
data class RestoreConfirm(val record: BackupRecord, val warnings: List<String>, val blockedCode: String?, val blockedReason: String?)
data class OverwriteConfirm(val ids: List<String>, val names: List<String>)

data class DbBackupUiState(
    val backups: List<BackupRecord> = emptyList(),
    val selected: Set<String> = emptySet(),
    val settings: BackupSettings = BackupSettings(),
    val operations: List<DbOperation> = emptyList(),
    val probe: RouterProbe? = null,
    val probeLoading: Boolean = false,
    val probeError: String? = null,
    val probeMessage: String? = null,
    val connection: RouterConnectionState? = null,
    val active: OpProgress? = null,
    val nextRunMillis: Long? = null,
    val usedBytes: Long = 0L,
    val lastBackupMillis: Long? = null,
    val lastMaintenanceMillis: Long? = null,
    val notice: UiNotice? = null,
    val restoreConfirm: RestoreConfirm? = null,
    val overwriteConfirm: OverwriteConfirm? = null,
    val deleteConfirm: Boolean = false,
    val health: HealthReport? = null
)

@HiltViewModel
class DbBackupViewModel @Inject constructor(
    @ApplicationContext private val ctx: Context,
    private val backups: UmBackupService,
    private val restoreSvc: UmRestoreService,
    private val uploadSvc: UmUploadService,
    private val maint: UmMaintenanceService,
    repo: BackupRepo,
    opLog: OperationLog,
    private val store: BackupSettingsStore,
    private val scheduler: BackupScheduler,
    guard: DbOperationGuard,
    private val vault: BackupVault,
    routerState: IRouterStateManager,
    private val clock: DbClock
) : ViewModel() {

    private data class Local(
        val selected: Set<String> = emptySet(), val probe: RouterProbe? = null, val probeLoading: Boolean = false, val probeError: String? = null, val probeMessage: String? = null,
        val notice: UiNotice? = null, val restoreConfirm: RestoreConfirm? = null, val overwriteConfirm: OverwriteConfirm? = null,
        val deleteConfirm: Boolean = false, val health: HealthReport? = null
    )

    private val local = MutableStateFlow(Local())

    private val data = combine(repo.observe(), store.settings, opLog.observe(100)) { b, s, o -> Triple(b, s, o) }
    private val live = combine(guard.active, routerState.status, local) { a, r, l -> Triple(a, r.state, l) }

    val ui: StateFlow<DbBackupUiState> = combine(data, live) { (b, s, o), (a, conn, l) ->
        DbBackupUiState(
            backups = b,
            selected = l.selected.filter { id -> b.any { it.id == id } }.toSet(),
            settings = s, operations = o, probe = l.probe, probeLoading = l.probeLoading, probeError = l.probeError, probeMessage = l.probeMessage,
            connection = conn, active = a, nextRunMillis = scheduler.nextRunMillis(), usedBytes = vault.usedBytes(),
            lastBackupMillis = b.filter { it.status == BackupStatus.READY }.maxOfOrNull { it.createdAtMillis },
            lastMaintenanceMillis = o.firstOrNull { (it.type == OpType.OPTIMIZE || it.type == OpType.HEALTH_CHECK) && it.result == OpResult.SUCCESS }?.startedAtMillis,
            notice = l.notice, restoreConfirm = l.restoreConfirm, overwriteConfirm = l.overwriteConfirm, deleteConfirm = l.deleteConfirm, health = l.health
        )
    }.flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), DbBackupUiState())

    init { refresh() }

    // ---------- معلومات الراوتر ----------
    fun refresh() {
        viewModelScope.launch {
            local.update { it.copy(probeLoading = true) }
            try {
                val p = maint.info()
                local.update { it.copy(probe = p, probeError = null, probeMessage = null, probeLoading = false) }
            } catch (e: DbBackupException) {
                local.update { it.copy(probe = null, probeError = e.code, probeMessage = e.message, probeLoading = false) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // استثناء غير مصنَّف لا يجوز أن يُسقط التطبيق؛ يُعرض سببه
                local.update { it.copy(probe = null, probeError = DbErr.ROUTER, probeMessage = e.message, probeLoading = false) }
            }
        }
    }

    // ---------- تحديد ----------
    fun toggle(id: String) = local.update { it.copy(selected = if (id in it.selected) it.selected - id else it.selected + id) }
    fun clearSelection() = local.update { it.copy(selected = emptySet()) }
    fun selectAll(ids: Collection<String>) = local.update { it.copy(selected = ids.toSet()) }
    fun consumeNotice() = local.update { it.copy(notice = null) }
    fun dismissDialogs() = local.update { it.copy(restoreConfirm = null, overwriteConfirm = null, deleteConfirm = false, health = null) }

    // ---------- النسخ ----------
    fun createBackup() = launchOp {
        val r = backups.create(BackupType.MANUAL)
        UiNotice(if (r is CreateResult.Created) Notice.BACKUP_DONE else Notice.BACKUP_EXISTS, r.record.name)
    }

    // ---------- الرفع إلى الراوتر (لا يطبّق النسخة) ----------
    fun uploadSelected() = uploadIds(local.value.selected.toList(), emptySet())

    fun confirmOverwrite() {
        val c = local.value.overwriteConfirm ?: return
        local.update { it.copy(overwriteConfirm = null) }
        uploadIds(c.ids, c.names.toSet())
    }

    private fun uploadIds(ids: List<String>, confirmed: Set<String>) = launchOp {
        val res = uploadSvc.upload(ids, confirmed)
        val needs = res.filter { it.status == UploadStatus.NEEDS_OVERWRITE_CONFIRM }
        if (needs.isNotEmpty()) local.update { it.copy(overwriteConfirm = OverwriteConfirm(needs.map { n -> n.id }, needs.map { n -> n.name })) }
        val ok = res.count { it.status == UploadStatus.UPLOADED }
        val failed = res.firstOrNull { it.status == UploadStatus.FAILED }
        when {
            failed != null -> UiNotice(Notice.UPLOAD_PARTIAL, failed.error, null)
            needs.isNotEmpty() && ok == 0 -> null
            else -> UiNotice(Notice.UPLOAD_DONE, ok.toString())
        }
    }

    // ---------- الاستعادة ----------
    fun requestRestore(id: String) {
        viewModelScope.launch {
            try {
                val (rec, check) = restoreSvc.preflight(id)
                val c = when (check) {
                    is RestoreCheck.Ok -> RestoreConfirm(rec, check.warnings, null, null)
                    is RestoreCheck.Blocked -> RestoreConfirm(rec, emptyList(), check.code, check.reason)
                }
                local.update { it.copy(restoreConfirm = c) }
            } catch (e: DbBackupException) { notify(UiNotice(Notice.ERROR, e.message, e.code)) }
        }
    }

    fun confirmRestore() {
        val c = local.value.restoreConfirm ?: return
        if (c.blockedCode != null) return
        local.update { it.copy(restoreConfirm = null) }
        launchOp {
            val r = restoreSvc.restore(c.record.id, confirmed = true)
            UiNotice(Notice.RESTORE_DONE, r.safetyBackupName)
        }
    }

    // ---------- حذف / تصدير / استيراد ----------
    fun requestDelete() = local.update { it.copy(deleteConfirm = true) }

    fun confirmDelete() {
        val ids = local.value.selected.toList()
        local.update { it.copy(deleteConfirm = false, selected = emptySet()) }
        launchOp { val res = backups.delete(ids); UiNotice(Notice.DELETED, res.values.count { it }.toString()) }
    }

    fun exportTo(id: String, uri: Uri) = launchOp {
        val out = ctx.contentResolver.openOutputStream(uri, "w") ?: throw DbBackupException(DbErr.TRANSFER, "cannot open destination")
        out.use { backups.export(id, it) }
        UiNotice(Notice.EXPORTED)
    }

    fun importFrom(uri: Uri) = launchOp {
        var name = "backup.umb"; var size: Long? = null
        ctx.contentResolver.query(uri, null, null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                val n = c.getColumnIndex(OpenableColumns.DISPLAY_NAME); val z = c.getColumnIndex(OpenableColumns.SIZE)
                if (n >= 0) name = c.getString(n) ?: name
                if (z >= 0 && !c.isNull(z)) size = c.getLong(z)
            }
        }
        val input = ctx.contentResolver.openInputStream(uri) ?: throw DbBackupException(DbErr.TRANSFER, "cannot open file")
        val rec = input.use { backups.importFile(name, it, size) }
        UiNotice(Notice.IMPORTED, rec.name)
    }

    // ---------- صيانة ----------
    fun optimize() = launchOp {
        val r = maint.optimize()
        UiNotice(Notice.OPTIMIZED, r.safetyBackupName)
    }

    fun healthCheck() = launchOp {
        val rep = maint.healthCheck()
        local.update { it.copy(health = rep) }
        UiNotice(if (rep.ok) Notice.HEALTH_OK else Notice.HEALTH_BAD)
    }

    // ---------- إعدادات ----------
    fun updateSettings(transform: (BackupSettings) -> BackupSettings) {
        store.update(clock.now(), transform)
        scheduler.reschedule()
    }

    // ---------- داخلي ----------
    private fun notify(n: UiNotice) = local.update { it.copy(notice = n) }

    private fun launchOp(block: suspend () -> UiNotice?) {
        DbBackupScope.scope.launch {
            try {
                block()?.let { notify(it) }
            } catch (e: DbBackupException) {
                notify(UiNotice(Notice.ERROR, e.message, e.code))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                notify(UiNotice(Notice.ERROR, e.message, null))
            }
            refresh()
        }
    }
}
