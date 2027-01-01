package ps.mgtik.hotspot.domain.logs

/** عملية كتابة واحدة على إعدادات التسجيل. خصائص set بأسماء RouterOS (topics/action/prefix/disabled/memory-lines/...). */
sealed interface LoggingOp {
    data class AddRule(val topics: List<String>, val action: String, val prefix: String) : LoggingOp
    data class SetRule(val id: String, val props: Map<String, String>) : LoggingOp
    data class RemoveRule(val id: String) : LoggingOp
    data class AddAction(val name: String, val target: String, val props: Map<String, String>) : LoggingOp
    data class SetAction(val id: String, val name: String, val props: Map<String, String>) : LoggingOp
    data class RemoveAction(val id: String, val name: String) : LoggingOp
}

enum class RiskKey {
    OVERLAP, DEBUG_ENABLED, DISK_TARGET, LOWERS_HISTORY, REMOVES_RULE, UNVERIFIED_TOPIC,
    EMPTY_TOPICS, UNKNOWN_ACTION, DUPLICATE_ACTION, BAD_TARGET, REMOTE_NEEDS_ADDRESS, ACTION_IN_USE, DEFAULT_ACTION, STALE_REFERENCE
}

/** [blocking] = يمنع التطبيق؛ وإلا تحذير يُعرض في المعاينة. */
data class PlanRisk(val key: RiskKey, val detail: String, val blocking: Boolean)

data class LoggingChangeSet(
    val ops: List<LoggingOp>,
    /** عناصر القالب الموجودة مسبقاً فلم تُضف (بلا فرق). */
    val alreadyPresent: List<String>,
    val warnings: List<PlanRisk>,
    val errors: List<PlanRisk>,
    val storage: Impact,
    val perf: Impact
) {
    val isEmpty: Boolean get() = ops.isEmpty()
    val canApply: Boolean get() = ops.isNotEmpty() && errors.isEmpty()
    val hasRemovals: Boolean get() = ops.any { it is LoggingOp.RemoveRule || it is LoggingOp.RemoveAction }
}

object LoggingPlanner {
    private val ALLOWED_TARGETS = setOf("memory", "disk", "echo", "remote")

    fun valuesEqual(key: String, a: String?, b: String?): Boolean {
        if (a == null || b == null) return a == b
        if (key == "topics") return LoggingTopics.asSet(LoggingTopics.tokens(a)) == LoggingTopics.asSet(LoggingTopics.tokens(b))
        fun norm(v: String) = v.trim().lowercase().let { if (it == "true") "yes" else if (it == "false") "no" else it }
        return norm(a) == norm(b)
    }

    /** قاعدتان متطابقتان (المواضيع كمجموعة + الوجهة): مكررة. */
    fun duplicates(config: LoggingConfig): List<List<LoggingRule>> =
        config.rules.groupBy { LoggingTopics.asSet(it.topics) to it.action }.values.filter { it.size > 1 }

    /** قواعد مفعّلة تتداخل مع [topics] على وجهة واحدة (إحداهما مجموعة جزئية من الأخرى، وليستا متطابقتين). */
    fun overlapping(config: LoggingConfig, topics: List<String>, action: String, exceptId: String? = null): List<LoggingRule> {
        val set = LoggingTopics.asSet(topics)
        return config.rules.filter { r ->
            r.id != exceptId && !r.disabled && r.action == action && LoggingTopics.asSet(r.topics).let { o ->
                o != set && (set.containsAll(o) || o.containsAll(set))
            }
        }
    }

    fun fromTemplate(p: TemplateProposal, current: LoggingConfig, caps: LoggingCapabilities): LoggingChangeSet {
        val ops = mutableListOf<LoggingOp>()
        val present = mutableListOf<String>()
        val action = p.action
        if (action != null) for (spec in p.rules) {
            val set = LoggingTopics.asSet(spec.topics)
            val exists = current.rules.any { LoggingTopics.asSet(it.topics) == set && it.action == action }
            if (exists) present += spec.topics.joinToString(",") else ops += LoggingOp.AddRule(spec.topics, action, spec.prefix)
        }
        for (ch in p.actionChanges) {
            val act = current.actions.firstOrNull { it.target == ch.targetKind && (it.name == action || action == null) } ?: current.actions.firstOrNull { it.target == ch.targetKind } ?: continue
            val changed = ch.props.filter { (k, v) ->
                val cur = act.props[k]
                if (valuesEqual(k, cur, v)) false
                else if (ch.lowerOnly) { val c = cur?.toLongOrNull(); val n = v.toLongOrNull(); c != null && n != null && n < c }
                else true
            }
            if (changed.isNotEmpty()) ops += LoggingOp.SetAction(act.id, act.name, changed)
        }
        val extra = p.unverified.map { PlanRisk(RiskKey.UNVERIFIED_TOPIC, it, blocking = false) }
        return assess(ops, current, present, extra)
    }

