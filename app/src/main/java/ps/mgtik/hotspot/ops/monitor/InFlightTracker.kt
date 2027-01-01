package ps.mgtik.hotspot.ops.monitor

/** طلب جارٍ لم ينتهِ بعد. */
data class PendingCall(val token: Long, val operation: String, val target: String?, val correlationId: String?, val startedAtMs: Long) {
    fun elapsedMs(nowMs: Long) = (nowMs - startedAtMs).coerceAtLeast(0)
}

/**
 * يتتبع الطلبات الجارية في الذاكرة (لا قاعدة ولا I/O): بدء ⇒ يُضاف، انتهاء ⇒ يُزال. المعلّق = جارٍ أطول من العتبة.
 * سقف على العدد حتى لا تنمو الذاكرة لو لم تصل إشارات الانتهاء (يُهمل الأقدم).
 */
class InFlightTracker(private val max: Int = 200) {
    private val map = LinkedHashMap<Long, PendingCall>()
    private var seq = 0L

    @Synchronized fun start(operation: String, target: String?, correlationId: String?, nowMs: Long): PendingCall {
        val c = PendingCall(++seq, operation.take(200), target, correlationId, nowMs)
        map[c.token] = c
        if (map.size > max) map.remove(map.keys.first())
        return c
    }

    @Synchronized fun finish(token: Long): PendingCall? = map.remove(token)
    @Synchronized fun snapshot(): List<PendingCall> = map.values.toList()
    @Synchronized fun stalled(nowMs: Long, thresholdMs: Long): List<PendingCall> = map.values.filter { it.elapsedMs(nowMs) >= thresholdMs }
    @Synchronized fun size(): Int = map.size
}
