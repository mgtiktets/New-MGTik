package ps.mgtik.hotspot.ui.viewmodel

import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import ps.mgtik.hotspot.R
import ps.mgtik.hotspot.core.result.ApiError
import ps.mgtik.hotspot.core.result.AppResult
import ps.mgtik.hotspot.data.scripts.RouterScript
import ps.mgtik.hotspot.data.scripts.RouterScriptsSource
import ps.mgtik.hotspot.data.scripts.ScriptSaveRequest
import ps.mgtik.hotspot.ui.util.ErrorTranslator
import javax.inject.Inject

data class RouterScriptsUiState(
    val loading: Boolean = false,
    val loaded: Boolean = false,
    val busy: Boolean = false,
    val scripts: List<RouterScript> = emptyList(),
    val interfaces: List<String> = emptyList(),
    @StringRes val errorRes: Int? = null,
    /** نص الراوتر كما وصل. */
    val errorDetail: String? = null,
    @StringRes val messageRes: Int? = null,
    /** يزيد بعد كل حفظ/حذف ناجح فتغلق الواجهة المحرر. */
    val savedSerial: Int = 0
)

@HiltViewModel
class RouterScriptsViewModel @Inject constructor(private val source: RouterScriptsSource) : ViewModel() {

    private val _ui = MutableStateFlow(RouterScriptsUiState())
    val ui: StateFlow<RouterScriptsUiState> = _ui.asStateFlow()

    fun load() {
        if (_ui.value.loading) return
        _ui.update { it.copy(loading = true, errorRes = null, errorDetail = null) }
        viewModelScope.launch { reload() }
    }

    fun clearNotices() = _ui.update { it.copy(errorRes = null, errorDetail = null, messageRes = null) }

    fun save(req: ScriptSaveRequest) = write(R.string.ops_sc_saved, closesEditor = true) { source.save(req) }
    fun runNow(script: RouterScript) = write(R.string.ops_sc_ran) { source.runNow(script.id) }
    fun delete(script: RouterScript) = write(R.string.ops_sc_deleted, closesEditor = true) { source.delete(script) }
    fun setScheduleEnabled(id: String, enabled: Boolean) = write(R.string.ops_sc_saved) { source.setScheduleEnabled(id, enabled) }

    private fun write(@StringRes done: Int, closesEditor: Boolean = false, block: suspend () -> AppResult<Unit>) {
        if (_ui.value.busy) return
        _ui.update { it.copy(busy = true, errorRes = null, errorDetail = null, messageRes = null) }
        viewModelScope.launch {
            when (val r = block()) {
                is AppResult.Success -> {
                    _ui.update { it.copy(messageRes = done, savedSerial = if (closesEditor) it.savedSerial + 1 else it.savedSerial) }
                    reload()
                }
                is AppResult.Error -> fail(r.error)
                is AppResult.Loading -> Unit
            }
            _ui.update { it.copy(busy = false) }
        }
    }

    private suspend fun reload() {
        when (val r = source.load()) {
            is AppResult.Success -> _ui.update { it.copy(loading = false, loaded = true, scripts = r.data.scripts, interfaces = r.data.interfaces) }
            is AppResult.Error -> { _ui.update { it.copy(loading = false) }; fail(r.error) }
            is AppResult.Loading -> Unit
        }
    }

    private fun fail(e: ApiError) = _ui.update { it.copy(errorRes = ErrorTranslator.resIdOf(e), errorDetail = e.message) }
}
