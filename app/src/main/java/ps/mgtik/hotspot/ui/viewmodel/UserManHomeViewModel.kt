package ps.mgtik.hotspot.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import ps.mgtik.hotspot.core.result.AppResult
import ps.mgtik.hotspot.data.userman.UserManAvailabilityMonitor
import ps.mgtik.hotspot.data.userman.UserManSource
import ps.mgtik.hotspot.data.userman.UmRadiusClientSnapshot
import ps.mgtik.hotspot.data.servicespackages.ServicesPackagesRepository
import ps.mgtik.hotspot.domain.servicespackages.RouterFeatureDependencies
import ps.mgtik.hotspot.domain.repository.IRouterStateManager
import javax.inject.Inject

@HiltViewModel
class UserManHomeViewModel @Inject constructor(
    private val monitor: UserManAvailabilityMonitor,
    private val userMan: UserManSource,
    private val routerState: IRouterStateManager,
    private val servicesPackages: ServicesPackagesRepository
) : ViewModel() {
    private val _userCount = MutableStateFlow<Int?>(null)
    val userCount: StateFlow<Int?> = _userCount.asStateFlow()
    private val _packageCount = MutableStateFlow<Int?>(null)
    val packageCount: StateFlow<Int?> = _packageCount.asStateFlow()
    private val _packageReadiness = MutableStateFlow<RouterFeatureDependencies.Readiness?>(null)
    val packageReadiness: StateFlow<RouterFeatureDependencies.Readiness?> = _packageReadiness.asStateFlow()
    private val _radiusSnapshots = MutableStateFlow<List<UmRadiusClientSnapshot>?>(null)
    val radiusSnapshots: StateFlow<List<UmRadiusClientSnapshot>?> = _radiusSnapshots.asStateFlow()
    private val _radiusError = MutableStateFlow<String?>(null)
    val radiusError: StateFlow<String?> = _radiusError.asStateFlow()
    private val _loading = MutableStateFlow(false)
    val loading: StateFlow<Boolean> = _loading.asStateFlow()
    val availability = monitor.state

    init { refreshCounts() }

    fun refreshCounts() {
        val config = routerState.status.value.config.takeIf { it.host.isNotBlank() } ?: return
        if (_loading.value) return
        viewModelScope.launch {
            _loading.value = true
            try {
                when (val users = userMan.listUsersPage(config, pageSize = 1_000, force = true)) {
                    is AppResult.Success -> _userCount.value = users.data.total
                    is AppResult.Error -> _userCount.value = null
                    is AppResult.Loading -> Unit
                }
                when (val profiles = userMan.listPackagesShared(config, force = true)) {
                    is AppResult.Success -> _packageCount.value = profiles.data.size
                    is AppResult.Error -> _packageCount.value = null
                    is AppResult.Loading -> Unit
                }
                when (val radius = userMan.radiusRuntime(config)) {
                    is AppResult.Success -> { _radiusSnapshots.value = radius.data; _radiusError.value = null }
                    is AppResult.Error -> { _radiusSnapshots.value = null; _radiusError.value = radius.error.message }
                    is AppResult.Loading -> Unit
                }
                when (val inventory = servicesPackages.inventory(config)) {
                    is AppResult.Success -> _packageReadiness.value = inventory.data.featureReadiness.firstOrNull {
                        it.feature == RouterFeatureDependencies.Feature.USER_MANAGER
                    }
                    is AppResult.Error -> _packageReadiness.value = RouterFeatureDependencies.evaluate(
                        RouterFeatureDependencies.Feature.USER_MANAGER, null
                    )
                    is AppResult.Loading -> Unit
                }
            } finally { _loading.value = false }
        }
    }

    fun rediscover() = monitor.refresh()
}
