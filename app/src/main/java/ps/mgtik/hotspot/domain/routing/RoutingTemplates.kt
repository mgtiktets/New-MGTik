package ps.mgtik.hotspot.domain.routing

object RoutingTemplates {
    enum class Template(
        val title: String,
        val description: String,
        val purpose: String,
        val labels: List<String>
    ) {
        STATIC(
            "إضافة مسار لشبكة",
            "يوصل شبكة أو وجهة محددة عبر بوابة أو واجهة تختارها.",
            "للوصول إلى شبكة أخرى أو توجيه وجهة محددة.",
            listOf("الشبكة الهدف (مثال 10.20.0.0/24)", "بوابة المزود أو الواجهة")
        ),
        DEFAULT(
            "تحديد بوابة الإنترنت",
            "ينشئ مسار الإنترنت الافتراضي عبر مزود واحد.",
            "استخدمه فقط إذا لم تكن لديك منظومة PCC/NTH أو مسارات افتراضية متعارضة.",
            listOf("غير مطلوب", "بوابة المزود أو الواجهة")
        ),
        FAILOVER(
            "إنترنت أساسي واحتياطي",
            "يضيف مسارين افتراضيين؛ الأساسي بأولوية أعلى والاحتياطي عند تعذر الأساسي.",
            "للتبديل بين مزودين دون إعداد موازنة أحمال.",
            listOf("بوابة المزود الأساسي", "بوابة المزود الاحتياطي")
        ),
        POLICY(
            "توجيه شبكة عبر مزود",
            "يوجه حركة شبكة مصدر محددة عبر جدول توجيه خاص بمزود معين.",
            "مثال: توجيه شبكة المشتركين عبر مزود مستقل.",
            listOf("شبكة المصدر (مثال 10.5.50.0/24)", "بوابة المزود أو الواجهة")
        ),
        POLICY_DEVICE(
            "توجيه جهاز عبر مزود",
            "مثل توجيه الشبكة، لكن لجهاز واحد بعنوان IPv4 محدد.",
            "مثال: إخراج جهاز إداري أو خادم عبر مزود معين.",
            listOf("عنوان الجهاز (مثال 10.5.50.10)", "بوابة المزود أو الواجهة")
        )
    }

    data class Item(val path: String, val attrs: Map<String, String>)

    private val tagPattern = Regex("[A-Za-z0-9_-]{1,48}")
    private val interfacePattern = Regex("[A-Za-z0-9_.:-]{1,64}")

    /**
     * Builds a bounded RouterOS v6-compatible route plan. Values are validated before
     * being interpolated into RouterOS attributes or the temporary rollback scheduler.
     */
    fun build(t: Template, a: String, b: String, tag: String): List<Item> {
        require(tagPattern.matches(tag)) { "معرّف العملية غير صالح" }
        val first = a.trim()
        val second = b.trim()
        require(second.isNotEmpty()) { "اختر بوابة المزود أو الواجهة" }

        when (t) {
            Template.FAILOVER -> {
                require(first.isNotEmpty() && validGateway(first) && validGateway(second)) {
                    "أدخل بوابتي المزودين بصيغة صحيحة"
                }
                require(first != second) { "بوابتا المزودين متطابقتان" }
            }
            Template.DEFAULT -> require(validGateway(second)) { "عنوان البوابة أو اسم الواجهة غير صالح" }
            Template.STATIC, Template.POLICY -> {
                require(validCidr(first)) { "أدخل شبكة صحيحة بصيغة IPv4/CIDR" }
                require(validGateway(second)) { "عنوان البوابة أو اسم الواجهة غير صالح" }
            }
            Template.POLICY_DEVICE -> {
                require(validIpv4(first)) { "أدخل عنوان IPv4 صحيحًا للجهاز" }
                require(validGateway(second)) { "عنوان البوابة أو اسم الواجهة غير صالح" }
            }
        }

        val out = mutableListOf<Item>()
        fun add(path: String, vararg attrs: Pair<String, String>) {
            out += Item(path, mapOf("comment" to "$tag:${out.size}") + attrs)
        }
        fun route(dst: String, gateway: String, vararg extra: Pair<String, String>) {
            // check-gateway=ping is meaningful only for an IPv4 next-hop.
            val check = if (validIpv4(gateway)) arrayOf("check-gateway" to "ping") else emptyArray()
            add("/ip/route", "dst-address" to dst, "gateway" to gateway, *check, *extra)
        }
        fun policy(source: String) {
            val table = "$tag-table"
            route("0.0.0.0/0", second, "routing-mark" to table)
            // Keep RFC1918 destinations in the main table to preserve local reachability.
            listOf("10.0.0.0/8", "172.16.0.0/12", "192.168.0.0/16").forEach {
                add("/ip/route/rule", "src-address" to source, "dst-address" to it, "action" to "lookup", "table" to "main")
            }
            add("/ip/route/rule", "src-address" to source, "action" to "lookup", "table" to table)
        }

        when (t) {
            Template.STATIC -> route(first, second)
            Template.DEFAULT -> route("0.0.0.0/0", second)
            Template.FAILOVER -> {
                route("0.0.0.0/0", first, "distance" to "1")
                route("0.0.0.0/0", second, "distance" to "2")
            }
            Template.POLICY -> policy(first)
            Template.POLICY_DEVICE -> policy("$first/32")
        }
        return out
    }

    private fun validGateway(value: String): Boolean {
        // A dotted numeric token is intended as IPv4, never silently accepted as an interface name.
        if (value.all { it.isDigit() || it == '.' }) return validIpv4(value)
        return interfacePattern.matches(value)
    }

    private fun validCidr(value: String): Boolean {
        val parts = value.split("/")
        if (parts.size != 2 || !validIpv4(parts[0])) return false
        val prefix = parts[1].toIntOrNull() ?: return false
        return prefix in 1..32
    }

    private fun validIpv4(value: String): Boolean {
        val octets = value.split(".")
        return octets.size == 4 && octets.all { part ->
            part.isNotEmpty() && part.all(Char::isDigit) &&
                (part.length == 1 || part.first() != '0') &&
                (part.toIntOrNull()?.let { it in 0..255 } == true)
        }
    }
}
