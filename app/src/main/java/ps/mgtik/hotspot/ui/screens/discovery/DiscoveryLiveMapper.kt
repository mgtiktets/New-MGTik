package ps.mgtik.hotspot.ui.screens.discovery

import ps.mgtik.hotspot.data.local.entity.NetDeviceEntity
import ps.mgtik.hotspot.data.local.entity.NetEvidenceEntity
import ps.mgtik.hotspot.data.local.entity.NetEventEntity
import ps.mgtik.hotspot.data.local.entity.NetPresenceEntity
import ps.mgtik.hotspot.discovery.core.MacClass
import ps.mgtik.hotspot.discovery.id.ConfidenceEngine
import ps.mgtik.hotspot.discovery.id.DeviceKind
import ps.mgtik.hotspot.discovery.id.EvSource
import ps.mgtik.hotspot.discovery.id.Explainer
import ps.mgtik.hotspot.discovery.id.Fact
import ps.mgtik.hotspot.discovery.id.FactStatus
import ps.mgtik.hotspot.discovery.id.Level
import ps.mgtik.hotspot.discovery.id.Missing
import ps.mgtik.hotspot.discovery.id.ProbeResult
import ps.mgtik.hotspot.discovery.id.Step
import ps.mgtik.hotspot.discovery.monitor.PresenceState
import ps.mgtik.hotspot.discovery.id.Field as CoreField
import ps.mgtik.hotspot.discovery.id.Outcome as CoreOutcome

/**
 * يحوّل ما حفظه المحرك في Room (هوية + أدلة + محاولات + حضور) إلى نماذج العرض. لا بيانات مختلَقة:
 *  - الأدلة والمحاولات تُقرأ كما حُفظت؛ «ما لم يُعرف ولماذا» يُعاد حسابه من المحاولات المحفوظة بالمُفسِّر نفسه.
 *  - علاقات الطوبولوجيا **بدليل فقط**: جهاز شوهد على منفذ في Bridge Host (أو أعلن عنه Neighbor) يرتبط بالراوتر عبر ذلك المنفذ؛ غير ذلك بلا علاقة.
 */
object DiscoveryLiveMapper {
    const val ROUTER_ID = "__router__"
    private const val ATTEMPT = "ATTEMPT"

    private fun conf(l: String?) = when (runCatching { Level.valueOf(l ?: "") }.getOrDefault(Level.UNKNOWN)) {
        Level.CONFIRMED -> Conf.CONFIRMED; Level.HIGH -> Conf.HIGH; Level.MEDIUM -> Conf.MEDIUM; Level.LOW -> Conf.LOW; Level.UNKNOWN -> Conf.NONE
    }

    private fun kind(s: String?) = when (runCatching { DeviceKind.valueOf(s ?: "") }.getOrNull()) {
        DeviceKind.ROUTER -> Kind.ROUTER; DeviceKind.ACCESS_POINT -> Kind.ACCESS_POINT; DeviceKind.SWITCH -> Kind.SWITCH; DeviceKind.REPEATER -> Kind.REPEATER
        DeviceKind.CAMERA -> Kind.CAMERA; DeviceKind.SMARTPHONE -> Kind.SMARTPHONE; DeviceKind.LAPTOP -> Kind.LAPTOP; DeviceKind.COMPUTER -> Kind.COMPUTER; DeviceKind.PRINTER -> Kind.PRINTER
        DeviceKind.IOT -> Kind.IOT; DeviceKind.NETWORK_CONTROLLER -> Kind.SWITCH; DeviceKind.UNKNOWN, null -> Kind.UNKNOWN
    }

    private fun proto(source: String) = when (source) {
        "OUI" -> Proto.OUI; "DHCP" -> Proto.DHCP; "NEIGHBOR" -> Proto.NEIGHBOR; "SNMP" -> Proto.SNMP; "SSDP" -> Proto.SSDP; "MDNS", "mDNS" -> Proto.MDNS
        "HTTP" -> Proto.HTTP; "PORTS" -> Proto.PORTS; "USER" -> Proto.USER; "EXTERNAL" -> Proto.EXTERNAL; "RULE" -> Proto.RULE; else -> Proto.RULE
    }

