package ps.mgtik.hotspot.domain.network

data class LanRaw(
    val leases: List<Row> = emptyList(),
    val arp: List<Row> = emptyList(),
    val bridgeHosts: List<Row> = emptyList(),
    val neighbors: List<Row> = emptyList(),
    val pools: List<Row> = emptyList(),
    val poolUsed: List<Row> = emptyList(),
    val dns: Row = emptyMap(),
    val hotspotActive: List<Row> = emptyList(),
    val hotspotCookies: List<Row> = emptyList(),
    /** واجهات جهة المزود (WAN وحاملة PPPoE): ما يُرى عليها فقط ليس جهاز LAN. */
    val wanInterfaces: Set<String> = emptySet(),
    /** جداول رفض الراوتر قراءتها؛ غيابها لا يعني أنها فارغة. */
    val unavailableSources: Set<String> = emptySet()
)

/** عقد DHCP المرتبط بالجهاز. [blocked] = block-access على العقد. */
data class LeaseInfo(val id: String, val dynamic: Boolean, val blocked: Boolean)

data class LanDevice(
    val mac: String, val ip: String?, val name: String?, val port: String?, val online: Boolean, val randomMac: Boolean,
    val lease: LeaseInfo? = null,
    /** يظهر في /ip/neighbor: غالباً معدّة شبكة (سويتش، نقطة وصول). */
    val infrastructure: Boolean = false,
    /** مستخدم Hotspot المتصل من هذا العنوان الآن. */
    val hotspotUser: String? = null,
    /** له cookie دخول محفوظ على الراوتر. */
    val hasCookie: Boolean = false
)

data class PoolUsage(val name: String, val used: Int, val size: Long) {
    val percent: Int get() = if (size <= 0) 0 else (used * 100L / size).toInt().coerceAtMost(100)
}

data class LanSnapshot(
    val devices: List<LanDevice>,
    val pools: List<PoolUsage>,
    /** عناوين يظهر لها في ARP عنوان MAC يخالف عقد DHCP الفعّال. */
    val conflicts: List<String>,
    val dnsServers: List<String>,
    /** عناوين MAC استُبعدت لأنها على جهة المزود. */
    val wanMacs: Set<String> = emptySet(),
    /** مصادر لم تُقرأ بسبب رفض/عدم دعم الأمر. */
    val unavailableSources: Set<String> = emptySet()
)

object LanAnalyzer {
    fun analyze(raw: LanRaw): LanSnapshot {
        fun mac(row: Row, key: String = "mac-address") = row.text(key).uppercase()
        val bound = raw.leases.filter { it.text("status") == "bound" }
        // عدة عقود لنفس العنوان: يُقدَّم الفعّال (bound)
        val leases = raw.leases.filter { mac(it).isNotEmpty() }.sortedBy { it.text("status") == "bound" }.associateBy { mac(it) }
        val seenArp = raw.arp.filter { mac(it).isNotEmpty() && !it.flag("invalid") }
        val arp = seenArp.filter { it.text("interface") !in raw.wanInterfaces }
        val arpByMac = arp.associateBy { mac(it) }
        // المنافذ المحلية للراوتر نفسه ليست أجهزة
        val allHosts = raw.bridgeHosts.filter { !it.flag("local") && mac(it).isNotEmpty() }
        fun port(row: Row) = row["on-interface"] ?: row["interface"].orEmpty()
        val hosts = allHosts.filter { port(it) !in raw.wanInterfaces }.associateBy { mac(it) }
        val neighbors = raw.neighbors.filter { mac(it).isNotEmpty() }.associateBy { mac(it) }

        val activeUsers = raw.hotspotActive.associate { mac(it) to it.text("user") }
        val cookieMacs = raw.hotspotCookies.map { mac(it) }.toSet()

        val devices = (leases.keys + arpByMac.keys + hosts.keys).map { m ->
            val lease = leases[m]
            val entry = arpByMac[m]
            LanDevice(
                mac = m,
                ip = entry?.get("address") ?: lease?.get("active-address") ?: lease?.get("address"),
                name = lease?.get("host-name") ?: neighbors[m]?.get("identity") ?: lease?.get("comment"),
                port = hosts[m]?.let { it["on-interface"] ?: it["interface"] } ?: entry?.get("interface"),
                // عنصر ARP «complete» أو ظهور في جدول الـ bridge = دليل حضور؛ عقد DHCP وحده لا يكفي
                online = m in hosts || entry?.flag("complete") == true,
                randomMac = m.take(2).toIntOrNull(16)?.let { it and 2 != 0 } == true,
                lease = lease?.get(".id")?.let { LeaseInfo(it, lease.flag("dynamic"), lease.flag("block-access") || lease.flag("blocked")) },
                infrastructure = m in neighbors,
                hotspotUser = activeUsers[m]?.takeIf { it.isNotBlank() },
                hasCookie = m in cookieMacs
            )
        }.sortedWith(compareByDescending<LanDevice> { it.online }.thenBy { it.name ?: it.ip ?: it.mac })

        val usedByPool = raw.poolUsed.groupingBy { it.text("pool") }.eachCount()
        val pools = raw.pools.map { PoolUsage(it.text("name"), usedByPool[it.text("name")] ?: 0, rangeSize(it.text("ranges"))) }

        val conflicts = bound.mapNotNull { lease ->
            val ip = lease["active-address"] ?: return@mapNotNull null
            val owner = mac(lease, "active-mac-address").ifEmpty { mac(lease) }
            ip.takeIf { arp.any { it.text("address") == ip && it.flag("complete") && mac(it) != owner } }
        }.distinct()

        val dns = (raw.dns.text("servers").split(',') + raw.dns.text("dynamic-servers").split(',')).filter { it.isNotBlank() }.distinct()
        val wanSide = seenArp.filter { it.text("interface") in raw.wanInterfaces } + allHosts.filter { port(it) in raw.wanInterfaces }
        val wanMacs = wanSide.map { mac(it) }.toSet() - devices.map { it.mac }.toSet()
        return LanSnapshot(devices, pools, conflicts, dns, wanMacs, raw.unavailableSources)
    }

    fun rangeSize(ranges: String): Long = ranges.split(',').sumOf { range ->
        val from = NetAnalyzer.ip4(range.substringBefore('-').trim())
        val to = NetAnalyzer.ip4(range.substringAfter('-').trim())
        if (from == null || to == null || to < from) 0L else to - from + 1
    }
}
