package ps.mgtik.hotspot.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import ps.mgtik.hotspot.ops.core.OpsLink
import ps.mgtik.hotspot.ops.core.OpsNavigator
import ps.mgtik.hotspot.ops.core.OpsSeverity
import ps.mgtik.hotspot.ops.core.targetsDiagnostics
import ps.mgtik.hotspot.ops.data.IssueDetail
import ps.mgtik.hotspot.ops.data.IssueFilter
import ps.mgtik.hotspot.ops.data.RoomIssueStore
import ps.mgtik.hotspot.ops.diagnostics.IssueCategory
import ps.mgtik.hotspot.ops.diagnostics.IssueDomain
import ps.mgtik.hotspot.ops.diagnostics.IssueLifecycle
import ps.mgtik.hotspot.ops.diagnostics.IssueStatus
import ps.mgtik.hotspot.ops.diagnostics.IssueSummary
import javax.inject.Inject

enum class StatusMode(val statuses: Set<IssueStatus>) {
    OPEN(IssueLifecycle.OPEN), RESOLVED(setOf(IssueStatus.RESOLVED)), ALL(IssueStatus.entries.toSet())
}
enum class TimeWindow(val ms: Long) { DAY(24L * 3600_000), WEEK(7L * 24 * 3600_000), ALL(0) }

data class DiagnosticsFilters(
    val status: StatusMode = StatusMode.OPEN,
    val domain: IssueDomain? = null,
    val errorsOnly: Boolean = false,
    val window: TimeWindow = TimeWindow.ALL,
    val query: String = ""
)

@OptIn(ExperimentalCoroutinesApi::class, FlowPreview::class)
@HiltViewModel
class DiagnosticsViewModel @Inject constructor(private val store: RoomIssueStore, private val navigator: OpsNavigator) : ViewModel() {

    private val _filters = MutableStateFlow(DiagnosticsFilters())
    val filters: StateFlow<DiagnosticsFilters> = _filters

    private val _selected = MutableStateFlow<String?>(null)
    val selected: StateFlow<String?> = _selected

    val issues: StateFlow<List<IssueSummary>> = _filters.debounce(200).flatMapLatest { f ->
        store.observeIssues(
            IssueFilter(
                statuses = f.status.statuses,
                categories = IssueCategory.entries.filter { f.domain == null || it.domain == f.domain }.toSet(),
                minSeverity = if (f.errorsOnly) OpsSeverity.ERROR else OpsSeverity.DEBUG,
                sinceMs = if (f.window == TimeWindow.ALL) 0 else System.currentTimeMillis() - f.window.ms,
                query = f.query
            )
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** تفاصيل المشكلة المختارة؛ تُعاد عند تغيّر صفها (حدث جديد أو تغيير حالة). */
    val detail: StateFlow<IssueDetail?> = _selected.flatMapLatest { fp ->
        if (fp == null) flowOf(null) else store.observeIssue(fp).map { if (it == null) null else store.detail(fp, System.currentTimeMillis()) }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    fun update(block: (DiagnosticsFilters) -> DiagnosticsFilters) = _filters.update(block)
    fun select(fingerprint: String?) { _selected.value = fingerprint }
    fun changeStatus(fp: String, to: IssueStatus) { viewModelScope.launch { runCatching { store.changeStatus(fp, to, System.currentTimeMillis()) } } }
    fun saveNote(fp: String, note: String) { viewModelScope.launch { runCatching { store.setNote(fp, note) } } }

    fun openChain(correlationId: String) = navigator.open(OpsLink.Chain(correlationId))
    fun openEvent(id: Long) = navigator.open(OpsLink.Event(id))

    // يُوضع آخر الصنف: يستعمل _selected المُعرَّف أعلاه
    init {
        viewModelScope.launch {
            navigator.pending.collect { link ->
                if (link is OpsLink.Issue && link.targetsDiagnostics()) { _selected.value = link.fingerprint; navigator.consume(link) }
            }
        }
    }
}
