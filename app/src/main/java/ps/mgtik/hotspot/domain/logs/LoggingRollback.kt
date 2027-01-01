package ps.mgtik.hotspot.domain.logs

/**
 * يحسب عمليات التراجع عن تغيير طُبّق على إعدادات التسجيل (دالة نقية).
 *
 * المبادئ:
 *  - لا يعكس إلا العمليات التي تُثبت إعادة القراءة أنها طُبّقت فعلاً (VERIFIED أو MISMATCH)؛ ما لم يُطبَّق (MISSING) لا يُمسّ.
 *  - الناتج بترتيب معكوس لترتيب التنفيذ، ويمرّ على [LoggingPlanner.assess] كأي تغيير آخر: معاينة وموافقة صريحة على الحذف.
 *  - ما لا يمكن استعادته بأمانة يُتجاوز ولا يُخمَّن: قاعدة محذوفة كانت معطّلة (الإضافة لا تحمل disabled)،
 *    وخاصية في SetAction لم تكن موجودة قبلاً (لا طريق لمسحها بـ set).
 */
object LoggingRollback {

    fun inverse(ops: List<LoggingOp>, results: List<OpVerification>, before: LoggingConfig, after: LoggingConfig): List<LoggingOp> {
        val applied = results.filter { it.status != VerifyStatus.MISSING }.map { it.op }
        val out = mutableListOf<LoggingOp>()
        for (op in ops) {
            if (applied.none { it === op || it == op }) continue
            when (op) {
                is LoggingOp.AddRule -> {
                    val set = LoggingTopics.asSet(op.topics)
                    val oldIds = before.rules.map { it.id }.toSet()
                    after.rules.firstOrNull {
                        it.id !in oldIds && LoggingTopics.asSet(it.topics) == set && it.action == op.action && it.prefix.trim() == op.prefix.trim()
                    }?.let { out += LoggingOp.RemoveRule(it.id) }
                }
                is LoggingOp.SetRule -> before.rules.firstOrNull { it.id == op.id }?.let { old ->
                    val restore = buildMap {
                        for (k in op.props.keys) when (k) {
                            "topics" -> put(k, LoggingTopics.csv(old.topics))
                            "action" -> put(k, old.action)
                            "prefix" -> put(k, old.prefix)
                            "disabled" -> put(k, if (old.disabled) "yes" else "no")
                        }
                    }
                    if (restore.isNotEmpty()) out += LoggingOp.SetRule(op.id, restore)
                }
                is LoggingOp.RemoveRule -> before.rules.firstOrNull { it.id == op.id }?.let { old ->
                    if (!old.disabled) out += LoggingOp.AddRule(old.topics, old.action, old.prefix)
                }
                is LoggingOp.AddAction -> after.action(op.name)?.takeIf { a -> before.action(op.name) == null }?.let { out += LoggingOp.RemoveAction(it.id, it.name) }
                is LoggingOp.SetAction -> before.actions.firstOrNull { it.id == op.id }?.let { old ->
                    val restore = op.props.keys.mapNotNull { k -> old.props[k]?.let { k to it } }.toMap()
                    if (restore.isNotEmpty()) out += LoggingOp.SetAction(op.id, op.name, restore)
                }
                is LoggingOp.RemoveAction -> before.actions.firstOrNull { it.id == op.id }?.let { old ->
                    if (after.action(old.name) == null) out += LoggingOp.AddAction(old.name, old.target, old.props.filterKeys { it != "name" && it != "target" })
                }
            }
        }
        return out.reversed()
    }
}
