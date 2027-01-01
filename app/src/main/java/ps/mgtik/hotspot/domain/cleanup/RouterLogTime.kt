package ps.mgtik.hotspot.domain.cleanup

import java.time.DateTimeException
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneOffset

/** صف من `/log` كما يعيده الراوتر. */
data class RouterLogRow(val id: String, val timeRaw: String, val topics: String, val message: String)

/**
 * يحوّل حقل time في `/log` إلى ثوانٍ على محور ساعة الراوتر (كأنها UTC، كباقي وحدة التنظيف) دون افتراض سنة غير موجودة.
 * الصيغ المعروفة: `2026-12-05 10:30:15` أو `dec/05/2026 10:30:15` (تاريخ كامل) · `dec/05 10:30:15` (بلا سنة) · `10:30:15` (اليوم).
 * ما لا يُفهم يرجع null فيبقى الشرط الزمني غير متحقق لذلك السطر (لا حذف على تخمين).
 * بلا سنة: السنة = سنة الراوتر الآن، وإن جاء التاريخ بعد «الآن» بأكثر من يوم فهو من السنة السابقة. وقت فقط = اليوم، أو أمس إن كان بعد «الآن».
 */
object RouterLogTime {
    private val months = listOf("jan", "feb", "mar", "apr", "may", "jun", "jul", "aug", "sep", "oct", "nov", "dec")
    private val iso = Regex("""^(\d{4})-(\d{2})-(\d{2})[ T](\d{2}):(\d{2}):(\d{2})$""")
    private val ros = Regex("""^([A-Za-z]{3})/(\d{1,2})/(\d{4})\s+(\d{2}):(\d{2}):(\d{2})$""")
    private val rosNoYear = Regex("""^([A-Za-z]{3})/(\d{1,2})\s+(\d{2}):(\d{2}):(\d{2})$""")
    private val timeOnly = Regex("""^(\d{2}):(\d{2}):(\d{2})$""")
    private const val DAY = 86_400L

    fun resolve(raw: String, nowSeconds: Long?): Long? {
        val s = raw.trim()
        if (s.isEmpty()) return null
        return try {
            iso.find(s)?.let { m ->
                val g = m.groupValues.drop(1).map { it.toInt() }
                return ofDate(g[0], g[1], g[2], g[3], g[4], g[5])
            }
            ros.find(s)?.let { m ->
                val mo = months.indexOf(m.groupValues[1].lowercase()) + 1
                if (mo == 0) return null
                val g = listOf(2, 3, 4, 5, 6).map { m.groupValues[it].toInt() }
                return ofDate(g[1], mo, g[0], g[2], g[3], g[4])
            }
            val now = nowSeconds ?: return null
            val nowDate = LocalDateTime.ofEpochSecond(now, 0, ZoneOffset.UTC).toLocalDate()
            rosNoYear.find(s)?.let { m ->
                val mo = months.indexOf(m.groupValues[1].lowercase()) + 1
                if (mo == 0) return null
                val d = m.groupValues[2].toInt(); val h = m.groupValues[3].toInt(); val mi = m.groupValues[4].toInt(); val se = m.groupValues[5].toInt()
                val thisYear = ofDate(nowDate.year, mo, d, h, mi, se)
                return if (thisYear > now + DAY) ofDate(nowDate.year - 1, mo, d, h, mi, se) else thisYear
            }
            timeOnly.find(s)?.let { m ->
                val h = m.groupValues[1].toInt(); val mi = m.groupValues[2].toInt(); val se = m.groupValues[3].toInt()
                val today = nowDate.atTime(h, mi, se).toEpochSecond(ZoneOffset.UTC)
                return if (today > now + 60) today - DAY else today
            }
            null
        } catch (e: DateTimeException) {
            null
        }
    }

    private fun ofDate(y: Int, mo: Int, d: Int, h: Int, mi: Int, se: Int): Long = LocalDate.of(y, mo, d).atTime(h, mi, se).toEpochSecond(ZoneOffset.UTC)

    /** أعلى مستوى حاضر في الوسوم (critical > error > warning > info > debug)؛ null إن لم يحمل السطر وسم مستوى. */
    fun levelOf(topics: String): String? {
        val set = topics.split(',').map { it.trim().lowercase() }.toSet()
        return when {
            "critical" in set -> "CRITICAL"
            "error" in set -> "ERROR"
            "warning" in set -> "WARNING"
            "info" in set -> "INFO"
            "debug" in set -> "DEBUG"
            else -> null
        }
    }
}
