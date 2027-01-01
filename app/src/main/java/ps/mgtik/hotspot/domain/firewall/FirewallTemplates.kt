package ps.mgtik.hotspot.domain.firewall

object FirewallTemplates {
    enum class Template(val title: String, val note: String) {
        BASE("الأساسيات", "قبول الاتصالات القائمة وإسقاط غير الصالحة"),
        WAN("حماية الراوتر من الإنترنت", "إسقاط الوصول إلى الراوتر من منفذ WAN"),
        BRUTE("منع تخمين كلمات المرور", "حظر يوم لمن يكرر الاتصال بمنافذ الإدارة"),
        DNS("حماية DNS", "منع استعلامات DNS القادمة من WAN"),
        FORWARD("حماية المشتركين", "منع الاتصالات الجديدة من WAN دون dstnat"),
        SCAN("كشف فحص المنافذ", "إضافة الفاحص إلى قائمة وحظره يوماً"),
        DDOS("حد الاتصالات المتكررة", "حظر من يفتح أكثر من 100 اتصال TCP بالراوتر"),
        HOTSPOT("حماية من شبكة الهوتسبوت", "منع المشتركين من إدارة الراوتر وشبكة الإدارة"),
        ICMP("ضبط ICMP", "قبول ping بمعدل محدود وإسقاط الزائد"),
        KNOCK("Port Knocking", "يفتح Winbox بعد طرق المنفذين 7000 ثم 8000. اختره مع حماية الراوتر")
    }

    /** القواعد بترتيب إضافتها. شبكة الإدارة تُقبل قبل أي إسقاط. */
    fun build(selected: Set<Template>, wan: String, mgmt: String, tag: String, hotspot: String = ""): List<Map<String, String>> {
        require(wan.isNotBlank()) { "اختر منفذ WAN" }
        require(Regex("([0-9]{1,3}[.]){3}[0-9]{1,3}/([89]|[12][0-9]|3[0-2])").matches(mgmt)) { "شبكة إدارة غير صحيحة" }
        val out = mutableListOf<Map<String, String>>()
        fun rule(chain: String, action: String, vararg match: Pair<String, String>) {
            out += mapOf("chain" to chain, "action" to action, "comment" to "$tag:${out.size}") + match
        }
        val on = { t: Template -> t in selected }
        if (on(Template.BASE)) {
            rule("input", "accept", "connection-state" to "established,related")
            rule("input", "drop", "connection-state" to "invalid")
        }
        rule("input", "accept", "src-address" to mgmt)
        // الكشف قبل الحظر، وكلاهما بعد قبول شبكة الإدارة
        listOf(Triple(Template.SCAN, "mgtik-scanners", "psd" to "21,3s,3,1"),
            Triple(Template.DDOS, "mgtik-flood", "connection-limit" to "100,32")).forEach { (template, list, match) ->
            if (on(template)) {
                rule("input", "drop", "src-address-list" to list)
                rule("input", "add-src-to-address-list", "protocol" to "tcp", "in-interface" to wan, match,
                    "address-list" to list, "address-list-timeout" to "1d")
            }
        }
        if (on(Template.HOTSPOT)) {
            require(hotspot.isNotBlank() && hotspot != wan) { "اختر منفذ الهوتسبوت" }
            rule("input", "drop", "in-interface" to hotspot, "protocol" to "tcp", "dst-port" to "21,22,23,8291,8728,8729")
            rule("forward", "drop", "in-interface" to hotspot, "dst-address" to mgmt)
        }
        if (on(Template.ICMP)) {
            rule("input", "accept", "protocol" to "icmp", "limit" to "5,10:packet")
            rule("input", "drop", "protocol" to "icmp")
        }
        if (on(Template.KNOCK)) {
            fun knock(list: String, port: String, timeout: String, vararg extra: Pair<String, String>) = rule(
                "input", "add-src-to-address-list", "in-interface" to wan, "protocol" to "tcp", "dst-port" to port,
                *extra, "address-list" to list, "address-list-timeout" to timeout)
            knock("mgtik-knocked", "8000", "1h", "src-address-list" to "mgtik-knock1")
            knock("mgtik-knock1", "7000", "10s")
            rule("input", "accept", "src-address-list" to "mgtik-knocked", "protocol" to "tcp", "dst-port" to "8291")
        }
        if (on(Template.BRUTE)) {
            val ports = arrayOf("protocol" to "tcp", "dst-port" to "21,22,23,8291", "connection-state" to "new")
            fun add(list: String, timeout: String, vararg extra: Pair<String, String>) = rule("input", "add-src-to-address-list",
                *ports, *extra, "address-list" to list, "address-list-timeout" to timeout)
            rule("input", "drop", "src-address-list" to "mgtik-blocked")
            add("mgtik-blocked", "1d", "src-address-list" to "mgtik-try3")
            add("mgtik-try3", "1m", "src-address-list" to "mgtik-try2")
            add("mgtik-try2", "1m", "src-address-list" to "mgtik-try1")
            add("mgtik-try1", "1m")
        }
        if (on(Template.DNS)) listOf("udp", "tcp").forEach {
            rule("input", "drop", "in-interface" to wan, "protocol" to it, "dst-port" to "53")
        }
        if (on(Template.WAN)) rule("input", "drop", "in-interface" to wan)
        if (on(Template.FORWARD)) {
            rule("forward", "accept", "connection-state" to "established,related")
            rule("forward", "drop", "connection-state" to "invalid")
            rule("forward", "drop", "in-interface" to wan, "connection-state" to "new", "connection-nat-state" to "!dstnat")
        }
        return out
    }
}
