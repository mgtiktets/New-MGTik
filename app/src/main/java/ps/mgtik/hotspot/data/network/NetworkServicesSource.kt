package ps.mgtik.hotspot.data.network

import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import ps.mgtik.hotspot.core.network.RouterApi
import ps.mgtik.hotspot.core.network.RouterCommandRejected
import ps.mgtik.hotspot.core.network.RouterConnectionManager
import ps.mgtik.hotspot.core.network.RouterOpKind
import ps.mgtik.hotspot.core.result.AppResult
import ps.mgtik.hotspot.data.userman.ReadTag
import ps.mgtik.hotspot.data.userman.RouterReadCoordinator
import ps.mgtik.hotspot.domain.model.RouterConfig
import ps.mgtik.hotspot.domain.network.HealthSample
import ps.mgtik.hotspot.domain.network.NetworkChangeLog
import ps.mgtik.hotspot.domain.network.NetworkPlans
import ps.mgtik.hotspot.domain.network.NetworkServices
import ps.mgtik.hotspot.domain.network.RadiusCounters
import ps.mgtik.hotspot.domain.network.Row
import ps.mgtik.hotspot.domain.servicespackages.InventoryParser
import ps.mgtik.hotspot.domain.servicespackages.RouterFeatureDependencies
import javax.inject.Inject
import javax.inject.Singleton

data class NetServicesData(
    val report: NetworkServices.Report,
    val tables: Map<String, List<Row>>,
    val managementIps: Set<String>,
    val version: String = "",
    val routerId: String = "",
    val packageReadiness: List<RouterFeatureDependencies.Readiness> = emptyList()
)

