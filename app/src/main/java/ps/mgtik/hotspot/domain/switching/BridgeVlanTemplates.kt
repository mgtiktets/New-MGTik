package ps.mgtik.hotspot.domain.switching

/**
 * معالج إنشاء Bridge جديد ومعزول مع VLAN واحدة؛ لا يعيد تشكيل Bridge قائم.
 * كل الواجهات يجب أن تكون منافذ Ethernet غير مستخدمة وغير مرتبطة بمسار الإدارة.
 */
object BridgeVlanTemplates {
    private val namePattern = Regex("[A-Za-z0-9_.-]{1,32}")
    private val tagPattern = Regex("mgtik-vlan-[A-Za-z0-9_-]{8,32}")

    data class Request(
        val bridgeName: String,
        val vlanId: Int,
        val accessPorts: List<String>,
        val trunkPorts: List<String>,
        val tag: String
    )

    data class Item(val path: String, val attrs: Map<String, String>)

    data class RouterState(
        val managementUsername: String,
        val interfaces: List<Row>,
        val bridges: List<Row>,
        val bridgePorts: List<Row>,
        val addresses: List<Row>,
        val routes: List<Row>,
        val dhcpClients: List<Row>,
        val pppoeClients: List<Row>,
        val dhcpServers: List<Row>,
        val dhcpRelays: List<Row>,
        val hotspotServers: List<Row>,
        val pppoeServers: List<Row>,
        val vlanInterfaces: List<Row>,
        val sessions: List<Row>,
        val arp: List<Row>,
        val bridgeHosts: List<Row>,
        val bonds: List<Row>,
        val neighbors: List<Row>,
        val firewallRules: List<Row>,
        val interfaceListMembers: List<Row>,
        val queueTrees: List<Row>
    )

    fun build(request: Request): List<Item> {
        require(namePattern.matches(request.bridgeName)) { "اسم الجسر غير صالح" }
        require(tagPattern.matches(request.tag)) { "معرّف العملية غير صالح" }
        require(request.vlanId in 1..4094) { "رقم VLAN يجب أن يكون بين 1 و4094" }
        val access = request.accessPorts.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        val trunk = request.trunkPorts.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        require(access.isNotEmpty() || trunk.isNotEmpty()) { "اختر منفذ وصول أو منفذ trunk واحداً على الأقل" }
        require(access.size == request.accessPorts.size && trunk.size == request.trunkPorts.size) {
            "توجد أسماء منافذ فارغة أو مكررة"
        }
        require((access + trunk).distinct().size == access.size + trunk.size) {
            "لا يمكن استخدام المنفذ نفسه كمنفذ وصول وtrunk"
        }
        require((access + trunk).all { Regex("[A-Za-z0-9_.:-]{1,64}").matches(it) }) {
            "اسم أحد المنافذ غير صالح"
        }

        val prefix = "MGTIK-BRIDGE:${request.tag}:"
        val bridge = Item("/interface/bridge", mapOf(
            "name" to request.bridgeName,
            "protocol-mode" to "rstp",
            "vlan-filtering" to "no",
            "comment" to "${prefix}bridge"
        ))
        val ports = (access.map { Triple(it, request.vlanId, "access") } +
            trunk.map { Triple(it, 1, "trunk") }).mapIndexed { index, (name, pvid, role) ->
            Item("/interface/bridge/port", mapOf(
                "bridge" to request.bridgeName,
                "interface" to name,
                "pvid" to pvid.toString(),
                "ingress-filtering" to "yes",
                "frame-types" to if (role == "access") "admit-only-untagged-and-priority-tagged" else "admit-only-vlan-tagged",
                "comment" to "${prefix}port-$index"
            ))
        }
        val tagged = (listOf(request.bridgeName) + trunk).distinct().joinToString(",")
        val untagged = access.joinToString(",")
        val vlan = Item("/interface/bridge/vlan", mapOf(
            "bridge" to request.bridgeName,
            "vlan-ids" to request.vlanId.toString(),
            "tagged" to tagged,
            "untagged" to untagged,
            "comment" to "${prefix}vlan"
        ))
        return listOf(bridge) + ports + vlan + Item(
            "/interface/bridge",
            mapOf("name" to request.bridgeName, "vlan-filtering" to "yes", "comment" to "${prefix}enable")
        )
    }

