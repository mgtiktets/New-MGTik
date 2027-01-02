package ps.mgtik.hotspot.discovery.id

enum class DeviceKind { ROUTER, ACCESS_POINT, REPEATER, SWITCH, CAMERA, SMARTPHONE, LAPTOP, COMPUTER, PRINTER, IOT, NETWORK_CONTROLLER, UNKNOWN }

enum class Op { CONTAINS, EQUALS, REGEX, PRESENT }

/** شرط على أدلة حقل معيّن (اختيارياً من مصدر معيّن). [negate]=true ⇒ يتحقق عند **عدم** تحقق الشرط. */
data class Cond(val field: Field, val op: Op, val arg: String = "", val source: EvSource? = null, val negate: Boolean = false) {
    private val rx: Regex? = if (op == Op.REGEX) Regex(arg, RegexOption.IGNORE_CASE) else null
    fun matches(facts: List<Fact>): Boolean {
        val hit = facts.any { f ->
            f.status != FactStatus.UNAVAILABLE && f.field == field && (source == null || f.source == source) && f.value != null && when (op) {
                Op.CONTAINS -> f.value.contains(arg, ignoreCase = true)
                Op.EQUALS -> f.value.equals(arg, ignoreCase = true)
                Op.REGEX -> rx!!.containsMatchIn(f.value)
                Op.PRESENT -> true
            }
        }
        return hit != negate
    }
}

/**
 * قاعدة تصنيف: تتحقق حين تتحقق كل شروطها. [weight] 0..1 قوة الدليل. لا قاعدة هنا شرطها «الشركة وحدها»
 * (يُمنع في [RuleSet.validate]): الشركة قد تُستعمل شرطاً مساعداً فقط بجانب دليل غير الشركة.
 */
data class ClassRule(val id: String, val kind: DeviceKind, val weight: Double, val conds: List<Cond>, val why: String = "")

class RuleSet(val rules: List<ClassRule>) {
    init { validate(rules) }

    companion object {
        fun validate(rules: List<ClassRule>) {
            for (r in rules) {
                require(r.weight in 0.0..1.0) { "rule ${r.id}: weight out of range" }
                require(r.conds.isNotEmpty()) { "rule ${r.id}: no conditions" }
                require(r.conds.any { it.field != Field.VENDOR }) { "rule ${r.id}: vendor-only rules are forbidden" }
            }
            require(rules.map { it.id }.toSet().size == rules.size) { "duplicate rule ids" }
        }

        /**
         * صيغة نصية قابلة للتحديث من ملف: سطر لكل قاعدة `id|KIND|weight|cond;cond|why`
         * والشرط `FIELD:OP:arg` أو `FIELD:OP:arg@SOURCE` وبادئة `!` للنفي. الأسطر الفارغة وما يبدأ بـ # يُتجاهل.
         */
        fun parse(text: String): RuleSet = RuleSet(text.lineSequence().map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("#") }.map { line ->
            val p = line.split("|")
            require(p.size >= 4) { "bad rule line: $line" }
            ClassRule(p[0].trim(), DeviceKind.valueOf(p[1].trim()), p[2].trim().toDouble(), p[3].split(";").map { c ->
                var s = c.trim(); val neg = s.startsWith("!"); if (neg) s = s.drop(1)
                val src = s.substringAfter("@", "").ifEmpty { null }?.let { EvSource.valueOf(it) }
                val parts = s.substringBefore("@").split(":", limit = 3)
                Cond(Field.valueOf(parts[0]), Op.valueOf(parts[1]), parts.getOrElse(2) { "" }, src, neg)
            }, p.getOrElse(4) { "" })
        }.toList())
    }
}

data class KindCandidate(val kind: DeviceKind, val score: Double, val ruleIds: List<String>)
data class Classification(val candidates: List<KindCandidate>) {
    val top: KindCandidate? get() = candidates.firstOrNull()
    /** مرجّح فقط عندما يتقدم مرشح على الثاني بهامش واضح؛ وإلا تعارض يُعرض ولا يُحسم. */
    fun facts(): List<Fact> = candidates.filter { it.score > 0 }.map { c ->
        Fact(Field.KIND, c.kind.name, FactStatus.INFERRED, EvSource.RULE, strength = c.score, raw = c.ruleIds.joinToString(","))
    }
}

/**
 * تصنيف متعدد الأدلة: لكل نوع تُجمع قوى القواعد المتحققة بصيغة noisy-OR (1 − Π(1 − w)) فتزيد الثقة بتوافق الأدلة المستقلة
 * ولا تتجاوز 1. لا تصنيف بلا قاعدة متحققة (الشركة المعروفة وحدها = UNKNOWN).
 */
class Classifier(private val rules: RuleSet = DefaultRules.set) {
    fun classify(facts: List<Fact>): Classification {
        val byKind = HashMap<DeviceKind, MutableList<ClassRule>>()
        for (r in rules.rules) if (r.conds.all { it.matches(facts) }) byKind.getOrPut(r.kind) { ArrayList() } += r
        val cands = byKind.map { (k, rs) -> KindCandidate(k, 1.0 - rs.fold(1.0) { a, r -> a * (1.0 - r.weight) }, rs.map { it.id }) }
            .sortedByDescending { it.score }
        return Classification(cands)
    }
}

