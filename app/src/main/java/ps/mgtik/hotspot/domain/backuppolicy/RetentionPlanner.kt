package ps.mgtik.hotspot.domain.backuppolicy

/** نسخة موجودة في وجهة واحدة لنوع واحد وتخص سياسة واحدة (التصفية بالبادئة تتم قبل الاستدعاء). */
data class StoredCopy(val ref: String, val name: String, val createdAtMillis: Long, val sizeBytes: Long = 0L, val verified: Boolean = true)

object RetentionPlanner {
    private const val DAY_MS = 86_400_000L

    /**
     * ما يُحذف من مجموعة نسخ (نوع+وجهة). ضمانات: (1) أحدث نسخة سليمة لا تُحذف أبداً حتى لو تجاوزت حدّ العمر،
     * (2) إن لم توجد سليمة تُحمى الأحدث عموماً، (3) الأقدم يُحذف أولاً، (4) لا يبقى المجموع أقل من نسخة واحدة.
     */
    fun select(copies: List<StoredCopy>, r: PolicyRetention, nowMillis: Long): List<StoredCopy> {
        if (copies.size <= 1) return emptyList()
        val sorted = copies.sortedByDescending { it.createdAtMillis }
        val protectedRef = (sorted.firstOrNull { it.verified } ?: sorted.first()).ref
        val keep = r.keepLast.coerceAtLeast(1)
        val out = LinkedHashMap<String, StoredCopy>()
        sorted.drop(keep).forEach { out[it.ref] = it }
        if (r.keepDays > 0) {
            val limit = nowMillis - r.keepDays * DAY_MS
            sorted.filter { it.createdAtMillis < limit }.forEach { out[it.ref] = it }
        }
        out.remove(protectedRef)
        return out.values.toList()
    }
}