    private fun evField(f: String) = when (f) { "VENDOR" -> EvField.VENDOR; "HOSTNAME" -> EvField.HOSTNAME; "MODEL" -> EvField.MODEL; "KIND" -> EvField.KIND; else -> EvField.SERVICES }

    private fun outcome(s: String) = when (s) {
        "SUCCESS" -> Outcome.SUCCESS; "TIMEOUT" -> Outcome.TIMEOUT; "NOT_SUPPORTED" -> Outcome.NOT_SUPPORTED; "BLOCKED" -> Outcome.BLOCKED
        "AUTH_REJECTED" -> Outcome.AUTH_REJECTED; "SKIPPED" -> Outcome.SKIPPED; else -> Outcome.ERROR
    }

    private fun ageMin(now: Long, t: Long): Int = if (t <= 0) 0 else ((now - t) / 60_000L).coerceAtLeast(0).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()

    /** حقائق المحرك المحفوظة (بلا صفوف المحاولات). */
    fun facts(ev: List<NetEvidenceEntity>): List<Fact> = ev.filter { it.field != ATTEMPT }.mapNotNull { e ->
        val f = runCatching { CoreField.valueOf(e.field) }.getOrNull() ?: return@mapNotNull null
        val st = runCatching { FactStatus.valueOf(e.status) }.getOrNull() ?: return@mapNotNull null
        val src = runCatching { EvSource.valueOf(e.source) }.getOrNull() ?: return@mapNotNull null
        Fact(f, e.value, st, src, e.strength, e.observedAt, e.raw)
    }

    fun probes(ev: List<NetEvidenceEntity>): List<ProbeResult> = ev.filter { it.field == ATTEMPT }.map { e ->
        ProbeResult(e.source, EvSource.RULE, runCatching { CoreOutcome.valueOf(e.status) }.getOrDefault(CoreOutcome.ERROR), detail = e.value, durationMs = e.strength.toLong())
    }

    fun identState(d: NetDeviceEntity, probes: List<ProbeResult>): IdentState {
        if (d.hasConflict) return IdentState.NEEDS_REVIEW
        if (d.identifiedAt == 0L) return IdentState.UNKNOWN
        val vendor = lvl(d.vendorLevel); val model = lvl(d.modelLevel); val kind = lvl(d.kindLevel)
        val attempted = probes.filter { it.outcome != CoreOutcome.SKIPPED }
        return when {
            kind.rank >= Level.MEDIUM.rank && model.rank >= Level.MEDIUM.rank -> IdentState.IDENTIFIED
            kind.rank >= Level.MEDIUM.rank || vendor.rank >= Level.MEDIUM.rank && d.kind != null -> IdentState.PARTIAL
            d.kind != null || vendor.rank >= Level.MEDIUM.rank -> IdentState.PROBABLE
            attempted.isNotEmpty() && attempted.none { it.outcome == CoreOutcome.SUCCESS } -> IdentState.FAILED
            else -> IdentState.UNKNOWN
        }
    }

    private fun lvl(s: String) = runCatching { Level.valueOf(s) }.getOrDefault(Level.UNKNOWN)

