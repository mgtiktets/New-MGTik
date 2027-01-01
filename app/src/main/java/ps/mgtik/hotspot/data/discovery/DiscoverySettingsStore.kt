package ps.mgtik.hotspot.data.discovery

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import ps.mgtik.hotspot.discovery.settings.DiscoverySettings
import javax.inject.Inject
import javax.inject.Singleton

/** مخزن إعدادات الاكتشاف/المراقبة (SharedPreferences، محلي بالكامل). تُقرأ القيم لحظياً في كل دورة فيسري أي تغيير دون إعادة تشغيل. */
@Singleton
class DiscoverySettingsStore @Inject constructor(@ApplicationContext private val context: Context) {
    private val prefs get() = context.getSharedPreferences("nd_settings", Context.MODE_PRIVATE)
    private val _state = MutableStateFlow(DiscoverySettings.from { prefs.getString(it, null) })
    val state: StateFlow<DiscoverySettings> = _state.asStateFlow()
    val current: DiscoverySettings get() = _state.value

    @Synchronized fun update(change: (DiscoverySettings) -> DiscoverySettings) {
        val next = change(_state.value).clamped()
        prefs.edit().apply { next.toMap().forEach { (k, v) -> putString(k, v) } }.apply()
        _state.value = next
    }

    fun reset() = update { DiscoverySettings() }
}
