package ps.mgtik.hotspot.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import ps.mgtik.hotspot.core.result.AppResult
import ps.mgtik.hotspot.data.customer.CustomerRepository
import ps.mgtik.hotspot.data.local.entity.BulkItemEntity
import ps.mgtik.hotspot.data.local.prefs.AppPreferences
import ps.mgtik.hotspot.data.support.BulkSendService
import ps.mgtik.hotspot.data.support.ReplyTemplate
import ps.mgtik.hotspot.data.support.SupportVariables
import ps.mgtik.hotspot.data.support.TemplateLibrary
import ps.mgtik.hotspot.data.support.TemplateRepository
import ps.mgtik.hotspot.domain.model.SupportTicket
import ps.mgtik.hotspot.domain.model.TicketStatus
import ps.mgtik.hotspot.domain.support.BulkStatusPlanner
import ps.mgtik.hotspot.domain.support.TicketLifecycle
import ps.mgtik.hotspot.domain.repository.ISupportRepository
import ps.mgtik.hotspot.domain.support.BulkPlanner
import ps.mgtik.hotspot.domain.support.TemplateEngine
import ps.mgtik.hotspot.domain.support.VariantKind
import javax.inject.Inject

enum class BulkStep { CLOSED, PICK, PREVIEW, RUNNING, DONE }

enum class StatusOutcome { DONE, FAILED, SKIPPED }

/** نتيجة تذكرة واحدة في تغيير الحالة الجماعي؛ [reason] سبب الاستبعاد إن كانت SKIPPED. */
data class StatusBulkResult(val ticketId: String, val outcome: StatusOutcome, val reason: BulkStatusPlanner.Reason? = null)

/** تغيير حالة جماعي: لقطة التذاكر المحددة ← الوجهة والخطة ← التنفيذ التسلسلي ← نتيجة مستقلة لكل تذكرة. */
data class StatusBulk(
    val tickets: List<SupportTicket>,
    val to: TicketStatus? = null,
    val plan: BulkStatusPlanner.Plan? = null,
    val running: Boolean = false,
    val progressDone: Int = 0,
    val finished: Boolean = false,
    val results: List<StatusBulkResult> = emptyList()
)

data class BulkUiState(
    val selectionMode: Boolean = false,
    val selected: Set<String> = emptySet(),
    val step: BulkStep = BulkStep.CLOSED,
    val library: TemplateLibrary? = null,
    val query: String = "",
    val chosen: ReplyTemplate? = null,
    val variantKind: String = VariantKind.STANDARD,
    /** بديل اسم العميل لمن لا اسم محفوظاً له (اختياري)؛ بدونه تُستبعد التذكرة عند استخدام {{customer_name}}. */
    val fallbackName: String = "",
    val plan: BulkPlanner.Plan? = null,
    val progress: BulkSendService.Progress? = null,
    val summary: BulkSendService.Summary? = null,
    val results: List<BulkItemEntity> = emptyList(),
    /** تسمية عرض لكل تذكرة محددة (اسم المستخدم/الرقم) لقوائم المعاينة والنتائج. */
    val labels: Map<String, String> = emptyMap(),
    /** تغيير الحالة الجماعي الجاري (null = لا شيء مفتوح). */
    val status: StatusBulk? = null
) {
    /** قالب غير مسموح جماعياً (يحمل كلمة مرور) يُخفى من الاختيار. */
    val pickable: List<ReplyTemplate>
        get() = library?.templates.orEmpty()
            .filter { t -> t.variants.values.none { TemplateEngine.usesSensitive(it) } }
            .filter { query.isBlank() || it.title.contains(query.trim(), ignoreCase = true) }
}

/**
 * SupportBulkViewModel - التحديد المتعدد والرد الجماعي من قائمة التذاكر.
 * التدفق: اختيار قالب ⇒ معاينة لكل مستلم مع الاستبعادات وأسبابها ⇒ تأكيد صريح ⇒ إرسال تسلسلي بنتيجة مستقلة لكل تذكرة ⇒ إعادة محاولة الفاشل فقط.
 */
