package ps.mgtik.hotspot.domain.network

import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import ps.mgtik.hotspot.domain.network.NetworkServices as NS

/** معالجات مركز خدمات الشبكة: طلب ← خطة تُعرض على المشغل ← تنفيذ مع تحقق وتراجع. RouterOS 6.49.23. */
object NetworkPlans {
    const val DNS_STATIC = "/ip/dns/static"
    const val HIDDEN = "••••••"
    const val NAT = "/ip/firewall/nat"
    const val FILTER = "/ip/firewall/filter"
    const val POOL_USED = "/ip/pool/used"

    sealed interface Request {
        data class Dhcp(val iface: String, val gateway: String, val range: String, val dns: String, val leaseTime: String = "1h",
                        val wan: String = "", val pool: String = "") : Request
        data class Hotspot(val name: String, val iface: String, val gateway: String, val range: String, val dns: String,
                           val dnsName: String, val withDhcp: Boolean, val useRadius: Boolean, val htmlDirectory: String = "hotspot",
                           val wan: String = "", val pool: String = "") : Request
        data class Pppoe(val name: String, val iface: String, val localAddress: String, val range: String, val dns: String,
                         val rateLimit: String, val useRadius: Boolean, val wan: String = "",
                         /** بروفايل موجود (من مركز البرودباند)؛ فارغ = إنشاء بروفايل ونطاق جديدين. */
                         val profile: String = "") : Request
        data class Radius(val address: String, val secret: String, val ppp: Boolean, val hotspot: Boolean,
                          val authPort: String = "1812", val acctPort: String = "1813", val accounting: Boolean = true) : Request
        data class Dns(val servers: String, val allowRemote: Boolean, val cacheSizeKb: String) : Request
        data class StaticDns(val name: String, val address: String) : Request
        /** [servers] عناوين أو أسماء بفواصل؛ [timeZone] فارغ = لا تغيّر المنطقة الزمنية. */
        data class Ntp(val servers: String, val timeZone: String = "") : Request
        data class NtpEnabled(val enabled: Boolean) : Request
        /** إدارة خدمة RouterOS مدمجة؛ لا تُستخدم لتغيير منفذ API الذي يحمل اتصال التطبيق. */
        data class RouterServiceAccess(val id: String, val enabled: Boolean, val port: String, val address: String) : Request
        data class CreateHotspotProfile(val name: String, val hotspotAddress: String, val dnsName: String, val htmlDirectory: String, val useRadius: Boolean, val loginBy: String, val httpsRedirect: Boolean) : Request
        data class UpdateHotspotProfile(val id: String, val hotspotAddress: String, val dnsName: String, val htmlDirectory: String, val useRadius: Boolean, val loginBy: String, val httpsRedirect: Boolean) : Request
        data class HotspotProfileServers(val profile: String, val disabled: Boolean) : Request
        /** منع منفذ DNS القادم من واجهة الإنترنت. */
        data class ProtectDns(val wan: String) : Request
        data class RemoveStaticDns(val id: String) : Request
        data class Reserve(val server: String, val mac: String, val address: String) : Request
        data class ReleaseLease(val id: String) : Request
        data class Toggle(val service: NS.Service, val id: String, val disabled: Boolean) : Request
        data class Restart(val service: NS.Service, val id: String) : Request
        data class Edit(val path: String, val id: String, val field: String, val value: String) : Request
        data class Delete(val path: String, val id: String) : Request
        /** التراجع عن عملية سابقة: خطوات عكسية سجّلها المنفّذ. */
        data class Revert(val steps: List<Step>) : Request
    }

    sealed interface Step {
        val path: String
        /** [key] حقول تميّز السطر المضاف (لا يُعتمد على comment لأن /ip pool لا يملكه في v6). */
        data class Add(override val path: String, val values: Map<String, String>, val key: List<String>) : Step
        /** id = null للقوائم المفردة مثل /ip/dns. [expect] قيم يجب أن تبقى كما هي (تستعمل في التراجع). */
        data class Set(override val path: String, val id: String?, val values: Map<String, String>,
                       val expect: Map<String, String> = emptyMap()) : Step
        data class Remove(override val path: String, val id: String, val expect: Map<String, String> = emptyMap()) : Step
        /** عقد ديناميكي لجهاز متصل ← ثابت، ثم [address] إن اختلف عن عنوانه الحالي. */
        data class MakeStatic(val id: String, val mac: String, val server: String, val address: String?) : Step {
            override val path = NS.DHCP_LEASE
        }
    }

    /**
     * [details] الحالي مقابل الجديد للعرض. [critical] تحذير يجب أن يقرّ به المشغل قبل التنفيذ.
     * [undoable] false إن كانت العملية لا تقبل التراجع.
     */
    data class Plan(val steps: List<Step>, val errors: List<String>, val warnings: List<String>, val flow: String,
                    val details: List<String> = emptyList(), val critical: String? = null, val undoable: Boolean = true) {
        val executable get() = errors.isEmpty() && steps.isNotEmpty()

        fun preview(): List<String> = steps.map { s ->
            fun Map<String, String>.shown() = entries.joinToString(" ") { "${it.key}=${masked(it.key, it.value)}" }
            when (s) {
                is Step.Add -> "إضافة ${s.path}: ${s.values.shown()}"
                is Step.Set -> "تعديل ${s.path} ${s.id.orEmpty()}: ${s.values.shown()}"
                is Step.Remove -> "حذف ${s.path} ${s.id}"
                is Step.MakeStatic -> "تثبيت عقد ${s.mac} على ${s.server}" + s.address?.let { " بالعنوان $it" }.orEmpty()
            }
        }
    }

    /** حقول لا تُعرض ولا تُحفظ على القرص (السكربتات قد تحوي كلمات مرور). */
    val SENSITIVE = setOf("secret", "password", "mac-auth-password", "on-up", "on-down", "lease-script")

    fun masked(key: String, value: String) = if (key in SENSITIVE && value.isNotEmpty()) HIDDEN else value

    /** الحقول المسموح تعديلها مباشرة على سطر موجود. */
    val EDITABLE = mapOf(
        NS.DHCP to listOf("lease-time", "address-pool"),
        NS.DHCP_NETWORK to listOf("gateway", "dns-server", "domain"),
        NS.PPPOE to listOf("service-name", "default-profile", "max-mtu", "max-mru", "one-session-per-host"),
        NS.HOTSPOT to listOf("address-pool", "profile", "idle-timeout"),
        NS.HOTSPOT_PROFILE to listOf("hotspot-address", "dns-name", "html-directory", "use-radius", "login-by", "http-cookie-lifetime", "https-redirect", "radius-accounting", "radius-interim-update", "ssl-certificate"),
        NS.RADIUS to listOf("address", "secret", "authentication-port", "accounting-port", "timeout"),
        NS.POOL to listOf("ranges"),
        DNS_STATIC to listOf("name", "address", "ttl")
    )

    /** المسارات التي يُسمح بحذف سطورها. بروفايلات PPP تُدار في مركز البرودباند وحده. */
    val DELETABLE = setOf(NS.PPPOE, NS.HOTSPOT, NS.DHCP, NS.RADIUS, NS.HOTSPOT_PROFILE, NS.POOL,
        NS.DHCP_NETWORK, DNS_STATIC)

    fun pathOf(service: NS.Service) = when (service) {
        NS.Service.PPPOE -> NS.PPPOE
        NS.Service.HOTSPOT -> NS.HOTSPOT
        NS.Service.DHCP -> NS.DHCP
        NS.Service.RADIUS -> NS.RADIUS
        NS.Service.DNS -> NS.DNS
        NS.Service.NTP -> NS.NTP_CLIENT
    }

    /** اقتراح شبكة /24 خاصة لا تتقاطع مع عناوين الراوتر. يعيد (gateway/24، نطاق التوزيع). */
    fun suggestSubnet(tables: Map<String, List<Row>>): Pair<String, String> {
        val used = tables[NS.ADDRESS].orEmpty().flatMap { NS.parseRanges(it.text("address")) } +
            tables[NS.POOL].orEmpty().flatMap { NS.parseRanges(it.text("ranges")) }
        val third = (50..250).firstOrNull { n ->
            val r = NS.parseRanges("192.168.$n.0/24").single()
            used.none { it.first <= r.last && r.first <= it.last }
        } ?: 50
        return "192.168.$third.1/24" to "192.168.$third.10-192.168.$third.254"
    }

    fun plan(request: Request, tables: Map<String, List<Row>>, managementIps: Set<String> = emptySet()): Plan =
        Builder(request, tables, managementIps).build()

    private class Builder(val request: Request, val tables: Map<String, List<Row>>, val managementIps: Set<String>) {
        val steps = mutableListOf<Step>()
        val errors = mutableListOf<String>()
        val warnings = mutableListOf<String>()
        var flow = ""
        val details = mutableListOf<String>()
        var critical: String? = null
        var undoable = true

