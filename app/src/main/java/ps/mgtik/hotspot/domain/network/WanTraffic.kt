package ps.mgtik.hotspot.domain.network

/** قراءة عدّادات واجهة واحدة. null = لم يُرجعها الراوتر؛ لا تُستبدل بصفر. */
data class CounterSample(val type: String?, val running: Boolean, val rxBytes: Long?, val txBytes: Long?)

data class WanTraffic(
    val iface: String, val type: String?, val running: Boolean,
    val rxBytes: Long?, val txBytes: Long?, val rxBps: Long?, val txBps: Long?,
    /** نصيبه من حركة منافذ المزودين الآن. يصف التوزيع، لا سعة المنفذ ولا سرعته القصوى. */
    val sharePercent: Int? = null
)

object WanTrafficMath {
    /**
     * معدلات Ethernet وPPPoE بالطريقة نفسها: فرق العدّادات بين قراءتين. [carriers] منافذ تحمل PPPoE؛
     * إن ظهر أحدها مزوداً مع واجهة PPPoE فوقه فلا يدخل في النصيب حتى لا تُحسب الحركة مرتين.
     */
    fun rows(
        wans: List<String>, carriers: Set<String>,
        previous: Map<String, CounterSample>, current: Map<String, CounterSample>, seconds: Double
    ): List<WanTraffic> {
        val rows = wans.distinct().map { name ->
            val now = current[name]
            val old = previous[name]
            fun rate(a: Long?, b: Long?) = if (a == null || b == null) null else NetMonitor.bitsPerSecond(a, b, seconds)
            WanTraffic(
                name, now?.type, now?.running == true, now?.rxBytes, now?.txBytes,
                rate(old?.rxBytes, now?.rxBytes), rate(old?.txBytes, now?.txBytes)
            )
        }
        val counted = rows.filter { it.iface !in carriers && it.rxBps != null && it.txBps != null }
        val total = counted.sumOf { it.rxBps!! + it.txBps!! }
        if (counted.size < 2 || total <= 0) return rows
        return rows.map { r ->
            if (r in counted) r.copy(sharePercent = Math.round((r.rxBps!! + r.txBps!!) * 100.0 / total).toInt()) else r
        }
    }
}
