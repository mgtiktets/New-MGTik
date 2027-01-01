package ps.mgtik.hotspot.data.network

import ps.mgtik.hotspot.domain.logs.EventLevel
import ps.mgtik.hotspot.domain.logs.EventSource
import ps.mgtik.hotspot.domain.logs.LogEvent

/** أحداث مركز الشبكة المحلية بصيغة السجلات الذكية. رصد من التطبيق، لا سطور من الراوتر. */
object NetworkLogMapper {
    fun toLogEvent(e: NetEventEntity): LogEvent = LogEvent(
        id = "net:" + e.id, source = EventSource.NETWORK, epochSeconds = e.atMs / 1000, timeRaw = "",
        topics = listOf("network"),
        level = when {
            e.kind == NetworkEngine.DNS_FAIL -> EventLevel.ERROR
            e.kind == "WAN_STATE" && e.state != "ONLINE" -> EventLevel.WARNING
            else -> EventLevel.INFO
        },
        message = listOfNotNull(e.kind, e.subject, e.state).joinToString(" "),
        username = null, ip = null, service = null, typeRaw = e.kind, kind = null, sessionId = null, sequence = e.id.toInt()
    )
}
