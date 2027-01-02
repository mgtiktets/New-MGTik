package ps.mgtik.hotspot.data.cleanup

import ps.mgtik.hotspot.data.hotspot.archiveKey
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import ps.mgtik.hotspot.core.network.RouterApiException
import ps.mgtik.hotspot.core.network.RouterOpKind
import ps.mgtik.hotspot.core.result.ApiError
import ps.mgtik.hotspot.core.result.AppResult
import ps.mgtik.hotspot.data.userman.CleanupDatasetBuilder
import ps.mgtik.hotspot.data.userman.UmGeneration
import ps.mgtik.hotspot.data.userman.UmUsageOverview
import ps.mgtik.hotspot.domain.cleanup.SubscriptionEvidence
import ps.mgtik.hotspot.domain.umengine.ProfileStateMapping
import ps.mgtik.hotspot.data.userman.UserManSource
import ps.mgtik.hotspot.data.local.cache.LocalCacheManager
import ps.mgtik.hotspot.domain.cleanup.CleanupCompatibility
import ps.mgtik.hotspot.domain.cleanup.CleanupDataset
import ps.mgtik.hotspot.domain.cleanup.CleanupGuard
import ps.mgtik.hotspot.domain.cleanup.CleanupItem
import ps.mgtik.hotspot.domain.cleanup.CleanupPreview
import ps.mgtik.hotspot.domain.cleanup.CleanupProtection
import ps.mgtik.hotspot.domain.cleanup.CleanupReport
import ps.mgtik.hotspot.domain.cleanup.CleanupScope
import ps.mgtik.hotspot.domain.cleanup.CleanupRunner
import ps.mgtik.hotspot.domain.cleanup.CleanupTarget
import ps.mgtik.hotspot.domain.cleanup.OutcomeKind
import ps.mgtik.hotspot.domain.model.LogSeverity
import ps.mgtik.hotspot.domain.repository.IAuditRepository
import ps.mgtik.hotspot.domain.repository.IUserRepository
import ps.mgtik.hotspot.domain.repository.IRouterStateManager
import javax.inject.Inject
import javax.inject.Singleton

/**
 * نقطة الدخول الوحيدة لشاشة التنظيف: قراءة (للمعاينة) وتنفيذ مع Audit Log. v6 فقط حالياً.
 * القراءة لا تُخزَّن مؤقتاً: كل معاينة تقرأ من الراوتر، فلا تُبنى معاينة على بيانات قديمة.
 */
