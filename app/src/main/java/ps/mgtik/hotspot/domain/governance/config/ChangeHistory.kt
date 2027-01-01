package ps.mgtik.hotspot.domain.governance.config

/** التغيير حدث بين [afterMs] و[detectedMs]؛ لا يُعرف وقته الدقيق ولا مصدره من اللقطات وحدها. */
data class HistoryEntry(val afterMs: Long, val detectedMs: Long, val change: ItemChange)

object ChangeHistory {
    /**
     * لقطات راوتر واحد. كل قسم يُقارن بآخر مرة قُرئ فيها بنجاح، فلا تُضيّع اللقطة الجزئية تغييراً.
     * الأحدث أولاً.
     */
    fun build(snapshots: List<ConfigSnapshot>): List<HistoryEntry> {
        require(snapshots.map { it.routerId }.distinct().size <= 1) { "snapshots of different routers" }
        val last = mutableMapOf<SectionId, ConfigSnapshot>()
        val entries = mutableListOf<HistoryEntry>()
        for (current in snapshots.sortedBy { it.takenAtMs }) {
            for ((id, section) in current.sections) {
                if (section.status != SectionStatus.CAPTURED) continue
                val previous = last.put(id, current) ?: continue
                ConfigDiffEngine.diff(previous, current, setOf(id)).sections.forEach { diff ->
                    diff.changes.forEach { entries += HistoryEntry(previous.takenAtMs, current.takenAtMs, it) }
                }
            }
        }
        return entries.sortedByDescending { it.detectedMs }
    }
}
