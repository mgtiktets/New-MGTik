package ps.mgtik.hotspot.domain.usecase

/**
 * محور وقت الراوتر: أوقات User Manager نصوص بتوقيت الراوتر المحلي بلا منطقة (تُقرأ كأنها UTC على «محور الراوتر»).
 * لتحويلها إلى لحظة حقيقية نستنتج إزاحة منطقة الراوتر من فرق ساعته عن ساعة الجهاز مقرَّباً لأقرب ربع ساعة
 * (يمتص انحرافاً بسيطاً بين الساعتين، ويلتقط المناطق ذات الإزاحات الجزئية). لا قراءة لإعداد منطقة من الراوتر.
 * حدّ معروف: ساعة راوتر منحرفة أكثر من ~7 دقائق عن ساعة الجهاز تُنتج إزاحة خاطئة بمضاعفات ربع الساعة.
 */
class RouterTimeAxis private constructor(val offsetSeconds: Long) {

    /** ثوانٍ على محور الراوتر ← ثوانٍ حقيقية (epoch UTC). */
    fun toEpoch(routerSeconds: Long): Long = routerSeconds - offsetSeconds

    companion object {
        private const val QUARTER_HOUR = 900L

        /** null إن لم تُقرأ ساعة الراوتر: لا نخمّن إزاحة. */
        fun of(routerNowSeconds: Long?, nowEpochSeconds: Long): RouterTimeAxis? {
            if (routerNowSeconds == null) return null
            val raw = (routerNowSeconds - nowEpochSeconds).toDouble() / QUARTER_HOUR
            return RouterTimeAxis(Math.round(raw) * QUARTER_HOUR)
        }
    }
}