/** القواعد الافتراضية. كل قاعدة تستند إلى دليل غير الشركة، وأوزانها متحفظة (الاستدلال من الأسماء ضعيف عمداً). */
object DefaultRules {
    private fun c(f: Field, o: Op, a: String = "", s: EvSource? = null, n: Boolean = false) = Cond(f, o, a, s, n)
    private val APBOARD = "^(RB)?(cAP|wAP|mAP|SXT|LHG|DISC|QRT|NetMetal|NetBox|mANTBox)"

    val set: RuleSet = RuleSet(listOf(
        // ── UPnP (الجهاز يصف نفسه) ──
        ClassRule("upnp-igd", DeviceKind.ROUTER, 0.80, listOf(c(Field.SERVICES, Op.CONTAINS, "InternetGatewayDevice", EvSource.SSDP)), "UPnP IGD"),
        ClassRule("upnp-wlan-ap", DeviceKind.ACCESS_POINT, 0.80, listOf(c(Field.SERVICES, Op.CONTAINS, "WLANAccessPoint", EvSource.SSDP))),
        ClassRule("upnp-printer", DeviceKind.PRINTER, 0.85, listOf(c(Field.SERVICES, Op.CONTAINS, "Printer", EvSource.SSDP))),
        // ── mDNS ──
        ClassRule("mdns-printer", DeviceKind.PRINTER, 0.80, listOf(c(Field.SERVICES, Op.REGEX, "_(ipp|printer|pdl-datastream)\\._tcp", EvSource.MDNS))),
        ClassRule("mdns-rtsp", DeviceKind.CAMERA, 0.45, listOf(c(Field.SERVICES, Op.REGEX, "_(rtsp|axis-video)\\._tcp", EvSource.MDNS)), "RTSP قد يكون NAS/مشغّل"),
        ClassRule("mdns-cast", DeviceKind.IOT, 0.55, listOf(c(Field.SERVICES, Op.REGEX, "_(googlecast|hap|homekit)\\._tcp", EvSource.MDNS))),
        ClassRule("mdns-companion", DeviceKind.SMARTPHONE, 0.35, listOf(c(Field.SERVICES, Op.CONTAINS, "_companion-link._tcp", EvSource.MDNS)), "قد يكون Apple TV/Mac"),
        ClassRule("mdns-workstation", DeviceKind.COMPUTER, 0.50, listOf(c(Field.SERVICES, Op.REGEX, "_(workstation|smb|afpovertcp)\\._tcp", EvSource.MDNS))),
        // ── SNMP sysDescr ──
        ClassRule("snmp-switch", DeviceKind.SWITCH, 0.70, listOf(c(Field.FIRMWARE, Op.REGEX, "\\bswitch\\b", EvSource.SNMP))),
        ClassRule("snmp-printer", DeviceKind.PRINTER, 0.80, listOf(c(Field.FIRMWARE, Op.REGEX, "printer|laserjet|officejet", EvSource.SNMP))),
        ClassRule("snmp-ap", DeviceKind.ACCESS_POINT, 0.65, listOf(c(Field.FIRMWARE, Op.REGEX, "access point|\\bwlan ap\\b", EvSource.SNMP))),
        // ── IP Neighbor (MikroTik يعلن اللوحة) ──
        ClassRule("nbr-board-switch", DeviceKind.SWITCH, 0.90, listOf(c(Field.MODEL, Op.REGEX, "^(CRS|CSS)", EvSource.NEIGHBOR))),
        ClassRule("nbr-board-ap", DeviceKind.ACCESS_POINT, 0.75, listOf(c(Field.MODEL, Op.REGEX, APBOARD, EvSource.NEIGHBOR))),
        ClassRule("nbr-board-router", DeviceKind.ROUTER, 0.80, listOf(c(Field.MODEL, Op.REGEX, "^(RB|hEX|hAP|CCR|CHR)", EvSource.NEIGHBOR), c(Field.MODEL, Op.REGEX, APBOARD, EvSource.NEIGHBOR, n = true), c(Field.MODEL, Op.REGEX, "^(CRS|CSS)", EvSource.NEIGHBOR, n = true))),
        ClassRule("neighbor-capability-ap", DeviceKind.ACCESS_POINT, 0.88, listOf(c(Field.SERVICES, Op.CONTAINS, "caps=wlan-ap", EvSource.NEIGHBOR)), "LLDP system capability: WLAN access point"),
        ClassRule("neighbor-capability-switch", DeviceKind.SWITCH, 0.62, listOf(c(Field.SERVICES, Op.CONTAINS, "caps=bridge", EvSource.NEIGHBOR), c(Field.SERVICES, Op.CONTAINS, "caps=wlan-ap", EvSource.NEIGHBOR, n = true), c(Field.SERVICES, Op.CONTAINS, "caps=router", EvSource.NEIGHBOR, n = true)), "LLDP bridge capability without router or WLAN AP"),
        // ── HTTP ──
        ClassRule("http-camera", DeviceKind.CAMERA, 0.60, listOf(c(Field.SERVICES, Op.REGEX, "http-title=.*(camera|dvr|nvr|ipcam)", EvSource.HTTP))),
        ClassRule("http-printer", DeviceKind.PRINTER, 0.65, listOf(c(Field.SERVICES, Op.REGEX, "http-title=.*(printer|laserjet|inkjet)", EvSource.HTTP))),
        ClassRule("http-repeater", DeviceKind.REPEATER, 0.50, listOf(c(Field.SERVICES, Op.REGEX, "http-title=.*(repeater|extender|range)", EvSource.HTTP))),
        ClassRule("http-ap", DeviceKind.ACCESS_POINT, 0.45, listOf(c(Field.SERVICES, Op.REGEX, "http-title=.*access point", EvSource.HTTP))),
        ClassRule("http-router", DeviceKind.ROUTER, 0.35, listOf(c(Field.SERVICES, Op.REGEX, "http-title=.*router", EvSource.HTTP)), "عنوان الصفحة وحده ضعيف"),
        ClassRule("http-switch", DeviceKind.SWITCH, 0.35, listOf(c(Field.SERVICES, Op.REGEX, "http-title=.*\\bswitch\\b", EvSource.HTTP))),
        ClassRule("http-controller", DeviceKind.NETWORK_CONTROLLER, 0.45, listOf(c(Field.SERVICES, Op.REGEX, "http-title=.*(controller|unifi|omada|capsman)", EvSource.HTTP))),
        // ── أسماء DHCP (يضعها العميل؛ استدلال ضعيف) ──
        ClassRule("dhcp-name-phone", DeviceKind.SMARTPHONE, 0.45, listOf(c(Field.HOSTNAME, Op.REGEX, "^(android-|galaxy|iphone|pixel|sm-[a-z]\\d|oneplus|redmi|huawei|moto)", EvSource.DHCP))),
        ClassRule("dhcp-name-pc", DeviceKind.COMPUTER, 0.45, listOf(c(Field.HOSTNAME, Op.REGEX, "^(desktop-|laptop-|macbook|imac)|-pc$", EvSource.DHCP))),
        ClassRule("dhcp-name-printer", DeviceKind.PRINTER, 0.40, listOf(c(Field.HOSTNAME, Op.REGEX, "^(brn[0-9a-f]{6}|npi[0-9a-f]{6}|epson[0-9a-f]{4,6})", EvSource.DHCP))),
        ClassRule("dhcp-name-iot", DeviceKind.IOT, 0.40, listOf(c(Field.HOSTNAME, Op.REGEX, "^(esp[-_]|tasmota|shelly|tapo|wiz_)", EvSource.DHCP))),
        // ── Higher-specificity camera evidence ──
        ClassRule("mdns-onvif-camera", DeviceKind.CAMERA, 0.88, listOf(c(Field.SERVICES, Op.CONTAINS, "_onvif._tcp", EvSource.MDNS)), "ONVIF service advertisement"),
        ClassRule("snmp-camera-product", DeviceKind.CAMERA, 0.78, listOf(c(Field.FIRMWARE, Op.REGEX, "axis|hikvision|dahua|uniview|hanwha|avigilon|vivotek|reolink", EvSource.SNMP)), "SNMP system description identifies a camera platform"),
        ClassRule("http-camera-specific", DeviceKind.CAMERA, 0.72, listOf(c(Field.SERVICES, Op.REGEX, "http-title=.*(ip camera|network camera|camera web interface|nvr login|dvr login)", EvSource.HTTP))),
        // ── Laptop/workstation: require both an explicit client label and workstation service ──
        ClassRule("laptop-dhcp-mdns", DeviceKind.LAPTOP, 0.78, listOf(
            c(Field.HOSTNAME, Op.REGEX, "^(laptop|notebook|macbook|thinkpad|latitude|elitebook|pavilion|ideapad|vivobook|zenbook)", EvSource.DHCP),
            c(Field.SERVICES, Op.REGEX, "_(workstation|smb|afpovertcp)\\\\._tcp", EvSource.MDNS)
        ), "DHCP laptop label corroborated by workstation mDNS service"),
        ClassRule("laptop-neighbor-platform", DeviceKind.LAPTOP, 0.62, listOf(
            c(Field.HOSTNAME, Op.REGEX, "^(macbook|thinkpad|latitude|elitebook|ideapad|vivobook|zenbook)", EvSource.NEIGHBOR),
            c(Field.SERVICES, Op.REGEX, "_(workstation|smb)\\\\._tcp", EvSource.MDNS)
        )),
        // A declared WLAN AP capability is stronger than an OUI/vendor or generic web title.
        ClassRule("snmp-wireless-ap", DeviceKind.ACCESS_POINT, 0.78, listOf(c(Field.FIRMWARE, Op.REGEX, "wireless access point|wlan controller|wireless bridge", EvSource.SNMP)))
    ))
}
