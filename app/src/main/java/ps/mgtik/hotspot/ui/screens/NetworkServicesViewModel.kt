package ps.mgtik.hotspot.ui.screens

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import ps.mgtik.hotspot.core.result.ApiError
import ps.mgtik.hotspot.core.result.AppResult
import ps.mgtik.hotspot.data.network.NetServicesData
import ps.mgtik.hotspot.data.network.NetworkChangeStore
import ps.mgtik.hotspot.data.network.NetworkServicesMonitor
import ps.mgtik.hotspot.data.network.NetworkServicesSource
import ps.mgtik.hotspot.domain.network.NetworkChangeLog
import ps.mgtik.hotspot.domain.network.NetworkPlans
import ps.mgtik.hotspot.domain.network.NetworkServices
import ps.mgtik.hotspot.domain.repository.IRouterStateManager
import javax.inject.Inject

data class PendingChange(val request: NetworkPlans.Request, val plan: NetworkPlans.Plan, val title: String, val revertOf: Long? = null)

data class NetServicesState(
    val data: NetServicesData? = null,
    val busy: Boolean = false,
    val message: String? = null,
    val pending: PendingChange? = null,
    val testLines: List<String> = emptyList(),
    val log: List<NetworkChangeLog.Entry> = emptyList(),
    /** آخر عملية نفّذت في هذه الجلسة ويمكن التراجع عنها. */
    val lastUndoable: Long? = null,
    /** الخدمة التي تخصها [testLines]. */
    val testService: NetworkServices.Service? = null,
    /** التنبيهات الدورية مفعّلة. */
    val monitoring: Boolean = false,
    /** نجح آخر تنفيذ فيُغلق المعالج؛ عند الفشل يبقى مفتوحاً بقيمه. */
    val closeWizard: Boolean = false,
    /** الراوتر الذي قُرئت منه [data]. */
    val dataHost: String = ""
)

