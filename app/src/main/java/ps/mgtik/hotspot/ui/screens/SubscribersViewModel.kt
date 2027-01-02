package ps.mgtik.hotspot.ui.screens

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import ps.mgtik.hotspot.core.result.AppResult
import ps.mgtik.hotspot.data.customer.CustomerRepository
import ps.mgtik.hotspot.data.subscription.RouterDirectory
import ps.mgtik.hotspot.data.subscription.SubscriptionRouterExecutor
import ps.mgtik.hotspot.domain.repository.IRouterStateManager
import javax.inject.Inject

/** قراءة الراوتر لشاشة المشتركين ونموذج الاشتراك (البروفايلات وحسابات PPPoE). */
@HiltViewModel
class SubscribersViewModel @Inject constructor(
    private val executor: SubscriptionRouterExecutor,
    private val router: IRouterStateManager,
    private val customers: CustomerRepository
) : ViewModel() {
    /** null = لم يُقرأ الراوتر (غير مضبوط أو تعذر). */
    private val _directory = MutableStateFlow<RouterDirectory?>(null)
    val directory = _directory.asStateFlow()
    private val _directoryReadFailed = MutableStateFlow(false)
    val directoryReadFailed = _directoryReadFailed.asStateFlow()

    fun refresh() {
        viewModelScope.launch {
            val config = router.status.value.config
            val result = if (config.host.isBlank()) null else executor.directory(config)
            _directory.value = (result as? AppResult.Success)?.data
            _directoryReadFailed.value = result !is AppResult.Success
        }
    }

    fun phoneKey(phone: String): String? = customers.keyOf(phone)
}
