package ps.mgtik.hotspot.domain.quality

/** jitter = متوسط الفرق المطلق بين ردين متتاليين. null يعني لا يوجد ما يكفي للقياس. */
data class PingStats(val sent: Int, val received: Int, val avgMs: Double?, val jitterMs: Double?) {
    val lossPercent get() = if (sent == 0) null else (sent - received) * 100 / sent

    companion object {
        private val part = Regex("([0-9]+)(ms|us|s)")

        fun millis(time: String): Double? = part.findAll(time).toList().takeIf { it.isNotEmpty() }?.sumOf {
            val n = it.groupValues[1].toDouble()
            when (it.groupValues[2]) { "s" -> n * 1000; "us" -> n / 1000; else -> n }
        }

        fun of(sent: Int, times: List<Double>) = PingStats(
            sent, times.size,
            times.takeIf { it.isNotEmpty() }?.average(),
            times.zipWithNext { a, b -> kotlin.math.abs(a - b) }.takeIf { it.isNotEmpty() }?.average()
        )
    }
}
