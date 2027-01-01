package ps.mgtik.hotspot.ui.viewmodel

import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import ps.mgtik.hotspot.R
import ps.mgtik.hotspot.core.result.AppResult
import ps.mgtik.hotspot.data.router.RouterHealthSource
import ps.mgtik.hotspot.domain.routerhealth.RouterHealthSnapshot
import ps.mgtik.hotspot.domain.usecase.GetRouterConfigUseCase
import ps.mgtik.hotspot.ui.util.ErrorTranslator
import javax.inject.Inject

data class RouterHealthUiState(
    val snapshot: RouterHealthSnapshot? = null,
    val loading: Boolean = false,
    @StringRes val errorResId: Int? = null,
    val autoRefresh: Boolean = false
)

/**
 * مصدر قسم «صحة الراوتر». لا يقرأ شيئاً إلا عند: أول عرض للقسم، أو تحديث يدوي، أو تحديث تلقائي اختياري (افتراضه مطفأ).
 * يُنشأ مع القسم المفتوح فقط فلا يثقل Overview بقراءات؛ وآخر لقطة ناجحة تبقى معروضة إن فشل التحديث التالي.
 */
@HiltViewModel
class RouterHealthViewModel @Inject constructor(
    private val source: RouterHealthSource,
    private val getRouterConfig: GetRouterConfigUseCase
) : ViewModel() {
    private val _state = MutableStateFlow(RouterHealthUiState())
    val state: StateFlow<RouterHealthUiState> = _state.asStateFlow()

    /** يحدّث فقط إن لم تُقرأ لقطة أو كانت أقدم من [maxAgeMs] (إعادة فتح القسم لا تكرر القراءة). */
    fun refreshIfStale(maxAgeMs: Long = STALE_MS) {
        val snap = _state.value.snapshot
        if (snap == null || System.currentTimeMillis() - snap.readAtMs > maxAgeMs) refresh()
    }

    fun setAutoRefresh(on: Boolean) = _state.update { it.copy(autoRefresh = on) }

    fun refresh() {
        if (_state.value.loading) return
        _state.update { it.copy(loading = true) }
        viewModelScope.launch {
            val cfg = try { getRouterConfig().first().takeIf { it.host.isNotBlank() } } catch (e: CancellationException) { throw e } catch (e: Exception) { null }
            if (cfg == null) { _state.update { it.copy(loading = false, errorResId = R.string.dashboard_router_not_configured) }; return@launch }
            when (val r = source.read(cfg)) {
                is AppResult.Success -> _state.update { it.copy(snapshot = r.data, loading = false, errorResId = null) }
                is AppResult.Error -> _state.update { it.copy(loading = false, errorResId = ErrorTranslator.resIdOf(r.error)) }
                is AppResult.Loading -> _state.update { it.copy(loading = false) }
            }
        }
    }

    companion object {
        const val STALE_MS = 60_000L
        const val AUTO_MS = 30_000L
    }
}