    fun device(d: NetDeviceEntity, ev: List<NetEvidenceEntity>, presence: NetPresenceEntity?, events: List<NetEventEntity>, now: Long): DeviceUi {
        val facts = facts(ev); val probes = probes(ev)
        val macClass = runCatching { MacClass.valueOf(d.macClass) }.getOrDefault(MacClass.INVALID)
        val assessment = ConfidenceEngine { now }.assess(facts)
        val explanation = Explainer.explain(assessment, probes, macClass, hasHostname = d.dhcpHostname != null || d.neighborIdentity != null)
        val conn = when {
            presence != null && presence.state == PresenceState.OFFLINE.name -> ConnState.OFFLINE
            d.presence == "DISAPPEARED" -> ConnState.DISAPPEARED
            else -> ConnState.ONLINE
        }
        val registeredVendor = facts.firstOrNull { it.source == EvSource.OUI && it.field == CoreField.VENDOR && it.value != null }?.value
        val userKind = d.userKind?.let { kind(it) }
        val kindUi = userKind ?: kind(d.kind)
        val reasons = ArrayList<Reason>()
        if (registeredVendor != null) reasons += Reason.VENDOR_REGISTERED
        if (facts.any { it.source == EvSource.NEIGHBOR && it.field == CoreField.MODEL }) reasons += Reason.LLDP_DIRECT
        if (facts.any { it.source == EvSource.HTTP && (it.value ?: "").startsWith("http-") }) reasons += Reason.HTTP_FAMILY
        if (facts.any { it.source == EvSource.MDNS && it.field == CoreField.SERVICES }) reasons += Reason.MDNS_MATCH_PHONE
        if (d.hasConflict) reasons += Reason.CONFLICT_VENDOR_FP
        if (macClass == MacClass.UNICAST_LOCAL) reasons += Reason.RANDOM_MAC
        val missing = explanation.missing.mapNotNull {
            when (it) {
                Missing.NO_HOSTNAME -> Reason.NO_HOSTNAME; Missing.RANDOM_MAC -> Reason.RANDOM_MAC; Missing.NO_MODEL_EVIDENCE -> Reason.NO_DIRECT_MODEL
                Missing.SNMP_NOT_ATTEMPTED, Missing.SNMP_TIMEOUT -> Reason.SNMP_SILENT; Missing.SSDP_SILENT -> Reason.SSDP_SILENT; Missing.MDNS_SILENT -> Reason.MDNS_SILENT
                Missing.HTTP_CLOSED -> Reason.HTTP_CLOSED; Missing.HTTP_LOGIN_ONLY -> Reason.HTTP_LOGIN_ONLY; Missing.VENDOR_REGISTRY_ONLY -> Reason.VENDOR_ONLY
                Missing.ALL_ATTEMPTS_FAILED -> Reason.ALL_FAILED; Missing.VENDOR_CLASS_UNAVAILABLE -> null
            }
        }.distinct()
        val next = when (explanation.next.firstOrNull()) {
            Step.PROVIDE_SNMP -> NextStep.PROVIDE_SNMP; Step.OPEN_ADMIN -> NextStep.OPEN_ADMIN; Step.RETRY_LATER -> NextStep.RETRY_LATER
            Step.MANUAL_CLASSIFY -> NextStep.MANUAL_CLASSIFY; Step.REVIEW_CONFLICT -> NextStep.REVIEW_CONFLICT; Step.NONE, null -> NextStep.NONE
        }
        val conflictFields = assessment.all.filter { it.conflict }.map { it.field }.toSet()
        val evidence = facts.filter { it.status != FactStatus.UNAVAILABLE || it.raw != null }.map { f ->
            val st = when {
                f.status == FactStatus.UNAVAILABLE -> EvStatus.UNAVAILABLE
                f.field in conflictFields -> EvStatus.CONFLICT
                f.status == FactStatus.DIRECT -> EvStatus.CONFIRMED
                else -> EvStatus.INFERRED
            }
            Evidence(proto(f.source.name), evField(f.field.name), f.value, st, if (f.observedAtMillis > 0) ageMin(now, f.observedAtMillis) else null)
        }
        val attempts = probes.map { ProbeAttempt(proto(it.protocol), outcome(it.outcome.name), it.detail, ageMin(now, ev.firstOrNull { e -> e.field == ATTEMPT && e.source == it.protocol }?.observedAt ?: 0L)) }
        val history = events.map { e ->
            HistoryEvent(when (e.type) { "FIRST_SEEN" -> HistoryKind.FIRST_SEEN; "IP_CHANGED" -> HistoryKind.IP_CHANGED; "IDENTITY_CHANGED" -> HistoryKind.IDENTITY_CHANGED; "DISAPPEARED" -> HistoryKind.DISAPPEARED; "EXTERNAL_MONITOR_UP", "EXTERNAL_MONITOR_DOWN" -> HistoryKind.EXTERNAL_EVENT; else -> HistoryKind.IDENTITY_CHANGED }, e.fromValue, e.toValue, ageMin(now, e.at))
        }
        val sources = d.sources.split(",").toSet()
        val neighborInterface = ev.firstOrNull { it.source == "NEIGHBOR" && it.field == "SERVICES" && it.raw == "neighbor-interface" }?.value
        val remoteInterface = ev.firstOrNull { it.source == "NEIGHBOR" && it.field == "SERVICES" && it.raw == "remote-interface" }?.value
        val neighborEvidenceAt = ev.firstOrNull { it.source == "NEIGHBOR" && it.field == "SERVICES" && it.raw == "neighbor-interface" }?.observedAt
        val discoveredBy = ev.firstOrNull { it.source == "NEIGHBOR" && it.field == "SERVICES" && it.raw == "discovered-by" }?.value
        val neighborAge = ev.firstOrNull { it.source == "NEIGHBOR" && it.field == "SERVICES" && it.raw == "neighbor-age" }?.value
        val topologyDetail = listOfNotNull(
            discoveredBy?.takeIf { it.isNotBlank() }?.let { "Protocol: $it" },
            neighborAge?.takeIf { it.isNotBlank() }?.let { "Neighbor age: $it" }
        ).joinToString(" · ").ifBlank { null }
        val directNeighbor = "NEIGHBOR" in sources && !neighborInterface.isNullOrBlank()
        val learnedBehindPort = "BRIDGE_HOST" in sources && !d.port.isNullOrBlank() && d.presence == "PRESENT"
        val sourceNames = d.sources.split(",").toSet()
        val topologyEvidence = buildList {
            if ("BRIDGE_HOST" in sourceNames && !d.port.isNullOrBlank()) add(TopologyEvidenceUi(
                "L2 · MAC learned", Proto.BRIDGE_HOST, 0.90, d.port, null,
                "عنوان MAC تعلّمه الراوتر على هذا المنفذ؛ قد توجد أجهزة وسيطة خلفه."
            ))
            if ("ARP" in sourceNames && !d.primaryIp.isNullOrBlank()) add(TopologyEvidenceUi(
                "L3 · IP resolution", Proto.ARP, 0.70, d.l3Interface, null,
                "حلّ ARP للعنوان ${d.primaryIp}؛ لا يثبت وصلة فيزيائية."
            ))
            if ("NEIGHBOR" in sourceNames) add(TopologyEvidenceUi(
                "Neighbor adjacency", Proto.NEIGHBOR, 0.90, neighborInterface, remoteInterface,
                "إعلان Neighbor Discovery؛ يثبت تجاور البروتوكول ولا يثبت كابلاً مباشراً."
            ))
        }
        return DeviceUi(
            id = d.deviceKey, name = d.userName, note = d.userNote, ip = d.primaryIp, mac = d.mac,
            macKind = if (macClass == MacClass.UNICAST_LOCAL) MacKind.LOCAL_RANDOM else MacKind.GLOBAL,
            hostname = d.dhcpHostname ?: d.neighborIdentity, iface = neighborInterface ?: d.port ?: d.l3Interface ?: "—",
            vendorRegistered = registeredVendor, vendorActual = d.vendor, model = d.model, kind = kindUi,
            vendorConf = conf(d.vendorLevel), modelConf = conf(d.modelLevel), kindConf = if (userKind != null) Conf.CONFIRMED else conf(d.kindLevel),
            vendorConfidenceScore = assessment.vendor.score, modelConfidenceScore = assessment.model.score,
            kindConfidenceScore = if (userKind != null) 1.0 else assessment.kind.score,
            conn = conn, ident = identState(d, probes), firstSeenMin = ageMin(now, d.firstSeen), lastSeenMin = ageMin(now, d.lastSeen),
            isNew = now - d.firstSeen < 24L * 3_600_000 && d.firstSeen > 0,
            reasons = reasons.distinct(), missing = missing, next = next, evidence = evidence, attempts = attempts, history = history,
            suggestion = null,
            parentId = if (directNeighbor) ROUTER_ID else null, linkSource = if (directNeighbor) Proto.NEIGHBOR else null,
            manageable = ev.any { it.value?.startsWith("tcp-open=") == true },
            remoteInterface = remoteInterface,
            attachmentPort = d.port.takeIf { learnedBehindPort },
            attachmentSource = if (learnedBehindPort) Proto.BRIDGE_HOST else null,
            linkDetail = topologyDetail,
            linkAgeMin = neighborEvidenceAt?.let { ageMin(now, it) }, topologyEvidence = topologyEvidence
        )
    }

