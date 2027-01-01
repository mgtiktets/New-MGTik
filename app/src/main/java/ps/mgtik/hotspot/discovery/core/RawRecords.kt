package ps.mgtik.hotspot.discovery.core

/** مصادر MikroTik الأربعة؛ كل مصدر يشهد بشيء مختلف عن الجهاز ولا يُعامل كأنه جهاز مستقل. */
enum class SourceKind(val routerPath: String) {
    /** جهاز حلّ الراوتر عنوانه (L3). لا يعني أنه ما زال موجوداً. */
    ARP("/ip/arp"),
    /** عقد إيجار DHCP: يشهد بعنوان وHostname وClient-ID. */
    DHCP_LEASE("/ip/dhcp-server/lease"),
    /** جدول Bridge: يشهد بالمنفذ الفيزيائي الذي رُئي عليه MAC (L2). */
    BRIDGE_HOST("/interface/bridge/host"),
    /** جار أعلن عن نفسه (MNDP/CDP/LLDP): يشهد بهوية يعلنها الجهاز بنفسه. */
    NEIGHBOR("/ip/neighbor")
}

/** سجل واحد من مصدر واحد بعد التطبيع؛ لا دمج هنا. */
data class RawRecord(
    val source: SourceKind,
    val mac: String?,
    val ip: String?,
    /** ARP/Lease: واجهة الطبقة 3 (غالباً bridge). Bridge Host: المنفذ الفيزيائي (on-interface). Neighbor: واجهة الاستماع. */
    val iface: String?,
    val hostname: String? = null,
    val clientId: String? = null,
    /** DHCP: هل العقد فعّال (bound) الآن؟ ARP: هل مكتمل (complete)؟ null = لا ينطبق. */
    val active: Boolean? = null,
    val bridge: String? = null,
    val comment: String? = null,
    /** حقول إضافية خاصة بالمصدر (Neighbor: platform/board/version...). */
    val extra: Map<String, String> = emptyMap()
)

/**
 * محوّلات صفوف RouterOS (خريطة نصوص كما يعيدها RouterApi) إلى [RawRecord].
 * أسماء الحقول من RouterOS 6.x؛ كل حقل غائب يُعامل كغير متوفر دون افتراض. (يُتحقق منها على hEX S في اختبار التكامل.)
 */
object RecordParsers {
    private fun Map<String, String>.s(k: String): String? = this[k]?.trim()?.takeIf { it.isNotEmpty() }
    private fun Map<String, String>.b(k: String): Boolean? = when (this[k]?.trim()?.lowercase()) { "true", "yes" -> true; "false", "no" -> false; else -> null }

    /** صفوف معطّلة أو لاغية تُهمل: لا تشهد بوجود جهاز. */
    fun arp(row: Map<String, String>): RawRecord? {
        if (row.b("disabled") == true || row.b("invalid") == true || row.b("dynamic") == false) return null
        val complete = row.b("complete")
        return RawRecord(
            SourceKind.ARP, Mac.normalize(row.s("mac-address")), row.s("address"), row.s("interface"),
            active = complete, comment = row.s("comment"),
            extra = buildMap { row.b("dynamic")?.let { put("dynamic", it.toString()) }; row.b("dhcp")?.let { put("dhcp", it.toString()) } }
        )
    }

    /** يفضَّل الحقل «active-*» (ما يستعمله العميل فعلاً) على المُعدّ في العقد الساكن. */
    fun lease(row: Map<String, String>): RawRecord? {
        if (row.b("disabled") == true) return null
        val status = row.s("status")?.lowercase()
        val mac = Mac.normalize(row.s("active-mac-address") ?: row.s("mac-address"))
        return RawRecord(
            SourceKind.DHCP_LEASE, mac, row.s("active-address") ?: row.s("address"), row.s("server"),
            hostname = row.s("host-name"), clientId = row.s("active-client-id") ?: row.s("client-id"),
            active = status?.let { it == "bound" }, comment = row.s("comment"),
            extra = buildMap { status?.let { put("status", it) }; row.s("last-seen")?.let { put("last-seen", it) }; row.b("dynamic")?.let { put("dynamic", it.toString()) } }
        )
    }

    /** عناوين الراوتر نفسه (local=true) ليست أجهزة. */
    fun bridgeHost(row: Map<String, String>): RawRecord? {
        if (row.b("local") == true || row.b("dynamic") == false) return null
        val mac = Mac.normalize(row.s("mac-address")) ?: return null
        return RawRecord(SourceKind.BRIDGE_HOST, mac, null, row.s("on-interface") ?: row.s("interface"), bridge = row.s("bridge"),
            extra = buildMap { row.s("vid")?.let { put("vid", it) }; row.b("external")?.let { put("external", it.toString()) }; row.b("dynamic")?.let { put("dynamic", it.toString()) }; row.s("age")?.let { put("age", it) } })
    }

    fun neighbor(row: Map<String, String>): RawRecord? {
        val mac = Mac.normalize(row.s("mac-address"))
        val ip = row.s("address") ?: row.s("address4")
        if (mac == null && ip == null) return null
        return RawRecord(
            SourceKind.NEIGHBOR, mac, ip, row.s("interface"), hostname = row.s("identity"),
            extra = buildMap {
                listOf("platform", "board", "version", "software-id", "system-description", "system-caps", "system-caps-enabled", "interface-name", "discovered-by", "age", "address6").forEach { k -> row.s(k)?.let { put(k, it) } }; row.s("interface")?.let { put("interface", it) }
            }
        )
    }

    fun parse(source: SourceKind, row: Map<String, String>): RawRecord? = when (source) {
        SourceKind.ARP -> arp(row)
        SourceKind.DHCP_LEASE -> lease(row)
        SourceKind.BRIDGE_HOST -> bridgeHost(row)
        SourceKind.NEIGHBOR -> neighbor(row)
    }
}
