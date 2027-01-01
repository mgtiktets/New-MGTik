package ps.mgtik.hotspot.domain.cleanup

/** مشكلة تحقق في الفلتر قبل المعاينة. [path] موضع الشرط (فهرس) لعرضه في الواجهة؛ null = الفلتر كله. */
data class FilterIssue(val code: Code, val path: String? = null) {
    enum class Code { EMPTY_FILTER, EMPTY_GROUP, FIELD_NOT_FOR_TARGET, OP_NOT_ALLOWED, INVALID_VALUE }
}

/**
 * محرك الفلاتر الموحد: نقي (بلا شبكة/Android). القواعد الحاسمة للأمان:
 * - الفلتر الفارغ أو المجموعة الفارغة لا تطابق شيئاً (لا «احذف الكل» عن طريق الخطأ).
 * - قيمة غائبة في العنصر تجعل الشرط غير متحقق حتى مع NEQ/NOT_CONTAINS: لا نحذف على افتراض.
 * - النص غير حساس لحالة الأحرف (اسم دخول User Manager كذلك).
 */
object CleanupFilterEngine {

    fun validate(target: CleanupTarget, root: FilterGroup): List<FilterIssue> {
        val issues = mutableListOf<FilterIssue>()
        if (root.isEmpty) issues += FilterIssue(FilterIssue.Code.EMPTY_FILTER)
        else walk(target, root, "", issues)
        if (root.exclude.isNotEmpty()) walk(target, FilterGroup(FilterLogic.OR, root.exclude), "x.", issues)
        return issues
    }

    private fun walk(target: CleanupTarget, g: FilterGroup, prefix: String, out: MutableList<FilterIssue>) {
        if (g.isEmpty) out += FilterIssue(FilterIssue.Code.EMPTY_GROUP, prefix.ifEmpty { "root" })
        g.conditions.forEachIndexed { i, c ->
            val path = "$prefix$i"
            when {
                c.field.target != target -> out += FilterIssue(FilterIssue.Code.FIELD_NOT_FOR_TARGET, path)
                c.op !in CleanupOps.allowed(c.field) -> out += FilterIssue(FilterIssue.Code.OP_NOT_ALLOWED, path)
                c.op.needsValue && !validValue(c.field, c.value) -> out += FilterIssue(FilterIssue.Code.INVALID_VALUE, path)
            }
        }
        g.groups.forEachIndexed { i, sub -> walk(target, sub, "$prefix${g.conditions.size + i}.", out) }
    }

    private fun validValue(f: CleanupField, v: String): Boolean = when (f.type) {
        FieldType.TEXT -> CleanupOps.listItems(v).isNotEmpty()
        FieldType.BYTES, FieldType.SECONDS, FieldType.COUNT, FieldType.TIME -> v.trim().toLongOrNull()?.let { it >= 0 } == true
        FieldType.STATE -> v in f.stateValues
    }

    /** هل يطابق العنصر الفلتر. يفترض فلتراً صالحاً ([validate] فارغة)؛ شرط غير صالح يُعدّ غير متحقق. */
    fun matches(item: CleanupItem, root: FilterGroup): Boolean = evalGroup(item, root)

    private fun evalGroup(item: CleanupItem, g: FilterGroup): Boolean {
        if (g.isEmpty) return false
        val results = g.conditions.asSequence().map { evalCondition(item, it) } +
            g.groups.asSequence().map { evalGroup(item, it) }
        return if (g.logic == FilterLogic.AND) results.all { it } else results.any { it }
    }

