package ps.mgtik.hotspot.discovery.core

/** جهاز واحد بعد دمج كل السجلات التي تشهد به (لقطة؛ لا تاريخ هنا). */
data class MergedDevice(
    /** `routerId|MAC`: يمنع دمج أجهزة راوترين مختلفين، ولا يعتمد على IP. */
    val key: String,
    val mac: String,
    val macClass: MacClass,
    val ips: Set<String>,
    val primaryIp: String?,
    val l3Interface: String?,
    val port: String?,
    val bridge: String?,
    val dhcpHostname: String?,
    val neighborIdentity: String?,
    val clientId: String?,
    val comment: String?,
    val sources: Set<SourceKind>,
    val leaseActive: Boolean?,
    val arpComplete: Boolean?,
    val neighborInfo: Map<String, String>,
    /** نفس العنوان مُسنَد إلى أكثر من MAC في هذه اللقطة (إيجار قديم/ARP قديم/تعارض): يُعرض ولا يُحسم. */
    val ipConflict: Boolean
) {
    /** MAC محلي/عشوائي: هوية غير مستقرة عبر الاتصالات المتعاقبة. */
    val randomizedMac: Boolean get() = macClass == MacClass.UNICAST_LOCAL
}

data class MergeStats(
    val inputRecords: Int,
    val perSource: Map<SourceKind, Int>,
    val devices: Int,
    /** سجلات بلا MAC لم يمكن نسبتها إلى جهاز وحيد (مثل ARP غير مكتمل). */
    val unresolved: Int,
    /** MAC جماعي/بث/صفري. */
    val droppedInvalidMac: Int,
    val ipConflicts: Int
)

data class MergeResult(
    val devices: List<MergedDevice>,
    val unresolved: List<RawRecord>,
    /** أجهزة بعناوين محلية مختلفة تشترك في Client-ID ثابت غير مشتق من MAC: مرشَّحة لأن تكون جهازاً واحداً، لا تُدمج تلقائياً. */
    val linkCandidates: List<Pair<String, String>>,
    val stats: MergeStats
)

/**
 * Device Identity Resolution: مفتاح الهوية هو MAC (لا IP وحده). ما دون ذلك يُنسَب بالدليل:
 *  - سجل بلا MAC يُنسب إلى جهاز فقط إن كان IP مملوكاً لجهاز **واحد** بدليل من مصدر آخر.
 *  - لا دمج بين MAC مختلفين تلقائياً (العشوائي يتبدّل)؛ يُكتفى بمرشحي الربط.
 */
object DeviceMerger {
    private class Acc(val mac: String) {
        val records = ArrayList<RawRecord>()
    }

    fun merge(routerId: String, records: List<RawRecord>): MergeResult {
        val byMac = LinkedHashMap<String, Acc>()
        val macless = ArrayList<RawRecord>()
        var dropped = 0
        for (raw in records) {
            // تطبيع دفاعي: السجل قد يأتي من مصدر لم يمرّ بـ RecordParsers
            val m = Mac.normalize(raw.mac)
            if (raw.mac != null && m == null) { dropped++; continue }
            val r = if (m != null && m != raw.mac) raw.copy(mac = m) else raw
            if (m == null) { macless += r; continue }
            if (!Mac.isUsableKey(m)) { dropped++; continue }
            byMac.getOrPut(m) { Acc(m) }.records += r
        }

        // IP → أصحابه (من السجلات ذات MAC)
        val ipOwners = HashMap<String, MutableSet<String>>()
        byMac.values.forEach { a -> a.records.forEach { r -> r.ip?.let { ipOwners.getOrPut(it) { LinkedHashSet() } += a.mac } } }

        val unresolved = ArrayList<RawRecord>()
        for (r in macless) {
            val owners = r.ip?.let { ipOwners[it] }
            if (owners != null && owners.size == 1) byMac.getValue(owners.first()).records += r else unresolved += r
        }

        val conflictIps = ipOwners.filterValues { it.size > 1 }.keys
        val devices = byMac.values.map { build(routerId, it, conflictIps) }.sortedWith(compareBy({ ipSortKey(it.primaryIp) }, { it.mac }))
        return MergeResult(
            devices = devices,
            unresolved = unresolved,
            linkCandidates = linkCandidates(devices),
            stats = MergeStats(
                records.size, SourceKind.entries.associateWith { s -> records.count { it.source == s } },
                devices.size, unresolved.size, dropped, conflictIps.size
            )
        )
    }

