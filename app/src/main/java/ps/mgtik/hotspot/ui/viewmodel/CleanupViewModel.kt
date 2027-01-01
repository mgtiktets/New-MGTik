package ps.mgtik.hotspot.ui.viewmodel

import ps.mgtik.hotspot.data.cleanup.HistoryView
import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import ps.mgtik.hotspot.R
import ps.mgtik.hotspot.core.result.ApiError
import ps.mgtik.hotspot.core.result.AppResult
import ps.mgtik.hotspot.data.cleanup.CleanupService
import ps.mgtik.hotspot.data.cleanup.LogsClearResult
import ps.mgtik.hotspot.data.cleanup.CleanupTemplateStore
import ps.mgtik.hotspot.domain.cleanup.CleanupAnalysis
import ps.mgtik.hotspot.domain.cleanup.CleanupAnalyzer
import ps.mgtik.hotspot.domain.cleanup.CleanupCompatibility
import ps.mgtik.hotspot.domain.cleanup.CleanupDataset
import ps.mgtik.hotspot.domain.cleanup.CleanupDrafts
import ps.mgtik.hotspot.domain.cleanup.DraftGroup
import ps.mgtik.hotspot.domain.cleanup.CleanupField
import ps.mgtik.hotspot.domain.cleanup.CleanupFilterEngine
import ps.mgtik.hotspot.domain.cleanup.CleanupItem
import ps.mgtik.hotspot.domain.cleanup.CleanupOps
import ps.mgtik.hotspot.domain.cleanup.CleanupPreview
import ps.mgtik.hotspot.domain.cleanup.CleanupPresets
import ps.mgtik.hotspot.domain.cleanup.CleanupProtection
import ps.mgtik.hotspot.domain.cleanup.CleanupReport
import ps.mgtik.hotspot.domain.cleanup.CleanupScanResult
import ps.mgtik.hotspot.domain.cleanup.CleanupSuggestions
import ps.mgtik.hotspot.domain.cleanup.CleanupTarget
import ps.mgtik.hotspot.domain.cleanup.CleanupTemplate
import ps.mgtik.hotspot.domain.cleanup.ConditionDraft
import ps.mgtik.hotspot.domain.cleanup.DataUnit
import ps.mgtik.hotspot.domain.cleanup.FilterGroup
import ps.mgtik.hotspot.domain.cleanup.FilterIssue
import ps.mgtik.hotspot.domain.cleanup.FilterLogic
import ps.mgtik.hotspot.domain.cleanup.PresetId
import ps.mgtik.hotspot.domain.cleanup.SpanUnit
import ps.mgtik.hotspot.ui.util.ErrorTranslator
import javax.inject.Inject

enum class CleanupPhase { EDITING, LOADING, PREVIEWED, RUNNING, DONE }

/**
 * خطوات التنظيف الموجَّه. الحذف لا يوجد إلا في [CONFIRM]؛ ما قبلها قراءة وتحليل فقط.
 * TYPE: اختيار النوع/القالب/الاقتراح ← CRITERIA: المعايير والحماية ← REVIEW: معاينة وتحليل واستثناء ← CONFIRM: تأكيد وتنفيذ وتقرير.
 */
enum class CleanupStep { TYPE, CRITERIA, REVIEW, CONFIRM }

/** حالة الفحص الذكي (قراءة فقط): يحسب عدّادات القوالب والاقتراحات من بيانات الراوتر الحالية. */
data class CleanupScanState(
    val loading: Boolean = false,
    val done: Boolean = false,
    val result: CleanupScanResult? = null,
    @StringRes val errorRes: Int? = null
)

