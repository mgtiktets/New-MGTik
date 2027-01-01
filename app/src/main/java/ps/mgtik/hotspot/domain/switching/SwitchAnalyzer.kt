package ps.mgtik.hotspot.domain.switching

/** تحليل نقي لقراءات RouterOS. لا يملأ قيمة غائبة ولا يستنتج Loop من حجم الحركة. */
object SwitchAnalyzer {

    fun analyze(raw: SwitchRaw, atMs: Long): SwitchSnapshot {
        val interfaces = raw.interfaces.data.byName()
        val monitor = raw.monitor.data.byName()
        val traffic = raw.traffic.data.byName()
        val bridgePorts = raw.bridgePorts.data.associateBy { it["interface"].orEmpty() }
        // ردود monitor قد تخلو من اسم المنفذ؛ ترتيبها يطابق ترتيب الأرقام المرسلة
        val portMonitor = raw.bridgePortMonitor.data.mapIndexed { index, row ->
            (row["interface"] ?: raw.bridgePorts.data.getOrNull(index)?.get("interface")).orEmpty() to row
        }.toMap()
        val macs = macs(raw)
        val vlans = vlans(raw)
        val macsByPort = macs.groupBy { it.port }
        val neighbors = raw.neighbors.data.flatMap { n ->
            // RouterOS يعيد "ether2,bridge1" لمنافذ الجسر
            n["interface"].orEmpty().split(',').map { it.trim() to (n["identity"] ?: n["mac-address"].orEmpty()) }
        }.filter { it.first.isNotEmpty() && it.second.isNotEmpty() }.toMap()

        val ports = raw.ethernet.data.mapNotNull { eth ->
            val name = eth["name"] ?: return@mapNotNull null
            val iface = interfaces[name].orEmpty()
            val mon = monitor[name].orEmpty()
            val bp = bridgePorts[name]
            val pm = portMonitor[name].orEmpty()
            val link = mon["status"]?.let { it == "link-ok" }
            SwitchPort(
                name = name,
                comment = eth["comment"] ?: iface["comment"],
                disabled = eth.flag("disabled") == true,
                linkUp = link,
                speedMbps = if (link == true) parseSpeed(mon["rate"]) else null,
                fullDuplex = if (link == true) mon.flag("full-duplex") else null,
                autoNegotiation = mon["auto-negotiation"],
                rxBps = traffic[name]?.num("rx-bits-per-second"),
                txBps = traffic[name]?.num("tx-bits-per-second"),
                rxErrors = iface.num("rx-error"),
                txErrors = iface.num("tx-error"),
                drops = sumOrNull(iface.num("rx-drop"), iface.num("tx-drop"), iface.num("tx-queue-drop")),
                linkDowns = iface.num("link-downs"),
                bridge = bp?.get("bridge"),
                pvid = bp?.get("pvid")?.toIntOrNull(),
                hwOffload = pm.flag("hw-offload") ?: pm["hw-offload-group"]?.let { true },
                poe = mon["poe-out-status"] ?: eth["poe-out"],
                stpRole = pm["role"],
                loopProtectStatus = eth["loop-protect-status"],
                taggedVlans = vlans.filter { name in it.tagged }.map { it.id },
                untaggedVlans = vlans.filter { name in it.untagged }.map { it.id },
                macCount = macsByPort[name]?.map { it.mac }?.distinct()?.size ?: 0,
                neighbor = neighbors[name]
            )
        }

        val monitorById = raw.bridgeMonitor.data
        val bridges = raw.bridges.data.mapIndexedNotNull { index, b ->
            val name = b["name"] ?: return@mapIndexedNotNull null
            // ردود monitor قد تخلو من الاسم؛ ترتيبها يطابق ترتيب الأرقام المرسلة
            val m = monitorById.firstOrNull { it["name"] == name } ?: monitorById.getOrNull(index).orEmpty()
            StpBridge(
                name = name,
                protocol = b["protocol-mode"],
                vlanFiltering = b.flag("vlan-filtering") == true,
                isRoot = m.flag("root-bridge"),
                rootBridgeId = m["root-bridge-id"],
                rootPort = m["root-port"],
                topologyChanges = m.num("topology-changes") ?: m.num("topology-change-count")
            )
        }

        return SwitchSnapshot(
            atMs = atMs,
            board = raw.resource.data.firstOrNull()?.get("board-name"),
            version = raw.resource.data.firstOrNull()?.get("version"),
            switchChips = raw.switchChip.data.mapNotNull { it["type"] },
            ports = ports,
            macs = macs,
            vlans = vlans,
            bridges = bridges,
            capabilities = capabilities(raw),
            serial = raw.routerboard.data.firstOrNull()?.get("serial-number"),
            neighbors = neighborDevices(raw)
        )
    }

