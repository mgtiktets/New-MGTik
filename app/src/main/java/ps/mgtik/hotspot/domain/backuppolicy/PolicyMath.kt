package ps.mgtik.hotspot.domain.backuppolicy

import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId

/**
 * مواعيد السياسات: دوال نقية (بلا ساعة ولا IO). «الموعد» = لحظة بالميلي ثانية بتوقيت الجهاز.
 * لا مواعيد قبل [BackupPolicy.anchorMillis] (لا تعويض بأثر رجعي عند التفعيل أو تعديل التوقيت) ولا قبل بداية [PolicySchedule.startDate].
 * MANUAL لا مواعيد له أبداً.
 */
object PolicyMath {
    private const val SEARCH_DAYS = 400
    const val ONCE_GRACE_MS = 24L * 3_600_000

    /** معرّف قصير ثابت للسياسة يدخل في أسماء الملفات (يميّز ملفاتها عن ملفات غيرها عند الاحتفاظ). */
    fun shortId(id: String): String = id.filter { it.isLetterOrDigit() }.lowercase().removePrefix("p").take(6).padEnd(6, '0')

    /** بادئة كل ملف تنشئه السياسة؛ الاحتفاظ لا يحذف إلا ما يبدأ بها. */
    fun filePrefix(id: String): String = "bkp-${shortId(id)}-"

    /** مفتاح موعد ثابت: يمنع نسخة مكررة لنفس الموعد ويتيح استئناف نسخة مقطوعة. */
    fun slotKey(policyId: String, slot: Long): String = "pol-${shortId(policyId)}-${slot / 60_000L}"

    fun startDate(p: BackupPolicy): LocalDate? =
        if (p.schedule.startDate.isBlank()) null else try { LocalDate.parse(p.schedule.startDate) } catch (e: java.time.format.DateTimeParseException) { null }

    private fun h(p: BackupPolicy) = p.schedule.hour.coerceIn(0, 23)
    private fun m(p: BackupPolicy) = p.schedule.minute.coerceIn(0, 59)

    /** لحظة ONCE (تاريخ البداية + الوقت)؛ null إن لم يوجد تاريخ صالح. */
    fun onceMillis(p: BackupPolicy, zone: ZoneId): Long? = startDate(p)?.atTime(h(p), m(p))?.atZone(zone)?.toInstant()?.toEpochMilli()

    private fun floor(p: BackupPolicy, zone: ZoneId): Long =
        maxOf(startDate(p)?.atStartOfDay(zone)?.toInstant()?.toEpochMilli() ?: 0L, p.anchorMillis)

    /** أول موعد في INTERVAL: تاريخ البداية بوقته إن وُجد وإلا لحظة التفعيل. */
    private fun intervalFirst(p: BackupPolicy, zone: ZoneId): Long? = onceMillis(p, zone) ?: p.anchorMillis.takeIf { it > 0 }

    private fun dayMatches(p: BackupPolicy, d: LocalDate): Boolean = when (p.schedule.frequency) {
        PolicyFrequency.DAILY -> true
        PolicyFrequency.WEEKLY -> d.dayOfWeek.value in p.schedule.weekdays
        PolicyFrequency.MONTHLY -> d.dayOfMonth == minOf(p.schedule.dayOfMonth.coerceIn(1, 31), YearMonth.from(d).lengthOfMonth())
        else -> false
    }

    private fun at(p: BackupPolicy, d: LocalDate, zone: ZoneId): Long = d.atTime(h(p), m(p)).atZone(zone).toInstant().toEpochMilli()

