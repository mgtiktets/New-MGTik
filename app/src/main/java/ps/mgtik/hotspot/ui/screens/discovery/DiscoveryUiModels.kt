package ps.mgtik.hotspot.ui.screens.discovery

import androidx.annotation.StringRes
import ps.mgtik.hotspot.R

/**
 * Smart Network Discovery — المرحلة 1 (تصميم): نماذج عرض فقط، بلا محرك.
 * حالة الاتصال وحالة التعرف محوران مستقلان؛ والثقة مستقلة لكل حقل (الشركة/الموديل/النوع).
 */
enum class ConnState(@StringRes val label: Int) {
    ONLINE(R.string.nd_conn_online), OFFLINE(R.string.nd_conn_offline), DISAPPEARED(R.string.nd_conn_disappeared)
}

enum class IdentState(@StringRes val label: Int) {
    IDENTIFIED(R.string.nd_ident_identified),
    PARTIAL(R.string.nd_ident_partial),
    PROBABLE(R.string.nd_ident_probable),
    UNKNOWN(R.string.nd_ident_unknown),
    FAILED(R.string.nd_ident_failed),
    NEEDS_REVIEW(R.string.nd_ident_review)
}

enum class Conf(@StringRes val label: Int, val level: Int) {
    CONFIRMED(R.string.nd_conf_confirmed, 4), HIGH(R.string.nd_conf_high, 3), MEDIUM(R.string.nd_conf_medium, 2),
    LOW(R.string.nd_conf_low, 1), NONE(R.string.nd_conf_none, 0)
}

enum class Kind(@StringRes val label: Int) {
    ROUTER(R.string.nd_kind_router), ACCESS_POINT(R.string.nd_kind_ap), SWITCH(R.string.nd_kind_switch),
    REPEATER(R.string.nd_kind_repeater), CAMERA(R.string.nd_kind_camera), SMARTPHONE(R.string.nd_kind_phone),
    LAPTOP(R.string.nd_kind_laptop), COMPUTER(R.string.nd_kind_computer), PRINTER(R.string.nd_kind_printer), IOT(R.string.nd_kind_iot),
    UNKNOWN(R.string.nd_kind_unknown)
}

enum class Proto(val code: String) {
    OUI("MAC OUI"), DHCP("DHCP"), LLDP_CDP("LLDP / CDP"), SNMP("SNMP"), SSDP("SSDP / UPnP"),
    MDNS("mDNS"), HTTP("HTTP / HTTPS"), ARP("ARP"), BRIDGE_HOST("Bridge Host"), NEIGHBOR("IP Neighbor"),
    USER("User"), EXTERNAL("External lookup"), RULE("Rule"), PORTS("TCP ports")
}

enum class EvField(@StringRes val label: Int) {
    VENDOR(R.string.nd_field_vendor), HOSTNAME(R.string.nd_field_hostname), MODEL(R.string.nd_field_model),
    KIND(R.string.nd_field_kind), SERVICES(R.string.nd_field_services)
}

enum class EvStatus(@StringRes val label: Int) {
    CONFIRMED(R.string.nd_ev_confirmed), INFERRED(R.string.nd_ev_inferred),
    UNAVAILABLE(R.string.nd_ev_unavailable), CONFLICT(R.string.nd_ev_conflict)
}

/** نتيجة محاولة: التمييز بين عدم الدعم وانتهاء المهلة والحجب ورفض المصادقة مطلوب صراحةً. */
enum class Outcome(@StringRes val label: Int) {
    SUCCESS(R.string.nd_out_success), TIMEOUT(R.string.nd_out_timeout), NOT_SUPPORTED(R.string.nd_out_unsupported),
    BLOCKED(R.string.nd_out_blocked), AUTH_REJECTED(R.string.nd_out_auth), SKIPPED(R.string.nd_out_skipped), ERROR(R.string.nd_out_error)
}

/** أسباب موثّقة (للتفسير ولماذا تعذّر التعرف) — كل سبب نص مترجم لا نص حر. */
enum class Reason(@StringRes val label: Int) {
    VENDOR_REGISTERED(R.string.nd_why_vendor), HTTP_FAMILY(R.string.nd_why_http_family),
    SERVICES_MATCH_AP(R.string.nd_why_services_ap), DHCP_NETWORK_GEAR(R.string.nd_why_dhcp),
    NO_HOSTNAME(R.string.nd_why_no_hostname), RANDOM_MAC(R.string.nd_why_random_mac),
    NO_DIRECT_MODEL(R.string.nd_why_no_model), SNMP_SILENT(R.string.nd_why_snmp_silent),
    SSDP_SILENT(R.string.nd_why_ssdp_silent), HTTP_LOGIN_ONLY(R.string.nd_why_http_login),
    VENDOR_ONLY(R.string.nd_why_vendor_only), CONFLICT_VENDOR_FP(R.string.nd_why_conflict),
    MDNS_MATCH_PHONE(R.string.nd_why_mdns_phone), LLDP_DIRECT(R.string.nd_why_lldp),
    ALL_FAILED(R.string.nd_why_all_failed), MDNS_SILENT(R.string.nd_why_mdns_silent), HTTP_CLOSED(R.string.nd_why_http_closed)
}

