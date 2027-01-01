package ps.mgtik.hotspot.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import ps.mgtik.hotspot.data.cleanup.schedule.CleanupScheduleRunner
import ps.mgtik.hotspot.data.cleanup.schedule.CleanupScheduleStore
import ps.mgtik.hotspot.data.cleanup.schedule.CleanupScheduler
import ps.mgtik.hotspot.domain.cleanup.*
import ps.mgtik.hotspot.domain.cleanup.schedule.*
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID
import javax.inject.Inject

/** نموذج تحرير مجدول (جديد أو قائم). نصوص الإدخال تبقى نصوصاً حتى الحفظ. */
data class ScheduleEditor(
    val id: String? = null,
    val name: String = "",
    val target: CleanupTarget,
    val logic: FilterLogic = FilterLogic.AND,
    val drafts: List<ConditionDraft> = emptyList(),
    val protectedUsernames: String = "",
    val protectedProfiles: String = "",
    val kind: ScheduleKind = ScheduleKind.DAILY,
    val startDate: String = LocalDate.now().toString(),
    val hour: String = "3",
    val minute: String = "0",
    val weekdays: Set<Int> = setOf(5),
    val dayOfMonth: String = "1",
    val intervalHours: String = "24",
    val enabled: Boolean = true,
    val maxItems: String = "200",
    val minEntries: String = "1",
    val issues: List<ScheduleIssue> = emptyList(),
    val invalidDrafts: List<Int> = emptyList()
)

data class ScheduleUiState(
    val scope: CleanupScope = CleanupScope.UM,
    val schedules: List<CleanupSchedule> = emptyList(),
    val editor: ScheduleEditor? = null,
    val historyFor: CleanupSchedule? = null,
    val history: List<ScheduleRun> = emptyList(),
    val runningIds: Set<String> = emptySet(),
    val lastManual: ScheduleRun? = null,
    val deleteConfirm: CleanupSchedule? = null
)

