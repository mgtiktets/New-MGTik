package ps.mgtik.hotspot.data.network

import ps.mgtik.hotspot.domain.network.NetworkServices
import ps.mgtik.hotspot.domain.network.SpeedTestMath
import ps.mgtik.hotspot.domain.network.SiteResult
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
import ps.mgtik.hotspot.domain.network.LanAnalyzer
import ps.mgtik.hotspot.domain.network.LanDirectory
import ps.mgtik.hotspot.domain.network.LanRaw
import ps.mgtik.hotspot.domain.network.LeaseOp
import ps.mgtik.hotspot.domain.network.LeaseRefusal
import ps.mgtik.hotspot.domain.network.flag
import ps.mgtik.hotspot.domain.network.NetRaw
import ps.mgtik.hotspot.domain.network.Row
import ps.mgtik.hotspot.domain.network.WanLink
import ps.mgtik.hotspot.domain.network.WanPlanner
import ps.mgtik.hotspot.domain.network.WanProbe
import javax.inject.Inject
import javax.inject.Singleton

/** قراءة طوبولوجيا الشبكة وفحص المزودين وتنفيذ الإجراءات فوق الاتصال المركزي الحالي. */
@Singleton
class NetworkCenterSource @Inject constructor(
    private val manager: RouterConnectionManager,
    private val coordinator: RouterReadCoordinator
) {
    private fun key(config: RouterConfig) = "${config.host}:${config.apiPort}|net"

    suspend fun read(config: RouterConfig, force: Boolean = false): AppResult<NetRaw> {
        val result = coordinator.read<NetRaw>(key(config), maxAgeMs = 5_000L, force = force, tags = setOf(ReadTag.NETWORK)) {
            manager.execute(config, kind = RouterOpKind.PROBE) { api -> readRaw(api) }
        }
        return when (result) {
            is AppResult.Success -> AppResult.Success(result.data.data)
            is AppResult.Error -> AppResult.Error(result.error)
            AppResult.Loading -> AppResult.Loading
        }
    }

    /** تقرير اكتشاف WAN للقراءة فقط. */
    suspend fun discoverWan(config: RouterConfig): AppResult<ps.mgtik.hotspot.domain.network.WanDiscovery.Report> =
        when (val r = read(config, force = true)) {
            is AppResult.Success -> AppResult.Success(ps.mgtik.hotspot.domain.network.WanDiscovery.discover(
                ps.mgtik.hotspot.domain.network.NetAnalyzer.analyze(r.data, config.host, System.currentTimeMillis())))
            is AppResult.Error -> AppResult.Error(r.error)
            AppResult.Loading -> AppResult.Loading
        }

    private suspend fun readRaw(api: RouterApi): NetRaw {
        val missing = HashSet<String>()
        suspend fun rows(path: String, query: Map<String, String> = emptyMap()): List<Row> = try {
            api.print(path, query).map { it.toRow() }
        } catch (e: RouterCommandRejected) {
            missing += path
            emptyList()
        }
        // v7 نقل قواعد التوجيه إلى /routing/rule؛ غياب أحد المسارين وحده ليس نقصاً
        var rules = rows("/ip/route/rule")
        if ("/ip/route/rule" in missing) {
            rules = rows("/routing/rule")
            if (!missing.remove("/routing/rule")) missing.remove("/ip/route/rule")
        }
        return NetRaw(
            // الواجهات إلزامية: فشلها فشل للقراءة كلها
            interfaces = api.print("/interface").map { it.toRow() },
            addresses = rows("/ip/address"),
            dhcpClients = rows("/ip/dhcp-client"),
            pppoeClients = rows("/interface/pppoe-client"),
            routes = rows("/ip/route"),
            nat = rows("/ip/firewall/nat", mapOf("action" to "masquerade")),
            mangle = rows("/ip/firewall/mangle"),
            fasttrack = rows("/ip/firewall/filter", mapOf("action" to "fasttrack-connection")),
            hotspots = rows("/ip/hotspot"),
            dhcpServers = rows("/ip/dhcp-server"),
            bridgePorts = rows("/interface/bridge/port"),
            listMembers = rows("/interface/list/member"),
            vlans = rows("/interface/vlan"),
            srcNat = rows("/ip/firewall/nat", mapOf("action" to "src-nat")),
            routeRules = rules,
            unavailable = missing
        )
    }

    /** جداول الأجهزة أثقل وأبطأ تغيّراً: تُقرأ بفاصل أطول. الجدول غير المدعوم يبقى فارغاً. */
    suspend fun readLan(config: RouterConfig): AppResult<LanRaw> =
        manager.execute(config, kind = RouterOpKind.STANDARD) { api ->
            val unavailable = linkedSetOf<String>()
            suspend fun rows(path: String): List<Row> = try {
                api.print(path).map { it.toRow() }
            } catch (e: CancellationException) {
                throw e
            } catch (e: RouterCommandRejected) {
                unavailable += path
                emptyList()
            }
            LanRaw(
                leases = rows("/ip/dhcp-server/lease"),
                arp = rows("/ip/arp"),
                bridgeHosts = rows("/interface/bridge/host"),
                neighbors = rows("/ip/neighbor"),
                pools = rows("/ip/pool"),
                poolUsed = rows("/ip/pool/used"),
                dns = rows("/ip/dns").firstOrNull().orEmpty(),
                hotspotActive = rows("/ip/hotspot/active"),
                hotspotCookies = rows("/ip/hotspot/cookie"),
                unavailableSources = unavailable
            )
        }

    /** ping بعينة واحدة لكل أمر كي لا يُحتجز الاتصال المشترك. فشل الأمر نفسه = null (غير معروف). */
    suspend fun probe(config: RouterConfig, wans: List<WanLink>): Map<String, WanProbe> {
        val result = manager.execute(config, kind = RouterOpKind.PROBE) { api ->
            wans.associate { wan ->
                val gateway = wan.gateway?.let { ping(api, it, null) }
                val table = wan.routingTable
                // بلا جدول خاص لا يُفحص الإنترنت إلا عبر صاحب المسار الافتراضي، وإلا نُسبت نتيجة مزود لآخر
                val internet = if (table == null && !wan.isActiveDefault) null else {
                    val first = ping(api, "1.1.1.1", table)
                    if (first == true) true else ping(api, "8.8.8.8", table) ?: first
                }
                wan.iface to WanProbe(gateway, internet)
            }
        }
        return (result as? AppResult.Success)?.data ?: emptyMap()
    }

    /**
     * v6 يقبل `routing-table` في ping، وكثير من إصدارات v7 لا يقبله ويستعمل `vrf`. نجرّب بهذا الترتيب، وإن رُفض
     * الاثنان فالنتيجة «غير معروف» لا «منقطع»، ولا يُفحص من الجدول الرئيسي بدلاً عنه (كان سيعطي نتيجة مزود آخر).
     */
    private suspend fun ping(api: RouterApi, address: String, table: String?): Boolean? =
        pingRow(api, address, table)?.get("received")?.toIntOrNull()?.let { it > 0 }

    /** صف رد ping واحد؛ null إن رفض الراوتر الأمر. */
    private suspend fun pingRow(api: RouterApi, address: String, table: String?): Row? {
        val selectors = if (table == null) listOf<String?>(null) else listOf("routing-table", "vrf")
        for (selector in selectors) {
            try {
                val attrs = buildMap {
                    put("address", address)
                    put("count", "1")
                    if (selector != null && table != null) put(selector, table)
                }
                return api.raw("/ping", attrs).lastOrNull()?.toRow().orEmpty()
            } catch (e: CancellationException) {
                throw e
            } catch (e: RouterCommandRejected) {
                continue
            } catch (e: UnsupportedOperationException) {
                return null
            }
        }
        return null
    }

    /** العنوان العام كما يراه IP Cloud (للمسار النشط فقط). null = الخدمة معطلة أو غير متاحة. */
    suspend fun publicAddress(config: RouterConfig): String? {
        val result = manager.execute(config, kind = RouterOpKind.STANDARD) { api ->
            try {
                api.print("/ip/cloud").firstOrNull()?.toRow()?.get("public-address").orEmpty()
            } catch (e: RouterCommandRejected) {
                ""
            }
        }
        return (result as? AppResult.Success)?.data?.takeIf { it.isNotBlank() }
    }

    /** عدّادات rx-byte لكل واجهة. */
    /** null means the counter read failed; an empty map is a successful read with no counters. */
    suspend fun rxBytes(config: RouterConfig): Map<String, Long>? {
        val result = manager.execute(config, kind = RouterOpKind.STANDARD) { api ->
            api.print("/interface").map { it.toRow() }.mapNotNull { r ->
                val name = r["name"] ?: return@mapNotNull null
                r["rx-byte"]?.toLongOrNull()?.let { name to it }
            }.toMap()
        }
        return (result as? AppResult.Success)?.data
    }

    /**
     * ثلاث عينات ping إلى موقع عبر مزود بعينه. بلا جدول توجيه خاص لا يُفحص إلا صاحب المسار الافتراضي،
     * وإلا نُسبت نتيجة مزود لآخر. sent = 0 = تعذّر الفحص.
     */
    suspend fun siteCheck(config: RouterConfig, wan: WanLink, name: String, address: String): SiteResult {
        val unknown = SiteResult(name, 0, 0, null)
        if (wan.routingTable == null && !wan.isActiveDefault) return unknown
        val result = manager.execute(config, kind = RouterOpKind.PROBE) { api ->
            val replies = ArrayList<Double?>()
            repeat(3) {
                val row = pingRow(api, address, wan.routingTable) ?: return@repeat
                val received = (row["received"]?.toIntOrNull() ?: 0) > 0
                replies += if (received) SpeedTestMath.pingMillis(row["time"] ?: row["avg-rtt"]) else null
            }
            SpeedTestMath.summarize(name, replies)
        }
        return (result as? AppResult.Success)?.data ?: unknown
    }

    suspend fun setDisabled(config: RouterConfig, path: String, id: String, disabled: Boolean): AppResult<Unit> =
        write(config) { api ->
            api.set(path, id, mapOf("disabled" to disabled))
            val now = api.print(path).map { it.toRow() }.firstOrNull { it[".id"] == id }?.get("disabled")
            check((now == "true" || now == "yes") == disabled) { "Router did not apply the change" }
        }

    /**
     * حارس استعادة مستقل داخل RouterOS: يبقى على الراوتر حتى لو أُغلقت عملية Android.
     * يتحقق كل 10 ثوانٍ، وعند بلوغ الموعد يعيد الواجهة ثم يحذف نفسه. يجب تسليحه قبل تعطيل الواجهة.
     */
    suspend fun armWanRestore(config: RouterConfig, interfaceId: String, timeoutMinutes: Int = 3): AppResult<String> {
        val name = "mgtik-wan-restore-" + java.util.UUID.randomUUID().toString().replace("-", "").take(12)
        return write(config) { api ->
            val clock = api.print("/system/clock").firstOrNull()?.toRow()
                ?: error("Router clock is unavailable; restore watchdog was not armed")
            val date = clock["date"] ?: error("Router date is unavailable")
            val time = clock["time"] ?: error("Router time is unavailable")
            val parsed = parseRouterDateTime(date, time)
            val expiry = java.util.Calendar.getInstance(java.util.TimeZone.getTimeZone("UTC"), java.util.Locale.US).apply {
                this.time = parsed
                add(java.util.Calendar.MINUTE, timeoutMinutes)
            }
            val expiryTime = java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.US).apply {
                timeZone = java.util.TimeZone.getTimeZone("UTC")
            }.format(expiry.time)
            val id = interfaceId.replace("\"", "")
            require(id.startsWith("*")) { "Unexpected RouterOS interface identifier" }
            val event = ":if (([/system clock get date] != \"$date\") || ([:totime [/system clock get time]] >= [:totime \"$expiryTime\"])) do={/interface set $id disabled=no; /system scheduler remove [find where name=\"$name\"]}"
            api.add("/system/scheduler", mapOf(
                "name" to name,
                "start-time" to "00:00:00",
                "start-date" to date,
                "interval" to "10s",
                "on-event" to event,
                "policy" to "read,write,policy,test",
                "disabled" to false
            ))
            val saved = api.print("/system/scheduler").map { it.toRow() }.firstOrNull { it["name"] == name }
            check(saved != null) { "Router did not persist the WAN restore watchdog" }
        }.let { result ->
            when (result) {
                is AppResult.Success -> AppResult.Success(name)
                is AppResult.Error -> AppResult.Error(result.error)
                AppResult.Loading -> AppResult.Loading
            }
        }
    }

    /** يحذف الحارس بعد التحقق من استعادة الواجهة؛ عند فشل الاستعادة يجب إبقاؤه فعالاً. */
    suspend fun disarmWanRestore(config: RouterConfig, name: String): AppResult<Unit> =
        write(config) { api ->
            val path = "/system/scheduler"
            val row = api.print(path).map { it.toRow() }.firstOrNull { it["name"] == name } ?: return@write
            api.remove(path, row[".id"] ?: error("Watchdog has no RouterOS id"))
            check(api.print(path).none { it.toRow()["name"] == name }) { "RouterOS restore watchdog could not be removed" }
        }

    private fun parseRouterDateTime(date: String, time: String): java.util.Date {
        val formats = listOf("MMM/dd/yyyy HH:mm:ss", "yyyy-MM-dd HH:mm:ss")
        for (pattern in formats) {
            val parsed = runCatching {
                java.text.SimpleDateFormat(pattern, java.util.Locale.US).apply {
                    isLenient = false
                    timeZone = java.util.TimeZone.getTimeZone("UTC")
                }.parse("$date $time")
            }.getOrNull()
            if (parsed != null) return parsed
        }
        error("Unsupported RouterOS clock format: $date $time")
    }

    /**
     * يضيف القواعد الجديدة أولاً ثم يحذف القديمة، فلا توجد لحظة بلا سياسة. فشل الإضافة أو التحقق يحذف ما أضيف
     * ويترك الحالة السابقة كما كانت.
     */
    suspend fun applyWanPlan(config: RouterConfig, plan: WanPlanner.Plan.Apply): AppResult<Unit> =
        write(config) { api ->
            val path = "/ip/firewall/mangle"
            suspend fun added() = api.print(path).map { it.toRow() }
                .filter { it["comment"].orEmpty().endsWith("|${plan.token}") }
            try {
                plan.add.forEach { api.add(path, it) }
                check(added().size == plan.add.size) { "Router did not add all rules" }
            } catch (e: Exception) {
                runCatching { added().forEach { api.remove(path, it.getValue(".id")) } }
                throw e
            }
            plan.removeIds.forEach { api.remove(path, it) }
        }

    /**
     * تغيير على عقود DHCP لعنوان MAC واحد، بفحص أمان على قراءة حديثة داخل الاتصال نفسه ثم تحقق.
     * يعيد سبب الرفض إن رُفض، وnull إن طُبّق. الحظر يثبّت العقد الديناميكي أولاً (ويبقى ثابتاً إن فشل الحظر).
     */
    suspend fun leaseAction(config: RouterConfig, mac: String, op: LeaseOp): AppResult<LeaseRefusal?> {
        val path = "/ip/dhcp-server/lease"
        var refusal: LeaseRefusal? = null
        val result = write(config) { api ->
            suspend fun leases() = api.print(path).map { it.toRow() }.filter { it["mac-address"].orEmpty().equals(mac, ignoreCase = true) }
            val arp = api.print("/ip/arp").map { it.toRow() }
            val management = api.print("/user/active").map { it.toRow() }
                .filter { "api" in it["via"].orEmpty() }.mapNotNull { it["address"] }.toSet()
            val managementMacs = arp.filter { it["address"] in management }.mapNotNull { it["mac-address"]?.uppercase() }.toSet()
            val neighbors = try { api.print("/ip/neighbor").map { it.toRow() } } catch (e: RouterCommandRejected) { emptyList() }
            val device = LanAnalyzer.analyze(LanRaw(leases = leases(), arp = arp, neighbors = neighbors))
                .devices.firstOrNull { it.mac == mac.uppercase() }
            refusal = if (device == null) LeaseRefusal.NO_LEASE else LanDirectory.check(device, op, management, managementMacs)
            if (refusal != null) return@write

            if (op != LeaseOp.UNBLOCK) {
                leases().filter { it.flag("dynamic") }.forEach { api.command(NetworkServices.MAKE_STATIC, mapOf(".id" to it.getValue(".id"))) }
                check(leases().none { it.flag("dynamic") }) { "Router did not make the lease static" }
            }
            if (op != LeaseOp.MAKE_STATIC) {
                val block = op == LeaseOp.BLOCK
                leases().forEach { api.set(path, it.getValue(".id"), mapOf("block-access" to block)) }
                check(leases().all { it.flag("block-access") == block }) { "Router did not apply the change" }
            }
        }
        return when (result) {
            is AppResult.Success -> AppResult.Success(refusal)
            is AppResult.Error -> AppResult.Error(result.error)
            AppResult.Loading -> AppResult.Loading
        }
    }

    /** يحذف cookies دخول Hotspot لعنوان MAC ثم يتحقق. لا يقطع جلسة قائمة؛ يُطلب الدخول في المرة التالية. */
    suspend fun removeCookies(config: RouterConfig, mac: String): AppResult<Unit> = write(config) { api ->
        val path = "/ip/hotspot/cookie"
        suspend fun mine() = api.print(path).map { it.toRow() }.filter { it["mac-address"].orEmpty().equals(mac, ignoreCase = true) }
        mine().forEach { api.remove(path, it.getValue(".id")) }
        check(mine().isEmpty()) { "Router kept the cookie" }
    }

    private suspend fun write(config: RouterConfig, block: suspend (RouterApi) -> Unit): AppResult<Unit> {
        val result = manager.execute(config, kind = RouterOpKind.STANDARD) { block(it) }
        // يُبطل كل قراءات هذا الراوتر (ومنها خدمات الشبكة) لا قراءة المركز وحدها
        coordinator.invalidatePrefix("${config.host}:${config.apiPort}|")
        return result
    }

    private fun JsonObject.toRow(): Row =
        entries.mapNotNull { (k, v) -> (v as? JsonPrimitive)?.content?.let { k to it } }.toMap()
}
