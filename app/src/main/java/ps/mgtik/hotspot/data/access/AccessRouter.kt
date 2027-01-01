package ps.mgtik.hotspot.data.access

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import ps.mgtik.hotspot.core.network.RouterApi
import ps.mgtik.hotspot.core.network.RouterConnectionManager
import ps.mgtik.hotspot.core.network.RouterOpKind
import ps.mgtik.hotspot.core.result.ApiError
import ps.mgtik.hotspot.core.result.AppResult
import ps.mgtik.hotspot.domain.access.*
import ps.mgtik.hotspot.domain.network.LanAnalyzer
import ps.mgtik.hotspot.domain.network.LanRaw
import ps.mgtik.hotspot.domain.network.Row
import ps.mgtik.hotspot.domain.repository.ISettingsRepository
import javax.inject.Inject
import javax.inject.Singleton

data class SeenDevice(
    val mac: String,
    val ip: String?,
    val name: String?,
    val port: String?,
    val online: Boolean,
    val sources: List<String>,
    val username: String?,
    val userManager: Boolean
)

data class AccessScan(val devices: List<SeenDevice>, val blocks: List<ActiveBlock>, val routerNow: Long)

/** [refusal] != null = لم يُكتب شيء. */
data class BlockOutcome(val target: BlockTarget, val refusal: BlockRefusal?, val expires: Long)

