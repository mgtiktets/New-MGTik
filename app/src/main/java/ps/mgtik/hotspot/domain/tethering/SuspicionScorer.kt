package ps.mgtik.hotspot.domain.tethering

enum class SuspicionLevel { UNKNOWN, NORMAL, LOW, MEDIUM, HIGH }

enum class Indicator { DECREMENTED_TTL, MIXED_TTL, MANY_CONNECTIONS }

/**
 * ما رُصد لجلسة واحدة. TTL: null = قواعد الرصد غير مثبتة أو لم تُقرأ.
 * [decrementedTtl]: وصلت حزم بـ TTL ‏63 أو 127 (خلف جهاز وسيط). [directTtl]: وصلت حزم بـ 64 أو 128.
 */
data class TetherEvidence(
    val decrementedTtl: Boolean? = null,
    val directTtl: Boolean? = null,
    val connections: Int? = null
)

data class Suspicion(val level: SuspicionLevel, val indicators: Set<Indicator>)

/** اشتباه لا إثبات: VPN وبعض التطبيقات والأنظمة تغيّر TTL أو تفتح اتصالات كثيرة. */
object SuspicionScorer {
    const val DEFAULT_CONNECTION_THRESHOLD = 300

    fun score(evidence: TetherEvidence, connectionThreshold: Int = DEFAULT_CONNECTION_THRESHOLD): Suspicion {
        val indicators = buildSet {
            if (evidence.decrementedTtl == true) add(Indicator.DECREMENTED_TTL)
            if (evidence.decrementedTtl == true && evidence.directTtl == true) add(Indicator.MIXED_TTL)
            if ((evidence.connections ?: 0) > connectionThreshold) add(Indicator.MANY_CONNECTIONS)
        }
        val level = when {
            Indicator.MIXED_TTL in indicators -> SuspicionLevel.HIGH
            Indicator.DECREMENTED_TTL in indicators -> SuspicionLevel.MEDIUM
            // كثرة الاتصالات وحدها لا تتجاوز «منخفض»
            Indicator.MANY_CONNECTIONS in indicators -> SuspicionLevel.LOW
            evidence.decrementedTtl == null -> SuspicionLevel.UNKNOWN
            else -> SuspicionLevel.NORMAL
        }
        return Suspicion(level, indicators)
    }
}