enum class NextStep(@StringRes val label: Int) {
    PROVIDE_SNMP(R.string.nd_next_snmp), OPEN_ADMIN(R.string.nd_next_admin), RETRY_LATER(R.string.nd_next_retry),
    MANUAL_CLASSIFY(R.string.nd_next_manual), REVIEW_CONFLICT(R.string.nd_next_conflict), NONE(R.string.nd_next_none)
}

enum class MacKind(@StringRes val label: Int) {
    GLOBAL(R.string.nd_mac_global), LOCAL_RANDOM(R.string.nd_mac_random)
}

enum class HistoryKind(@StringRes val label: Int) {
    FIRST_SEEN(R.string.nd_hist_first), IP_CHANGED(R.string.nd_hist_ip), IDENTITY_CHANGED(R.string.nd_hist_identity),
    MAC_CHANGED(R.string.nd_hist_mac), DISAPPEARED(R.string.nd_hist_gone), EXTERNAL_EVENT(R.string.nd_hist_external)
}

data class Evidence(val proto: Proto, val field: EvField, val value: String?, val status: EvStatus, val ageMin: Int?)

data class ProbeAttempt(val proto: Proto, val outcome: Outcome, val detail: String?, val ageMin: Int)

data class HistoryEvent(val kind: HistoryKind, val from: String?, val to: String?, val ageMin: Int)

/** هوية مقترحة بانتظار تأكيد المستخدم أو رفضه (لا يُطبَّق شيء تلقائياً). */
data class Suggestion(val kind: Kind, val vendor: String?, val model: String?, val sourceKind: String? = null)

data class DeviceUi(
    val id: String,
    val name: String?,
    val ip: String?,
    val mac: String?,
    val macKind: MacKind,
    val hostname: String?,
    val iface: String,
    val vendorRegistered: String?,
    val vendorActual: String?,
    val model: String?,
    val kind: Kind,
    val vendorConf: Conf,
    val modelConf: Conf,
    val kindConf: Conf,
    val conn: ConnState,
    val ident: IdentState,
    val firstSeenMin: Int,
    val lastSeenMin: Int,
    val isNew: Boolean = false,
    val reasons: List<Reason> = emptyList(),
    val missing: List<Reason> = emptyList(),
    val next: NextStep = NextStep.NONE,
    val evidence: List<Evidence> = emptyList(),
    val attempts: List<ProbeAttempt> = emptyList(),
    val history: List<HistoryEvent> = emptyList(),
    val suggestion: Suggestion? = null,
    /** الأب في الطوبولوجيا، ويُعرض خطٌّ فقط إذا وُجد [linkSource] (دليل فعلي). */
    val parentId: String? = null,
    val linkSource: Proto? = null,
    val manageable: Boolean = false,
    val note: String? = null,
    val remoteInterface: String? = null,
    val attachmentPort: String? = null,
    val attachmentSource: Proto? = null,
    val linkDetail: String? = null,
    val linkAgeMin: Int? = null,
    val topologyEvidence: List<TopologyEvidenceUi> = emptyList(),
    val vendorConfidenceScore: Double = 0.0,
    val modelConfidenceScore: Double = 0.0,
    val kindConfidenceScore: Double = 0.0
) {
    val displayName: String get() = name ?: hostname ?: model ?: ip ?: mac ?: id
    /** أعلى ثقة بين الحقول: للعرض المختصر فقط، لا تُستعمل لتأكيد حقل آخر. */
    val overallConf: Conf get() = listOf(vendorConf, modelConf, kindConf).maxByOrNull { it.level } ?: Conf.NONE
}

/** علاقة طوبولوجيا مبنية على دليل من الراوتر، مع درجة ثقتها وشرحها. */
data class TopologyEvidenceUi(
    val layer: String,
    val source: Proto,
    val confidence: Double,
    val localPort: String?,
    val remotePort: String?,
    val explanation: String
)

enum class VendorVerify(@StringRes val label: Int) {
    VERIFIED(R.string.nd_vv_verified), CACHED_EXTERNAL(R.string.nd_vv_external), UNVERIFIED(R.string.nd_vv_unverified),
    NOT_ALLOCATED(R.string.nd_vv_not_allocated)
}

data class VendorRecord(
    val mac: String,
    val oui: String,
    val block: String,
    val registeredName: String?,
    val actualMaker: String?,
    val source: String,
    val updated: String,
    val verify: VendorVerify,
    val macKind: MacKind
) {
    val differs: Boolean get() = actualMaker != null && registeredName != null && !actualMaker.equals(registeredName, true)
}

enum class PhaseState { PENDING, RUNNING, DONE, WARNING }

enum class DiscoveryPhase(@StringRes val label: Int) {
    COLLECT(R.string.nd_phase_collect), DIRECT(R.string.nd_phase_direct), VENDOR(R.string.nd_phase_vendor),
    FINGERPRINT(R.string.nd_phase_fp), REVIEW(R.string.nd_phase_review), STORE(R.string.nd_phase_store)
}

