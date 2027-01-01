package ps.mgtik.hotspot.domain.logs

enum class Impact { NONE, LOW, MEDIUM, HIGH }

enum class TemplateId { BASIC, TROUBLESHOOTING, HOTSPOT_MONITORING, UM_MONITORING, AUTH_AUDIT, ADVANCED_DIAGNOSTICS, STORAGE_OPTIMIZATION }

data class RuleSpec(val topics: List<String>, val prefix: String = "")

/** تعديل خصائص وجهة موجودة. [lowerOnly]: القيم الرقمية لا تُطبَّق إلا إن كانت أصغر من الحالية (لا رفع مفاجئ). */
data class ActionChange(val targetKind: String, val props: Map<String, String>, val lowerOnly: Boolean = true)

/**
 * مقترح قالب بعد مطابقته لقدرات الراوتر. [dropped] = قواعد لم تُقترح لغياب وجهة الذاكرة أو لموضوع غير معروف.
 * [unverified] = مواضيع وظيفية موثّقة لكنها لم تُرصد على هذا الراوتر (يحسم الراوتر قبولها عند التطبيق ثم يُتحقق منها بإعادة القراءة).
 * القالب لا يحذف ولا يستبدل أي إعداد قائم: الفروق تُحسب في [LoggingPlanner].
 */
data class TemplateProposal(
    val id: TemplateId,
    val rules: List<RuleSpec>,
    val action: String?,
    val actionChanges: List<ActionChange>,
    val dropped: List<String>,
    val unverified: List<String>,
    val storage: Impact,
    val perf: Impact,
    val warningKeys: List<String>
)

object LoggingTemplates {
    private val BASIC_RULES = listOf("info", "warning", "error", "critical").map { RuleSpec(listOf(it)) }

    private fun rules(vararg t: List<String>, prefix: String = ""): List<RuleSpec> = t.map { RuleSpec(it, prefix) }

    private data class Def(val rules: List<RuleSpec>, val changes: List<ActionChange>, val storage: Impact, val perf: Impact, val warnings: List<String>)

    private fun def(id: TemplateId): Def = when (id) {
        TemplateId.BASIC -> Def(BASIC_RULES, emptyList(), Impact.LOW, Impact.LOW, emptyList())
        TemplateId.TROUBLESHOOTING -> Def(
            BASIC_RULES + rules(listOf("dhcp", "info"), listOf("interface", "info"), listOf("ppp", "info"), listOf("wireless", "info"), listOf("firewall", "info")),
            emptyList(), Impact.MEDIUM, Impact.LOW, listOf("warn_firewall_volume")
        )
        TemplateId.HOTSPOT_MONITORING -> Def(
            rules(listOf("hotspot", "info"), listOf("hotspot", "warning"), listOf("hotspot", "error"), prefix = "HS"),
            emptyList(), Impact.MEDIUM, Impact.LOW, emptyList()
        )
        TemplateId.UM_MONITORING -> Def(
            rules(listOf("radius", "info"), listOf("radius", "error"), listOf("account", "info"), prefix = "UM"),
            emptyList(), Impact.MEDIUM, Impact.LOW, listOf("warn_um_native_not_controllable")
        )
        TemplateId.AUTH_AUDIT -> Def(
            rules(listOf("hotspot", "account", "info"), listOf("radius", "warning"), listOf("radius", "error"), prefix = "AUTH"),
            emptyList(), Impact.MEDIUM, Impact.LOW, listOf("warn_auth_depends_on_messages")
        )
        TemplateId.ADVANCED_DIAGNOSTICS -> Def(
            rules(listOf("hotspot", "debug"), listOf("radius", "debug"), listOf("account", "debug"), prefix = "DBG"),
            emptyList(), Impact.HIGH, Impact.HIGH, listOf("warn_debug_heavy", "warn_debug_memory_wrap", "warn_no_disk_debug")
        )
        TemplateId.STORAGE_OPTIMIZATION -> Def(
            emptyList(), listOf(ActionChange("memory", mapOf("memory-lines" to "500"), lowerOnly = true)),
            Impact.LOW, Impact.LOW, listOf("warn_lowers_history", "warn_review_debug_rules")
        )
    }

    fun build(id: TemplateId, caps: LoggingCapabilities): TemplateProposal {
        val d = def(id)
        val action = caps.memoryAction()
        val dropped = mutableListOf<String>()
        val unverified = mutableSetOf<String>()
        val kept = mutableListOf<RuleSpec>()
        for (spec in d.rules) {
            val label = spec.topics.joinToString(",")
            if (action == null) { dropped += label; continue }
            val supports = spec.topics.map { it to caps.support(it) }
            if (supports.any { it.second == null }) { dropped += label; continue }
            supports.filter { it.second == TopicSupport.DOCUMENTED && !LoggingTopics.isLevel(it.first) }.forEach { unverified += it.first }
            kept += spec
        }
        return TemplateProposal(id, kept, action, d.changes, dropped, unverified.sorted(), d.storage, d.perf, d.warnings)
    }
}
