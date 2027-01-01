package ps.mgtik.hotspot.domain.network

/** يفهم طوبولوجيا الراوتر من إعداداته الفعلية: كل دور مسنود بأدلة، والتعارض = UNKNOWN لا تخمين. */
object NetAnalyzer {

    fun analyze(raw: NetRaw, routerHost: String, atMs: Long, overrides: Map<String, IfRole> = emptyMap()): NetSnapshot {
        val names = raw.interfaces.map { it.text("name") }.toSet()
        val defaults = raw.routes.filter { it.text("dst-address") == "0.0.0.0/0" && !it.flag("disabled") }
        val routeIface = defaults.associateWith { routeInterface(it, names, raw.addresses) }
        val bridgeOf = raw.bridgePorts.filter { !it.flag("disabled") }.associate { it.text("interface") to it.text("bridge") }
        val hotspots = raw.hotspots.map { HotspotServer(it.text(".id"), it.text("name"), it.text("interface"), it.flag("disabled")) }

        fun enabled(rows: List<Row>, iface: String, key: String = "interface") =
            rows.any { it.text(key) == iface && !it.flag("disabled") }

        val carriers = raw.pppoeClients.filter { !it.flag("disabled") }.map { it.text("interface") }.toSet()

        val interfaces = raw.interfaces.map { row ->
            val name = row.text("name")
            val wan = buildList {
                if (enabled(raw.dhcpClients, name)) add(Evidence.DHCP_CLIENT)
                if (enabled(raw.pppoeClients, name, "name")) add(Evidence.PPPOE_CLIENT)
                if (routeIface.values.contains(name)) add(Evidence.DEFAULT_ROUTE)
                if (raw.nat.any { it.text("action") == "masquerade" && it.text("out-interface") == name && !it.flag("disabled") }) add(Evidence.MASQUERADE)
                if (raw.listMembers.any { it.text("interface") == name && it.text("list").equals("WAN", true) }) add(Evidence.LIST_WAN)
            }
            val lan = buildList {
                if (hotspots.any { it.iface == name }) add(Evidence.HOTSPOT)
                if (enabled(raw.dhcpServers, name)) add(Evidence.DHCP_SERVER)
                if (row.text("type") == "bridge") add(Evidence.BRIDGE)
                if (raw.listMembers.any { it.text("interface") == name && it.text("list").equals("LAN", true) }) add(Evidence.LIST_LAN)
            }
            // «bridge» وحده دليل ضعيف: أي دليل WAN صريح يغلبه
            val strongLan = lan.filter { it != Evidence.BRIDGE }
            val override = overrides[name]
            val (role, evidence) = when {
                override != null -> override to listOf(Evidence.MANUAL)
                wan.isNotEmpty() && strongLan.isEmpty() -> IfRole.WAN to wan
                wan.isNotEmpty() -> IfRole.UNKNOWN to (wan + lan)
                name in carriers -> IfRole.WAN_CARRIER to listOf(Evidence.PPPOE_UNDERLAY)
                lan.isNotEmpty() -> IfRole.LAN to lan
                name in bridgeOf -> IfRole.LAN_PORT to listOf(Evidence.BRIDGE_PORT)
                else -> IfRole.UNKNOWN to emptyList()
            }
            NetInterface(
                id = row.text(".id"), name = name, type = row.text("type"),
                running = row.flag("running"), disabled = row.flag("disabled"),
                role = role, evidence = evidence,
                rxBytes = row.num("rx-byte"), txBytes = row.num("tx-byte"),
                errors = row.num("rx-error") + row.num("tx-error"),
                drops = row.num("rx-drop") + row.num("tx-drop") + row.num("tx-queue-drop"),
                linkDowns = row.num("link-downs"),
                bridge = bridgeOf[name],
                address = raw.addresses.firstOrNull { it.text("interface") == name && !it.flag("disabled") }?.get("address"),
                hotspots = hotspots.filter { it.iface == name }
            )
        }

        val tables = routingTables(raw.routes, routeIface.filterKeys { tableOf(it) != null })
        val wans = interfaces.filter { it.role == IfRole.WAN }.map { i ->
            val own = defaults.filter { routeIface[it] == i.name }
            val gateway = raw.dhcpClients.firstOrNull { it.text("interface") == i.name }?.get("gateway")
                ?: own.firstOrNull()?.get("gateway")?.substringBefore('%')
            WanLink(
                iface = i.name,
                gateway = gateway?.takeIf { ip4(it) != null },
                routingTable = tables.entries.firstOrNull { it.value == i.name }?.key,
                isActiveDefault = own.any { it.flag("active") && tableOf(it) == null }
            )
        }
        return NetSnapshot(atMs, interfaces, wans, managementInterfaces(raw, routerHost, bridgeOf), raw)
    }

