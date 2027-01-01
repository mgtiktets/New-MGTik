package ps.mgtik.hotspot.domain.governance.config

/** كتابة ناجحة سجّلها MGTik. [operation] بصيغة مركز العمليات: "api:set /ip/dns". */
data class WriteEvidence(val atMs: Long, val operation: String, val body: String)

/** لا توجد درجة "خارجي": غياب السجل لا يثبت أن غير MGTik غيّر (السجل محدود المدة ومعدّل الأخذ). */
enum class ChangeSource { MGTIK_ITEM, MGTIK_SECTION, UNKNOWN }

data class AttributedEntry(val entry: HistoryEntry, val source: ChangeSource, val evidence: WriteEvidence?)

object ChangeAttribution {
    private val DIRECT = setOf("add", "set", "setSingle", "remove")
    private val VERBS = setOf("add", "set", "remove", "enable", "disable", "move", "unset", "comment")

    fun attribute(entries: List<HistoryEntry>, writes: List<WriteEvidence>): List<AttributedEntry> = entries.map { e ->
        val inWindow = writes.filter { it.atMs > e.afterMs && it.atMs <= e.detectedMs && touches(it.operation, e.change.section) }
        val exact = inWindow.lastOrNull { namesItem(it, e.change) }
        when {
            exact != null -> AttributedEntry(e, ChangeSource.MGTIK_ITEM, exact)
            inWindow.isNotEmpty() -> AttributedEntry(e, ChangeSource.MGTIK_SECTION, inWindow.last())
            else -> AttributedEntry(e, ChangeSource.UNKNOWN, null)
        }
    }

    private fun touches(operation: String, section: SectionId): Boolean {
        val method = operation.removePrefix("api:").substringBefore(' ')
        val path = operation.substringAfter(' ', "")
        if (path == section.path) return method in DIRECT || method.startsWith("action:")
        // أوامر نصية مثل raw /ip/address/add
        return (method == "raw" || method == "command") &&
            path.startsWith(section.path + "/") && path.removePrefix(section.path + "/") in VERBS
    }

    private fun namesItem(write: WriteEvidence, change: ItemChange): Boolean {
        if (change.section.kind == SectionKind.SINGLETON) return true
        val item = change.after ?: change.before ?: return false
        val names = listOfNotNull(item.fields["name"], item.fields["address"], item.fields["mac-address"], item.fields["comment"])
            .filter { it.isNotBlank() }
        val values = write.body.split(' ', ',').map { it.substringAfter('=') }.toSet()
        return names.any { it in values }
    }
}
