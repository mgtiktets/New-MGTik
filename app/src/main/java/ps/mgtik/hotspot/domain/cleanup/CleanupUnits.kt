package ps.mgtik.hotspot.domain.cleanup

import java.time.LocalDateTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException

/** وحدات إدخال الواجهة ← الوحدة الأساسية في الشرط (بايت/ثانية). دوال نقية. */
enum class DataUnit(val bytes: Long) { MIB(1_048_576L), GIB(1_073_741_824L), TIB(1_099_511_627_776L) }
enum class SpanUnit(val seconds: Long) { MINUTE(60L), HOUR(3_600L), DAY(86_400L), WEEK(604_800L) }

object CleanupUnits {
    private val dateTime = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")
    private val dateOnly = DateTimeFormatter.ofPattern("yyyy-MM-dd")

    /** رقم موجب أو صفر (يقبل كسراً عشرياً) × وحدة ← بايتات؛ null إن كان الإدخال غير صالح أو سالباً أو يتجاوز Long. */
    fun toBytes(amount: String, unit: DataUnit): Long? = scale(amount, unit.bytes)

    fun toSeconds(amount: String, unit: SpanUnit): Long? = scale(amount, unit.seconds)

    private fun scale(amount: String, factor: Long): Long? {
        val d = amount.trim().replace(',', '.').toBigDecimalOrNull() ?: return null
        if (d.signum() < 0) return null
        val total = d.multiply(java.math.BigDecimal(factor)).setScale(0, java.math.RoundingMode.DOWN)
        return if (total.toBigInteger().bitLength() < 63) total.toLong() else null
    }

    fun toCount(amount: String): Long? = amount.trim().toLongOrNull()?.takeIf { it >= 0 }

    /**
     * "yyyy-MM-dd HH:mm" أو "yyyy-MM-dd" (بداية اليوم) ← ثوانٍ على محور الراوتر، بالطريقة نفسها التي يقرأ بها UmUnits.parseRouterDateTime
     * (كأنها UTC) فتُقارَن مع أوقات الجلسات دون أي تحويل منطقة زمنية. null = تنسيق غير صالح.
     */
    fun parseRouterTime(text: String): Long? {
        val s = text.trim()
        return try {
            if (s.length <= 10) java.time.LocalDate.parse(s, dateOnly).atStartOfDay().toEpochSecond(ZoneOffset.UTC)
            else LocalDateTime.parse(s, dateTime).toEpochSecond(ZoneOffset.UTC)
        } catch (e: DateTimeParseException) {
            null
        }
    }

    fun formatRouterTime(seconds: Long): String = LocalDateTime.ofEpochSecond(seconds, 0, ZoneOffset.UTC).format(dateTime)
}