data class CleanupUiState(
    val target: CleanupTarget = CleanupTarget.USERS,
    val step: CleanupStep = CleanupStep.TYPE,
    /** القالب الجاهز المُحمَّل في المعايير (لعرض اسمه وتنبيه حساسيته)، null = فلتر مخصص أو قالب محفوظ. */
    val presetId: PresetId? = null,
    /** اسم القالب المحفوظ المُحمَّل، إن وُجد. */
    val loadedTemplateName: String? = null,
    val logic: FilterLogic = FilterLogic.AND,
    val drafts: List<ConditionDraft> = emptyList(),
    val protectedUsernames: String = "",
    val protectedProfiles: String = "",
    val phase: CleanupPhase = CleanupPhase.EDITING,
    val invalidDrafts: List<Int> = emptyList(),
    val issues: List<FilterIssue> = emptyList(),
    val preview: CleanupPreview? = null,
    /** الفلتر الذي بُنيت عليه المعاينة (لتفسير سبب إدراج كل عنصر). فارغ مع [previewShowsAll]. */
    val previewFilter: FilterGroup = FilterGroup(),
    val previewShowsAll: Boolean = false,
    val analysis: CleanupAnalysis? = null,
    val resultQuery: String = "",
    val selectedKeys: Set<String> = emptySet(),
    val confirmText: String = "",
    val progressDone: Int = 0,
    val progressTotal: Int = 0,
    val report: CleanupReport? = null,
    @StringRes val errorRes: Int? = null,
    /** كل القوالب المحفوظة في هذا التبويب (كل أنواعه). */
    val savedTemplates: List<CleanupTemplate> = emptyList(),
    val scan: CleanupScanState = CleanupScanState(),
    /** نتيجة مسح سجل الراوتر (بديل [report] لهدف ROUTER_LOGS). */
    val logsResult: LogsClearResult? = null,
    /** نص رفض الراوتر كما وصل (لمسح السجل)، يُعرض تحت رسالة الخطأ. */
    val errorDetail: String? = null
) {
    val clearsWholeBuffer: Boolean get() = CleanupCompatibility.clearsWholeBuffer(target)
    val deleteSupported: Boolean get() = CleanupCompatibility.deleteSupport(target).enabled
    val selectedItems: List<CleanupItem> get() = preview?.eligible?.filter { it.key in selectedKeys }.orEmpty()

    /** عناصر قابلة للحذف استبعدها المستخدم يدوياً بعد المعاينة. */
    val excludedCount: Int get() = ((preview?.eligible?.size ?: 0) - selectedItems.size).coerceAtLeast(0)

    /** هل يوجد ما يُنفَّذ: عناصر محددة، أو (للسجل) سطور في المخزن. */
    val hasSomethingToDelete: Boolean get() = if (clearsWholeBuffer) (preview?.total ?: 0) > 0 else selectedItems.isNotEmpty()

    val canOpenConfirm: Boolean get() = phase == CleanupPhase.PREVIEWED && hasSomethingToDelete

    val canDelete: Boolean get() = phase == CleanupPhase.PREVIEWED && step == CleanupStep.CONFIRM && if (clearsWholeBuffer)
        (preview?.total ?: 0) > 0 && confirmText.trim().toIntOrNull() == preview?.total
    else selectedItems.isNotEmpty() && confirmText.trim().toIntOrNull() == selectedItems.size
}

/**
 * CleanupViewModel - التنظيف الموجَّه. الدورة: نوع/قالب ← معايير ← معاينة (قراءة فقط) ← تحديد/استثناء ← تأكيد بعدد مطابق ← حذف على دفعات ← تقرير.
 * أي تعديل على النوع أو الشروط أو الحماية بعد المعاينة يُسقط المعاينة، فلا يُنفَّذ حذف على معاينة لا تطابق ما على الشاشة.
 * الفحص الذكي والمعاينة قراءة فقط؛ [execute] وحده يكتب على الراوتر، ولا يعمل إلا في خطوة التأكيد ([CleanupUiState.canDelete]).
 */
/** أقصى عدد يُحذف في تنفيذ يدوي واحد؛ الباقي يظهر في معاينة تالية. */
const val MANUAL_MAX_ITEMS = 500

