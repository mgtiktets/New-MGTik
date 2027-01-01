package ps.mgtik.hotspot.domain.network

/** اكتشاف WAN والدمج القائم من لقطة [NetAnalyzer]. قراءة فقط، وما لا دليل عليه يُذكر كغير معروف. */
object WanDiscovery {
    enum class Kind { PPPOE, DHCP, STATIC, UNKNOWN }
    enum class Method { PCC, NTH, ECMP, CUSTOM }
    enum class Role { BALANCED, BACKUP, ACTIVE_DEFAULT, DISABLED, UNKNOWN }
    enum class Confidence { CONFIRMED, INFERRED, UNKNOWN }

    data class Line(
        val iface: String, val kind: Kind, val vlanId: String?, val dependsOn: List<String>, val label: String?,
        val address: String?, val gateway: String?, val running: Boolean, val table: String?,
        val natIds: List<String>, val mangleIds: List<String>, val routeIds: List<String>,
        val role: Role, val sharePercent: Int?, val confidence: Confidence, val evidence: List<Evidence>
    )
    data class Report(val lines: List<Line>, val methods: Set<Method>, val conflicts: List<String>, val unknowns: List<String>) {
        fun toText(): String = buildString {
            appendLine("طريقة الدمج: " + methods.joinToString(" + ").ifEmpty { "لم يُعثر على دليل" })
            lines.forEach { l ->
                appendLine("\n${l.iface} [${l.kind}${l.vlanId?.let { " VLAN $it" }.orEmpty()}] ${l.label.orEmpty()}")
                appendLine("  IP=${l.address ?: "؟"} GW=${l.gateway ?: "؟"} running=${l.running} يعتمد على=${l.dependsOn}")
                appendLine("  الدور=${l.role} الحصة=${l.sharePercent?.let { "$it%" } ?: "؟"} الجدول=${l.table ?: "-"} الثقة=${l.confidence}")
                appendLine("  أدلة=${l.evidence} NAT=${l.natIds} Mangle=${l.mangleIds} Routes=${l.routeIds}")
            }
            appendLine("\nالتعارضات:"); conflicts.forEach { appendLine("- $it") }
            appendLine("غير محدد:"); unknowns.forEach { appendLine("- $it") }
        }
    }

