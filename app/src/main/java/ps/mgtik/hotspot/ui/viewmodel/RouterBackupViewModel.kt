package ps.mgtik.hotspot.ui.viewmodel

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import ps.mgtik.hotspot.data.routerbackup.*
import ps.mgtik.hotspot.domain.dbbackup.DbBackupException
import ps.mgtik.hotspot.domain.dbbackup.DbErr
import ps.mgtik.hotspot.domain.model.RouterConnectionState
import ps.mgtik.hotspot.domain.repository.IRouterStateManager
import ps.mgtik.hotspot.domain.routerbackup.*
import javax.inject.Inject

enum class RbNoticeKind { BACKUP_DONE, EXPORT_DONE, DOWNLOADED, UPLOADED, RESTORED, RESTORE_SUBMITTED, DELETED, DELETE_PARTIAL, ERROR }

data class RbNotice(val kind: RbNoticeKind, val arg: String? = null, val code: String? = null)

/** نموذج إنشاء نسخة: [kind] = BINARY (.backup) أو SCRIPT (.rsc). */
data class RbCreateForm(val kind: RouterFileKind, val name: String = "", val password: String = "", val includeSensitive: Boolean = false,
    /** وحدة التخزين على الراوتر ("" = الجذر). */
    val directory: String = "", val downloadAfter: Boolean = true)

data class RbRestoreConfirm(val file: RouterBackupFile, val password: String = "")

data class RouterBackupUiState(
    val files: List<RouterBackupFile> = emptyList(),
    val stats: RouterBackupListing.Stats = RouterBackupListing.stats(emptyList()),
    val info: RouterBackupInfo? = null,
    val loading: Boolean = false,
    /** رمز آخر فشل قراءة (DbErr/RbErr) ونصه؛ null = لا فشل. */
    val errorCode: String? = null,
    val errorMessage: String? = null,
    val connection: RouterConnectionState? = null,
    val active: RbProgress? = null,
    val operations: List<RbOperation> = emptyList(),
    val selected: Set<String> = emptySet(),
    val notice: RbNotice? = null,
    val createForm: RbCreateForm? = null,
    val restoreConfirm: RbRestoreConfirm? = null,
    val deleteConfirm: Boolean = false,
    val overwriteName: String? = null,
    val lastBackupSeconds: Long? = null,
    /** ملف أُنشئ للتو وينتظر اختيار مكان حفظه على الهاتف. */
    val pendingDownload: String? = null
)

/**
 * شاشة «Router Backup»: ملفات .backup/.rsc على الراوتر حصراً. العمليات تعمل على نطاق العملية ([DbBackupScope]) فلا يقطعها إغلاق الشاشة
 * (قطع استعادة/رفع وسط التنفيذ أخطر من إكماله). بعد كل عملية تُحدَّث القائمة من الراوتر.
 */
