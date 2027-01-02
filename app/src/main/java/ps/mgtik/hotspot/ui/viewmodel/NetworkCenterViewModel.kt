package ps.mgtik.hotspot.ui.viewmodel

import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import ps.mgtik.hotspot.data.network.EngineState
import ps.mgtik.hotspot.data.network.NetEventEntity
import ps.mgtik.hotspot.data.network.NetworkEngine
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import ps.mgtik.hotspot.R
import ps.mgtik.hotspot.core.result.AppResult
import ps.mgtik.hotspot.data.network.NetworkCenterSource
import ps.mgtik.hotspot.domain.network.IfRole
import ps.mgtik.hotspot.domain.network.LanDirectory
import ps.mgtik.hotspot.domain.network.LanEntry
import ps.mgtik.hotspot.domain.network.LeaseOp
import ps.mgtik.hotspot.domain.network.LeaseRefusal
import ps.mgtik.hotspot.domain.network.SavedDevice
import ps.mgtik.hotspot.domain.network.NetInterface
import ps.mgtik.hotspot.domain.network.WanPlanner
import ps.mgtik.hotspot.domain.repository.IRouterStateManager
import javax.inject.Inject

sealed interface NetAction {
    data class SetInterface(val iface: NetInterface, val disable: Boolean) : NetAction
    data class SetExcluded(val hotspotIface: String, val excluded: Set<String>) : NetAction
    data class ForgetLogin(val entry: LanEntry) : NetAction
    data class Lease(val entry: LanEntry, val op: LeaseOp) : NetAction
}