    fun tableOf(route: Row): String? =
        (route["routing-mark"] ?: route["routing-table"])?.takeIf { it.isNotBlank() && it != "main" }

    /** جدول توجيه ← واجهة مزوده (من مساره الافتراضي صاحب أقل distance). */
    private fun routingTables(routes: List<Row>, marked: Map<Row, String?>): Map<String, String> =
        marked.entries.filter { it.value != null }
            .groupBy { tableOf(it.key)!! }
            .mapValues { (_, list) -> list.minByOrNull { it.key["distance"]?.toIntOrNull() ?: 1 }!!.value!! }

    private fun routeInterface(route: Row, names: Set<String>, addresses: List<Row>): String? {
        val status = route.text("gateway-status")
        Regex("via\\s+(\\S+)").find(status)?.let { m -> m.groupValues[1].takeIf { it in names }?.let { return it } }
        route.text("immediate-gw").substringAfter('%', "").takeIf { it in names }?.let { return it }
        val gw = route.text("gateway")
        if (gw in names) return gw
        gw.substringAfter('%', "").takeIf { it in names }?.let { return it }
        val ip = ip4(gw) ?: return null
        return addresses.firstOrNull { inSubnet(ip, it.text("address")) }?.get("interface")
    }

    /**
     * الواجهات التي يمر بها اتصال الإدارة: صاحبة عنوان الراوتر الذي يتصل به التطبيق، ومعها bridge ومنافذه.
     * فارغة = تعذّر التحديد (مثلاً اتصال عبر DDNS) فتُمنع إجراءات تعطيل الواجهات كلها.
     */
    private fun managementInterfaces(raw: NetRaw, host: String, bridgeOf: Map<String, String>): Set<String> {
        val direct = raw.addresses.filter { it.text("address").substringBefore('/') == host }.map { it.text("interface") }.toSet()
        if (direct.isEmpty()) return emptySet()
        val bridges = direct + direct.mapNotNull { bridgeOf[it] }
        val members = bridgeOf.filterValues { it in bridges }.keys
        val underlay = raw.pppoeClients.filter { it.text("name") in direct }.map { it.text("interface") }
        // الإدارة عبر VLAN: المنفذ الحامل غير معروف من /interface، فنعدّ مسار الإدارة غير محدد (منع لا تخمين)
        if (raw.interfaces.any { it.text("name") in bridges && it.text("type") == "vlan" }) return emptySet()
        return bridges + members + underlay
    }

    fun ip4(text: String): Long? {
        val parts = text.split('.')
        if (parts.size != 4) return null
        return parts.fold(0L) { acc, p -> (acc shl 8) or (p.toIntOrNull()?.takeIf { it in 0..255 } ?: return null).toLong() }
    }

    private fun inSubnet(ip: Long, cidr: String): Boolean {
        val base = ip4(cidr.substringBefore('/')) ?: return false
        val bits = cidr.substringAfter('/', "32").toIntOrNull()?.takeIf { it in 1..32 } ?: return false
        val mask = (0xFFFFFFFFL shl (32 - bits)) and 0xFFFFFFFFL
        return (ip and mask) == (base and mask)
    }
}
