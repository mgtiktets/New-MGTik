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
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import ps.mgtik.hotspot.data.backuppolicy.*
import ps.mgtik.hotspot.data.dbbackup.DbOperationGuard
import ps.mgtik.hotspot.data.dbbackup.UmBackupService
import ps.mgtik.hotspot.data.dbbackup.UmRestoreService
import ps.mgtik.hotspot.data.routerbackup.RouterBackupGuard
import ps.mgtik.hotspot.data.routerbackup.RouterBackupService
import ps.mgtik.hotspot.data.routerbackup.UploadResult
import ps.mgtik.hotspot.domain.backuppolicy.*
import ps.mgtik.hotspot.domain.dbbackup.DbBackupException
import ps.mgtik.hotspot.domain.dbbackup.DbClock
import ps.mgtik.hotspot.domain.dbbackup.DbErr
import ps.mgtik.hotspot.domain.dbbackup.OpProgress
import ps.mgtik.hotspot.domain.model.RouterConnectionState
import ps.mgtik.hotspot.domain.repository.IRouterStateManager
import ps.mgtik.hotspot.domain.routerbackup.RbProgress
import ps.mgtik.hotspot.domain.routerbackup.RouterBackupFile
import ps.mgtik.hotspot.domain.routerbackup.RouterBackupRules
import ps.mgtik.hotspot.domain.routerbackup.RouterFileKind
import java.time.ZoneId
import javax.inject.Inject

enum class CenterNoticeKind {
    RUN_OK, RUN_PARTIAL, RUN_FAILED, RUN_OFFLINE, RUN_BUSY, POLICY_SAVED, POLICY_DELETED, TEMPLATE_SAVED, FOLDER_SET,
    COPIED, DELETED, DELETE_PARTIAL, RESTORED, RESTORE_SUBMITTED, EXPORTED, ERROR
}

data class CenterNotice(val kind: CenterNoticeKind, val arg: String? = null, val code: String? = null)

/** نموذج تحرير سياسة (جديدة أو قائمة). [policy] هو المسوّدة؛ [isNew] يميّز الإنشاء عن التعديل؛ [saveAsTemplate] اسم قالب اختياري. */
data class PolicyDraft(val policy: BackupPolicy, val isNew: Boolean, val issues: List<PolicyIssue> = emptyList(), val templateName: String = "")

/** نسخة سريعة من قالب بلا حفظ سياسة. */
data class QuickDraft(val templateId: String, val kinds: Set<BackupKind>, val destinations: BackupDestinations, val includeSensitive: Boolean, val saveAsPolicy: Boolean)

data class RestorePlan(val item: CatalogItem, val advice: RestoreAdvice, val password: String = "")

data class CenterUiState(
    val loading: Boolean = false,
    val inventory: InventoryState = InventoryState(),
    val policies: List<BackupPolicy> = emptyList(),
    val userTemplates: List<BackupTemplate> = emptyList(),
    val runs: List<PolicyRun> = emptyList(),
    val alerts: List<BackupAlert> = emptyList(),
    val defaultFolder: LocalDestination = LocalDestination(),
    val connection: RouterConnectionState? = null,
    val busy: Boolean = false,
    val progress: String? = null,
    val notice: CenterNotice? = null,
    val policyDraft: PolicyDraft? = null,
    val quickDraft: QuickDraft? = null,
    val restorePlan: RestorePlan? = null,
    val deleteTarget: CatalogItem? = null,
    val nowMillis: Long = 0L
)

/**
 * مركز النسخ الاحتياطي: حالة واحدة لكل التبويبات (الرئيسية/المكتبة/السياسات). العمليات الطويلة تعمل على [DbBackupScope] فلا يقطعها
 * إغلاق الشاشة (قطع الاستعادة وسط التنفيذ أخطر من إكمالها). بعد كل عملية يُعاد بناء الفهرس من المصادر الفعلية.
 */
