package ps.mgtik.hotspot.domain.governance.config

/** ORDERED: ترتيب القواعد له معنى. SINGLETON: قائمة إعدادات بصف واحد. */
enum class SectionKind { KEYED, ORDERED, SINGLETON }

/** أقسام الإصدار الأول؛ مساراتها مشتركة بين v6 وv7. User Manager وWi-Fi مؤجلان لاختلاف مساراتهما. */
enum class SectionId(
    val path: String,
    val kind: SectionKind,
    val keyFields: List<String> = emptyList(),
    val volatileFields: Set<String> = emptySet()
) {
    IDENTITY("/system/identity", SectionKind.SINGLETON),
    INTERFACES("/interface", SectionKind.KEYED, listOf("name"), setOf("running", "slave", "actual-mtu", "link-downs", "last-link-down-time", "last-link-up-time", "rx-byte", "tx-byte", "rx-packet", "tx-packet", "rx-drop", "tx-drop", "rx-error", "tx-error", "tx-queue-drop")),
    VLAN("/interface/vlan", SectionKind.KEYED, listOf("name"), setOf("running")),
    BRIDGE("/interface/bridge", SectionKind.KEYED, listOf("name"), setOf("running", "actual-mtu")),
    BRIDGE_PORT("/interface/bridge/port", SectionKind.KEYED, listOf("interface"), setOf("status", "role", "port-number", "root-path-cost", "designated-bridge", "designated-cost", "designated-port-count", "forwarding", "learning", "inactive")),
    BRIDGE_VLAN("/interface/bridge/vlan", SectionKind.KEYED, listOf("bridge", "vlan-ids"), setOf("current-tagged", "current-untagged")),
    IP_ADDRESS("/ip/address", SectionKind.KEYED, listOf("address", "interface"), setOf("actual-interface", "invalid")),
    ROUTES("/ip/route", SectionKind.KEYED, listOf("dst-address", "gateway", "routing-mark", "routing-table"), setOf("active", "gateway-status", "immediate-gw", "inactive")),
    DNS("/ip/dns", SectionKind.SINGLETON, volatileFields = setOf("cache-used", "dynamic-servers")),
    IP_POOL("/ip/pool", SectionKind.KEYED, listOf("name")),
    DHCP_SERVER("/ip/dhcp-server", SectionKind.KEYED, listOf("name"), setOf("invalid")),
    DHCP_LEASE("/ip/dhcp-server/lease", SectionKind.KEYED, listOf("mac-address", "server"), setOf("status", "expires-after", "last-seen", "active-address", "active-mac-address", "active-client-id", "active-server", "host-name", "blocked")),
    FIREWALL_FILTER("/ip/firewall/filter", SectionKind.ORDERED, listOf("chain"), setOf("bytes", "packets", "invalid")),
    NAT("/ip/firewall/nat", SectionKind.ORDERED, listOf("chain"), setOf("bytes", "packets", "invalid")),
    MANGLE("/ip/firewall/mangle", SectionKind.ORDERED, listOf("chain"), setOf("bytes", "packets", "invalid")),
    QUEUES("/queue/simple", SectionKind.KEYED, listOf("name"), setOf("bytes", "packets", "rate", "packet-rate", "queued-bytes", "queued-packets", "dropped", "total-bytes", "invalid")),
    HOTSPOT("/ip/hotspot", SectionKind.KEYED, listOf("name"), setOf("invalid")),
    HOTSPOT_PROFILE("/ip/hotspot/profile", SectionKind.KEYED, listOf("name")),
    SERVICES("/ip/service", SectionKind.KEYED, listOf("name"), setOf("invalid")),
    USERS("/user", SectionKind.KEYED, listOf("name"), setOf("last-logged-in")),
    USER_GROUPS("/user/group", SectionKind.KEYED, listOf("name")),
    PPP_SECRETS("/ppp/secret", SectionKind.KEYED, listOf("name"), setOf("last-logged-out", "last-caller-id", "last-disconnect-reason")),
    RADIUS("/radius", SectionKind.KEYED, listOf("address", "service")),
    CERTIFICATES("/certificate", SectionKind.KEYED, listOf("name"), setOf("expires-after")),
    SCRIPTS("/system/script", SectionKind.KEYED, listOf("name"), setOf("run-count", "last-started", "invalid")),
    SCHEDULER("/system/scheduler", SectionKind.KEYED, listOf("name"), setOf("run-count", "next-run")),
    LOGGING("/system/logging", SectionKind.KEYED, listOf("topics", "action"), setOf("invalid"))
}

data class ConfigItem(
    val key: String,
    /** قيم موحّدة للمقارنة. */
    val fields: Map<String, String>,
    /** القيم كما وردت (الأسرار مستبدلة ببصمة) لتفسير النتيجة. */
    val original: Map<String, String>,
    val ambiguous: Boolean = false
)

enum class SectionStatus { CAPTURED, UNSUPPORTED, FAILED }

data class ConfigSection(
    val id: SectionId,
    val status: SectionStatus,
    val items: List<ConfigItem> = emptyList(),
    val error: String? = null
)

enum class CaptureReason { MANUAL, SCHEDULED, PRE_CHANGE, POST_CHANGE, EXTERNAL_CHANGE }
enum class Completeness { COMPLETE, PARTIAL }

data class ConfigSnapshot(
    val routerId: String,
    val rosVersion: String,
    val takenAtMs: Long,
    val reason: CaptureReason,
    val requested: Set<SectionId>,
    val sections: Map<SectionId, ConfigSection>
) {
    /** القسم غير المدعوم ليس نقصاً؛ الفاشل أو الغائب نقص. */
    val completeness: Completeness
        get() = if (requested.all { sections[it]?.status.let { s -> s == SectionStatus.CAPTURED || s == SectionStatus.UNSUPPORTED } }) Completeness.COMPLETE else Completeness.PARTIAL
}
