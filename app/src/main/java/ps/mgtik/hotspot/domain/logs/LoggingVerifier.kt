package ps.mgtik.hotspot.domain.logs

enum class VerifyStatus { VERIFIED, MISSING, MISMATCH }

data class OpVerification(val op: LoggingOp, val status: VerifyStatus, val detail: String? = null)

enum class ExecState { PENDING, APPLYING, VERIFIED, FAILED, NEEDS_REVIEW }

/** يقارن ما طُلب بما أعادته قراءة الراوتر بعد التنفيذ. لا نجاح بلا قراءة تثبته. */
object LoggingVerifier {
    private fun ruleCount(c: LoggingConfig, topics: List<String>, action: String, prefix: String): Int {
        val set = LoggingTopics.asSet(topics)
        return c.rules.count { LoggingTopics.asSet(it.topics) == set && it.action == action && it.prefix.trim() == prefix.trim() }
    }

    private fun propsMismatch(expected: Map<String, String>, actual: (String) -> String?): String? =
        expected.entries.firstOrNull { (k, v) -> !LoggingPlanner.valuesEqual(k, actual(k), v) }?.let { (k, v) -> "$k: expected=$v actual=${actual(k)}" }

    fun verify(ops: List<LoggingOp>, before: LoggingConfig, after: LoggingConfig): List<OpVerification> = ops.map { op ->
        when (op) {
            is LoggingOp.AddRule -> {
                val b = ruleCount(before, op.topics, op.action, op.prefix)
                val a = ruleCount(after, op.topics, op.action, op.prefix)
                if (a > b) OpVerification(op, VerifyStatus.VERIFIED) else OpVerification(op, VerifyStatus.MISSING)
            }
            is LoggingOp.SetRule -> {
                val r = after.rules.firstOrNull { it.id == op.id }
                if (r == null) OpVerification(op, VerifyStatus.MISSING)
                else {
                    val actual = mapOf("topics" to LoggingTopics.csv(r.topics), "action" to r.action, "prefix" to r.prefix, "disabled" to if (r.disabled) "yes" else "no")
                    propsMismatch(op.props) { actual[it] }?.let { OpVerification(op, VerifyStatus.MISMATCH, it) } ?: OpVerification(op, VerifyStatus.VERIFIED)
                }
            }
            is LoggingOp.RemoveRule -> if (after.rules.none { it.id == op.id }) OpVerification(op, VerifyStatus.VERIFIED) else OpVerification(op, VerifyStatus.MISMATCH, "still present")
            is LoggingOp.AddAction -> {
                val a = after.action(op.name)
                if (a == null) OpVerification(op, VerifyStatus.MISSING)
                else if (!a.target.equals(op.target, ignoreCase = true)) OpVerification(op, VerifyStatus.MISMATCH, "target: expected=${op.target} actual=${a.target}")
                else propsMismatch(op.props) { a.props[it] }?.let { OpVerification(op, VerifyStatus.MISMATCH, it) } ?: OpVerification(op, VerifyStatus.VERIFIED)
            }
            is LoggingOp.SetAction -> {
                val a = after.actions.firstOrNull { it.id == op.id }
                if (a == null) OpVerification(op, VerifyStatus.MISSING)
                else propsMismatch(op.props) { a.props[it] }?.let { OpVerification(op, VerifyStatus.MISMATCH, it) } ?: OpVerification(op, VerifyStatus.VERIFIED)
            }
            is LoggingOp.RemoveAction -> if (after.actions.none { it.id == op.id }) OpVerification(op, VerifyStatus.VERIFIED) else OpVerification(op, VerifyStatus.MISMATCH, "still present")
        }
    }

    fun overall(results: List<OpVerification>): ExecState =
        if (results.isNotEmpty() && results.all { it.status == VerifyStatus.VERIFIED }) ExecState.VERIFIED else ExecState.NEEDS_REVIEW
}
