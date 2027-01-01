package ps.mgtik.hotspot.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import ps.mgtik.hotspot.data.discovery.DiscoverySettingsStore
import ps.mgtik.hotspot.data.discovery.NetworkRegistryService
import ps.mgtik.hotspot.data.discovery.OuiRepository
import ps.mgtik.hotspot.discovery.settings.DiscoverySettings
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import javax.inject.Inject

data class SettingsUi(val settings: DiscoverySettings, val autoRegister: Boolean, val dbLine: Pair<Int, String>? = null, val dbBuilt: String? = null, val updating: Boolean = false, val updateResult: String? = null)

/** إعدادات الاكتشاف الحقيقية: تُحفظ فوراً في [DiscoverySettingsStore] وتقرؤها المراقبة والتعرف في الدورة التالية. */
@HiltViewModel
class DiscoverySettingsViewModel @Inject constructor(
    private val store: DiscoverySettingsStore,
    private val registry: NetworkRegistryService,
    private val oui: OuiRepository
) : ViewModel() {
    private val extra = MutableStateFlow(SettingsUi(store.current, registry.autoRegister))
    private val _ui = MutableStateFlow(extra.value)
    val ui: StateFlow<SettingsUi> = _ui.asStateFlow()

    init { refreshDb() }

    private fun push() { _ui.value = extra.value.copy(settings = store.current, autoRegister = registry.autoRegister) }

    private fun refreshDb() = viewModelScope.launch {
        val s = oui.status()
        extra.value = extra.value.copy(dbLine = s.total to (s.meta?.origin ?: "—"), dbBuilt = s.meta?.builtAtMillis?.let { SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date(it)) })
        push()
    }

    fun change(f: (DiscoverySettings) -> DiscoverySettings) { store.update(f); push() }
    fun setAuto(on: Boolean) { registry.autoRegister = on; push() }
    fun reset() { store.reset(); push() }

    fun updateDb() {
        if (extra.value.updating) return
        extra.value = extra.value.copy(updating = true, updateResult = null); push()
        viewModelScope.launch {
            val r = oui.update()
            extra.value = extra.value.copy(updating = false, updateResult = r.perFile.entries.joinToString(" · ") { (f, v) -> "$f=${v.first}" + (v.second?.let { " ($it)" } ?: "") })
            refreshDb()
        }
    }
}