        fun rows(path: String) = tables[path].orEmpty()
        fun row(path: String, id: String) = rows(path).firstOrNull { it[".id"] == id }
            ?: null.also { errors += "العنصر لم يعد موجوداً في $path" }
        fun need(ok: Boolean, message: String) { if (!ok) errors += message }
        fun add(path: String, vararg key: String, values: Map<String, String>) {
            if (rows(path).any { r -> key.all { r.text(it) == values[it] } })
                errors += "يوجد سطر بالقيم نفسها في $path: ${key.joinToString { "$it=${values[it]}" }}"
            steps += Step.Add(path, values.filterValues { it.isNotEmpty() }, key.toList())
        }
        fun managementOn(iface: String): Boolean {
            val nets = rows(NS.ADDRESS).filter { it.text("interface") == iface }.flatMap { NS.parseRanges(it.text("address")) }
            return managementIps.any { ip -> NS.ipOf(ip)?.let { v -> nets.any { v in it } } == true }
        }
        fun freeInterface(path: String, iface: String) {
            need(iface.isNotBlank(), "اختر الواجهة")
            need(rows("/interface").isEmpty() || rows("/interface").any { it.text("name") == iface }, "الواجهة $iface غير موجودة")
            rows(NS.BRIDGE_PORT).firstOrNull { it.text("interface") == iface && !it.flag("disabled") }
                ?.let { errors += "$iface منفذ تابع للجسر ${it.text("bridge")}؛ اختر الجسر" }
            if (path != NS.PPPOE) need(rows(path).none { it.text("interface") == iface }, "يوجد خادم على $iface في $path")
        }

        /** يعيد عنوان البوابة بلا القناع. يعيد استعمال عنوان الواجهة إن وُجد. */
        fun network(iface: String, gateway: String, wanted: String, poolName: String, existing: String): String {
            // نطاق موجود: تُقرأ عناوينه من الراوتر ولا يُنشأ غيره
            val range = if (existing.isBlank()) wanted else rows(NS.POOL).firstOrNull { it.text("name") == existing }?.text("ranges")
                ?: "".also { errors += "النطاق $existing غير موجود" }
            val ip = gateway.substringBefore('/')
            val subnet = NS.parseRanges(gateway).singleOrNull().takeIf { '/' in gateway && NS.ipOf(ip) != null }
            need(subnet != null, "اكتب البوابة بصيغة 192.168.50.1/24")
            val ranges = NS.parseRanges(range)
            need(ranges.isNotEmpty(), "نطاق التوزيع غير صحيح")
            if (subnet == null || ranges.isEmpty()) return ip
            need(ranges.all { it.first in subnet && it.last in subnet }, "نطاق التوزيع خارج شبكة البوابة")
            need(ranges.none { NS.ipOf(ip)!! in it }, "نطاق التوزيع يشمل البوابة")
            rows(NS.POOL).filter { it.text("name") != existing }.forEach { p ->
                if (NS.parseRanges(p.text("ranges")).any { a -> ranges.any { a.first <= it.last && it.first <= a.last } })
                    errors += "النطاق يتداخل مع ${p.text("name")}"
            }
            val own = rows(NS.ADDRESS).filter { !it.flag("disabled") }
            val here = own.filter { it.text("interface") == iface }
            if (here.isEmpty()) {
                own.forEach { a ->
                    if (NS.parseRanges(a.text("address")).any { it.first <= subnet.last && subnet.first <= it.last })
                        errors += "الشبكة تتداخل مع ${a.text("address")} على ${a.text("interface")}"
                }
                add(NS.ADDRESS, "address", "interface", values = mapOf("address" to gateway, "interface" to iface))
            } else need(here.any { it.text("address") == gateway }, "$iface له عنوان مختلف (${here.first().text("address")})؛ استعمله كبوابة")
            if (existing.isBlank()) add(NS.POOL, "name", values = mapOf("name" to poolName, "ranges" to range))
            return ip
        }

        fun dhcp(iface: String, gateway: String, dns: String, pool: String, leaseTime: String) {
            val subnet = NS.parseRanges(gateway).single()
            val base = "${subnet.first shr 24}.${(subnet.first shr 16) % 256}.${(subnet.first shr 8) % 256}.${subnet.first % 256}"
            val cidr = "$base/${gateway.substringAfter('/')}"
            add(NS.DHCP_NETWORK, "address", values = mapOf("address" to cidr,
                "gateway" to gateway.substringBefore('/'), "dns-server" to dns))
            add(NS.DHCP, "name", values = mapOf("name" to "ns-dhcp-$iface", "interface" to iface,
                "address-pool" to pool, "lease-time" to leaseTime, "disabled" to "no"))
            routerAsDns(gateway.substringBefore('/'), dns)
        }

        /** إن وزّع DHCP عنوان الراوتر كـ DNS وجب أن يجيب الراوتر الأجهزة، وإلا لن تفتح المواقع. */
        fun routerAsDns(gatewayIp: String, dns: String) {
            val routerIps = rows(NS.ADDRESS).map { it.text("address").substringBefore('/') } + gatewayIp
            if (dns.split(',').none { it.trim() in routerIps }) return
            val current = rows(NS.DNS).firstOrNull()
            if (current == null) {
                warnings += "تعذر التحقق من Allow Remote Requests؛ تأكد أنه مفعّل لأن الأجهزة ستستعمل الراوتر كـ DNS"
                return
            }
            if (current.text("servers").isBlank() && current.text("dynamic-servers").isBlank())
                warnings += "لا يوجد خادم DNS خارجي على الراوتر؛ أضفه وإلا لن تفتح المواقع"
            if (current.flag("allow-remote-requests")) return
            steps += Step.Set(NS.DNS, null, mapOf("allow-remote-requests" to "yes"))
            critical = "سيُفعَّل Allow Remote Requests لأن الأجهزة ستستعمل الراوتر كـ DNS. " +
                "امنع المنفذ 53 من جهة الإنترنت («حماية DNS») وإلا أجاب الراوتر أي جهة خارجية."
        }

        fun enablePppRadius() {
            if (rows(NS.PPP_AAA).firstOrNull()?.flag("use-radius") == true) return
            steps += Step.Set(NS.PPP_AAA, null, mapOf("use-radius" to "yes", "accounting" to "yes"))
            warnings += "use-radius يؤثر على كل اتصالات PPP (بما فيها VPN)"
        }

        /** masquerade اختياري للشبكة الجديدة عبر واجهة الإنترنت المختارة. */
        fun nat(wan: String, lan: String, sources: String) {
            if (wan.isBlank()) { warnings += "لم تُختر واجهة إنترنت: لن تُضاف قاعدة NAT، وقد لا يصل الإنترنت للأجهزة"; return }
            need(wan != lan, "واجهة الإنترنت هي نفسها واجهة الخدمة")
            need(rows("/interface").isEmpty() || rows("/interface").any { it.text("name") == wan }, "واجهة الإنترنت غير موجودة")
            val general = rows(NAT).any { it.text("action") == "masquerade" && it.text("out-interface") == wan &&
                it.text("src-address").isBlank() && !it.flag("disabled") }
            if (general) { warnings += "توجد قاعدة masquerade عامة على $wan؛ لن تُضاف قاعدة جديدة"; return }
            if (rows(NAT).any { it.text("action") == "masquerade" && it.text("out-interface") == wan &&
                    it.text("src-address") == sources && !it.flag("disabled") }) {
                warnings += "قاعدة NAT لهذه الشبكة موجودة مسبقاً"
                return
            }
            add(NAT, "chain", "src-address", "out-interface", values = mapOf("chain" to "srcnat", "action" to "masquerade",
                "src-address" to sources, "out-interface" to wan, "comment" to "MGTik services"))
        }

        fun subnetOf(range: LongRange, bits: String): String {
            val first = range.first
            return "${first shr 24}.${(first shr 16) % 256}.${(first shr 8) % 256}.${first % 256}/$bits"
        }

        /** شبكة البوابة بصيغة 192.168.50.0/24. */
        fun subnetOf(gateway: String) = subnetOf(NS.parseRanges(gateway).single(), gateway.substringAfter('/'))

        /** هل عنوان خادم RADIUS هو الراوتر نفسه (User Manager محلي)؟ */
        fun localRadius(address: String) = address == "127.0.0.1" ||
            rows(NS.ADDRESS).any { it.text("address").substringBefore('/') == address }

        fun radiusRisk(row: Row) {
            if (!localRadius(row.text("address"))) return
            critical = "هذا الإعداد يربط الراوتر بـ User Manager على الجهاز نفسه؛ تغييره قد يوقف دخول كل مستخدمي User Manager."
        }

