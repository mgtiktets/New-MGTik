package ps.mgtik.hotspot.ui.viewmodel

import android.content.Context
import android.net.Uri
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
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import ps.mgtik.hotspot.data.dbbackup.DbOperationGuard
import ps.mgtik.hotspot.data.routerbackup.RouterBackupGuard
import ps.mgtik.hotspot.data.weblogin.WebLoginBackupService
import ps.mgtik.hotspot.data.weblogin.WebLoginStore
import ps.mgtik.hotspot.domain.dbbackup.DbBackupException
import ps.mgtik.hotspot.domain.dbbackup.DbErr
import ps.mgtik.hotspot.domain.model.RouterConnectionState
import ps.mgtik.hotspot.domain.repository.IRouterStateManager
import ps.mgtik.hotspot.domain.routerbackup.RbOp
import ps.mgtik.hotspot.domain.routerbackup.RbProgress
import ps.mgtik.hotspot.domain.weblogin.*
import javax.inject.Inject

/** ما تُعيد «إعادة المحاولة» تنفيذه بعد فشل. */
sealed interface WlRetry {
    data object Backup : WlRetry
    data class Restore(val entryId: String) : WlRetry
}

enum class WlOk { BACKUP, RESTORE, DELETED, EXPORTED }

/** نتيجة آخر عملية، تبقى ظاهرة حتى يُغلقها المستخدم أو تبدأ عملية جديدة. */
sealed interface WlResult {
    data class Ok(val kind: WlOk, val arg: String = "") : WlResult
    data class Failed(val code: String?, val detail: String?, val retry: WlRetry?) : WlResult
}

/** نافذة تأكيد الاستعادة: المحتوى يُفحص محلياً أولاً؛ الفحص الفاشل يمنع التأكيد. */
data class WlRestorePlan(val entry: WlTimelineEntry, val manifest: WlManifest? = null, val errorCode: String? = null, val errorDetail: String? = null)

data class WlUiState(
    val dirText: String = WebLoginRules.DEFAULT_DIR,
    val dirValid: Boolean = true,
    val suggestions: List<String> = emptyList(),
    val detecting: Boolean = false,
    val timeline: List<WlTimelineEntry> = emptyList(),
    /** أسماء ملفات ZIP الموجودة فعلاً في مجلد التطبيق. */
    val present: Set<String> = emptySet(),
    /** عملية جارية الآن (من أي شاشة نسخ). */
    val busy: Boolean = false,
    val progress: RbProgress? = null,
    val connected: Boolean = false,
    val result: WlResult? = null,
    val restorePlan: WlRestorePlan? = null,
    val deleteTarget: WlTimelineEntry? = null
)

/**
 * تبويب «صفحات الدخول» في مركز النسخ الاحتياطي. العمليات تعمل على [DbBackupScope] فلا يقطعها إغلاق الشاشة (قطع الاستعادة وسط التنفيذ أخطر
 * من إكمالها). القفل الحقيقي في الخدمة ([RouterBackupGuard])؛ [busy] هنا لتعطيل الأزرار فقط.
 */
