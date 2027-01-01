package ps.mgtik.hotspot.domain.network

typealias Row = Map<String, String>

fun Row.flag(key: String) = this[key] == "true" || this[key] == "yes"
fun Row.num(key: String): Long = this[key]?.toLongOrNull() ?: 0L
fun Row.text(key: String): String = this[key].orEmpty()

/** صفوف RouterOS الخام لقراءة واحدة. [unavailable] = مسارات رفضها الراوتر أو فشلت قراءتها (لا تُعامل كفارغة بصمت). */
data class NetRaw(
    val interfaces: List<Row> = emptyList(),
    val addresses: List<Row> = emptyList(),
    val dhcpClients: List<Row> = emptyList(),
    val pppoeClients: List<Row> = emptyList(),
    val routes: List<Row> = emptyList(),
    val nat: List<Row> = emptyList(),
    val mangle: List<Row> = emptyList(),
    val fasttrack: List<Row> = emptyList(),
    val hotspots: List<Row> = emptyList(),
    val dhcpServers: List<Row> = emptyList(),
    val bridgePorts: List<Row> = emptyList(),
    val listMembers: List<Row> = emptyList(),
    val vlans: List<Row> = emptyList(),
    val srcNat: List<Row> = emptyList(),
    val routeRules: List<Row> = emptyList(),
    val unavailable: Set<String> = emptySet()
)

enum class IfRole { WAN, WAN_CARRIER, LAN, LAN_PORT, UNKNOWN }

enum class Evidence { MANUAL, DHCP_CLIENT, PPPOE_CLIENT, PPPOE_UNDERLAY, DEFAULT_ROUTE, MASQUERADE, LIST_WAN, HOTSPOT, DHCP_SERVER, BRIDGE, BRIDGE_PORT, LIST_LAN }

data class HotspotServer(val id: String, val name: String, val iface: String, val disabled: Boolean)

data class NetInterface(
    val id: String,
    val name: String,
    val type: String,
    val running: Boolean,
    val disabled: Boolean,
    val role: IfRole,
    val evidence: List<Evidence>,
    val rxBytes: Long,
    val txBytes: Long,
    val errors: Long,
    val drops: Long,
    val linkDowns: Long,
    val bridge: String? = null,
    val address: String? = null,
    val hotspots: List<HotspotServer> = emptyList()
)

/** طريق إنترنت لمزود: البوابة وجدول التوجيه الخاص به (إن وُجد) وهل يحمل المسار الافتراضي الفعّال. */
data class WanLink(val iface: String, val gateway: String?, val routingTable: String?, val isActiveDefault: Boolean)

data class NetSnapshot(
    val atMs: Long,
    val interfaces: List<NetInterface>,
    val wans: List<WanLink>,
    val managementInterfaces: Set<String>,
    val raw: NetRaw
)
