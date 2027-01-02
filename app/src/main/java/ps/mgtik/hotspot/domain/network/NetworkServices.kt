package ps.mgtik.hotspot.domain.network

/**
 * محرك مركز خدمات الشبكة: حالة PPPoE Server وHotspot وDHCP وRADIUS (كعميل) وDNS وNTP (كعميل) وتعارضاتها وترابطها.
 * قراءة فقط، على مسارات RouterOS 6.49.23 مع مراعاة اختلاف حقول v7. «مفعّلة» تعني أن الإعداد سليم ظاهرياً، لا أن الخدمة اختُبرت.
 */
object NetworkServices {
    enum class Service { PPPOE, HOTSPOT, DHCP, RADIUS, DNS, NTP }
    enum class State { ENABLED, STOPPED, NEEDS_SETUP, PROBLEM, REVIEW, UNAVAILABLE }
    enum class Severity { ERROR, WARNING, INFO }

    data class Issue(val service: Service, val severity: Severity, val code: String, val message: String, val fix: String? = null)

    /** [from] تعتمد على [to]. [via] العنصر الذي ينشئ الاعتماد. */
    data class Dependency(val from: Service, val to: Service, val via: String)

    enum class RuntimeState { HAS_ACTIVE_SESSIONS, CONFIGURED_IDLE, STOPPED, NOT_CONFIGURED, UNKNOWN }

    data class Status(val service: Service, val state: State, val enabled: Int, val total: Int, val activeSessions: Int?, val boundLeases: Int? = null) {
        /**
         * دليل التشغيل الفعلي منفصل عن سلامة الإعداد:
         * جلسة موجبة تثبت وجود نشاط، والصفر يعني لا توجد جلسات مرصودة لا أن الخدمة معطلة.
         * الخدمات التي لا تملك عداد جلسات موثوقاً تبقى UNKNOWN.
         */
        val runtimeState: RuntimeState get() = when {
            activeSessions != null && activeSessions > 0 -> RuntimeState.HAS_ACTIVE_SESSIONS
            activeSessions != null && state == State.STOPPED -> RuntimeState.STOPPED
            activeSessions != null && state == State.NEEDS_SETUP -> RuntimeState.NOT_CONFIGURED
            activeSessions != null && state == State.UNAVAILABLE -> RuntimeState.UNKNOWN
            activeSessions != null && state in setOf(State.ENABLED, State.REVIEW, State.PROBLEM) -> RuntimeState.CONFIGURED_IDLE
            else -> RuntimeState.UNKNOWN
        }
    }

    data class Report(val statuses: Map<Service, Status>, val issues: List<Issue>, val dependencies: List<Dependency>) {
        /** ما الذي يتأثر بتعطيل [service]، مباشرة أو بالتبعية. */
        fun impactOfDisabling(service: Service): List<Dependency> {
            val hit = linkedSetOf<Dependency>()
            val queue = ArrayDeque(listOf(service))
            val seen = hashSetOf(service)
            while (queue.isNotEmpty()) {
                val target = queue.removeFirst()
                dependencies.filter { it.to == target && it.from != service }.forEach {
                    hit += it
                    if (seen.add(it.from)) queue.add(it.from)
                }
            }
            return hit.toList()
        }
    }

    const val PPPOE = "/interface/pppoe-server/server"
    const val PPP_PROFILE = "/ppp/profile"
    const val PPP_AAA = "/ppp/aaa"
    const val PPP_ACTIVE = "/ppp/active"
    const val HOTSPOT = "/ip/hotspot"
    const val HOTSPOT_PROFILE = "/ip/hotspot/profile"
    const val HOTSPOT_ACTIVE = "/ip/hotspot/active"
    const val DHCP = "/ip/dhcp-server"
    const val DHCP_NETWORK = "/ip/dhcp-server/network"
    const val DHCP_LEASE = "/ip/dhcp-server/lease"
    /** تحويل عقد ديناميكي إلى ثابت؛ يستعمله هذا المركز ومركز الشبكة. */
    const val MAKE_STATIC = "$DHCP_LEASE/make-static"
    const val RADIUS = "/radius"
    const val DNS = "/ip/dns"
    /** خدمات الإدارة المدمجة في RouterOS مثل FTP وSSH وWinbox. */
    const val ROUTER_SERVICE = "/ip/service"
    const val POOL = "/ip/pool"
    const val ADDRESS = "/ip/address"
    const val BRIDGE_PORT = "/interface/bridge/port"
    const val NTP_CLIENT = "/system/ntp/client"
    const val CLOCK = "/system/clock"