@HiltViewModel
class NetworkServicesViewModel @Inject constructor(
    private val source: NetworkServicesSource,
    private val router: IRouterStateManager,
    private val changes: NetworkChangeStore,
    private val monitor: NetworkServicesMonitor
) : ViewModel() {
    private val _state = MutableStateFlow(NetServicesState(monitoring = monitor.enabled))
    val state = _state.asStateFlow()

    init {
        viewModelScope.launch { reloadLog() }
    }

    private suspend fun reloadLog() {
        val log = withContext(Dispatchers.IO) { changes.all() }
        _state.update { it.copy(log = log) }
    }

    private fun work(block: suspend () -> Unit) {
        if (_state.value.busy) return
        _state.update { it.copy(busy = true, message = null) }
        viewModelScope.launch {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { it.copy(message = "تعذّر إكمال العملية: ${e.message ?: e.javaClass.simpleName}") }
            } finally {
                _state.update { it.copy(busy = false) }
            }
        }
    }

    /** true إن كانت القراءة حديثة. عند الفشل تبقى آخر بيانات الراوتر نفسه معروضة مع السبب. */
    private suspend fun load(force: Boolean): Boolean {
        val config = router.status.value.config
        if (config.host.isBlank()) {
            _state.update { it.copy(data = null, message = "لم يُضبط اتصال الراوتر") }
            return false
        }
        val host = source.hostOf(config)
        return when (val result = source.read(config, force)) {
            is AppResult.Success -> {
                _state.update { it.copy(data = result.data, dataHost = host) }
                true
            }
            is AppResult.Error -> {
                _state.update {
                    val kept = it.data?.takeIf { _ -> it.dataHost == host }
                    it.copy(data = kept, message = "تعذر قراءة إعدادات الراوتر: ${reason(result.error)}" +
                        if (kept != null) " · المعروض من آخر قراءة ناجحة" else "")
                }
                false
            }
            AppResult.Loading -> false
        }
    }

    private fun reason(error: ApiError) = when (error.code) {
        ApiError.CODE_TIMEOUT, ApiError.CODE_OPERATION_TIMEOUT -> "انتهت مهلة الاتصال"
        ApiError.CODE_ROUTER_AUTH_FAILED -> "اسم المستخدم أو كلمة المرور مرفوضة"
        ApiError.CODE_ROUTER_PERMISSION_DENIED -> "صلاحيات المستخدم لا تكفي"
        ApiError.CODE_ROUTER_HOST_UNREACHABLE -> "تعذر الوصول إلى عنوان الراوتر"
        ApiError.CODE_ROUTER_PORT_CLOSED -> "منفذ الخدمة مغلق أو معطّل"
        ApiError.CODE_ROUTER_OFFLINE, ApiError.CODE_NETWORK_UNAVAILABLE -> "الراوتر غير متصل"
        else -> error.message
    }

    fun clearMessage() = _state.update { it.copy(message = null) }

    fun wizardClosed() = _state.update { it.copy(closeWizard = false) }

    fun refresh(force: Boolean = true) = work { load(force); reloadLog() }

    fun setMonitoring(on: Boolean) {
        monitor.enabled = on
        _state.update { it.copy(monitoring = on) }
    }

    fun preview(request: NetworkPlans.Request) {
        val data = _state.value.data ?: return
        val plan = NetworkPlans.plan(request, data.tables, data.managementIps)
        val required = when (request) {
            is NetworkPlans.Request.Pppoe -> ps.mgtik.hotspot.domain.servicespackages.RouterFeatureDependencies.Feature.BROADBAND_PPP
            is NetworkPlans.Request.Hotspot, is NetworkPlans.Request.CreateHotspotProfile, is NetworkPlans.Request.UpdateHotspotProfile,
            is NetworkPlans.Request.HotspotProfileServers -> ps.mgtik.hotspot.domain.servicespackages.RouterFeatureDependencies.Feature.HOTSPOT
            is NetworkPlans.Request.Toggle -> when (request.service) {
                NetworkServices.Service.PPPOE -> ps.mgtik.hotspot.domain.servicespackages.RouterFeatureDependencies.Feature.BROADBAND_PPP
                NetworkServices.Service.HOTSPOT -> ps.mgtik.hotspot.domain.servicespackages.RouterFeatureDependencies.Feature.HOTSPOT
                else -> null
            }
            is NetworkPlans.Request.Restart -> when (request.service) {
                NetworkServices.Service.PPPOE -> ps.mgtik.hotspot.domain.servicespackages.RouterFeatureDependencies.Feature.BROADBAND_PPP
                NetworkServices.Service.HOTSPOT -> ps.mgtik.hotspot.domain.servicespackages.RouterFeatureDependencies.Feature.HOTSPOT
                else -> null
            }
            is NetworkPlans.Request.Edit -> when (request.path) {
                NetworkServices.PPPOE -> ps.mgtik.hotspot.domain.servicespackages.RouterFeatureDependencies.Feature.BROADBAND_PPP
                NetworkServices.HOTSPOT, NetworkServices.HOTSPOT_PROFILE -> ps.mgtik.hotspot.domain.servicespackages.RouterFeatureDependencies.Feature.HOTSPOT
                else -> null
            }
            else -> null
        }
        val readiness = required?.let { feature -> data.packageReadiness.firstOrNull { it.feature == feature } }
        val guarded = if (readiness != null && !readiness.ready)
            plan.copy(errors = plan.errors + "لا يمكن تنفيذ العملية: ${readiness.detail}. افتح مركز خدمات والحزم وثبّت/فعّل الحزمة ثم أعد القراءة.")
        else plan
        _state.update { it.copy(pending = PendingChange(request, guarded, titleOf(request, data)), message = null) }
    }

    /** معاينة التراجع تُبنى على قراءة جديدة للراوتر. */
    fun undo(entry: NetworkChangeLog.Entry) = work {
        if (entry.host != source.hostOf(router.status.value.config)) {
            _state.update { it.copy(message = "هذه العملية على راوتر آخر (${entry.host})؛ اتصل به أولاً") }
            return@work
        }
        if (!load(true)) return@work
        val data = _state.value.data ?: return@work
        if (entry.router != data.routerId) {
            _state.update { it.copy(message = "هذه العملية على جهاز آخر غير المتصل الآن؛ لا يمكن التراجع عنها هنا") }
            return@work
        }
        val request = NetworkPlans.Request.Revert(entry.steps)
        val plan = NetworkPlans.plan(request, data.tables, data.managementIps)
        _state.update { it.copy(pending = PendingChange(request, plan, "تراجع: ${entry.title}", entry.id)) }
    }

    fun cancel() = _state.update { it.copy(pending = null) }

    fun confirm() {
        val pending = _state.value.pending ?: return
        work {
            _state.update { it.copy(pending = null, lastUndoable = null, testLines = emptyList(), testService = null) }
            val outcome = source.apply(router.status.value.config, pending.request, pending.plan, pending.title,
                _state.value.data?.version.orEmpty(), _state.value.data?.routerId.orEmpty(), pending.revertOf)
            load(true)
            reloadLog()
            _state.update { s ->
                s.copy(closeWizard = outcome.ok, message = outcome.message + outcome.undoNote?.let { " · $it" }.orEmpty(),
                    lastUndoable = s.log.firstOrNull()?.takeIf { outcome.ok && it.undo != NetworkChangeLog.Undo.NONE }?.id)
            }
            // اختبار تلقائي بعد نجاح التنفيذ: التنفيذ الناجح لا يعني أن الخدمة تعمل
            val service = serviceOf(pending.request)
            if (outcome.ok && service != null) {
                val lines = source.test(router.status.value.config, service)
                _state.update { it.copy(testLines = lines, testService = service) }
                reloadLog()
            }
        }
    }

    fun test(service: NetworkServices.Service) = work {
        _state.update { it.copy(testLines = emptyList(), testService = null) }
        val lines = source.test(router.status.value.config, service)
        _state.update { it.copy(testLines = lines, testService = service) }
        reloadLog()
    }

    fun clearTest() = _state.update { it.copy(testLines = emptyList(), testService = null) }

    fun flushDns() = work {
        val ok = source.flushDnsCache(router.status.value.config)
        _state.update { it.copy(message = if (ok) "تم تفريغ ذاكرة DNS" else "تعذر التفريغ") }
        reloadLog()
    }

    private fun serviceOf(request: NetworkPlans.Request): NetworkServices.Service? = when (request) {
        is NetworkPlans.Request.Dhcp, is NetworkPlans.Request.Reserve -> NetworkServices.Service.DHCP
        is NetworkPlans.Request.Hotspot, is NetworkPlans.Request.CreateHotspotProfile, is NetworkPlans.Request.UpdateHotspotProfile, is NetworkPlans.Request.HotspotProfileServers -> NetworkServices.Service.HOTSPOT
        is NetworkPlans.Request.Pppoe -> NetworkServices.Service.PPPOE
        is NetworkPlans.Request.Radius -> NetworkServices.Service.RADIUS
        is NetworkPlans.Request.Dns, is NetworkPlans.Request.ProtectDns -> NetworkServices.Service.DNS
        is NetworkPlans.Request.Ntp -> NetworkServices.Service.NTP
        is NetworkPlans.Request.NtpEnabled -> NetworkServices.Service.NTP.takeIf { request.enabled }
        else -> null
    }

    private fun titleOf(request: NetworkPlans.Request, data: NetServicesData): String {
        fun name(path: String, id: String) = data.tables[path].orEmpty().firstOrNull { it[".id"] == id }
            ?.let { it["name"] ?: it["service-name"] ?: it["address"] ?: it["regexp"] } ?: id
        return when (request) {
            is NetworkPlans.Request.Dhcp -> "إعداد DHCP على ${request.iface}"
            is NetworkPlans.Request.Hotspot -> "إعداد Hotspot ${request.name}"
            is NetworkPlans.Request.Pppoe -> "إعداد PPPoE ${request.name}"
            is NetworkPlans.Request.Radius -> "إعداد RADIUS ${request.address}"
            is NetworkPlans.Request.Dns -> "إعدادات DNS"
            is NetworkPlans.Request.StaticDns -> "سجل DNS ${request.name}"
            is NetworkPlans.Request.RemoveStaticDns -> "حذف سجل DNS ${name(NetworkPlans.DNS_STATIC, request.id)}"
            is NetworkPlans.Request.Reserve -> "تثبيت عنوان ${request.address}"
            is NetworkPlans.Request.ReleaseLease -> "تحرير عقد ${name(NetworkServices.DHCP_LEASE, request.id)}"
            is NetworkPlans.Request.Toggle -> (if (request.disabled) "تعطيل " else "تشغيل ") +
                "${request.service.name} ${name(NetworkPlans.pathOf(request.service), request.id)}"
            is NetworkPlans.Request.Restart -> "إعادة تشغيل ${request.service.name} ${name(NetworkPlans.pathOf(request.service), request.id)}"
            is NetworkPlans.Request.Edit -> "تعديل ${request.field} في ${name(request.path, request.id)}"
            is NetworkPlans.Request.Delete -> "حذف ${name(request.path, request.id)} من ${request.path}"
            is NetworkPlans.Request.Revert -> "تراجع"
            is NetworkPlans.Request.Ntp -> "تهيئة NTP Client"
            is NetworkPlans.Request.NtpEnabled -> (if (request.enabled) "تشغيل" else "إيقاف") + " NTP Client"
            is NetworkPlans.Request.RouterServiceAccess -> (if (request.enabled) "إتاحة" else "إيقاف") + " خدمة RouterOS"
        is NetworkPlans.Request.CreateHotspotProfile -> "إنشاء بروفايل خادم Hotspot " + request.name
        is NetworkPlans.Request.UpdateHotspotProfile -> "تعديل بروفايل خادم Hotspot"
        is NetworkPlans.Request.HotspotProfileServers -> (if (request.disabled) "إيقاف" else "تشغيل") + " خوادم البروفايل " + request.profile
            is NetworkPlans.Request.ProtectDns -> "حماية DNS من ${request.wan}"
        }
    }
}