    private fun neighborDevices(raw: SwitchRaw): List<NeighborDevice> = raw.neighbors.data.mapNotNull { n ->
        // المنفذ الفعلي أولاً في "ether2,bridge1"
        val port = n["interface"]?.substringBefore(',')?.trim()?.ifEmpty { null } ?: return@mapNotNull null
        NeighborDevice(
            identity = n["identity"]?.ifEmpty { null },
            platform = n["platform"]?.ifEmpty { null },
            board = n["board"]?.ifEmpty { null },
            version = n["version"]?.ifEmpty { null },
            address = n["address"]?.ifEmpty { null },
            mac = n.mac().ifEmpty { null },
            port = port,
            discoveredBy = n["discovered-by"]?.ifEmpty { null }
        )
    }.distinctBy { "${it.mac ?: it.title}|${it.port}" }.sortedBy { it.title.lowercase() }

    private fun macs(raw: SwitchRaw): List<MacEntry> {
        val leases = raw.leases.data.associateBy { it.mac() }
        val arp = raw.arp.data.associateBy { it.mac() }
        val neighbors = raw.neighbors.data.associateBy { it.mac() }
        return raw.hosts.data.mapNotNull { h ->
            val mac = h.mac()
            // local = عنوان المنفذ نفسه في الراوتر، لا جهاز متصل
            if (mac.isEmpty() || h.flag("local") == true) return@mapNotNull null
            val port = h["on-interface"] ?: h["interface"] ?: return@mapNotNull null
            MacEntry(
                mac = mac,
                vid = h["vid"]?.toIntOrNull(),
                bridge = h["bridge"],
                port = port,
                dynamic = h.flag("dynamic") != false,
                ip = leases[mac]?.get("address") ?: arp[mac]?.get("address") ?: neighbors[mac]?.get("address"),
                name = leases[mac]?.get("host-name") ?: leases[mac]?.get("comment") ?: neighbors[mac]?.get("identity")
            )
        }.distinctBy { it.key + "|" + it.port }
    }

    /** العضوية الفعلية (current-*) أدق من المكوّنة؛ صف واحد قد يحمل عدة VLAN ("10,20" أو "10-12"). */
    private fun vlans(raw: SwitchRaw): List<VlanEntry> {
        val filtering = raw.bridges.data.associate { it["name"].orEmpty() to it.flag("vlan-filtering") }
        return raw.vlans.data.filter { it.flag("disabled") != true }.flatMap { row ->
            val bridge = row["bridge"].orEmpty()
            val tagged = list(row["current-tagged"]).ifEmpty { list(row["tagged"]) }
            val untagged = list(row["current-untagged"]).ifEmpty { list(row["untagged"]) }
            parseVlanIds(row["vlan-ids"]).map { VlanEntry(it, bridge, tagged, untagged, filtering[bridge]) }
        }.groupBy { it.bridge to it.id }.map { (key, rows) ->
            VlanEntry(key.second, key.first, rows.flatMap { it.tagged }.distinct(), rows.flatMap { it.untagged }.distinct(), rows.first().filtering)
        }.sortedWith(compareBy({ it.bridge }, { it.id }))
    }

    fun parseVlanIds(text: String?): List<Int> = list(text).flatMap { part ->
        val from = part.substringBefore('-').toIntOrNull() ?: return@flatMap emptyList()
        val to = if ('-' in part) part.substringAfter('-').toIntOrNull() ?: from else from
        if (from !in 1..4094 || to !in from..4094) emptyList() else (from..to).toList()
    }

