package ps.mgtik.hotspot.data.switching

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonPrimitive
import ps.mgtik.hotspot.core.network.RouterApi
import ps.mgtik.hotspot.core.network.RouterConnectionManager
import ps.mgtik.hotspot.core.network.RouterOpKind
import ps.mgtik.hotspot.domain.model.RouterConfig
import ps.mgtik.hotspot.domain.switching.BridgeVlanTemplates
import ps.mgtik.hotspot.domain.switching.PortControl
import ps.mgtik.hotspot.domain.switching.Row
import javax.inject.Inject
import javax.inject.Singleton

data class BridgeVlanSnapshot(
    val rows: Map<String, List<Row>>,
    val errors: Map<String, String>
)

@Singleton
class BridgeVlanSource @Inject constructor(
    private val manager: RouterConnectionManager
) {
    private val paths = listOf(
        "/interface", "/interface/bridge", "/interface/bridge/port", "/interface/bridge/vlan",
        "/interface/vlan", "/interface/bonding", "/ip/address", "/ip/route",
        "/ip/dhcp-client", "/interface/pppoe-client", "/ip/dhcp-server", "/ip/dhcp-relay",
        "/ip/hotspot", "/interface/pppoe-server/server", "/ip/neighbor",
        "/ip/firewall/filter", "/ip/firewall/nat", "/ip/firewall/mangle", "/ip/firewall/raw",
        "/interface/list/member", "/queue/tree",
        "/user/active", "/ip/arp", "/interface/bridge/host", "/system/scheduler"
    )

    suspend fun read(config: RouterConfig) = manager.execute(config, kind = RouterOpKind.STANDARD) { api ->
        val rows = linkedMapOf<String, List<Row>>()
        val errors = linkedMapOf<String, String>()
        paths.forEach { path ->
            try {
                rows[path] = api.rows(path)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (e: Exception) {
                rows[path] = emptyList()
                errors[path] = e.message ?: "تعذرت قراءة $path"
            }
        }
        BridgeVlanSnapshot(rows, errors)
    }

    suspend fun apply(config: RouterConfig, request: BridgeVlanTemplates.Request) =
        manager.execute(config, kind = RouterOpKind.BULK) { api ->
            val guardName = request.tag
            check(api.rows(SCHEDULER).none { it["name"].orEmpty().startsWith("mgtik-vlan-") }) {
                "يوجد تغيير Bridge/VLAN بانتظار التثبيت أو التراجع"
            }
            val state = api.freshState(config.username)
            val existingPrefix = "$OWNED:${request.tag}:"
            check(listOf("/interface/bridge", "/interface/bridge/port", "/interface/bridge/vlan")
                .none { path -> api.rows(path).any { it["comment"].orEmpty().startsWith(existingPrefix) } }) {
                "معرّف العملية مستخدم في عناصر سابقة؛ أنشئ معاينة جديدة"
            }
            val plan = BridgeVlanTemplates.validate(request, state)
            val onEvent = buildString {
                append("/interface/bridge/vlan remove [find comment~\"^$OWNED:${request.tag}:\"]; ")
                append("/interface/bridge/port remove [find comment~\"^$OWNED:${request.tag}:\"]; ")
                append("/interface/bridge remove [find comment~\"^$OWNED:${request.tag}:\"]; ")
                append("/system/scheduler remove [find name=\"$guardName\"]")
            }
            api.add(SCHEDULER, mapOf(
                "name" to guardName,
                "interval" to "00:05:00",
                "on-event" to onEvent,
                "policy" to "read,write,policy,test"
            ))
            val guard = api.rows(SCHEDULER).firstOrNull { it["name"] == guardName }
            if (!guardArmed(guard)) {
                guard?.get(".id")?.let { api.remove(SCHEDULER, it) }
                error("تعذر التحقق من حارس التراجع؛ لم يبدأ إنشاء الجسر")
            }
            try {
                plan.forEachIndexed { index, item ->
                    if (index == plan.lastIndex) {
                        val bridge = api.rows("/interface/bridge").firstOrNull { it["name"] == request.bridgeName }
                            ?: error("لم يظهر الجسر بعد إنشائه")
                        api.set("/interface/bridge", bridge[".id"] ?: error("معرّف الجسر غير متاح"),
                            mapOf("vlan-filtering" to "yes"))
                    } else {
                        api.add(item.path, item.attrs)
                    }
                }
                verify(api, request)
            } catch (failure: Exception) {
                withContext(NonCancellable) { api.removeOwned(request.tag) }
                throw failure
            }
            Unit
        }

    suspend fun confirm(config: RouterConfig, request: BridgeVlanTemplates.Request) =
        manager.execute(config, kind = RouterOpKind.BULK) { api ->
            verify(api, request)
            val live = api.freshState(config.username)
            val management = PortControl.managementPath(config.username, PortControl.Tables(
                sessions = live.sessions, arp = live.arp, interfaces = live.interfaces,
                hosts = live.bridgeHosts, vlans = live.vlanInterfaces, bonds = live.bonds
            )) ?: error("تعذر إعادة إثبات مسار الإدارة؛ سيبقى التراجع التلقائي فعالاً")
            check((request.accessPorts + request.trunkPorts).none { it in management }) {
                "أصبح أحد المنافذ جزءاً من مسار الإدارة؛ لن يُلغى حارس التراجع"
            }
            val guard = api.rows(SCHEDULER).firstOrNull { it["name"] == request.tag }
                ?: error("حارس التراجع غير موجود؛ اترك التكوين دون تثبيت حتى تتأكد من حالته")
            check(guardArmed(guard)) { "حارس التراجع غير مسلح؛ لن يُثبّت التكوين" }
            val id = guard[".id"] ?: error("تعذر تحديد حارس التراجع")
            api.remove(SCHEDULER, id)
            check(api.rows(SCHEDULER).none { it["name"] == request.tag }) {
                "لم يمكن إلغاء حارس التراجع؛ سيبقى التكوين تحت حماية المؤقت"
            }
        }

    suspend fun rollback(config: RouterConfig, tag: String) =
        manager.execute(config, kind = RouterOpKind.BULK) { api ->
            require(TAG.matches(tag)) { "معرّف التراجع غير صالح" }
            api.removeOwned(tag)
            val prefix = "$OWNED:$tag:"
            val remaining = listOf("/interface/bridge/vlan", "/interface/bridge/port", "/interface/bridge")
                .any { path -> api.rows(path).any { it["comment"].orEmpty().startsWith(prefix) } } ||
                api.rows(SCHEDULER).any { it["name"] == tag }
            check(!remaining) { "لم يكتمل التراجع عن كل العناصر المملوكة للعملية" }
        }

    private suspend fun RouterApi.freshState(username: String): BridgeVlanTemplates.RouterState {
        suspend fun required(path: String) = rows(path)
        return BridgeVlanTemplates.RouterState(
            managementUsername = username,
            interfaces = required("/interface"),
            bridges = required("/interface/bridge"),
            bridgePorts = required("/interface/bridge/port"),
            addresses = required("/ip/address"),
            routes = required("/ip/route"),
            dhcpClients = required("/ip/dhcp-client"),
            pppoeClients = required("/interface/pppoe-client"),
            dhcpServers = required("/ip/dhcp-server"),
            dhcpRelays = required("/ip/dhcp-relay"),
            hotspotServers = required("/ip/hotspot"),
            pppoeServers = required("/interface/pppoe-server/server"),
            vlanInterfaces = required("/interface/vlan"),
            sessions = required("/user/active"),
            arp = required("/ip/arp"),
            bridgeHosts = required("/interface/bridge/host"),
            bonds = required("/interface/bonding"),
            neighbors = required("/ip/neighbor"),
            firewallRules = listOf("/ip/firewall/filter", "/ip/firewall/nat", "/ip/firewall/mangle", "/ip/firewall/raw")
                .flatMap { required(it) },
            interfaceListMembers = required("/interface/list/member"),
            queueTrees = required("/queue/tree")
        )
    }

    private suspend fun verify(api: RouterApi, request: BridgeVlanTemplates.Request) {
        val bridge = api.rows("/interface/bridge").firstOrNull { it["name"] == request.bridgeName }
            ?: error("لم يتم العثور على الجسر بعد التنفيذ")
        check(bridge["comment"] == "$OWNED:${request.tag}:bridge") { "تعذر إثبات ملكية الجسر؛ أُبقي حارس التراجع فعالاً" }
        check(bridge["vlan-filtering"] == "true" || bridge["vlan-filtering"] == "yes") {
            "لم يتأكد تفعيل VLAN Filtering"
        }
        val ports = api.rows("/interface/bridge/port").filter { it["bridge"] == request.bridgeName }
        check(ports.size == request.accessPorts.size + request.trunkPorts.size) {
            "توجد منافذ غير تابعة لهذه العملية على الجسر؛ أُبقي حارس التراجع فعالاً"
        }
        request.accessPorts.forEach { name ->
            check(ports.any { it["interface"] == name && it["comment"].orEmpty().startsWith("$OWNED:${request.tag}:port-") && it["pvid"] == request.vlanId.toString() &&
                it["frame-types"] == "admit-only-untagged-and-priority-tagged" &&
                (it["ingress-filtering"] == "yes" || it["ingress-filtering"] == "true") }) {
                "لم يتم التحقق من PVID للمنفذ $name"
            }
        }
        request.trunkPorts.forEach { name ->
            check(ports.any { it["interface"] == name && it["comment"].orEmpty().startsWith("$OWNED:${request.tag}:port-") && it["pvid"] == "1" &&
                it["frame-types"] == "admit-only-vlan-tagged" &&
                (it["ingress-filtering"] == "yes" || it["ingress-filtering"] == "true") }) {
                "لم يتم التحقق من منفذ trunk $name"
            }
        }
        val bridgeVlans = api.rows("/interface/bridge/vlan").filter { it["bridge"] == request.bridgeName }
        val ownedVlanComment = "$OWNED:${request.tag}:vlan"
        val foreignVlans = bridgeVlans.filter { row ->
            val dynamic = row["dynamic"] == "true" || row["dynamic"] == "yes" || row["flags"].orEmpty().contains("D")
            !dynamic && row["comment"] != ownedVlanComment
        }
        check(foreignVlans.isEmpty()) { "توجد سجلات VLAN ثابتة أخرى على الجسر؛ أُبقي حارس التراجع فعالاً" }
        val vlan = bridgeVlans.firstOrNull { it["comment"] == ownedVlanComment && it["vlan-ids"] == request.vlanId.toString() }
            ?: error("لم يظهر سجل VLAN المملوك للعملية")
        val tagged = vlan["tagged"].orEmpty().split(',').map { it.trim() }.toSet()
        val untagged = vlan["untagged"].orEmpty().split(',').map { it.trim() }.toSet()
        check(request.bridgeName in tagged && request.trunkPorts.all { it in tagged } &&
            request.accessPorts.all { it in untagged }) {
            "قراءة VLAN بعد التنفيذ لا تطابق خطة المنافذ"
        }
    }

    private suspend fun RouterApi.rows(path: String): List<Row> = print(path).map { row ->
        row.entries.mapNotNull { (key, value) ->
            (value as? JsonPrimitive)?.content?.let { key to it }
        }.toMap()
    }

    private suspend fun RouterApi.removeOwned(tag: String) {
        require(TAG.matches(tag)) { "معرّف التراجع غير صالح" }
        val prefix = "$OWNED:$tag:"
        listOf("/interface/bridge/vlan", "/interface/bridge/port", "/interface/bridge").forEach { path ->
            rows(path).filter { it["comment"].orEmpty().startsWith(prefix) }.forEach { row ->
                row[".id"]?.let { remove(path, it) }
            }
        }
        rows(SCHEDULER).filter { it["name"] == tag }.forEach { row ->
            row[".id"]?.let { remove(SCHEDULER, it) }
        }
    }

    private fun guardArmed(row: Row?): Boolean =
        row != null && !row["next-run"].isNullOrBlank() &&
            (row["run-count"] ?: "0") == "0" &&
            row["disabled"] != "true" && row["disabled"] != "yes"

    private companion object {
        const val SCHEDULER = "/system/scheduler"
        const val OWNED = "MGTIK-BRIDGE"
        val TAG = Regex("mgtik-vlan-[A-Za-z0-9_-]{8,32}")
    }
}
