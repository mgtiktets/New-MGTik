package ps.mgtik.hotspot.domain.support

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/** توقيت ISO ثابت الصيغة (نفس toISOString في المتصفح) كي يتساوى الترتيب النصي بين صفحة الهوتسبوت والتطبيق. */
object SupportTime {
    private const val PATTERN = "yyyy-MM-dd'T'HH:mm:ss.SSS'Z'"

    fun nowIso(): String = iso(System.currentTimeMillis())

    fun iso(epochMillis: Long): String =
        SimpleDateFormat(PATTERN, Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }.format(Date(epochMillis))

    /** يفكّ نص ISO بالصيغة الثابتة إلى ميلي ثانية؛ null إن كان فارغاً أو غير صالح. */
    fun parseMillis(iso: String?): Long? {
        if (iso.isNullOrBlank()) return null
        return runCatching {
            SimpleDateFormat(PATTERN, Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC"); isLenient = false }.parse(iso)?.time
        }.getOrNull()
    }

    /** بداية نافذة «آخر N يوماً» كنص ISO، أو null للكل. */
    fun sinceIso(days: Int?, nowMillis: Long = System.currentTimeMillis()): String? =
        days?.let { iso(nowMillis - it * 24L * 60 * 60 * 1000) }
}
