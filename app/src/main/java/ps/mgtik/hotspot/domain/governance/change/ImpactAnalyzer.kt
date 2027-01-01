package ps.mgtik.hotspot.domain.governance.change

import ps.mgtik.hotspot.domain.governance.config.ConfigItem
import ps.mgtik.hotspot.domain.governance.config.ConfigSnapshot
import ps.mgtik.hotspot.domain.governance.config.SectionId
import ps.mgtik.hotspot.domain.governance.config.SectionStatus

/** تحليل ساكن على لقطة: لا يرى السكربتات ولا حركة المرور الفعلية، ولا ينفّذ شيئاً. */
object ImpactAnalyzer {
    val SUPPORTED = listOf(SectionId.INTERFACES, SectionId.IP_ADDRESS, SectionId.FIREWALL_FILTER, SectionId.NAT, SectionId.SERVICES, SectionId.DNS)

    fun kinds(section: SectionId): List<ChangeKind> =
        if (section == SectionId.DNS) listOf(ChangeKind.SET_DNS) else listOf(ChangeKind.DISABLE, ChangeKind.ENABLE)

    fun analyze(s: ConfigSnapshot, section: SectionId, item: ConfigItem, kind: ChangeKind, path: ManagementPath): ImpactReport {
        val affected = mutableListOf<Dependency>()
        val reasons = mutableListOf<String>()
        val missing = linkedSetOf<SectionId>()
        var risk = Risk.LOW

        fun raise(to: Risk, why: String) {
            if (to.ordinal > risk.ordinal) risk = to
            reasons += why
        }
        fun items(id: SectionId): List<ConfigItem> {
            val found = s.sections[id]
            if (found?.status == SectionStatus.FAILED || found == null) missing += id
            return found?.items.orEmpty()
        }
        fun active(id: SectionId) = items(id).filter { it.fields["disabled"] != "true" }
        fun add(id: SectionId, key: String, link: Link, why: String) { affected += Dependency(id, key, link, why) }

        val host = ipv4(path.host)

        /** العناوين على واجهة، والمسارات التي بوابتها ضمنها. */
        fun routesThrough(address: ConfigItem) {
            val cidr = address.fields["address"] ?: return
            active(SectionId.ROUTES).filter { r -> r.fields["gateway"]?.let { contains(cidr, it) } == true }
                .forEach { add(SectionId.ROUTES, it.key, Link.CONFIRMED, "بوابته ضمن $cidr") }
        }

        fun interfaceDependents(name: String, visited: MutableSet<String>) {
            if (!visited.add(name)) return
            active(SectionId.IP_ADDRESS).filter { it.fields["interface"] == name }.forEach {
                add(SectionId.IP_ADDRESS, it.key, Link.CONFIRMED, "عنوان على $name")
                routesThrough(it)
                if (host != null && it.fields["address"]?.let { c -> contains(c, path.host) } == true)
                    raise(Risk.CRITICAL, "عنوان اتصال التطبيق يمر عبر $name")
            }
            listOf(SectionId.DHCP_SERVER to "خادم DHCP", SectionId.HOTSPOT to "Hotspot").forEach { (id, what) ->
                active(id).filter { it.fields["interface"] == name }.forEach {
                    add(id, it.key, Link.CONFIRMED, "$what على $name")
                    raise(Risk.HIGH, "قد تنقطع خدمة $what")
                }
            }
            active(SectionId.ROUTES).filter { it.fields["gateway"] == name }
                .forEach { add(SectionId.ROUTES, it.key, Link.CONFIRMED, "بوابته الواجهة $name") }
            listOf(SectionId.FIREWALL_FILTER, SectionId.NAT, SectionId.MANGLE).forEach { id ->
                active(id).filter { it.fields["in-interface"] == name || it.fields["out-interface"] == name }
                    .forEach { add(id, it.key, Link.CONFIRMED, "قاعدة تذكر $name") }
            }
            active(SectionId.VLAN).filter { it.fields["interface"] == name }.forEach {
                add(SectionId.VLAN, it.key, Link.CONFIRMED, "VLAN فوق $name")
                raise(Risk.HIGH, "تتوقف شبكات VLAN المعتمدة على $name")
                interfaceDependents(it.fields["name"].orEmpty(), visited)
            }
            active(SectionId.BRIDGE_PORT).filter { it.fields["interface"] == name }.forEach {
                val bridge = it.fields["bridge"].orEmpty()
                add(SectionId.BRIDGE_PORT, it.key, Link.CONFIRMED, "منفذ في $bridge")
                val carriesManagement = host != null && active(SectionId.IP_ADDRESS).any { a ->
                    a.fields["interface"] == bridge && a.fields["address"]?.let { c -> contains(c, path.host) } == true
                }
                if (carriesManagement) raise(Risk.HIGH, "قد ينقطع الاتصال إن كان جهازك متصلاً عبر $name")
                else raise(Risk.MEDIUM, "تنقطع الأجهزة المتصلة عبر $name")
            }
        }

        when (section) {
            SectionId.INTERFACES -> interfaceDependents(item.fields["name"].orEmpty(), mutableSetOf())
            SectionId.IP_ADDRESS -> {
                routesThrough(item)
                val name = item.fields["interface"].orEmpty()
                active(SectionId.DHCP_SERVER).filter { it.fields["interface"] == name }.forEach {
                    add(SectionId.DHCP_SERVER, it.key, Link.POSSIBLE, "DHCP على الواجهة نفسها")
                    raise(Risk.HIGH, "قد تنقطع خدمة DHCP")
                }
                if (host != null && item.fields["address"]?.let { contains(it, path.host) } == true)
                    raise(Risk.CRITICAL, "هذا العنوان في شبكة اتصال التطبيق")
            }
            SectionId.FIREWALL_FILTER ->
                if (item.fields["chain"] == "input") raise(Risk.HIGH, "قاعدة input قد تؤثر على الوصول للراوتر")
                else raise(Risk.MEDIUM, "تؤثر على حركة المرور المطابقة")
            SectionId.NAT -> raise(Risk.MEDIUM, "تؤثر على ترجمة العناوين")
            SectionId.SERVICES -> {
                val name = item.fields["name"].orEmpty()
                if (kind == ChangeKind.DISABLE && (name in path.serviceNames || item.fields["port"] in path.servicePorts))
                    raise(Risk.CRITICAL, "التطبيق قد يتصل عبر خدمة $name")
                else raise(Risk.MEDIUM, "يتأثر من يستعمل $name")
            }
            SectionId.DNS -> {
                if (item.fields["allow-remote-requests"] == "true") {
                    active(SectionId.DHCP_SERVER).forEach { add(SectionId.DHCP_SERVER, it.key, Link.POSSIBLE, "قد يستعمل عملاؤه DNS الراوتر") }
                    raise(Risk.MEDIUM, "عملاء الشبكة قد يعتمدون على DNS الراوتر")
                } else raise(Risk.LOW, "يؤثر على استعلامات الراوتر نفسه")
            }
            else -> raise(Risk.UNKNOWN, "نوع غير مدعوم")
        }

        if (affected.isNotEmpty() && risk == Risk.LOW) raise(Risk.MEDIUM, "توجد إعدادات تعتمد عليه")
        val unknowns = mutableListOf("السكربتات والمجدول", "حركة المرور الفعلية")
        if (host == null) unknowns += "عنوان الاتصال اسم لا IP: تعذر تقدير قطع الاتصال"
        if (missing.isNotEmpty()) unknowns += "أقسام لم تُقرأ: " + missing.joinToString { it.path }
        // النقص لا يخفض الخطر: لا يُقال «منخفض» أو «متوسط» دون البيانات اللازمة
        if ((missing.isNotEmpty() || host == null) && risk.ordinal < Risk.HIGH.ordinal) risk = Risk.UNKNOWN
        return ImpactReport(risk, reasons.distinct(), affected.distinct(), unknowns)
    }

    private fun ipv4(text: String): Long? {
        val parts = text.split('.')
        if (parts.size != 4) return null
        return parts.fold(0L) { acc, p -> (acc shl 8) or (p.toIntOrNull()?.takeIf { it in 0..255 } ?: return null).toLong() }
    }

    private fun contains(cidr: String, address: String): Boolean {
        val base = ipv4(cidr.substringBefore('/')) ?: return false
        val bits = cidr.substringAfter('/', "32").toIntOrNull()?.takeIf { it in 0..32 } ?: return false
        val target = ipv4(address) ?: return false
        val mask = if (bits == 0) 0L else (0xFFFFFFFFL shl (32 - bits)) and 0xFFFFFFFFL
        return (base and mask) == (target and mask)
    }
}