/** قراءة وتنفيذ مركز خدمات الشبكة فوق الاتصال المركزي. */
@Singleton
class NetworkServicesSource @Inject constructor(
    private val manager: RouterConnectionManager,
    private val coordinator: RouterReadCoordinator,
    private val changes: NetworkChangeStore
) {
    private fun key(config: RouterConfig) = "${config.host}:${config.apiPort}|net-services"

    suspend fun read(config: RouterConfig, force: Boolean = false): AppResult<NetServicesData> {
        val result = coordinator.read<NetServicesData>(key(config), maxAgeMs = 10_000L, force = force, tags = setOf(ReadTag.NETWORK)) {
            manager.execute(config, kind = RouterOpKind.PROBE) { api -> readAll(api) }
        }
        return when (result) {
            is AppResult.Success -> AppResult.Success(result.data.data)
            is AppResult.Error -> AppResult.Error(result.error)
            AppResult.Loading -> AppResult.Loading
        }
    }

    private suspend fun readAll(api: RouterApi): NetServicesData {
        val missing = HashSet<String>()
        val tables = HashMap<String, List<Row>>()
        // إزالة التكرار تمنع طلب /interface مرتين في كل تحديث.
        for (path in (NetworkServices.PATHS + EXTRA).distinct()) {
            try {
                tables[path] = rows(api, path)
            } catch (e: RouterCommandRejected) {
                missing += path
            }
        }
        val management = tables["/user/active"].orEmpty()
            .filter { "api" in it["via"].orEmpty() }.mapNotNull { it["address"] }.toSet()
        // أسماء وملفات مشتركي PPP فقط (بلا كلمات المرور) لمنع حذف ما يستعملونه
        try {
            tables[NetworkPlans.PPP_SECRET] = api.print(NetworkPlans.PPP_SECRET, props = listOf(".id", "name", "profile", "remote-address"))
                .map { it.toRow() - "password" }
        } catch (e: RouterCommandRejected) {
            missing += NetworkPlans.PPP_SECRET
        }
        val version = tables["/system/resource"]?.firstOrNull()?.get("version").orEmpty()
        val packages = tables["/system/package"]?.let { InventoryParser.packages(it) }
        val routerId = tables["/system/routerboard"]?.firstOrNull()?.get("serial-number").orEmpty()
            .ifBlank { tables["/system/license"]?.firstOrNull()?.get("software-id").orEmpty() }
        return NetServicesData(NetworkServices.analyze(tables, missing), tables, management, version, routerId, RouterFeatureDependencies.evaluateAll(packages, version))
    }

    /**
     * لا نطلب أسرار RADIUS أصلاً؛ بقية الحقول الحساسة تُحذف احتياطياً قبل إرجاع الصفوف.
     * عدم قراءة secret يعني أن وجوده غير متحقق، وليس أنه مفقود.
     */
    private suspend fun rows(api: RouterApi, path: String): List<Row> {
        val props = when (path) {
            NetworkServices.RADIUS -> listOf(".id", "service", "address", "disabled", "timeout",
                "authentication-port", "accounting-port", "src-address", "comment")
            "/user/active" -> listOf(".id", "name", "address", "via")
            else -> emptyList()
        }
        return api.print(path, props = props).map { json ->
            val row = json.toRow()
            val safe = row - "secret" - "password" - "mac-auth-password"
            if (path == NetworkServices.RADIUS)
                safe + (NetworkServices.HAS_SECRET to "unknown")
            else safe
        }
    }

    /**
     * يعيد قراءة الإعدادات ويطابق الخطة مع ما وافق عليه المشغل قبل أي كتابة.
     * كل محاولة تُكتب في السجل قبل التنفيذ ثم تُحدَّث بنتيجتها. [revertOf] العملية التي يُتراجع عنها.
     */
    suspend fun apply(config: RouterConfig, request: NetworkPlans.Request, approved: NetworkPlans.Plan,
                      title: String, version: String, routerId: String, revertOf: Long? = null): NetworkPlans.Outcome {
        var outcome = NetworkPlans.Outcome(false, "تعذر الاتصال بالراوتر؛ تحقق من الإعدادات")
        var started = false
        val entry = NetworkChangeLog.Entry(changes.nextId(), System.currentTimeMillis(), hostOf(config), version, config.username,
            title, approved.details + approved.preview() + approved.warnings.map { "⚠ $it" } + listOfNotNull(approved.critical),
            NetworkChangeLog.Status.PENDING, "قيد التنفيذ", revertOf = revertOf, router = routerId)
        changes.save(entry)
        try {
            manager.execute(config, kind = RouterOpKind.BULK) { api ->
                val now = readAll(api)
                val fresh = NetworkPlans.plan(request, now.tables, now.managementIps)
                outcome = if (now.routerId != routerId)
                    NetworkPlans.Outcome(false, "الراوتر المتصل غير الذي عُرضت معاينته؛ أعد المعاينة")
                else if (fresh.steps != approved.steps)
                    NetworkPlans.Outcome(false, fresh.errors.firstOrNull() ?: "تغيّرت إعدادات الراوتر منذ المعاينة؛ أعد المعاينة")
                else {
                    started = true
                    outcome = NetworkPlans.Outcome(false, "انقطع التنفيذ قبل اكتماله؛ راجع الإعدادات على الراوتر")
                    NetworkPlans.execute(fresh, io(api))
                }
            }
        } finally {
            // تُكتب النتيجة حتى لو أُلغيت العملية
            changes.save(entry.copy(
                status = if (outcome.ok) NetworkChangeLog.Status.OK else NetworkChangeLog.Status.FAILED,
                message = outcome.message + outcome.undoNote?.let { " · $it" }.orEmpty(),
                rollbackFailed = outcome.rollbackFailed,
                undo = if (outcome.undo.isEmpty()) NetworkChangeLog.Undo.NONE else NetworkChangeLog.Undo.AVAILABLE,
                steps = outcome.undo
            ))
            if (outcome.ok && revertOf != null) changes.markUndone(revertOf)
            // بعد أي محاولة كتابة تُبطل كل قراءات هذا الراوتر
            if (started) coordinator.invalidatePrefix("${config.host}:${config.apiPort}|")
        }
        return outcome
    }

    fun hostOf(config: RouterConfig) = "${config.host}:${config.apiPort}"

    /** عمليات لا تغيّر الإعدادات (اختبار، تفريغ الذاكرة) تُسجَّل أيضاً. */
    private fun note(config: RouterConfig, title: String, lines: List<String>, ok: Boolean, message: String) {
        changes.save(NetworkChangeLog.Entry(changes.nextId(), System.currentTimeMillis(), hostOf(config), "", config.username, title,
            lines, if (ok) NetworkChangeLog.Status.INFO else NetworkChangeLog.Status.FAILED, message))
    }

    private fun io(api: RouterApi) = object : NetworkPlans.Io {
        // هنا يُقرأ السر كما هو كي يمكن استعادته عند التراجع؛ لا يغادر هذا الاتصال
        override suspend fun print(path: String): List<Row> = api.print(path).map { it.toRow() }
        override suspend fun add(path: String, values: Map<String, String>) { api.add(path, values) }
        override suspend fun set(path: String, id: String?, values: Map<String, String>) {
            if (id == null) api.setSingle(path, values) else api.set(path, id, values)
        }
        override suspend fun remove(path: String, id: String) { api.remove(path, id) }
        override suspend fun command(path: String, values: Map<String, String>) { api.command(path, values) }
    }

    /** اختبار تشخيصي مستقل لكل خدمة. قراءة وping فقط. */
    suspend fun test(config: RouterConfig, service: NetworkServices.Service): List<String> {
        val lines = mutableListOf<String>()
        val result = manager.execute(config, kind = RouterOpKind.PROBE) { api ->
            suspend fun ping(address: String): String = try {
                val row = api.raw("/ping", mapOf("address" to address, "count" to "1")).lastOrNull()?.toRow()
                if ((row?.get("received")?.toIntOrNull() ?: 0) > 0) "يرد" else "لا يرد"
            } catch (e: CancellationException) {
                throw e
            } catch (e: RouterCommandRejected) {
                "تعذر الفحص: رفض الراوتر الأمر"
            } catch (e: UnsupportedOperationException) {
                "غير مدعوم عبر وسيلة الاتصال الحالية"
            }
            when (service) {
                NetworkServices.Service.DNS -> {
                    lines += "تحليل DNS: غير متحقق بشكل مستقل عبر واجهة الفحص الحالية"
                    lines += "الوصول الشبكي (ICMP إلى 1.1.1.1): ${ping("1.1.1.1")}"
                }
                NetworkServices.Service.NTP -> {
                    val ntp = rows(api, NetworkServices.NTP_CLIENT).firstOrNull().orEmpty()
                    val clock = rows(api, NetworkServices.CLOCK).firstOrNull().orEmpty()
                    lines += "NTP Client: " + if (ntp["enabled"] == "true") "مفعّل" else "متوقف"
                    lines += "المزامنة: " + if (NetworkServices.ntpSynced(ntp)) "تمت" else "لم تتم بعد (قد تحتاج دقيقة أو دقيقتين)"
                    listOfNotNull(ntp["active-server"], ntp["synced-server"], ntp["last-update-from"]).firstOrNull { it.isNotBlank() }
                        ?.let { lines += "الخادم المستعمل: $it" }
                    lines += "وقت الراوتر: ${clock["date"].orEmpty()} ${clock["time"].orEmpty()} · ${clock["time-zone-name"].orEmpty()}"
                    NetworkServices.ntpServers(ntp).take(3).forEach { lines += "ping $it: ${ping(it)}" }
                }
                NetworkServices.Service.RADIUS -> rows(api, NetworkServices.RADIUS).forEach { r ->
                    lines += "خادم ${r["address"]}: ping ${ping(r["address"].orEmpty())}"
                    val id = r[".id"] ?: return@forEach
                    lines += try {
                        val m = api.raw("/radius/monitor", mapOf(".id" to id, "once" to "")).firstOrNull()?.toRow().orEmpty()
                        "طلبات=${m["requests"] ?: "؟"} قبول=${m["accepts"] ?: "؟"} رفض=${m["rejects"] ?: "؟"} انتهاء مهلة=${m["timeouts"] ?: "؟"}"
                    } catch (e: RouterCommandRejected) {
                        "عدادات RADIUS غير متاحة"
                    } catch (e: UnsupportedOperationException) {
                        "عدادات RADIUS غير متاحة على هذا الاتصال"
                    }
                }
                else -> rows(api, NetworkPlans.pathOf(service)).forEach {
                    lines += "${it["name"] ?: it["service-name"]} على ${it["interface"]}: " +
                        if (it["disabled"] == "true") "معطل" else if (it["invalid"] == "true") "غير صالح" else "مفعّل"
                }
            }
            val topic = when (service) {
                NetworkServices.Service.PPPOE -> "ppp"
                NetworkServices.Service.HOTSPOT -> "hotspot"
                NetworkServices.Service.DHCP -> "dhcp"
                NetworkServices.Service.RADIUS -> "radius"
                NetworkServices.Service.DNS -> "dns"
                NetworkServices.Service.NTP -> "ntp"
            }
            try {
                val logs = api.print("/log").map { it.toRow() }.filter { topic in it["topics"].orEmpty() }.takeLast(15)
                lines += if (logs.isEmpty()) "لا سجلات حديثة لـ $topic" else "آخر السجلات:"
                logs.forEach { lines += "${it["time"].orEmpty()} ${it["message"].orEmpty()}" }
            } catch (e: RouterCommandRejected) {
                lines += "السجل غير متاح"
            }
        }
        if (result is AppResult.Error) lines += "تعذر الاتصال بالراوتر"
        else if (service == NetworkServices.Service.RADIUS) lines += "لا يختبر هذا الفحص اسم مستخدم وكلمة مرور؛ جرّب دخولاً فعلياً"
        note(config, "اختبار ${service.name}", lines, result !is AppResult.Error,
            if (result is AppResult.Error) "تعذر الاتصال" else "اكتمل الفحص")
        return lines
    }

    /** فحص خفيف: DNS غير محسوم مستقلاً؛ وICMP إلى IP ثابت يقيس الوصول فقط. */
    suspend fun health(config: RouterConfig): HealthSample {
        val result = manager.execute(config, kind = RouterOpKind.PROBE) { api ->
            val icmp = try {
                val row = api.raw("/ping", mapOf("address" to "1.1.1.1", "count" to "1")).lastOrNull()?.toRow()
                (row?.get("received")?.toIntOrNull() ?: 0) > 0
            } catch (e: CancellationException) {
                throw e
            } catch (e: RouterCommandRejected) {
                null
            } catch (e: UnsupportedOperationException) {
                null
            }
            var radiusAvailable = true
            val radius = try {
                api.print(NetworkServices.RADIUS, props = listOf(".id", "service", "address", "disabled")).map { it.toRow() }.filter { it["disabled"] != "true" }.mapNotNull { r ->
                    val id = r[".id"] ?: return@mapNotNull null
                    val m = api.raw("/radius/monitor", mapOf(".id" to id, "once" to "")).firstOrNull()?.toRow() ?: return@mapNotNull null
                    fun n(k: String) = m[k]?.toLongOrNull() ?: 0L
                    RadiusCounters(r["address"].orEmpty(), n("requests"), n("rejects"), n("timeouts"))
                }
            } catch (e: RouterCommandRejected) {
                radiusAvailable = false
                emptyList()
            } catch (e: UnsupportedOperationException) {
                radiusAvailable = false
                emptyList()
            }
            HealthSample(dnsResolves = null, radius = radius, icmpReachable = icmp, radiusAvailable = radiusAvailable)
        }
        return (result as? AppResult.Success)?.data ?: HealthSample(radiusAvailable = false)
    }

    suspend fun flushDnsCache(config: RouterConfig): Boolean {
        val ok = manager.execute(config, kind = RouterOpKind.STANDARD) { api ->
            api.command("/ip/dns/cache/flush", emptyMap<String, String>())
        } is AppResult.Success
        note(config, "تفريغ ذاكرة DNS", emptyList(), ok, if (ok) "تم" else "تعذر التفريغ")
        return ok
    }

    private fun JsonObject.toRow(): Row =
        entries.mapNotNull { (k, v) -> (v as? JsonPrimitive)?.content?.let { k to it } }.toMap()

    private companion object {
        val EXTRA = listOf("/interface", NetworkPlans.NAT, NetworkPlans.FILTER, NetworkPlans.POOL_USED, NetworkPlans.DNS_STATIC, "/user/active", NetworkPlans.HOTSPOT_USER_PROFILE, "/system/resource", "/system/routerboard", "/system/license", "/system/package")
    }
}
