package ps.mgtik.hotspot.ops.history

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import ps.mgtik.hotspot.core.network.RouterConnectionManager
import ps.mgtik.hotspot.core.result.AppResult
import ps.mgtik.hotspot.domain.repository.IRouterStateManager
import javax.inject.Inject

data class SystemHistoryUi(
    val items: List<RouterChange> = emptyList(),
    val filter: ChangeFilter = ChangeFilter(),
    val loading: Boolean = false,
    /** رسالة آخر فشل؛ تبقى القائمة السابقة معروضة معها. */
    val error: String? = null,
    val notConfigured: Boolean = false,
    val loadedAtMs: Long? = null,
    /** حساب الراوتر الذي يتصل به التطبيق (قد يستعمله غير التطبيق أيضاً). */
    val account: String = ""
) {
    val shown: List<RouterChange> get() = SystemHistoryParser.filter(items, filter)
    val users: List<String> get() = items.map { it.by }.filter { it.isNotEmpty() }.distinct()
}

/** قراءة فقط: لا ينفّذ التطبيق undo/redo ولا يخزّن السجل محلياً. */
@HiltViewModel
class SystemHistoryViewModel @Inject constructor(
    private val connectionManager: RouterConnectionManager,
    private val stateManager: IRouterStateManager
) : ViewModel() {

    private val _ui = MutableStateFlow(SystemHistoryUi())
    val ui: StateFlow<SystemHistoryUi> = _ui.asStateFlow()

    private var job: Job? = null
    private var loadedFor: String? = null

    fun refresh() {
        val config = stateManager.status.value.config
        if (config.host.isBlank()) { loadedFor = null; _ui.value = SystemHistoryUi(notConfigured = true); return }
        val key = "${config.username}@${config.host}:${config.port}"
        // تغيّر الراوتر: تُلغى القراءة الجارية ولا تُعرض تغييرات راوتر آخر
        if (key != loadedFor) { job?.cancel(); loadedFor = key; _ui.value = SystemHistoryUi() }
        else if (job?.isActive == true) return
        _ui.update { it.copy(loading = true, error = null, account = config.username) }
        job = viewModelScope.launch {
            val result = connectionManager.execute(config) { api -> SystemHistoryParser.parse(api.print(SystemHistoryParser.PATH, props = SystemHistoryParser.PROPS)) }
            _ui.update {
                when (result) {
                    is AppResult.Success -> it.copy(items = result.data, loading = false, loadedAtMs = System.currentTimeMillis())
                    is AppResult.Error -> it.copy(loading = false, error = result.error.message)
                    is AppResult.Loading -> it
                }
            }
        }
    }

    fun setFilter(block: (ChangeFilter) -> ChangeFilter) = _ui.update { it.copy(filter = block(it.filter)) }
}
