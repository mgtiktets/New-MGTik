package ps.mgtik.hotspot.ops.terminal

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import ps.mgtik.hotspot.ops.core.OpsCorrelation
import ps.mgtik.hotspot.ops.core.OpsLink
import ps.mgtik.hotspot.ops.core.OpsNavigator
import ps.mgtik.hotspot.ops.core.OpsRecorder
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch
import ps.mgtik.hotspot.core.result.ApiError
import ps.mgtik.hotspot.domain.model.RouterConnectionState
import ps.mgtik.hotspot.domain.repository.IRouterStateManager
import java.util.UUID
import javax.inject.Inject

@HiltViewModel
class TerminalViewModel @Inject constructor(
    private val executor: TerminalExecutor,
    private val stateManager: IRouterStateManager,
    private val recorder: OpsRecorder,
    private val store: TerminalStore,
    private val navigator: OpsNavigator
) : ViewModel() {

    private val _ui = MutableStateFlow(TerminalUiState())
    val ui: StateFlow<TerminalUiState> = _ui.asStateFlow()

    private var job: Job? = null
    private var previewJob: Job? = null
    private var nextId = 1L

    /** سجل التنفيذ الدائم (الأمر + النتيجة، منقّيان من الأسرار)؛ مصدره Room لا الذاكرة. */
    private val _history = MutableStateFlow(HistoryUi())
    val history: StateFlow<HistoryUi> = _history.asStateFlow()
    val snippets = store.snippets

    /** النتيجة المعروضة في العارض الكامل (من الجلسة أو من السجل)؛ null = مغلق. */
    private val _viewer = MutableStateFlow<ResultView?>(null)
    val viewer: StateFlow<ResultView?> = _viewer.asStateFlow()

    private var historyJob: Job? = null
    /** خطة الدفعة التي تنتظر التأكيد (تحققاتها لا تعبر في نص التأكيد). */
    private var pendingPlan: ScriptPlan? = null

    init { refreshHistory() }

    private fun refreshHistory() {
        val h = _history.value
        historyJob?.cancel()
        _history.update { it.copy(loading = true) }
        historyJob = viewModelScope.launch {
            // نطلب عنصراً زائداً لمعرفة وجود المزيد دون استعلام عدّ منفصل
            runCatching { store.searchHistory(HistoryQuery(h.query, h.inOutput, h.onlyFailed, h.limit + 1, h.onlySuccess, if (h.todayOnly) startOfToday() else 0L)) }
                .onSuccess { r -> _history.update { it.copy(items = r.take(h.limit), hasMore = r.size > h.limit, loading = false) } }
                .onFailure { _history.update { it.copy(loading = false) } }
        }
    }

    fun setHistoryQuery(q: String) { _history.update { it.copy(query = q, limit = HistoryUi.PAGE) }; refreshHistory() }
    fun setHistoryInOutput(on: Boolean) { _history.update { it.copy(inOutput = on, limit = HistoryUi.PAGE) }; refreshHistory() }
    fun setHistoryOnlyFailed(on: Boolean) { _history.update { it.copy(onlyFailed = on, onlySuccess = false, limit = HistoryUi.PAGE) }; refreshHistory() }
    fun setHistoryOnlySuccess() { _history.update { it.copy(onlySuccess = true, onlyFailed = false, limit = HistoryUi.PAGE) }; refreshHistory() }
    fun setHistoryTodayOnly(on: Boolean) { _history.update { it.copy(todayOnly = on, limit = HistoryUi.PAGE) }; refreshHistory() }

    private fun startOfToday(): Long = java.util.Calendar.getInstance().apply {
        set(java.util.Calendar.HOUR_OF_DAY, 0); set(java.util.Calendar.MINUTE, 0); set(java.util.Calendar.SECOND, 0); set(java.util.Calendar.MILLISECOND, 0)
    }.timeInMillis
    fun loadMoreHistory() { if (_history.value.hasMore) { _history.update { it.copy(limit = it.limit + HistoryUi.PAGE) }; refreshHistory() } }
    fun reloadHistory() = refreshHistory()

    fun deleteHistoryItem(id: Long) { viewModelScope.launch { runCatching { store.deleteHistory(id) }; refreshHistory() } }

    /** يفتح نتيجة سجل محفوظ في العارض (النتيجة الكاملة تُحمَّل عند الطلب لا مع القائمة). */
    fun openHistoryResult(id: Long) { viewModelScope.launch { runCatching { store.historyItem(id) }.getOrNull()?.let { _viewer.value = ResultView.of(it) } } }

    /** نتيجة أمر من الجلسة الحية. */
    fun openEntryResult(entryId: Long) { _ui.value.entries.firstOrNull { it.id == entryId }?.let { _viewer.value = ResultView.of(it) } }

    /** من رابط Monitor/Logs: يبحث في الجلسة الحية أولاً ثم في السجل الدائم بمعرّف الارتباط. */
    fun openByCorrelation(correlationId: String) {
        _ui.value.entries.firstOrNull { it.correlationId == correlationId && it.outcome != null }?.let { _viewer.value = ResultView.of(it); return }
        viewModelScope.launch { runCatching { store.historyByCorrelation(correlationId) }.getOrNull()?.let { _viewer.value = ResultView.of(it) } }
    }

    fun closeViewer() { _viewer.value = null }

    /** يحمّل سجلاً كاملاً ثم يمرّر عرضه (للنسخ من القائمة دون فتح العارض). */
    fun withHistoryResult(id: Long, block: (ResultView) -> Unit) {
        viewModelScope.launch { runCatching { store.historyItem(id) }.getOrNull()?.let { block(ResultView.of(it)) } }
    }

    /** إعادة تشغيل أمر سابق: يدخل المحرر ويمر بالتحليل والتأكيد كأي أمر جديد (لا تنفيذ التفافي). */
    fun runAgain(command: String) {
        if (_ui.value.running) return
        _ui.update { it.copy(input = InputNormalizer.normalize(command)) }
        submit()
    }

    fun setContinueOnError(on: Boolean) = _ui.update { it.copy(continueOnError = on) }

    /**
     * يحذف أمراً مع تحققاته (أو تعليمة @ خاطئة) برقمه من 1 كما يعرضه التحليل الحي ومراجعة الدفعة: الأوامر أولاً ثم التعليمات الخاطئة.
     * التعليقات والأسطر الفارغة تُنظَّف.
     */
    fun removeLine(number: Int) {
        val plan = ScriptPlan.parse(_ui.value.input)
        val n = plan.commands.size
        val kept = ScriptPlan(plan.commands.filterIndexed { i, _ -> i + 1 != number }, emptyList()).toText()
        val errors = plan.directiveErrors.filterIndexed { k, _ -> n + k + 1 != number }.map { it.text }
        _ui.update { it.copy(input = (listOf(kept).filter { s -> s.isNotEmpty() } + errors).joinToString("\n")) }
    }

    /** حفظ ما في المحرر كمفضلة (تُخفى الأسرار عند الحفظ). يُرجع false إن كان المحرر فارغاً. */
    fun saveFavorite(title: String): Boolean {
        val body = _ui.value.input.trim()
        if (body.isEmpty()) return false
        val name = title.trim().ifEmpty { body.lineSequence().first().take(60) }
        viewModelScope.launch { runCatching { store.saveSnippet(name, body) } }
        return true
    }

    /** حفظ أمر من السجل كمفضلة (يُنقّى من الأسرار عند الحفظ). */
    fun saveCommandAsFavorite(command: String) {
        val body = command.trim()
        if (body.isEmpty()) return
        viewModelScope.launch { runCatching { store.saveSnippet(body.lineSequence().first().take(60), body) } }
    }

    fun deleteFavorite(id: Long) { viewModelScope.launch { runCatching { store.deleteSnippet(id) } } }

    fun useText(text: String) = paste(text)

    fun clearPersistedHistory() { viewModelScope.launch { runCatching { store.clearHistory() }; _history.update { it.copy(items = emptyList(), hasMore = false) } } }

    /** كل نص يدخل المحرر (كتابة أو لصق يدوي) يمر بالتنظيف؛ التنظيف متكرر الأمان فلا يضر بالكتابة العادية. */
    fun setInput(text: String) = _ui.update { it.copy(input = InputNormalizer.normalize(text)) }

    /** لصق (واحد أو عدة أوامر) في نهاية المحرر بسطر جديد، دون استبدال ما كُتب. */
    fun paste(text: String) = _ui.update { it.copy(input = InputNormalizer.append(it.input, text)) }

    /** إدراج نص قالب جاهز في المحرر (لا يُنفَّذ تلقائياً: يراجعه المستخدم أولاً). */
    fun insertTemplate(rendered: String) = paste(rendered)

    /** يضع أمراً سابقاً في المحرر للتعديل أو إعادة التنفيذ. */
    fun recall(entryId: Long) {
        val e = _ui.value.entries.firstOrNull { it.id == entryId } ?: return
        _ui.update { it.copy(input = e.raw) }
    }

    fun clearHistory() { if (!_ui.value.running) _ui.update { it.copy(entries = emptyList()) } }

    fun dismissConfirm() { previewJob?.cancel(); pendingPlan = null; _ui.update { it.copy(pendingConfirm = null) } }

    fun submit() = start(confirmed = false)

    fun confirm() = start(confirmed = true)

    /** إلغاء التنفيذ الجاري: يقطع تبادل الراوتر فيُغلق المقبس ويُعاد الاتصال في الطلب التالي. */
    fun cancel() { job?.cancel() }

    private fun start(confirmed: Boolean) {
        val state = _ui.value
        // منع التنفيذ المكرر: لا أمر جديد أثناء تنفيذ جارٍ (يشمل النقر المزدوج)
        if (state.running || job?.isActive == true) return
        val plan = if (confirmed) pendingPlan ?: ScriptPlan.parse(state.pendingConfirm?.lines?.joinToString("\n").orEmpty()) else ScriptPlan.parse(state.input)
        val lines = plan.commands.map { it.text }
        if (lines.isEmpty() && plan.directiveErrors.isEmpty()) { pendingPlan = null; _ui.update { it.copy(pendingConfirm = null) }; return }

        // تعليمة @ غير صالحة توقف الدفعة كلها قبل إرسال شيء للراوتر (كأي خطأ تحليل)
        plan.directiveErrors.firstOrNull()?.let { d ->
            val parseCorr = UUID.randomUUID().toString()
            addEntry(TerminalEntry(nextId++, d.text, CommandRedactor.redact(d.text), now(), phase = EntryPhase.PARSE_ERROR, parseError = ParseError.BAD_DIRECTIVE, parseDetail = d.problem.name, correlationId = parseCorr))
            recorder.record(TerminalOpsMapper.parseErrorEvent(d.text, ParseError.BAD_DIRECTIVE, d.problem.name, now(), parseCorr, null))
            pendingPlan = null
            _ui.update { it.copy(pendingConfirm = null) }
            return
        }

        // تحليل كل الأسطر أولاً: خطأ في أي سطر يوقف الدفعة كلها قبل إرسال شيء للراوتر
        val parsed = lines.map { it to RouterOsCommandParser.parse(it) }
        val firstError = parsed.firstOrNull { it.second is ParseResult.Err }
        if (firstError != null) {
            val err = firstError.second as ParseResult.Err
            val parseCorr = UUID.randomUUID().toString()
            addEntry(TerminalEntry(nextId++, firstError.first, CommandRedactor.redact(firstError.first), now(), phase = EntryPhase.PARSE_ERROR, parseError = err.error, parseDetail = err.detail, correlationId = parseCorr))
            recorder.record(TerminalOpsMapper.parseErrorEvent(firstError.first, err.error, err.detail, now(), parseCorr, null))
            _ui.update { it.copy(pendingConfirm = null) }
            return
        }
        val commands = parsed.map { (line, r) -> line to (r as ParseResult.Ok).command }
        val safeties = commands.map { CommandSafety.classify(it.second) }
        val worst = safeties.maxOf { it.level }
        if (!confirmed && safeties.any { it.needsConfirmation }) {
            val multi = commands.any { (_, c) -> hasMultipleTargets(c) }
            pendingPlan = plan
            _ui.update { it.copy(pendingConfirm = PendingConfirm(lines, worst, safeties.flatMap { s -> s.reasons }.toSet(), counting = multi)) }
            if (multi) previewAffected(lines, commands.map { it.second })
            return
        }
        previewJob?.cancel()
        pendingPlan = null
        _ui.update { it.copy(input = "", pendingConfirm = null, running = true) }
        job = viewModelScope.launch { runBatch(commands.zip(safeties), expects = plan.commands.map { it.expects }) }
    }

    /**
     * يعيد تنفيذ الأمر على العناصر التي رفضها الراوتر فقط (بمعرّفاتها `*ID`)، لا على الاختيار الأصلي.
     * لا تأكيد ثانٍ: المجموعة جزء مما أكّده المستخدم، ويبدأ بنفسه بزر صريح على نتيجة بعينها.
     */
    fun retryFailed(entryId: Long) {
        val state = _ui.value
        if (state.running || job?.isActive == true) return
        val e = state.entries.firstOrNull { it.id == entryId } ?: return
        val failures = e.outcome?.failures.orEmpty()
        if (failures.isEmpty()) return
        val cmd = (RouterOsCommandParser.parse(e.raw) as? ParseResult.Ok)?.command?.withTarget(Target.Refs(failures.map { it.ref })) ?: return
        previewJob?.cancel()
        _ui.update { it.copy(running = true, pendingConfirm = null) }
        job = viewModelScope.launch { runBatch(listOf((e.raw to cmd) to CommandSafety.classify(cmd)), tag = "↻ ${failures.size}") }
    }

    private fun recordCheckFailure(bad: Expect, correlationId: String, batchId: String?) {
        val directive = bad.directive()
        addEntry(TerminalEntry(nextId++, directive, directive, now(), SafetyLevel.READ, EntryPhase.CHECK_FAILED, parseDetail = bad.failureDetail(), correlationId = correlationId))
        val cfg = stateManager.status.value.config
        recorder.record(TerminalOpsMapper.checkFailedEvent(bad.failureDetail(), now(), correlationId, cfg.host.takeIf { it.isNotBlank() }?.let { "$it:${cfg.port}" }))
        saveHistory(HistoryRecord(command = directive, startedAtMs = now(), status = "CHECK_FAILED", durationMs = 0, correlationId = correlationId, batchId = batchId, message = bad.failureDetail(), errorCode = "CHECK_FAILED"))
    }

    private fun hasMultipleTargets(c: TerminalCommand): Boolean = when (c) {
        is TerminalCommand.Update -> c.target != null
        is TerminalCommand.Remove -> true
        is TerminalCommand.Toggle -> true
        is TerminalCommand.Action -> c.target != null
        else -> false
    }

    /**
     * يحسب العدد المتوقع للعناصر المتأثرة ويضعه في حوار التأكيد. فشل العدّ يترك الرقم فارغاً (لا اختلاق)؛
     * ولا يحجب التأكيد: يبقى زر التنفيذ فعّالاً أثناء العدّ. النتيجة تُطبَّق فقط إن بقي الحوار نفسه مفتوحاً.
     */
    private fun previewAffected(lines: List<String>, commands: List<TerminalCommand>) {
        previewJob?.cancel()
        val status = stateManager.status.value
        val unavailable = status.state == RouterConnectionState.NOT_CONFIGURED || status.config.host.isBlank()
        previewJob = viewModelScope.launch {
            var total: Int? = 0
            if (unavailable) total = null else for (c in commands) {
                if (!hasMultipleTargets(c)) continue
                val n = executor.countTargets(status.config, c)
                total = if (n == null) null else total?.plus(n)
                if (total == null) break
            }
            _ui.update { s ->
                val p = s.pendingConfirm
                if (p != null && p.lines == lines) s.copy(pendingConfirm = p.copy(affected = total, counting = false)) else s
            }
        }
    }

    private suspend fun runBatch(items: List<Pair<Pair<String, TerminalCommand>, Safety>>, tag: String? = null, expects: List<List<Expect>> = emptyList()) {
        var failed = false
        val batchId = if (items.size > 1) UUID.randomUUID().toString() else null
        val continueOnError = _ui.value.continueOnError
        _ui.update { it.copy(progress = if (items.size > 1) BatchProgress(0, items.size) else null) }
        try {
            for ((i, item) in items.withIndex()) {
                val (pair, safety) = item
                val (raw, cmd) = pair
                val id = nextId++
                val display = CommandRedactor.redact(raw) + (tag?.let { " $it" } ?: "")
                if (failed) { addEntry(TerminalEntry(id, raw, display, now(), safety.level, EntryPhase.SKIPPED)); continue }
                val startedAt = now()
                // معرّف ارتباط فعلي لكل أمر: يربط حدث الأمر بكل طلبات الراوتر التي نفّذها (OpsCorrelation في سياق الكوروتين)
                val corr = UUID.randomUUID().toString()
                addEntry(TerminalEntry(id, raw, display, startedAt, safety.level, correlationId = corr))
                val outcome = try {
                    execute(cmd, corr)
                } catch (e: CancellationException) {
                    patch(id) { it.copy(phase = EntryPhase.CANCELLED) }
                    val cfg = stateManager.status.value.config
                    recorder.record(TerminalOpsMapper.cancelledEvent(raw, cmd, startedAt, now(), corr, cfg.host.takeIf { it.isNotBlank() }?.let { "$it:${cfg.port}" }))
                    saveHistory(HistoryRecord(command = raw, startedAtMs = startedAt, status = "CANCELLED", durationMs = now() - startedAt, correlationId = corr, batchId = batchId))
                    // ما بعده لا يُنفَّذ: يُسجَّل كمتخطّى
                    items.drop(i + 1).forEach { (p, s) -> addEntry(TerminalEntry(nextId++, p.first, CommandRedactor.redact(p.first), now(), s.level, EntryPhase.SKIPPED)) }
                    throw e
                }
                patch(id) { it.copy(phase = EntryPhase.DONE, outcome = outcome) }
                persist(raw, cmd, outcome, startedAt, corr, batchId)
                // بوابات @expect: فشلها يوقف الدفعة دائماً ولو اخترت المتابعة بعد الفشل
                var checkFailed = false
                val checks = expects.getOrNull(i).orEmpty()
                if (outcome.isSuccess && checks.isNotEmpty()) {
                    val out = outcome.rows.takeIf { it.isNotEmpty() }?.let { formatRowsAsText(it) }.orEmpty()
                    checks.firstOrNull { !it.check(out) }?.let { bad -> recordCheckFailure(bad, corr, batchId); checkFailed = true }
                }
                if ((!outcome.isSuccess && !continueOnError) || checkFailed) failed = true
                _ui.update { it.copy(progress = if (items.size > 1) BatchProgress(i + 1, items.size) else null) }
            }
        } finally {
            _ui.update { it.copy(running = false, progress = null) }
        }
    }

    private suspend fun execute(cmd: TerminalCommand, correlationId: String): TerminalOutcome {
        val status = stateManager.status.value
        if (status.state == RouterConnectionState.NOT_CONFIGURED || status.config.host.isBlank()) {
            return TerminalOutcome(TerminalStatus.NOT_SENT, message = "Router connection is not configured", errorCode = ApiError.CODE_ROUTER_NOT_CONFIGURED)
        }
        // الأمر يسجّل فشله بنفسه: طلبات النقل تحته تُسجَّل كأحداث غير خطأ كي لا يُعدّ الفشل الواحد مرتين (OpsCorrelation.reportsOwnFailures)
        return withContext(OpsCorrelation(correlationId, "terminal", reportsOwnFailures = true)) { executor.execute(status.config, cmd) }
    }

    /**
     * تسجيل التنفيذ: حدث OPS وصفي (للمراقبة) + سجل Terminal الدائم بالأمر والنتيجة (المالك الوحيد لهما). فشلهما لا يؤثر على التنفيذ.
     */
    private fun persist(raw: String, cmd: TerminalCommand, outcome: TerminalOutcome, startedAt: Long, correlationId: String, batchId: String?) {
        val cfg = stateManager.status.value.config
        val target = cfg.host.takeIf { it.isNotBlank() }?.let { "$it:${cfg.port}" }
        recorder.record(TerminalOpsMapper.toEvent(raw, cmd, outcome, startedAt, correlationId, target, null))
        saveHistory(HistoryRecord(
            command = raw, startedAtMs = startedAt, status = outcome.status.name, durationMs = outcome.durationMs, correlationId = correlationId, batchId = batchId,
            message = outcome.message, errorCode = outcome.errorCode, transport = outcome.transport?.name, affected = outcome.affected, total = outcome.total,
            failures = outcome.failures, output = outcome.rows.takeIf { it.isNotEmpty() }?.let { formatRowsAsText(it) }
        ))
    }

    private fun saveHistory(r: HistoryRecord) {
        viewModelScope.launch {
            runCatching { store.addHistory(r) }
            refreshHistory()
        }
    }

    /** يفتح سلسلة هذا الأمر (الأمر + طلباته بنفس المعرّف) في الخط الزمني. */
    fun openInMonitor(correlationId: String) = navigator.open(OpsLink.Chain(correlationId))

    private fun addEntry(e: TerminalEntry) = _ui.update { s -> s.copy(entries = (s.entries + e).takeLast(MAX_ENTRIES)) }

    private fun patch(id: Long, f: (TerminalEntry) -> TerminalEntry) =
        _ui.update { s -> s.copy(entries = s.entries.map { if (it.id == id) f(it) else it }) }

    private fun now() = System.currentTimeMillis()

    private companion object { const val MAX_ENTRIES = 200; const val HISTORY_LIMIT = 100 }
}