        fun ntp(q: Request.Ntp) {
            val row = rows(NS.NTP_CLIENT).firstOrNull()
            if (row == null) { errors += "NTP Client غير متاح على هذا الراوتر"; return }
            val list = q.servers.split(',', ' ', '\n').map { it.trim().lowercase() }.filter { it.isNotEmpty() }.distinct()
            need(list.isNotEmpty(), "اكتب خادم وقت واحداً على الأقل")
            val names = list.filter { NS.ipOf(it) == null }
            need(names.all { HOSTNAME.matches(it) }, "اسم أو عنوان خادم الوقت غير صحيح")
            if (names.isNotEmpty()) {
                val dns = rows(NS.DNS).firstOrNull().orEmpty()
                need(NS.DNS !in tables || dns.text("servers").isNotBlank() || dns.text("dynamic-servers").isNotBlank(),
                    "أسماء خوادم الوقت تحتاج DNS مضبوطاً؛ أضف خوادم DNS أولاً أو اكتب عناوين IP")
            }
            if (errors.isNotEmpty()) return
            val values = linkedMapOf("enabled" to "yes")
            if ("primary-ntp" in row) {
                // v6 (SNTP): عنوانان فقط، والأسماء في server-dns-names
                val ips = list - names.toSet()
                need(ips.size <= 2, "الإصدار 6 يقبل عنوانَي IP فقط؛ استعمل أسماء للمزيد")
                values["primary-ntp"] = ips.getOrNull(0) ?: "0.0.0.0"
                values["secondary-ntp"] = ips.getOrNull(1) ?: "0.0.0.0"
                if (names.isNotEmpty() || !row["server-dns-names"].isNullOrBlank()) values["server-dns-names"] = names.joinToString(",")
            } else values["servers"] = list.joinToString(",")
            val changed = values.filter { (k, v) -> !same(v, row[k]) }
            if (changed.isNotEmpty()) steps += Step.Set(NS.NTP_CLIENT, null, values)
            val clock = rows(NS.CLOCK).firstOrNull().orEmpty()
            val zone = q.timeZone.trim()
            if (zone.isNotEmpty()) {
                need(ZONE.matches(zone), "المنطقة الزمنية بصيغة مثل Asia/Gaza")
                if (zone != clock["time-zone-name"] || clock["time-zone-autodetect"] == "true") {
                    steps += Step.Set(NS.CLOCK, null, buildMap {
                        if ("time-zone-autodetect" in clock) put("time-zone-autodetect", "no")
                        put("time-zone-name", zone)
                    })
                    details += "المنطقة الزمنية: من «${clock["time-zone-name"].orEmpty().ifBlank { "غير معروفة" }}» إلى «$zone»"
                }
            }
            if (steps.isEmpty()) errors += "الإعدادات مطابقة للحالية"
            val current = NS.ntpServers(row)
            details += "خوادم الوقت: من «${current.joinToString().ifEmpty { "لا شيء" }}» إلى «${list.joinToString()}»"
            warnings += "تغيّر ساعة الراوتر يؤثر على السجلات والمجدول وانتهاء الاشتراكات المعتمدة على التاريخ"
            flow = "خادم الوقت (${list.first()}) ← الإنترنت ← الراوتر (ساعة مضبوطة) ← المجدول والسجلات والاشتراكات"
        }

        fun protectDns(wan: String) {
            need(wan.isNotBlank(), "اختر واجهة الإنترنت")
            need(rows("/interface").isEmpty() || rows("/interface").any { it.text("name") == wan }, "واجهة الإنترنت غير موجودة")
            need(!managementOn(wan), "اتصال التطبيق يمر عبر $wan؛ تأكد أنها واجهة الإنترنت")
            // قبل أول قاعدة ثابتة في input كي لا تسبقها قاعدة accept عامة
            val first = rows(FILTER).firstOrNull { it.text("chain") == "input" && !it.flag("dynamic") }?.get(".id")
            listOf("udp", "tcp").forEach { protocol ->
                add(FILTER, "chain", "protocol", "dst-port", "in-interface", "action", values = buildMap {
                    put("chain", "input"); put("action", "drop"); put("protocol", protocol); put("dst-port", "53")
                    put("in-interface", wan); put("comment", "MGTik DNS protect")
                    if (first != null) put("place-before", first)
                })
            }
            flow = "الإنترنت ← $wan ← منع المنفذ 53 ← الراوتر"
        }

