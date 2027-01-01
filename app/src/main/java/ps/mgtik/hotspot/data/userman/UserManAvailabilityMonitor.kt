package ps.mgtik.hotspot.data.userman

import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import ps.mgtik.hotspot.core.result.ApiError
import ps.mgtik.hotspot.core.result.AppResult
import ps.mgtik.hotspot.domain.repository.IRouterStateManager

/**
 * المصدر المركزي لحالة خدمة UM: فحص واحد لكل اتصال راوتر جديد (لا فحص عند فتح كل شاشة)،
 * على جلسة الراوتر القائمة نفسها دون أي اتصال أو مصادقة مستقلة.
 */
@Singleton
class UserManAvailabilityMonitor @Inject constructor(
    private val routerState: IRouterStateManager,
    private val userMan: UserManSource
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _state = MutableStateFlow(UmAvailability.UNKNOWN)
    val state: StateFlow<UmAvailability> = _state.asStateFlow()
    private val rediscover = MutableStateFlow(0)
    private var started = false

    @Synchronized
    fun start() {
        if (started) return
        started = true
        scope.launch {
            val connection = routerState.status
                .map { if (it.isConnected && it.isConfigured) it.config else null }
                .distinctUntilChanged()
            combine(connection, rediscover) { config, _ -> config }.collectLatest { config ->
                if (config == null) {
                    _state.value = UmAvailability.ROUTER_OFFLINE
                    return@collectLatest
                }
                _state.value = UmAvailability.DISCOVERING
                _state.value = try {
                    when (val r = userMan.status(config, refreshVersion = true)) {
                        is AppResult.Success -> umAvailabilityOf(r.data.packageInstalled, r.data.isReady)
                        is AppResult.Error -> umAvailabilityOfError(r.error.code)
                        AppResult.Loading -> UmAvailability.UNKNOWN
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    umAvailabilityOfError(ApiError.mapThrowable(e).code)
                }
            }
        }
    }

    /** إعادة اكتشاف عند الطلب (مثلاً بعد تثبيت الحزمة). */
    fun refresh() { rediscover.value++ }
}
