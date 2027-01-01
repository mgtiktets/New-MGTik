package ps.mgtik.hotspot.domain.support

import java.net.URLEncoder

/**
 * إجراءات التواصل المشتقة من رقم الهاتف (دوال نقية بلا Android).
 * الرقم يأتي بعد [PhoneNormalizer] (صيغة دولية «+<رمز الدولة><الرقم>») فلا يُخمَّن رقم غير موثوق: غير الصالح ⇒ null ⇒ لا زر.
 */
object SupportContactActions {

    /** أرقام واتساب الدولية بلا «+» (الصيغة التي يطلبها wa.me)، أو null إن لم يكن الرقم موثوقاً. */
    fun whatsappDigits(normalizedPhone: String?): String? =
        normalizedPhone?.removePrefix("+")?.takeIf { it.length in 9..15 && it.all(Char::isDigit) }

    /**
     * رابط محادثة واتساب؛ [prefill] نص اختياري يُملأ في حقل الكتابة (لا يُرسل تلقائياً).
     * المسافات تُرمَّز %20 لا «+» لأن واتساب يقرأ «+» حرفياً.
     */
    fun whatsappUrl(normalizedPhone: String?, prefill: String? = null): String? {
        val digits = whatsappDigits(normalizedPhone) ?: return null
        val text = prefill?.trim()?.takeIf { it.isNotEmpty() } ?: return "https://wa.me/$digits"
        return "https://wa.me/$digits?text=" + URLEncoder.encode(text, "UTF-8").replace("+", "%20")
    }
}