        fun build(): Plan {
            when (val q = request) {
                is Request.Dhcp -> {
                    freeInterface(NS.DHCP, q.iface)
                    val pool = q.pool.ifBlank { "ns-dhcp-${q.iface}" }
                    network(q.iface, q.gateway, q.range, pool, q.pool)
                    if (errors.isEmpty()) {
                        dhcp(q.iface, q.gateway, q.dns, pool, q.leaseTime)
                        nat(q.wan, q.iface, subnetOf(q.gateway))
                    }
                    flow = "جهاز ← ${q.iface} ← DHCP (${q.range}) ← بوابة ${q.gateway} ← DNS ${q.dns}"
                }
                is Request.Hotspot -> {
                    need(q.name.matches(Regex("[A-Za-z0-9_.-]{1,29}")), "اسم الخادم: أحرف إنجليزية وأرقام وشرطة فقط (حتى 29 حرفاً)")
                    need(rows(NS.HOTSPOT).none { it.text("name").equals(q.name, true) }, "يوجد خادم Hotspot بهذا الاسم")
                    need("ns-${q.name}".length <= 32, "اسم بروفايل الخادم الناتج يتجاوز 32 حرفاً")
                    need(q.htmlDirectory.isNotBlank() && '/' !in q.htmlDirectory && '\\' !in q.htmlDirectory, "اكتب اسم مجلد صفحات الدخول فقط")
                    if (q.dns.isNotBlank()) need(NS.ipOf(q.dns) != null, "DNS يجب أن يكون عنوان IPv4")
                    if (q.dnsName.isNotBlank()) need(Regex("(?i)^(?=.{1,253}$)([a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?\\.)+[a-z][a-z0-9-]{0,61}[a-z0-9]$").matches(q.dnsName), "اسم DNS غير صحيح")
                    freeInterface(NS.HOTSPOT, q.iface)
                    need(!managementOn(q.iface), "اتصال التطبيق بالراوتر يمر عبر ${q.iface}؛ Hotspot عليها قد يقطع الإدارة")
                    val pool = q.pool.ifBlank { "ns-hs-${q.iface}" }
                    val ip = network(q.iface, q.gateway, q.range, pool, q.pool)
                    if (errors.isEmpty()) {
                        if (q.withDhcp && rows(NS.DHCP).none { it.text("interface") == q.iface })
                            dhcp(q.iface, q.gateway, q.dns.ifBlank { ip }, pool, "1h")
                        add(NS.HOTSPOT_PROFILE, "name", values = mapOf("name" to "ns-${q.name}", "hotspot-address" to ip,
                            "dns-name" to q.dnsName, "html-directory" to q.htmlDirectory, "use-radius" to if (q.useRadius) "yes" else "no"))
                        add(NS.HOTSPOT, "name", values = mapOf("name" to q.name, "interface" to q.iface, "address-pool" to pool,
                            "profile" to "ns-${q.name}", "disabled" to "no"))
                    }
                    if (q.useRadius) need(hasRadius("hotspot"), "أعدّ RADIUS لخدمة hotspot أولاً")
                    if (errors.isEmpty()) nat(q.wan, q.iface, subnetOf(q.gateway))
                    flow = "جهاز ← ${q.iface} ← Hotspot (${q.name}) ← ${if (q.useRadius) "RADIUS" else "مستخدمون محليون"} ← إنترنت"
                }
                is Request.Pppoe -> {
                    need(q.name.isNotBlank(), "اكتب اسم الخدمة")
                    freeInterface(NS.PPPOE, q.iface)
                    need(rows(NS.PPPOE).none { it.text("interface") == q.iface && it.text("service-name") == q.name }, "الخدمة موجودة على الواجهة")
                    if (rows(NS.DHCP).plus(rows(NS.HOTSPOT)).any { it.text("interface") == q.iface })
                        warnings += "على الواجهة DHCP أو Hotspot؛ قد يتصل الجهاز دون PPPoE"
                    val profileName = q.profile.ifBlank { "ns-${q.name}" }
                    var subscribers: List<LongRange> = emptyList()
                    var source = ""
                    if (q.profile.isBlank()) {
                        val ranges = NS.parseRanges(q.range)
                        val local = NS.ipOf(q.localAddress)
                        need(local != null, "عنوان الطرف المحلي غير صحيح")
                        need(ranges.isNotEmpty() && ranges.none { local != null && local in it }, "نطاق المشتركين غير صحيح أو يشمل العنوان المحلي")
                        rows(NS.POOL).filter { p -> NS.parseRanges(p.text("ranges")).any { a -> ranges.any { a.first <= it.last && it.first <= a.last } } }
                            .forEach { errors += "النطاق يتداخل مع ${it.text("name")}" }
                        val pool = "ns-ppp-${q.name}"
                        add(NS.POOL, "name", values = mapOf("name" to pool, "ranges" to q.range))
                        add(NS.PPP_PROFILE, "name", values = buildMap {
                            put("name", profileName); put("local-address", q.localAddress); put("remote-address", pool)
                            put("only-one", "yes")
                            if (q.dns.isNotBlank()) put("dns-server", q.dns)
                            if (q.rateLimit.isNotBlank()) put("rate-limit", q.rateLimit)
                        })
                        subscribers = ranges
                        source = pool
                    } else {
                        val profile = rows(NS.PPP_PROFILE).firstOrNull { it.text("name") == q.profile }
                        if (profile == null) errors += "البروفايل ${q.profile} غير موجود"
                        else {
                            val remote = profile.text("remote-address")
                            if (remote.isBlank() || profile.text("local-address").isBlank())
                                warnings += "البروفايل ${q.profile} بلا عنوان محلي أو نطاق؛ يجب أن يأتيا من RADIUS أو حساب المشترك"
                            subscribers = rows(NS.POOL).firstOrNull { it.text("name") == remote }
                                ?.let { NS.parseRanges(it.text("ranges")) }.orEmpty()
                            source = remote.ifBlank { "الحساب" }
                        }
                    }
                    add(NS.PPPOE, "service-name", "interface", values = mapOf("service-name" to q.name, "interface" to q.iface,
                        "default-profile" to profileName, "one-session-per-host" to "yes", "disabled" to "no"))
                    if (q.useRadius) {
                        need(hasRadius("ppp"), "أعدّ RADIUS لخدمة ppp أولاً")
                        enablePppRadius()
                    }
                    if (errors.isEmpty() && q.wan.isNotBlank() && subscribers.isEmpty())
                        warnings += "نطاق المشتركين غير معروف؛ لم تُضف قاعدة NAT"
                    else if (errors.isEmpty()) {
                        // أصغر شبكة تغطي نطاق المشتركين
                        val low = subscribers.minOfOrNull { it.first }
                        val high = subscribers.maxOfOrNull { it.last }
                        if (low != null && high != null) {
                            var bits = 32
                            while (bits > 0 && low shr (32 - bits) != high shr (32 - bits)) bits--
                            val start = low shr (32 - bits) shl (32 - bits)
                            nat(q.wan, q.iface, subnetOf(start..start, bits.toString()))
                        } else nat(q.wan, q.iface, "")
                    }
                    flow = "مشترك ← ${q.iface} ← PPPoE (${q.name}) ← ${if (q.useRadius) "RADIUS" else "حسابات PPP"} ← بروفايل $profileName ← عنوان من $source"
                }
                is Request.Radius -> {
                    need(NS.ipOf(q.address) != null, "عنوان خادم RADIUS غير صحيح")
                    need(q.secret.isNotBlank(), "المفتاح السري مطلوب")
                    need(q.ppp || q.hotspot, "اختر خدمة واحدة على الأقل")
                    val services = listOfNotNull("ppp".takeIf { q.ppp }, "hotspot".takeIf { q.hotspot }).joinToString(",")
                    add(NS.RADIUS, "address", "service", values = mapOf("address" to q.address, "service" to services, "secret" to q.secret,
                        "authentication-port" to q.authPort, "accounting-port" to q.acctPort))
                    if (q.ppp) enablePppRadius()
                    if (q.ppp) {
                        val aaa = rows(NS.PPP_AAA).firstOrNull()
                        val enabling = aaa?.flag("use-radius") != true
                        val on = aaa?.get("accounting") !in listOf("false", "no")
                        // المحاسبة تتبع اختيار المشغل حتى لو كان use-radius مفعّلاً مسبقاً
                        if (!q.accounting && (enabling || on)) steps += Step.Set(NS.PPP_AAA, null, mapOf("accounting" to "no"))
                        else if (q.accounting && !enabling && !on) steps += Step.Set(NS.PPP_AAA, null, mapOf("accounting" to "yes"))
                    }
                    if (q.hotspot) {
                        val used = rows(NS.HOTSPOT).filter { !it.flag("disabled") }.map { it.text("profile") }.toSet()
                        rows(NS.HOTSPOT_PROFILE).filter { it.text("name") in used }.forEach {
                            steps += Step.Set(NS.HOTSPOT_PROFILE, it.text(".id"),
                                mapOf("use-radius" to "yes", "radius-accounting" to if (q.accounting) "yes" else "no"))
                        }
                    }
                    warnings += "هذا إعداد الراوتر كعميل RADIUS؛ لا يُنشئ خادم RADIUS"
                    if (localRadius(q.address)) warnings += "العنوان للراوتر نفسه: تهيئة User Manager المحلي لها مكانها في مركز User Manager"
                    flow = "خدمة ($services) ← الراوتر (عميل) ← خادم RADIUS ${q.address}"
                }
                is Request.Dns -> {
                    val list = q.servers.split(',').map { it.trim() }.filter { it.isNotBlank() }
                    // القائمة الفارغة مقبولة حين يأخذ الراوتر خوادمه من المزود
                    val dynamic = rows(NS.DNS).firstOrNull()?.text("dynamic-servers").orEmpty().isNotBlank()
                    need((list.isNotEmpty() || dynamic) && list.all { NS.ipOf(it) != null }, "خوادم DNS غير صحيحة")
                    need(q.cacheSizeKb.toIntOrNull()?.let { it in 64..65536 } == true, "حجم الذاكرة بين 64 و65536 KiB")
                    steps += Step.Set(NS.DNS, null, mapOf("servers" to list.joinToString(","),
                        "allow-remote-requests" to if (q.allowRemote) "yes" else "no", "cache-size" to q.cacheSizeKb))
                    if (q.allowRemote) warnings += "امنع المنفذ 53 من جهة الإنترنت في الجدار الناري"
                    else warnings += "الشبكات التي تستعمل الراوتر كـ DNS ستتوقف عن التحليل"
                    flow = "أجهزة ← الراوتر (Cache + سجلات ثابتة) ← ${list.joinToString().ifEmpty { "خوادم المزود" }}"
                }
                is Request.StaticDns -> {
                    need(q.name.isNotBlank() && ' ' !in q.name, "اسم النطاق غير صحيح")
                    need(NS.ipOf(q.address) != null, "العنوان غير صحيح")
                    add(DNS_STATIC, "name", values = mapOf("name" to q.name, "address" to q.address))
                    flow = "${q.name} ← ${q.address}"
                }
                is Request.RemoveStaticDns -> delete(DNS_STATIC, q.id)
                is Request.Ntp -> ntp(q)
                is Request.NtpEnabled -> {
                    val row = rows(NS.NTP_CLIENT).firstOrNull()
                    if (row == null) errors += "NTP Client غير متاح على هذا الراوتر"
                    else {
                        need(row.flag("enabled") != q.enabled, "الحالة مطابقة للحالية")
                        need(!q.enabled || NS.ntpServers(row).isNotEmpty(), "لا يوجد خادم وقت؛ شغّل المعالج")
                        steps += Step.Set(NS.NTP_CLIENT, null, mapOf("enabled" to if (q.enabled) "yes" else "no"))
                        if (!q.enabled) warnings += "ساعة الراوتر ستنحرف مع الوقت، وقد تضيع بعد إعادة التشغيل"
                        flow = if (q.enabled) "خادم الوقت ← الراوتر" else "إيقاف مزامنة الوقت"
                    }
                }
                is Request.CreateHotspotProfile -> {
                    val name = q.name.trim()
                    need(name.matches(Regex("[A-Za-z0-9_.-]{1,32}")), "اسم البروفايل: أحرف إنجليزية وأرقام وشرطة فقط (حتى 32 حرفاً)")
                    need(name != "default", "اسم default محجوز من RouterOS")
                    need(rows(NS.HOTSPOT_PROFILE).none { it.text("name").equals(name, true) }, "يوجد بروفايل بهذا الاسم")
                    need(q.htmlDirectory.isNotBlank() && '/' !in q.htmlDirectory && '\\' !in q.htmlDirectory, "اكتب اسم مجلد صفحات الدخول فقط")
                    if (q.dnsName.isNotBlank()) need(Regex("(?i)^(?=.{1,253}$)([a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?\\.)+[a-z][a-z0-9-]{0,61}[a-z0-9]$").matches(q.dnsName), "اسم DNS غير صحيح")
                    if (q.hotspotAddress.isNotBlank()) need(NS.ipOf(q.hotspotAddress) != null, "عنوان Hotspot يجب أن يكون IPv4")
                    need(q.loginBy.split(',').all { it in setOf("http-chap", "http-pap", "cookie", "mac", "mac-cookie", "trial", "https") }, "طريقة الدخول تحتوي خياراً غير معروف")
                    if (q.useRadius) need(hasRadius("hotspot"), "فعّل RADIUS لخدمة hotspot أولاً")
                    if (errors.isEmpty()) {
                        val values = linkedMapOf("name" to name, "html-directory" to q.htmlDirectory.trim(), "login-by" to q.loginBy,
                            "use-radius" to if (q.useRadius) "yes" else "no", "https-redirect" to if (q.httpsRedirect) "yes" else "no")
                        if (q.hotspotAddress.isNotBlank()) values["hotspot-address"] = q.hotspotAddress.trim()
                        if (q.dnsName.isNotBlank()) values["dns-name"] = q.dnsName.trim()
                        add(NS.HOTSPOT_PROFILE, "name", values = values)
                        details += "إنشاء بروفايل خادم Hotspot: " + name
                        warnings += "إنشاء البروفايل لا ينشئ خادماً ولا يغيّر خادماً قائماً؛ اربطه بخادم Hotspot بعد مراجعة الإعدادات."
                        flow = "Hotspot Server ← بروفايل الخادم " + name + " ← صفحة الدخول والمصادقة"
                    }
                }
                is Request.UpdateHotspotProfile -> {
                    val r = row(NS.HOTSPOT_PROFILE, q.id)
                    if (r != null) {
                        need(q.htmlDirectory.isNotBlank() && '/' !in q.htmlDirectory && '\\' !in q.htmlDirectory, "اكتب اسم مجلد صفحات الدخول فقط")
                        if (q.hotspotAddress.isNotBlank()) need(NS.ipOf(q.hotspotAddress) != null, "عنوان Hotspot يجب أن يكون IPv4")
                        if (q.dnsName.isNotBlank()) need(Regex("(?i)^(?=.{1,253}$)([a-z0-9]([a-z0-9-]{0,61}[a-z0-9-])?\\.)+[a-z][a-z0-9-]{0,61}[a-z0-9]$").matches(q.dnsName), "اسم DNS غير صحيح")
                        need(q.loginBy.split(',').all { it in setOf("http-chap", "http-pap", "cookie", "mac", "mac-cookie", "trial", "https") }, "طريقة الدخول تحتوي خياراً غير معروف")
                        if (q.useRadius) need(hasRadius("hotspot"), "فعّل RADIUS لخدمة hotspot أولاً")
                        val values = linkedMapOf("dns-name" to q.dnsName.trim(), "html-directory" to q.htmlDirectory.trim(),
                            "use-radius" to if (q.useRadius) "yes" else "no", "login-by" to q.loginBy,
                            "https-redirect" to if (q.httpsRedirect) "yes" else "no")
                        if (q.hotspotAddress.isNotBlank()) values["hotspot-address"] = q.hotspotAddress.trim()
                        if (values.any { (k,v) -> !same(v, r[k]) }) {
                            steps += Step.Set(NS.HOTSPOT_PROFILE, q.id, values)
                            details += "تعديل إعدادات بروفايل الخادم " + r.text("name")
                            warnings += "قد يتأثر كل خادم Hotspot مرتبط بهذا البروفايل؛ تحقق من صفحة الدخول وطريقة المصادقة."
                            if (r.flag("use-radius") != q.useRadius) warnings += "تغيير RADIUS يغيّر مصدر التحقق من حسابات المشتركين."
                        } else errors += "لم تغيّر أي إعداد"
                    }
                }
                is Request.HotspotProfileServers -> {
                    need(rows(NS.HOTSPOT_PROFILE).any { it.text("name") == q.profile }, "بروفايل الخادم لم يعد موجوداً؛ أعد القراءة")
                    val servers = rows(NS.HOTSPOT).filter { it.text("profile") == q.profile }
                    need(servers.isNotEmpty(), "لا يوجد خادم Hotspot مرتبط بهذا البروفايل")
                    servers.forEach { server ->
                        if (server.flag("disabled") != q.disabled) {
                            if (q.disabled) {
                                hotspotRisk(server)
                                val count = rows(NS.HOTSPOT_ACTIVE).count { it.text("server") == server.text("name") }
                                if (count > 0) warnings += "إيقاف " + server.text("name") + " قد يقطع " + count + " جلسة نشطة"
                            } else need(rows(NS.ADDRESS).any { it.text("interface") == server.text("interface") && !it.flag("disabled") },
                                "لا يمكن تشغيل " + server.text("name") + ": لا يوجد عنوان IP مقروء على " + server.text("interface"))
                            steps += Step.Set(NS.HOTSPOT, server.text(".id"), mapOf("disabled" to if (q.disabled) "yes" else "no"))
                            details += server.text("name") + " على " + server.text("interface") + ": " + if (q.disabled) "إيقاف" else "تشغيل"
                        }
                    }
                    if (steps.isEmpty() && errors.isEmpty()) errors += "كل الخوادم المرتبطة في الحالة المطلوبة بالفعل"
                    if (!q.disabled) warnings += "سيعود استقبال محاولات الدخول على كل الخوادم المرتبطة بهذا البروفايل."
                    flow = "بروفايل " + q.profile + " ← " + servers.size + " خادم Hotspot ← " + if (q.disabled) "متوقف" else "يعمل"
                }
                is Request.RouterServiceAccess -> {
                    val row = rows(NS.ROUTER_SERVICE).firstOrNull { it.text(".id") == q.id }
                    if (row == null) errors += "خدمة RouterOS لم تعد موجودة؛ أعد القراءة"
                    else {
                        val name = row.text("name").lowercase()
                        val manageable = setOf("ftp", "ssh", "telnet", "www", "www-ssl", "winbox")
                        need(name in manageable, "هذه الخدمة محمية ولا تُدار من هذا المعالج (خصوصاً API الذي يحمل اتصال التطبيق)")
                        val port = q.port.toIntOrNull()
                        need(port != null && port in 1..65535, "رقم المنفذ يجب أن يكون بين 1 و65535")
                        val allowed = q.address.split(',').map { it.trim() }.filter { it.isNotBlank() }
                        if (q.enabled) {
                            need(allowed.isNotEmpty(), "عند تشغيل خدمة إدارة يجب تحديد شبكة مسموح لها")
                            val ranges = allowed.flatMap { NS.parseRanges(it) }
                            need(ranges.size == allowed.size, "اكتب شبكات IPv4 بصيغة مثل 172.16.1.0/24")
                            val privateRanges = listOf("10.0.0.0/8", "172.16.0.0/12", "192.168.0.0/16").flatMap(NS::parseRanges)
                            need(ranges.isNotEmpty() && ranges.all { candidate -> privateRanges.any { it.first <= candidate.first && candidate.last <= it.last } },
                                "التشغيل مسموح للشبكات الخاصة فقط؛ لا تفتح خدمة الإدارة على الإنترنت")
                            need(name != "telnet", "Telnet غير مشفر؛ اتركه متوقفاً واستعمل SSH")
                            need(name != "www", "واجهة HTTP غير مشفرة؛ استعمل HTTPS (www-ssl)")
                        }
                        if (port != null && port in 1..65535 && q.enabled) {
                            rows(NS.ROUTER_SERVICE).filter { it.text(".id") != q.id && !it.flag("disabled") }
                                .firstOrNull { it.text("port").toIntOrNull() == port }
                                ?.let { errors += "المنفذ $port مستخدم من خدمة ${it.text("name")}" }
                        }
                        if (errors.isEmpty()) {
                            val values = linkedMapOf("disabled" to if (q.enabled) "no" else "yes")
                            if (port != null) values["port"] = port.toString()
                            if (allowed.isNotEmpty()) values["address"] = allowed.joinToString(",")
                            if (values.any { (key, value) -> !same(value, row[key]) })
                                steps += Step.Set(NS.ROUTER_SERVICE, q.id, values)
                            else errors += "الإعداد مطابق للحالة الحالية"
                            details += "${name.uppercase()}: ${if (q.enabled) "تشغيل" else "إيقاف"} · المنفذ $port · السماح: ${allowed.joinToString().ifBlank { "كما هو" }}"
                            when (name) {
                                "ftp" -> warnings += "FTP ينقل بيانات الدخول والملفات دون تشفير؛ استعمله داخل LAN/VPN فقط، وفضّل SFTP عبر SSH"
                                "www-ssl" -> warnings += "تأكد من صلاحية شهادة HTTPS قبل اعتماد الوصول"
                                "winbox" -> warnings += "Winbox واجهة إدارة كاملة؛ أبقِ السماح محصوراً بشبكة الإدارة"
                                "ssh" -> warnings += "SSH مشفر؛ استعمل مفاتيح/كلمات مرور قوية ولا تفتحه على الإنترنت"
                            }
                            flow = "جهاز من ${allowed.joinToString().ifBlank { "الشبكة المسموحة الحالية" }} ← ${name.uppercase()}:$port ← الراوتر"
                        }
                    }
                }
                is Request.ProtectDns -> protectDns(q.wan)
                is Request.Delete -> delete(q.path, q.id)
                is Request.Revert -> revert(q.steps)
                is Request.Reserve -> {
                    val mac = q.mac.uppercase()
                    need(Regex("([0-9A-F]{2}:){5}[0-9A-F]{2}").matches(mac), "عنوان MAC غير صحيح")
                    need(NS.ipOf(q.address) != null, "العنوان غير صحيح")
                    need(rows(NS.DHCP).any { it.text("name") == q.server }, "خادم DHCP غير موجود")
                    val mine = rows(NS.DHCP_LEASE).filter {
                        it.text("mac-address").equals(mac, ignoreCase = true) && it.text("server") in listOf(q.server, "all", "")
                    }
                    // عقد الجهاز الديناميكي نفسه ليس تعارضاً: هو ما سيُثبَّت
                    val current = mine.singleOrNull { it.flag("dynamic") && it.text("server") == q.server }
                    need(mine.none { !it.flag("dynamic") }, "للجهاز عنوان ثابت مسبقاً على هذا الخادم")
                    need(rows(NS.DHCP_LEASE).none { it.text("address") == q.address && it !in mine }, "العنوان مستعمل في عقد آخر")
                    if (current == null) {
                        add(NS.DHCP_LEASE, "mac-address", "server",
                            values = mapOf("mac-address" to mac, "address" to q.address, "server" to q.server))
                    } else {
                        val changed = q.address != current.text("address")
                        steps += Step.MakeStatic(current.text(".id"), mac, q.server, q.address.takeIf { changed })
                        if (changed) warnings += "الجهاز يأخذ العنوان الجديد عند تجديد عقده أو إعادة اتصاله"
                        if (current.text("address") in managementIps)
                            warnings += "هذا هو الجهاز الذي تدير منه الراوتر؛ تغيير عنوانه قد يقطع اتصالك"
                    }
                }
                is Request.ReleaseLease -> row(NS.DHCP_LEASE, q.id)?.let {
                    steps += Step.Remove(NS.DHCP_LEASE, q.id)
                    if (it.flag("dynamic")) undoable = false
                    warnings += "الجهاز يبقى على عنوانه حتى يجدد الطلب"
                }
                is Request.Toggle -> toggle(q.service, q.id)?.let {
                    steps += Step.Set(pathOf(q.service), q.id, mapOf("disabled" to if (q.disabled) "yes" else "no"))
                    if (q.service == NS.Service.HOTSPOT && q.disabled) hotspotRisk(it)
                    if (q.service == NS.Service.RADIUS && q.disabled) radiusRisk(it)
                    details += "${label(it)}: ${if (q.disabled) "من «مفعّل» إلى «معطل»" else "من «معطل» إلى «مفعّل»"}"
                    if (q.disabled) {
                        impact(q.service)
                        if (q.service == NS.Service.DHCP) dhcpStops(it)
                    }
                }
                is Request.Restart -> toggle(q.service, q.id)?.let { r ->
                    need(!r.flag("disabled"), "الخدمة متوقفة؛ شغّلها بدلاً من إعادة التشغيل")
                    // قد ينقطع الاتصال بعد التعطيل فلا يصل أمر التشغيل ولا التراجع
                    need(q.service != NS.Service.HOTSPOT || !managementOn(r.text("interface")),
                        "اتصال التطبيق يمر عبر واجهة هذا الـ Hotspot؛ أعد تشغيله من اتصال عبر واجهة أخرى")
                    steps += Step.Set(pathOf(q.service), q.id, mapOf("disabled" to "yes"))
                    steps += Step.Set(pathOf(q.service), q.id, mapOf("disabled" to "no"))
                    warnings += "قد تنقطع الجلسات الحالية"
                    undoable = false
                }
                is Request.Edit -> edit(q)
            }
            return Plan(if (errors.isEmpty()) steps.toList() else emptyList(), errors.distinct(), warnings.distinct(), flow,
                details.toList(), critical, undoable)
        }

