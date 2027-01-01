package ps.mgtik.hotspot.domain.governance.config

enum class ChangeType { ADDED, REMOVED, MODIFIED, UNKNOWN }
enum class Confidence { CONFIRMED, LIKELY, POSSIBLE }

data class FieldChange(val field: String, val before: String?, val after: String?)

data class ItemChange(
    val section: SectionId,
    val type: ChangeType,
    val key: String,
    val before: ConfigItem?,
    val after: ConfigItem?,
    val fields: List<FieldChange>,
    val confidence: Confidence
)

data class SectionDiff(
    val section: SectionId,
    /** سبب تعذر المقارنة؛ null = قورن القسم. */
    val incompleteReason: String?,
    val changes: List<ItemChange> = emptyList(),
    val unchanged: Int = 0
)

data class SnapshotDiff(val sameRouter: Boolean, val crossMajorVersion: Boolean, val sections: List<SectionDiff>)

object ConfigDiffEngine {
    const val FIELD_POSITION = "position"

    fun diff(old: ConfigSnapshot, new: ConfigSnapshot, only: Set<SectionId>? = null): SnapshotDiff {
        val cross = old.rosVersion.substringBefore('.') != new.rosVersion.substringBefore('.')
        val ids = (only ?: (old.requested + new.requested)).sortedBy { it.ordinal }
        val sections = ids.mapNotNull { id ->
            val a = old.sections[id]
            val b = new.sections[id]
            when {
                a?.status == SectionStatus.UNSUPPORTED && b?.status == SectionStatus.UNSUPPORTED -> null
                a == null || a.status != SectionStatus.CAPTURED -> SectionDiff(id, "old:" + (a?.status?.name ?: "NOT_CAPTURED"))
                b == null || b.status != SectionStatus.CAPTURED -> SectionDiff(id, "new:" + (b?.status?.name ?: "NOT_CAPTURED"))
                else -> section(id, a.items, b.items, if (cross) Confidence.LIKELY else Confidence.CONFIRMED)
            }
        }
        return SnapshotDiff(old.routerId == new.routerId, cross, sections)
    }

    private fun section(id: SectionId, old: List<ConfigItem>, new: List<ConfigItem>, base: Confidence): SectionDiff =
        if (id.kind == SectionKind.ORDERED) ordered(id, old, new, base) else keyed(id, old, new, base)

    private fun keyed(id: SectionId, old: List<ConfigItem>, new: List<ConfigItem>, base: Confidence): SectionDiff {
        val a = old.groupBy { it.key }
        val b = new.groupBy { it.key }
        val changes = mutableListOf<ItemChange>()
        var unchanged = 0
        for (key in (a.keys + b.keys).sorted()) {
            val before = a[key].orEmpty().toMutableList()
            val after = b[key].orEmpty().toMutableList()
            val ambiguous = before.size > 1 || after.size > 1 || (before + after).any { it.ambiguous }
            // المتطابقة أولاً
            val it = before.iterator()
            while (it.hasNext()) {
                val item = it.next()
                val i = after.indexOfFirst { c -> c.fields == item.fields }
                if (i >= 0) { after.removeAt(i); it.remove(); unchanged++ }
            }
            when {
                before.size == 1 && after.size == 1 && !ambiguous ->
                    changes += ItemChange(id, ChangeType.MODIFIED, key, before[0], after[0], fieldChanges(before[0], after[0]), base)
                ambiguous && before.isNotEmpty() && after.isNotEmpty() -> {
                    before.forEach { changes += ItemChange(id, ChangeType.UNKNOWN, key, it, null, emptyList(), Confidence.POSSIBLE) }
                    after.forEach { changes += ItemChange(id, ChangeType.UNKNOWN, key, null, it, emptyList(), Confidence.POSSIBLE) }
                }
                else -> {
                    before.forEach { changes += ItemChange(id, ChangeType.REMOVED, key, it, null, emptyList(), base) }
                    after.forEach { changes += ItemChange(id, ChangeType.ADDED, key, null, it, emptyList(), base) }
                }
            }
        }
        return SectionDiff(id, null, changes, unchanged)
    }

