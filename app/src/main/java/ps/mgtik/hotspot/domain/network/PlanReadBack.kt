package ps.mgtik.hotspot.domain.network

import ps.mgtik.hotspot.domain.network.NetworkServices as NS

/** قراءة القيم بعد الكتابة: مقارنة ما طُلب بما يعيده الراوتر. */
internal object PlanReadBack {
    /** هل طبّق الراوتر القيمة؟ null = لا يمكن الحكم (سر، أو حقل لا يعيده الراوتر، أو صيغة غير معروفة). */
    fun applied(key: String, wanted: String, actual: String?, sensitive: Set<String>,
                same: (String, String?) -> Boolean): Boolean? {
        if (key in sensitive) return null
        if (actual == null) return when {
            wanted.isEmpty() -> true
            key in MUST_READ -> false
            else -> null
        }
        if (same(wanted, actual)) return true
        // الراوتر يعيد بعض القيم بصيغة أخرى: 24h ← 1d و2048 ← 2048KiB
        return when (key) {
            "lease-time", "idle-timeout", "timeout", "ttl" -> {
                val a = millis(wanted)
                val b = millis(actual)
                if (a == null || b == null) null else a == b
            }
            "cache-size" -> wanted == actual.removeSuffix("KiB")
            "ranges" -> NS.parseRanges(wanted).sortedBy { it.first } == NS.parseRanges(actual).sortedBy { it.first }
            "address" -> wanted.equals(actual, ignoreCase = true)
            else -> false
        }
    }

    private fun millis(text: String): Long? {
        text.toLongOrNull()?.let { return it * 1000 }
        fun total(parts: List<String>, units: LongArray) =
            parts.indices.sumOf { (parts[it].toLongOrNull() ?: 0L) * units[it] }
        CLOCK_TIME.matchEntire(text)?.let {
            return total(it.groupValues.drop(1), longArrayOf(604_800_000, 86_400_000, 3_600_000, 60_000, 1000))
        }
        val m = UNIT_TIME.matchEntire(text)?.takeIf { text.isNotEmpty() } ?: return null
        return total(m.groupValues.drop(1), longArrayOf(604_800_000, 86_400_000, 3_600_000, 60_000, 1000, 1))
    }

    private val MUST_READ = setOf("disabled", "use-radius", "allow-remote-requests", "enabled")

    private val CLOCK_TIME = Regex("""(?:(\d+)w)?(?:(\d+)d ?)?(\d{1,2}):(\d{2}):(\d{2})""")
    private val UNIT_TIME = Regex("""(?:(\d+)w)?(?:(\d+)d)?(?:(\d+)h)?(?:(\d+)m(?!s))?(?:(\d+)s)?(?:(\d+)ms)?""")
}
