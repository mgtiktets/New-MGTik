package ps.mgtik.hotspot.domain.network

/** نتيجة فحص مزود: null = لم يُفحص أو تعذّر الفحص (ليس فشلاً). */
data class WanProbe(val gatewayOk: Boolean? = null, val internetOk: Boolean? = null)

enum class WanState { DISABLED, LINK_DOWN, NO_ADDRESS, GATEWAY_DOWN, NO_INTERNET, ONLINE, UNVERIFIED }

enum class NetEventKind { LINK_DOWN, LINK_UP, FLAPPED, ERRORS_RISING, DISABLED, ENABLED, WAN_STATE }

data class NetEvent(val atMs: Long, val kind: NetEventKind, val iface: String, val wanState: WanState? = null, val count: Long = 0)

data class IfRate(val rxBps: Long, val txBps: Long)

data class MonitorState(
    val last: NetSnapshot? = null,
    val rates: Map<String, IfRate> = emptyMap(),
    val wanStates: Map<String, WanState> = emptyMap(),
    /** حالة سيئة/جيدة مرشَّحة لم تتأكد بعد: الحالة وعدد مرات تكرارها. */
    val pending: Map<String, Pair<WanState, Int>> = emptyMap(),
    val events: List<NetEvent> = emptyList()
)

object NetMonitor {
    private const val CONFIRM_BAD = 3
    private const val CONFIRM_GOOD = 2
    private const val MAX_EVENTS = 100

    fun classify(iface: NetInterface, probe: WanProbe): WanState = when {
        iface.disabled -> WanState.DISABLED
        !iface.running -> WanState.LINK_DOWN
        iface.address == null -> WanState.NO_ADDRESS
        probe.internetOk == true -> WanState.ONLINE
        probe.gatewayOk == false -> WanState.GATEWAY_DOWN
        probe.internetOk == false -> WanState.NO_INTERNET
        else -> WanState.UNVERIFIED
    }

    /** معدل من فرق عدّادين. null إن لم يمض وقت، أو تراجع العدّاد (إعادة تشغيل أو تصفير). */
    fun bitsPerSecond(previous: Long, current: Long, seconds: Double): Long? =
        if (seconds > 0 && current >= previous) ((current - previous) * 8 / seconds).toLong() else null

    fun step(state: MonitorState, now: NetSnapshot, probes: Map<String, WanProbe>): MonitorState {
        val before = state.last?.interfaces?.associateBy { it.name }.orEmpty()
        val seconds = ((now.atMs - (state.last?.atMs ?: now.atMs)) / 1000.0)
        val events = ArrayList<NetEvent>()
        val rates = HashMap<String, IfRate>()

        for (i in now.interfaces) {
            val p = before[i.name] ?: continue
            fun event(kind: NetEventKind, count: Long = 0) = events.add(NetEvent(now.atMs, kind, i.name, count = count))
            when {
                !p.disabled && i.disabled -> event(NetEventKind.DISABLED)
                p.disabled && !i.disabled -> event(NetEventKind.ENABLED)
                p.running && !i.running -> event(NetEventKind.LINK_DOWN)
                !p.running && i.running -> event(NetEventKind.LINK_UP)
                i.linkDowns > p.linkDowns -> event(NetEventKind.FLAPPED, i.linkDowns - p.linkDowns)
            }
            if (i.errors - p.errors >= 10) event(NetEventKind.ERRORS_RISING, i.errors - p.errors)
            // تراجع العداد = إعادة تشغيل أو تصفير: لا معدل
            val rx = bitsPerSecond(p.rxBytes, i.rxBytes, seconds)
            val tx = bitsPerSecond(p.txBytes, i.txBytes, seconds)
            if (rx != null && tx != null) rates[i.name] = IfRate(rx, tx)
        }

        val wanStates = HashMap<String, WanState>()
        val pending = HashMap<String, Pair<WanState, Int>>()
        for (wan in now.wans) {
            val iface = now.interfaces.first { it.name == wan.iface }
            val observed = classify(iface, probes[wan.iface] ?: WanProbe())
            val current = state.wanStates[wan.iface]
            // تعذّر الفحص ليس تعافياً: تبقى حالة الانقطاع المؤكدة حتى يثبت غيرها
            val seen = if (observed == WanState.UNVERIFIED && (current == WanState.GATEWAY_DOWN || current == WanState.NO_INTERNET)) current else observed
            // حقائق الراوتر (معطلة/رابط/عنوان) فورية؛ نتائج ping تحتاج تأكيداً
            val needed = when (seen) {
                WanState.GATEWAY_DOWN, WanState.NO_INTERNET -> CONFIRM_BAD
                WanState.ONLINE -> if (current == WanState.GATEWAY_DOWN || current == WanState.NO_INTERNET) CONFIRM_GOOD else 1
                else -> 1
            }
            val count = if (state.pending[wan.iface]?.first == seen) state.pending.getValue(wan.iface).second + 1 else 1
            when {
                seen == current -> wanStates[wan.iface] = seen
                count >= needed -> {
                    wanStates[wan.iface] = seen
                    if (current != null || NetAdvisor.isDown(seen)) events.add(NetEvent(now.atMs, NetEventKind.WAN_STATE, wan.iface, seen))
                }
                else -> {
                    wanStates[wan.iface] = current ?: WanState.UNVERIFIED
                    pending[wan.iface] = seen to count
                }
            }
        }
        return MonitorState(now, rates, wanStates, pending, (events + state.events).take(MAX_EVENTS))
    }
}
