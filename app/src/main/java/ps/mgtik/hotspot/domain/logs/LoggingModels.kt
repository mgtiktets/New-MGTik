package ps.mgtik.hotspot.domain.logs

/** قاعدة في `/system/logging`. topics كما يعيدها الراوتر مفصولة إلى رموز (قد يبدأ الرمز بـ `!` للنفي). */
data class LoggingRule(
    val id: String,
    val topics: List<String>,
    val action: String,
    val prefix: String,
    val disabled: Boolean,
    val builtIn: Boolean
)

/** وجهة في `/system/logging/action`؛ [props] كل حقولها ما عدا الهوية (الأسماء كما يعيدها الراوتر). */
data class LoggingAction(
    val id: String,
    val name: String,
    val target: String,
    val props: Map<String, String>,
    val isDefault: Boolean
)

data class LoggingConfig(val rules: List<LoggingRule>, val actions: List<LoggingAction>) {
    fun action(name: String): LoggingAction? = actions.firstOrNull { it.name == name }
    fun rulesUsing(actionName: String): List<LoggingRule> = rules.filter { it.action == actionName }
}

/**
 * في RouterOS كلٌّ من «المستوى» (critical/error/warning/info/debug) و«الموضوع الوظيفي» (hotspot/firewall/...) يُخزَّن في حقل topics نفسه.
 * التطبيق يفصل بينهما في الواجهة والمنطق، ويجمعهما عند الكتابة فقط.
 */
object LoggingTopics {
    val LEVELS: List<String> = listOf("critical", "error", "warning", "info", "debug")

    /** مواضيع وظيفية وردت في توثيق RouterOS v6: قائمة توثيقية، ليست دليلاً أنها مدعومة على راوتر بعينه (الدليل = [LoggingCapabilities.observedTopics]). */
    val DOCUMENTED: List<String> = listOf(
        "account", "bgp", "bridge", "caps", "certificate", "dhcp", "dns", "e-mail", "firewall", "hotspot", "igmp-proxy",
        "interface", "ipsec", "l2tp", "manager", "ntp", "ospf", "ovpn", "ppp", "pppoe", "pptp", "radius", "route",
        "script", "snmp", "system", "telephony", "tftp", "web-proxy", "wireless"
    )

    fun tokens(csv: String): List<String> = csv.split(',').map { it.trim() }.filter { it.isNotEmpty() }
    fun bare(token: String): String = token.removePrefix("!").lowercase()
    fun isNegated(token: String): Boolean = token.startsWith("!")
    fun isLevel(token: String): Boolean = bare(token) in LEVELS
    fun asSet(tokens: List<String>): Set<String> = tokens.map { it.trim().lowercase() }.filter { it.isNotEmpty() }.toSet()
    fun functional(tokens: List<String>): List<String> = tokens.filterNot { isLevel(it) }
    fun levels(tokens: List<String>): List<String> = tokens.filter { isLevel(it) }
    fun csv(tokens: List<String>): String = tokens.joinToString(",")
}

enum class TopicSupport { OBSERVED, DOCUMENTED }

/**
 * ما ثبت فعلاً على الراوتر المتصل. المواضيع المرصودة (observed) فقط تُعرض كمدعومة؛ الموثّقة فقط تُعرض «غير مثبتة»
 * ويحسم قبولها الراوتر عند التطبيق ثم إعادة القراءة. [addRuleArgs]/[addActionArgs] من `/console/inspect` (null = تعذّر الفحص).
 */
data class LoggingCapabilities(
    val observedTopics: Set<String>,
    val actions: List<LoggingAction>,
    val addRuleArgs: Set<String>?,
    val addActionArgs: Set<String>?
) {
    fun support(topic: String): TopicSupport? {
        val t = LoggingTopics.bare(topic)
        return when {
            t in observedTopics -> TopicSupport.OBSERVED
            t in LoggingTopics.DOCUMENTED || t in LoggingTopics.LEVELS -> TopicSupport.DOCUMENTED
            else -> null
        }
    }

    /** وجهة الذاكرة: الاسم memory إن كان هدفها memory، وإلا أول وجهة هدفها memory. */
    fun memoryAction(): String? =
        actions.firstOrNull { it.name == "memory" && it.target == "memory" }?.name
            ?: actions.firstOrNull { it.target == "memory" }?.name

    /** مواضيع وظيفية معروضة للاختيار: المرصودة أولاً ثم الموثّقة، بلا تكرار. */
    fun selectableFunctional(): List<String> =
        (observedTopics.filterNot { it in LoggingTopics.LEVELS } + LoggingTopics.DOCUMENTED).distinct().sorted()

    companion object {
        fun observedFrom(config: LoggingConfig, logTopics: Collection<String>): Set<String> =
            (config.rules.flatMap { LoggingTopics.asSet(it.topics) } + logTopics.flatMap { LoggingTopics.asSet(LoggingTopics.tokens(it)) })
                .map { LoggingTopics.bare(it) }.toSet()
    }
}

object LoggingConfigParser {
    private val META = setOf(".id", "name", "target", "default", "dynamic", "invalid")
    private fun isTrue(v: String?) = v?.trim()?.lowercase().let { it == "true" || it == "yes" }

    fun rules(rows: List<Map<String, String>>): List<LoggingRule> = rows.map { r ->
        LoggingRule(
            id = r[".id"].orEmpty(), topics = LoggingTopics.tokens(r["topics"].orEmpty()), action = r["action"].orEmpty(),
            prefix = r["prefix"].orEmpty(), disabled = isTrue(r["disabled"]), builtIn = isTrue(r["default"])
        )
    }

    fun actions(rows: List<Map<String, String>>): List<LoggingAction> = rows.map { r ->
        LoggingAction(
            id = r[".id"].orEmpty(), name = r["name"].orEmpty(), target = r["target"].orEmpty(),
            props = r.filterKeys { it !in META }, isDefault = isTrue(r["default"])
        )
    }
}