        fun label(r: Row) = listOf("name", "service-name", "address", "regexp", "interface")
            .firstNotNullOfOrNull { k -> r[k]?.takeIf { it.isNotBlank() } } ?: r.text(".id")

        /** إيقاف Hotspot على واجهة الإدارة يحتاج إقراراً صريحاً. */
        fun hotspotRisk(server: Row) {
            if (!managementOn(server.text("interface"))) return
            critical = "اتصال التطبيق بالراوتر يمر عبر واجهة هذا الـ Hotspot (${server.text("interface")}). " +
                "إيقافه قد يقطع الإدارة، ولن يمكن التراجع من هذا الاتصال."
        }

        /** تحذير إيقاف خادم DHCP (تعطيلاً أو حذفاً). */
        fun dhcpStops(server: Row) {
            val name = server.text("name")
            val iface = server.text("interface")
            val leases = rows(NS.DHCP_LEASE).filter { it.text("server") == name && it.text("status") == "bound" }
            val time = server.text("lease-time").ifBlank { "المضبوطة" }
            critical = buildString {
                append("إيقاف DHCP «$name» على $iface: الأجهزة الجديدة لن تحصل على عنوان، ")
                append("والمتصلة (${leases.size} عقد نشط) تفقد اتصالها عند انتهاء مدة العقد ($time) ما لم يوجد خادم DHCP آخر.")
                if (managementOn(iface) || leases.any { it.text("address") in managementIps })
                    append(" تنبيه: اتصالك بالراوتر يمر عبر هذه الشبكة وقد تفقد الإدارة.")
            }
            if (rows(NS.HOTSPOT).any { !it.flag("disabled") && it.text("interface") == iface })
                warnings += "Hotspot على $iface يعتمد على DHCP؛ لن تصل أجهزة جديدة إلى صفحة الدخول"
        }

