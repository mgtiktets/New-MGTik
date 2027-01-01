package ps.mgtik.hotspot.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import ps.mgtik.hotspot.core.result.AppResult
import ps.mgtik.hotspot.data.tethering.*
import ps.mgtik.hotspot.domain.tethering.*
import java.util.TimeZone
import java.util.UUID
import javax.inject.Inject

data class TetherRouterState(
    val busy: Boolean = false,
    /** null = لم يُفحص بعد. */
    val live: List<LiveUser>? = null,
    val status: RouterStatusInfo? = null,
    val error: String? = null,
    val names: List<String> = emptyList()
)

@HiltViewModel
class TetheringViewModel @Inject constructor(
    private val repository: TetheringRepository,
    private val router: TetheringRouter
) : ViewModel() {
    val settings = repository.settings
    val policies = repository.policies.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList<TetherPolicy>())
    val log = repository.log.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList<TetherLogEntity>())
    val alerts = repository.alerts.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList<TetherAlertEntity>())

    private val _state = MutableStateFlow(TetherRouterState())
    val state = _state.asStateFlow()
    private val routerLock = Mutex()

    init { scan() }

    /** null = تعذرت قراءة ساعة الراوتر (والخطأ معروض)، فلا يُنشر توقيت خاطئ. */
    private suspend fun body(): String? {
        val policies = repository.policies.first()
        val zone = if (policies.any { it.expiresAtMs != null }) router.clockZone().orReport() ?: return null
            else TimeZone.getDefault()
        return RouterScriptCompiler.scriptBody(policies, settings.value, System.currentTimeMillis(), zone)
    }

    /** عمليات الراوتر متسلسلة حتى لا يتداخل نشران. */
    private fun onRouter(block: suspend () -> Unit) {
        viewModelScope.launch {
            routerLock.withLock {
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

    private suspend fun refreshStatus() {
        val status = body()?.let { router.status(it, settings.value.hops).orReport() }
        _state.update { it.copy(status = status) }
    }

    fun scan() = onRouter {
        if (repository.expireDue(System.currentTimeMillis())) {
            body()?.let { script ->
                val status = router.status(script, settings.value.hops).orReport()
                if (status?.rules == RouterRules.OUT_OF_SYNC) router.publish(script, settings.value.hops).orReport()
            }
        }
        refreshStatus()
        val result = router.scan().orReport() ?: return@onRouter
        val live = result.users
        _state.update { it.copy(live = live) }
        val current = repository.policies.first()
        val now = System.currentTimeMillis()
        raiseEvents(result.events, live, current, now)
        // لا نرفع تنبيهاً من TTL hit منفرد؛ التنبيه يصدر فقط من RouterEvent
        // الذي يسجله سكربت الراوتر بعد ثبات الاشتباه عبر ثلاث دورات مراقبة.
    }

    private suspend fun raiseEvents(events: List<RouterEvent>, live: List<LiveUser>, current: List<TetherPolicy>, now: Long) {
        events.forEach { e ->
            val session = live.firstOrNull { it.user == e.user }
            // RouterOS stores the profile and policy action at detection time; do not lose that
            // context merely because the user disconnected before the app next scanned.
            val profile = e.profile ?: session?.profile
            val decision = PolicyResolver.resolve(TetherSubject(e.user, profile), current, settings.value, now)
            val applied = e.action ?: decision.action
            val shouldAlert = e.action?.let { it == TetherAction.BLOCK || it == TetherAction.MONITOR } ?: decision.alerts
            if (shouldAlert) repository.raise(
                TetherAlertEntity(
                    "${e.user.source.name}:${e.user.name}", e.user.source.name, e.user.name, e.ip, profile,
                    SuspicionLevel.HIGH.name, Indicator.DECREMENTED_TTL.name, applied.name, now, false
                )
            )
        }
    }

    fun publish() = onRouter {
        if (!settings.value.enabled) router.remove().orReport()
        else body()?.let { router.publish(it, settings.value.hops).orReport() }
        refreshStatus()
    }

    fun unpublish() = onRouter {
        router.remove().orReport()
        refreshStatus()
    }

    /** بعد أي تغيير: إن كانت قواعدنا على الراوتر تُحدَّث تلقائياً؛ وإلا لا يُكتب شيء. */
    private fun sync() = onRouter {
        val script = body()
        val status = script?.let { router.status(it, settings.value.hops).orReport() }
        if (script == null || status == null) {
            _state.update { it.copy(status = null) }
            return@onRouter
        }
        if (status.rules != RouterRules.ABSENT) {
            if (!settings.value.enabled) router.remove().orReport()
            else if (status.rules == RouterRules.OUT_OF_SYNC) router.publish(script, settings.value.hops).orReport()
        }
        refreshStatus()
    }

    fun saveSettings(value: TetherSettings) {
        repository.saveSettings(value)
        sync()
    }

    fun save(policy: TetherPolicy, isNew: Boolean) {
        viewModelScope.launch {
            repository.save(policy, if (isNew) "CREATE" else "UPDATE")
            sync()
        }
    }

    fun delete(policy: TetherPolicy) {
        viewModelScope.launch {
            repository.delete(policy)
            sync()
        }
    }

    /** قرار فردي لمستخدم أو عدة مستخدمين؛ [action] = null يعيدهم للسياسة الموروثة. */
    fun decide(users: List<UserRef>, action: TetherAction?, days: Int, note: String) {
        viewModelScope.launch {
            val now = System.currentTimeMillis()
            val current = repository.policies.first()
            users.forEach { user ->
                current.filter { (it.target as? PolicyTarget.User)?.user?.matches(user) == true }.forEach { repository.delete(it) }
                if (action != null) repository.save(
                    TetherPolicy(
                        id = UUID.randomUUID().toString(), name = user.name, target = PolicyTarget.User(user), action = action,
                        createdAtMs = now, expiresAtMs = if (days > 0) now + days * 86_400_000L else null, note = note
                    ), "CREATE"
                )
            }
            sync()
        }
    }

    fun disconnect(sessions: List<LiveUser>) {
        onRouter {
            sessions.forEach { s ->
                if (router.disconnect(s.sessionId).orReport() != null) repository.logSession("DISCONNECT", s.user)
            }
            router.scan().orReport()?.let { result -> _state.update { it.copy(live = result.users) } }
        }
    }

    fun loadNames(source: AccountSource, profiles: Boolean) {
        _state.update { it.copy(names = emptyList()) }
        onRouter { router.names(source, profiles).orReport()?.let { names -> _state.update { it.copy(names = names) } } }
    }

    fun markHandled(id: String) {
        viewModelScope.launch { repository.markHandled(id) }
    }
}