data class ActionState(
    val busy: Boolean = false,
    val confirm: NetAction? = null,
    /** الراوتر الذي عُرض عليه الإجراء. */
    val confirmHost: String = "",
    @StringRes val message: Int? = null,
    val background: Boolean = false,
    val autoHeal: Boolean = false
)

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class NetworkCenterViewModel @Inject constructor(
    private val source: NetworkCenterSource,
    private val engine: NetworkEngine,
    private val router: IRouterStateManager
) : ViewModel() {

    private val _state = MutableStateFlow(ActionState(background = engine.backgroundEnabled, autoHeal = engine.autoHeal))
    val state: StateFlow<ActionState> = _state.asStateFlow()
    val data: StateFlow<EngineState> = engine.state
    val history: StateFlow<List<NetEventEntity>> = engine.state.map { it.host }.distinctUntilChanged()
        .flatMapLatest { engine.events() }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val devices: StateFlow<List<LanEntry>> = combine(
        engine.state.map { it.host }.distinctUntilChanged().flatMapLatest { host -> engine.savedDevices(host).map { host to it } },
        engine.state.map { it.lan }.distinctUntilChanged(),
        engine.aliasVersion
    ) { (host, saved), lan, _ ->
        LanDirectory.merge(
            lan?.devices.orEmpty(),
            saved.map { SavedDevice(it.mac, it.ip, it.name, it.firstSeenMs, it.lastSeenMs) },
            engine.aliases(host)
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val checks = engine.checks
    val providers = engine.providers

    fun refreshIdentity() { viewModelScope.launch { engine.refreshIdentity() } }

    fun checkProvider(iface: String) { viewModelScope.launch { engine.checkProvider(iface) } }

    fun checkAllProviders() {
        viewModelScope.launch {
            data.value.monitor.last?.wans.orEmpty().forEach { engine.checkProvider(it.iface) }
        }
    }

    fun checkDns() { if (!engine.checks.value.running) viewModelScope.launch { engine.checkDns() } }

    fun speedTest(iface: String? = null) { if (!engine.checks.value.running) viewModelScope.launch { engine.speedTest(iface) } }

    val routerConfigured: Boolean get() = router.status.value.config.host.isNotBlank()

    /** تشغيل الاختصار: لا يكرر اختباراً جارياً، وينتظر فحص DNS إن كان يعمل، ويمهل أول قراءة للراوتر لنسبة النتيجة للمزود. */
    fun autoSpeedTest() {
        if (engine.checks.value.speedRunning) return
        viewModelScope.launch {
            engine.checks.first { !it.running }
            withTimeoutOrNull(5_000) { engine.state.first { it.monitor.last != null } }
            engine.speedTest()
        }
    }

    fun rename(mac: String, alias: String) = engine.setAlias(mac, alias)

    fun forget(mac: String) { viewModelScope.launch { engine.forgetDevice(mac) } }

    /** تُستدعى من الشاشة وهي ظاهرة فقط؛ الخروج منها يلغي الحلقة. */
    suspend fun monitorLoop() {
        while (true) {
            engine.cycle(force = false, minGapMs = 8_000)
            delay(10_000)
        }
    }

    fun refresh() { viewModelScope.launch { engine.cycle(force = true) } }

    fun setRole(iface: String, role: IfRole?) {
        engine.setRole(iface, role)
        refresh()
    }

    fun setBackground(on: Boolean) {
        engine.backgroundEnabled = on
        _state.update { it.copy(background = on) }
    }

    fun setAutoHeal(on: Boolean) {
        engine.autoHeal = on
        _state.update { it.copy(autoHeal = on) }
    }

    /** يفحص إمكانية الإجراء أولاً: المرفوض يُشرح سببه ولا يُعرض للتأكيد. */
    fun request(action: NetAction) {
        val refusal = check(action)
        val host = router.status.value.config.host
        _state.update { if (refusal != null) it.copy(message = refusal) else it.copy(confirm = action, confirmHost = host) }
    }

    fun dismiss() = _state.update { it.copy(confirm = null, message = null) }

    @StringRes
    private fun check(action: NetAction): Int? {
        val snapshot = engine.state.value.monitor.last ?: return R.string.net_no_data
        if (engine.state.value.stale) return R.string.net_no_data
        return when (action) {
            is NetAction.SetInterface -> when {
                !action.disable -> null
                snapshot.managementInterfaces.isEmpty() -> R.string.net_refuse_mgmt_unknown
                action.iface.name in snapshot.managementInterfaces -> R.string.net_refuse_mgmt
                else -> null
            }
            is NetAction.ForgetLogin -> null
            // فحص الأمان الكامل يجري عند التنفيذ على قراءة حديثة
            is NetAction.Lease -> if (action.entry.device.lease == null) R.string.net_lan_refuse_no_lease else null
            is NetAction.SetExcluded ->
                (WanPlanner.plan(snapshot, action.hotspotIface, action.excluded, "check") as? WanPlanner.Plan.Refused)
                    ?.let { refusalText(it.reason) }
        }
    }

    @StringRes
    private fun refusalText(reason: WanPlanner.Refusal) = when (reason) {
        WanPlanner.Refusal.NO_BALANCER -> R.string.net_refuse_no_balancer
        WanPlanner.Refusal.NOT_ON_THIS_INTERFACE -> R.string.net_refuse_not_on_iface
        WanPlanner.Refusal.UNSAFE_BALANCER -> R.string.net_refuse_unsafe
        WanPlanner.Refusal.UNKNOWN_WAN_MAPPING -> R.string.net_refuse_mapping
        WanPlanner.Refusal.NO_WAN_LEFT -> R.string.net_refuse_no_wan_left
    }

    @StringRes
    private fun leaseRefusalText(reason: LeaseRefusal) = when (reason) {
        LeaseRefusal.NO_LEASE -> R.string.net_lan_refuse_no_lease
        LeaseRefusal.ALREADY -> R.string.net_lan_refuse_already
        LeaseRefusal.MANAGEMENT_UNKNOWN -> R.string.net_refuse_mgmt_unknown
        LeaseRefusal.MANAGEMENT_DEVICE -> R.string.net_lan_refuse_mgmt
        LeaseRefusal.INFRASTRUCTURE -> R.string.net_lan_refuse_infra
    }

    fun confirm() {
        val action = _state.value.confirm ?: return
        val host = _state.value.confirmHost
        _state.update { it.copy(confirm = null, busy = true, message = null) }
        viewModelScope.launch {
            try {
                // Read fresh state before applying an action prepared against an earlier snapshot.
                engine.cycle(force = true)
                if (router.status.value.config.host != host) {
                    _state.update { it.copy(message = R.string.net_router_changed) }
                    return@launch
                }
                val refusal = check(action)
                val snapshot = engine.state.value.monitor.last
                if (refusal != null || snapshot == null) {
                    _state.update { it.copy(message = refusal ?: R.string.net_no_data) }
                    return@launch
                }
                val config = router.status.value.config
                if (action is NetAction.Lease) {
                    val outcome = source.leaseAction(config, action.entry.device.mac, action.op)
                    val refused = (outcome as? AppResult.Success)?.data
                    if (outcome is AppResult.Success && refused == null) engine.recordLanAction(action.entry.title, action.op.name)
                    engine.cycle(force = true)
                    _state.update {
                        it.copy(message = when {
                            refused != null -> leaseRefusalText(refused)
                            outcome is AppResult.Success -> R.string.net_done
                            else -> R.string.net_failed
                        })
                    }
                    return@launch
                }
                var refused: WanPlanner.Refusal? = null
                val success = when (action) {
                    is NetAction.Lease -> false
                    is NetAction.ForgetLogin -> (source.removeCookies(config, action.entry.device.mac) is AppResult.Success).also {
                        if (it) engine.recordLanAction(action.entry.title, "COOKIE_REMOVED")
                    }
                    is NetAction.SetInterface -> {
                        // Resolve the identifier by name from the latest router snapshot.
                        val id = snapshot.interfaces.firstOrNull { it.name == action.iface.name }?.id
                        id != null && source.setDisabled(config, "/interface", id, action.disable) is AppResult.Success
                    }
                    is NetAction.SetExcluded -> engine.applyExclusion(config, action.hotspotIface, action.excluded)
                        .also { refused = it.first }.second
                }
                when (action) {
                    is NetAction.SetInterface -> engine.recordOpsAction(action.iface.name, if (action.disable) "disable-interface" else "enable-interface", success)
                    is NetAction.SetExcluded -> engine.recordOpsAction(action.hotspotIface, "wan-exclude=" + action.excluded.sorted().joinToString(","), success)
                    else -> Unit
                }
                engine.cycle(force = true)
                _state.update {
                    it.copy(message = refused?.let(::refusalText) ?: if (success) R.string.net_done else R.string.net_failed)
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
                _state.update { it.copy(message = R.string.net_failed) }
            } finally {
                _state.update { it.copy(busy = false) }
            }
        }
    }
}
