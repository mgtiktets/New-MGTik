package ps.mgtik.hotspot.domain.switching

/** منطق التحكم بالمنفذ: تحديد مسار الإدارة، مخاطر التعطيل، وسكربت الاسترجاع. لا يتصل بالراوتر. */
object PortControl {

    const val GUARD_PREFIX = "mgtik-revert-"

    /** جداول قُرئت لحظة الفحص؛ لا تُستعمل قراءة مخزّنة لقرار تعطيل. */
    data class Tables(
        val sessions: List<Row>,
        val arp: List<Row>,
        val interfaces: List<Row>,
        val hosts: List<Row>,
        val vlans: List<Row> = emptyList(),
        val bonds: List<Row> = emptyList()
    )

    /**
     * الواجهات التي يمر بها اتصال هذا المستخدم: عنوان العميل من /user/active ثم ARP ثم جدول bridge.
     * null = تعذّر التحديد (VPN، اتصال من خارج الشبكة، نوع واجهة غير معروف...) فيُمنع التعطيل.
     * تعدد الجلسات بالاسم نفسه يحمي مساراتها كلها.
     */
    fun managementPath(username: String, t: Tables): Set<String>? {
        val addresses = t.sessions
            .filter { it["name"] == username && it["via"].orEmpty().contains("api") }
            .mapNotNull { it["address"] }.distinct()
        if (addresses.isEmpty()) return null
        val path = mutableSetOf<String>()
        for (address in addresses) {
            val entries = t.arp.filter { it["address"] == address && !it["mac-address"].isNullOrEmpty() && !it["interface"].isNullOrEmpty() }
            if (entries.isEmpty()) return null
            for (entry in entries) {
                path += resolve(entry.getValue("interface"), entry.getValue("mac-address"), t, 0) ?: return null
            }
        }
        return path
    }

    private fun resolve(name: String, mac: String, t: Tables, depth: Int): Set<String>? {
        if (depth > 4) return null
        return when (t.interfaces.firstOrNull { it["name"] == name }?.get("type")) {
            "ether", "wlan" -> setOf(name)
            "bridge" -> {
                val ports = t.hosts
                    .filter { it["bridge"] == name && it["mac-address"].equals(mac, true) && !isTrue(it["local"]) }
                    .mapNotNull { it["on-interface"] ?: it["interface"] }.distinct()
                if (ports.isEmpty()) null else ports.fold(setOf(name)) { acc, p -> acc + (resolve(p, mac, t, depth + 1) ?: return null) }
            }
            "vlan" -> t.vlans.firstOrNull { it["name"] == name }?.get("interface")
                ?.let { resolve(it, mac, t, depth + 1) }?.plus(name)
            "bond" -> t.bonds.firstOrNull { it["name"] == name }?.get("slaves")?.split(',')?.map { it.trim() }
                ?.fold(setOf(name)) { acc, s -> acc + (resolve(s, mac, t, depth + 1) ?: return null) }
            else -> null
        }
    }

    enum class Risk { WAN, IP_SERVICE, VLAN_TRUNK, NEIGHBOR, SHARED, LINK_UP }

    /** أسباب تجعل المنفذ حرجاً؛ لا تمنع التعطيل لكنها تُعرض قبل التأكيد. */
    fun risks(
        port: String, snapshot: SwitchPort?, routes: List<Row>, addresses: List<Row>,
        dhcpClients: List<Row>, pppoeClients: List<Row>, dhcpServers: List<Row>, vlanInterfaces: List<Row>
    ): List<Risk> {
        fun on(rows: List<Row>) = rows.any { it["interface"] == port }
        val viaDefaultRoute = routes.filter { it["dst-address"] == "0.0.0.0/0" && isTrue(it["active"]) }.any { r ->
            listOfNotNull(r["gateway"], r["immediate-gw"], r["gateway-status"])
                .any { text -> text.split(' ', ',', '%').any { it == port } }
        }
        return buildList {
            if (viaDefaultRoute || on(dhcpClients) || on(pppoeClients)) add(Risk.WAN)
            if (on(addresses) || on(dhcpServers)) add(Risk.IP_SERVICE)
            if (on(vlanInterfaces) || snapshot?.taggedVlans?.isNotEmpty() == true) add(Risk.VLAN_TRUNK)
            if (snapshot?.neighbor != null) add(Risk.NEIGHBOR)
            if ((snapshot?.macCount ?: 0) > 1) add(Risk.SHARED)
            if (snapshot?.linkUp == true) add(Risk.LINK_UP)
        }
    }

    /**
     * أمر يعيد المنفذ إلى حالته السابقة ثم يحذف المهمة. null = اسم لا يمكن وضعه في سكربت بأمان.
     * default-name أثبت من الاسم لأنه لا يتغير بإعادة التسمية.
     */
    fun revertScript(row: Row, previousDisabled: Boolean, guard: String): String? {
        val safe = Regex("[A-Za-z0-9._-]+")
        val selector = row["default-name"]?.takeIf { safe.matches(it) }?.let { "default-name=$it" }
            ?: row["name"]?.takeIf { Regex("[A-Za-z0-9._ -]+").matches(it) }?.let { "name=\"$it\"" }
            ?: return null
        val value = if (previousDisabled) "yes" else "no"
        return "/interface ethernet set [find $selector] disabled=$value; /system scheduler remove [find name=\"$guard\"]"
    }

    /** المهمة صالحة للحماية فقط إن كان لها تشغيل قادم ولم تُشغَّل بعد. */
    fun guardArmed(row: Row?): Boolean =
        row != null && !row["next-run"].isNullOrEmpty() && (row["run-count"] ?: "0") == "0" && !isTrue(row["disabled"])

    fun isTrue(value: String?): Boolean = value == "true" || value == "yes"
}
