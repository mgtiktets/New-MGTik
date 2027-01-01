package ps.mgtik.hotspot.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import ps.mgtik.hotspot.R
import ps.mgtik.hotspot.core.network.RouterConfig
import ps.mgtik.hotspot.core.result.AppResult
import ps.mgtik.hotspot.data.logs.LoggingRouterSource
import ps.mgtik.hotspot.data.cleanup.RouterLogEventStore
import ps.mgtik.hotspot.data.hotspot.archiveKey
import ps.mgtik.hotspot.data.network.MgtikNetworkDatabase
import ps.mgtik.hotspot.data.network.NetworkLogMapper
import ps.mgtik.hotspot.data.logs.SavedLogFiltersStore
import ps.mgtik.hotspot.domain.logs.EventSource
import ps.mgtik.hotspot.domain.logs.ExecState
import ps.mgtik.hotspot.domain.logs.LogEvent
import ps.mgtik.hotspot.domain.logs.LogFilter
import ps.mgtik.hotspot.domain.logs.LogOrdering
import ps.mgtik.hotspot.domain.logs.LogPreset
import ps.mgtik.hotspot.domain.logs.LoggingCapabilities
import ps.mgtik.hotspot.domain.logs.LoggingChangeSet
import ps.mgtik.hotspot.domain.logs.LoggingConfig
import ps.mgtik.hotspot.domain.logs.LoggingOp
import ps.mgtik.hotspot.domain.logs.LoggingPlanner
import ps.mgtik.hotspot.domain.logs.LoggingRollback
import ps.mgtik.hotspot.domain.logs.LoggingTemplates
import ps.mgtik.hotspot.domain.logs.OpVerification
import ps.mgtik.hotspot.domain.logs.SavedLogFilter
import ps.mgtik.hotspot.domain.logs.TemplateId
import ps.mgtik.hotspot.domain.model.AuditLog
import ps.mgtik.hotspot.domain.model.LogSeverity
import ps.mgtik.hotspot.domain.repository.IAuditRepository
import ps.mgtik.hotspot.domain.repository.IRouterStateManager
import ps.mgtik.hotspot.ui.util.ErrorTranslator
import javax.inject.Inject

/** تغيير مُجهَّز للمعاينة ثم التطبيق. [templateId] = null للتحرير اليدوي. */
data class StagedChange(
    val templateId: TemplateId?,
    val changeSet: LoggingChangeSet,
    val before: LoggingConfig,
    val exec: ExecState = ExecState.PENDING,
    val verifications: List<OpVerification> = emptyList(),
    val failMessage: String? = null,
    val droppedTopics: List<String> = emptyList()
) {
    val finished: Boolean get() = exec == ExecState.VERIFIED || exec == ExecState.FAILED || exec == ExecState.NEEDS_REVIEW
}

data class SmartLogsUiState(
    val logsLoading: Boolean = false,
    val logsLoaded: Boolean = false,
    val systemErrorRes: Int? = null,
    val umErrorRes: Int? = null,
    val events: List<LogEvent> = emptyList(),
    val systemRows: Int = 0,
    val truncated: Boolean = false,
    /** سجل User Manager قُرئ أكثر مما يُعرض فاقتُصر على الأحدث ([umTotalRead] = المقروء فعلاً). */
    val umTruncated: Boolean = false,
    val umTotalRead: Int = 0,
    /** المدموج تجاوز سقف العرض فأُخفي الأقدم ([eventsTotal] = العدد قبل الاقتصار). */
    val eventsCapped: Boolean = false,
    val eventsTotal: Int = 0,
    /** «الآن» بمحور الأحداث (وقت القراءة) لمرشحات الفترة والمقارنة. */
    val referenceEpoch: Long? = null,
    val readAtMillis: Long? = null,
    val filter: LogFilter = LogFilter(),
    val savedFilters: List<SavedLogFilter> = emptyList(),
    val config: LoggingConfig? = null,
    val caps: LoggingCapabilities? = null,
    val configLoading: Boolean = false,
    val configErrorRes: Int? = null,
    val lastConfigChange: AuditLog? = null,
    val staged: StagedChange? = null,
    val applying: Boolean = false,
    val selected: LogEvent? = null,
    /** رسالة تعذّر فيها التراجع التلقائي (لا شيء يمكن عكسه بأمان). */
    val rollbackUnavailable: Boolean = false
)