        /** من يشير إلى هذا الاسم. المسار غير المقروء يُذكر كي لا يُفترض أنه فارغ. */
        fun staticOnly(server: Row) {
            val name = server.text("name")
            val count = rows(NS.DHCP_LEASE).count { it.text("server") == name && it.flag("dynamic") }
            critical = "DHCP «$name» سيخدم العقود الثابتة فقط: $count جهازاً بعقد ديناميكي يفقد اتصاله عند انتهاء عقده، " +
                "ولن تحصل أجهزة جديدة على عنوان." +
                if (managementOn(server.text("interface"))) " تنبيه: اتصالك بالراوتر يمر عبر هذه الشبكة وقد تفقد الإدارة." else ""
        }

        fun checkUnused(path: String, name: String, state: Map<String, List<Row>>) {
            val used = REFERENCES[path].orEmpty().flatMap { (table, field) ->
                if (table !in state) {
                    if (table !in tables) warnings += "تعذر التحقق من الاستعمال في $table"
                    emptyList()
                } else state.getValue(table).filter { it.text(field) == name }.map { "$table: ${label(it)}" }
            }
            if (used.isNotEmpty()) errors += "«$name» مستعمل؛ عدّل أو احذف أولاً: ${used.take(5).joinToString("، ")}" +
                if (used.size > 5) " و${used.size - 5} غيرها" else ""
        }

        fun delete(path: String, id: String) {
            need(path in DELETABLE, "لا يُحذف من $path عبر هذا المركز")
            if (path !in DELETABLE) return
            val r = row(path, id) ?: return
            need(!r.flag("dynamic"), "السطر ديناميكي ولا يُحذف")
            val name = r.text("name")
            fun sessions(path: String, filter: (Row) -> Boolean) {
                val n = rows(path).count(filter)
                if (n > 0) warnings += "يوجد $n جلسة نشطة قد تنقطع"
            }
            when (path) {
                NS.PPPOE -> {
                    sessions(NS.PPP_ACTIVE) { it.text("service") == "pppoe" }
                    warnings += "يبقى البروفايل ونطاق العناوين؛ احذفهما من العناصر المرتبطة إن لم يعودا مستعملين"
                }
                NS.HOTSPOT -> {
                    sessions(NS.HOTSPOT_ACTIVE) { it.text("server") == name }
                    hotspotRisk(r)
                    warnings += "يبقى ملف Hotspot ونطاق العناوين وخادم DHCP إن وُجد"
                }
                NS.DHCP -> {
                    dhcpStops(r)
                    impact(NS.Service.DHCP)
                    val static = rows(NS.DHCP_LEASE).count { it.text("server") == name && !it.flag("dynamic") }
                    if (static > 0) warnings += "$static عقد ثابت مربوط بهذا الخادم سيبقى بلا خادم"
                    if (rows(NS.DHCP_LEASE).any { it.text("server") == name && it.flag("dynamic") })
                        warnings += "العقود الديناميكية تزول ولا يعيدها التراجع"
                }
                NS.RADIUS -> {
                    radiusRisk(r)
                    val others = rows(NS.RADIUS).filter { it.text(".id") != id && !it.flag("disabled") }
                        .flatMap { it.text("service").split(',') }.toSet()
                    r.text("service").split(',').filter { it.isNotBlank() && it !in others }.forEach {
                        warnings += "لا يبقى خادم RADIUS لخدمة $it؛ قد يتوقف دخول مستخدميها"
                    }
                    if (r[NS.HAS_SECRET] == "false") warnings += "المفتاح السري غير مقروء؛ التراجع يعيد السطر بلا مفتاح"
                    warnings += "التراجع يعيد السطر في آخر الترتيب"
                }
                NS.HOTSPOT_PROFILE -> {
                    need(!r.flag("default") && name != "default", "الملف الافتراضي لا يُحذف")
                    checkUnused(path, name, tables)
                }
                NS.POOL -> checkUnused(path, name, tables)
                NS.DHCP_NETWORK -> if (rows(NS.DHCP).any { !it.flag("disabled") })
                    warnings += "أجهزة الشبكة ${r.text("address")} لن تحصل على البوابة وDNS من DHCP"
                DNS_STATIC -> warnings += "التراجع يعيد السجل في آخر الترتيب"
            }
            r.entries.filter { it.key != ".id" && it.key != NS.HAS_SECRET }
                .forEach { details += "${it.key}: ${masked(it.key, it.value)}" }
            steps += Step.Remove(path, id)
        }

