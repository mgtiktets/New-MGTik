package ps.mgtik.hotspot.domain.firewall

object FirewallAnalyzer {
    private val generated = setOf(".id", "comment", "bytes", "packets", "dynamic", "invalid", "disabled", "log", "log-prefix")
    private val general = generated + setOf("chain", "action")

    private fun signature(r: Map<String, String>) = r.filterKeys { it !in generated }

    /** Rules already active on the router, compared without runtime counters or comments. */
    fun missing(planned: List<Map<String, String>>, existing: List<Map<String, String>>): List<Map<String, String>> {
        val have = existing.filter { it["disabled"] != "true" }.map(::signature).toSet()
        return planned.filter { signature(it) !in have }
    }

    /** Find a broad terminal rule in the same chain; new protection is inserted immediately before it. */
    fun insertBefore(chain: String?, filter: List<Map<String, String>>): String? = filter.firstOrNull { r ->
        r["chain"] == chain && r["disabled"] != "true" && r["dynamic"] != "true" &&
            r["action"] in setOf("drop", "reject") &&
            r.keys.all { it in general || it == "in-interface" }
    }?.get(".id")

    data class Alert(val level: String, val text: String)

    /**
     * A posture review, not a claim that the router is secure.
     * It deliberately reports missing evidence separately from confirmed unsafe settings.
     */
    fun alerts(
        filter: List<Map<String, String>>,
        services: List<Map<String, String>>,
        lists: List<Map<String, String>>,
        nat: List<Map<String, String>> = emptyList(),
        mangle: List<Map<String, String>> = emptyList()
    ): List<Alert> {
        val out = mutableListOf<Alert>()
        val active = filter.filter { it["disabled"] != "true" && it["dynamic"] != "true" }
        fun has(chain: String, action: String, vararg match: Pair<String, String>) =
            active.any { rule -> rule["chain"] == chain && rule["action"] == action &&
                match.all { (key, value) -> rule[key] == value } }

        if (!has("input", "accept", "connection-state" to "established,related"))
            out += Alert("مرتفع", "لم نجد قاعدة واضحة تسمح بالاتصالات القائمة إلى الراوتر")
        if (!has("input", "drop", "connection-state" to "invalid"))
            out += Alert("متوسط", "لا توجد قاعدة واضحة لإسقاط اتصالات الراوتر غير الصالحة")
        if (active.none { it["chain"] == "input" && it["action"] in setOf("drop", "reject") })
            out += Alert("مرتفع", "لا توجد قاعدة إسقاط أو رفض مفعّلة في سلسلة input؛ افحص الوصول إلى خدمات الراوتر")
        if (!has("forward", "accept", "connection-state" to "established,related"))
            out += Alert("متوسط", "لم نجد قاعدة واضحة تسمح بالاتصالات القائمة العابرة للراوتر")
        if (!has("forward", "drop", "connection-state" to "invalid"))
            out += Alert("معلوماتي", "لا توجد قاعدة واضحة لإسقاط الاتصالات العابرة غير الصالحة")
        if (active.none { it["chain"] == "forward" && it["in-interface"] != null &&
                it["connection-state"] == "new" && it["connection-nat-state"] == "!dstnat" &&
                it["action"] in setOf("drop", "reject") })
            out += Alert("متوسط", "لم نجد قاعدة واضحة تمنع الاتصالات الجديدة القادمة من WAN دون تحويل dstnat؛ تحقق من واجهات WAN")

        filter.filter { it["invalid"] == "true" }.forEach {
            out += Alert("مرتفع", "قاعدة Firewall غير صالحة: ${explain(it)}")
        }
        val exposedServices = setOf("telnet", "ftp", "www", "www-ssl", "api", "api-ssl", "winbox", "ssh")
        services.filter { it["disabled"] != "true" && it["name"] in exposedServices && it["address"].isNullOrBlank() }
            .forEach {
                val level = if (it["name"] in setOf("telnet", "ftp", "www", "api")) "مرتفع" else "متوسط"
                out += Alert(level, "خدمة ${it["name"]} مفعّلة دون تقييد عناوين مسموح بها")
            }
        if (services.any { it["name"] in setOf("telnet", "ftp") && it["disabled"] != "true" })
            out += Alert("مرتفع", "خدمة إدارة قديمة (Telnet/FTP) مفعّلة؛ عطّلها إن لم تكن تحتاجها")

        lists.filter { it["list"].orEmpty().startsWith("mgtik-") && it["list"] != "mgtik-knocked" }
            .groupBy { it["list"] }.forEach { (list, rows) ->
                out += Alert("معلوماتي", "${rows.size} عنوان موجود في قائمة MGTik: $list")
            }
        filter.filter { it["action"] == "drop" && (it["packets"]?.toLongOrNull() ?: 0L) > 0 }
            .forEach { out += Alert("معلوماتي", "${it["packets"]} حزمة أسقطتها قاعدة: ${explain(it)}") }

        if (nat.none { it["disabled"] != "true" && it["chain"] == "srcnat" && it["action"] == "masquerade" })
            out += Alert("معلوماتي", "لم يتم العثور على قاعدة masquerade مفعّلة؛ قد يكون ذلك صحيحاً إذا كنت تستخدم NAT ثابتاً أو لا تحتاج NAT")
        if (active.any { it["action"] == "fasttrack-connection" })
            out += Alert("معلوماتي", "FastTrack مفعّل؛ قد يتجاوز بعض مراحل المعالجة والمحاسبة")
        val pcc = mangle.count { it["disabled"] != "true" && !it["per-connection-classifier"].isNullOrBlank() }
        if (pcc > 0) out += Alert("معلوماتي", "تم العثور على $pcc قاعدة PCC مفعّلة؛ لا تغيّر قواعد Mangle تلقائياً")
        return out.distinctBy { it.level to it.text }
    }