    val PATHS = listOf(PPPOE, PPP_PROFILE, PPP_AAA, PPP_ACTIVE, HOTSPOT, HOTSPOT_PROFILE, HOTSPOT_ACTIVE, DHCP,
        DHCP_NETWORK, DHCP_LEASE, RADIUS, DNS, POOL, ADDRESS, "/interface", BRIDGE_PORT,
        NTP_CLIENT, CLOCK, ROUTER_SERVICE)

    /** علامة يضعها مصدر القراءة بدل السر نفسه. */
    const val HAS_SECRET = "has-secret"

    /** [tables] صفوف كل مسار؛ [unavailable] المسارات التي رفضها الراوتر (لا تُعامل كفارغة). */
    fun analyze(tables: Map<String, List<Row>>, unavailable: Set<String> = emptySet()): Report =
        Analysis(tables, unavailable).run()

    /** بحث موحّد داخل إعدادات الخدمة: الاسم، الواجهة، العنوان، التعليق وأي حقل مقروء. */
    fun filterRows(rows: List<Row>, query: String): List<Row> {
        val needle = query.trim()
        if (needle.isEmpty()) return rows
        return rows.filter { row -> row.any { (key, value) ->
            key.contains(needle, ignoreCase = true) || value.contains(needle, ignoreCase = true)
        } }
    }

    private class Analysis(val tables: Map<String, List<Row>>, val unavailable: Set<String>) {
        val issues = mutableListOf<Issue>()
        val deps = linkedSetOf<Dependency>()

        fun rows(path: String) = tables[path].orEmpty()
        fun known(path: String) = path !in unavailable
        fun List<Row>.on() = filter { !it.flag("disabled") }
        fun issue(s: Service, sev: Severity, code: String, message: String, fix: String? = null) {
            issues += Issue(s, sev, code, message, fix)
        }

        val pools = rows(POOL).associateBy { it.text("name") }
        val addresses = rows(ADDRESS).on().filter { !it.flag("invalid") }
        val slaves = rows(BRIDGE_PORT).on().associate { it.text("interface") to it.text("bridge") }
        val pppoe = rows(PPPOE)
        val hotspots = rows(HOTSPOT)
        val dhcp = rows(DHCP)
        val radius = rows(RADIUS)
        val dns = rows(DNS).firstOrNull().orEmpty()

        fun hasAddress(iface: String) = addresses.any { it.text("interface") == iface || it.text("actual-interface") == iface }
        fun radiusFor(service: String) = radius.on().any { service in it.text("service").split(',') }

        fun run(): Report {
            interfaces()
            pools()
            dhcpServers()
            hotspotServers()
            pppoeServers()
            radiusClient()
            resolver()
            timeSync()
            return Report(Service.values().associateWith(::status), issues.distinct(), deps.toList())
        }