    fun parseSpeed(rate: String?): Int? {
        val m = Regex("""^([\d.]+)\s*([MG])bps""", RegexOption.IGNORE_CASE).find(rate?.trim().orEmpty()) ?: return null
        val value = m.groupValues[1].toDoubleOrNull() ?: return null
        return (value * if (m.groupValues[2].equals("G", true)) 1000 else 1).toInt()
    }

    private fun capabilities(raw: SwitchRaw): Map<Capability, CapabilityStatus> {
        fun status(t: TableRead, emptyMeans: CapabilityStatus = CapabilityStatus.SUPPORTED) = when (t) {
            is TableRead.Ok -> if (t.rows.isEmpty()) emptyMeans else CapabilityStatus.SUPPORTED
            TableRead.Unsupported -> CapabilityStatus.UNSUPPORTED
            TableRead.Denied -> CapabilityStatus.PERMISSION_REQUIRED
            TableRead.NotTried -> CapabilityStatus.NOT_TESTED
        }
        val bridged = raw.bridges.data.isNotEmpty()
        val noBridge = raw.bridges is TableRead.Ok && !bridged
        fun needsBridge(value: CapabilityStatus) = if (noBridge) CapabilityStatus.NOT_CONFIGURED else value
        val stpOn = raw.bridges.data.any { (it["protocol-mode"] ?: "rstp") != "none" }
        val loop = raw.ethernet.data.any { "loop-protect" in it || "loop-protect-status" in it }
        val snmp = raw.snmp.data.firstOrNull()?.flag("enabled")
        return mapOf(
            Capability.PORTS to status(raw.ethernet, CapabilityStatus.UNKNOWN),
            Capability.LINK_MONITOR to status(raw.monitor, CapabilityStatus.UNKNOWN),
            Capability.TRAFFIC to status(raw.traffic, CapabilityStatus.UNKNOWN),
            Capability.MAC_TABLE to needsBridge(status(raw.hosts)),
            Capability.BRIDGE_VLAN to needsBridge(
                if (raw.vlans is TableRead.Ok && raw.bridges.data.none { it.flag("vlan-filtering") == true }) CapabilityStatus.NOT_CONFIGURED
                else status(raw.vlans)
            ),
            Capability.STP to needsBridge(if (bridged && !stpOn) CapabilityStatus.NOT_CONFIGURED else status(raw.bridgeMonitor, CapabilityStatus.UNKNOWN)),
            Capability.NEIGHBORS to status(raw.neighbors),
            Capability.SWITCH_CHIP to status(raw.switchChip, CapabilityStatus.UNSUPPORTED),
            Capability.LOOP_PROTECT to when {
                raw.ethernet !is TableRead.Ok -> status(raw.ethernet)
                loop -> CapabilityStatus.SUPPORTED
                else -> CapabilityStatus.UNKNOWN
            },
            // لا مسار تعديل في هذا الإصدار، فلا يُدّعى دعمه
            Capability.VLAN_CONFIG to CapabilityStatus.NOT_TESTED,
            Capability.SNMP to when {
                snmp == true -> CapabilityStatus.SUPPORTED
                snmp == false -> CapabilityStatus.NOT_CONFIGURED
                else -> status(raw.snmp, CapabilityStatus.UNKNOWN)
            }
        )
    }

