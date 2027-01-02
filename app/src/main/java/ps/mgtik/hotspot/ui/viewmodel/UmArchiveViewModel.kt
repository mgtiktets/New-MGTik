package ps.mgtik.hotspot.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import ps.mgtik.hotspot.R
import ps.mgtik.hotspot.data.cleanup.CleanupRecords
import ps.mgtik.hotspot.data.cleanup.UmUserArchiveRecord
import javax.inject.Inject

data class UmArchiveUiState(
    val records: List<UmUserArchiveRecord> = emptyList(),
    val query: String = "",
    val loading: Boolean = false,
    val error: String? = null,
    val errorResId: Int? = null
) {
    val visibleRecords: List<UmUserArchiveRecord>
        get() = records.filter { record ->
            query.isBlank() ||
                record.username.contains(query.trim(), ignoreCase = true) ||
                record.routerHost.contains(query.trim(), ignoreCase = true) ||
                record.profile.contains(query.trim(), ignoreCase = true) ||
                record.comment.contains(query.trim(), ignoreCase = true) ||
                record.routerId.contains(query.trim(), ignoreCase = true)
        }.sortedByDescending { it.archivedAt }
}

@HiltViewModel
class UmArchiveViewModel @Inject constructor(
    private val recordsStore: CleanupRecords
) : ViewModel() {
    private val _state = MutableStateFlow(UmArchiveUiState())
    val state: StateFlow<UmArchiveUiState> = _state.asStateFlow()

    init { refresh() }

    fun setQuery(value: String) {
        _state.value = _state.value.copy(query = value)
    }

    fun refresh() {
        if (_state.value.loading) return
        _state.value = _state.value.copy(loading = true, error = null, errorResId = null)
        viewModelScope.launch {
            try {
                val archived = withContext(Dispatchers.IO) { recordsStore.archivedUmUsers() }
                _state.value = _state.value.copy(records = archived)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.value = _state.value.copy(
                    error = e.message,
                    errorResId = if (e.message.isNullOrBlank()) R.string.um_error_archive_load else null
                )
            } finally {
                _state.value = _state.value.copy(loading = false)
            }
        }
    }

    /** تصدير TSV محلي، بلا كلمات مرور أو أسرار. */
    fun exportText(): String {
        val rows = _state.value.visibleRecords
        val header = "archived_at\trouter_host\tusername\tprofile\tdisabled\tcomment\trouter_id\textras"
        val body = rows.joinToString("\n") { row ->
            listOf(row.archivedAt, row.routerHost, row.username, row.profile, row.disabled.toString(), row.comment, row.routerId, row.extras)
                .joinToString("\t") { it.replace('\t', ' ').replace('\n', ' ').replace('\r', ' ') }
        }
        return if (body.isBlank()) header else "$header\n$body"
    }
}