        fun interfaces() {
            listOf(Service.DHCP to dhcp, Service.HOTSPOT to hotspots, Service.PPPOE to pppoe).forEach { (service, servers) ->
                servers.on().forEach { s ->
                    val iface = s.text("interface")
                    slaves[iface]?.let {
                        issue(service, Severity.ERROR, "slave-port", "الخادم على $iface وهو منفذ تابع للجسر $it", "انقل الخادم إلى $it")
                    }
                    if (s.flag("invalid")) issue(service, Severity.ERROR, "invalid", "الراوتر يعدّ الخادم على $iface غير صالح (invalid)")
                }
                servers.on().groupBy { it.text("interface") }.filter { it.value.size > 1 && service != Service.PPPOE }
                    .forEach { (iface, _) -> issue(service, Severity.ERROR, "duplicate", "أكثر من خادم مفعّل على $iface") }
            }
            val pppoeIfaces = pppoe.on().map { it.text("interface") }.toSet()
            (dhcp.on() + hotspots.on()).map { it.text("interface") }.filter { it in pppoeIfaces }.distinct().forEach {
                issue(Service.PPPOE, Severity.WARNING, "shared-interface",
                    "PPPoE على $it مع DHCP أو Hotspot على الواجهة نفسها؛ قد يتصل الجهاز دون PPPoE")
            }
        }

        fun pools() {
            val ranges = pools.mapValues { parseRanges(it.value.text("ranges")) }
            val names = ranges.keys.toList()
            for (i in names.indices) for (j in i + 1 until names.size) {
                val overlap = ranges.getValue(names[i]).any { a -> ranges.getValue(names[j]).any { b -> a.first <= b.last && b.first <= a.last } }
                if (!overlap) continue
                usersOf(names[i]).plus(usersOf(names[j])).ifEmpty { setOf(Service.DHCP) }.forEach {
                    issue(it, Severity.WARNING, "pool-overlap", "تداخل عناوين بين ${names[i]} و${names[j]}")
                }
            }
            val own = addresses.mapNotNull { ipOf(it.text("address").substringBefore('/')) }
            ranges.forEach { (name, list) ->
                if (own.any { ip -> list.any { ip in it } }) usersOf(name).forEach {
                    issue(it, Severity.WARNING, "pool-has-router-ip", "النطاق $name يشمل عنوان الراوتر نفسه")
                }
            }
        }

        fun usersOf(pool: String): Set<Service> = buildSet {
            if (dhcp.on().any { it.text("address-pool") == pool }) add(Service.DHCP)
            if (hotspots.on().any { it.text("address-pool") == pool }) add(Service.HOTSPOT)
            if (pppoe.on().isNotEmpty() && rows(PPP_PROFILE).any { it.text("remote-address") == pool }) add(Service.PPPOE)
        }

        fun missingPool(service: Service, owner: String, pool: String) {
            if (pool.isBlank() || pool == "none" || pool == "static-only" || ipOf(pool) != null) return
            if (known(POOL) && pool !in pools) issue(service, Severity.ERROR, "pool-missing", "$owner يشير إلى نطاق غير موجود: $pool")
        }

        fun dhcpServers() = dhcp.on().forEach { s ->
            val name = s.text("name")
            val iface = s.text("interface")
            missingPool(Service.DHCP, name, s.text("address-pool"))
            val relayed = s.text("relay").let { it.isNotBlank() && it != "0.0.0.0" }
            if (relayed) return@forEach
            if (known(ADDRESS) && !hasAddress(iface))
                issue(Service.DHCP, Severity.ERROR, "no-address", "لا عنوان IP على $iface لخادم $name", "أضف عنواناً للواجهة")
            val first = pools[s.text("address-pool")]?.let { parseRanges(it.text("ranges")).firstOrNull()?.first }
            if (first != null && known(DHCP_NETWORK) && rows(DHCP_NETWORK).none { inSubnet(first, it.text("address")) })
                issue(Service.DHCP, Severity.WARNING, "no-network", "لا يوجد DHCP Network يغطي نطاق $name", "أضف Network مع Gateway وDNS")
        }