    fun warnings(planned: List<Map<String, String>>, filter: List<Map<String, String>>, mangle: List<Map<String, String>>): List<String> {
        val on = filter.filter { it["disabled"] != "true" && it["dynamic"] != "true" }
        val out = mutableListOf<String>()
        val skipped = planned.size - missing(planned, filter).size
        if (skipped > 0) out += "$skipped قاعدة موجودة مسبقاً ولن تتكرر"
        planned.map { it["chain"] }.distinct().forEach { chain ->
            on.filter { it["chain"] == chain && it["action"] in setOf("accept", "drop", "reject") &&
                it.keys.all { k -> k in general || k == "in-interface" } }.forEach {
                out += if (it["action"] == "accept") "تنبيه: توجد قاعدة سماح واسعة في $chain وقد تتجاوز قواعد الحماية الجديدة"
                    else "ستُدرج القواعد الجديدة قبل قاعدة الإسقاط الواسعة في $chain"
            }
        }
        if (on.any { it["action"] == "fasttrack-connection" })
            out += "FastTrack مفعّل: بعض الحزم تتجاوز أجزاء من المعالجة، ولن يُعدّل"
        if (mangle.any { it["disabled"] != "true" && !it["per-connection-classifier"].isNullOrBlank() })
            out += "توجد موازنة PCC: لن يتغير Mangle، واختبر كل مزود بعد التطبيق"
        return out.distinct()
    }

    fun explain(r: Map<String, String>): String {
        val action = when (r["action"]) {
            "accept" -> "سماح"
            "drop" -> "إسقاط"
            "reject" -> "رفض"
            "fasttrack-connection" -> "تسريع الاتصالات"
            "add-src-to-address-list" -> "إضافة المصدر إلى قائمة ${r["address-list"].orEmpty()}"
            "masquerade" -> "ترجمة العنوان للخروج (masquerade)"
            "dst-nat" -> "توجيه منفذ إلى جهاز داخلي"
            "mark-packet", "mark-connection", "mark-routing" -> "تعليم الحركة"
            else -> r["action"].orEmpty()
        }
        val chain = when (r["chain"]) {
            "input" -> "المتجهة إلى الراوتر"
            "forward" -> "المارة عبر الراوتر"
            "output" -> "الصادرة من الراوتر"
            else -> "في سلسلة ${r["chain"].orEmpty()}"
        }
        val match = listOf("src-address" to "من", "dst-address" to "إلى", "src-address-list" to "من قائمة",
            "in-interface" to "القادمة من", "protocol" to "بروتوكول", "dst-port" to "منفذ", "connection-state" to "حالة")
            .mapNotNull { (k, label) -> r[k]?.let { "$label $it" } }.joinToString("، ")
        return "$action للحركة $chain" + if (match.isEmpty()) "" else " ($match)"
    }
}
