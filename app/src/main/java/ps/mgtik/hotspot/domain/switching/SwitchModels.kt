package ps.mgtik.hotspot.domain.switching

typealias Row = Map<String, String>

/** حالة القدرة على هذا الجهاز تحديداً. لا تُعرض ميزة مدعومة دون قراءة ناجحة فعلية. */
enum class CapabilityStatus { SUPPORTED, UNSUPPORTED, PARTIAL, PERMISSION_REQUIRED, NOT_CONFIGURED, UNKNOWN, NOT_TESTED }

enum class Capability { PORTS, LINK_MONITOR, TRAFFIC, MAC_TABLE, BRIDGE_VLAN, STP, NEIGHBORS, SWITCH_CHIP, LOOP_PROTECT, VLAN_CONFIG, SNMP }

/** نتيجة قراءة جدول واحد؛ «فارغ» يختلف عن «غير مدعوم» وعن «بلا صلاحية». */
sealed interface TableRead {
    data class Ok(val rows: List<Row>) : TableRead
    data object Unsupported : TableRead
    data object Denied : TableRead
    /** لم يُجرَّب (مثل أوامر monitor فوق REST). */
    data object NotTried : TableRead

    val data: List<Row> get() = (this as? Ok)?.rows.orEmpty()
}

data class SwitchRaw(
    val resource: TableRead = TableRead.NotTried,
    val ethernet: TableRead = TableRead.NotTried,
    val interfaces: TableRead = TableRead.NotTried,
    val monitor: TableRead = TableRead.NotTried,
    val traffic: TableRead = TableRead.NotTried,
    val switchChip: TableRead = TableRead.NotTried,
    val bridges: TableRead = TableRead.NotTried,
    val bridgeMonitor: TableRead = TableRead.NotTried,
    val bridgePorts: TableRead = TableRead.NotTried,
    val bridgePortMonitor: TableRead = TableRead.NotTried,
    val hosts: TableRead = TableRead.NotTried,
    val vlans: TableRead = TableRead.NotTried,
    val neighbors: TableRead = TableRead.NotTried,
    val leases: TableRead = TableRead.NotTried,
    val arp: TableRead = TableRead.NotTried,
    val snmp: TableRead = TableRead.NotTried,
    val routerboard: TableRead = TableRead.NotTried
)

/** null في أي قياس = غير متاح؛ لا يُستبدل بصفر. */
data class SwitchPort(
    val name: String,
    val comment: String?,
    val disabled: Boolean,
    val linkUp: Boolean?,
    val speedMbps: Int?,
    val fullDuplex: Boolean?,
    val autoNegotiation: String?,
    val rxBps: Long?,
    val txBps: Long?,
    val rxErrors: Long?,
    val txErrors: Long?,
    val drops: Long?,
    val linkDowns: Long?,
    val bridge: String?,
    val pvid: Int?,
    val hwOffload: Boolean?,
    val poe: String?,
    val stpRole: String?,
    val loopProtectStatus: String?,
    val taggedVlans: List<Int>,
    val untaggedVlans: List<Int>,
    val macCount: Int,
    val neighbor: String?
) {
    /** أكثر من MAC أو جار معلن: غالباً جهاز وسيط خلف المنفذ لا جهاز نهائي مباشر. */
    val likelyShared: Boolean get() = macCount > 1 || neighbor != null
}

data class MacEntry(
    val mac: String,
    val vid: Int?,
    val bridge: String?,
    val port: String,
    val dynamic: Boolean,
    val ip: String?,
    val name: String?
) {
    val key: String get() = "$bridge|$vid|$mac"
}

data class VlanEntry(val id: Int, val bridge: String, val tagged: List<String>, val untagged: List<String>, val filtering: Boolean?)

data class StpBridge(
    val name: String,
    val protocol: String?,
    val vlanFiltering: Boolean,
    val isRoot: Boolean?,
    val rootBridgeId: String?,
    val rootPort: String?,
    val topologyChanges: Long?
)

data class SwitchSnapshot(
    val atMs: Long,
    val board: String?,
    val version: String?,
    val switchChips: List<String>,
    val ports: List<SwitchPort>,
    val macs: List<MacEntry>,
    val vlans: List<VlanEntry>,
    val bridges: List<StpBridge>,
    val capabilities: Map<Capability, CapabilityStatus>,
    val serial: String? = null,
    val neighbors: List<NeighborDevice> = emptyList()
)

enum class AlertCode {
    LOOP_PROTECT_TRIGGERED, LINK_FLAPPING, ERRORS_RISING, SPEED_DROPPED, LOW_SPEED,
    MAC_MOVED, MAC_NEW, ROOT_CHANGED, TOPOLOGY_CHANGED, VLAN_NO_HW_OFFLOAD
}

/** SUSPECTED = مؤشر يحتاج تحققاً؛ CONFIRMED = الراوتر نفسه أعلن الحدث. */
enum class Confidence { INFO, SUSPECTED, CONFIRMED }

data class SwitchAlert(val code: AlertCode, val confidence: Confidence, val subject: String, val detail: String = "")

enum class SwitchHealth { HEALTHY, WARNING, CRITICAL, UNKNOWN }