/** إدارة مجدولات تبويب واحد (UM أو ROUTER). كل مجدول مستقل: حفظ/إيقاف/حذف أحدها لا يمس غيره. */
open class CleanupScheduleViewModelBase(
    private val scope: CleanupScope,
    private val store: CleanupScheduleStore,
    private val runner: CleanupScheduleRunner,
    private val scheduler: CleanupScheduler
) : ViewModel() {

    private data class Local(val editor: ScheduleEditor? = null, val historyId: String? = null, val running: Set<String> = emptySet(), val lastManual: ScheduleRun? = null, val deleteId: String? = null)

    private val local = MutableStateFlow(Local())
    private var nextId = 1

    val ui: StateFlow<ScheduleUiState> = combine(store.all, local) { all, l ->
        val mine = all.filter { it.scope == scope }.sortedBy { it.name.lowercase() }
        val hist = l.historyId?.let { id -> mine.firstOrNull { it.id == id } }
        ScheduleUiState(scope, mine, l.editor, hist, hist?.let { store.runs(it.id) }.orEmpty(), l.running, l.lastManual, l.deleteId?.let { id -> mine.firstOrNull { it.id == id } })
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ScheduleUiState(scope))

    // ───────────── المحرر ─────────────

    fun newSchedule() {
        val target = scope.schedulableTargets.first()
        local.update { it.copy(editor = ScheduleEditor(target = target)) }
    }

    fun edit(s: CleanupSchedule) = local.update {
        it.copy(editor = ScheduleEditor(
            id = s.id, name = s.name, target = s.target, logic = FilterLogic.AND,
            drafts = CleanupDrafts.sectionsOf(s.filter).orEmpty().map { (g, c) -> ConditionDraft.fromCondition(nextId++, c).copy(group = g) },
            protectedUsernames = s.protectedUsernames, protectedProfiles = s.protectedProfiles, kind = s.kind, startDate = s.startDate,
            hour = s.hour.toString(), minute = s.minute.toString(), weekdays = s.weekdays, dayOfMonth = s.dayOfMonth.toString(),
            intervalHours = trimHours(s.intervalMinutes), enabled = s.enabled, maxItems = s.maxItems.toString(), minEntries = s.minEntries.toString()
        ))
    }

    private fun trimHours(min: Long): String = if (min % 60 == 0L) (min / 60).toString() else (min / 60.0).toString()

    fun dismissEditor() = local.update { it.copy(editor = null) }

    private fun ed(block: (ScheduleEditor) -> ScheduleEditor) = local.update { l -> l.copy(editor = l.editor?.let { block(it).copy(issues = emptyList(), invalidDrafts = emptyList()) }) }

    fun setName(v: String) = ed { it.copy(name = v.take(40)) }
    fun setTarget(t: CleanupTarget) = ed { it.copy(target = t, drafts = emptyList()) }
    fun setKind(k: ScheduleKind) = ed { it.copy(kind = k) }
    fun setStartDate(v: String) = ed { it.copy(startDate = v.take(10)) }
    fun setHour(v: String) = ed { it.copy(hour = v.filter(Char::isDigit).take(2)) }
    fun setMinute(v: String) = ed { it.copy(minute = v.filter(Char::isDigit).take(2)) }
    fun toggleWeekday(d: Int) = ed { it.copy(weekdays = if (d in it.weekdays) it.weekdays - d else it.weekdays + d) }
    fun setDayOfMonth(v: String) = ed { it.copy(dayOfMonth = v.filter(Char::isDigit).take(2)) }
    fun setIntervalHours(v: String) = ed { it.copy(intervalHours = v.filter { c -> c.isDigit() || c == '.' }.take(6)) }
    fun setEditorEnabled(v: Boolean) = ed { it.copy(enabled = v) }
    fun setMaxItems(v: String) = ed { it.copy(maxItems = v.filter(Char::isDigit).take(6)) }
    fun setMinEntries(v: String) = ed { it.copy(minEntries = v.filter(Char::isDigit).take(6)) }
    fun setLogic(l: FilterLogic) = ed { it.copy(logic = l) }
    fun setProtectedUsernames(v: String) = ed { it.copy(protectedUsernames = v) }
    fun setProtectedProfiles(v: String) = ed { it.copy(protectedProfiles = v) }

    fun addCondition(group: DraftGroup = DraftGroup.ALL) = ed { e -> e.copy(drafts = e.drafts + ConditionDraft.defaultFor(nextId++, CleanupCompatibility.fieldsFor(e.target).first()).copy(group = group)) }
    fun removeCondition(id: Int) = ed { e -> e.copy(drafts = e.drafts.filterNot { it.id == id }) }
    fun setField(id: Int, f: CleanupField) = ed { e -> e.copy(drafts = e.drafts.map { if (it.id == id) ConditionDraft.defaultFor(id, f).copy(group = it.group) else it }) }
    fun setOp(id: Int, op: CleanupOp) = ed { e -> e.copy(drafts = e.drafts.map { if (it.id == id && op in CleanupOps.allowed(it.field)) it.copy(op = op) else it }) }
    fun setText(id: Int, v: String) = ed { e -> e.copy(drafts = e.drafts.map { if (it.id == id) it.copy(text = v) else it }) }
    fun setDataUnit(id: Int, u: DataUnit) = ed { e -> e.copy(drafts = e.drafts.map { if (it.id == id) it.copy(dataUnit = u) else it }) }
    fun setSpanUnit(id: Int, u: SpanUnit) = ed { e -> e.copy(drafts = e.drafts.map { if (it.id == id) it.copy(spanUnit = u) else it }) }

    private fun candidateOf(e: ScheduleEditor, existing: CleanupSchedule?, now: Long): Pair<CleanupSchedule, List<Int>> {
        val build = CleanupDrafts.build(e.logic, e.drafts)
        val interval = ((e.intervalHours.toDoubleOrNull() ?: 0.0) * 60).toLong()
        val c = CleanupSchedule(
            id = e.id ?: "tmp", scope = scope, name = e.name.trim(), target = e.target,
            filter = if (e.target == CleanupTarget.ROUTER_LOGS) FilterGroup() else build.filter,
            protectedUsernames = e.protectedUsernames, protectedProfiles = e.protectedProfiles, kind = e.kind, startDate = e.startDate.trim(),
            hour = e.hour.toIntOrNull() ?: -1, minute = e.minute.toIntOrNull() ?: -1, weekdays = e.weekdays,
            dayOfMonth = e.dayOfMonth.toIntOrNull() ?: 0, intervalMinutes = interval, enabled = e.enabled,
            maxItems = e.maxItems.toIntOrNull() ?: 0, minEntries = e.minEntries.toIntOrNull() ?: 0,
            anchorMillis = existing?.anchorMillis ?: now
        )
        return c to (if (e.target == CleanupTarget.ROUTER_LOGS) emptyList() else build.invalid)
    }

    /** الموعد القادم المتوقع لما في المحرر الآن (للمعاينة الحية)؛ null إن كان التوقيت غير صالح بعد. */
    fun nextPreview(e: ScheduleEditor): Long? {
        val now = System.currentTimeMillis()
        val (c, _) = candidateOf(e, e.id?.let { store.get(it) }, now)
        val timing = setOf(ScheduleIssue.TIME_INVALID, ScheduleIssue.START_DATE_INVALID, ScheduleIssue.WEEKDAYS_EMPTY, ScheduleIssue.DAY_OF_MONTH_INVALID, ScheduleIssue.INTERVAL_INVALID, ScheduleIssue.ONCE_IN_PAST)
        val zone = ZoneId.systemDefault()
        if (CleanupScheduleMath.validate(c, now, zone).any { it in timing }) return null
        // المعاينة تتجاهل المرجع القديم: مجدول معدَّل التوقيت يبدأ من الآن
        return CleanupScheduleMath.nextSlotAfter(c.copy(anchorMillis = now), now, zone)
    }

    fun setTime(h: Int, m: Int) = ed { it.copy(hour = h.toString(), minute = m.toString()) }

    /** قوالب جاهزة تفتح المحرر معبّأً للمراجعة (لا تُحفظ تلقائياً). */
    fun newFromTemplate(t: ScheduleTemplate) {
        val drafts = t.conditions.map { ConditionDraft.fromCondition(nextId++, it) }
        local.update {
            it.copy(editor = ScheduleEditor(
                target = t.target, drafts = drafts, kind = t.kind, hour = t.hour.toString(), minute = "0",
                weekdays = t.weekdays, dayOfMonth = t.dayOfMonth.toString(), intervalHours = "24", minEntries = t.minEntries.toString(),
                startDate = LocalDate.now().toString()
            ))
        }
    }

    /** يتحقق ويحفظ. التعديل يحتفظ بحالة التشغيل؛ تغيير التوقيت أو تفعيل مجدول متوقف يعيد ضبط المرجع فلا تُعوَّض مواعيد سابقة. */
    fun save() {
        val e = local.value.editor ?: return
        val now = System.currentTimeMillis()
        val existing = e.id?.let { store.get(it) }
        val (c0, badDrafts) = candidateOf(e, existing, now)
        val candidate = c0.copy(id = e.id ?: UUID.randomUUID().toString())
        val issues = CleanupScheduleMath.validate(candidate, now, ZoneId.systemDefault())
        if (issues.isNotEmpty() || badDrafts.isNotEmpty()) {
            local.update { it.copy(editor = e.copy(issues = issues, invalidDrafts = badDrafts)) }
            return
        }
        val timingChanged = existing == null || existing.kind != candidate.kind || existing.startDate != candidate.startDate || existing.hour != candidate.hour ||
            existing.minute != candidate.minute || existing.weekdays != candidate.weekdays || existing.dayOfMonth != candidate.dayOfMonth ||
            existing.intervalMinutes != candidate.intervalMinutes || (!existing.enabled && candidate.enabled)
        val toSave = if (existing == null) candidate else existing.copy(
            name = candidate.name, target = candidate.target, filter = candidate.filter, protectedUsernames = candidate.protectedUsernames,
            protectedProfiles = candidate.protectedProfiles, kind = candidate.kind, startDate = candidate.startDate, hour = candidate.hour, minute = candidate.minute,
            weekdays = candidate.weekdays, dayOfMonth = candidate.dayOfMonth, intervalMinutes = candidate.intervalMinutes, enabled = candidate.enabled,
            maxItems = candidate.maxItems, minEntries = candidate.minEntries,
            anchorMillis = if (timingChanged) now else existing.anchorMillis,
            lastDoneSlot = if (timingChanged && existing.kind == ScheduleKind.ONCE) 0L else existing.lastDoneSlot
        )
        store.upsert(toSave)
        scheduler.reschedule()
        local.update { it.copy(editor = null) }
    }

    // ───────────── إدارة ─────────────

    fun setEnabled(s: CleanupSchedule, enabled: Boolean) {
        store.update(s.id) { it.copy(enabled = enabled, anchorMillis = if (enabled && !it.enabled) System.currentTimeMillis() else it.anchorMillis) }
        scheduler.reschedule()
    }

    fun requestDelete(s: CleanupSchedule) = local.update { it.copy(deleteId = s.id) }
    fun dismissDelete() = local.update { it.copy(deleteId = null) }

    fun confirmDelete() {
        val id = local.value.deleteId ?: return
        store.delete(id)
        scheduler.reschedule()
        local.update { it.copy(deleteId = null, historyId = it.historyId.takeIf { h -> h != id }) }
    }

    fun runNow(s: CleanupSchedule) {
        if (s.id in local.value.running) return
        local.update { it.copy(running = it.running + s.id) }
        viewModelScope.launch {
            val r = try { runner.runNow(s.id) } finally { local.update { it.copy(running = it.running - s.id) } }
            local.update { it.copy(lastManual = r) }
        }
    }

    fun consumeManual() = local.update { it.copy(lastManual = null) }
    fun showHistory(s: CleanupSchedule) = local.update { it.copy(historyId = s.id) }
    fun hideHistory() = local.update { it.copy(historyId = null) }
}

