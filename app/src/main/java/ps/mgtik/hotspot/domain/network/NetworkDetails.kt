package ps.mgtik.hotspot.domain.network

import ps.mgtik.hotspot.domain.network.NetworkPlans as P
import ps.mgtik.hotspot.domain.network.NetworkServices as NS

/** تفاصيل عنصر في مركز خدمات الشبكة مع العناصر التي يشير إليها. للعرض فقط ولا يُظهر سراً. */
object NetworkDetails {
    data class Group(val title: String, val path: String, val row: Row, val fields: List<Pair<String, String>>)

    private val LABELS = mapOf(
        "name" to "الاسم", "service-name" to "اسم الخدمة", "interface" to "الواجهة", "disabled" to "معطل", "invalid" to "غير صالح",
        "address-pool" to "نطاق العناوين", "lease-time" to "مدة العقد", "profile" to "الملف", "default-profile" to "البروفايل الافتراضي",
        "address" to "العنوان", "gateway" to "البوابة", "dns-server" to "خادم DNS", "ranges" to "النطاقات", "local-address" to "العنوان المحلي",
        "remote-address" to "عنوان المشترك", "rate-limit" to "حد السرعة", "service" to "الخدمات", "authentication-port" to "منفذ المصادقة",
        "accounting-port" to "منفذ المحاسبة", "timeout" to "المهلة", "use-radius" to "يستعمل RADIUS", "servers" to "الخوادم الثابتة",
        "dynamic-servers" to "الخوادم الديناميكية", "allow-remote-requests" to "يجيب طلبات الأجهزة", "cache-size" to "حجم الذاكرة",
        "cache-used" to "المستعمل من الذاكرة", "authentication" to "طرق المصادقة", "one-session-per-host" to "جلسة واحدة لكل جهاز",
        "idle-timeout" to "مهلة الخمول", "dns-name" to "اسم صفحة الدخول", "html-directory" to "مجلد الصفحات", "login-by" to "طرق الدخول",
        "hotspot-address" to "عنوان Hotspot",
        "primary-ntp" to "الخادم الأول", "secondary-ntp" to "الخادم الثاني", "server-dns-names" to "أسماء الخوادم",
        "enabled" to "مفعّل", "mode" to "النمط", "status" to "حالة المزامنة", "active-server" to "الخادم المستعمل",
        "last-adjustment" to "آخر تصحيح", "last-update-from" to "آخر تحديث من", "last-update-before" to "منذ آخر تحديث",
        "poll-interval" to "فترة السؤال", "date" to "التاريخ", "time" to "الوقت", "time-zone-name" to "المنطقة الزمنية", "accounting" to "المحاسبة", "comment" to "ملاحظة", "secret" to "المفتاح السري"
    )

    private fun value(v: String) = when (v) { "true", "yes" -> "نعم"; "false", "no" -> "لا"; else -> v }

    fun group(title: String, path: String, row: Row): Group {
        val fields = row.filterKeys { it != ".id" }.map { (key, v) ->
            when (key) {
                NS.HAS_SECRET -> "المفتاح السري" to if (v == "true") "مضبوط" else "غير مضبوط أو غير مقروء"
                else -> (LABELS[key]?.let { "$it ($key)" } ?: key) to P.masked(key, value(v))
            }
        }
        return Group(title, path, row, fields)
    }

    /** العنصر ثم ما يرتبط به: الملف والنطاق والشبكة وعنوان الواجهة. */
    fun of(path: String, row: Row, tables: Map<String, List<Row>>): List<Group> {
        val groups = mutableListOf(group("الإعدادات", path, row))
        fun linked(title: String, table: String, match: (Row) -> Boolean) =
            tables[table].orEmpty().filter(match).forEach { groups += group(title, table, it) }
        fun named(title: String, table: String, name: String) {
            if (name.isNotBlank()) linked(title, table) { it.text("name") == name }
        }
        val iface = row.text("interface")
        fun ownAddress() {
            if (iface.isNotBlank()) linked("عنوان الواجهة", NS.ADDRESS) { it.text("interface") == iface }
        }
        when (path) {
            NS.DHCP -> {
                ownAddress()
                named("نطاق العناوين", NS.POOL, row.text("address-pool"))
                val nets = tables[NS.ADDRESS].orEmpty().filter { it.text("interface") == iface }
                    .flatMap { NS.parseRanges(it.text("address")) }
                linked("شبكة DHCP", NS.DHCP_NETWORK) { n ->
                    NS.parseRanges(n.text("address")).any { a -> nets.any { a.first <= it.last && it.first <= a.last } }
                }
            }
            NS.HOTSPOT -> {
                named("ملف Hotspot", NS.HOTSPOT_PROFILE, row.text("profile"))
                named("نطاق العناوين", NS.POOL, row.text("address-pool"))
                ownAddress()
            }
            NS.PPPOE -> {
                named("البروفايل", NS.PPP_PROFILE, row.text("default-profile"))
                val profile = tables[NS.PPP_PROFILE].orEmpty().firstOrNull { it.text("name") == row.text("default-profile") }
                if (profile != null) named("نطاق المشتركين", NS.POOL, profile.text("remote-address"))
                linked("PPP AAA (لكل اتصالات PPP)", NS.PPP_AAA) { true }
            }
            NS.PPP_PROFILE -> named("نطاق المشتركين", NS.POOL, row.text("remote-address"))
            NS.HOTSPOT_PROFILE -> linked("يستعمله", NS.HOTSPOT) { it.text("profile") == row.text("name") }
        }
        return groups
    }

    /** السجلات الثابتة في v7 قد تكون CNAME أو FWD أو غيرها بلا address. */
    fun dnsRecord(r: Row): String {
        val target = listOf("address", "cname", "forward-to", "mx-exchange", "srv-target", "ns", "text")
            .firstNotNullOfOrNull { k -> r[k]?.takeIf { it.isNotBlank() } }.orEmpty()
        val type = r["type"]?.takeIf { it.isNotBlank() && it != "A" }?.let { "[$it] " }.orEmpty()
        return "$type${r["name"] ?: r["regexp"].orEmpty()} ← $target"
    }
}