open class CleanupViewModelBase(
    private val service: CleanupService,
    private val templates: CleanupTemplateStore,
    initialTarget: CleanupTarget
) : ViewModel() {

    private val scope = initialTarget.scope

    private val _ui = MutableStateFlow(CleanupUiState(target = initialTarget, savedTemplates = templates.forScope(scope)))
    val ui: StateFlow<CleanupUiState> = _ui.asStateFlow()

    private var job: Job? = null
    private var scanJob: Job? = null
    /** النوع الوحيد الذي تخدمه هذه الشاشة: يقتصر الفحص على قراءته. */
    private var focus: CleanupTarget? = null
    @Volatile private var stopRequested = false
    private var nextId = 1
    private var previewDescription = ""

    private fun edit(block: (CleanupUiState) -> CleanupUiState) = _ui.update { s ->
        if (s.phase == CleanupPhase.RUNNING || s.phase == CleanupPhase.LOADING) s
        else block(s).copy(phase = CleanupPhase.EDITING, preview = null, analysis = null, resultQuery = "", selectedKeys = emptySet(), confirmText = "", report = null, logsResult = null, errorRes = null, issues = emptyList(), invalidDrafts = emptyList())
    }

    private fun busy(s: CleanupUiState) = s.phase == CleanupPhase.RUNNING || s.phase == CleanupPhase.LOADING

    // ───────────── الخطوة 1: النوع والقوالب والاقتراحات ─────────────

    /** فحص ذكي (قراءة فقط) مرة واحدة ما لم يُعاد؛ تستدعيه الواجهة عند عرض الخطوة الأولى متصلةً بالراوتر. */
    fun scanIfNeeded() {
        val s = _ui.value
        if (s.scan.done || s.scan.loading || busy(s)) return
        scan()
    }

    /** يقيّد الـ ViewModel بشاشة وظيفة واحدة. */
    fun bind(target: CleanupTarget) {
        focus = target
        if (_ui.value.target != target) setTarget(target)
    }

    /** [onDone] يُستدعى بعد انتهاء القراءة (لسَلسَلة فحص عدة وظائف دون قراءات متزامنة). */
    fun scan(onDone: () -> Unit = {}) {
        val s = _ui.value
        if (busy(s) || s.scan.loading) { onDone(); return }
        val protection = CleanupProtection.parse(s.protectedUsernames, s.protectedProfiles)
        _ui.update { it.copy(scan = CleanupScanState(loading = true)) }
        scanJob?.cancel()
        scanJob = viewModelScope.launch {
            val datasets = ArrayList<CleanupDataset>()
            var firstError: ApiError? = null
            for (t in focus?.let { listOf(it) } ?: scope.schedulableTargets) {
                when (val r = service.load(t, protection)) {
                    is AppResult.Success -> datasets += r.data
                    is AppResult.Error -> if (firstError == null) firstError = r.error
                    is AppResult.Loading -> Unit
                }
            }
            // فشل كل القراءات = لا فحص؛ نجاح جزئي يُعرض (ما لم يُقرأ لا يظهر له عدّاد ولا يُخمَّن)
            val failedAll = datasets.isEmpty() && firstError != null
            _ui.update {
                it.copy(scan = CleanupScanState(
                    loading = false,
                    done = !failedAll,
                    result = if (failedAll) null else CleanupSuggestions.scan(datasets),
                    errorRes = if (failedAll) errorResOf(firstError!!) else null
                ))
            }
            onDone()
        }
    }

    /** يُسقط عدّادات قديمة بعد حذف تم من شاشة أخرى تقرأ البيانات نفسها. */
    fun invalidateScan() = _ui.update { if (it.scan.loading) it else it.copy(scan = CleanupScanState()) }

    fun setTarget(t: CleanupTarget) = edit { it.copy(target = t, drafts = emptyList(), presetId = null, loadedTemplateName = null) }

    /** فلتر مخصص لنوع معيّن: يفتح المعايير فارغة. */
    fun startCustom(t: CleanupTarget) = edit { it.copy(target = t, drafts = emptyList(), presetId = null, loadedTemplateName = null, logic = FilterLogic.AND, step = CleanupStep.CRITERIA) }

    /** يحمّل قالباً جاهزاً في المعايير (قابلة للتعديل). [thenPreview] = الانتقال مباشرة لمعاينة النتائج (للاقتراحات). */
    fun applyPreset(id: PresetId, thenPreview: Boolean) {
        val p = CleanupPresets.byId(id)
        if (busy(_ui.value)) return
        edit { s ->
            s.copy(
                target = p.target, logic = p.logic, presetId = p.id, loadedTemplateName = null,
                drafts = p.conditions.map { ConditionDraft.fromCondition(nextId++, it) },
                step = CleanupStep.CRITERIA
            )
        }
        if (thenPreview) runPreview()
    }

    /** يحمّل قالباً محفوظاً. القالب ذو المجموعات المتداخلة لا يُحمَّل جزئياً (يغيّر معناه). يعيد false إن رُفض. */
    fun applyTemplate(t: CleanupTemplate, thenPreview: Boolean): Boolean {
        val sections = CleanupDrafts.sectionsOf(t.filter)
        if (sections == null || busy(_ui.value)) return false
        edit { s ->
            s.copy(
                target = t.target, logic = FilterLogic.AND, presetId = null, loadedTemplateName = t.name,
                drafts = sections.filter { it.second.field.target == t.target }.map { (g, c) -> ConditionDraft.fromCondition(nextId++, c).copy(group = g) },
                protectedUsernames = t.protectedUsernames, protectedProfiles = t.protectedProfiles,
                step = CleanupStep.CRITERIA
            )
        }
        if (thenPreview) runPreview()
        return true
    }

    // ───────────── التنقل بين الخطوات ─────────────

    /** تنقل مسموح فقط للخلف أو لخطوة سبقت شروطها؛ لا يقفز لمعاينة/تأكيد دون معاينة صالحة، ولا يعمل أثناء القراءة أو الحذف. */
    fun goTo(step: CleanupStep) {
        val s = _ui.value
        if (busy(s)) return
        when (step) {
            CleanupStep.TYPE, CleanupStep.CRITERIA -> {
                if (s.phase == CleanupPhase.DONE) {
                    _ui.update { it.copy(phase = CleanupPhase.EDITING, preview = null, analysis = null, selectedKeys = emptySet(), confirmText = "", report = null, logsResult = null, scan = CleanupScanState(), step = step) }
                } else _ui.update { it.copy(step = step, errorRes = null) }
            }
            CleanupStep.REVIEW -> if (s.phase == CleanupPhase.PREVIEWED) _ui.update { it.copy(step = CleanupStep.REVIEW, confirmText = "") }
            CleanupStep.CONFIRM -> if (s.canOpenConfirm) _ui.update { it.copy(step = CleanupStep.CONFIRM, confirmText = "") }
        }
    }

    /** من المعايير: معاينة جديدة، أو العودة للمعاينة القائمة إن لم تتغير المعايير (التعديل يُسقطها فتُقرأ من جديد). */
    fun proceedFromCriteria() {
        if (_ui.value.phase == CleanupPhase.PREVIEWED) goTo(CleanupStep.REVIEW) else runPreview()
    }

    // ───────────── المعايير ─────────────

    fun setLogic(l: FilterLogic) = edit { it.copy(logic = l) }
    fun setProtectedUsernames(v: String) = edit { it.copy(protectedUsernames = v) }
    fun setProtectedProfiles(v: String) = edit { it.copy(protectedProfiles = v) }

    fun addCondition(group: DraftGroup = DraftGroup.ALL) = edit { s ->
        val f = CleanupCompatibility.fieldsFor(s.target).first()
        s.copy(drafts = s.drafts + ConditionDraft.defaultFor(nextId++, f).copy(group = group))
    }

    fun removeCondition(id: Int) = edit { s -> s.copy(drafts = s.drafts.filterNot { it.id == id }) }

    fun setField(id: Int, f: CleanupField) = edit { s -> s.copy(drafts = s.drafts.map { if (it.id == id) ConditionDraft.defaultFor(id, f).copy(group = it.group) else it }) }
    fun setOp(id: Int, op: ps.mgtik.hotspot.domain.cleanup.CleanupOp) = edit { s -> s.copy(drafts = s.drafts.map { if (it.id == id && op in CleanupOps.allowed(it.field)) it.copy(op = op) else it }) }
    fun setText(id: Int, v: String) = edit { s -> s.copy(drafts = s.drafts.map { if (it.id == id) it.copy(text = v) else it }) }
    fun setDataUnit(id: Int, u: DataUnit) = edit { s -> s.copy(drafts = s.drafts.map { if (it.id == id) it.copy(dataUnit = u) else it }) }
    fun setSpanUnit(id: Int, u: SpanUnit) = edit { s -> s.copy(drafts = s.drafts.map { if (it.id == id) it.copy(spanUnit = u) else it }) }

    // ───────────── الخطوة 3: المعاينة (Dry Run): قراءة فقط ─────────────

    fun runPreview() {
        val s = _ui.value
        if (busy(s)) return
        val build = CleanupDrafts.build(s.logic, s.drafts)
        // سجل الراوتر يُمسح كاملاً: بلا شروط تُعرض كل السطور للاطلاع (الفلتر هنا للبحث لا للتحديد)
        val showAll = s.clearsWholeBuffer && s.drafts.isEmpty()
        val issues = if (showAll) emptyList() else CleanupFilterEngine.validate(s.target, build.filter)
        if (build.invalid.isNotEmpty() || issues.isNotEmpty()) {
            _ui.update { it.copy(step = CleanupStep.CRITERIA, invalidDrafts = build.invalid, issues = issues, errorRes = null) }
            return
        }
        previewDescription = if (showAll) "ALL" else CleanupFilterEngine.describe(build.filter)
        scanJob?.cancel()
        _ui.update { it.copy(step = CleanupStep.REVIEW, phase = CleanupPhase.LOADING, invalidDrafts = emptyList(), issues = emptyList(), errorRes = null, report = null, preview = null, analysis = null, resultQuery = "", selectedKeys = emptySet(), confirmText = "", scan = if (it.scan.loading) CleanupScanState() else it.scan) }
        job = viewModelScope.launch {
            val protection = CleanupProtection.parse(s.protectedUsernames, s.protectedProfiles)
            when (val r = service.load(s.target, protection)) {
                is AppResult.Success -> {
                    val p = if (showAll) CleanupPreview(r.data.target, r.data.items.size, r.data.items, r.data.readAtMillis) else CleanupFilterEngine.preview(r.data, build.filter)
                    _ui.update {
                        it.copy(
                            phase = CleanupPhase.PREVIEWED, preview = p, previewFilter = build.filter, previewShowsAll = showAll,
                            analysis = CleanupAnalyzer.analyze(p), selectedKeys = p.eligible.take(MANUAL_MAX_ITEMS).map { i -> i.key }.toSet()
                        )
                    }
                }
                is AppResult.Error -> _ui.update { it.copy(phase = CleanupPhase.EDITING, step = CleanupStep.CRITERIA, errorRes = errorResOf(r.error)) }
                is AppResult.Loading -> Unit
            }
        }
    }

    // ───────────── التحديد والاستثناء ─────────────

    fun recordNames(): List<String> = service.recordNames()
    fun recordText(name: String): String = service.recordText(name)
    suspend fun historyText(view: HistoryView): String = service.historyText(view)
    suspend fun enableDiskLogging(): Boolean = service.enableDiskLogging() is AppResult.Success

    fun setResultQuery(q: String) = _ui.update { it.copy(resultQuery = q.take(60)) }

    fun toggle(key: String) = _ui.update { s ->
        if (s.phase != CleanupPhase.PREVIEWED) s
        else if (key !in s.selectedKeys && s.selectedKeys.size >= MANUAL_MAX_ITEMS) s
        else s.copy(selectedKeys = if (key in s.selectedKeys) s.selectedKeys - key else s.selectedKeys + key, confirmText = "")
    }

    fun selectAll() = _ui.update { s ->
        if (s.phase != CleanupPhase.PREVIEWED) s else s.copy(selectedKeys = s.preview?.eligible?.take(MANUAL_MAX_ITEMS)?.map { it.key }?.toSet().orEmpty(), confirmText = "")
    }

    fun selectNone() = _ui.update { s -> if (s.phase != CleanupPhase.PREVIEWED) s else s.copy(selectedKeys = emptySet(), confirmText = "") }

    fun setConfirmText(v: String) = _ui.update { if (it.phase == CleanupPhase.PREVIEWED) it.copy(confirmText = v.filter(Char::isDigit).take(9)) else it }

    // ───────────── الخطوة 4: التنفيذ (الحذف الوحيد في الشاشة) ─────────────

    fun execute() {
        val s = _ui.value
        if (!s.canDelete || !s.deleteSupported) return
        stopRequested = false
        if (s.clearsWholeBuffer) {
            _ui.update { it.copy(phase = CleanupPhase.RUNNING, progressDone = 0, progressTotal = 0, errorRes = null, errorDetail = null) }
            job = viewModelScope.launch {
                when (val r = service.clearRouterLogs(s.preview, s.confirmText.trim().toIntOrNull(), previewDescription)) {
                    is AppResult.Success -> _ui.update { it.copy(phase = CleanupPhase.DONE, logsResult = r.data, scan = CleanupScanState()) }
                    is AppResult.Error -> _ui.update { it.copy(phase = CleanupPhase.PREVIEWED, errorRes = errorResOf(r.error), errorDetail = r.error.message) }
                    is AppResult.Loading -> Unit
                }
            }
            return
        }
        val items = s.selectedItems
        _ui.update { it.copy(phase = CleanupPhase.RUNNING, progressDone = 0, progressTotal = items.size, errorRes = null) }
        job = viewModelScope.launch {
            val res = service.execute(
                preview = s.preview,
                selected = items,
                confirmedCount = s.confirmText.trim().toIntOrNull(),
                filterDescription = previewDescription,
                shouldStop = { stopRequested },
                onProgress = { done, total -> _ui.update { it.copy(progressDone = done, progressTotal = total) } }
            )
            when (res) {
                // العدّادات القديمة لم تعد صحيحة بعد الحذف: يُعاد الفحص عند العودة للخطوة الأولى
                is AppResult.Success -> _ui.update { it.copy(phase = CleanupPhase.DONE, report = res.data, scan = CleanupScanState()) }
                is AppResult.Error -> _ui.update { it.copy(phase = CleanupPhase.PREVIEWED, errorRes = errorResOf(res.error)) }
                is AppResult.Loading -> Unit
            }
        }
    }

    /** إيقاف لطيف: تنتهي الدفعة الجارية ويُوسَم الباقي «لم يُحاوَل» في التقرير. */
    fun requestStop() { stopRequested = true }

    /** بعد التقرير: عودة للمعايير مع إبقائها (معاينة جديدة تقرأ الراوتر من جديد). */
    fun newPreview() = goTo(CleanupStep.CRITERIA)

    /** بعد التقرير: تنظيف جديد من البداية. */
    fun restart() = goTo(CleanupStep.TYPE)

    // ───────────── القوالب المحفوظة ─────────────

    /** هل يوجد قالب محفوظ بالاسم نفسه للنوع الحالي (الحفظ سيستبدله). */
    fun templateNameExists(name: String): Boolean {
        val s = _ui.value
        val n = name.trim()
        return n.isNotEmpty() && s.savedTemplates.any { it.target == s.target && it.name.equals(n, ignoreCase = true) }
    }

    /** يحفظ المعايير الحالية (والحماية) كقالب. يعيد false إن كانت المعايير غير صالحة أو الاسم فارغاً (وتظهر الأخطاء في المعايير). */
    fun saveTemplate(rawName: String): Boolean {
        val s = _ui.value
        val name = rawName.trim().take(40)
        val build = CleanupDrafts.build(s.logic, s.drafts)
        val issues = CleanupFilterEngine.validate(s.target, build.filter)
        if (name.isEmpty() || build.invalid.isNotEmpty() || issues.isNotEmpty()) {
            _ui.update { it.copy(step = CleanupStep.CRITERIA, invalidDrafts = build.invalid, issues = issues) }
            return false
        }
        templates.save(CleanupTemplate(name, s.target, build.filter, s.protectedUsernames, s.protectedProfiles))
        _ui.update { it.copy(savedTemplates = templates.forScope(scope), loadedTemplateName = name) }
        return true
    }

    fun deleteTemplate(t: CleanupTemplate) {
        templates.delete(t.target, t.name)
        _ui.update { it.copy(savedTemplates = templates.forScope(scope)) }
    }

    @StringRes
    private fun errorResOf(e: ApiError): Int = when (e.code) {
        CleanupService.ERR_INVALID_TARGET -> R.string.umc_err_invalid_target
        CleanupService.ERR_LOGS_UNSUPPORTED -> R.string.umc_logs_unsupported
        CleanupService.ERR_NOT_CONFIRMED -> R.string.umc_err_not_confirmed
        CleanupService.ERR_SAFETY_BACKUP -> R.string.umc_err_safety_backup
        else -> ErrorTranslator.resIdOf(e)
    }
}

/** تبويب User Manager. */
@HiltViewModel
class CleanupViewModel @Inject constructor(service: CleanupService, templates: CleanupTemplateStore) :
    CleanupViewModelBase(service, templates, CleanupTarget.USERS)

/** تبويب Router (مستخدمو Hotspot وسجلات RouterOS): حالة مستقلة تماماً عن تبويب User Manager. */
@HiltViewModel
class RouterCleanupViewModel @Inject constructor(service: CleanupService, templates: CleanupTemplateStore) :
    CleanupViewModelBase(service, templates, CleanupTarget.HOTSPOT_USERS)