        fun hotspotServers() {
            val profiles = rows(HOTSPOT_PROFILE).associateBy { it.text("name") }
            hotspots.on().forEach { h ->
                val name = h.text("name")
                val iface = h.text("interface")
                missingPool(Service.HOTSPOT, name, h.text("address-pool"))
                if (known(ADDRESS) && !hasAddress(iface))
                    issue(Service.HOTSPOT, Severity.ERROR, "no-address", "لا عنوان IP على $iface لخادم $name")
                if (dhcp.on().any { it.text("interface") == iface }) deps += Dependency(Service.HOTSPOT, Service.DHCP, iface)
                if (known(DNS)) deps += Dependency(Service.HOTSPOT, Service.DNS, name)
                val profile = profiles[h.text("profile")]
                if (profile == null) {
                    if (known(HOTSPOT_PROFILE)) issue(Service.HOTSPOT, Severity.ERROR, "profile-missing", "ملف $name غير موجود")
                } else if (profile.flag("use-radius")) {
                    deps += Dependency(Service.HOTSPOT, Service.RADIUS, profile.text("name"))
                    if (known(RADIUS) && !radiusFor("hotspot")) issue(Service.HOTSPOT, Severity.ERROR, "radius-missing",
                        "الملف ${profile.text("name")} يطلب RADIUS ولا يوجد إعداد مفعّل لخدمة hotspot", "فعّل RADIUS لخدمة hotspot")
                }
            }
        }

        fun pppoeServers() {
            if (pppoe.on().isEmpty()) return
            val profiles = rows(PPP_PROFILE).associateBy { it.text("name") }
            val useRadius = rows(PPP_AAA).firstOrNull()?.flag("use-radius") == true
            pppoe.on().forEach { s ->
                val name = s.text("service-name").ifBlank { s.text("interface") }
                val profile = profiles[s.text("default-profile")]
                if (profile == null) {
                    if (known(PPP_PROFILE)) issue(Service.PPPOE, Severity.ERROR, "profile-missing", "البروفايل الافتراضي لـ $name غير موجود")
                    return@forEach
                }
                listOf("local-address", "remote-address").forEach { key ->
                    val value = profile.text(key)
                    if (value.isBlank()) issue(Service.PPPOE, Severity.WARNING, "no-$key",
                        "البروفايل ${profile.text("name")} بلا $key؛ يجب أن يأتي من المستخدم أو RADIUS")
                    else missingPool(Service.PPPOE, profile.text("name"), value)
                }
                if (profile.text("dns-server").isBlank() && known(DNS)) deps += Dependency(Service.PPPOE, Service.DNS, profile.text("name"))
            }
            if (useRadius) {
                deps += Dependency(Service.PPPOE, Service.RADIUS, "/ppp aaa")
                if (known(RADIUS) && !radiusFor("ppp")) issue(Service.PPPOE, Severity.ERROR, "radius-missing",
                    "PPP يطلب RADIUS ولا يوجد إعداد مفعّل لخدمة ppp", "فعّل RADIUS لخدمة ppp")
            }
        }

        fun radiusClient() {
            radius.on().forEach {
                val address = it.text("address")
                if (address.isBlank() || address == "0.0.0.0") issue(Service.RADIUS, Severity.ERROR, "no-server", "إعداد RADIUS بلا عنوان خادم")
                if (it[HAS_SECRET] == "false") issue(Service.RADIUS, Severity.WARNING, "no-secret", "إعداد RADIUS ($address) بلا مفتاح سري")
            }
            val aaa = rows(PPP_AAA).firstOrNull()
            if (radiusFor("ppp") && aaa != null && !aaa.flag("use-radius")) issue(Service.RADIUS, Severity.WARNING, "ppp-not-using",
                "يوجد RADIUS لخدمة ppp لكن use-radius غير مفعّل في PPP AAA")
            if (radiusFor("hotspot") && known(HOTSPOT_PROFILE) && rows(HOTSPOT_PROFILE).none { it.flag("use-radius") })
                issue(Service.RADIUS, Severity.WARNING, "hotspot-not-using", "يوجد RADIUS لخدمة hotspot لكن لا ملف Hotspot يستعمله")
        }