    /** اقتراح اعتماد مشتق من سياسة السجل الحالية؛ لا يغيّر هوية الجهاز قبل تأكيد المستخدم. */
    fun suggestion(deviceKind: DeviceKind, vendor: String?, model: String?) = Suggestion(kind(deviceKind.name), vendor, model, deviceKind.name)

    /** عقدة الراوتر للخريطة (ليست جهازاً مكتشَفاً؛ هي نقطة الجذر المعروفة). */
    fun routerNode(host: String, label: String) = DeviceUi(
        id = ROUTER_ID, name = label.ifBlank { null }, ip = host, mac = null, macKind = MacKind.GLOBAL, hostname = null, iface = "—", vendorRegistered = null, vendorActual = "MikroTik", model = null,
        kind = Kind.ROUTER, vendorConf = Conf.CONFIRMED, modelConf = Conf.NONE, kindConf = Conf.CONFIRMED, conn = ConnState.ONLINE, ident = IdentState.IDENTIFIED, firstSeenMin = 0, lastSeenMin = 0
    )

    /** سجلات الشركات الحقيقية من أدلة OUI المحفوظة. [updated] تاريخ بناء قاعدة IEEE. */
    fun vendorRecords(devices: List<NetDeviceEntity>, evidence: Map<String, List<NetEvidenceEntity>>, source: String, updated: String): List<VendorRecord> = devices.map { d ->
        val oui = evidence[d.deviceKey].orEmpty().firstOrNull { it.source == "OUI" && it.field == "VENDOR" && it.value != null }
        val ext = evidence[d.deviceKey].orEmpty().firstOrNull { it.source == "EXTERNAL" && it.field == "VENDOR" && it.value != null }
        val neighbor = evidence[d.deviceKey].orEmpty().firstOrNull { it.source == "NEIGHBOR" && it.field == "VENDOR" && it.value != null }
        val mk = if (d.macClass == "UNICAST_LOCAL") MacKind.LOCAL_RANDOM else MacKind.GLOBAL
        val block = oui?.raw?.substringBefore(' ') ?: "—"
        VendorRecord(
            mac = d.mac, oui = d.mac.take(8), block = block, registeredName = oui?.value ?: ext?.value,
            actualMaker = neighbor?.value?.takeIf { oui != null && !it.equals(oui.value, true) },
            source = if (oui != null) source else if (ext != null) ext.raw ?: "external" else "—", updated = updated,
            verify = when { oui != null -> VendorVerify.VERIFIED; ext != null -> VendorVerify.CACHED_EXTERNAL; mk == MacKind.LOCAL_RANDOM -> VendorVerify.NOT_ALLOCATED; else -> VendorVerify.NOT_ALLOCATED },
            macKind = mk
        )
    }
}
