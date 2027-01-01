package ps.mgtik.hotspot.domain.usecase

import java.math.BigDecimal
import java.math.RoundingMode

/**
 * ProfileInputValidator - تحقق وتحويل نقي (بلا Android) لمدخلات شاشة الباقات (S17).
 * المصدر الوحيد لقواعد: اسم الباقة على الراوتر، السعر، وسرعة rate-limit.
 */
object ProfileInputValidator {

    data class RateLimit(val rxKbps: Int, val txKbps: Int) {
        val isUnlimited: Boolean get() = rxKbps == 0 && txKbps == 0
    }

    private val RATE_TOKEN = Regex("^(\\d{1,9})([kKmMgG]?)$")
    private const val MAX_KBPS = 10_000_000L // 10 Gbps
    private val MAX_PRICE: BigDecimal = BigDecimal("10000000")

    /** أقصى طول لاسم الباقة على الراوتر. */
    const val MAX_ROUTER_NAME_LENGTH = 64

    private val ROUTER_NAME = Regex("^[A-Za-z0-9_-]{1,$MAX_ROUTER_NAME_LENGTH}$")

    /** اسم الباقة على الراوتر: أحرف لاتينية وأرقام و - و _ فقط (بلا مسافات ولا حروف Unicode)، بحد أقصى 64 خانة. */
    fun isRouterNameValid(name: String): Boolean = ROUTER_NAME.matches(name)

    private val PRICE_FORMAT = Regex("^(\\d+(\\.\\d{1,2})?|\\.\\d{1,2})$")

    /**
     * نص السعر (مثل "12.5" أو "١٢٫٥") إلى وحدات صغرى (1250)؛ null إن كان فارغاً أو غير صالح أو سالباً.
     * أكثر من خانتين عشريتين مرفوض (لا تقريب صامت لمبلغ مالي)، وكذلك الصيغة الأُسّية.
     */
    fun parsePriceMinor(raw: String): Long? {
        val text = UsageLimits.normalizeDecimal(raw)?.takeIf { PRICE_FORMAT.matches(it) } ?: return null
        val value = text.toBigDecimalOrNull() ?: return null
        if (value > MAX_PRICE) return null
        return value.setScale(2, RoundingMode.UNNECESSARY).movePointRight(2).toLong()
    }

    /**
     * يحلّل rate-limit بصيغة RouterOS المبسّطة: "10M/10M" أو "10M" (للاتجاهين) أو "512k/1M".
     * k=1000، M=1000000، G=1000000000 (نظام RouterOS العشري). رقم بلا لاحقة = bps (0 أو 1000 فأكثر فقط).
     * نص فارغ = بلا حد (0/0). غير صالح = null.
     */
    fun parseRateLimit(raw: String): RateLimit? {
        val text = raw.trim()
        if (text.isEmpty()) return RateLimit(0, 0)
        val parts = text.split('/')
        if (parts.size > 2) return null
        val rx = tokenToKbps(parts[0]) ?: return null
        val tx = if (parts.size == 2) (tokenToKbps(parts[1]) ?: return null) else rx
        return RateLimit(rx, tx)
    }

    private fun tokenToKbps(token: String): Int? {
        val match = RATE_TOKEN.matchEntire(token.trim()) ?: return null
        val number = match.groupValues[1].toLong()
        val kbps = when (match.groupValues[2].lowercase()) {
            "k" -> number
            "m" -> number * 1_000
            "g" -> number * 1_000_000
            // رقم بلا لاحقة = bps: 0 = بلا حد، وأقل من 1000 غامض (كان يُقرَّب إلى 1k فيُفسَّر "10" خطأً) فيُرفض
            else -> when {
                number == 0L -> 0L
                number < 1_000L -> return null
                else -> number / 1_000 // bps -> kbps
            }
        }
        return if (kbps in 0..MAX_KBPS) kbps.toInt() else null
    }

    /** يُنسّق السرعة بصيغة RouterOS (10M/10M أو 512k/1M)؛ null إن كانت بلا حد. */
    fun formatRateLimit(rxKbps: Int, txKbps: Int): String? {
        if (rxKbps <= 0 && txKbps <= 0) return null
        return "${formatKbps(rxKbps)}/${formatKbps(txKbps)}"
    }

    private fun formatKbps(kbps: Int): String = when {
        kbps <= 0 -> "0"
        kbps % 1_000 == 0 -> "${kbps / 1_000}M"
        else -> "${kbps}k"
    }
}
