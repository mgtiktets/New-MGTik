package ps.mgtik.hotspot.ui.viewmodel

import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import ps.mgtik.hotspot.core.result.AppResult
import ps.mgtik.hotspot.domain.model.LogCategory
import ps.mgtik.hotspot.domain.model.LogEventKind
import ps.mgtik.hotspot.domain.model.UmLogEntry
import ps.mgtik.hotspot.domain.repository.IUmLogRepository
import ps.mgtik.hotspot.domain.usecase.LogPeriod
import ps.mgtik.hotspot.domain.usecase.UmLogQuery
import ps.mgtik.hotspot.domain.usecase.UmLogSearchResult
import ps.mgtik.hotspot.ui.util.ErrorTranslator
import javax.inject.Inject

/** حالة البحث. Idle = لم يُضغط «بحث» بعد: لا سجلات ولا طلبات للراوتر. */
sealed interface LogsSearchState {
    data object Idle : LogsSearchState
    data object Searching : LogsSearchState
    data class Done(val result: UmLogSearchResult, val visibleCount: Int = LogsViewModel.PAGE_SIZE) : LogsSearchState
    data class Failed(@StringRes val errorResId: Int) : LogsSearchState
}

data class LogsUiState(
    /** معايير النموذج الحالية؛ تعديلها لا يطلب شيئاً من الراوتر. */
    val form: UmLogQuery = UmLogQuery(),
    val search: LogsSearchState = LogsSearchState.Idle,
    val selected: UmLogEntry? = null,
    /** المعايير التي نُفِّذ بها آخر بحث (للتنبيه بأن النموذج تغيّر منذ ذلك). */
    val lastQuery: UmLogQuery? = null,
    val needCriterion: Boolean = false
) {
    val formChangedSinceSearch: Boolean get() = lastQuery != null && lastQuery != form.normalized()
}

/**
 * LogsViewModel - شاشة بحث واستعلام فقط: لا قراءة عند الفتح ولا عند تعديل المعايير. الطلب الوحيد للراوتر يخرج من [search]/[refresh].
 * بحث واحد في كل مرة (ضغطة أثناء البحث تُتجاهل)، و«تحميل المزيد» من نتيجة محفوظة في الذاكرة بلا أي طلب جديد.
 */
@HiltViewModel
class LogsViewModel @Inject constructor(
    private val repository: IUmLogRepository
) : ViewModel() {

    private val _uiState = MutableStateFlow(LogsUiState())
    val uiState: StateFlow<LogsUiState> = _uiState.asStateFlow()
    private var job: Job? = null

    fun setUsername(v: String) = edit { it.copy(username = v) }
    fun setKeyword(v: String) = edit { it.copy(keyword = v) }
    fun setRawType(v: String?) = edit { it.copy(rawType = if (it.rawType == v) null else v) }
    fun setCategory(c: LogCategory?) = edit { it.copy(category = if (it.category == c) null else c) }
    fun setKind(k: LogEventKind?) = edit { it.copy(kind = k) }
    fun setPeriod(p: LogPeriod) = edit { it.copy(period = p) }

    private fun edit(f: (UmLogQuery) -> UmLogQuery) = _uiState.update { it.copy(form = f(it.form), needCriterion = false) }

    /** زر «بحث». */
    fun search() = run(force = false)

    /** تحديث النتائج بالمعايير التي نُفِّذ بها آخر بحث (يتجاوز نتيجة الـ30 ثانية). */
    fun refresh() { _uiState.value.lastQuery?.let { run(force = true, query = it) } }

    private fun run(force: Boolean, query: UmLogQuery = _uiState.value.form.normalized()) {
        if (_uiState.value.search is LogsSearchState.Searching) return
        if (query.activeCount == 0) { _uiState.update { it.copy(needCriterion = true) }; return }
        _uiState.update { it.copy(search = LogsSearchState.Searching, lastQuery = query, selected = null, needCriterion = false) }
        job = viewModelScope.launch {
            val res = try { repository.search(query, forceRefresh = force) } catch (e: CancellationException) { throw e }
            _uiState.update { s ->
                when (res) {
                    is AppResult.Success -> s.copy(search = LogsSearchState.Done(res.data))
                    is AppResult.Error -> s.copy(search = LogsSearchState.Failed(ErrorTranslator.resIdOf(res.error)))
                    is AppResult.Loading -> s
                }
            }
        }
    }

    /** إلغاء بحث جارٍ (يقطع تبادل الراوتر) والعودة إلى الحالة الابتدائية. */
    fun cancel() {
        job?.cancel(); job = null
        _uiState.update { it.copy(search = LogsSearchState.Idle, lastQuery = null) }
    }

    /** مسح المعايير والنتائج (بلا طلب). */
    fun clear() {
        job?.cancel(); job = null
        _uiState.value = LogsUiState()
    }

    /** الدفعة التالية من النتيجة المحفوظة؛ لا طلب للراوتر. */
    fun loadMore() = _uiState.update { s ->
        (s.search as? LogsSearchState.Done)?.let { d -> s.copy(search = d.copy(visibleCount = d.visibleCount + PAGE_SIZE)) } ?: s
    }

    fun select(e: UmLogEntry?) = _uiState.update { it.copy(selected = e) }

    companion object { const val PAGE_SIZE = 50 }
}