    private fun evalCondition(item: CleanupItem, c: FilterCondition): Boolean {
        if (c.field.target != item.target || c.op !in CleanupOps.allowed(c.field)) return false
        val actual = item.values[c.field] ?: return false
        return when (c.field.type) {
            FieldType.TEXT -> {
                val a = (actual as? CleanupValue.Text)?.v?.lowercase() ?: return false
                val b = c.value.trim().lowercase()
                if (c.op == CleanupOp.IS_EMPTY) return a.isBlank()
                if (c.op == CleanupOp.NOT_EMPTY) return a.isNotBlank()
                // النص الفارغ يُعامل كغائب لباقي المقارنات (سلوك سابق: لا حذف لمن لا تعليق له بشرط «لا يحتوي»)
                if (a.isBlank()) return false
                when (c.op) {
                    CleanupOp.STARTS_WITH -> b.isNotEmpty() && a.startsWith(b)
                    CleanupOp.IN -> {
                        val wanted = CleanupOps.listItems(c.value)
                        a in wanted || (c.field == CleanupField.LOG_TOPICS && a.split(',').any { it.trim() in wanted })
                    }
                    CleanupOp.EQ -> a == b
                    CleanupOp.NEQ -> a != b
                    CleanupOp.CONTAINS -> a.contains(b)
                    CleanupOp.NOT_CONTAINS -> !a.contains(b)
                    else -> false
                }
            }
            FieldType.STATE -> {
                val a = (actual as? CleanupValue.State)?.v ?: return false
                when (c.op) {
                    CleanupOp.EQ -> a == c.value
                    CleanupOp.NEQ -> a != c.value
                    else -> false
                }
            }
            FieldType.BYTES, FieldType.SECONDS, FieldType.COUNT, FieldType.TIME -> {
                val a = (actual as? CleanupValue.Num)?.v ?: return false
                val b = c.value.trim().toLongOrNull() ?: return false
                when (c.op) {
                    CleanupOp.EQ -> a == b
                    CleanupOp.NEQ -> a != b
                    CleanupOp.GT, CleanupOp.AFTER -> a > b
                    CleanupOp.GTE -> a >= b
                    CleanupOp.LT, CleanupOp.BEFORE -> a < b
                    CleanupOp.LTE -> a <= b
                    else -> false
                }
            }
        }
    }

    /**
     * الشروط التي تحققت فعلاً على العنصر (تفسير «لماذا أُدرج هذا العنصر»). فارغة إن لم يطابق الفلتر.
     * في AND تكون كلها؛ في OR تكون المتحققة فقط؛ والمجموعات الفرعية غير المتحققة لا تُذكر.
     */
    fun matchedConditions(item: CleanupItem, root: FilterGroup): List<FilterCondition> =
        if (matches(item, root)) collectTrue(item, root) else emptyList()

    private fun collectTrue(item: CleanupItem, g: FilterGroup): List<FilterCondition> =
        g.conditions.filter { evalCondition(item, it) } + g.groups.filter { evalGroup(item, it) }.flatMap { collectTrue(item, it) }

    /** المعاينة: كل العناصر المطابقة (المحمية منها تبقى ظاهرة بعلامتها). لا تعدّل الراوتر. */
    fun preview(dataset: CleanupDataset, filter: FilterGroup): CleanupPreview =
        CleanupPreview(
            dataset.target, dataset.items.size,
            dataset.items.filter { matches(it, filter) }.map {
                if (it.protectedReason == null && excluded(it, filter)) it.copy(protectedReason = ProtectReason.EXCLUDED) else it
            },
            dataset.readAtMillis
        )

    private fun excluded(item: CleanupItem, root: FilterGroup): Boolean =
        root.exclude.any {
            val v = item.values[it.field]
            v == null || (it.op.needsValue && v is CleanupValue.Text && v.v.isBlank()) || evalCondition(item, it)
        }

    /** وصف نصي مختصر للفلتر يُكتب في Audit Log (لا يحوي أسراراً: القيم هي شروط التنظيف نفسها). */
    fun describe(g: FilterGroup): String {
        val parts = g.conditions.map { "${it.field.name} ${it.op.name} ${it.value}" } + g.groups.map { "(${describe(it)})" }
        val main = parts.joinToString(" ${g.logic.name} ")
        return if (g.exclude.isEmpty()) main
        else main + " EXCLUDE(" + g.exclude.joinToString(" OR ") { "${it.field.name} ${it.op.name} ${it.value}" } + ")"
    }
}