    /** القواعد بلا معرّف ثابت: تطابق المحتوى، ثم التعليق الفريد، والباقي إضافة/حذف. */
    private fun ordered(id: SectionId, old: List<ConfigItem>, new: List<ConfigItem>, base: Confidence): SectionDiff {
        val match = IntArray(old.size) { -1 }
        val used = BooleanArray(new.size)
        old.forEachIndexed { i, item ->
            val j = new.indices.firstOrNull { !used[it] && new[it].fields == item.fields }
            if (j != null) { match[i] = j; used[j] = true }
        }
        old.forEachIndexed { i, item ->
            val comment = item.fields["comment"].orEmpty()
            if (match[i] >= 0 || comment.isEmpty()) return@forEachIndexed
            if (old.count { it.fields["comment"] == comment } != 1) return@forEachIndexed
            val candidates = new.indices.filter { new[it].fields["comment"] == comment }
            val j = candidates.singleOrNull()
            if (j != null && !used[j] && new[j].key == item.key) { match[i] = j; used[j] = true }
        }
        val stable = longestIncreasing(match)
        val changes = mutableListOf<ItemChange>()
        var unchanged = 0
        old.forEachIndexed { i, before ->
            val j = match[i]
            if (j < 0) {
                changes += ItemChange(id, ChangeType.REMOVED, before.key, before, null, emptyList(), lower(base, new.indices.any { !used[it] && new[it].key == before.key }))
                return@forEachIndexed
            }
            val after = new[j]
            val fields = fieldChanges(before, after).toMutableList()
            val byComment = fields.isNotEmpty()
            if (i !in stable) fields += FieldChange(FIELD_POSITION, (i + 1).toString(), (j + 1).toString())
            if (fields.isEmpty()) {
                unchanged++
                return@forEachIndexed
            }
            changes += ItemChange(id, ChangeType.MODIFIED, before.key, before, after, fields, if (byComment) Confidence.LIKELY else base)
        }
        new.forEachIndexed { j, after ->
            if (!used[j]) {
                val maybeEdit = old.indices.any { match[it] < 0 && old[it].key == after.key }
                changes += ItemChange(id, ChangeType.ADDED, after.key, null, after, emptyList(), lower(base, maybeEdit))
            }
        }
        return SectionDiff(id, null, changes, unchanged)
    }

    /** حذف وإضافة في السلسلة نفسها قد يكونان تعديلاً واحداً. */
    private fun lower(base: Confidence, maybeEdit: Boolean) = if (maybeEdit) Confidence.LIKELY else base

    private fun fieldChanges(a: ConfigItem, b: ConfigItem): List<FieldChange> =
        (a.fields.keys + b.fields.keys).sorted()
            .filter { a.fields[it] != b.fields[it] }
            .map { FieldChange(it, a.original[it], b.original[it]) }

    /** مواقع القديم التي حافظت على ترتيبها النسبي (أطول متتالية متزايدة). */
    private fun longestIncreasing(match: IntArray): Set<Int> {
        val idx = match.indices.filter { match[it] >= 0 }
        if (idx.isEmpty()) return emptySet()
        val length = IntArray(idx.size) { 1 }
        val previous = IntArray(idx.size) { -1 }
        for (i in idx.indices) for (j in 0 until i) {
            if (match[idx[j]] < match[idx[i]] && length[j] + 1 > length[i]) { length[i] = length[j] + 1; previous[i] = j }
        }
        var at = idx.indices.maxByOrNull { length[it] } ?: return emptySet()
        val result = mutableSetOf<Int>()
        while (at >= 0) { result += idx[at]; at = previous[at] }
        return result
    }
}
