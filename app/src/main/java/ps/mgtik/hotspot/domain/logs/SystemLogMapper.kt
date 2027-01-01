package ps.mgtik.hotspot.domain.logs

import ps.mgtik.hotspot.domain.cleanup.RouterLogRow
import ps.mgtik.hotspot.domain.cleanup.RouterLogTime
import ps.mgtik.hotspot.domain.usecase.RouterTimeAxis

/** يحوّل أسطر `/log` إلى [LogEvent] بلا تغيير الرسالة الأصلية. اسم المستخدم لا يُستخرج إلا من نمط Hotspot الصريح `user (ip): ...`. */
object SystemLogMapper {
    private val IPV4 = Regex("""\b(\d{1,3}(?:\.\d{1,3}){3})\b""")
    private val USER_IP = Regex("""^([^\s>()]{1,64}) \((\d{1,3}(?:\.\d{1,3}){3})\)""")

    fun map(rows: List<RouterLogRow>, routerNowSeconds: Long?, axis: RouterTimeAxis?): List<LogEvent> =
        rows.mapIndexed { i, r ->
            val tokens = LoggingTopics.tokens(r.topics)
            val routerSec = RouterLogTime.resolve(r.timeRaw, routerNowSeconds)
            val epoch = if (routerSec != null && axis != null) axis.toEpoch(routerSec) else null
            val level = RouterLogTime.levelOf(r.topics)?.let { runCatching { EventLevel.valueOf(it) }.getOrNull() } ?: EventLevel.UNKNOWN
            val hotspotLike = tokens.any { it.lowercase() == "hotspot" || it.lowercase() == "account" }
            val m = if (hotspotLike) USER_IP.find(r.message) else null
            LogEvent(
                id = "sys:" + r.id.ifBlank { i.toString() },
                source = EventSource.SYSTEM, epochSeconds = epoch, timeRaw = r.timeRaw,
                topics = tokens, level = level, message = r.message,
                username = m?.groupValues?.get(1), ip = m?.groupValues?.get(2) ?: IPV4.find(r.message)?.value,
                service = LoggingTopics.functional(tokens).firstOrNull(), typeRaw = null, kind = null, sessionId = null, sequence = i
            )
        }
}