        fun edit(q: Request.Edit) {
            val r = row(q.path, q.id) ?: return
            need(q.field in EDITABLE[q.path].orEmpty(), "الحقل غير قابل للتعديل")
            need(!r.flag("dynamic"), "السطر ديناميكي ولا يُعدّل")
            val value = q.value.trim()
            need(value.isNotBlank() || q.field in CLEARABLE, "القيمة فارغة")
            if (value.isNotBlank()) invalid(q.path, q.field, value, q.id)?.let { errors += it }
            val old = r.text(q.field)
            need(q.field == "secret" || !same(value, old), "القيمة مطابقة للحالية")
            if (q.path == NS.DHCP && q.field == "address-pool") {
                if (value == "static-only") staticOnly(r)
                else warnings += "الأجهزة ستحصل على عناوين من نطاق آخر عند تجديد العقد"
            }
            steps += Step.Set(q.path, q.id, mapOf(q.field to value))
            if (q.path == NS.RADIUS && q.field != "timeout") radiusRisk(r)
            if (q.field == "html-directory") warnings += "صفحات الدخول والإعلانات مرتبطة بالمجلد الحالي؛ تأكد أن المجلد الجديد يحوي login.html"
            details += if (q.field == "secret") "secret: يُستبدل المفتاح السري"
            else "${label(r)} · ${q.field}: من «${masked(q.field, old)}» إلى «${masked(q.field, value)}»"
            warnings += "قد يؤثر التعديل على كل من يستعمل هذا السطر"
        }

        /** سبب رفض القيمة، أو null إن كانت مقبولة. */
        fun invalid(path: String, field: String, value: String, id: String): String? {
            fun ip(v: String) = NS.ipOf(v) != null
            fun exists(table: String) = rows(table).any { it.text("name") == value }
            val ok = when (field) {
                "gateway" -> value.split(',').all { ip(it.trim()) }
                "address" -> ip(value) || IPV6.matches(value)
                "local-address", "remote-address" -> ip(value) || exists(NS.POOL)
                "dns-server" -> value.split(',').all { ip(it.trim()) }
                "authentication-port", "accounting-port" -> value.toIntOrNull()?.let { it in 1..65535 } == true
                "max-mtu", "max-mru" -> value.toIntOrNull()?.let { it in 512..65535 } == true
                "lease-time", "ttl", "timeout" -> DURATION.matches(value)
                "idle-timeout" -> value == "none" || DURATION.matches(value)
                "use-radius", "one-session-per-host" -> value in listOf("yes", "no", "true", "false")
                "address-pool" -> exists(NS.POOL) || (path == NS.DHCP && value == "static-only") || (path == NS.HOTSPOT && value == "none")
                "profile" -> exists(NS.HOTSPOT_PROFILE)
                "default-profile" -> exists(NS.PPP_PROFILE)
                "name" -> ' ' !in value
                "ranges" -> value.split(',').all { NS.parseRanges(it).size == 1 }
                else -> true
            }
            if (!ok) return "قيمة غير صالحة للحقل $field"
            if (field == "ranges") {
                val mine = NS.parseRanges(value)
                rows(NS.POOL).filter { it.text(".id") != id }.firstOrNull { p ->
                    NS.parseRanges(p.text("ranges")).any { a -> mine.any { a.first <= it.last && it.first <= a.last } }
                }?.let { return "النطاق يتداخل مع ${it.text("name")}" }
            }
            return null
        }

        /** يتحقق من أن الراوتر ما زال على ما تركته العملية، خطوة بخطوة على نسخة محاكاة. */
        fun revert(wanted: List<Step>) {
            need(wanted.isNotEmpty(), "لا توجد خطوات للتراجع")
            val state = tables.mapValues { it.value.toMutableList() }.toMutableMap()
            fun changed(path: String) { errors += "تغيّرت $path منذ العملية؛ لا يمكن التراجع تلقائياً" }
            fun matches(r: Row, expect: Map<String, String>) =
                expect.all { (k, v) -> k in SENSITIVE || same(v, r[k]) }
            for (s in wanted) {
                val list = state.getOrPut(s.path) { mutableListOf() }
                when (s) {
                    is Step.Set -> {
                        val i = if (s.id == null) (if (list.isEmpty()) -1 else 0) else list.indexOfFirst { it[".id"] == s.id }
                        if (i < 0 || !matches(list[i], s.expect)) { changed(s.path); continue }
                        s.values.forEach { (k, v) -> details += "${label(list[i])} · $k: من «${masked(k, list[i].text(k))}» إلى «${masked(k, v)}»" }
                        if (s.path == NS.DHCP && s.values["disabled"]?.let { same("yes", it) } == true) dhcpStops(list[i])
                        if (s.path == NS.DHCP && s.values["address-pool"] == "static-only") staticOnly(list[i])
                        list[i] = list[i] + s.values
                    }
                    is Step.Remove -> {
                        val r = list.firstOrNull { it[".id"] == s.id }
                        if (r == null || !matches(r, s.expect)) { changed(s.path); continue }
                        details += "يُحذف من ${s.path}: ${label(r)}"
                        checkUnused(s.path, r.text("name"), state)
                        if (s.path == NS.DHCP) dhcpStops(r)
                        if (s.path == NS.ADDRESS && managementOn(r.text("interface")))
                            critical = "حذف العنوان ${r.text("address")} من ${r.text("interface")} قد يقطع اتصالك بالراوتر"
                        if (s.path == NS.ADDRESS && listOf(NS.DHCP, NS.HOTSPOT).any { t ->
                                state[t].orEmpty().any { it.text("interface") == r.text("interface") } })
                            warnings += "ما زال على ${r.text("interface")} خادم يعتمد على هذا العنوان"
                        list.remove(r)
                    }
                    is Step.Add -> {
                        if (list.any { r -> s.key.all { same(s.values.getValue(it), r[it]) } }) { changed(s.path); continue }
                        details += "يعاد إلى ${s.path}: " + s.values.entries.joinToString(" ") { "${it.key}=${masked(it.key, it.value)}" }
                        list.add(s.values)
                    }
                    is Step.MakeStatic -> errors += "خطوة لا تقبل التراجع"
                }
                steps += s
            }
            undoable = false
            flow = "تراجع عن عملية سابقة"
        }

        fun hasRadius(service: String) = rows(NS.RADIUS).any { !it.flag("disabled") && service in it.text("service").split(',') }

        fun toggle(service: NS.Service, id: String): Row? {
            need(service != NS.Service.DNS && service != NS.Service.NTP, "هذه الخدمة لا تُعطّل من هنا؛ عدّل إعداداتها")
            val r = row(pathOf(service), id) ?: return null
            if (service == NS.Service.HOTSPOT && managementOn(r.text("interface")))
                warnings += "اتصال التطبيق يمر عبر واجهة هذا الـ Hotspot"
            return r
        }

        fun impact(service: NS.Service) {
            NS.analyze(tables).impactOfDisabling(service).forEach { warnings += "يتأثر: ${it.from} (عبر ${it.via})" }
        }
    }

    /** الوصول للراوتر كما يحتاجه المنفّذ؛ يسمح باختباره دون راوتر. */
    interface Io {
        suspend fun print(path: String): List<Row>
        suspend fun add(path: String, values: Map<String, String>)
        suspend fun set(path: String, id: String?, values: Map<String, String>)
        suspend fun remove(path: String, id: String)
        suspend fun command(path: String, values: Map<String, String>) {
            throw UnsupportedOperationException(path)
        }
    }

    /** [undo] خطوات عكسية جاهزة للتنفيذ؛ فارغة إن تعذر التراجع و[undoNote] يقول لماذا. */
    data class Outcome(val ok: Boolean, val message: String, val rollbackFailed: List<String> = emptyList(),
                       val undo: List<Step> = emptyList(), val undoNote: String? = null)

    private fun same(wanted: String, actual: String?): Boolean {
        // الراوتر قد يعيد ترتيب القوائم مثل service=hotspot,ppp
        fun norm(v: String) = when (v) { "yes" -> "true"; "no" -> "false"; else -> v.split(',').sorted().joinToString(",") }
        return norm(wanted) == norm(actual.orEmpty())
    }

    /** نسخة السطر القابلة لإعادة الإضافة، أو null إن لم يكن للمسار قائمة حقول. */
    private fun restoreStep(path: String, old: Row): Step.Add? {
        val allowed = PlanWritable.WRITABLE[path] ?: return null
        if (old.flag("dynamic")) return null
        val values = old.filter { it.key in allowed && it.value.isNotEmpty() }
        val key = KEYS[path].orEmpty().filter { it in values }.ifEmpty { values.keys.toList() }
        return if (values.isEmpty()) null else Step.Add(path, values, key)
    }