@HiltViewModel
class SmartLogsViewModel @Inject constructor(
    private val source: LoggingRouterSource,
    private val routerState: IRouterStateManager,
    private val audit: IAuditRepository,
    private val savedStore: SavedLogFiltersStore,
    private val networkDb: MgtikNetworkDatabase,
    private val logArchive: RouterLogEventStore
) : ViewModel() {

    private val hint = ps.mgtik.hotspot.ui.navigation.SmartLogsHint.consume()

    /** فُتح المركز بمرشح جاهز (من الطرفية أو مركز الشبكة): يبدأ بشاشة الخط الزمني. */
    val openedFromHint: Boolean = hint != null

    /** مرشح كل شاشة أحداث على حدة حتى لا يتسرب بحث شاشة إلى أخرى. */
    private val sectionFilters = HashMap<String, LogFilter>()
    private var section: String? = null

    private val _ui = MutableStateFlow(SmartLogsUiState(savedFilters = savedStore.list(), filter = hint ?: LogFilter()))
    val uiState: StateFlow<SmartLogsUiState> = _ui.asStateFlow()

    private fun router(): RouterConfig? = routerState.status.value.config.takeIf { it.host.isNotBlank() }

    // ───────────── السجلات ─────────────

    /** قراءة واحدة بطلب المستخدم: سجل النظام ثم UM (تتابعاً لا تزامناً حفاظاً على الراوتر). فشل أحدهما لا يُسقط الآخر. */
    fun loadLogs(force: Boolean = false) {
        if (_ui.value.logsLoading) return
        val cfg = router() ?: run { _ui.update { it.copy(systemErrorRes = R.string.settings_router_not_configured) }; return }
        _ui.update { it.copy(logsLoading = true, systemErrorRes = null, umErrorRes = null) }
        viewModelScope.launch {
            var sys: List<LogEvent> = emptyList()
            var sysErr: Int? = null
            var rows = 0
            var truncated = false
            var ref: Long? = null
            when (val r = source.readSystemLog(cfg)) {
                is AppResult.Success -> { sys = r.data.events; rows = r.data.totalRows; truncated = r.data.truncated; ref = r.data.routerNow }
                is AppResult.Error -> sysErr = ErrorTranslator.resIdOf(r.error)
                is AppResult.Loading -> Unit
            }
            var um: List<LogEvent> = emptyList()
            var umErr: Int? = null
            var umTruncated = false
            var umTotal = 0
            when (val r = source.readUmLog(cfg, force)) {
                is AppResult.Success -> { um = r.data.events; umTruncated = r.data.truncated; umTotal = r.data.totalRead }
                is AppResult.Error -> umErr = ErrorTranslator.resIdOf(r.error)
                is AppResult.Loading -> Unit
            }
            try {
                logArchive.archiveUm(cfg.archiveKey(), um)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
            }
            val nowMs = System.currentTimeMillis()
            val net = try {
                networkDb.dao().events(cfg.host).first().map(NetworkLogMapper::toLogEvent)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                emptyList()
            }
            val all = LogOrdering.newestFirst(sys + um + net)
            val merged = all.take(MAX_EVENTS)
            _ui.update {
                it.copy(
                    logsLoading = false, logsLoaded = sysErr == null || umErr == null, systemErrorRes = sysErr, umErrorRes = umErr,
                    events = merged, systemRows = rows, truncated = truncated,
                    umTruncated = umTruncated, umTotalRead = umTotal, eventsCapped = all.size > MAX_EVENTS, eventsTotal = all.size,
                    // محور الأحداث = epoch حقيقي (axis.toEpoch)؛ «الآن» عليه = ساعة الجهاز لحظة القراءة
                    referenceEpoch = nowMs / 1000, readAtMillis = nowMs
                )
            }
            rebuildCaps()
        }
    }

    fun select(e: LogEvent?) = _ui.update { it.copy(selected = e) }

    /**
     * يبدّل سياق المرشحات عند دخول شاشة أحداث. [replacement] يحل محل المرشح المحفوظ (الدخول من مؤشر في التحليل).
     * أول دخول بعد فتح بمرشح جاهز يحتفظ بذلك المرشح.
     */
    fun enterSection(key: String, replacement: LogFilter? = null) {
        val current = _ui.value.filter
        val previous = section
        if (previous != null) sectionFilters[previous] = current
        val next = replacement ?: sectionFilters[key] ?: if (previous == null && openedFromHint) current else LogFilter()
        section = key
        _ui.update { it.copy(filter = next) }
    }

    // ───────────── المرشحات ─────────────

    fun setFilter(f: LogFilter) = _ui.update { it.copy(filter = f) }
    fun clearFilter() = _ui.update { it.copy(filter = LogFilter()) }
    fun applyPreset(p: LogPreset) = _ui.update { it.copy(filter = p.filter()) }
    fun useSaved(id: String) { _ui.value.savedFilters.firstOrNull { it.id == id }?.let { s -> _ui.update { it.copy(filter = s.toFilter()) } } }
    fun saveCurrentFilter(name: String) { _ui.update { it.copy(savedFilters = savedStore.save(name, it.filter)) } }
    fun deleteSaved(id: String) { _ui.update { it.copy(savedFilters = savedStore.delete(id)) } }

    // ───────────── الإعدادات ─────────────

    fun loadConfig() {
        if (_ui.value.configLoading) return
        val cfg = router() ?: run { _ui.update { it.copy(configErrorRes = R.string.settings_router_not_configured) }; return }
        _ui.update { it.copy(configLoading = true, configErrorRes = null) }
        viewModelScope.launch {
            when (val r = source.readConfig(cfg)) {
                is AppResult.Success -> {
                    val args = (source.readAddArgs(cfg) as? AppResult.Success)?.data
                    val last = lastConfigAudit()
                    _ui.update { it.copy(configLoading = false, config = r.data, lastConfigChange = last, caps = capsFor(r.data, it.events, args?.first, args?.second)) }
                }
                is AppResult.Error -> _ui.update { it.copy(configLoading = false, configErrorRes = ErrorTranslator.resIdOf(r.error)) }
                is AppResult.Loading -> _ui.update { it.copy(configLoading = false) }
            }
        }
    }

    private fun capsFor(cfg: LoggingConfig, events: List<LogEvent>, ruleArgs: Set<String>?, actionArgs: Set<String>?): LoggingCapabilities {
        val logTopics = events.filter { it.source == EventSource.SYSTEM }.map { it.topics.joinToString(",") }.distinct()
        return LoggingCapabilities(LoggingCapabilities.observedFrom(cfg, logTopics), cfg.actions, ruleArgs, actionArgs)
    }

    private fun rebuildCaps() = _ui.update { s ->
        val c = s.config ?: return@update s
        s.copy(caps = capsFor(c, s.events, s.caps?.addRuleArgs, s.caps?.addActionArgs))
    }

    // ───────────── تجهيز التغيير ثم التطبيق ─────────────

    fun stageTemplate(id: TemplateId) {
        val s = _ui.value
        val cfg = s.config ?: return
        val caps = s.caps ?: return
        val proposal = LoggingTemplates.build(id, caps)
        _ui.update { it.copy(staged = StagedChange(id, LoggingPlanner.fromTemplate(proposal, cfg, caps), cfg, droppedTopics = proposal.dropped)) }
    }

    fun stageOps(ops: List<LoggingOp>) {
        val cfg = _ui.value.config ?: return
        if (ops.isEmpty()) return
        _ui.update { it.copy(staged = StagedChange(null, LoggingPlanner.assess(ops, cfg), cfg)) }
    }

    fun cancelStaged() { if (!_ui.value.applying) _ui.update { it.copy(staged = null, rollbackUnavailable = false) } }

    /** تسجيل التدقيق محلي ومساعد؛ فشله لا يغيّر نتيجة ما طُبّق على الراوتر ولا يترك الواجهة في حالة «جارٍ التطبيق». */
    private suspend fun safeAudit(action: String, detail: String, severity: LogSeverity) {
        try { audit.logAction(action, detail, severity) } catch (e: CancellationException) { throw e } catch (_: Exception) { }
    }

    private suspend fun lastConfigAudit(): AuditLog? =
        try { audit.getLogs().first().firstOrNull { l -> l.action.startsWith("logging.") } } catch (e: CancellationException) { throw e } catch (_: Exception) { null }

    /** [confirmRemovals] مطلوب صراحةً عند وجود حذف؛ لا حذف بلا موافقة. */
    fun applyStaged(confirmRemovals: Boolean) {
        val st = _ui.value.staged ?: return
        if (_ui.value.applying || !st.changeSet.canApply || st.finished) return
        if (st.changeSet.hasRemovals && !confirmRemovals) return
        val cfg = router() ?: return
        _ui.update { it.copy(applying = true, staged = st.copy(exec = ExecState.APPLYING)) }
        viewModelScope.launch {
            try {
                when (val r = source.apply(cfg, st.changeSet.ops)) {
                    is AppResult.Success -> {
                        val o = r.data
                        val detail = "state=${o.state}; ops=${st.changeSet.ops.size}; applied=${o.appliedCount}" + (o.failMessage?.let { "; error=${it.take(120)}" } ?: "")
                        safeAudit("logging.apply", detail, if (o.state == ExecState.VERIFIED) LogSeverity.INFO else LogSeverity.WARNING)
                        val last = lastConfigAudit()
                        _ui.update { s ->
                            val newCfg = o.after ?: s.config
                            s.copy(
                                applying = false, config = newCfg, lastConfigChange = last ?: s.lastConfigChange,
                                caps = newCfg?.let { c -> capsFor(c, s.events, s.caps?.addRuleArgs, s.caps?.addActionArgs) } ?: s.caps,
                                staged = st.copy(exec = o.state, verifications = o.verifications, failMessage = o.failMessage)
                            )
                        }
                    }
                    is AppResult.Error -> {
                        safeAudit("logging.apply", "state=FAILED; ops=${st.changeSet.ops.size}; error=${r.error.code}", LogSeverity.WARNING)
                        _ui.update { it.copy(applying = false, staged = st.copy(exec = ExecState.FAILED, failMessage = r.error.message)) }
                    }
                    is AppResult.Loading -> _ui.update { it.copy(applying = false) }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // أي استثناء غير متوقع: لا نترك الواجهة عالقة؛ الحالة الفعلية على الراوتر غير معلومة ⇒ تحتاج مراجعة بإعادة قراءة الإعدادات
                _ui.update { it.copy(applying = false, staged = st.copy(exec = ExecState.NEEDS_REVIEW, failMessage = e.message ?: e.javaClass.simpleName)) }
                loadConfig()
            }
        }
    }

    // ───────────── التراجع ─────────────

    /** يمكن التراجع إن وُجدت عملية مُثبتة التطبيق (VERIFIED/MISMATCH) في تغيير منتهٍ. */
    fun canRollback(st: StagedChange): Boolean =
        st.finished && st.verifications.any { it.status != ps.mgtik.hotspot.domain.logs.VerifyStatus.MISSING }

    /**
     * يجهّز تغييراً عكسياً لآخر تغيير منتهٍ كتغيير عادي (معاينة + موافقة على الحذف). لا يُطبَّق تلقائياً.
     * ما لا يمكن استعادته بأمانة يُتجاوز؛ إن لم يبقَ شيء تظهر رسالة [SmartLogsUiState.rollbackUnavailable].
     */
    fun stageRollback() {
        val s = _ui.value
        val st = s.staged ?: return
        val cfg = s.config ?: return
        if (s.applying || !canRollback(st)) return
        val inverse = LoggingRollback.inverse(st.changeSet.ops, st.verifications, st.before, cfg)
        if (inverse.isEmpty()) { _ui.update { it.copy(rollbackUnavailable = true) }; return }
        _ui.update { it.copy(rollbackUnavailable = false, staged = StagedChange(null, LoggingPlanner.assess(inverse, cfg), cfg)) }
    }

    private companion object { const val MAX_EVENTS = 4_000 }
}