@HiltViewModel
class SupportBulkViewModel @Inject constructor(
    private val templates: TemplateRepository,
    private val bulk: BulkSendService,
    private val customers: CustomerRepository,
    private val support: ISupportRepository,
    private val prefs: AppPreferences
) : ViewModel() {
    private val _state = MutableStateFlow(BulkUiState())
    val state: StateFlow<BulkUiState> = _state.asStateFlow()

    /** أسماء العملاء المحفوظة (مفتاح الهاتف → اسم) لعرضها في القائمة. */
    val names: StateFlow<Map<String, String>> = customers.observeNames().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyMap())

    fun keyOf(contact: String): String? = customers.keyOf(contact)

    private var snapshot: Map<String, SupportTicket> = emptyMap()
    private var knownNames: Map<String, String> = emptyMap()
    private var batchId: String? = null
    private var runJob: Job? = null
    private var statusJob: Job? = null

    init {
        viewModelScope.launch { runCatching { templates.seedIfNeeded() } }
        viewModelScope.launch { templates.observeLibrary().collect { lib -> _state.update { it.copy(library = lib) } } }
    }

    fun toggleMode() = _state.update { if (it.selectionMode) it.copy(selectionMode = false, selected = emptySet()) else it.copy(selectionMode = true) }
    fun toggle(id: String) = _state.update { it.copy(selected = if (id in it.selected) it.selected - id else it.selected + id) }
    fun selectAll(ids: Collection<String>) = _state.update { it.copy(selected = ids.toSet()) }
    fun clearSelection() = _state.update { it.copy(selected = emptySet()) }

    /** يفتح ورقة الرد الجماعي على المحدد من [visible] (لقطة تذاكره وقت الفتح). */
    fun openPicker(visible: List<SupportTicket>) {
        val sel = _state.value.selected
        snapshot = visible.filter { it.id in sel }.associateBy { it.id }
        if (snapshot.isEmpty()) return
        val labels = snapshot.mapValues { (_, t) -> listOfNotNull(t.username.takeIf { it.isNotBlank() } ?: "#${t.shortId}", t.contact.takeIf { it.isNotBlank() }).joinToString(" · ") }
        _state.update { it.copy(step = BulkStep.PICK, chosen = null, plan = null, summary = null, progress = null, results = emptyList(), query = "", labels = labels) }
    }

    fun setQuery(q: String) = _state.update { it.copy(query = q) }
    fun setFallbackName(v: String) { _state.update { it.copy(fallbackName = v.take(40)) }; recompute() }
    fun setVariant(kind: String) { _state.update { it.copy(variantKind = kind) }; recompute() }

    fun pick(t: ReplyTemplate) {
        _state.update { it.copy(chosen = t, variantKind = VariantKind.STANDARD, step = BulkStep.PREVIEW) }
        viewModelScope.launch {
            knownNames = customers.namesFor(snapshot.values.mapNotNull { customers.keyOf(it.contact) })
            recompute()
        }
    }

    fun backToPick() = _state.update { it.copy(step = BulkStep.PICK, plan = null) }

    private fun valuesOf(t: SupportTicket): Map<String, String?> {
        val key = customers.keyOf(t.contact)
        val name = key?.let { knownNames[it] } ?: _state.value.fallbackName.takeIf { it.isNotBlank() }
        return SupportVariables.forBulk(
            name, key, t.username, prefs.supportAgentName(),
            greeting = ps.mgtik.hotspot.domain.support.SupportContext.greeting(java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)),
            today = java.text.SimpleDateFormat("d/M/yyyy", java.util.Locale.US).format(java.util.Date())
        )
    }

    private fun recompute() {
        val s = _state.value
        val tpl = s.chosen ?: return
        val plan = bulk.plan(tpl.body(s.variantKind), snapshot.values.toList(), ::valuesOf)
        _state.update { it.copy(plan = plan) }
    }

    /** التأكيد النهائي: تثبيت الدفعة محلياً ثم الإرسال. لا يعمل إلا على خطة جاهزة فيها مستلم واحد على الأقل. */
    fun confirm() {
        val s = _state.value
        val tpl = s.chosen ?: return
        val ready = s.plan as? BulkPlanner.Plan.Ready ?: return
        if (ready.sends.isEmpty() || s.step != BulkStep.PREVIEW || runJob?.isActive == true) return
        _state.update { it.copy(step = BulkStep.RUNNING, progress = BulkSendService.Progress(0, ready.sends.size)) }
        runJob = viewModelScope.launch {
            val id = bulk.commit(ready, tpl.id, tpl.title, tpl.body(s.variantKind))
            batchId = id
            val summary = bulk.execute(id, onlyFailed = false, ticketOf = ::ticketOf, valuesOf = ::valuesOf) { p -> _state.update { it.copy(progress = p) } }
            finish(id, summary)
        }
    }

    fun retryFailed() {
        val id = batchId ?: return
        if (runJob?.isActive == true) return
        _state.update { it.copy(step = BulkStep.RUNNING, progress = null) }
        runJob = viewModelScope.launch {
            val summary = bulk.retryFailed(id, ::ticketOf, ::valuesOf) { p -> _state.update { it.copy(progress = p) } }
            finish(id, summary)
        }
    }

    private suspend fun finish(id: String, summary: BulkSendService.Summary) {
        val results = bulk.results(id)
        _state.update { it.copy(step = BulkStep.DONE, summary = summary, results = results, selected = emptySet()) }
    }

    private suspend fun ticketOf(id: String): SupportTicket? = snapshot[id] ?: support.observeTicket(id).first()

    // ───────── تغيير الحالة الجماعي ─────────
    /** يفتح ورقة تغيير الحالة على المحدد من [visible] (لقطة تذاكره وقت الفتح). */
    fun openStatus(visible: List<SupportTicket>) {
        val sel = _state.value.selected
        val list = visible.filter { it.id in sel }
        if (list.isEmpty()) return
        val labels = list.associate { t -> t.id to listOfNotNull(t.username.takeIf { it.isNotBlank() } ?: "#${t.shortId}", t.contact.takeIf { it.isNotBlank() }).joinToString(" · ") }
        _state.update { it.copy(status = StatusBulk(list), labels = it.labels + labels) }
    }

    fun chooseStatus(to: TicketStatus) = _state.update { s ->
        s.status?.takeIf { !it.running && !it.finished }?.let { st -> s.copy(status = st.copy(to = to, plan = BulkStatusPlanner.plan(st.tickets, to))) } ?: s
    }

    fun backStatus() = _state.update { s ->
        s.status?.takeIf { !it.running && !it.finished }?.let { s.copy(status = it.copy(to = null, plan = null)) } ?: s
    }

    /** التأكيد: لكل تذكرة تُعاد قراءة حالتها الحالية من السحابة والتحقق من الانتقال قبل التنفيذ (اللقطة قد تكون قديمة). */
    fun confirmStatus() {
        val st = _state.value.status ?: return
        val to = st.to ?: return
        val plan = st.plan ?: return
        if (st.running || st.finished || plan.apply.isEmpty() || statusJob?.isActive == true) return
        _state.update { it.copy(status = st.copy(running = true, progressDone = 0, results = emptyList())) }
        statusJob = viewModelScope.launch {
            val out = ArrayList<StatusBulkResult>()
            plan.apply.forEachIndexed { i, t ->
                val fresh = try { support.observeTicket(t.id).first() } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) { null }
                out += when {
                    fresh == null -> StatusBulkResult(t.id, StatusOutcome.FAILED)
                    fresh.status == to -> StatusBulkResult(t.id, StatusOutcome.SKIPPED, BulkStatusPlanner.Reason.SAME_STATUS)
                    !TicketLifecycle.canTransition(fresh.status, to) -> StatusBulkResult(t.id, StatusOutcome.SKIPPED, BulkStatusPlanner.Reason.ILLEGAL_TRANSITION)
                    support.changeStatus(fresh, to) is AppResult.Success -> StatusBulkResult(t.id, StatusOutcome.DONE)
                    else -> StatusBulkResult(t.id, StatusOutcome.FAILED)
                }
                _state.update { s -> s.status?.let { s.copy(status = it.copy(progressDone = i + 1)) } ?: s }
            }
            val skipped = plan.skips.map { StatusBulkResult(it.ticketId, StatusOutcome.SKIPPED, it.reason) }
            _state.update { s -> s.status?.let { s.copy(status = it.copy(running = false, finished = true, results = out + skipped), selected = emptySet()) } ?: s }
        }
    }

    /** إعادة المحاولة على الفاشل فقط بالوجهة نفسها. */
    fun retryStatusFailed() {
        val st = _state.value.status ?: return
        val to = st.to ?: return
        if (!st.finished || st.running) return
        val failed = st.results.filter { it.outcome == StatusOutcome.FAILED }.map { it.ticketId }.toSet()
        val list = st.tickets.filter { it.id in failed }
        if (list.isEmpty()) return
        _state.update { it.copy(status = StatusBulk(list, to, BulkStatusPlanner.plan(list, to))) }
        confirmStatus()
    }

    fun closeStatus() {
        val st = _state.value.status ?: return
        if (st.running) return   // لا إغلاق أثناء التنفيذ
        _state.update { it.copy(status = null, selectionMode = if (st.finished) false else it.selectionMode) }
    }

    fun close() {
        if (runJob?.isActive == true) return   // لا إغلاق أثناء الإرسال
        _state.update { it.copy(step = BulkStep.CLOSED, selectionMode = if (it.step == BulkStep.DONE) false else it.selectionMode) }
    }
}