        fun resolver() {
            if (!known(DNS)) return
            val servers = dns.text("servers").isNotBlank() || dns.text("dynamic-servers").isNotBlank()
            val remote = dns.flag("allow-remote-requests")
            if (!servers) issue(Service.DNS, Severity.ERROR, "no-upstream", "لا يوجد خادم DNS خارجي (ثابت أو ديناميكي)", "أضف خوادم DNS")
            val routerIps = addresses.map { it.text("address").substringBefore('/') }.toSet()
            val active = dhcp.on().mapNotNull { s -> pools[s.text("address-pool")]?.let { parseRanges(it.text("ranges")).firstOrNull()?.first } }
            rows(DHCP_NETWORK).filter { n -> active.any { inSubnet(it, n.text("address")) } }.forEach { n ->
                if (n.text("dns-server").split(',').none { it in routerIps }) return@forEach
                deps += Dependency(Service.DHCP, Service.DNS, n.text("address"))
                if (!remote) issue(Service.DNS, Severity.ERROR, "remote-off",
                    "شبكة ${n.text("address")} تستعمل الراوتر كـ DNS وAllow Remote Requests معطّل")
            }
            if (!remote && hotspots.on().isNotEmpty())
                issue(Service.DNS, Severity.WARNING, "remote-off-hotspot", "Hotspot مفعّل وAllow Remote Requests معطّل")
            if (remote) issue(Service.DNS, Severity.INFO, "remote-on",
                "الراوتر يجيب استعلامات DNS؛ تأكد أن الجدار الناري يمنعها من جهة الإنترنت")
            val used = dns.text("cache-used").filter(Char::isDigit).toLongOrNull()
            val size = dns.text("cache-size").filter(Char::isDigit).toLongOrNull()
            if (used != null && size != null && size > 0 && used * 10 >= size * 9)
                issue(Service.DNS, Severity.WARNING, "cache-full", "ذاكرة DNS ممتلئة بنسبة 90% أو أكثر")
        }

        fun timeSync() {
            val ntp = rows(NTP_CLIENT).firstOrNull() ?: return
            val year = clockYear(rows(CLOCK).firstOrNull().orEmpty())
            val wrong = year != null && year < MIN_YEAR
            if (!ntp.flag("enabled")) {
                if (wrong) issue(Service.NTP, Severity.WARNING, "clock-wrong",
                    "تاريخ الراوتر $year غير صحيح ومزامنة الوقت متوقفة", "شغّل معالج NTP")
                return
            }
            val servers = ntpServers(ntp)
            if (servers.isEmpty()) {
                issue(Service.NTP, Severity.ERROR, "no-server", "NTP Client مفعّل بلا خادم وقت", "شغّل معالج NTP")
                return
            }
            if (servers.any { ipOf(it) == null && ':' !in it } && known(DNS)) {
                deps += Dependency(Service.NTP, Service.DNS, servers.first { ipOf(it) == null && ':' !in it })
                if (dns.text("servers").isBlank() && dns.text("dynamic-servers").isBlank())
                    issue(Service.NTP, Severity.ERROR, "ntp-dns", "خوادم الوقت مكتوبة كأسماء ولا يوجد DNS لتحليلها", "أضف خوادم DNS")
            }
            if (!ntpSynced(ntp)) issue(Service.NTP, Severity.WARNING, "not-synced",
                "لم تتم مزامنة الوقت بعد؛ تحقق من الوصول للإنترنت ومنفذ UDP 123")
            if (wrong) issue(Service.NTP, Severity.ERROR, "clock-wrong", "تاريخ الراوتر $year غير صحيح رغم تفعيل NTP")
        }

        fun status(service: Service): Status {
            if (service == Service.NTP) return ntpStatus()
            val (path, list) = when (service) {
                Service.PPPOE -> PPPOE to pppoe
                Service.HOTSPOT -> HOTSPOT to hotspots
                Service.DHCP -> DHCP to dhcp
                Service.RADIUS -> RADIUS to radius
                else -> DNS to rows(DNS)
            }
            val enabled = list.on().size
            val own = issues.filter { it.service == service }
            val state = when {
                !known(path) -> State.UNAVAILABLE
                list.isEmpty() -> State.NEEDS_SETUP
                enabled == 0 -> State.STOPPED
                own.any { it.severity == Severity.ERROR } -> State.PROBLEM
                own.any { it.severity == Severity.WARNING } -> State.REVIEW
                else -> State.ENABLED
            }
            fun count(p: String, filter: (Row) -> Boolean = { true }) = if (known(p) && p in tables) rows(p).count(filter) else null
            val sessions = when (service) {
                Service.PPPOE -> count(PPP_ACTIVE) { it.text("service") == "pppoe" }
                Service.HOTSPOT -> count(HOTSPOT_ACTIVE)
                Service.DHCP -> null // عقد DHCP المرتبطة ليست دليلاً على حضور الجهاز أو وجود جلسة نشطة.
                else -> null
            }
            val boundLeases = if (service == Service.DHCP) count(DHCP_LEASE) { it.text("status") == "bound" } else null
            return Status(service, state, enabled, list.size, sessions, boundLeases)
        }

