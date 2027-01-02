package ps.mgtik.hotspot.domain.queue

/** تشخيص للقراءة فقط لصفوف RouterOS v6 (طباعة المسارات كما هي). لا يعدّل أي إعداد. */
object QueueDiagnostics {
    enum class Code { INVALID, DUPLICATE_TARGET, SHADOWED, FASTTRACK, PCQ_NO_CLASSIFIER, MISSING_MARK, MARK_DIRECTION_CONFLICT, TREE_NO_TRAFFIC, SIMPLE_AND_TREE }

    data class Finding(val code: Code, val subject: String = "", val other: String = "")
    data class Report(val static: Int, val dynamic: Int, val disabled: Int, val tree: Int, val findings: List<Finding>)

    /** simple: ‏/queue/simple بترتيب الراوتر · tree: ‏/queue/tree · types: ‏/queue/type */
    fun analyze(
        simple: List<Map<String, String>>,
        tree: List<Map<String, String>>,
        types: List<Map<String, String>>,
        mangle: List<Map<String, String>>,
        filter: List<Map<String, String>>
    ): Report {
        val out = mutableListOf<Finding>()
        val on = simple.filter { !it.flag("disabled") }
        val onTree = tree.filter { !it.flag("disabled") }

        (on + onTree).filter { it.flag("invalid") }.forEach { out += Finding(Code.INVALID, it.name()) }

        // الأب والابن يتشاركان الهدف عمداً، لذا تُقارن الطوابير تحت الأب نفسه فقط
        on.forEachIndexed { i, later ->
            val targets = later.targets()
            if (targets.isEmpty()) return@forEachIndexed
            val earlier = on.take(i).filter { it.parent() == later.parent() && it["packet-marks"].orEmpty() == later["packet-marks"].orEmpty() }
            val same = earlier.firstOrNull { it.targets().toSet() == targets.toSet() }
            if (same != null) {
                out += Finding(Code.DUPLICATE_TARGET, later.name(), same.name())
            } else {
                earlier.firstOrNull { e -> targets.all { t -> e.targets().any { covers(it, t) } } }
                    ?.let { out += Finding(Code.SHADOWED, later.name(), it.name()) }
            }
        }

        if ((on.isNotEmpty() || onTree.isNotEmpty()) &&
            filter.any { it["action"] == "fasttrack-connection" && !it.flag("disabled") }
        ) out += Finding(Code.FASTTRACK)

        types.filter { it["kind"] == "pcq" && it["pcq-classifier"].isNullOrBlank() }
            .forEach { out += Finding(Code.PCQ_NO_CLASSIFIER, it.name()) }

        val activeMangle = mangle.filter { !it.flag("disabled") && it["action"] == "mark-packet" }
        val markRules = activeMangle.mapNotNull { row ->
            row["new-packet-mark"]?.trim()?.takeIf { it.isNotEmpty() && it != "no-mark" }
                ?.let { it to row["chain"].orEmpty().trim().ifBlank { "unknown" } }
        }
        val marks = markRules.map { it.first }.toSet()
        markRules.groupBy { it.first }.forEach { (mark, rules) ->
            val chains = rules.map { it.second }.distinct()
            if (chains.size > 1) out += Finding(Code.MARK_DIRECTION_CONFLICT, mark, chains.joinToString())
        }
        onTree.forEach { q ->
            q["packet-mark"].orEmpty().split(',').map { it.trim() }
                .filter { it.isNotEmpty() && it != "no-mark" && it !in marks }
                .forEach { out += Finding(Code.MISSING_MARK, q.name(), it) }

            // Only report zero traffic when RouterOS actually supplied both counters.
            val bytes = q["bytes"]?.toLongOrNull()
            val packets = q["packets"]?.toLongOrNull()
            if (bytes != null && packets != null && bytes == 0L && packets == 0L) {
                out += Finding(Code.TREE_NO_TRAFFIC, q.name(), q["packet-mark"].orEmpty())
            }
        }

        if (on.isNotEmpty() && onTree.isNotEmpty()) out += Finding(Code.SIMPLE_AND_TREE)

        // Disabled queues are reported separately and must not inflate active static/dynamic totals.
        val activeSimple = simple.filter { !it.flag("disabled") }
        val dynamic = activeSimple.count { it.flag("dynamic") }
        val static = activeSimple.size - dynamic
        return Report(static, dynamic, (simple + tree).count { it.flag("disabled") }, tree.size, out)
    }

    private fun Map<String, String>.flag(key: String) = this[key]?.trim()?.equals("true", true) == true || this[key]?.trim()?.equals("yes", true) == true
    private fun Map<String, String>.name() = this["name"].orEmpty()
    private fun Map<String, String>.parent() = this["parent"] ?: "none"
    private fun Map<String, String>.targets() = this["target"].orEmpty().split(',').map { it.trim() }.filter { it.isNotEmpty() }

    private fun covers(outer: String, inner: String): Boolean {
        val (a, p) = cidr(outer) ?: return false
        val (b, q) = cidr(inner) ?: return false
        if (p > q) return false
        val mask = if (p == 0) 0L else (0xffffffffL shl (32 - p)) and 0xffffffffL
        return (a and mask) == (b and mask)
    }

    private fun cidr(s: String): Pair<Long, Int>? {
        val parts = s.substringBefore('/').split('.').map { it.toIntOrNull() ?: return null }
        if (parts.size != 4 || parts.any { it !in 0..255 }) return null
        val prefix = if ('/' in s) s.substringAfter('/').toIntOrNull() ?: return null else 32
        if (prefix !in 0..32) return null
        return parts.fold(0L) { acc, n -> (acc shl 8) or n.toLong() } to prefix
    }
}