    fun discover(snapshot: NetSnapshot): Report {
        val raw = snapshot.raw
        val conflicts = mutableListOf<String>()
        val unknowns = mutableListOf<String>()
        fun List<Row>.on() = filter { !it.flag("disabled") && !it.flag("invalid") }
        val mangle = raw.mangle.on()
        val own = mangle.filter { it.text("comment").startsWith("${WanPlanner.TAG}|") }
        val base = mangle - own.toSet()
        val pcc = base.filter { it.text("per-connection-classifier").isNotBlank() }
        val nth = base.filter { it.text("nth").isNotBlank() }
        val routing = base.filter { it.text("action") == "mark-routing" }
        val defaults = raw.routes.on().filter { it.text("dst-address") == "0.0.0.0/0" }
        val ecmp = defaults.filter { ',' in it.text("gateway") }

        val methods = buildSet {
            if (pcc.isNotEmpty()) add(Method.PCC)
            if (nth.isNotEmpty()) add(Method.NTH)
            if (ecmp.isNotEmpty()) add(Method.ECMP)
            if (isEmpty() && (routing.isNotEmpty() || raw.routeRules.on().isNotEmpty())) add(Method.CUSTOM)
        }
        if (methods.size > 1) conflicts += "أكثر من نظام توزيع: ${methods.joinToString()}"

        // شذوذ المسارات: يُفحص الجدول كله لا المسارات الافتراضية الصحيحة وحدها
        val static = raw.routes.on().filter { !it.flag("dynamic") && !it.flag("connect") }
        static.filter { it.text("dst-address") == "0.0.0.0/32" }
            .forEach { conflicts += "المسار ${it.text(".id")}: الوجهة 0.0.0.0/32 ويبدو أنها خطأ بدل 0.0.0.0/0" }
        static.filter { "unreachable" in it.text("gateway-status") }
            .forEach { conflicts += "المسار ${it.text(".id")}: البوابة ${it.text("gateway")} غير قابلة للوصول" }
        static.groupBy { listOf(it.text("dst-address"), it.text("gateway"), it.text("routing-mark"), it.text("distance")) }
            .values.filter { it.size > 1 }.forEach { g -> conflicts += "مسارات مكررة: ${g.map { it.text(".id") }}" }
        val dhcpGateways = raw.dhcpClients.on().map { it.text("gateway") }.filter { it.isNotBlank() }
        static.filter { it.text("gateway") in dhcpGateways }
            .forEach { conflicts += "المسار ${it.text(".id")}: بوابة DHCP مكتوبة يدوياً وقد تتغير" }
        val marks = static.mapNotNull { NetAnalyzer.tableOf(it) }.distinct()
        if (marks.isNotEmpty() && routing.isEmpty() && raw.routeRules.on().isEmpty() && "/ip/firewall/mangle" !in raw.unavailable)
            conflicts += "جداول $marks بلا قواعد mark-routing مفعّلة توجّه إليها"

        // علامة الاتصال ← واجهة المزود
        val markWan = routing.mapNotNull { r ->
            val wan = snapshot.wans.firstOrNull { it.routingTable == r.text("new-routing-mark") }
            if (wan == null) null else r.text("connection-mark").takeIf { it.isNotBlank() }?.let { it to wan.iface }
        }.toMap()
        routing.map { it.text("new-routing-mark") }.distinct()
            .filter { m -> defaults.none { NetAnalyzer.tableOf(it) == m } }
            .forEach { conflicts += "علامة توجيه $it بلا مسار افتراضي" }

        // الأوزان: فقط من مجموعة PCC واحدة مكتملة ومعروفة الوجهة
        var shares = emptyMap<String, Int>()
        val groups = pcc.groupBy { listOf(it.text("chain"), it.text("in-interface"), it.text("in-interface-list"), it.text("dst-address"), it.text("protocol")) }
        groups.values.forEach { g ->
            val parts = g.map { it.text("per-connection-classifier").substringAfter(':') }
            val total = parts.first().substringBefore('/').toIntOrNull()
            val complete = total != null && parts.all { it.substringBefore('/') == "$total" } &&
                parts.mapNotNull { it.substringAfter('/').toIntOrNull() }.sorted() == (0 until total).toList()
            if (!complete) conflicts += "مجموعة PCC ناقصة أو مكررة: ${g.map { it.text(".id") }}"
            val wans = g.map { markWan[it.text("new-connection-mark")] }
            if (complete && groups.size == 1 && wans.all { it != null })
                shares = wans.filterNotNull().groupingBy { it }.eachCount().mapValues { it.value * 100 / total!! }
        }
        if (pcc.isNotEmpty() && shares.isEmpty()) unknowns += "أوزان PCC (مجموعات متعددة أو ناقصة أو علامات غير مربوطة)"
        if (nth.isNotEmpty()) unknowns += "أوزان NTH: تعتمد على ترتيب العدادات ولا تُستنتج هنا"

        base.groupBy { it - setOf(".id", ".nextid", "comment", "bytes", "packets") }.values.filter { it.size > 1 }
            .forEach { g -> conflicts += "قواعد Mangle متطابقة: ${g.map { it.text(".id") }}" }
        if ((pcc + nth).isNotEmpty() && raw.fasttrack.on().isNotEmpty()) conflicts += "FastTrack مفعّل مع توزيع عبر Mangle"

        val balancedMarks = (pcc + nth).map { it.text("new-connection-mark") }.filter { it.isNotBlank() }.distinct()
        balancedMarks.filter { it !in markWan }.forEach { unknowns += "علامة الاتصال $it: لم يُعرف خطها" }
        val balanced = balancedMarks.mapNotNull { markWan[it] }.toSet()
        val mainMin = defaults.filter { NetAnalyzer.tableOf(it) == null }.minOfOrNull { it["distance"]?.toIntOrNull() ?: 1 }

        val lines = snapshot.wans.map { wan ->
            val i = snapshot.interfaces.first { it.name == wan.iface }
            val pppoe = raw.pppoeClients.on().firstOrNull { it.text("name") == i.name }
            val dhcp = raw.dhcpClients.on().firstOrNull { it.text("interface") == i.name }
            val carrier = pppoe?.text("interface")
            val vlan = raw.vlans.firstOrNull { it.text("name") == (carrier ?: i.name) }
            val kind = when {
                pppoe != null -> Kind.PPPOE
                dhcp != null -> Kind.DHCP
                i.address != null && "/ip/dhcp-client" !in raw.unavailable && "/interface/pppoe-client" !in raw.unavailable -> Kind.STATIC
                else -> Kind.UNKNOWN
            }
            val nat = (raw.nat + raw.srcNat).on().filter { it.text("out-interface") == i.name }.map { it.text(".id") }
            if (nat.isEmpty()) unknowns += "${i.name}: لا قاعدة NAT باسم الواجهة (قد تكون عبر list أو بلا out-interface)"
            val marks = markWan.filterValues { it == i.name }.keys
            val routes = defaults.filter { r ->
                NetAnalyzer.tableOf(r)?.let { it == wan.routingTable } ?: (wan.gateway != null && r.text("gateway") == wan.gateway || r.text("gateway") == i.name)
            }
            val inEcmp = ecmp.any { r -> r.text("gateway").split(',').any { it == wan.gateway || it == i.name } }
            val mainRoutes = routes.filter { NetAnalyzer.tableOf(it) == null }
            val role = when {
                i.disabled -> Role.DISABLED
                i.name in balanced || inEcmp -> Role.BALANCED
                wan.isActiveDefault -> Role.ACTIVE_DEFAULT
                mainMin != null && mainRoutes.isNotEmpty() && mainRoutes.all { (it["distance"]?.toIntOrNull() ?: 1) > mainMin } -> Role.BACKUP
                else -> Role.UNKNOWN
            }
            Line(
                iface = i.name, kind = kind, vlanId = vlan?.get("vlan-id"),
                dependsOn = listOfNotNull(carrier, vlan?.get("interface")),
                label = (pppoe?.get("comment") ?: dhcp?.get("comment") ?: raw.interfaces.firstOrNull { it.text("name") == i.name }?.get("comment")),
                address = i.address, gateway = wan.gateway, running = i.running, table = wan.routingTable,
                natIds = nat,
                mangleIds = mangle.filter { it.text("new-connection-mark") in marks || it.text("connection-mark") in marks || it.text("in-interface") == i.name }.map { it.text(".id") },
                routeIds = routes.map { it.text(".id") },
                role = role, sharePercent = shares[i.name],
                confidence = if (pppoe != null || dhcp != null || wan.isActiveDefault) Confidence.CONFIRMED else Confidence.INFERRED,
                evidence = i.evidence
            )
        }
        snapshot.interfaces.filter { it.role == IfRole.UNKNOWN }.forEach { unknowns += "${it.name}: دور غير محدد ${it.evidence}" }
        raw.unavailable.forEach { unknowns += "تعذرت قراءة $it" }
        if (own.isNotEmpty()) unknowns += "${own.size} قواعد استثناء من MGTik موجودة ولم تدخل في الأوزان"
        if (base.any { it.text("action") == "jump" }) unknowns += "توجد سلاسل jump لم يُتتبّع تسلسلها"
        unknowns += "وصول الإنترنت الفعلي وسكربتات/Netwatch للـ Failover لم تُفحص"
        return Report(lines, methods, conflicts, unknowns)
    }
}
