package ps.mgtik.hotspot.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import ps.mgtik.hotspot.data.discovery.AdoptionCandidate
import ps.mgtik.hotspot.data.discovery.DeviceMonitorService
import ps.mgtik.hotspot.data.discovery.DiscoveryOptions
import ps.mgtik.hotspot.data.discovery.DiscoveryOutcome
import ps.mgtik.hotspot.data.discovery.NetworkDeviceSource
import ps.mgtik.hotspot.data.discovery.NetworkDiscoveryService
import ps.mgtik.hotspot.data.discovery.NetworkRegistryService
import ps.mgtik.hotspot.data.local.dao.NetDeviceDao
import ps.mgtik.hotspot.data.local.dao.NetRegistryDao
import ps.mgtik.hotspot.data.local.entity.NetOutageEntity
import ps.mgtik.hotspot.discovery.access.Endpoint
import ps.mgtik.hotspot.discovery.id.DeviceKind
import ps.mgtik.hotspot.discovery.monitor.PresenceState
import ps.mgtik.hotspot.domain.model.RouterConnectionState
import ps.mgtik.hotspot.domain.repository.IRouterStateManager
import javax.inject.Inject

data class RegisteredItem(
    val key: String, val name: String, val ip: String?, val mac: String, val vendor: String?, val model: String?, val kind: String?,
    val state: PresenceState, val lastSeen: Long, val lastIp: String?, val offlineSince: Long?,
    val monitored: Boolean, val critical: Boolean, val auto: Boolean, val userUrl: String?, val notes: String?, val displayName: String?
)

data class RegistryUi(
    val connected: Boolean = false,
    val items: List<RegisteredItem> = emptyList(),
    val pending: List<AdoptionCandidate> = emptyList(),
    val autoRegister: Boolean = false,
    val running: Boolean = false,
    /** نتيجة آخر عملية (نص جاهز للعرض أو null). مفتاح الرسالة يُبنى في الواجهة من الموارد. */
    val lastRun: DiscoveryOutcome? = null,
    val expanded: String? = null,
    val endpoints: List<Endpoint> = emptyList(),
    val outages: List<NetOutageEntity> = emptyList(),
    val actionMessage: String? = null,
    val actionFailed: Boolean = false,
    val actionRunning: Boolean = false
)

/** سجل الأجهزة المسجَّلة الحقيقي (Room): لا بيانات تجريبية. يبدأ المراقبة (idempotent) عند فتح الشاشة. */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class NetworkRegistryViewModel @Inject constructor(
    private val router: IRouterStateManager,
    private val source: NetworkDeviceSource,
    private val registry: NetRegistryDao,
    private val devices: NetDeviceDao,
    private val service: NetworkRegistryService,
    private val discovery: NetworkDiscoveryService,
    private val monitor: DeviceMonitorService
) : ViewModel() {
    private val local = MutableStateFlow(RegistryUi(autoRegister = service.autoRegister))
    private val refreshPending = MutableStateFlow(0)

    private val routerId = router.status.map { source.routerIdOf(it.config) }.distinctUntilChanged()

    private val rows = routerId.flatMapLatest { id ->
        combine(registry.observeRegisteredOf(id), registry.observePresenceOf(id), devices.observeDevicesOf(id), refreshPending) { regs, pres, devs, _ ->
            val p = pres.associateBy { it.deviceKey }; val d = devs.associateBy { it.deviceKey }
            val items = regs.map { r ->
                val dev = d[r.deviceKey]; val pr = p[r.deviceKey]
                RegisteredItem(
                    r.deviceKey, r.displayName ?: dev?.userName ?: dev?.neighborIdentity ?: dev?.dhcpHostname ?: dev?.model ?: dev?.primaryIp ?: r.deviceKey.substringAfter('|'),
                    pr?.lastIp ?: dev?.primaryIp, r.deviceKey.substringAfter('|'), dev?.vendor, dev?.model, r.category ?: dev?.kind,
                    runCatching { PresenceState.valueOf(pr?.state ?: "UNKNOWN") }.getOrDefault(PresenceState.UNKNOWN), pr?.lastSeen ?: 0L, pr?.lastIp, pr?.offlineSince,
                    r.monitored, r.critical, r.adoption == "AUTO", r.userUrl, r.notes, r.displayName
                )
            }.sortedWith(compareBy({ it.state != PresenceState.OFFLINE }, { it.name.lowercase() }))
            items to service.suggestions(id)
        }
    }

    val ui: StateFlow<RegistryUi> = combine(rows, router.status, local) { (items, pending), st, l ->
        l.copy(items = items, pending = pending, connected = st.state == RouterConnectionState.CONNECTED)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), RegistryUi())

    init { monitor.ensureStarted() }

    fun runDiscovery() {
        if (local.value.running) return
        local.value = local.value.copy(running = true, lastRun = null)
        viewModelScope.launch {
            val out = try { discovery.run(DiscoveryOptions()) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { DiscoveryOutcome.Failed(e.javaClass.simpleName) }
            local.value = local.value.copy(running = false, lastRun = out); refreshPending.value++
        }
    }

    private fun performAction(block: suspend () -> String) {
        if (local.value.actionRunning) return
        local.value = local.value.copy(actionRunning = true, actionMessage = null, actionFailed = false)
        viewModelScope.launch {
            try {
                val message = block()
                local.value = local.value.copy(actionRunning = false, actionMessage = message, actionFailed = false)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                local.value = local.value.copy(actionRunning = false, actionMessage = e.message ?: e.javaClass.simpleName, actionFailed = true)
            }
        }
    }

    fun adopt(key: String, kind: DeviceKind?) = performAction {
        check(service.register(key, category = kind)) { "تعذر اعتماد الجهاز: لم يعد سجل الجهاز موجوداً. أعد الاكتشاف ثم حاول مجدداً." }
        refreshPending.value++
        "تم اعتماد الجهاز وحفظه في السجل المحلي."
    }
    fun setAuto(on: Boolean) { service.autoRegister = on; local.value = local.value.copy(autoRegister = on, actionMessage = "تم تحديث خيار التسجيل التلقائي.", actionFailed = false) }

    fun toggleExpand(key: String) {
        if (local.value.expanded == key) { local.value = local.value.copy(expanded = null, endpoints = emptyList(), outages = emptyList()); return }
        viewModelScope.launch { local.value = local.value.copy(expanded = key, endpoints = service.accessOptions(key), outages = registry.outagesOf(key, 20)) }
    }

    fun refreshAccess(key: String) = performAction {
        local.value = local.value.copy(endpoints = service.refreshAccess(key))
        "اكتمل تحديث منافذ الوصول."
    }

    fun save(key: String, name: String, kind: DeviceKind?, critical: Boolean, monitored: Boolean, url: String, notes: String) = performAction {
        check(service.update(key, name, kind, critical, monitored, url.ifBlank { null }, notes)) {
            "لم يُحفظ التعديل: الجهاز لم يعد مسجلاً. حدّث السجل ثم أعد المحاولة."
        }
        refreshPending.value++
        "تم حفظ إعدادات الجهاز محلياً."
    }

    fun unregister(key: String) = performAction {
        check(service.unregister(key)) { "لم يتم إلغاء التسجيل: الجهاز غير موجود في السجل." }
        local.value = local.value.copy(expanded = null)
        refreshPending.value++
        "تم إلغاء التسجيل مع الاحتفاظ بتاريخ الأحداث والانقطاعات."
    }
}