    /** ينفّذ الخطوات بالترتيب ويتحقق من كل منها. عند أي فشل يتراجع عمّا نُفّذ بالترتيب العكسي. */
    suspend fun execute(plan: Plan, io: Io): Outcome {
        if (!plan.executable) return Outcome(false, plan.errors.joinToString().ifEmpty { "لا توجد تغييرات" })
        val undo = mutableListOf<Pair<String, suspend () -> Unit>>()
        val inverse = mutableListOf<Step>()
        var lost: String? = null
        val unverified = linkedSetOf<String>()
        suspend fun find(path: String, id: String?) =
            io.print(path).let { rows -> if (id == null) rows.firstOrNull() else rows.firstOrNull { it[".id"] == id } }
        try {
            for (step in plan.steps) when (step) {
                is Step.Add -> {
                    fun matches(r: Row) = step.key.all { same(step.values.getValue(it), r[it]) }
                    val before = io.print(step.path).mapNotNull { it[".id"] }.toSet()
                    suspend fun created() = io.print(step.path).filter { it[".id"] !in before && matches(it) }
                    // التراجع يُسجَّل قبل الإضافة: قد يُنفَّذ الأمر ثم يضيع الرد
                    undo += "حذف المضاف في ${step.path}" to suspend { created().forEach { io.remove(step.path, it.getValue(".id")) } }
                    io.add(step.path, step.values)
                    val new = created()
                    check(new.size == 1) { "لم يظهر السطر المضاف في ${step.path}" }
                    inverse += Step.Remove(step.path, new.single().getValue(".id"),
                        step.key.filter { it !in SENSITIVE }.associateWith { new.single()[it].orEmpty() })
                }
                is Step.Set -> {
                    val old = checkNotNull(find(step.path, step.id)) { "العنصر غير موجود في ${step.path}" }
                    // الحقل الغائب يُستعاد بالتفريغ إن كان يقبله؛ السر المخفي لا يُستعاد
                    val previous = step.values.keys.mapNotNull { k ->
                        (old[k] ?: "".takeIf { k in CLEARABLE })?.let { k to it }
                    }.toMap()
                    if (previous.isNotEmpty()) undo += "استعادة ${step.path}" to suspend { io.set(step.path, step.id, previous) }
                    io.set(step.path, step.id, step.values)
                    val now = checkNotNull(find(step.path, step.id)) { "اختفى العنصر من ${step.path}" }
                    step.values.forEach { (k, v) ->
                        val result = PlanReadBack.applied(k, v, now[k], SENSITIVE, ::same)
                        check(result != false) { "لم يطبّق الراوتر $k" }
                        if (result == null) unverified += k
                    }
                    // مع القيم المكتوبة تُسجَّل هوية السطر: المعرّف .id وحده قد يشير لاحقاً إلى غيره
                    val identity = if (step.id == null) emptyList() else KEYS[step.path].orEmpty().filter { it in now }
                    if (previous.size == step.values.size)
                        inverse += Step.Set(step.path, step.id, previous,
                            (identity + step.values.keys).filter { it !in SENSITIVE }.associateWith { now[it].orEmpty() })
                    else lost = "القيمة السابقة غير مقروءة من ${step.path}"
                }
                is Step.MakeStatic -> {
                    suspend fun mine() = io.print(step.path).filter {
                        it.text("mac-address").equals(step.mac, ignoreCase = true) && it.text("server") == step.server
                    }
                    check(mine().any { it[".id"] == step.id && it.flag("dynamic") }) { "تغيّر عقد الجهاز" }
                    // يُسجَّل قبل الأمر: قد يُنفَّذ ثم يضيع الرد. حذف الثابت يعيد الجهاز إلى العقود الديناميكية عند تجديده
                    undo += "حذف العقد الثابت" to suspend {
                        mine().filter { !it.flag("dynamic") }.forEach { io.remove(step.path, it.getValue(".id")) }
                    }
                    io.command(NS.MAKE_STATIC, mapOf(".id" to step.id))
                    var made = checkNotNull(mine().singleOrNull { !it.flag("dynamic") }) { "لم يحوّل الراوتر العقد إلى ثابت" }
                    if (step.address != null) {
                        io.set(step.path, made.getValue(".id"), mapOf("address" to step.address))
                        made = checkNotNull(mine().singleOrNull { !it.flag("dynamic") }) { "اختفى العقد الثابت" }
                        check(made["address"] == step.address) { "لم يطبّق الراوتر العنوان الجديد" }
                    }
                    inverse += Step.Remove(step.path, made.getValue(".id"),
                        mapOf("mac-address" to made.text("mac-address"), "server" to step.server))
                }
                is Step.Remove -> {
                    val old = checkNotNull(find(step.path, step.id)) { "العنصر غير موجود في ${step.path}" }
                    val restore = restoreStep(step.path, old)
                    if (restore != null) undo += "إعادة المحذوف إلى ${step.path}" to suspend {
                        // إن رُفض الحذف فالسطر باقٍ وإعادته تكرّره
                        if (find(step.path, step.id) == null) io.add(step.path, restore.values)
                    }
                    io.remove(step.path, step.id)
                    check(find(step.path, step.id) == null) { "لم يُحذف العنصر من ${step.path}" }
                    if (restore != null) inverse += restore else lost = "المحذوف من ${step.path} لا يمكن إعادته"
                }
            }
        } catch (e: Exception) {
            val failed = mutableListOf<String>()
            // التراجع يكتمل حتى لو أُلغيت العملية (انتهاء المهلة أو مغادرة الشاشة)
            withContext(NonCancellable) {
                undo.asReversed().forEach { (label, action) ->
                    try { action() } catch (x: Exception) { failed += label }
                }
            }
            if (e is java.util.concurrent.CancellationException) throw e
            return Outcome(false, "فشل التنفيذ: ${e.message}. " +
                if (failed.isEmpty()) "تم التراجع." else "تعذر التراجع عن بعض الخطوات، راجع الراوتر.", failed)
        }
        val note = lost ?: "هذه العملية لا تقبل التراجع".takeIf { !plan.undoable }
        val message = if (unverified.isEmpty()) "تم التنفيذ والتحقق من الإعدادات"
        else "تم التنفيذ، لكن تعذر التحقق من: ${unverified.joinToString("، ")}"
        return Outcome(true, message,
            undo = if (note == null) inverse.asReversed().toList() else emptyList(), undoNote = note)
    }

    const val PPP_SECRET = "/ppp/secret"
    const val HOTSPOT_USER_PROFILE = "/ip/hotspot/user/profile"

    /** من يشير إلى اسم عنصر من كل مسار: (الجدول، الحقل). */
    private val REFERENCES = mapOf(
        NS.PPP_PROFILE to listOf(NS.PPPOE to "default-profile", PPP_SECRET to "profile"),
        NS.HOTSPOT_PROFILE to listOf(NS.HOTSPOT to "profile"),
        NS.POOL to listOf(NS.DHCP to "address-pool", NS.HOTSPOT to "address-pool", NS.PPP_PROFILE to "remote-address",
            NS.PPP_PROFILE to "local-address", NS.POOL to "next-pool", HOTSPOT_USER_PROFILE to "address-pool",
            PPP_SECRET to "remote-address")
    )

    private val HOSTNAME = Regex("""(?=.{1,253}$)([a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?\\.)+[a-z][a-z0-9-]{0,61}[a-z0-9]""")
    private val ZONE = Regex("""[A-Za-z_]+(/[A-Za-z0-9_+\-]+){1,2}""")

    private val IPV6 = Regex("""(?=.*:.*:)[0-9A-Fa-f:.]+(%\w+)?""")

    private val DURATION = Regex("""(?=.)(\d+w)?(\d+d)?(\d+h)?(\d+m(?!s))?(\d+s)?(\d+ms)?|(\d+d )?\d{1,2}:\d{2}:\d{2}|\d+""")

    /** حقول يقبل الراوتر تفريغها. */
    private val CLEARABLE = setOf("rate-limit", "dns-server", "domain", "dns-name", "service-name", "local-address", "remote-address",
        "server-dns-names", "servers")

    /** ما يميّز السطر عند إعادة إضافته. */
    private val KEYS = mapOf(
        NS.PPPOE to listOf("service-name", "interface"), NS.HOTSPOT to listOf("name"), NS.DHCP to listOf("name"),
        NS.RADIUS to listOf("address", "service"), NS.PPP_PROFILE to listOf("name"), NS.HOTSPOT_PROFILE to listOf("name"),
        NS.POOL to listOf("name"), NS.DHCP_NETWORK to listOf("address"), NS.ADDRESS to listOf("address", "interface"),
        NS.DHCP_LEASE to listOf("mac-address", "server"), DNS_STATIC to listOf("name", "regexp", "address", "type"),
        NAT to listOf("chain", "src-address", "out-interface"),
        FILTER to listOf("chain", "protocol", "dst-port", "in-interface", "action")
    )
}
