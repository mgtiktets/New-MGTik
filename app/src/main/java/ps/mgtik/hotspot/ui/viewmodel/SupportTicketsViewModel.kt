package ps.mgtik.hotspot.ui.viewmodel

import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import ps.mgtik.hotspot.core.result.ApiError
import ps.mgtik.hotspot.core.result.AppResult
import ps.mgtik.hotspot.data.customer.CustomerRepository
import ps.mgtik.hotspot.domain.model.*
import ps.mgtik.hotspot.domain.repository.ISupportRepository
import ps.mgtik.hotspot.domain.support.SupportDateRange
import ps.mgtik.hotspot.domain.support.SupportSort
import ps.mgtik.hotspot.domain.support.SupportTicketRules
import ps.mgtik.hotspot.domain.support.SupportTime
import ps.mgtik.hotspot.ui.util.ErrorTranslator
import javax.inject.Inject

data class SupportTicketsUiState(
    /** نتيجة الخادم (مرشَّحة بالحالة/النوع) قبل البحث وغير المقروء والتاريخ. */
    val loaded: List<SupportTicket> = emptyList(),
    val counts: SupportCounts = SupportCounts(),
    val countsLoaded: Boolean = false,
    val countsFailed: Boolean = false,
    val status: TicketStatus? = null,
    val type: TicketType? = null,
    val unreadOnly: Boolean = false,
    val dateRange: SupportDateRange = SupportDateRange.ALL,
    val sort: SupportSort = SupportSort.LATEST_ACTIVITY,
    val query: String = "",
    val limit: Int = SupportTicketsViewModel.PAGE_SIZE,
    val hasMore: Boolean = false,
    val isLoading: Boolean = true,
    @StringRes val loadErrorResId: Int? = null
) {
    val visible: List<SupportTicket>
        get() = SupportTicketRules.apply(loaded, query, unreadOnly, SupportTime.sinceIso(dateRange.days), sort)
}

/**
 * SupportTicketsViewModel - قائمة التذاكر. مستمع واحد للقائمة (flatMapLatest على معاملات الاستعلام)،
 * فتغيير الفلتر أو الصفحة يستبدله ولا يضيف ثانياً، ويلغى بتدمير الـ ViewModel (مغادرة الشاشة).
 * المؤشرات استعلامات count تُحدَّث بعد كل تغيّر في القائمة (مؤجَّلة لتجميع التحديثات المتتابعة).
 */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class SupportTicketsViewModel @Inject constructor(
    private val repository: ISupportRepository,
    private val customers: CustomerRepository
) : ViewModel() {

    private data class Params(val status: TicketStatus?, val type: TicketType?, val limit: Int, val nonce: Int)

    private val _uiState = MutableStateFlow(SupportTicketsUiState())
    val uiState: StateFlow<SupportTicketsUiState> = _uiState.asStateFlow()

    private val params = MutableStateFlow(Params(null, null, PAGE_SIZE, 0))
    private var countsJob: Job? = null
    private var indexJob: Job? = null
    private var lastIndexSig = 0

    init {
        viewModelScope.launch {
            params.flatMapLatest { p ->
                repository.observeTickets(p.status, p.type, p.limit)
                    .map<List<SupportTicket>, Result<List<SupportTicket>>> { Result.success(it) }
                    .catch { emit(Result.failure(it)) }
                    .map { r -> p to r }
            }.collect { (p, r) ->
                r.fold(
                    onSuccess = { list ->
                        _uiState.update { it.copy(loaded = list, isLoading = false, loadErrorResId = null, hasMore = list.size >= p.limit) }
                        refreshCountsSoon()
                        indexForCustomers(list)
                    },
                    onFailure = { e ->
                        _uiState.update { it.copy(isLoading = false, loadErrorResId = ErrorTranslator.resIdOf(ApiError.mapThrowable(e))) }
                    }
                )
            }
        }
    }

    /** فهرسة محلية لتذاكر القائمة المحمَّلة بحسب رقم العميل؛ فشلها لا يؤثر على القائمة. */
    private fun indexForCustomers(list: List<SupportTicket>) {
        // يُفهرس فقط عند تغيّر فعلي في التذاكر، والأحدث يلغي السابق (لا فهرسة متراكمة)
        val sig = list.fold(list.size) { h, t -> 31 * h + (t.id + t.lastMessageAt + t.status.name + t.messageCount).hashCode() }
        if (sig == lastIndexSig) return
        lastIndexSig = sig
        indexJob?.cancel()
        indexJob = viewModelScope.launch {
            try { customers.indexTickets(list) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) { lastIndexSig = 0 }
        }
    }

    private fun refreshCountsSoon() {
        countsJob?.cancel()
        countsJob = viewModelScope.launch {
            delay(600)
            try {
                when (val result = repository.counts()) {
                    is AppResult.Success -> _uiState.update { it.copy(counts = result.data, countsLoaded = true, countsFailed = false) }
                    is AppResult.Error -> _uiState.update { it.copy(countsFailed = true) }
                    AppResult.Loading -> Unit
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
                _uiState.update { it.copy(countsFailed = true) }
            }
        }
    }

    private fun resetPaging(status: TicketStatus? = _uiState.value.status, type: TicketType? = _uiState.value.type) {
        _uiState.update { it.copy(status = status, type = type, limit = PAGE_SIZE, isLoading = true) }
        params.update { Params(status, type, PAGE_SIZE, it.nonce) }
    }

    fun setStatus(status: TicketStatus?) { if (status != _uiState.value.status) resetPaging(status = status) }
    fun setType(type: TicketType?) { if (type != _uiState.value.type) resetPaging(type = type) }
    fun setUnreadOnly(v: Boolean) = _uiState.update { it.copy(unreadOnly = v) }
    fun setDateRange(r: SupportDateRange) = _uiState.update { it.copy(dateRange = r) }
    fun setSort(s: SupportSort) = _uiState.update { it.copy(sort = s) }
    fun setQuery(q: String) = _uiState.update { it.copy(query = q) }

    fun clearFilters() {
        _uiState.update { it.copy(unreadOnly = false, dateRange = SupportDateRange.ALL, sort = SupportSort.LATEST_ACTIVITY, query = "") }
        resetPaging(status = null, type = null)
    }

    /** صفحة تالية: يزيد حد المستمع الوحيد (لا مستمع جديد). */
    fun loadMore() {
        val s = _uiState.value
        if (!s.hasMore || s.isLoading) return
        val next = s.limit + PAGE_SIZE
        _uiState.update { it.copy(limit = next) }
        params.update { it.copy(limit = next) }
    }

    fun retry() {
        _uiState.update { it.copy(isLoading = true, loadErrorResId = null) }
        params.update { it.copy(nonce = it.nonce + 1) }
    }

    companion object { const val PAGE_SIZE = 20 }
}