    /** أحدث موعد ≤ [now] وضمن الحد الأدنى؛ null إن لم يحن أول موعد أو السياسة يدوية. */
    fun latestSlotAtOrBefore(p: BackupPolicy, now: Long, zone: ZoneId): Long? {
        if (!p.isScheduled) return null
        val floor = floor(p, zone)
        val slot: Long? = when (p.schedule.frequency) {
            PolicyFrequency.ONCE -> onceMillis(p, zone)?.takeIf { it <= now }
            PolicyFrequency.INTERVAL -> {
                val step = p.schedule.intervalMinutes.coerceAtLeast(1) * 60_000L
                val first = intervalFirst(p, zone) ?: return null
                if (now < first) null else first + ((now - first) / step) * step
            }
            else -> {
                var d = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
                var found: Long? = null
                var i = 0
                while (i++ < SEARCH_DAYS) {
                    if (dayMatches(p, d)) { val t = at(p, d, zone); if (t <= now) { found = t; break } }
                    d = d.minusDays(1)
                }
                found
            }
        }
        return slot?.takeIf { it >= floor }
    }

    /** أول موعد بعد [after] تماماً؛ null إن انتهت (ONCE) أو السياسة يدوية/غير صالحة. */
    fun nextSlotAfter(p: BackupPolicy, after: Long, zone: ZoneId): Long? {
        if (!p.isScheduled) return null
        val floor = floor(p, zone)
        val from = maxOf(after, floor - 1)
        return when (p.schedule.frequency) {
            PolicyFrequency.ONCE -> onceMillis(p, zone)?.takeIf { it > from }
            PolicyFrequency.INTERVAL -> {
                val step = p.schedule.intervalMinutes.coerceAtLeast(1) * 60_000L
                val first = intervalFirst(p, zone) ?: return null
                if (from < first) first else first + ((from - first) / step + 1) * step
            }
            else -> {
                var d = Instant.ofEpochMilli(from).atZone(zone).toLocalDate()
                var i = 0
                var res: Long? = null
                while (i++ < SEARCH_DAYS) {
                    if (dayMatches(p, d)) { val t = at(p, d, zone); if (t > from) { res = t; break } }
                    d = d.plusDays(1)
                }
                res
            }
        }
    }

    /** الموعد المستحق الآن: أحدث موعد فائت لم يُنجَز. */
    fun pendingSlot(p: BackupPolicy, now: Long, zone: ZoneId): Long? {
        if (!p.enabled) return null
        val latest = latestSlotAtOrBefore(p, now, zone) ?: return null
        return if (p.lastDoneSlot >= latest) null else latest
    }

    fun onceExpired(p: BackupPolicy, slot: Long, now: Long): Boolean = p.schedule.frequency == PolicyFrequency.ONCE && now - slot > ONCE_GRACE_MS

    /** عدد المواعيد الأقدم من [slot] التي تُجوِّزت بعد آخر منجز، بسقف 1000. */
    fun skippedBefore(p: BackupPolicy, slot: Long, zone: ZoneId): Int {
        var n = 0
        var cur = nextSlotAfter(p, maxOf(p.lastDoneSlot, 0L), zone)
        while (cur != null && cur < slot && n < 1000) { n++; cur = nextSlotAfter(p, cur, zone) }
        return n
    }

    /** الموعد القادم للعرض: المعلَّق إن وُجد وإلا التالي. null = معطّلة/يدوية/منتهية. */
    fun nextRun(p: BackupPolicy, now: Long, zone: ZoneId): Long? =
        if (!p.enabled || !p.isScheduled) null else pendingSlot(p, now, zone) ?: nextSlotAfter(p, now, zone)

    /** الفاصل المتوقع بين نسختين (للكشف عن التأخر)؛ null لليدوي والمرة الواحدة. */
    fun expectedIntervalMs(p: BackupPolicy): Long? = when (p.schedule.frequency) {
        PolicyFrequency.DAILY -> 86_400_000L
        PolicyFrequency.WEEKLY -> if (p.schedule.weekdays.size <= 1) 7 * 86_400_000L else 7 * 86_400_000L / p.schedule.weekdays.size.coerceAtLeast(1)
        PolicyFrequency.MONTHLY -> 31 * 86_400_000L
        PolicyFrequency.INTERVAL -> p.schedule.intervalMinutes.coerceAtLeast(1) * 60_000L
        else -> null
    }
}
