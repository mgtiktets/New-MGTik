package ps.mgtik.hotspot.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import ps.mgtik.hotspot.data.local.dao.BatchLogDao
import ps.mgtik.hotspot.data.local.entity.BatchItemEntity
import javax.inject.Inject

/** [days] = 0 لكل الفترات، 1 لليوم الحالي. */
data class BatchQuery(
    val text: String = "", val source: String = "", val kind: String = "", val profile: String = "",
    val days: Int = 0, val limit: Int = 50
) {
    fun since(now: Long = System.currentTimeMillis()): Long {
        if (days <= 0) return 0L
        val start = java.util.Calendar.getInstance().apply {
            timeInMillis = now
            set(java.util.Calendar.HOUR_OF_DAY, 0); set(java.util.Calendar.MINUTE, 0)
            set(java.util.Calendar.SECOND, 0); set(java.util.Calendar.MILLISECOND, 0)
            add(java.util.Calendar.DAY_OF_YEAR, -(days - 1))
        }
        return start.timeInMillis
    }
    val like: String get() = "%" + text.trim() + "%"
}

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class BatchLogViewModel @Inject constructor(private val dao: BatchLogDao) : ViewModel() {

    val query = MutableStateFlow(BatchQuery())
    val selected = MutableStateFlow(emptySet<String>())

    val rows = query.flatMapLatest { dao.page(it.source, it.kind, it.profile, it.since(), it.like, it.limit) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val stats = query.map { it.copy(limit = 0) }.distinctUntilChanged()
        .flatMapLatest { dao.stats(it.source, it.kind, it.profile, it.since(), it.like) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val profiles = dao.profiles().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    fun change(transform: (BatchQuery) -> BatchQuery) {
        query.update { transform(it).copy(limit = 50) }
        selected.value = emptySet()
    }
    fun loadMore() = query.update { it.copy(limit = it.limit + 50) }
    fun toggle(id: String) = selected.update { if (id in it) it - id else it + id }

    suspend fun items(ids: Collection<String>): List<BatchItemEntity> = ids.chunked(500).flatMap { dao.items(it) }
}
