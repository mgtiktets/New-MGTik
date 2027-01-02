package ps.mgtik.hotspot.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import ps.mgtik.hotspot.data.discovery.ActiveNetworkScanner
import ps.mgtik.hotspot.data.discovery.DiscoveryOptions
import ps.mgtik.hotspot.data.discovery.DiscoveryOutcome
import ps.mgtik.hotspot.data.discovery.DiscoveryRunState
import ps.mgtik.hotspot.data.discovery.NetworkDeviceSource
import ps.mgtik.hotspot.data.discovery.NetworkDiscoveryService
import ps.mgtik.hotspot.discovery.core.SourceHealth
import ps.mgtik.hotspot.discovery.core.SourceKind
import ps.mgtik.hotspot.discovery.core.ProtocolHealth
import ps.mgtik.hotspot.data.discovery.OuiRepository
import ps.mgtik.hotspot.data.local.dao.NetDeviceDao
import ps.mgtik.hotspot.data.local.dao.NetRegistryDao
import ps.mgtik.hotspot.discovery.run.DiscoveryScope
import ps.mgtik.hotspot.discovery.run.ScopeMode
import ps.mgtik.hotspot.core.result.AppResult
import ps.mgtik.hotspot.domain.model.RouterConnectionState
import ps.mgtik.hotspot.domain.repository.IRouterStateManager
import ps.mgtik.hotspot.ui.screens.discovery.ActiveScanHostUi
import ps.mgtik.hotspot.ui.screens.discovery.ActiveScanStatus
import ps.mgtik.hotspot.ui.screens.discovery.ActiveScanUi
import ps.mgtik.hotspot.ui.screens.discovery.DeviceUi
import ps.mgtik.hotspot.ui.screens.discovery.DiscoveryLiveMapper
import ps.mgtik.hotspot.ui.screens.discovery.DiscoveryMode
import ps.mgtik.hotspot.ui.screens.discovery.LiveRunStatus
import ps.mgtik.hotspot.ui.screens.discovery.LiveRunUi
import ps.mgtik.hotspot.ui.screens.discovery.ScreenState
import ps.mgtik.hotspot.ui.screens.discovery.VendorRecord
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import javax.inject.Inject

data class LiveDiscoveryUi(
    val state: ScreenState = ScreenState.LOADING,
    val devices: List<DeviceUi> = emptyList(),
    val vendors: List<VendorRecord> = emptyList(),
    val interfaces: List<String> = emptyList(),
    val run: LiveRunUi = LiveRunUi(),
    val ouiSource: String = "",
    val ouiUpdatedAt: String? = null,
    val ouiUpdating: Boolean = false,
    val ouiUpdateMessage: String? = null,
    val excluded: Set<String> = emptySet(),
    val sourceHealth: Map<SourceKind, SourceHealth> = emptyMap(),
    val protocolHealth: Map<String, ProtocolHealth> = emptyMap()
)

