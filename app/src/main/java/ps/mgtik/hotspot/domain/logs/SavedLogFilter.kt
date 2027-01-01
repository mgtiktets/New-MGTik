package ps.mgtik.hotspot.domain.logs

import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

/** مرشح مفضّل محفوظ محلياً (لا يُرفع لأي مكان). */
@Serializable
data class SavedLogFilter(
    val id: String, val name: String,
    val text: String = "", val username: String = "", val ip: String = "",
    val source: String? = null, val levels: List<String> = emptyList(), val service: String = "",
    val kinds: List<String> = emptyList(), val typeRaw: String = "",
    val topicsAny: List<String> = emptyList(), val messageAny: List<String> = emptyList(), val periodSeconds: Long? = null
) {
    fun toFilter(): LogFilter = LogFilter(
        text = text, username = username, ip = ip,
        source = source?.let { s -> runCatching { EventSource.valueOf(s) }.getOrNull() },
        levels = levels.mapNotNull { l -> runCatching { EventLevel.valueOf(l) }.getOrNull() }.toSet(),
        service = service, kinds = kinds.toSet(), typeRaw = typeRaw, topicsAny = topicsAny.toSet(), messageAny = messageAny.toSet(), periodSeconds = periodSeconds
    )

    companion object {
        fun of(id: String, name: String, f: LogFilter) = SavedLogFilter(
            id, name, f.text, f.username, f.ip, f.source?.name, f.levels.map { it.name }, f.service,
            f.kinds.toList(), f.typeRaw, f.topicsAny.toList(), f.messageAny.toList(), f.periodSeconds
        )
    }
}

object SavedLogFilterCodec {
    private val json = Json { ignoreUnknownKeys = true }
    fun encode(list: List<SavedLogFilter>): String = json.encodeToString(ListSerializer(SavedLogFilter.serializer()), list)
    /** تالف/فارغ ⇒ قائمة فارغة (لا انهيار). */
    fun decode(raw: String?): List<SavedLogFilter> =
        if (raw.isNullOrBlank()) emptyList() else runCatching { json.decodeFromString(ListSerializer(SavedLogFilter.serializer()), raw) }.getOrDefault(emptyList())
}
