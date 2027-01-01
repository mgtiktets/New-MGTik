package ps.mgtik.hotspot.ui.util

import java.time.DateTimeException
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.DecimalStyle
import java.util.Locale

/**
 * عرض الأوقات للمستخدم بنظام 12 ساعة (ص/م أو AM/PM حسب لغة التطبيق) وبأرقام لاتينية دائماً.
 * المخزَّن والمُرسَل للراوتر والسحابة يبقى ISO/UTC كما هو؛ هذا الملف للعرض فقط.
 * المنسّقات تُنشأ لكل (لغة، منطقة زمنية) وتُعاد إنشاؤها إن تغيّرت أي منهما أثناء عمل التطبيق.
 */
private class DisplayFormats(val locale: Locale, val zone: ZoneId) {
    private fun make(pattern: String): DateTimeFormatter =
        DateTimeFormatter.ofPattern(pattern, locale).withDecimalStyle(DecimalStyle.STANDARD).withZone(zone)

    val dateTime: DateTimeFormatter = make("yyyy-MM-dd hh:mm a")
    val timeOfDay: DateTimeFormatter = make("hh:mm:ss a")
}

@Volatile private var cachedFormats: DisplayFormats? = null

private fun formats(): DisplayFormats {
    val locale = Locale.getDefault()
    val zone = ZoneId.systemDefault()
    val cached = cachedFormats
    if (cached != null && cached.locale == locale && cached.zone == zone) return cached
    return DisplayFormats(locale, zone).also { cachedFormats = it }
}

/** تاريخ ووقت من millis: «2026-11-25 09:05 م». */
fun formatDateTime12(epochMillis: Long): String = formats().dateTime.format(Instant.ofEpochMilli(epochMillis))

/** تاريخ ووقت من ثوانٍ epoch (أوقات سجلات الراوتر المحوَّلة). */
fun formatDateTime12FromSeconds(epochSeconds: Long): String = formats().dateTime.format(Instant.ofEpochSecond(epochSeconds))

/** وقت اليوم مع الثواني من millis: «09:05:07 م». */
fun formatTimeOfDay12(epochMillis: Long): String = formats().timeOfDay.format(Instant.ofEpochMilli(epochMillis))

/**
 * يعرض تاريخاً نصياً مخزَّناً بصيغة ISO-8601 (UTC) بتوقيت الجهاز ونظام 12 ساعة بدل النص الخام "2026-11-02T06:18:00.000Z".
 * قيمة فارغة أو غير مقروءة تُعاد كما هي (لا نخمّن تاريخاً).
 */
fun formatIsoDateTime(iso: String): String {
    if (iso.isBlank()) return iso
    return try {
        formats().dateTime.format(Instant.parse(iso))
    } catch (e: DateTimeException) {
        // تشمل DateTimeParseException، وتشمل تواريخ تُحلَّل لكن لا تُنسَّق (سنة خارج المدى): نصوص التذاكر يكتبها الزائر
        iso
    }
}