@HiltViewModel
class RouterBackupViewModel @Inject constructor(
    @ApplicationContext private val ctx: Context,
    private val service: RouterBackupService,
    guard: RouterBackupGuard,
    log: RouterBackupLog,
    routerState: IRouterStateManager
) : ViewModel() {

    private data class Local(
        val files: List<RouterBackupFile> = emptyList(), val info: RouterBackupInfo? = null, val loading: Boolean = false,
        val errorCode: String? = null, val errorMessage: String? = null, val selected: Set<String> = emptySet(),
        val notice: RbNotice? = null, val createForm: RbCreateForm? = null, val restoreConfirm: RbRestoreConfirm? = null,
        val deleteConfirm: Boolean = false, val overwriteName: String? = null, val pendingDownload: String? = null
    )

    private val local = MutableStateFlow(Local())
    private var pendingUpload: Uri? = null

    val ui: StateFlow<RouterBackupUiState> = combine(local, guard.active, log.operations, routerState.status) { l, a, ops, r ->
        RouterBackupUiState(
            files = l.files, stats = RouterBackupListing.stats(l.files), info = l.info, loading = l.loading,
            errorCode = l.errorCode, errorMessage = l.errorMessage, connection = r.state, active = a, operations = ops,
            selected = l.selected.filter { n -> l.files.any { it.name == n } }.toSet(), notice = l.notice,
            createForm = l.createForm, restoreConfirm = l.restoreConfirm, deleteConfirm = l.deleteConfirm, overwriteName = l.overwriteName,
            lastBackupSeconds = l.files.mapNotNull { it.createdAtSeconds }.maxOrNull(), pendingDownload = l.pendingDownload
        )
    }.flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), RouterBackupUiState())

    init { refresh() }

    // ───────────── قراءة ─────────────

    fun refresh() {
        if (local.value.loading) return
        viewModelScope.launch {
            local.update { it.copy(loading = true) }
            try {
                val info = service.info()
                val files = service.list()
                local.update { it.copy(info = info, files = files, loading = false, errorCode = null, errorMessage = null) }
            } catch (e: DbBackupException) {
                local.update { it.copy(loading = false, errorCode = e.code, errorMessage = e.message) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                local.update { it.copy(loading = false, errorCode = DbErr.ROUTER, errorMessage = e.message) }
            }
        }
    }

    // ───────────── تحديد وحوارات ─────────────

    fun toggle(name: String) = local.update { it.copy(selected = if (name in it.selected) it.selected - name else it.selected + name) }
    fun clearSelection() = local.update { it.copy(selected = emptySet()) }
    fun consumeNotice() = local.update { it.copy(notice = null) }
    fun dismissDialogs() { pendingUpload = null; local.update { it.copy(createForm = null, restoreConfirm = null, deleteConfirm = false, overwriteName = null) } }

    // ───────────── إنشاء ─────────────

    fun openCreate(kind: RouterFileKind) = local.update {
        it.copy(createForm = RbCreateForm(kind, directory = RouterStorageRules.defaultPath(it.info?.storage.orEmpty())))
    }
    fun consumePendingDownload() = local.update { it.copy(pendingDownload = null) }
    fun updateCreate(transform: (RbCreateForm) -> RbCreateForm) = local.update { s -> s.copy(createForm = s.createForm?.let(transform)) }

    fun confirmCreate() {
        val f = local.value.createForm ?: return
        local.update { it.copy(createForm = null) }
        launchOp {
            val name = f.name.trim().ifEmpty { null }
            val file = when (f.kind) {
                RouterFileKind.BINARY -> service.createBackup(name, f.password.ifEmpty { null }, f.directory)
                RouterFileKind.SCRIPT -> service.exportConfig(name, f.includeSensitive, f.directory)
            }
            // يُضاف فوراً كي يجده التنزيل قبل اكتمال تحديث القائمة
            local.update { s ->
                s.copy(
                    files = RouterBackupListing.sort(s.files.filterNot { it.name == file.name } + file),
                    pendingDownload = if (f.downloadAfter) file.name else null
                )
            }
            RbNotice(if (f.kind == RouterFileKind.BINARY) RbNoticeKind.BACKUP_DONE else RbNoticeKind.EXPORT_DONE, file.name)
        }
    }

    // ───────────── تنزيل إلى الهاتف ─────────────

    fun downloadTo(name: String, uri: Uri) {
        val file = local.value.files.firstOrNull { it.name == name } ?: return
        launchOp {
            val out = ctx.contentResolver.openOutputStream(uri, "w") ?: throw DbBackupException(DbErr.TRANSFER, "cannot open destination")
            val r = out.use { service.download(file, it) }
            RbNotice(RbNoticeKind.DOWNLOADED, r.sha256.take(12))
        }
    }

    // ───────────── رفع من الهاتف ─────────────

    fun uploadFrom(uri: Uri) = doUpload(uri, overwrite = false)

    fun confirmOverwrite() {
        val uri = pendingUpload ?: return
        local.update { it.copy(overwriteName = null) }
        doUpload(uri, overwrite = true)
    }

    private fun doUpload(uri: Uri, overwrite: Boolean) {
        launchOp {
            var name = "backup.backup"
            ctx.contentResolver.query(uri, null, null, null, null)?.use { c ->
                if (c.moveToFirst()) { val n = c.getColumnIndex(OpenableColumns.DISPLAY_NAME); if (n >= 0) name = c.getString(n) ?: name }
            }
            val input = ctx.contentResolver.openInputStream(uri) ?: throw DbBackupException(DbErr.TRANSFER, "cannot open file")
            when (val r = input.use { service.upload(name, it, overwrite) }) {
                is UploadResult.Uploaded -> { pendingUpload = null; RbNotice(RbNoticeKind.UPLOADED, r.file.name) }
                is UploadResult.NeedsOverwrite -> { pendingUpload = uri; local.update { it.copy(overwriteName = r.name) }; null }
            }
        }
    }

    // ───────────── استعادة ─────────────

    fun requestRestore(name: String) {
        val f = local.value.files.firstOrNull { it.name == name } ?: return
        local.update { it.copy(restoreConfirm = RbRestoreConfirm(f)) }
    }

    fun setRestorePassword(p: String) = local.update { s -> s.copy(restoreConfirm = s.restoreConfirm?.copy(password = p)) }

    fun confirmRestore() {
        val c = local.value.restoreConfirm ?: return
        local.update { it.copy(restoreConfirm = null) }
        launchOp {
            val r = service.restore(c.file, c.password.ifEmpty { null }, confirmed = true)
            RbNotice(if (r.connectionLost) RbNoticeKind.RESTORE_SUBMITTED else RbNoticeKind.RESTORED, r.safetyBackup)
        }
    }

    // ───────────── حذف ─────────────

    fun requestDelete() = local.update { it.copy(deleteConfirm = true) }

    fun confirmDelete() {
        val names = local.value.selected
        val files = local.value.files.filter { it.name in names }
        local.update { it.copy(deleteConfirm = false, selected = emptySet()) }
        launchOp {
            val res = service.delete(files)
            val ok = res.values.count { it }
            if (ok == files.size) RbNotice(RbNoticeKind.DELETED, ok.toString()) else RbNotice(RbNoticeKind.DELETE_PARTIAL, "$ok/${files.size}")
        }
    }

    // ───────────── داخلي ─────────────

    private fun notify(n: RbNotice) = local.update { it.copy(notice = n) }

    private fun launchOp(block: suspend () -> RbNotice?) {
        DbBackupScope.scope.launch {
            try {
                block()?.let { notify(it) }
            } catch (e: DbBackupException) {
                notify(RbNotice(RbNoticeKind.ERROR, e.message, e.code))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                notify(RbNotice(RbNoticeKind.ERROR, e.message, null))
            }
            // الاستعادة تعيد تشغيل الراوتر: التحديث قد يفشل مؤقتاً ويُعرض كخطأ قراءة عادي
            local.update { it.copy(loading = false) }
            refresh()
        }
    }
}