@HiltViewModel
class UmCleanupScheduleViewModel @Inject constructor(store: CleanupScheduleStore, runner: CleanupScheduleRunner, scheduler: CleanupScheduler) :
    CleanupScheduleViewModelBase(CleanupScope.UM, store, runner, scheduler)

@HiltViewModel
class RouterCleanupScheduleViewModel @Inject constructor(store: CleanupScheduleStore, runner: CleanupScheduleRunner, scheduler: CleanupScheduler) :
    CleanupScheduleViewModelBase(CleanupScope.ROUTER, store, runner, scheduler)

/** قالب مجدول جاهز: يُنشأ منه محرر معبّأ مسبقاً. */
data class ScheduleTemplate(
    val key: String,
    val target: CleanupTarget,
    val conditions: List<FilterCondition>,
    val kind: ScheduleKind,
    val hour: Int = 3,
    val weekdays: Set<Int> = emptySet(),
    val dayOfMonth: Int = 1,
    val minEntries: Int = 1
) {
    companion object {
        fun forScope(scope: CleanupScope): List<ScheduleTemplate> = when (scope) {
            CleanupScope.UM -> listOf(
                ScheduleTemplate("um_expired_daily", CleanupTarget.USERS, listOf(FilterCondition(CleanupField.USER_STATE, CleanupOp.EQ, "EXPIRED")), ScheduleKind.DAILY),
                ScheduleTemplate("um_ended_sessions_weekly", CleanupTarget.SESSIONS, listOf(FilterCondition(CleanupField.SESSION_STATE, CleanupOp.EQ, "ENDED")), ScheduleKind.WEEKLY, weekdays = setOf(5))
            )
            CleanupScope.ROUTER -> listOf(
                ScheduleTemplate("hs_expired_daily", CleanupTarget.HOTSPOT_USERS, listOf(FilterCondition(CleanupField.HS_USER_STATE, CleanupOp.EQ, "EXPIRED")), ScheduleKind.DAILY),
                ScheduleTemplate("hs_disabled_weekly", CleanupTarget.HOTSPOT_USERS, listOf(FilterCondition(CleanupField.HS_USER_DISABLED, CleanupOp.EQ, "YES")), ScheduleKind.WEEKLY, weekdays = setOf(5))
            )
        }
    }
}
