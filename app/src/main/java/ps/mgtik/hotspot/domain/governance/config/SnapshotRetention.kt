package ps.mgtik.hotspot.domain.governance.config

/** لا يُحذف تلقائياً إلا ما التقطه الجدول ولم يسمّه المستخدم. */
object SnapshotRetention {
    data class Candidate(val id: String, val takenAtMs: Long, val reason: String, val name: String?)

    fun expired(all: List<Candidate>, keep: Int): List<String> =
        all.filter { it.reason == CaptureReason.SCHEDULED.name && it.name == null }
            .sortedByDescending { it.takenAtMs }
            .drop(keep.coerceAtLeast(2))
            .map { it.id }
}