    /** يحسب التحذيرات والأخطاء المانعة والأثر لأي مجموعة عمليات (قالب أو تحرير يدوي). */
    fun assess(ops: List<LoggingOp>, current: LoggingConfig, alreadyPresent: List<String> = emptyList(), extraWarnings: List<PlanRisk> = emptyList()): LoggingChangeSet {
        val warnings = extraWarnings.toMutableList()
        val errors = mutableListOf<PlanRisk>()
        val addedActionNames = ops.filterIsInstance<LoggingOp.AddAction>().map { it.name }
        val removedRuleIds = ops.filterIsInstance<LoggingOp.RemoveRule>().map { it.id }.toSet()
        fun targetOf(name: String): String? = current.action(name)?.target ?: ops.filterIsInstance<LoggingOp.AddAction>().firstOrNull { it.name == name }?.target
        var storage = Impact.NONE
        var perf = Impact.NONE
        fun raise(s: Impact, p: Impact) { if (s > storage) storage = s; if (p > perf) perf = p }

        for (op in ops) when (op) {
            is LoggingOp.AddRule -> {
                val set = LoggingTopics.asSet(op.topics)
                if (set.isEmpty()) errors += PlanRisk(RiskKey.EMPTY_TOPICS, "", true)
                if (current.action(op.action) == null && op.action !in addedActionNames) errors += PlanRisk(RiskKey.UNKNOWN_ACTION, op.action, true)
                if (overlapping(current, op.topics, op.action).isNotEmpty()) warnings += PlanRisk(RiskKey.OVERLAP, LoggingTopics.csv(op.topics) + " → " + op.action, false)
                if ("debug" in set) { warnings += PlanRisk(RiskKey.DEBUG_ENABLED, LoggingTopics.csv(op.topics), false); raise(Impact.HIGH, Impact.HIGH) } else raise(Impact.LOW, Impact.LOW)
                if (targetOf(op.action) == "disk") { warnings += PlanRisk(RiskKey.DISK_TARGET, op.action, false); raise(Impact.HIGH, Impact.MEDIUM) }
            }
            is LoggingOp.SetRule -> {
                val old = current.rules.firstOrNull { it.id == op.id }
                if (old == null) errors += PlanRisk(RiskKey.STALE_REFERENCE, op.id, true) else {
                    val topics = op.props["topics"]?.let { LoggingTopics.tokens(it) } ?: old.topics
                    val action = op.props["action"] ?: old.action
                    if (LoggingTopics.asSet(topics).isEmpty()) errors += PlanRisk(RiskKey.EMPTY_TOPICS, "", true)
                    if (current.action(action) == null && action !in addedActionNames) errors += PlanRisk(RiskKey.UNKNOWN_ACTION, action, true)
                    if ("debug" in LoggingTopics.asSet(topics) && op.props["disabled"]?.let { !valuesEqual("disabled", it, "yes") } != false) { warnings += PlanRisk(RiskKey.DEBUG_ENABLED, LoggingTopics.csv(topics), false); raise(Impact.HIGH, Impact.HIGH) }
                    if (targetOf(action) == "disk") { warnings += PlanRisk(RiskKey.DISK_TARGET, action, false); raise(Impact.HIGH, Impact.MEDIUM) }
                    raise(Impact.LOW, Impact.LOW)
                }
            }
            is LoggingOp.RemoveRule -> {
                val old = current.rules.firstOrNull { it.id == op.id }
                if (old == null) errors += PlanRisk(RiskKey.STALE_REFERENCE, op.id, true)
                else warnings += PlanRisk(RiskKey.REMOVES_RULE, LoggingTopics.csv(old.topics) + " → " + old.action, false)
            }
            is LoggingOp.AddAction -> {
                if (op.name.isBlank() || current.action(op.name) != null || addedActionNames.count { it == op.name } > 1) errors += PlanRisk(RiskKey.DUPLICATE_ACTION, op.name, true)
                if (op.target !in ALLOWED_TARGETS) errors += PlanRisk(RiskKey.BAD_TARGET, op.target, true)
                if (op.target == "remote" && op.props["remote"].isNullOrBlank()) errors += PlanRisk(RiskKey.REMOTE_NEEDS_ADDRESS, op.name, true)
                if (op.target == "disk") { warnings += PlanRisk(RiskKey.DISK_TARGET, op.name, false); raise(Impact.HIGH, Impact.MEDIUM) }
            }
            is LoggingOp.SetAction -> {
                val old = current.actions.firstOrNull { it.id == op.id }
                if (old == null) errors += PlanRisk(RiskKey.STALE_REFERENCE, op.name, true) else {
                    val oldLines = old.props["memory-lines"]?.toLongOrNull()
                    val newLines = op.props["memory-lines"]?.toLongOrNull()
                    if (oldLines != null && newLines != null && newLines < oldLines) { warnings += PlanRisk(RiskKey.LOWERS_HISTORY, "$oldLines → $newLines", false); raise(Impact.LOW, Impact.LOW) }
                    if (op.props["remote"]?.isBlank() == true && old.target == "remote") errors += PlanRisk(RiskKey.REMOTE_NEEDS_ADDRESS, op.name, true)
                    raise(Impact.LOW, Impact.LOW)
                }
            }
            is LoggingOp.RemoveAction -> {
                val old = current.actions.firstOrNull { it.id == op.id }
                if (old == null) errors += PlanRisk(RiskKey.STALE_REFERENCE, op.name, true) else {
                    if (old.isDefault) errors += PlanRisk(RiskKey.DEFAULT_ACTION, op.name, true)
                    val users = current.rulesUsing(old.name).filter { it.id !in removedRuleIds }
                    if (users.isNotEmpty()) errors += PlanRisk(RiskKey.ACTION_IN_USE, "${old.name} (${users.size})", true)
                }
            }
        }
        return LoggingChangeSet(ops, alreadyPresent, warnings.distinct(), errors.distinct(), storage, perf)
    }
}
