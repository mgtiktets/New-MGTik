package ps.mgtik.hotspot.ops.tasks

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import ps.mgtik.hotspot.core.result.ApiError
import ps.mgtik.hotspot.core.result.AppResult
import ps.mgtik.hotspot.data.scripts.RouterScriptsSource
import ps.mgtik.hotspot.domain.model.RouterConnectionState
import ps.mgtik.hotspot.domain.model.RouterStatus
import ps.mgtik.hotspot.domain.repository.IRouterStateManager
import javax.inject.Inject

/** حالة قراءة مجدول الراوتر. [live] = القائمة من قراءة حالية ناجحة؛ وإلا فهي آخر قراءة محفوظة وقت [fetchedAtMs]. */
data class RouterTasksState(
    val entries: List<RouterSchedulerEntry> = emptyList(),
    val fetchedAtMs: Long? = null,
    val live: Boolean = false,
    val loading: Boolean = false,
    val connected: Boolean = false,
    val configured: Boolean = false,
    val error: ApiError? = null
)

data class TasksUiState(
    val tasks: List<UnifiedTask> = emptyList(),
    val failedSources: Set<TaskOwner> = emptySet(),
    val loaded: Boolean = false,
    val router: RouterTasksState = RouterTasksState()
)

@HiltViewModel
class TasksViewModel @Inject constructor(
    repository: TasksRepository,
    private val scripts: RouterScriptsSource,
    private val cache: RouterTaskCache,
    private val routerState: IRouterStateManager
) : ViewModel() {
    private val refreshTick = MutableStateFlow(0)
    private val router = MutableStateFlow(RouterTasksState())
    private var routerJob: Job? = null
    private var routerKey: String? = null

    val state: StateFlow<TasksUiState> = combine(repository.observe(refreshTick), router) { local, r ->
        val routerTasks = r.entries.map { RouterTasks.toTask(it, r.live) }
        TasksUiState(TaskOrdering.sort(local.tasks + routerTasks), local.failed, local.loaded, r)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), TasksUiState())

    init {
        viewModelScope.launch {
            routerState.status.map { keyOf(it) to isOnline(it) }.distinctUntilChanged().collect { (key, online) ->
                if (key != routerKey) {
                    // راوتر آخر: لا تُعرض مهام الراوتر السابق
                    routerKey = key
                    routerJob?.cancel()
                    val saved = key?.let { cache.read(it) }
                    router.value = RouterTasksState(saved?.entries.orEmpty(), saved?.atMs, configured = key != null)
                }
                router.update { it.copy(connected = online, live = it.live && online) }
                if (online) loadRouter()
            }
        }
    }

    fun refresh() {
        refreshTick.value++
        if (isOnline(routerState.status.value)) loadRouter()
    }

    private fun loadRouter() {
        val key = routerKey ?: return
        routerJob?.cancel()
        router.update { it.copy(loading = true, error = null) }
        routerJob = viewModelScope.launch {
            when (val r = scripts.schedulers()) {
                is AppResult.Success -> {
                    val now = System.currentTimeMillis()
                    cache.write(key, RouterTasksSnapshot(now, r.data))
                    router.update { it.copy(entries = r.data, fetchedAtMs = now, live = true, loading = false, error = null) }
                }
                is AppResult.Error -> router.update { it.copy(live = false, loading = false, error = r.error) }
                is AppResult.Loading -> router.update { it.copy(loading = false) }
            }
        }
    }

    private fun keyOf(s: RouterStatus): String? = s.config.host.takeIf { it.isNotBlank() }?.let { "$it:${s.config.port}" }
    private fun isOnline(s: RouterStatus) = s.state == RouterConnectionState.CONNECTED && !s.offlineMode
}
