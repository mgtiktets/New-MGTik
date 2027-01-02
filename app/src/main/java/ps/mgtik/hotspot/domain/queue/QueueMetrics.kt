package ps.mgtik.hotspot.domain.queue

import java.util.Locale

/** مؤشرات تشغيلية من صفوف RouterOS كما قُرئت. null = القيمة غير متاحة، ولا تُعرض كصفر. */
object QueueMetrics {
    data class Pair2(val up: Long, val down: Long)
    enum class Load { NORMAL, HIGH, SATURATED }

    private fun bits(v: String): Long? {
        val s = v.trim().removeSuffix("bps")
        val factor = when (s.lastOrNull()) { 'k' -> 1_000L; 'M' -> 1_000_000L; 'G' -> 1_000_000_000L; else -> 1L }
        val number = if (factor == 1L) s else s.dropLast(1)
        return number.toDoubleOrNull()?.let { (it * factor).toLong() }
    }

    /** صيغة طوابير Simple: ‏"رفع/تنزيل". */
    fun pair(value: String?): Pair2? {
        val parts = value?.split('/') ?: return null
        if (parts.size != 2) return null
        return Pair2(bits(parts[0]) ?: return null, bits(parts[1]) ?: return null)
    }

    /** قيمة مفردة كما في Queue Tree. */
    fun single(value: String?): Long? = value?.let(::bits)

    fun format(bps: Long): String = when {
        bps >= 1_000_000_000 -> String.format(Locale.US, "%.1f Gbps", bps / 1e9)
        bps >= 1_000_000 -> String.format(Locale.US, "%.1f Mbps", bps / 1e6)
        bps >= 1_000 -> String.format(Locale.US, "%.0f kbps", bps / 1e3)
        else -> "$bps bps"
    }

    /** أعلى نسبة استهلاك بين الاتجاهين، أو null إن لم يكن للطابور حد أو قياس. */
    fun usage(row: Map<String, String>): Float? {
        val rate = row["rate"]
        val max = row["max-limit"]
        val up = pair(rate)
        val limits = pair(max)
        if (up != null && limits != null) {
            val ratios = listOfNotNull(
                if (limits.up > 0) up.up.toFloat() / limits.up else null,
                if (limits.down > 0) up.down.toFloat() / limits.down else null
            )
            return ratios.maxOrNull()
        }
        val r = single(rate) ?: return null
        val m = single(max) ?: return null
        return if (m > 0) r.toFloat() / m else null
    }

    fun load(usage: Float): Load = when {
        usage >= 0.9f -> Load.SATURATED
        usage >= 0.75f -> Load.HIGH
        else -> Load.NORMAL
    }

    private fun active(row: Map<String, String>) = !row.flag("disabled") && !row.flag("invalid")

    private fun Map<String, String>.flag(key: String) = this[key]?.trim()?.equals("true", true) == true || this[key]?.trim()?.equals("yes", true) == true

    /** مجموع طوابير Simple العليا فقط، كي لا يُحسب الابن مع أبيه. ليس قياساً لمنفذ WAN. */
    fun total(simple: List<Map<String, String>>): Pair2? {
        val rates = simple.filter { active(it) && (it["parent"] ?: "none") == "none" }.mapNotNull { pair(it["rate"]) }
        return if (rates.isEmpty()) null else Pair2(rates.sumOf { it.up }, rates.sumOf { it.down })
    }

    /** الأعلى سرعة حالياً. */
    fun top(simple: List<Map<String, String>>, count: Int): List<Map<String, String>> =
        simple.filter(::active)
            .mapNotNull { row -> pair(row["rate"])?.let { row to it.up + it.down } }
            .filter { it.second > 0 }
            .sortedByDescending { it.second }
            .take(count)
            .map { it.first }
}
