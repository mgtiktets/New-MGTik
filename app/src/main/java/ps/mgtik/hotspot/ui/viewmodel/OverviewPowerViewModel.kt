package ps.mgtik.hotspot.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import ps.mgtik.hotspot.core.network.RouterConnectionManager
import ps.mgtik.hotspot.core.network.RouterOpKind
import ps.mgtik.hotspot.core.result.AppResult
import ps.mgtik.hotspot.domain.repository.IRouterStateManager
import javax.inject.Inject

enum class RouterPowerAction { SHUTDOWN, REBOOT }

data class RouterPowerState(
    val busy: Boolean = false,
    val message: String? = null,
    val lastAction: RouterPowerAction? = null
)

@HiltViewModel
class OverviewPowerViewModel @Inject constructor(
    private val router: IRouterStateManager,
    private val connections: RouterConnectionManager
) : ViewModel() {
    private val _state = MutableStateFlow(RouterPowerState())
    val state = _state.asStateFlow()

    fun execute(action: RouterPowerAction) {
        if (_state.value.busy) return
        viewModelScope.launch {
            _state.update { it.copy(busy = true, message = null, lastAction = null) }
            val config = router.status.value.config
            if (config.host.isBlank() || !router.status.value.isConnected) {
                _state.update { it.copy(busy = false, message = "الراوتر غير متصل؛ لم يُرسل الأمر.") }
                return@launch
            }
            when (val result = connections.execute(config, kind = RouterOpKind.STANDARD) { api ->
                api.action("/system", if (action == RouterPowerAction.SHUTDOWN) "shutdown" else "reboot")
            }) {
                is AppResult.Success -> _state.update {
                    it.copy(busy = false, message = if (action == RouterPowerAction.SHUTDOWN)
                        "تم إرسال أمر إيقاف الراوتر. ستنقطع الاتصالات." else "تم إرسال أمر إعادة تشغيل الراوتر. سيعود الاتصال بعد إقلاع الجهاز.",
                        lastAction = action)
                }
                is AppResult.Error -> _state.update { it.copy(busy = false, message = "فشل إرسال الأمر: ${result.error.message}") }
                AppResult.Loading -> _state.update { it.copy(busy = false, message = "لم تكتمل العملية؛ لم يتم تأكيد إرسال الأمر.") }
            }
        }
    }

    fun consumeMessage() = _state.update { it.copy(message = null, lastAction = null) }
}