@HiltViewModel
class BackupCenterViewModel @Inject constructor(
    @ApplicationContext private val ctx: Context,
    private val store: BackupPolicyStore,
    private val manager: BackupPolicyManager,
    private val runner: BackupPolicyRunner,
    private val inventory: BackupInventory,
    private val health: BackupHealthService,
    private val folder: LocalBackupFolder,
    private val router: RouterBackupService,
    private val um: UmBackupService,
    private val umRestore: UmRestoreService,
    private val clock: DbClock,
    umGuard: DbOperationGuard,
    routerGuard: RouterBackupGuard,
    routerState: IRouterStateManager
) : ViewModel() {

    private data class Local(
        val loading: Boolean = false, val inventory: InventoryState = InventoryState(), val alerts: List<BackupAlert> = emptyList(),
        val busy: Boolean = false, val notice: CenterNotice? = null, val policyDraft: PolicyDraft? = null, val quickDraft: QuickDraft? = null,
        val restorePlan: RestorePlan? = null, val deleteTarget: CatalogItem? = null
    )

    private val local = MutableStateFlow(Local())
    private val live = combine(umGuard.active, routerGuard.active, routerState.status) { u, r, s -> Triple(u, r, s.state) }
    private val persisted = combine(store.policies, store.userTemplates, store.runs, store.defaultFolder) { p, t, r, f -> arrayOf<Any>(p, t, r, f) }

    @Suppress("UNCHECKED_CAST")
    val ui: StateFlow<CenterUiState> = combine(local, persisted, live) { l, d, (u, r, conn) ->
        CenterUiState(
            loading = l.loading, inventory = l.inventory, policies = d[0] as List<BackupPolicy>, userTemplates = d[1] as List<BackupTemplate>,
            runs = d[2] as List<PolicyRun>, alerts = l.alerts, defaultFolder = d[3] as LocalDestination, connection = conn,
            busy = l.busy || u != null || r != null, progress = progressText(u, r), notice = l.notice, policyDraft = l.policyDraft,
            quickDraft = l.quickDraft, restorePlan = l.restorePlan, deleteTarget = l.deleteTarget, nowMillis = clock.now()
        )
    }.flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), CenterUiState())

    init { refresh() }

    private fun progressText(u: OpProgress?, r: RbProgress?): String? = u?.let { "${it.type.name.lowercase()}:${it.stage}" } ?: r?.let { "${it.op.name.lowercase()}:${it.stage}" }

    // ───────────── قراءة ─────────────

    fun refresh() {
        if (local.value.loading) return
        viewModelScope.launch {
            local.update { it.copy(loading = true) }
            try {
                val inv = inventory.load()
                val alerts = health.evaluate()
                local.update { it.copy(inventory = inv, alerts = alerts, loading = false) }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { local.update { it.copy(loading = false, notice = CenterNotice(CenterNoticeKind.ERROR, e.message, null)) } }
        }
    }

    fun consumeNotice() = local.update { it.copy(notice = null) }
    fun dismissDialogs() = local.update { it.copy(policyDraft = null, quickDraft = null, restorePlan = null, deleteTarget = null) }

    // ───────────── المجلد المحلي ─────────────

    fun onFolderPicked(uri: Uri) {
        folder.persist(uri)
        val d = LocalDestination(true, uri.toString(), folder.label(uri.toString()))
        store.setDefaultFolder(d)
        // مسوّدة مفتوحة تأخذ المجلد المختار فوراً
        local.update { s ->
            s.copy(
                policyDraft = s.policyDraft?.let { pd -> pd.copy(policy = pd.policy.copy(destinations = pd.policy.destinations.copy(local = d))) },
                quickDraft = s.quickDraft?.let { qd -> qd.copy(destinations = qd.destinations.copy(local = d)) },
                notice = CenterNotice(CenterNoticeKind.FOLDER_SET, d.label)
            )
        }
        refresh()
    }

    // ───────────── السياسات ─────────────

    fun newPolicyFrom(templateId: String?) {
        val now = clock.now()
        val t = templateId?.let { BackupTemplates.find(it, store.userTemplates.value) }
        val defaults = BackupDestinations(local = store.defaultFolder.value.takeIf { it.treeUri.isNotBlank() }?.copy(enabled = false) ?: LocalDestination())
        val p = if (t != null) BackupTemplates.toPolicy(t, manager.newId(), "", now, defaults)
        else BackupPolicy(id = manager.newId(), name = "", destinations = defaults, anchorMillis = now, createdAtMillis = now)
        local.update { it.copy(policyDraft = PolicyDraft(p, isNew = true)) }
    }

    fun editPolicy(id: String) { store.get(id)?.let { p -> local.update { it.copy(policyDraft = PolicyDraft(p, isNew = false)) } } }

    fun updateDraft(transform: (BackupPolicy) -> BackupPolicy) = local.update { s -> s.copy(policyDraft = s.policyDraft?.let { it.copy(policy = transform(it.policy), issues = emptyList()) }) }
    fun setTemplateName(n: String) = local.update { s -> s.copy(policyDraft = s.policyDraft?.copy(templateName = n)) }

    fun savePolicy() {
        val d = local.value.policyDraft ?: return
        val issues = PolicyValidation.validate(d.policy.copy(name = d.policy.name.trim()), clock.now(), ZoneId.systemDefault())
        if (issues.isNotEmpty()) { local.update { it.copy(policyDraft = d.copy(issues = issues)) }; return }
        manager.save(d.policy.copy(name = d.policy.name.trim()))
        if (d.templateName.isNotBlank()) store.saveTemplate(BackupTemplates.fromPolicy(d.policy, manager.newId(), d.templateName))
        local.update { it.copy(policyDraft = null, notice = CenterNotice(CenterNoticeKind.POLICY_SAVED, d.policy.name)) }
        refresh()
    }

    fun setPolicyEnabled(id: String, enabled: Boolean) { manager.setEnabled(id, enabled); refresh() }
    fun deletePolicy(id: String) { manager.remove(id); local.update { it.copy(policyDraft = null, notice = CenterNotice(CenterNoticeKind.POLICY_DELETED)) }; refresh() }
    fun deleteTemplate(id: String) = store.deleteTemplate(id)

    fun runPolicyNow(id: String) = launchOp { noticeFor(runner.runNow(id)) }

    // ───────────── نسخة سريعة من قالب ─────────────

    fun openQuick(templateId: String) {
        val t = BackupTemplates.find(templateId, store.userTemplates.value) ?: return
        val f = store.defaultFolder.value
        val dest = t.destinations ?: BackupDestinations(local = if (f.treeUri.isNotBlank()) f.copy(enabled = false) else LocalDestination())
        local.update { it.copy(quickDraft = QuickDraft(t.id, t.kinds, dest, t.options.includeSensitive, saveAsPolicy = false)) }
    }

    fun updateQuick(transform: (QuickDraft) -> QuickDraft) = local.update { s -> s.copy(quickDraft = s.quickDraft?.let(transform)) }

    fun confirmQuick() {
        val q = local.value.quickDraft ?: return
        local.update { it.copy(quickDraft = null) }
        val t = BackupTemplates.find(q.templateId, store.userTemplates.value)
        if (q.saveAsPolicy && t != null) {
            val p = BackupTemplates.toPolicy(t, manager.newId(), ctx.getString(ps.mgtik.hotspot.R.string.bkc_policy_from_quick), clock.now(), q.destinations).copy(kinds = q.kinds, options = PolicyOptions(q.includeSensitive))
            manager.save(p)
            launchOp { noticeFor(runner.runNow(p.id)) }
        } else launchOp { noticeFor(runner.runAdHoc(t?.name?.ifBlank { null } ?: TemplateText.name(q.templateId)?.let { ctx.getString(it) } ?: q.templateId, q.kinds, q.destinations, PolicyOptions(q.includeSensitive))) }
    }

    private fun noticeFor(run: PolicyRun?): CenterNotice? = run?.let {
        when (it.status) {
            PolicyRunStatus.SUCCESS -> CenterNotice(CenterNoticeKind.RUN_OK, it.policyName)
            PolicyRunStatus.PARTIAL -> CenterNotice(CenterNoticeKind.RUN_PARTIAL, it.message)
            PolicyRunStatus.SKIPPED_OFFLINE -> CenterNotice(CenterNoticeKind.RUN_OFFLINE)
            PolicyRunStatus.SKIPPED_BUSY -> CenterNotice(CenterNoticeKind.RUN_BUSY)
            else -> CenterNotice(CenterNoticeKind.RUN_FAILED, it.message)
        }
    }

    // ───────────── نسخ نسخة الراوتر إلى الهاتف / تصدير ─────────────

    fun copyToDefaultFolder(item: CatalogItem) {
        val f = store.defaultFolder.value
        val file = routerFileOf(item) ?: return
        if (f.treeUri.isBlank()) return
        launchOp { CenterNotice(CenterNoticeKind.COPIED, runner.copyRouterFileToLocal(file, f.treeUri)) }
    }

    /** تصدير نسخة UM (غير مشفّرة) إلى ملف يختاره المستخدم. */
    fun exportUmTo(item: CatalogItem, uri: Uri) {
        val id = item.copy(CopyLocation.DEVICE_VAULT)?.ref ?: return
        launchOp {
            val out = ctx.contentResolver.openOutputStream(uri, "w") ?: throw DbBackupException(DbErr.TRANSFER, "cannot open destination")
            out.use { um.export(id, it) }
            CenterNotice(CenterNoticeKind.EXPORTED)
        }
    }

    /** تنزيل نسخة راوتر إلى ملف يختاره المستخدم (مرة واحدة). */
    fun downloadRouterTo(item: CatalogItem, uri: Uri) {
        val file = routerFileOf(item) ?: return
        launchOp {
            val out = ctx.contentResolver.openOutputStream(uri, "w") ?: throw DbBackupException(DbErr.TRANSFER, "cannot open destination")
            out.use { router.download(file, it) }
            CenterNotice(CenterNoticeKind.EXPORTED)
        }
    }

    // ───────────── الاستعادة ─────────────

    fun requestRestore(item: CatalogItem) {
        val inv = local.value.inventory
        val ram = inv.routerInfo?.storage?.any { it.path.isEmpty() && it.volatile } == true && item.copy(CopyLocation.ROUTER)?.ref?.contains('/') == false
        val advice = RestoreAdvisor.advise(item, inv.routerInfo?.rosVersion, clock.now(), routerCopyOnRam = ram)
        local.update { it.copy(restorePlan = RestorePlan(item, advice)) }
    }

    fun setRestorePassword(p: String) = local.update { s -> s.copy(restorePlan = s.restorePlan?.copy(password = p)) }

    fun confirmRestore() {
        val plan = local.value.restorePlan ?: return
        if (plan.advice.blocked != null) return
        local.update { it.copy(restorePlan = null) }
        launchOp {
            val item = plan.item
            if (item.kind == BackupKind.UM_DATABASE) {
                val id = item.copy(CopyLocation.DEVICE_VAULT)?.ref ?: throw DbBackupException(DbErr.NOT_FOUND, "no local copy")
                val r = umRestore.restore(id, confirmed = true)
                CenterNotice(CenterNoticeKind.RESTORED, r.safetyBackupName)
            } else {
                val file = if (plan.advice.needsUpload) uploadLocalCopy(item) else routerFileOf(item) ?: throw DbBackupException(DbErr.NOT_FOUND, "copy is no longer on the router")
                val r = router.restore(file, plan.password.ifEmpty { null }, confirmed = true)
                CenterNotice(if (r.connectionLost) CenterNoticeKind.RESTORE_SUBMITTED else CenterNoticeKind.RESTORED, r.safetyBackup)
            }
        }
    }

    /** نسخة موجودة على الهاتف فقط: تُرفع إلى الراوتر أولاً (بلا استبدال لملف قائم) ثم تُستعاد. */
    private suspend fun uploadLocalCopy(item: CatalogItem): RouterBackupFile {
        val c = item.copy(CopyLocation.LOCAL_FOLDER) ?: throw DbBackupException(DbErr.NOT_FOUND, "no local copy")
        val name = c.displayName
        val r = folder.open(c.ref).use { router.upload(name, it, overwriteConfirmed = false) }
        return when (r) {
            is UploadResult.Uploaded -> r.file
            is UploadResult.NeedsOverwrite -> {
                // ملف بالاسم نفسه على الراوتر: نستعمله إن طابق حجماً، وإلا نرفض بدل الكتابة فوقه بصمت
                val existing = router.list().firstOrNull { it.name.equals(r.name, ignoreCase = true) }
                if (existing != null && existing.sizeBytes == c.sizeBytes) existing
                else throw DbBackupException(DbErr.NAME_EXISTS, "${r.name} already exists on the router with different content")
            }
        }
    }

    // ───────────── حذف ─────────────

    fun requestDelete(item: CatalogItem) = local.update { it.copy(deleteTarget = item) }

    fun confirmDelete() {
        val item = local.value.deleteTarget ?: return
        local.update { it.copy(deleteTarget = null) }
        launchOp {
            var ok = 0; var total = 0
            for (c in item.copies) {
                total++
                val done = try {
                    when (c.location) {
                        CopyLocation.ROUTER -> router.delete(listOfNotNull(routerFileOf(item))).values.all { it }
                        CopyLocation.LOCAL_FOLDER -> folder.delete(c.ref)
                        CopyLocation.DEVICE_VAULT -> um.delete(listOf(c.ref)).values.all { it }
                    }
                } catch (e: DbBackupException) { false }
                if (done) ok++
            }
            if (ok == total) CenterNotice(CenterNoticeKind.DELETED, ok.toString()) else CenterNotice(CenterNoticeKind.DELETE_PARTIAL, "$ok/$total")
        }
    }

    // ───────────── داخلي ─────────────

    private fun routerFileOf(item: CatalogItem): RouterBackupFile? {
        val name = item.copy(CopyLocation.ROUTER)?.ref ?: return null
        val kind = RouterBackupRules.kindOf(name) ?: return null
        return RouterBackupFile("", name, kind, item.copy(CopyLocation.ROUTER)?.sizeBytes, null, "")
    }

    private fun launchOp(block: suspend () -> CenterNotice?) {
        local.update { it.copy(busy = true) }
        DbBackupScope.scope.launch {
            try {
                block()?.let { n -> local.update { it.copy(notice = n) } }
            } catch (e: DbBackupException) {
                local.update { it.copy(notice = CenterNotice(CenterNoticeKind.ERROR, e.message, e.code)) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                local.update { it.copy(notice = CenterNotice(CenterNoticeKind.ERROR, e.message, null)) }
            } finally {
                local.update { it.copy(busy = false) }
            }
            refresh()
        }
    }
}