    private fun build(routerId: String, a: Acc, conflictIps: Set<String>): MergedDevice {
        val recs = a.records
        fun of(s: SourceKind) = recs.filter { it.source == s }
        val lease = of(SourceKind.DHCP_LEASE)
        val arp = of(SourceKind.ARP)
        val bridge = of(SourceKind.BRIDGE_HOST)
        val nbr = of(SourceKind.NEIGHBOR)

        // لا نختار أول منفذ/واجهة من سجلات متعددة؛ ذلك يحوّل اختلاف الأدلة إلى علاقة طوبولوجيا زائفة.
        fun unique(values: Iterable<String?>): String? = values.filterNotNull().map { it.trim() }.filter { it.isNotEmpty() }.distinct().singleOrNull()
        val neighborInfo = LinkedHashMap<String, String>()
        nbr.flatMap { it.extra.entries }.groupBy({ it.key }, { it.value }).forEach { (key, values) ->
            unique(values)?.let { neighborInfo[key] = it }
        }

        // أولوية العنوان الحالي: إيجار فعّال > ARP مكتمل > إيجار غير فعّال > جار
        val primary = lease.firstOrNull { it.active == true && it.ip != null }?.ip
            ?: arp.firstOrNull { it.active != false && it.ip != null }?.ip
            ?: lease.firstOrNull { it.ip != null }?.ip
            ?: nbr.firstOrNull { it.ip != null }?.ip
        val ips = recs.mapNotNull { it.ip }.toCollection(LinkedHashSet())
        return MergedDevice(
            key = "$routerId|${a.mac}",
            mac = a.mac,
            macClass = Mac.classify(a.mac),
            ips = ips,
            primaryIp = primary,
            l3Interface = unique(arp.map { it.iface }) ?: unique(lease.map { it.iface }),
            port = unique(bridge.map { it.iface }),
            bridge = unique(bridge.map { it.bridge }),
            dhcpHostname = unique(lease.map { it.hostname }),
            neighborIdentity = unique(nbr.map { it.hostname }),
            clientId = unique(lease.map { it.clientId }),
            comment = recs.firstNotNullOfOrNull { it.comment },
            sources = recs.map { it.source }.toCollection(LinkedHashSet()),
            leaseActive = lease.firstNotNullOfOrNull { it.active },
            arpComplete = arp.firstNotNullOfOrNull { it.active },
            neighborInfo = neighborInfo,
            ipConflict = ips.any { it in conflictIps }
        )
    }

    /** Client-ID في RouterOS على الشكل `1:aa:bb:..` (النوع 1 + MAC). المشتق من MAC لا يدل على شيء إضافي. */
    fun isMacDerivedClientId(clientId: String, mac: String): Boolean {
        val parts = clientId.trim().lowercase().split(":")
        if (parts.size != 7 || parts[0] != "1") return false
        val octets = parts.drop(1).mapNotNull { it.toIntOrNull(16) }
        if (octets.size != 6) return false
        return octets.joinToString(":") { "%02X".format(it) } == mac
    }

    private fun linkCandidates(devices: List<MergedDevice>): List<Pair<String, String>> {
        val stable = devices.filter { d ->
            d.macClass == MacClass.UNICAST_LOCAL && d.clientId != null && !isMacDerivedClientId(d.clientId, d.mac)
        }.groupBy { it.clientId!!.lowercase() }
        return stable.values.filter { it.size > 1 }.flatMap { g ->
            g.flatMapIndexed { i, a -> g.drop(i + 1).map { b -> a.key to b.key } }
        }
    }

    private fun ipSortKey(ip: String?): Long {
        val p = ip?.split(".")?.mapNotNull { it.toIntOrNull() } ?: return Long.MAX_VALUE
        if (p.size != 4) return Long.MAX_VALUE - 1
        return p.fold(0L) { acc, v -> acc * 256 + v }
    }
}