/**
 * مصدر الحقيقة لتبويبات الاكتشاف (الرئيسية/الأجهزة/الشركات/الخريطة): Room فقط، بلا بيانات تجريبية.
 *  LOADING قبل أول قراءة · EMPTY لا أجهزة · OFFLINE الراوتر غير متصل (تُعرض المحفوظة كقديمة) · PARTIAL آخر جولة ناقصة المصادر · ERROR فشل القراءة.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class DiscoveryLiveViewModel @Inject constructor(
    private val router: IRouterStateManager,
    private val source: NetworkDeviceSource,
    private val devicesDao: NetDeviceDao,
    private val registryDao: NetRegistryDao,
    private val discovery: NetworkDiscoveryService,
    private val oui: OuiRepository,
    private val registryService: ps.mgtik.hotspot.data.discovery.NetworkRegistryService,
    private val settings: ps.mgtik.hotspot.data.discovery.DiscoverySettingsStore,
    private val activeScanner: ActiveNetworkScanner
) : ViewModel() {
    private val runUi = MutableStateFlow(LiveRunUi())
    private var job: Job? = null
    private val retry = MutableStateFlow(0)
    private val activeScanUi = MutableStateFlow(ActiveScanUi())
    val activeScan: StateFlow<ActiveScanUi> = activeScanUi
    private val ouiUpdateState = MutableStateFlow<Pair<Boolean, String?>>(false to null)

    private val routerId = router.status.map { source.routerIdOf(it.config) }.distinctUntilChanged()

    private class Core(
        val devices: List<ps.mgtik.hotspot.data.local.entity.NetDeviceEntity>,
        val evidence: Map<String, List<ps.mgtik.hotspot.data.local.entity.NetEvidenceEntity>>,
        val presence: Map<String, ps.mgtik.hotspot.data.local.entity.NetPresenceEntity>,
        val events: Map<String, List<ps.mgtik.hotspot.data.local.entity.NetEventEntity>>
    )

    val ui: StateFlow<LiveDiscoveryUi> = routerId.combine(retry) { id, _ -> id }.flatMapLatest { id ->
        val core = combine(devicesDao.observeDevicesOf(id), devicesDao.observeEvidenceOf(id), registryDao.observePresenceOf(id), devicesDao.observeRecentEvents(id, 500)) { d, e, p, ev ->
            Core(d, e.groupBy { it.deviceKey }, p.associateBy { it.deviceKey }, ev.groupBy { it.deviceKey })
        }
        val healthFlows = combine(source.sourceHealth, discovery.protocolHealth) { sources, protocols -> sources to protocols }
        val deviceBase = combine(core, devicesDao.observeLastRun(id), router.status) { c, last, st -> Triple(c, last, st) }
        val runBase = combine(runUi, discovery.state, healthFlows) { run, live, health -> Triple(run, live, health) }
        val base = combine(deviceBase, runBase) { coreState, runState -> coreState to runState }
        combine(base, ouiUpdateState) { baseState, ouiUpdate ->
            val (coreState, runState) = baseState
            val (run, live, health) = runState
            val (c, last, st) = coreState
            val now = System.currentTimeMillis()
            val adoptionSuggestions = try {
                registryService.suggestions(id).associateBy { it.device.deviceKey }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                emptyMap()
            }
            val mapped = c.devices.map { entity ->
                val base = DiscoveryLiveMapper.device(entity, c.evidence[entity.deviceKey].orEmpty(), c.presence[entity.deviceKey], c.events[entity.deviceKey].orEmpty(), now)
                val candidate = adoptionSuggestions[entity.deviceKey]
                if (candidate == null) base else base.copy(suggestion = DiscoveryLiveMapper.suggestion(candidate.kind, candidate.device.vendor, candidate.device.model))
            }
            val connected = st.state == RouterConnectionState.CONNECTED
            val screen = when {
                !connected -> ScreenState.OFFLINE
                mapped.isEmpty() -> ScreenState.EMPTY
                last?.status == "PARTIAL" -> ScreenState.PARTIAL
                else -> ScreenState.READY
            }
            val withRouter = if (!connected) mapped else listOf(DiscoveryLiveMapper.routerNode(st.config.host, "")) + mapped
            val status = oui.status()
            val src = when (status.meta?.origin) { "ieee" -> "IEEE"; "manual" -> "استيراد يدوي"; else -> "نسخة مضمّنة" }
            val updated = status.meta?.builtAtMillis?.let { SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date(it)) }
            // الحالة الحيّة للجولة من الخدمة (تتقدّم أثناء العمل) تتقدّم على حالة الواجهة المحلية
            val liveRun = when (live) {
                is DiscoveryRunState.Collecting -> LiveRunUi(LiveRunStatus.COLLECTING)
                is DiscoveryRunState.Identifying -> LiveRunUi(LiveRunStatus.IDENTIFYING, live.done, live.total)
                DiscoveryRunState.Idle -> run
            }
            LiveDiscoveryUi(
                state = screen, devices = withRouter,
                vendors = DiscoveryLiveMapper.vendorRecords(c.devices, c.evidence, src, updated.orEmpty()),
                interfaces = c.devices.mapNotNull { it.port ?: it.l3Interface }.distinct().sorted(), run = liveRun,
                ouiSource = src, ouiUpdatedAt = updated, ouiUpdating = ouiUpdate.first, ouiUpdateMessage = ouiUpdate.second,
                excluded = settings.current.excludedMacs, sourceHealth = health.first, protocolHealth = health.second
            )
        }
    }.flowOn(Dispatchers.Default).catch { emit(LiveDiscoveryUi(state = ScreenState.ERROR)) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), LiveDiscoveryUi())

    fun startActiveScan(cidr: String) {
        if (job?.isActive == true) return
        val status = router.status.value
        if (status.state != RouterConnectionState.CONNECTED) {
            activeScanUi.value = ActiveScanUi(status = ActiveScanStatus.FAILED, cidr = cidr, message = "Router not connected")
            return
        }
        activeScanUi.value = ActiveScanUi(status = ActiveScanStatus.RUNNING, cidr = cidr)
        job = viewModelScope.launch {
            try {
                when (val result = activeScanner.scan(status.config, cidr)) {
                    is AppResult.Success -> activeScanUi.value = ActiveScanUi(
                        status = ActiveScanStatus.COMPLETED,
                        cidr = result.data.cidr,
                        hosts = result.data.hosts.map { ActiveScanHostUi(it.address, it.macAddress, it.responseTime, it.dnsName, it.snmpName, it.netbiosName) }
                    )
                    is AppResult.Error -> activeScanUi.value = ActiveScanUi(
                        status = ActiveScanStatus.FAILED, cidr = cidr, message = result.error.message
                    )
                    is AppResult.Loading -> activeScanUi.value = ActiveScanUi(
                        status = ActiveScanStatus.FAILED, cidr = cidr, message = "Scan did not start"
                    )
                }
            } catch (e: CancellationException) {
                activeScanUi.value = ActiveScanUi(status = ActiveScanStatus.CANCELLED, cidr = cidr)
                throw e
            } catch (e: Exception) {
                activeScanUi.value = ActiveScanUi(status = ActiveScanStatus.FAILED, cidr = cidr, message = e.message ?: e.javaClass.simpleName)
            }
        }
    }

    fun updateOui() {
        if (ouiUpdateState.value.first) return
        ouiUpdateState.value = true to null
        viewModelScope.launch {
            try {
                val result = oui.update()
                val updated = result.perFile.values.count { it.first == ps.mgtik.hotspot.discovery.vendor.FileUpdate.UPDATED }
                val failed = result.perFile.values.count { it.first == ps.mgtik.hotspot.discovery.vendor.FileUpdate.FAILED || it.first == ps.mgtik.hotspot.discovery.vendor.FileUpdate.REJECTED }
                val message = when {
                    updated > 0 -> "تم تحديث قاعدة IEEE بنجاح ($updated ملفات)."
                    failed > 0 -> "تعذر تحديث بعض الملفات ($failed). احتفظ التطبيق بالقاعدة المحلية السابقة."
                    else -> "قاعدة IEEE محدثة بالفعل؛ لا توجد تغييرات جديدة."
                }
                ouiUpdateState.value = false to message
                retry.value++
            } catch (e: CancellationException) {
                ouiUpdateState.value = false to "أُلغي تحديث قاعدة IEEE."
                throw e
            } catch (e: Exception) {
                ouiUpdateState.value = false to "فشل تحديث قاعدة IEEE: ${e.message ?: e.javaClass.simpleName}"
            }
        }
    }

    fun retryLoad() { retry.value++ }

    /** استثناء جهاز (أو إلغاؤه) من التنبيهات واقتراحات الاعتماد؛ يبقى ظاهراً في القوائم. */
    fun toggleExclude(mac: String) { settings.update { it.copy(excludedMacs = if (mac in it.excludedMacs) it.excludedMacs - mac else it.excludedMacs + mac) }; retry.value++ }

    fun start(mode: DiscoveryMode, cidr: String, iface: String, snmpV3Credentials: ps.mgtik.hotspot.discovery.id.SnmpV3Credentials? = null) {
        if (job?.isActive == true) return
        val scope = DiscoveryScope(
            when (mode) { DiscoveryMode.FULL -> ScopeMode.FULL; DiscoveryMode.RANGE -> ScopeMode.RANGE; DiscoveryMode.INTERFACE -> ScopeMode.INTERFACE; DiscoveryMode.UNKNOWN_ONLY -> ScopeMode.UNKNOWN_ONLY; DiscoveryMode.REFRESH -> ScopeMode.REFRESH },
            cidr.ifBlank { null }, iface.ifBlank { null }
        )
        runUi.value = LiveRunUi(LiveRunStatus.COLLECTING)
        job = viewModelScope.launch {
            val out = try { discovery.run(DiscoveryOptions(scope = scope, snmpV3Credentials = snmpV3Credentials)) } catch (e: CancellationException) { runUi.value = LiveRunUi(LiveRunStatus.CANCELLED); throw e }
            catch (e: Exception) { DiscoveryOutcome.Failed(e.javaClass.simpleName) }
            runUi.value = when (out) {
                is DiscoveryOutcome.Finished -> LiveRunUi(if (out.partialSources.isEmpty() && out.status == "COMPLETED") LiveRunStatus.DONE else LiveRunStatus.PARTIAL, devices = out.devices, failedSources = out.partialSources)
                is DiscoveryOutcome.NotConnected -> LiveRunUi(LiveRunStatus.NOT_CONNECTED)
                is DiscoveryOutcome.Failed -> LiveRunUi(LiveRunStatus.FAILED, reason = out.reason)
                DiscoveryOutcome.AlreadyRunning -> LiveRunUi(LiveRunStatus.ALREADY_RUNNING)
            }
        }
    }

    /** إعادة محاولة التعرف لجهاز واحد (قراءة مخزَّنة + تعريف هذا الجهاز فقط، بإجبار). */
    fun retryDevice(key: String) {
        val ip = ui.value.devices.firstOrNull { it.id == key }?.ip ?: return
        if (job?.isActive == true) return
        job = viewModelScope.launch {
            try { discovery.run(DiscoveryOptions(scope = DiscoveryScope(ScopeMode.RANGE, cidr = "$ip/32"))) } catch (e: CancellationException) { throw e } catch (e: Exception) { /* يُعرض أثره في بطاقة الجهاز */ }
        }
    }

    /** اعتماد اقتراح موثوق في سجل الأجهزة؛ التصنيف الأصلي (بما فيه NETWORK_CONTROLLER) محفوظ دون تحويل عرضي. */
    fun adoptSuggestion(
        key: String,
        suggestion: ps.mgtik.hotspot.ui.screens.discovery.Suggestion,
        name: String,
        note: String,
        onComplete: (success: Boolean, message: String?) -> Unit
    ) = viewModelScope.launch {
        try {
            val kind = runCatching {
                ps.mgtik.hotspot.discovery.id.DeviceKind.valueOf(suggestion.sourceKind ?: suggestion.kind.name)
            }.getOrNull()
            if (kind == null) {
                onComplete(false, "تعذر اعتماد التصنيف المقترح؛ أعد التعرف على الجهاز.")
                return@launch
            }
            val saved = registryService.register(key, name = name, category = kind, notes = note)
            if (saved) {
                retry.value++
                onComplete(true, "تم اعتماد الجهاز وحفظه محلياً.")
            } else {
                onComplete(false, "لم يُحفظ الاعتماد: سجل الجهاز غير موجود. أعد الاكتشاف ثم حاول مجدداً.")
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            onComplete(false, e.message ?: e.javaClass.simpleName)
        }
    }

    /** تسجيل جهاز مكتشف وتفعيل مراقبته من ملفه مباشرة. */
    fun registerAndMonitor(
        key: String,
        name: String,
        kind: ps.mgtik.hotspot.ui.screens.discovery.Kind,
        note: String,
        onComplete: (success: Boolean, message: String?) -> Unit
    ) = viewModelScope.launch {
        try {
            val category = runCatching { ps.mgtik.hotspot.discovery.id.DeviceKind.valueOf(kind.name) }.getOrNull()
            val saved = registryService.registerAndMonitor(
                key, name.trim().ifBlank { null }, category, note.trim().ifBlank { null }
            )
            if (saved) {
                retry.value++
                onComplete(true, "تم تسجيل الجهاز وتفعيل مراقبته.")
            } else {
                onComplete(false, "تعذر التسجيل أو تفعيل المراقبة؛ أعد الاكتشاف ثم حاول مجدداً.")
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            onComplete(false, e.message ?: e.javaClass.simpleName)
        }
    }

    /** اسم/نوع/ملاحظة محلية: تُحفظ في سجل الجهاز وتُغذّي التعرف لهذا الجهاز فقط. */
    fun saveLocal(
        key: String,
        name: String,
        kind: ps.mgtik.hotspot.ui.screens.discovery.Kind,
        note: String,
        onComplete: (success: Boolean, message: String?) -> Unit
    ) = viewModelScope.launch {
        try {
            val changed = devicesDao.setUserFields(
                key, name.trim().ifBlank { null },
                kind.name.takeIf { kind != ps.mgtik.hotspot.ui.screens.discovery.Kind.UNKNOWN },
                note.trim().ifBlank { null }, System.currentTimeMillis()
            )
            if (changed > 0) {
                retry.value++
                onComplete(true, "تم حفظ بيانات الجهاز محلياً.")
            } else {
                onComplete(false, "لم تُحفظ البيانات: سجل الجهاز غير موجود في قاعدة البيانات.")
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            onComplete(false, e.message ?: e.javaClass.simpleName)
        }
    }

    /** أول رابط إدارة مُتحقَّق منه (HTTP/HTTPS) أو رابط المستخدم؛ لا شيء إن لم يوجد. */
    fun adminUrl(key: String, open: (String) -> Unit) { viewModelScope.launch { registryService.accessOptions(key).firstOrNull { it.url != null }?.url?.let(open) } }

    fun cancel() {
        val cancellingActiveScan = activeScanUi.value.status == ActiveScanStatus.RUNNING
        job?.cancel()
        if (cancellingActiveScan) activeScanUi.value = activeScanUi.value.copy(status = ActiveScanStatus.CANCELLED)
        else runUi.value = LiveRunUi(LiveRunStatus.CANCELLED)
    }
}