package ps.mgtik.hotspot.domain.usecase

import java.math.BigDecimal
import java.math.RoundingMode

/** وحدة مدخلات المدة في الواجهة الإدارية. */
enum class UptimeUnit(val seconds: Long) { MINUTES(60L), HOURS(3_600L), DAYS(86_400L) }

/** وحدة مدخلات حجم البيانات (ثنائية: 1 GB = 1024 MB = 1024³ بايت كما يعرضها RouterOS). */
enum class TransferUnit(val bytes: Long) { MB(1_048_576L), GB(1_073_741_824L) }

/**
 * UsageLimits - تحقق وتحويل نقي (بلا Android) لمدخلات حدود الاستخدام في الباقة (المدة بالثواني، والحجم بالبايت).
 * الحدود ملك الباقة/التصنيف التشغيلي وتُكتب على الراوتر كـ Limitation في User Manager (uptime-limit وtransfer-limit)، لا على المستخدم.
 *
 * قاعدة القيمة: null = بلا حد. الصفر مرفوض عمداً: RouterOS يفسّر 0 بأنه «بلا حد»، فقبوله كقيمة يحوّل نية «لا استخدام»
 * إلى «استخدام مفتوح».
 */
object UsageLimits {

    /** RouterOS يخزّن limit-uptime كعدد صحيح 32 بت بالثواني. */
    const val MAX_UPTIME_SECONDS = 4_294_967_295L

    /** سقف عملي: 1 PiB (RouterOS يخزّن limit-bytes-total بـ 64 بت). */
    const val MAX_TRANSFER_BYTES = 1L shl 50

    fun isUptimeValid(seconds: Long?): Boolean = seconds == null || seconds in 1..MAX_UPTIME_SECONDS

    fun isTransferValid(bytes: Long?): Boolean = bytes == null || bytes in 1..MAX_TRANSFER_BYTES

    /** نتيجة تحليل مدخل اختياري: غير محدد، أو قيمة صالحة، أو خطأ (نص غير رقمي/صفر/سالب/فوق السقف). */
    sealed class Parsed {
        data object Unspecified : Parsed()
        data class Value(val amount: Long) : Parsed()
        data object Invalid : Parsed()
    }

    private val PLAIN_DECIMAL = Regex("^(\\d+(\\.\\d*)?|\\.\\d+)$")
    private val PLAIN_INTEGER = Regex("^\\d+$")
    private val AMBIGUOUS_COMMA = Regex(",\\d{3}(\\D|$)")

    /**
     * يوحّد نص رقم مكتوب بأي لوحة مفاتيح: الأرقام العربية-الهندية والفارسية والعادية، والفاصلة العشرية (. أو ٫ أو ,) إلى ASCII.
     * null = نص فيه ما ليس رقماً (حرف، إشارة، صيغة أُسّية 1e3) أو فاصلة ملتبسة (1,500 قد تعني ألفاً وخمسمئة أو واحداً ونصفاً).
     */
    fun normalizeDecimal(raw: String): String? {
        val text = raw.trim()
        if (AMBIGUOUS_COMMA.containsMatchIn(text)) return null
        val sb = StringBuilder(text.length)
        for (ch in text) {
            val d = Character.digit(ch, 10)
            when {
                d >= 0 -> sb.append('0' + d)
                ch == '.' || ch == '\u066B' || ch == ',' -> sb.append('.')
                else -> return null
            }
        }
        return sb.toString()
    }

    /** حقل فارغ = غير محدد؛ غير ذلك رقم موجب (يقبل كسوراً عشرية للحجم ولا يقبلها للمدة). */
    fun parseUptime(raw: String, unit: UptimeUnit): Parsed {
        if (raw.trim().isEmpty()) return Parsed.Unspecified
        val text = normalizeDecimal(raw)?.takeIf { PLAIN_INTEGER.matches(it) } ?: return Parsed.Invalid
        val amount = text.toLongOrNull() ?: return Parsed.Invalid
        if (amount <= 0) return Parsed.Invalid
        val seconds = try { Math.multiplyExact(amount, unit.seconds) } catch (e: ArithmeticException) { return Parsed.Invalid }
        return if (seconds <= MAX_UPTIME_SECONDS) Parsed.Value(seconds) else Parsed.Invalid
    }

    fun parseTransfer(raw: String, unit: TransferUnit): Parsed {
        if (raw.trim().isEmpty()) return Parsed.Unspecified
        val text = normalizeDecimal(raw)?.takeIf { PLAIN_DECIMAL.matches(it) } ?: return Parsed.Invalid
        val amount = text.toBigDecimalOrNull() ?: return Parsed.Invalid
        if (amount.signum() <= 0) return Parsed.Invalid
        val bytes = amount.multiply(BigDecimal(unit.bytes)).setScale(0, RoundingMode.DOWN)
        if (bytes.signum() <= 0 || bytes > BigDecimal(MAX_TRANSFER_BYTES)) return Parsed.Invalid
        return Parsed.Value(bytes.toLong())
    }
}