    /** يمنع التنفيذ إن تعذّر إثبات أن المنافذ غير مستخدمة أو أن مسار الإدارة بعيد عنها. */
    fun validate(request: Request, state: RouterState): List<Item> {
        val plan = build(request)
        check(state.interfaces.none { it["name"] == request.bridgeName }) { "يوجد عنصر واجهة بالاسم نفسه مسبقاً" }

        val management = PortControl.managementPath(
            state.managementUsername,
            PortControl.Tables(
                sessions = state.sessions,
                arp = state.arp,
                interfaces = state.interfaces,
                hosts = state.bridgeHosts,
                vlans = state.vlanInterfaces,
                bonds = state.bonds
            )
        ) ?: error("تعذر تحديد مسار اتصال الإدارة بشكل موثوق؛ أُوقف التطبيق للحماية")

        val selected = (request.accessPorts + request.trunkPorts).map { it.trim() }
        check(selected.none { it.isEmpty() }) { "اسم منفذ فارغ" }
        check(selected.distinct().size == selected.size) { "يوجد منفذ مكرر في الخطة" }
        val interfacesByName = state.interfaces.associateBy { it["name"].orEmpty() }
        selected.forEach { port ->
            val iface = interfacesByName[port] ?: error("المنفذ $port غير موجود")
            check(iface["type"] == "ether" || iface["type"] == "wlan") {
                "المنفذ $port ليس منفذ Ethernet/WLAN مباشراً؛ لا يمكن ضمه بأمان"
            }
            check(port !in management) { "المنفذ $port يحمل اتصال الإدارة؛ مُنع تغييره" }
            check(iface["disabled"] != "true" && iface["disabled"] != "yes") { "المنفذ $port معطّل حالياً" }
            check(state.arp.none { it["interface"] == port }) { "المنفذ $port لديه أجهزة معروفة في ARP" }
            check(state.bridgeHosts.none { it["on-interface"] == port || it["interface"] == port }) { "المنفذ $port لديه أجهزة متعلمة على الجسر" }
            check(state.neighbors.none { it["interface"] == port }) { "المنفذ $port لديه جار مكتشف" }
            val masterPort = iface["master-port"].orEmpty()
            check((masterPort.isBlank() || masterPort.equals("none", ignoreCase = true)) && iface["slave"] != "true" && iface["slave"] != "yes") {
                "المنفذ $port تابع لمنفذ رئيسي في شريحة السويتش؛ لا يمكن ضمه بأمان"
            }
            check(state.bridgePorts.none { it["interface"] == port }) { "المنفذ $port عضو في جسر آخر" }
            check(state.addresses.none { it["interface"] == port }) { "المنفذ $port يحمل عنوان IP" }
            check(state.dhcpClients.none { it["interface"] == port }) { "المنفذ $port عليه عميل DHCP" }
            check(state.pppoeClients.none { it["interface"] == port }) { "المنفذ $port عليه عميل PPPoE" }
            check(state.dhcpServers.none { it["interface"] == port }) { "المنفذ $port يخدم DHCP" }
            check(state.dhcpRelays.none { it["interface"] == port }) { "المنفذ $port يستخدم DHCP Relay" }
            check(state.hotspotServers.none { it["interface"] == port }) { "المنفذ $port عليه خادم Hotspot" }
            check(state.pppoeServers.none { it["interface"] == port }) { "المنفذ $port عليه خادم PPPoE" }
            check(state.vlanInterfaces.none { it["interface"] == port }) { "المنفذ $port هو أصل لواجهة VLAN" }
            check(state.firewallRules.none { it["in-interface"] == port || it["out-interface"] == port }) {
                "المنفذ $port مستخدم في قواعد الحماية أو NAT أو التوجيه داخل الراوتر"
            }
            check(state.interfaceListMembers.none { it["interface"] == port }) { "المنفذ $port عضو في قائمة واجهات" }
            check(state.queueTrees.none { it["parent"] == port }) { "المنفذ $port أصل لشجرة طوابير" }
            val defaultUsesPort = state.routes.any { route ->
                route["dst-address"] == "0.0.0.0/0" && route["disabled"] != "true" &&
                    listOfNotNull(route["gateway"], route["immediate-gw"], route["gateway-status"])
                        .any { value -> value.split(' ', ',', '%').any { it == port } }
            }
            check(!defaultUsesPort) { "المنفذ $port مرتبط بمسار الإنترنت الافتراضي" }
        }
        return plan
    }
}