@Singleton
class CleanupService @Inject constructor(
    private val userMan: UserManSource,
    private val routerState: IRouterStateManager,
    private val backend: UserManCleanupBackend,
    private val routerBackend: RouterCleanupBackend,
    private val routerReader: RouterCleanupReader,
    private val audit: IAuditRepository,
    private val safetyGate: ps.mgtik.hotspot.data.dbbackup.SafetyBackupGate,
    private val records: CleanupRecords,
    private val history: CleanupHistory,
    private val localCache: LocalCacheManager,
    private val usersRepository: IUserRepository
) {
    fun recordNames(): List<String> = records.list()
    fun recordText(name: String): String = records.read(name)

    suspend fun historyText(view: HistoryView): String = history.text(view, routerState.status.value.config.archiveKey())

    /** يضيف قاعدة حفظ الأحداث الحرجة على قرص الراوتر. */
    suspend fun enableDiskLogging(): AppResult<Int> = routerBackend.ensureDiskLogging()

    suspend fun load(target: CleanupTarget, protection: CleanupProtection): AppResult<CleanupDataset> {
        if (target == CleanupTarget.LOGS) return AppResult.Error(ApiError(ERR_LOGS_UNSUPPORTED, "User Manager log cleanup is not supported; use the log archive tools"))
        if (target.scope == CleanupScope.ROUTER) {
            return ps.mgtik.hotspot.core.result.RetryPolicy.reads(maxAttempts = 2, baseMs = RETRY_DELAY_MS) { routerReader.load(target, protection) }
        }
        val config = routerState.status.value.config.takeIf { it.host.isNotBlank() }
            ?: return AppResult.Error(ApiError.routerNotConfigured())
        suspend fun once() = userMan.withDialect(config, RouterOpKind.BULK) { api, d ->
            // كلا الجيلين يمران عبر UserManDialect؛ لا نكرر منطق التنظيف أو نفترض مسارات v6 هنا.
            val now = System.currentTimeMillis()
            when (target) {
                CleanupTarget.USERS -> {
                    val users = d.listUsers(api)
                    val bulk = d.allAssignmentRows(api)
                    val mapping = ProfileStateMapping.DEFAULT
                    val evidence = if (bulk == null) emptyMap() else users.associate { u ->
                        val key = u.name.lowercase()
                        key to SubscriptionEvidence.of(bulk.byUser[key].orEmpty().map { mapping.resolve(it.rawState) }, bulk.complete)
                    }
                    val overview = UmUsageOverview(users, emptyMap(), d.sessionsOverview(api), emptyMap(), d.readRouterClock(api))
                    CleanupDatasetBuilder.users(
                        overview, protection, now, evidence,
                        preferAssignmentEvidence = d.generation == UmGeneration.V7
                    )
                }
                else -> {
                    val validity = d.listPackages(api).associate { it.name to it.validitySeconds }
                    val running = d.listUsers(api).filter { it.packageName != null }
                        .associate { it.name.lowercase() to validity[it.packageName] }
                    CleanupDatasetBuilder.sessions(d.readSessionsForCleanup(api), protection, now, running)
                }
            }
        }
        // قراءة معاينة فقط (لا كتابة): إعادة محاولة بتراجع أُسّي موحّد بدل تأخير ثابت
        return ps.mgtik.hotspot.core.result.RetryPolicy.reads(maxAttempts = 2, baseMs = RETRY_DELAY_MS, op = ::once)
    }

    /**
     * ينفّذ الحذف المحدد. شروطه: معاينة سابقة وعدد مؤكَّد مطابق ([CleanupGuard]) وكتابة بداية العملية في Audit Log
     * (إن تعذّرت الكتابة لا يبدأ الحذف). نتيجة كل دفعة تُسجَّل في Audit، ثم خلاصة نهائية.
     */
    suspend fun execute(
        preview: CleanupPreview?,
        selected: List<CleanupItem>,
        confirmedCount: Int?,
        filterDescription: String,
        shouldStop: () -> Boolean,
        onProgress: (done: Int, total: Int) -> Unit
    ): AppResult<CleanupReport> {
        // تنفيذ واحد في كل لحظة: تنظيفان متوازيان على الراوتر نفسه يتنافسان على الصفوف نفسها ويُفسدان العدّ والتدقيق
        if (!running.compareAndSet(false, true)) {
            return AppResult.Error(ApiError(ERR_BUSY, "Another cleanup is already running", retryable = true))
        }
        try {
            return executeGuarded(preview, selected, confirmedCount, filterDescription, shouldStop, onProgress)
        } finally {
            running.set(false)   // يُحرَّر دائماً: فشل أو إلغاء أو إغلاق الشاشة
        }
    }

    private suspend fun executeGuarded(
        preview: CleanupPreview?,
        selected: List<CleanupItem>,
        confirmedCount: Int?,
        filterDescription: String,
        shouldStop: () -> Boolean,
        onProgress: (done: Int, total: Int) -> Unit
    ): AppResult<CleanupReport> {
        if (!CleanupGuard.canExecute(preview, selected, confirmedCount)) {
            return AppResult.Error(ApiError(ERR_NOT_CONFIRMED, "Preview and matching confirmation are required before deleting"))
        }
        val target = preview!!.target
        if (!CleanupCompatibility.deleteSupport(target).enabled) {
            return AppResult.Error(ApiError(ERR_LOGS_UNSUPPORTED, "Deleting $target is not supported"))
        }
        // Backup Before Operation: حذف جماعي = عملية خطرة؛ لا يبدأ الحذف دون نسخة أمان حديثة (إن كان الإعداد مفعّلاً).
        // فشل النسخة يلغي العملية بدل المتابعة دون نقطة رجوع.
        if (CleanupCompatibility.clearsWholeBuffer(target)) {
            return AppResult.Error(ApiError(ERR_NOT_CONFIRMED, "Router logs are cleared as a whole buffer; use clearRouterLogs"))
        }
        try {
            // نسخة أمان قاعدة User Manager تخص حذف User Manager فقط؛ لا صلة لها بمستخدمي Hotspot على الراوتر
            if (target.scope == CleanupScope.UM) safetyGate.ensure()
        } catch (e: ps.mgtik.hotspot.domain.dbbackup.DbBackupException) {
            return AppResult.Error(ApiError(ERR_SAFETY_BACKUP, "Safety backup failed; deletion cancelled: ${e.message}"))
        }
        if (!writeAudit(ACTION_START, "target=$target selected=${selected.size} filter=${filterDescription.take(400)}", LogSeverity.WARNING)) {
            return AppResult.Error(ApiError(ERR_AUDIT, "Cannot record cleanup start; deletion was not started"))
        }

        // لا حذف دون سجل لكل عنصر
        val record = try {
            records.startRun(target.name, "selected=${selected.size} filter=$filterDescription")
        } catch (e: java.io.IOException) {
            return AppResult.Error(ApiError(ERR_NOT_CONFIRMED, "Cannot write cleanup history: ${e.message}"))
        } catch (e: IllegalStateException) {
            return AppResult.Error(ApiError(ERR_NOT_CONFIRMED, "Cannot write cleanup history: ${e.message}"))
        }
        val run = history.begin(routerState.status.value.config.archiveKey(), target.name, filterDescription, "DELETE", selected.size)
        val managedLocalByUsername = if (target == CleanupTarget.USERS) {
            localCache.getManagedUsersFlow().first()
                .filter { it.ownerId == "router-local" }
                .associateBy { it.routerUsername.lowercase() }
        } else emptyMap()

        // حسابات UM المحلية تُحذف عبر مسار Room/Archive نفسه المستخدم في الإدارة الفردية والجماعية.
        // الحسابات غير المُدارة محلياً تبقى في باكند التنظيف المباشر، دون تحويلها إلى سجلات سحابية.
        val executionBackend = if (target == CleanupTarget.USERS && managedLocalByUsername.isNotEmpty()) {
            object : ps.mgtik.hotspot.domain.cleanup.CleanupBackend {
                override suspend fun deleteBatch(
                    target: CleanupTarget,
                    items: List<ps.mgtik.hotspot.domain.cleanup.CleanupItem>
                ): ps.mgtik.hotspot.domain.cleanup.BatchResult {
                    val outcomes = LinkedHashMap<String, ps.mgtik.hotspot.domain.cleanup.ItemOutcome>()
                    val localItems = items.filter { it.key in managedLocalByUsername }
                    val routerItems = items.filterNot { it.key in managedLocalByUsername }
                    var connectionLost = false
                    if (localItems.isNotEmpty()) {
                        val localResult = usersRepository.deleteUsersFromRouter(
                            localItems.mapNotNull { managedLocalByUsername[it.key]?.recordUuid },
                            shouldCancel = { shouldStop() }
                        )
                        when (localResult) {
                            is AppResult.Success -> {
                                val byId = localResult.data.items.associateBy { it.recordUuid }
                                localItems.forEach { item ->
                                    val record = managedLocalByUsername[item.key]
                                    val status = record?.let { byId[it.recordUuid]?.status }
                                    val outcome = when (status) {
                                        ps.mgtik.hotspot.domain.model.LocalUmDeleteStatus.DELETED -> ps.mgtik.hotspot.domain.cleanup.ItemOutcome(ps.mgtik.hotspot.domain.cleanup.OutcomeKind.DELETED)
                                        ps.mgtik.hotspot.domain.model.LocalUmDeleteStatus.ALREADY_ABSENT -> ps.mgtik.hotspot.domain.cleanup.ItemOutcome(ps.mgtik.hotspot.domain.cleanup.OutcomeKind.ALREADY_GONE)
                                        ps.mgtik.hotspot.domain.model.LocalUmDeleteStatus.SKIPPED_LIVE -> ps.mgtik.hotspot.domain.cleanup.ItemOutcome(ps.mgtik.hotspot.domain.cleanup.OutcomeKind.SKIPPED_LIVE)
                                        ps.mgtik.hotspot.domain.model.LocalUmDeleteStatus.SKIPPED_SUBSCRIPTION,
                                        ps.mgtik.hotspot.domain.model.LocalUmDeleteStatus.SKIPPED_PENDING -> ps.mgtik.hotspot.domain.cleanup.ItemOutcome(ps.mgtik.hotspot.domain.cleanup.OutcomeKind.SKIPPED_PROTECTED)
                                        ps.mgtik.hotspot.domain.model.LocalUmDeleteStatus.NOT_ATTEMPTED -> ps.mgtik.hotspot.domain.cleanup.ItemOutcome(ps.mgtik.hotspot.domain.cleanup.OutcomeKind.NOT_ATTEMPTED)
                                        ps.mgtik.hotspot.domain.model.LocalUmDeleteStatus.UNVERIFIED -> {
                                            connectionLost = true
                                            ps.mgtik.hotspot.domain.cleanup.ItemOutcome(ps.mgtik.hotspot.domain.cleanup.OutcomeKind.UNVERIFIED, record?.let { byId[it.recordUuid]?.detail }.orEmpty())
                                        }
                                        else -> ps.mgtik.hotspot.domain.cleanup.ItemOutcome(ps.mgtik.hotspot.domain.cleanup.OutcomeKind.FAILED, record?.let { byId[it.recordUuid]?.detail }.orEmpty())
                                    }
                                    outcomes[item.key] = outcome
                                }
                            }
                            is AppResult.Error -> {
                                connectionLost = localResult.error.retryable
                                localItems.forEach { outcomes[it.key] = ps.mgtik.hotspot.domain.cleanup.ItemOutcome(
                                    if (connectionLost) ps.mgtik.hotspot.domain.cleanup.OutcomeKind.UNVERIFIED else ps.mgtik.hotspot.domain.cleanup.OutcomeKind.FAILED,
                                    localResult.error.message
                                ) }
                            }
                            is AppResult.Loading -> localItems.forEach { outcomes[it.key] = ps.mgtik.hotspot.domain.cleanup.ItemOutcome(ps.mgtik.hotspot.domain.cleanup.OutcomeKind.NOT_ATTEMPTED) }
                        }
                    }
                    if (routerItems.isNotEmpty()) {
                        val remote = backend.deleteBatch(target, routerItems)
                        outcomes.putAll(remote.outcomes)
                        connectionLost = connectionLost || remote.connectionLost
                    }
                    return ps.mgtik.hotspot.domain.cleanup.BatchResult(outcomes, connectionLost)
                }
            }
        } else if (target.scope == CleanupScope.ROUTER) routerBackend else backend
        val runner = CleanupRunner(executionBackend, batchSize = if (target == CleanupTarget.SESSIONS) SESSIONS_BATCH else USERS_BATCH)
        val report = runner.run(target, selected, shouldStop) { index, batch, done, total ->
            val deleted = batch.filter { it.second.kind == OutcomeKind.DELETED }
            val failed = batch.count { it.second.kind == OutcomeKind.FAILED || it.second.kind == OutcomeKind.UNVERIFIED }
            runCatching { records.appendRun(record, batch) }
            val names = deleted.take(AUDIT_NAMES).joinToString(",") { it.first.label }
            writeAudit(
                ACTION_BATCH,
                "target=$target batch=$index deleted=${deleted.size} failed=$failed skipped=${batch.size - deleted.size - failed} names=$names",
                if (failed > 0) LogSeverity.WARNING else LogSeverity.INFO,
                record
            )
            onProgress(done, total)
        }
        runCatching { records.appendRun(record, report.results.filter { it.second.kind == OutcomeKind.NOT_ATTEMPTED }) }
        history.finish(run, report)
        writeAudit(
            ACTION_END,
            "target=$target selected=${report.selected} deleted=${report.deleted} failed=${report.failed} skipped=${report.skipped} " +
                "notAttempted=${report.notAttempted} stop=${report.stopReason ?: "none"}",
            if (report.failed > 0 || report.notAttempted > 0) LogSeverity.WARNING else LogSeverity.INFO,
            record
        )
        return AppResult.Success(report)
    }

    /**
     * Treat only AppResult.Success as a confirmed audit write. Later audit gaps are
     * recorded in the local run file without changing the verified router outcome.
     */
    private suspend fun writeAudit(
        action: String,
        detail: String,
        severity: LogSeverity,
        fallbackRecord: String? = null
    ): Boolean {
        val result = try {
            audit.logAction(action, detail, severity)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
        val succeeded = result is AppResult.Success
        if (!succeeded && fallbackRecord != null) {
            runCatching {
                records.appendEvent(
                    fallbackRecord,
                    action,
                    when (result) {
                        is AppResult.Error -> result.error.message
                        is AppResult.Loading -> "audit repository returned Loading"
                        else -> "audit repository threw an exception"
                    }
                )
            }
        }
        return succeeded
    }

    /**
     * مسح كل سجل الراوتر (RouterOS لا يحذف سطوراً محددة). شروطه: معاينة سابقة للسجل وتأكيد بعدد السطور الكلي المطابق لما في المعاينة.
     * الفلتر في المعاينة للاطلاع فقط ولا يحدد ما يُمسح.
     */
    suspend fun clearRouterLogs(preview: CleanupPreview?, confirmedTotal: Int?, filterDescription: String): AppResult<ps.mgtik.hotspot.data.cleanup.LogsClearResult> {
        if (preview == null || preview.target != CleanupTarget.ROUTER_LOGS || confirmedTotal != preview.total || preview.total <= 0) {
            return AppResult.Error(ApiError(ERR_NOT_CONFIRMED, "Preview and matching confirmation are required before clearing logs"))
        }
        return clearLogsInternal(filterDescription)
    }

    /** للجدولة: التفويض سبق بإنشاء المجدول؛ يمسح فقط إن بلغ عدد السطور [minEntries]. null = لا شيء للتنظيف. */
    suspend fun clearRouterLogsScheduled(minEntries: Int, description: String): AppResult<ps.mgtik.hotspot.data.cleanup.LogsClearResult?> {
        val ds = load(CleanupTarget.ROUTER_LOGS, CleanupProtection())
        if (ds is AppResult.Error) return AppResult.Error(ds.error)
        val total = (ds as? AppResult.Success)?.data?.items?.size ?: return AppResult.Error(ApiError(ERR_BUSY, "no data", retryable = true))
        if (total == 0 || total < minEntries) return AppResult.Success(null)
        return when (val r = clearLogsInternal(description)) {
            is AppResult.Success -> AppResult.Success(r.data)
            is AppResult.Error -> AppResult.Error(r.error)
            is AppResult.Loading -> AppResult.Loading
        }
    }

    private suspend fun clearLogsInternal(description: String): AppResult<ps.mgtik.hotspot.data.cleanup.LogsClearResult> {
        if (!running.compareAndSet(false, true)) return AppResult.Error(ApiError(ERR_BUSY, "Another cleanup is already running", retryable = true))
        try {
            if (!writeAudit(ACTION_START, "target=ROUTER_LOGS mode=clear-buffer filter=${description.take(200)}", LogSeverity.WARNING)) {
                return AppResult.Error(ApiError(ERR_AUDIT, "Cannot record log-clear start; operation was not started"))
            }
            val fallbackRecord = runCatching {
                records.startRun("ROUTER_LOGS", "mode=clear-buffer filter=${description.take(200)}")
            }.getOrNull()
            val run = history.begin(routerState.status.value.config.archiveKey(), "ROUTER_LOGS", description, "CLEAR_BUFFER", 0)
            val r = routerBackend.clearLogBuffer()
            history.finishLogClear(run, (r as? AppResult.Success)?.data, (r as? AppResult.Error)?.error?.message)
            if (r is AppResult.Success) {
                val d = r.data
                writeAudit(
                    ACTION_END,
                    "target=ROUTER_LOGS before=${d.before} after=${d.after} restored=${d.restored} originalLines=${d.originalLines}",
                    if (d.restored && d.after != null) LogSeverity.INFO else LogSeverity.WARNING,
                    fallbackRecord
                )
            } else {
                val detail = when (r) {
                    is AppResult.Error -> r.error.message
                    is AppResult.Loading -> "log clear returned Loading"
                    else -> "log clear failed"
                }
                writeAudit(ACTION_END, "target=ROUTER_LOGS failed: $detail", LogSeverity.WARNING, fallbackRecord)
            }
            return r
        } finally { running.set(false) }
    }

    companion object {
        const val ERR_BUSY = "ERR_UM_CLEANUP_BUSY"
        private val running = java.util.concurrent.atomic.AtomicBoolean(false)
        const val ERR_LOGS_UNSUPPORTED = "ERR_UM_CLEANUP_UNSUPPORTED"
        const val ERR_INVALID_TARGET = "ERR_UM_CLEANUP_INVALID_TARGET"
        const val ERR_NOT_CONFIRMED = "ERR_UM_CLEANUP_NOT_CONFIRMED"
        const val ERR_SAFETY_BACKUP = "ERR_UM_CLEANUP_SAFETY_BACKUP"
        const val ERR_AUDIT = "ERR_UM_CLEANUP_AUDIT"
        const val ACTION_START = "UM_CLEANUP_START"
        const val ACTION_BATCH = "UM_CLEANUP_BATCH"
        const val ACTION_END = "UM_CLEANUP_END"
        // Envelope up to 50; UserManCleanupBackend and local repository start at 25 and adapt per router response.
        private const val USERS_BATCH = 50
        private const val SESSIONS_BATCH = 100
        private const val AUDIT_NAMES = 20
        private const val RETRY_DELAY_MS = 1_500L
    }
}