    /**
     * تنبيهات من الحالة الحالية، ومن مقارنتها بالقراءة السابقة حين توجد.
     * العدادات تراكمية منذ إقلاع الراوتر، لذا يُنبَّه على زيادتها لا على قيمتها.
     */
    fun alerts(now: SwitchSnapshot, previous: SwitchSnapshot?, knownMacs: Map<String, String>? = null): List<SwitchAlert> {
        val out = ArrayList<SwitchAlert>()
        val before = previous?.ports?.associateBy { it.name }.orEmpty()
        for (p in now.ports) {
            val old = before[p.name]
            if (p.loopProtectStatus == "disable") out += SwitchAlert(AlertCode.LOOP_PROTECT_TRIGGERED, Confidence.CONFIRMED, p.name)
            if (increased(old?.linkDowns, p.linkDowns)) out += SwitchAlert(AlertCode.LINK_FLAPPING, Confidence.CONFIRMED, p.name, p.linkDowns.toString())
            if (increased(sumOrNull(old?.rxErrors, old?.txErrors), sumOrNull(p.rxErrors, p.txErrors)))
                out += SwitchAlert(AlertCode.ERRORS_RISING, Confidence.CONFIRMED, p.name, sumOrNull(p.rxErrors, p.txErrors).toString())
            val speed = p.speedMbps
            val oldSpeed = old?.speedMbps
            when {
                speed != null && oldSpeed != null && speed < oldSpeed ->
                    out += SwitchAlert(AlertCode.SPEED_DROPPED, Confidence.CONFIRMED, p.name, "$oldSpeed → $speed")
                // قد يكون الطرف الآخر لا يدعم أكثر، فهي معلومة لا عطل
                speed != null && speed < 1000 -> out += SwitchAlert(AlertCode.LOW_SPEED, Confidence.INFO, p.name, speed.toString())
            }
        }
        // المواضع المحفوظة (إن مُرّرت) تسبق القراءة السابقة؛ خريطة فارغة = خط أساس بلا تنبيه
        val oldMacs = knownMacs ?: previous?.macs?.associate { it.key to it.port }.orEmpty()
        if (oldMacs.isNotEmpty()) for (m in now.macs) {
            val oldPort = oldMacs[m.key]
            if (oldPort == null) out += SwitchAlert(AlertCode.MAC_NEW, Confidence.INFO, m.name ?: m.mac, m.port)
            else if (oldPort != m.port) out += SwitchAlert(AlertCode.MAC_MOVED, Confidence.SUSPECTED, m.name ?: m.mac, "$oldPort → ${m.port}")
        }
        if (previous != null) {
            val oldBridges = previous.bridges.associateBy { it.name }
            for (b in now.bridges) {
                val old = oldBridges[b.name] ?: continue
                if (old.rootBridgeId != null && b.rootBridgeId != null && old.rootBridgeId != b.rootBridgeId)
                    out += SwitchAlert(AlertCode.ROOT_CHANGED, Confidence.CONFIRMED, b.name, b.rootBridgeId)
                if (increased(old.topologyChanges, b.topologyChanges))
                    out += SwitchAlert(AlertCode.TOPOLOGY_CHANGED, Confidence.CONFIRMED, b.name, b.topologyChanges.toString())
            }
        }
        // مستند إلى ما يعلنه المنفذ فعلاً، لا إلى افتراض عن الشريحة
        val filtering = now.bridges.filter { it.vlanFiltering }.map { it.name }.toSet()
        now.ports.filter { it.bridge in filtering && it.hwOffload == false }
            .forEach { out += SwitchAlert(AlertCode.VLAN_NO_HW_OFFLOAD, Confidence.INFO, it.name) }
        return out
    }

    fun health(snapshot: SwitchSnapshot, alerts: List<SwitchAlert>): SwitchHealth {
        val needed = listOf(Capability.PORTS, Capability.LINK_MONITOR)
        return when {
            alerts.any { it.code == AlertCode.LOOP_PROTECT_TRIGGERED } -> SwitchHealth.CRITICAL
            alerts.any { it.confidence != Confidence.INFO } -> SwitchHealth.WARNING
            needed.any { snapshot.capabilities[it] != CapabilityStatus.SUPPORTED } -> SwitchHealth.UNKNOWN
            else -> SwitchHealth.HEALTHY
        }
    }

    private fun increased(old: Long?, new: Long?) = old != null && new != null && new > old
    private fun sumOrNull(vararg values: Long?): Long? = values.filterNotNull().takeIf { it.isNotEmpty() }?.sum()
    private fun list(text: String?): List<String> = text?.split(',')?.map { it.trim() }?.filter { it.isNotEmpty() }.orEmpty()
    private fun List<Row>.byName() = associateBy { it["name"].orEmpty() }
    private fun Row.mac() = this["mac-address"]?.uppercase().orEmpty()
    private fun Row.num(key: String): Long? = this[key]?.toLongOrNull()
    private fun Row.flag(key: String): Boolean? = when (this[key]) {
        "true", "yes" -> true
        "false", "no" -> false
        else -> null
    }
}