enum class DiscoveryMode(@StringRes val label: Int, @StringRes val hint: Int) {
    FULL(R.string.nd_mode_full, R.string.nd_mode_full_hint),
    RANGE(R.string.nd_mode_range, R.string.nd_mode_range_hint),
    INTERFACE(R.string.nd_mode_iface, R.string.nd_mode_iface_hint),
    UNKNOWN_ONLY(R.string.nd_mode_unknown, R.string.nd_mode_unknown_hint),
    REFRESH(R.string.nd_mode_refresh, R.string.nd_mode_refresh_hint)
}

/** حالات الشاشة الشاملة (للمعاينة التصميمية قبل وجود المحرك). */

enum class ActiveScanStatus { IDLE, RUNNING, COMPLETED, FAILED, CANCELLED }

data class ActiveScanHostUi(
    val address: String,
    val macAddress: String?,
    val responseTime: String?,
    val dnsName: String?,
    val snmpName: String?,
    val netbiosName: String?
)

data class ActiveScanUi(
    val status: ActiveScanStatus = ActiveScanStatus.IDLE,
    val cidr: String = "",
    val hosts: List<ActiveScanHostUi> = emptyList(),
    val message: String? = null
)

enum class ScreenState(@StringRes val label: Int) {
    READY(R.string.nd_state_ready), LOADING(R.string.nd_state_loading), EMPTY(R.string.nd_state_empty),
    ERROR(R.string.nd_state_error), OFFLINE(R.string.nd_state_offline), PARTIAL(R.string.nd_state_partial)
}

enum class QuickFilter(@StringRes val label: Int) {
    ALL(R.string.nd_f_all), UNKNOWN(R.string.nd_f_unknown), NEW(R.string.nd_f_new), ACCESS_POINTS(R.string.nd_f_ap),
    DISAPPEARED(R.string.nd_f_gone), NO_HOSTNAME(R.string.nd_f_no_host), VENDOR_NO_MODEL(R.string.nd_f_vendor_no_model),
    REVIEW(R.string.nd_f_review), SMARTPHONES(R.string.nd_f_smartphones), COMPUTERS(R.string.nd_f_computers), CAMERAS(R.string.nd_f_cameras), LAPTOPS(R.string.nd_f_laptops), KNOWN_VENDORS(R.string.nd_f_known_vendors), UNKNOWN_VENDORS(R.string.nd_f_unknown_vendors)
}

enum class ViewMode(@StringRes val label: Int) {
    LIST(R.string.nd_view_list), CARDS(R.string.nd_view_cards), BY_KIND(R.string.nd_view_kind),
    BY_VENDOR(R.string.nd_view_vendor), BY_IDENT(R.string.nd_view_ident)
}

fun applyQuickFilter(list: List<DeviceUi>, f: QuickFilter): List<DeviceUi> = when (f) {
    QuickFilter.ALL -> list
    QuickFilter.UNKNOWN -> list.filter { it.ident == IdentState.UNKNOWN || it.ident == IdentState.FAILED }
    QuickFilter.NEW -> list.filter { it.isNew }
    QuickFilter.ACCESS_POINTS -> list.filter { it.kind == Kind.ACCESS_POINT }
    QuickFilter.DISAPPEARED -> list.filter { it.conn == ConnState.DISAPPEARED }
    QuickFilter.NO_HOSTNAME -> list.filter { it.hostname.isNullOrBlank() }
    QuickFilter.VENDOR_NO_MODEL -> list.filter { it.vendorConf.level >= Conf.HIGH.level && it.model == null }
    QuickFilter.REVIEW -> list.filter { it.ident == IdentState.NEEDS_REVIEW }
    QuickFilter.SMARTPHONES -> list.filter { it.kind == Kind.SMARTPHONE }
    QuickFilter.COMPUTERS -> list.filter { it.kind == Kind.COMPUTER || it.kind == Kind.LAPTOP }
    QuickFilter.CAMERAS -> list.filter { it.kind == Kind.CAMERA }
    QuickFilter.LAPTOPS -> list.filter { it.kind == Kind.LAPTOP }
    QuickFilter.KNOWN_VENDORS -> list.filter { !it.vendorActual.isNullOrBlank() || !it.vendorRegistered.isNullOrBlank() }
    QuickFilter.UNKNOWN_VENDORS -> list.filter { it.vendorActual.isNullOrBlank() && it.vendorRegistered.isNullOrBlank() }
}

/** بحث موحّد: IP/MAC/اسم/شركة/موديل + تسميات النوع والحالتين (تُمرَّر مترجمة من الواجهة). */
fun matchesQuery(d: DeviceUi, q: String, labels: (DeviceUi) -> List<String>): Boolean {
    val s = q.trim()
    if (s.isEmpty()) return true
    val hay = listOf(d.ip, d.mac, d.name, d.hostname, d.vendorActual, d.vendorRegistered, d.model).filterNotNull() + labels(d)
    return hay.any { it.contains(s, ignoreCase = true) }
}
