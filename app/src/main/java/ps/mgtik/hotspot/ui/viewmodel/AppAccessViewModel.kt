package ps.mgtik.hotspot.ui.viewmodel

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import ps.mgtik.hotspot.core.result.AppResult
import ps.mgtik.hotspot.data.walled.AppAccessRouter
import ps.mgtik.hotspot.data.walled.AppRouterStatus
import ps.mgtik.hotspot.domain.walled.AllowedApp
import ps.mgtik.hotspot.domain.walled.AppAccess
import javax.inject.Inject

data class AppAccessState(
    val apps: List<AllowedApp> = emptyList(),
    val busy: Boolean = false,
    val status: AppRouterStatus? = null,
    val error: String? = null
)

@HiltViewModel
class AppAccessViewModel @Inject constructor(
    @ApplicationContext context: Context,
    private val router: AppAccessRouter
) : ViewModel() {
    private val prefs = context.getSharedPreferences("walled_apps", Context.MODE_PRIVATE)
    private val _state = MutableStateFlow(AppAccessState(apps = load()))
    val state = _state.asStateFlow()
    private val lock = Mutex()

    init { refresh() }

    /** القوالب تظهر دائماً؛ المحفوظ يحل محل قالبه. */
    private fun load(): List<AllowedApp> {
        val saved = prefs.all.values.mapNotNull { (it as? String)?.let(AppAccess::decode) }.associateBy { it.id }
        val presets = AppAccess.presets.map { saved[it.id] ?: it }
        return presets + saved.values.filter { s -> AppAccess.presets.none { it.id == s.id } }.sortedBy { it.name }
    }

    private fun onRouter(block: suspend () -> Unit) {
        viewModelScope.launch {
            lock.withLock {
                _state.update { it.copy(busy = true, error = null) }
                try { block() } finally { _state.update { it.copy(busy = false) } }
            }
        }
    }

    private fun <T> AppResult<T>.orReport(): T? = when (this) {
        is AppResult.Success -> data
        is AppResult.Error -> { _state.update { it.copy(error = error.message) }; null }
        is AppResult.Loading -> null
    }

    private suspend fun check() {
        router.status(_state.value.apps).orReport()?.let { s -> _state.update { it.copy(status = s) } }
    }

    fun refresh() = onRouter { check() }

    fun publish() = onRouter {
        router.publish(_state.value.apps).orReport()
        check()
    }

    fun unpublish() = onRouter {
        router.remove().orReport()
        check()
    }

    fun save(app: AllowedApp) {
        if (!AppAccess.isValid(app)) return
        prefs.edit().putString(app.id, AppAccess.encode(app)).apply()
        changed()
    }

    fun delete(app: AllowedApp) {
        prefs.edit().remove(app.id).apply()
        changed()
    }

    /** إن كانت القواعد مثبتة تُحدَّث فوراً؛ وإلا لا يُكتب على الراوتر شيء. */
    private fun changed() {
        _state.update { it.copy(apps = load()) }
        onRouter {
            val status = router.status(_state.value.apps).orReport() ?: return@onRouter
            if (status.rules == ps.mgtik.hotspot.data.walled.AppRules.OUT_OF_SYNC) router.publish(_state.value.apps).orReport()
            check()
        }
    }
}