@HiltViewModel
class WebLoginBackupViewModel @Inject constructor(
    @ApplicationContext private val ctx: Context,
    private val service: WebLoginBackupService,
    private val store: WebLoginStore,
    routerGuard: RouterBackupGuard,
    dbGuard: DbOperationGuard,
    routerState: IRouterStateManager
) : ViewModel() {

    private data class Local(
        val dirText: String, val suggestions: List<String> = emptyList(), val detecting: Boolean = false, val running: Boolean = false,
        val result: WlResult? = null, val restorePlan: WlRestorePlan? = null, val deleteTarget: WlTimelineEntry? = null
    )

    private val local = MutableStateFlow(Local(dirText = store.routerDir))

    val ui: StateFlow<WlUiState> = combine(local, store.timeline, routerGuard.active, dbGuard.active, routerState.status) { l, tl, r, d, st ->
        WlUiState(
            dirText = l.dirText, dirValid = WebLoginRules.normalizeDir(l.dirText) != null, suggestions = l.suggestions, detecting = l.detecting,
            timeline = tl, present = tl.filter { it.kind != WlKind.RESTORE && store.exists(it.fileName) }.map { it.fileName }.toSet(),
            busy = l.running || r != null || d != null, progress = r?.takeIf { it.op == RbOp.WEBLOGIN_BACKUP || it.op == RbOp.WEBLOGIN_RESTORE },
            connected = st.state == RouterConnectionState.CONNECTED, result = l.result, restorePlan = l.restorePlan, deleteTarget = l.deleteTarget
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), WlUiState(dirText = store.routerDir))

    // ───────────── المسار ─────────────

    fun onDirChange(text: String) {
        local.update { it.copy(dirText = text) }
        WebLoginRules.normalizeDir(text)?.let { store.routerDir = it }
    }

    fun detect() {
        if (local.value.detecting) return
        local.update { it.copy(detecting = true) }
        viewModelScope.launch {
            try {
                val dirs = service.detectDirs()
                local.update { it.copy(suggestions = dirs, detecting = false) }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { local.update { it.copy(detecting = false, result = failure(e, null)) } }
        }
    }

    // ───────────── نسخ ─────────────

    fun backup() {
        val dir = WebLoginRules.normalizeDir(local.value.dirText) ?: return
        launchOp(WlRetry.Backup) { val e = service.backup(dir); WlResult.Ok(WlOk.BACKUP, e.fileName) }
    }

    // ───────────── استعادة ─────────────

    fun requestRestore(entry: WlTimelineEntry) {
        local.update { it.copy(restorePlan = WlRestorePlan(entry)) }
        viewModelScope.launch {
            val plan = try { WlRestorePlan(entry, manifest = service.inspect(entry)) }
            catch (e: DbBackupException) { WlRestorePlan(entry, errorCode = e.code, errorDetail = e.message) }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { WlRestorePlan(entry, errorCode = DbErr.CORRUPT, errorDetail = e.message) }
            local.update { s -> if (s.restorePlan?.entry?.id == entry.id) s.copy(restorePlan = plan) else s }
        }
    }

    fun confirmRestore() {
        val plan = local.value.restorePlan ?: return
        if (plan.manifest == null) return
        local.update { it.copy(restorePlan = null) }
        runRestore(plan.entry)
    }

    private fun runRestore(entry: WlTimelineEntry) =
        launchOp(WlRetry.Restore(entry.id)) { val r = service.restore(entry, confirmed = true); WlResult.Ok(WlOk.RESTORE, r.fileCount.toString()) }

    fun dismissRestore() = local.update { it.copy(restorePlan = null) }

    // ───────────── إدارة النسخ ─────────────

    fun requestDelete(entry: WlTimelineEntry) = local.update { it.copy(deleteTarget = entry) }
    fun dismissDelete() = local.update { it.copy(deleteTarget = null) }

    fun confirmDelete() {
        val e = local.value.deleteTarget ?: return
        local.update { it.copy(deleteTarget = null) }
        if (ui.value.busy) return
        viewModelScope.launch {
            val ok = withContext(Dispatchers.IO) { runCatching { store.deleteCopy(e) }.getOrDefault(false) }
            local.update { it.copy(result = if (ok) WlResult.Ok(WlOk.DELETED, e.fileName) else WlResult.Failed(DbErr.ROUTER, null, null)) }
        }
    }

    /** نسخة ZIP إلى ملف يختاره المستخدم (SAF). النسخة المحلية الأصلية تبقى. */
    fun exportTo(entry: WlTimelineEntry, uri: Uri) {
        viewModelScope.launch {
            val r = try {
                withContext(Dispatchers.IO) {
                    val src = store.zipFile(entry.fileName)
                    val out = ctx.contentResolver.openOutputStream(uri, "w") ?: throw DbBackupException(DbErr.TRANSFER, "cannot open destination")
                    out.use { o -> src.inputStream().use { it.copyTo(o) } }
                }
                WlResult.Ok(WlOk.EXPORTED, entry.fileName)
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { failure(e, null) }
            local.update { it.copy(result = r) }
        }
    }

    // ───────────── نتيجة / إعادة المحاولة ─────────────

    fun dismissResult() = local.update { it.copy(result = null) }

    fun retry() {
        val f = local.value.result as? WlResult.Failed ?: return
        when (val r = f.retry) {
            WlRetry.Backup -> backup()
            is WlRetry.Restore -> store.timeline.value.firstOrNull { it.id == r.entryId }?.let { requestRestore(it) }
            null -> Unit
        }
    }

    // ───────────── داخلي ─────────────

    private fun failure(e: Exception, retry: WlRetry?): WlResult.Failed = WlResult.Failed((e as? DbBackupException)?.code, e.message, retry)

    private fun launchOp(retry: WlRetry, block: suspend () -> WlResult) {
        if (local.value.running) return
        local.update { it.copy(running = true, result = null) }
        DbBackupScope.scope.launch {
            val r = try { block() }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { failure(e, retry) }
            finally { local.update { it.copy(running = false) } }
            local.update { it.copy(result = r) }
        }
    }
}
