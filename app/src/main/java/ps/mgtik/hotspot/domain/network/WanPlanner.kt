package ps.mgtik.hotspot.domain.network

/**
 * تخصيص مزودي الإنترنت لمستخدمي Hotspot على منفذ معيّن فوق PCC/NTH الموجود، دون تعديل أي قاعدة للمستخدم:
 * تُضاف قواعد mark-connection خاصة بـ MGTik **قبل** قواعد التوزيع تعلّم اتصالات هذا المنفذ الجديدة بالمزودين المسموحين فقط،
 * فتتخطاها قواعد التوزيع (لأنها تشترط connection-mark=no-mark). التراجع = حذف قواعدنا.
 */
object WanPlanner {
    const val TAG = "MGTIK-NET"

    enum class Refusal { NO_BALANCER, NOT_ON_THIS_INTERFACE, UNSAFE_BALANCER, UNKNOWN_WAN_MAPPING, NO_WAN_LEFT }

    sealed interface Plan {
        data class Apply(val add: List<Map<String, String>>, val removeIds: List<String>, val token: String, val fasttrack: Boolean) : Plan
        data class Refused(val reason: Refusal) : Plan
    }

    /** خصائص ليست شروط مطابقة، أو تضبطها الخطة بنفسها. كل ما عداها شرط يجب نسخه. */
    private val NOT_MATCHERS = setOf(
        ".id", ".nextid", "chain", "action", "new-connection-mark", "passthrough", "per-connection-classifier", "nth",
        "comment", "disabled", "bytes", "packets", "invalid", "dynamic", "log", "log-prefix",
        "in-interface", "in-interface-list", "connection-mark"
    )

    private fun matchers(rule: Row) = rule.filter { (k, v) -> k !in NOT_MATCHERS && v.isNotBlank() }

    private fun isOurs(rule: Row) = rule.text("comment").startsWith("$TAG|")

    fun comment(iface: String, excluded: Set<String>, token: String) =
        "$TAG|$iface|${excluded.sorted().joinToString(",")}|$token"

    /** المزودون المستبعدون حالياً لمنفذ، من تعليقات قواعدنا على الراوتر (مصدر الحقيقة هو الراوتر لا التطبيق). */
    fun excludedFor(mangle: List<Row>, iface: String): Set<String> =
        mangle.filter { it.text("comment").startsWith("$TAG|$iface|") && !it.flag("disabled") }
            .flatMap { it.text("comment").split('|').getOrElse(2) { "" }.split(',') }
            .filter { it.isNotBlank() }.toSet()

    private fun appliesTo(rule: Row, iface: String, members: List<Row>): Boolean {
        val direct = rule.text("in-interface")
        val list = rule.text("in-interface-list")
        return (direct.isBlank() || direct == iface) &&
            (list.isBlank() || members.any { it.text("list") == list && it.text("interface") == iface })
    }

    private fun balancerRules(mangle: List<Row>, iface: String, members: List<Row>) = mangle.filter { r ->
        r.text("chain") == "prerouting" && r.text("action") == "mark-connection" && !r.flag("disabled") && !isOurs(r) &&
            (r.text("per-connection-classifier").isNotBlank() || r.text("nth").isNotBlank()) &&
            appliesTo(r, iface, members)
    }

    /** علامة الاتصال ← واجهة المزود، عبر قواعد mark-routing ثم جداول التوجيه. */
    fun markToWan(snapshot: NetSnapshot, iface: String): Map<String, String> =
        snapshot.raw.mangle.filter { r ->
            r.text("action") == "mark-routing" && !r.flag("disabled") && appliesTo(r, iface, snapshot.raw.listMembers)
        }.mapNotNull { r ->
            val wan = snapshot.wans.firstOrNull { it.routingTable == r.text("new-routing-mark") } ?: return@mapNotNull null
            r.text("connection-mark").takeIf { it.isNotBlank() }?.let { it to wan.iface }
        }.toMap()

    /** مزودو التوزيع المؤثرون على هذا المنفذ. */
    fun balancedWans(snapshot: NetSnapshot, iface: String): List<String> {
        val map = markToWan(snapshot, iface)
        return balancerRules(snapshot.raw.mangle, iface, snapshot.raw.listMembers).mapNotNull { map[it.text("new-connection-mark")] }.distinct()
    }

    /** [excluded] هي المجموعة الكاملة المطلوبة بعد التغيير؛ فارغة = العودة للتوزيع الأصلي. */
    fun plan(snapshot: NetSnapshot, iface: String, excluded: Set<String>, token: String): Plan {
        val fasttrack = snapshot.raw.fasttrack.any { !it.flag("disabled") }
        val mine = snapshot.raw.mangle.filter { it.text("comment").startsWith("$TAG|$iface|") }.map { it.text(".id") }
        // التراجع مسموح دائماً حتى لو تغيّر التوزيع الأصلي أو حُذف
        if (excluded.isEmpty()) return Plan.Apply(emptyList(), mine, token, fasttrack)

        val rules = balancerRules(snapshot.raw.mangle, iface, snapshot.raw.listMembers)
        if (rules.isEmpty()) {
            val anywhere = snapshot.raw.mangle.any { it.text("per-connection-classifier").isNotBlank() || it.text("nth").isNotBlank() }
            return Plan.Refused(if (anywhere) Refusal.NOT_ON_THIS_INTERFACE else Refusal.NO_BALANCER)
        }
        if (rules.any { it.text("connection-mark") != "no-mark" }) return Plan.Refused(Refusal.UNSAFE_BALANCER)

        // قواعد بشروط مختلفة لا تُختصر في مجموعة واحدة دون تغيير سلوكها
        if (rules.map(::matchers).distinct().size != 1) return Plan.Refused(Refusal.UNSAFE_BALANCER)

        val map = markToWan(snapshot, iface)
        val marks = rules.map { it.text("new-connection-mark") }.distinct()
        if (marks.any { it !in map }) return Plan.Refused(Refusal.UNKNOWN_WAN_MAPPING)

        val usable = snapshot.interfaces.filter { it.running && !it.disabled }.map { it.name }.toSet()
        // تكرار العلامة = وزنها في التوزيع الأصلي (مزود بقاعدتين يأخذ حصتين)
        val allowed = rules.map { it.text("new-connection-mark") }
            .filter { map.getValue(it) !in excluded && map.getValue(it) in usable }
        if (allowed.isEmpty()) return Plan.Refused(Refusal.NO_WAN_LEFT)

        val first = rules.first()
        val conditions = matchers(first)
        // نوع التوزيع الأصلي يُحفظ (مثلاً both-addresses يُبقي العميل على مزود واحد)
        val classifier = first.text("per-connection-classifier").substringBefore(':').ifBlank { "both-addresses-and-ports" }
        val add = allowed.mapIndexed { index, mark ->
            buildMap {
                put("chain", "prerouting")
                put("action", "mark-connection")
                put("new-connection-mark", mark)
                put("passthrough", "yes")
                put("in-interface", iface)
                put("connection-mark", "no-mark")
                put("dst-address-type", "!local")
                putAll(conditions)
                if (allowed.size > 1) put("per-connection-classifier", "$classifier:${allowed.size}/$index")
                put("comment", comment(iface, excluded, token))
                put("place-before", first.text(".id"))
            }
        }
        return Plan.Apply(add, mine, token, fasttrack)
    }
}
