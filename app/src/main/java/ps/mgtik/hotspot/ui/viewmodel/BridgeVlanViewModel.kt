package ps.mgtik.hotspot.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import ps.mgtik.hotspot.core.result.AppResult
import ps.mgtik.hotspot.data.switching.BridgeVlanSnapshot
import ps.mgtik.hotspot.data.switching.BridgeVlanSource
import ps.mgtik.hotspot.domain.model.RouterConfig
import ps.mgtik.hotspot.domain.repository.IRouterStateManager
import ps.mgtik.hotspot.domain.switching.BridgeVlanTemplates
import javax.inject.Inject

data class BridgeVlanUiState(
    val snapshot: BridgeVlanSnapshot? = null,
    val busy: Boolean = false,
    val message: String = "",
    val pendingRequest: BridgeVlanTemplates.Request? = null,
    val pendingTag: String? = null
)

@HiltViewModel
class BridgeVlanViewModel @Inject constructor(
    private val source: BridgeVlanSource,
    private val router: IRouterStateManager
) : ViewModel() {
    private val _state = MutableStateFlow(BridgeVlanUiState())
    val state: StateFlow<BridgeVlanUiState> = _state.asStateFlow()
    private val config: RouterConfig get() = router.status.value.config

    init { refresh() }

    fun refresh() {
        if (_state.value.busy) return
        _state.update { it.copy(busy = true, message = "") }
        viewModelScope.launch {
            try {
                when (val result = source.read(config)) {
                    is AppResult.Success -> {
                        val pending = result.data.rows["/system/scheduler"].orEmpty()
                            .firstOrNull { it["name"].orEmpty().startsWith("mgtik-vlan-") }?.get("name")
                        val schedulerKnown = "/system/scheduler" !in result.data.errors
                        _state.update { it.copy(snapshot = result.data, pendingTag = if (schedulerKnown) pending else it.pendingTag,
                            pendingRequest = if (schedulerKnown && pending == null) null else it.pendingRequest, busy = false) }
                    }
                    is AppResult.Error -> _state.update { it.copy(busy = false, message = "تعذرت قراءة الراوتر: ${result.error.message}") }
                    AppResult.Loading -> _state.update { it.copy(busy = false) }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                _state.update { it.copy(busy = false, message = error.message ?: "تعذرت قراءة إعدادات الجسور") }
            }
        }
    }

    fun apply(request: BridgeVlanTemplates.Request) = runOperation("تطبيق إعداد الجسر وVLAN") {
        val result = source.apply(config, request)
        if (result is AppResult.Success) _state.update { it.copy(pendingRequest = request, pendingTag = request.tag) }
        result
    }

    fun confirm() {
        val request = _state.value.pendingRequest ?: return
        runOperation("تثبيت التكوين") {
            val result = source.confirm(config, request)
            if (result is AppResult.Success) _state.update { it.copy(pendingRequest = null, pendingTag = null) }
            result
        }
    }

    fun rollback() {
        val tag = _state.value.pendingTag ?: return
        runOperation("التراجع عن التكوين") {
            val result = source.rollback(config, tag)
            if (result is AppResult.Success) _state.update { it.copy(pendingRequest = null, pendingTag = null) }
            result
        }
    }

    private fun runOperation(label: String, action: suspend () -> AppResult<*>) {
        if (_state.value.busy) return
        _state.update { it.copy(busy = true, message = "") }
        viewModelScope.launch {
            try {
                when (val result = action()) {
                    is AppResult.Success<*> -> _state.update { it.copy(message = "نجح $label.") }
                    is AppResult.Error -> _state.update { it.copy(message = "فشل $label: ${result.error.message}") }
                    AppResult.Loading -> Unit
                }
                when (val read = source.read(config)) {
                    is AppResult.Success -> {
                        val tag = read.data.rows["/system/scheduler"].orEmpty()
                            .firstOrNull { it["name"].orEmpty().startsWith("mgtik-vlan-") }?.get("name")
                        val schedulerKnown = "/system/scheduler" !in read.data.errors
                        _state.update { it.copy(snapshot = read.data, pendingTag = if (schedulerKnown) tag else it.pendingTag,
                            pendingRequest = if (schedulerKnown && tag == null) null else it.pendingRequest, busy = false) }
                    }
                    is AppResult.Error -> _state.update { it.copy(busy = false, message = it.message + "\nتعذرت إعادة قراءة الراوتر.") }
                    AppResult.Loading -> _state.update { it.copy(busy = false) }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                _state.update { it.copy(busy = false, message = error.message ?: "فشلت العملية") }
            }
        }
    }
}