        /** NTP Client إعداد مفرد: التفعيل في enabled لا disabled. */
        fun ntpStatus(): Status {
            val row = rows(NTP_CLIENT).firstOrNull()
            val on = row?.flag("enabled") == true
            val own = issues.filter { it.service == Service.NTP }
            val state = when {
                !known(NTP_CLIENT) || row == null -> State.UNAVAILABLE
                !on && ntpServers(row).isEmpty() -> State.NEEDS_SETUP
                !on -> State.STOPPED
                own.any { it.severity == Severity.ERROR } -> State.PROBLEM
                own.any { it.severity == Severity.WARNING } -> State.REVIEW
                else -> State.ENABLED
            }
            return Status(Service.NTP, state, if (on) 1 else 0, if (row == null) 0 else 1, null)
        }
    }

    private const val MIN_YEAR = 2025

    /** خوادم الوقت المضبوطة: v7 في servers، وv6 في primary-ntp وsecondary-ntp وserver-dns-names. */
    fun ntpServers(row: Row): List<String> =
        listOf("servers", "primary-ntp", "secondary-ntp", "server-dns-names")
            .flatMap { row[it].orEmpty().split(',') }.map { it.trim() }
            .filter { it.isNotEmpty() && it != "0.0.0.0" && it != "::" }

    /** v7 يعطي status؛ وv6 (SNTP) يملأ last-update-from بعد أول مزامنة ناجحة. */
    fun ntpSynced(row: Row): Boolean {
        val status = row["status"].orEmpty()
        if (status.isNotBlank()) return status == "synchronized"
        return !row["last-update-from"].isNullOrBlank() || !row["last-adjustment"].isNullOrBlank() ||
            row["synced-server"].orEmpty().isNotBlank()
    }

    /** `dec/28/2026` في v6 و`2026-12-28` في v7. */
    fun clockYear(row: Row): Int? = Regex("""\b(19|20)\d{2}\b""").find(row["date"].orEmpty())?.value?.toInt()

    fun ipOf(text: String): Long? {
        val parts = text.trim().split('.')
        if (parts.size != 4) return null
        return parts.fold(0L) { acc, p -> acc * 256 + (p.toIntOrNull()?.takeIf { it in 0..255 } ?: return null) }
    }

    /** صيغ ranges في RouterOS: `a-b` أو `a.b.c.d/nn` أو عنوان مفرد، مفصولة بفواصل. */
    fun parseRanges(text: String): List<LongRange> = text.split(',').mapNotNull { part ->
        when {
            '-' in part -> {
                val a = ipOf(part.substringBefore('-')); val b = ipOf(part.substringAfter('-'))
                if (a != null && b != null && a <= b) a..b else null
            }
            '/' in part -> cidr(part)
            else -> ipOf(part)?.let { it..it }
        }
    }

    private fun cidr(text: String): LongRange? {
        val ip = ipOf(text.substringBefore('/')) ?: return null
        val bits = text.substringAfter('/').trim().toIntOrNull()?.takeIf { it in 0..32 } ?: return null
        val size = 1L shl (32 - bits)
        val start = ip - ip % size
        return start..start + size - 1
    }

    private fun inSubnet(ip: Long, subnet: String) = cidr(subnet)?.contains(ip) == true
}
