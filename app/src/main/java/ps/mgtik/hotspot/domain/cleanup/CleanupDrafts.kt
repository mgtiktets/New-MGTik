package ps.mgtik.hotspot.domain.cleanup

/**
 * مسودة شرط في المنشئ كما يكتبها المستخدم: نص + وحدة. تتحول إلى [FilterCondition] قانوني (بايت/ثانية/ثوانٍ على محور الراوتر)
 * أو null إن كان النص غير صالح — فلا يصل شرط مشوَّه إلى المعاينة.
 */
/** قسم الشرط في المنشئ: كل الشروط، أو أي شرط، أو استثناء. */
enum class DraftGroup { ALL, ANY, EXCLUDE }

data class ConditionDraft(
    val id: Int,
    val field: CleanupField,
    val op: CleanupOp,
    val text: String = "",
    val dataUnit: DataUnit = DataUnit.GIB,
    val spanUnit: SpanUnit = SpanUnit.DAY,
    val group: DraftGroup = DraftGroup.ALL
) {
    fun toCondition(): FilterCondition? {
        if (!op.needsValue) return FilterCondition(field, op, "")
        val v: String? = when (field.type) {
            FieldType.TEXT -> text.trim().takeIf { it.isNotEmpty() }
            FieldType.BYTES -> CleanupUnits.toBytes(text, dataUnit)?.toString()
            FieldType.SECONDS -> CleanupUnits.toSeconds(text, spanUnit)?.toString()
            FieldType.COUNT -> CleanupUnits.toCount(text)?.toString()
            FieldType.TIME -> CleanupUnits.parseRouterTime(text)?.toString()
            FieldType.STATE -> text.takeIf { it in field.stateValues }
        }
        return v?.let { FilterCondition(field, op, it) }
    }

    companion object {
        /** نوع المقارنة الافتراضي المعقول لحقل جديد. */
        fun defaultFor(id: Int, field: CleanupField): ConditionDraft =
            ConditionDraft(id, field, CleanupOps.allowed(field).first(), text = if (field.type == FieldType.STATE) field.stateValues.first() else "")

        /** عكس [toCondition] لتحميل قالب: يختار أكبر وحدة تقسم القيمة تماماً، وإلا أصغر وحدة بكسر عشري. */
        fun fromCondition(id: Int, c: FilterCondition): ConditionDraft {
            val base = ConditionDraft(id, c.field, c.op)
            val n = c.value.trim().toLongOrNull()
            return when (c.field.type) {
                FieldType.TEXT, FieldType.STATE -> base.copy(text = c.value)
                FieldType.COUNT -> base.copy(text = c.value)
                FieldType.TIME -> base.copy(text = n?.let { CleanupUnits.formatRouterTime(it) } ?: c.value)
                FieldType.BYTES -> if (n == null) base.copy(text = c.value) else {
                    val unit = DataUnit.entries.sortedByDescending { it.bytes }.firstOrNull { n % it.bytes == 0L } ?: DataUnit.MIB
                    base.copy(dataUnit = unit, text = trimNumber(n.toDouble() / unit.bytes))
                }
                FieldType.SECONDS -> if (n == null) base.copy(text = c.value) else {
                    val unit = SpanUnit.entries.sortedByDescending { it.seconds }.firstOrNull { n % it.seconds == 0L } ?: SpanUnit.MINUTE
                    base.copy(spanUnit = unit, text = trimNumber(n.toDouble() / unit.seconds))
                }
            }
        }

        private fun trimNumber(d: Double): String = if (d == Math.floor(d) && d < 1e15) d.toLong().toString() else "%.4f".format(java.util.Locale.ROOT, d).trimEnd('0').trimEnd('.')
    }
}

/** يبني الفلتر من المسودات: [invalid] = فهارس المسودات غير الصالحة (لا يُبنى الفلتر إن وُجدت). */
data class DraftBuild(val filter: FilterGroup, val invalid: List<Int>)

object CleanupDrafts {
    fun build(logic: FilterLogic, drafts: List<ConditionDraft>): DraftBuild {
        val built = drafts.map { it.toCondition() }
        fun of(g: DraftGroup) = built.filterIndexed { i, _ -> drafts[i].group == g }.filterNotNull()
        val any = of(DraftGroup.ANY)
        return DraftBuild(
            FilterGroup(
                logic, of(DraftGroup.ALL),
                if (any.isEmpty()) emptyList() else listOf(FilterGroup(FilterLogic.OR, any)),
                of(DraftGroup.EXCLUDE)
            ),
            built.withIndex().filter { it.value == null }.map { it.index }
        )
    }

    /** تمثيل الفلتر في أقسام المنشئ؛ null إن كان تداخله أعمق مما يعرضه (فلا يُحمَّل ناقصاً). */
    fun sectionsOf(filter: FilterGroup): List<Pair<DraftGroup, FilterCondition>>? {
        val main = if (filter.logic == FilterLogic.AND) DraftGroup.ALL else DraftGroup.ANY
        val nestedOk = filter.groups.isEmpty() ||
            (filter.logic == FilterLogic.AND && filter.groups.size == 1 && filter.groups[0].let {
                it.logic == FilterLogic.OR && it.groups.isEmpty() && it.exclude.isEmpty()
            })
        if (!nestedOk) return null
        return filter.conditions.map { main to it } +
            filter.groups.flatMap { g -> g.conditions.map { DraftGroup.ANY to it } } +
            filter.exclude.map { DraftGroup.EXCLUDE to it }
    }
}
