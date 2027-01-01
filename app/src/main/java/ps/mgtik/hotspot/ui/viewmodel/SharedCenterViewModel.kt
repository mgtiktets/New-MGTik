package ps.mgtik.hotspot.ui.viewmodel

import android.content.Context
import android.content.SharedPreferences
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import ps.mgtik.hotspot.data.access.MgtikAccessDatabase
import ps.mgtik.hotspot.data.tethering.TetheringRepository
import ps.mgtik.hotspot.domain.walled.AppAccess

/** أرقام محفوظة على الهاتف، لا قراءة حية من الراوتر. */
data class SharedCenterState(
    val services: Int, val alerts: Int, val policies: Int, val lastUpdate: Long?, val sharing: Boolean
)

private data class Tethering(val enabled: Boolean, val policies: Int, val alerts: Int, val lastUpdate: Long?)

@HiltViewModel
class SharedCenterViewModel @Inject constructor(
    @ApplicationContext context: Context,
    repository: TetheringRepository,
    database: MgtikAccessDatabase
) : ViewModel() {
    private val prefs = context.getSharedPreferences("walled_apps", Context.MODE_PRIVATE)

    private val appsEnabled = callbackFlow {
        fun read() = prefs.all.values.any { (it as? String)?.let(AppAccess::decode)?.enabled == true }
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> trySend(read()) }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        trySend(read())
        awaitClose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }

    private val tethering = combine(repository.settings, repository.policies, repository.alerts, repository.log) { s, p, a, l ->
        Tethering(s.enabled, p.count { it.enabled && !it.isExpired(System.currentTimeMillis()) }, a.count { !it.handled }, l.maxOfOrNull { it.atMs })
    }

    val state = combine(tethering, database.dao().blocks(), appsEnabled) { t, blocks, apps ->
        val now = System.currentTimeMillis()
        val blocking = blocks.any { it.expires == 0L || it.expires > now }
        SharedCenterState(
            services = listOf(t.enabled, apps, blocking).count { it },
            alerts = t.alerts, policies = t.policies, lastUpdate = t.lastUpdate, sharing = t.enabled
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
}
