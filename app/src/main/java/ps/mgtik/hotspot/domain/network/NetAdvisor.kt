package ps.mgtik.hotspot.domain.network

enum class Severity { CRITICAL, WARNING, INFO }

enum class FindingCode {
    FAILOVER_STUCK, DEAD_WAN_IN_BALANCE, PINNED_TO_DOWN_WAN, HOTSPOT_OFF_OPEN, IMBALANCE,
    WAN_NO_NAT, FASTTRACK_WITH_BALANCER, POOL_NEAR_FULL, IP_CONFLICT, FLAPPING, ERRORS, NO_DNS
}

sealed interface Fix {
    data class SetExcluded(val hotspotIface: String, val excluded: Set<String>) : Fix
    data class EnableHotspot(val server: HotspotServer) : Fix
}

data class Finding(val code: FindingCode, val severity: Severity, val subject: String, val value: Long = 0, val fix: Fix? = null)

/** تشخيص من أدلة مقروءة فقط. كل إصلاح مقترح يمر بفحص الأمان والتأكيد قبل التنفيذ. */
object NetAdvisor {
    private val DOWN = setOf(WanState.LINK_DOWN, WanState.NO_ADDRESS, WanState.GATEWAY_DOWN, WanState.NO_INTERNET)

    fun isDown(state: WanState?) = state in DOWN

    fun diagnose(monitor: MonitorState, lan: LanSnapshot?, rateHistory: Map<String, List<IfRate>>): List<Finding> {
        val snapshot = monitor.last ?: return emptyList()
        val raw = snapshot.raw
        val out = ArrayList<Finding>()

        snapshot.wans.filter { it.isActiveDefault && isDown(monitor.wanStates[it.iface]) }
            .forEach { out += Finding(FindingCode.FAILOVER_STUCK, Severity.CRITICAL, it.iface) }

        val servers = snapshot.interfaces.flatMap { it.hotspots }
        for (server in servers.filter { !it.disabled }.distinctBy { it.iface }) {
            val excluded = WanPlanner.excludedFor(raw.mangle, server.iface)
            val balanced = WanPlanner.balancedWans(snapshot, server.iface)
            balanced.filter { it !in excluded && isDown(monitor.wanStates[it]) }.forEach { dead ->
                val wanted = excluded + dead
                val possible = WanPlanner.plan(snapshot, server.iface, wanted, "check") is WanPlanner.Plan.Apply
                out += Finding(
                    FindingCode.DEAD_WAN_IN_BALANCE, Severity.CRITICAL, "$dead → ${server.iface}",
                    fix = if (possible) Fix.SetExcluded(server.iface, wanted) else null
                )
            }
            val remaining = balanced - excluded
            if (excluded.isNotEmpty() && remaining.isNotEmpty() && remaining.all { isDown(monitor.wanStates[it]) }) {
                out += Finding(FindingCode.PINNED_TO_DOWN_WAN, Severity.CRITICAL, server.iface, fix = Fix.SetExcluded(server.iface, emptySet()))
            }
            // اختلال: حصة كل مزود من التنزيل عبر آخر القراءات مقابل حصة متساوية
            val live = remaining.filter { monitor.wanStates[it] == WanState.ONLINE }
            if (live.size >= 2 && excluded.isEmpty()) {
                val sums = live.associateWith { wan -> rateHistory[wan].orEmpty().takeLast(12).sumOf { it.rxBps } }
                val total = sums.values.sum()
                val samples = live.minOf { rateHistory[it].orEmpty().size }
                if (samples >= 12 && total / 12 > 5_000_000) {
                    val low = sums.minByOrNull { it.value }!!
                    val share = low.value * 100 / total
                    if (share < 100 / live.size / 3) out += Finding(FindingCode.IMBALANCE, Severity.WARNING, low.key, share)
                }
            }
        }

        servers.filter { it.disabled && raw.dhcpServers.any { d -> d.text("interface") == it.iface && !d.flag("disabled") } }
            .forEach { out += Finding(FindingCode.HOTSPOT_OFF_OPEN, Severity.WARNING, "${it.name} · ${it.iface}", fix = Fix.EnableHotspot(it)) }

        // src-nat على منفذ المزود ترجمة صحيحة أيضاً
        val masquerade = (raw.nat + raw.srcNat).filter { it.text("action") in setOf("masquerade", "src-nat") && !it.flag("disabled") }
        val generic = masquerade.any { it.text("out-interface").isBlank() }
        if (!generic) snapshot.wans.filter { w -> masquerade.none { it.text("out-interface") == w.iface } }
            .forEach { out += Finding(FindingCode.WAN_NO_NAT, Severity.INFO, it.iface) }

        val balancer = raw.mangle.any {
            !it.flag("disabled") && (it.text("per-connection-classifier").isNotBlank() || it.text("nth").isNotBlank())
        }
        if (balancer && raw.fasttrack.any { !it.flag("disabled") }) out += Finding(FindingCode.FASTTRACK_WITH_BALANCER, Severity.WARNING, "")

        lan?.pools?.filter { it.percent >= 90 }?.forEach { out += Finding(FindingCode.POOL_NEAR_FULL, Severity.WARNING, it.name, it.percent.toLong()) }
        lan?.conflicts?.forEach { out += Finding(FindingCode.IP_CONFLICT, Severity.WARNING, it) }
        if (lan != null && lan.dnsServers.isEmpty()) out += Finding(FindingCode.NO_DNS, Severity.WARNING, "")

        val recent = monitor.events.filter { snapshot.atMs - it.atMs <= 10 * 60_000 }
        recent.filter { it.kind == NetEventKind.LINK_DOWN || it.kind == NetEventKind.FLAPPED }.groupBy { it.iface }
            .mapValues { (_, list) -> list.sumOf { maxOf(it.count, 1L) } }.filterValues { it >= 3 }
            .forEach { (iface, n) -> out += Finding(FindingCode.FLAPPING, Severity.WARNING, iface, n) }
        recent.filter { it.kind == NetEventKind.ERRORS_RISING }.groupBy { it.iface }
            .forEach { (iface, list) -> out += Finding(FindingCode.ERRORS, Severity.WARNING, iface, list.sumOf { it.count }) }

        return out.sortedBy { it.severity }
    }
}