/** فوق [RouterConnectionManager] الحالي. لم يُختبر على راوتر بعد. */
@Singleton
class AccessRouter @Inject constructor(
    private val connections: RouterConnectionManager,
    private val settingsRepository: ISettingsRepository
) {
    private suspend fun <T> onRouter(block: suspend (RouterApi) -> T): AppResult<T> {
        val config = settingsRepository.getRouterConfig().first()
        if (config.host.isBlank()) return AppResult.Error(ApiError.routerNotConfigured())
        return connections.execute(config, kind = RouterOpKind.BULK, block = block)
    }

    suspend fun scan(): AppResult<AccessScan> = onRouter { api ->
        val leases = api.rows("/ip/dhcp-server/lease")
        val arp = api.rows("/ip/arp")
        val bridge = api.optional("/interface/bridge/host")
        val hosts = api.optional("/ip/hotspot/host")
        val active = api.optional("/ip/hotspot/active")
        val wan = (api.optional("/ip/dhcp-client") + api.optional("/interface/pppoe-client"))
            .mapNotNull { it["interface"] }.toSet()
        val lan = LanAnalyzer.analyze(
            LanRaw(leases = leases, arp = arp, bridgeHosts = bridge, neighbors = api.optional("/ip/neighbor"),
                hotspotActive = active, wanInterfaces = wan)
        ).devices.associateBy { it.mac }
        fun byMac(rows: List<Row>) = rows.filter { !it["mac-address"].isNullOrBlank() }.associateBy { it.getValue("mac-address").uppercase() }
        val inLease = byMac(leases)
        val inArp = byMac(arp)
        val inBridge = byMac(bridge)
        val inHost = byMac(hosts)
        val inActive = byMac(active)
        val devices = (lan.keys + inHost.keys + inActive.keys).map { mac ->
            val d = lan[mac]
            val session = inActive[mac]
            SeenDevice(
                mac = mac,
                ip = d?.ip ?: session?.get("address") ?: inHost[mac]?.get("address"),
                name = d?.name,
                port = d?.port,
                online = d?.online == true || mac in inHost || session != null,
                sources = buildList {
                    if (mac in inLease) add("DHCP")
                    if (mac in inArp) add("ARP")
                    if (mac in inBridge) add("Bridge")
                    if (mac in inHost) add("Hotspot Host")
                },
                username = session?.get("user"),
                userManager = session?.get("radius") == "true"
            )
        }
        val blocks = AccessRules.PATHS.flatMap { api.optional(it) }
            .mapNotNull { AccessRules.parse(it["comment"].orEmpty()) }.distinct()
        AccessScan(devices, blocks, now(api, 0))
    }

    /** يحظر عدة أجهزة؛ كل جهاز مستقل، والمرفوض لا يوقف البقية. */
    suspend fun block(
        targets: List<BlockTarget>, type: BlockType, services: List<String>, minutes: Long, until: Long?,
        /** يُستدعى فور تثبيت كل جهاز، فلا يضيع سجله إن فشل الذي بعده. */
        onApplied: suspend (BlockOutcome) -> Unit = {}
    ): AppResult<List<BlockOutcome>> = onRouter { api ->
        val protection = protection(api)
        val expires = until ?: if (minutes <= 0) 0L else now(api, minutes)
        require(until == null || until > now(api, 0)) { "End date is in the past" }
        val ipv6 = supportsIpv6(api)
        ensureExpiryJob(api, ipv6)
        targets.map { requested ->
            // العنوان وحده يُحوَّل إلى MAC إن عرفه الراوتر
            val mac = requested.mac ?: requested.ip?.let { ip ->
                (api.rows("/ip/arp") + api.rows("/ip/dhcp-server/lease")).firstOrNull { it["address"] == ip }?.get("mac-address")?.uppercase()
            }
            val target = BlockTarget(mac, requested.ip)
            val refusal = AccessRules.check(target, type, services, protection)
            if (refusal == null) {
                apply(api, target, AccessRules.rules(target, type, services, expires, ipv6))
                onApplied(BlockOutcome(target, null, expires))
                if (type != BlockType.SERVICES) cut(api, target)
            }
            BlockOutcome(target, refusal, expires)
        }
    }

    suspend fun unblock(key: String): AppResult<Unit> = onRouter { api ->
        AccessRules.PATHS.forEach { path -> mine(api, path, key).forEach { api.remove(path, it) } }
        check(AccessRules.PATHS.all { mine(api, it, key).isEmpty() }) { "Router kept some rules" }
    }

    /** الجديد أولاً ثم حذف القديم؛ أي فشل يحذف ما أضيف ويبقي الحظر السابق. */
    private suspend fun apply(api: RouterApi, target: BlockTarget, rules: List<RouterRule>) {
        val before = AccessRules.PATHS.associateWith { mine(api, it, target.key) }
        try {
            if (rules.any { it.path == AccessRules.FILTER && "dst-address-list" in it.attrs })
                ensureLocalList(api, "/ip/firewall/address-list", AccessRules.LOCAL_NETWORKS)
            if (rules.any { it.path == AccessRules.FILTER6 && "dst-address-list" in it.attrs })
                ensureLocalList(api, "/ipv6/firewall/address-list", AccessRules.LOCAL_NETWORKS6)
            rules.forEach { rule ->
                val first = api.rows(rule.path).firstOrNull { it["dynamic"] != "true" }?.get(".id")
                api.add(rule.path, if (first == null) rule.attrs else rule.attrs + ("place-before" to first))
            }
            val added = AccessRules.PATHS.sumOf { mine(api, it, target.key).size - before.getValue(it).size }
            check(added == rules.size) { "Router did not add all rules" }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            runCatching {
                AccessRules.PATHS.forEach { path -> (mine(api, path, target.key) - before.getValue(path).toSet()).forEach { api.remove(path, it) } }
            }
            throw e
        }
        before.forEach { (path, ids) -> ids.forEach { api.remove(path, it) } }
    }

    private suspend fun mine(api: RouterApi, path: String, key: String): List<String> =
        api.optional(path).filter { AccessRules.parse(it["comment"].orEmpty())?.key == key }.mapNotNull { it[".id"] }

    private suspend fun supportsIpv6(api: RouterApi): Boolean = try {
        api.print(AccessRules.FILTER6)
        true
    } catch (e: ps.mgtik.hotspot.core.network.RouterCommandRejected) {
        false
    }

    private suspend fun ensureLocalList(api: RouterApi, path: String, networks: List<String>) {
        val present = api.rows(path).filter { it["list"] == AccessRules.LOCAL_LIST }.mapNotNull { it["address"] }.toSet()
        (networks - present).forEach {
            api.add(path, mapOf("list" to AccessRules.LOCAL_LIST, "address" to it, "comment" to "MGTIK_LOCALNET"))
        }
    }

    private suspend fun ensureExpiryJob(api: RouterApi, ipv6: Boolean) {
        val name = AccessRules.EXPIRY_NAME
        val script = api.rows("/system/script").firstOrNull { it["name"] == name }
        if (script == null) api.add("/system/script", mapOf("name" to name, "policy" to "read,write", "source" to AccessRules.expiryScript(ipv6)))
        else api.set("/system/script", script.getValue(".id"), mapOf("source" to AccessRules.expiryScript(ipv6)))
        if (api.rows("/system/scheduler").none { it["name"] == name }) api.add("/system/scheduler",
            mapOf("name" to name, "interval" to "1m", "policy" to "read,write", "on-event" to "/system script run $name"))
    }

    /** يقطع القائم: الحزم المسرّعة والجلسات لا تتوقف بمجرد إضافة القاعدة. */
    private suspend fun cut(api: RouterApi, target: BlockTarget) {
        listOf("/ip/hotspot/active", "/ip/hotspot/host").forEach { path ->
            api.optional(path).filter { target.mac != null && it["mac-address"].orEmpty().uppercase() == target.mac }
                .forEach { row -> api.optionally { api.remove(path, row.getValue(".id")) } }
        }
        val ip = target.ip ?: return
        val path = "/ip/firewall/connection"
        api.optional(path).filter { it["src-address"].orEmpty().substringBefore(':') == ip }
            .forEach { row -> api.optionally { api.remove(path, row.getValue(".id")) } }
    }

    private suspend fun protection(api: RouterApi): Protected {
        val arp = api.rows("/ip/arp")
        val operatorIps = api.rows("/user/active").mapNotNull { it["address"] }.toSet()
        val gateways = api.rows("/ip/route").filter { it["dst-address"] == "0.0.0.0/0" }.mapNotNull { it["gateway"] }.toSet()
        return Protected(
            routerMacs = api.rows("/interface").mapNotNull { it["mac-address"]?.uppercase() }.toSet(),
            routerIps = api.rows("/ip/address").mapNotNull { it["address"]?.substringBefore('/') }.toSet(),
            operatorIps = operatorIps,
            operatorMacs = arp.filter { it["address"] in operatorIps }.mapNotNull { it["mac-address"]?.uppercase() }.toSet(),
            infrastructureMacs = (api.optional("/ip/neighbor") + arp.filter { it["address"] in gateways })
                .mapNotNull { it["mac-address"]?.uppercase() }.toSet()
        )
    }

    private suspend fun now(api: RouterApi, addMinutes: Long): Long {
        val clock = api.rows("/system/clock").first()
        return checkNotNull(AccessRules.expiry(clock.getValue("date"), clock.getValue("time"), addMinutes)) { "Unreadable router clock" }
    }

    private suspend fun RouterApi.rows(path: String): List<Row> = print(path).map { it.toRow() }

    /** قوائم قد لا توجد (بلا Hotspot أو Bridge). */
    private suspend fun RouterApi.optional(path: String): List<Row> = try {
        rows(path)
    } catch (e: CancellationException) {
        throw e
    } catch (e: ps.mgtik.hotspot.core.network.RouterCommandRejected) {
        emptyList()
    }

    /** صف اختفى بين القراءة والحذف. */
    private suspend fun RouterApi.optionally(block: suspend () -> Unit) {
        try {
            block()
        } catch (e: ps.mgtik.hotspot.core.network.RouterCommandRejected) {
            // لا شيء
        }
    }

    private fun JsonObject.toRow(): Row =
        entries.mapNotNull { (k, v) -> (v as? JsonPrimitive)?.content?.let { k to it } }.toMap()
}
