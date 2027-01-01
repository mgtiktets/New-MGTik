package ps.mgtik.hotspot.domain.cleanup.schedule

import ps.mgtik.hotspot.domain.cleanup.CleanupCompatibility
import ps.mgtik.hotspot.domain.cleanup.CleanupFilterEngine
import ps.mgtik.hotspot.domain.cleanup.CleanupTarget
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId

/**
 * مواعيد المجدولات: دوال نقية (بلا ساعة ولا IO). «الموعد» = لحظة بالميلي ثانية. لا مواعيد قبل بداية الجدولة
 * (startDate بداية اليوم) ولا قبل [CleanupSchedule.anchorMillis] (لا تعويض بأثر رجعي عند التفعيل أو التعديل).
 */
object CleanupScheduleMath {
    private const val SEARCH_DAYS = 400
    const val ONCE_GRACE_MS = 24L * 3_600_000

    fun slotKey(slot: Long): String = "s" + (slot / 60_000L)

    fun startDate(s: CleanupSchedule): LocalDate? = try { LocalDate.parse(s.startDate) } catch (e: java.time.format.DateTimeParseException) { null }

    private fun startMillis(s: CleanupSchedule, zone: ZoneId): Long? =
        startDate(s)?.atTime(s.hour.coerceIn(0, 23), s.minute.coerceIn(0, 59))?.atZone(zone)?.toInstant()?.toEpochMilli()

    private fun floor(s: CleanupSchedule, zone: ZoneId): Long? {
        val start = startDate(s)?.atStartOfDay(zone)?.toInstant()?.toEpochMilli() ?: return null
        return maxOf(start, s.anchorMillis)
    }

    private fun dayMatches(s: CleanupSchedule, d: LocalDate): Boolean = when (s.kind) {
        ScheduleKind.DAILY -> true
        ScheduleKind.WEEKLY -> d.dayOfWeek.value in s.weekdays
        ScheduleKind.MONTHLY -> d.dayOfMonth == minOf(s.dayOfMonth.coerceIn(1, 31), YearMonth.from(d).lengthOfMonth())
        else -> false
    }

    private fun at(s: CleanupSchedule, d: LocalDate, zone: ZoneId): Long =
        d.atTime(s.hour.coerceIn(0, 23), s.minute.coerceIn(0, 59)).atZone(zone).toInstant().toEpochMilli()

    /** أحدث موعد ≤ [now] وضمن الحد الأدنى؛ null إن لم يحن أول موعد أو الجدولة غير صالحة. */
    fun latestSlotAtOrBefore(s: CleanupSchedule, now: Long, zone: ZoneId): Long? {
        val floor = floor(s, zone) ?: return null
        val slot: Long? = when (s.kind) {
            ScheduleKind.ONCE -> startMillis(s, zone)?.takeIf { it <= now }
            ScheduleKind.INTERVAL -> {
                val step = s.intervalMinutes.coerceAtLeast(1) * 60_000L
                val first = startMillis(s, zone) ?: return null
                if (now < first) null else first + ((now - first) / step) * step
            }
            else -> {
                var d = java.time.Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
                var found: Long? = null
                var i = 0
                while (i++ < SEARCH_DAYS) {
                    if (dayMatches(s, d)) { val t = at(s, d, zone); if (t <= now) { found = t; break } }
                    d = d.minusDays(1)
                }
                found
            }
        }
        return slot?.takeIf { it >= floor }
    }

    /** أول موعد بعد [after] تماماً؛ null إن انتهت الجدولة (مرة واحدة) أو غير صالحة. */
    fun nextSlotAfter(s: CleanupSchedule, after: Long, zone: ZoneId): Long? {
        val floor = floor(s, zone) ?: return null
        val from = maxOf(after, floor - 1)
        return when (s.kind) {
            ScheduleKind.ONCE -> startMillis(s, zone)?.takeIf { it > from }
            ScheduleKind.INTERVAL -> {
                val step = s.intervalMinutes.coerceAtLeast(1) * 60_000L
                val first = startMillis(s, zone) ?: return null
                if (from < first) first else first + ((from - first) / step + 1) * step
            }
            else -> {
                var d = java.time.Instant.ofEpochMilli(from).atZone(zone).toLocalDate()
                var i = 0
                var res: Long? = null
                while (i++ < SEARCH_DAYS) {
                    if (dayMatches(s, d)) { val t = at(s, d, zone); if (t > from) { res = t; break } }
                    d = d.plusDays(1)
                }
                res
            }
        }
    }

    /** الموعد المستحق الآن: أحدث موعد فائت لم يُنجَز. ONCE يسقط بعد مهلة [ONCE_GRACE_MS] (يُسجَّل فائتاً). */
    fun pendingSlot(s: CleanupSchedule, now: Long, zone: ZoneId): Long? {
        if (!s.enabled) return null
        val latest = latestSlotAtOrBefore(s, now, zone) ?: return null
        return if (s.lastDoneSlot >= latest) null else latest
    }

    fun onceExpired(s: CleanupSchedule, slot: Long, now: Long): Boolean = s.kind == ScheduleKind.ONCE && now - slot > ONCE_GRACE_MS

    /** عدد المواعيد الأقدم من [slot] التي تُجوِّزت (بعد آخر منجز)، بسقف 1000. */
    fun skippedBefore(s: CleanupSchedule, slot: Long, zone: ZoneId): Int {
        var n = 0
        var cur = nextSlotAfter(s, maxOf(s.lastDoneSlot, 0L), zone)
        while (cur != null && cur < slot && n < 1000) { n++; cur = nextSlotAfter(s, cur, zone) }
        return n
    }

    /** الموعد القادم للعرض: المعلَّق إن وُجد وإلا التالي. null = معطّل/منتهٍ. */
    fun nextRun(s: CleanupSchedule, now: Long, zone: ZoneId): Long? =
        if (!s.enabled) null else pendingSlot(s, now, zone) ?: nextSlotAfter(s, now, zone)

    fun validate(s: CleanupSchedule, now: Long, zone: ZoneId): List<ScheduleIssue> {
        val out = mutableListOf<ScheduleIssue>()
        if (s.name.isBlank()) out += ScheduleIssue.NAME_EMPTY
        if (s.target !in s.scope.schedulableTargets) out += ScheduleIssue.TARGET_NOT_FOR_SCOPE
        else if (s.target != CleanupTarget.ROUTER_LOGS && CleanupFilterEngine.validate(s.target, s.filter).isNotEmpty()) out += ScheduleIssue.FILTER_INVALID
        if (s.target == CleanupTarget.ROUTER_LOGS && !CleanupCompatibility.SCHEDULED_LOG_CLEAR_ENABLED) out += ScheduleIssue.LOG_SCHEDULE_DISABLED
        if (s.hour !in 0..23 || s.minute !in 0..59) out += ScheduleIssue.TIME_INVALID
        if (startDate(s) == null) out += ScheduleIssue.START_DATE_INVALID
        when (s.kind) {
            ScheduleKind.WEEKLY -> if (s.weekdays.isEmpty() || s.weekdays.any { it !in 1..7 }) out += ScheduleIssue.WEEKDAYS_EMPTY
            ScheduleKind.MONTHLY -> if (s.dayOfMonth !in 1..31) out += ScheduleIssue.DAY_OF_MONTH_INVALID
            ScheduleKind.INTERVAL -> if (s.intervalMinutes !in 15..(60L * 24 * 90)) out += ScheduleIssue.INTERVAL_INVALID
            ScheduleKind.ONCE -> if (out.none { it == ScheduleIssue.START_DATE_INVALID || it == ScheduleIssue.TIME_INVALID } && (startMillis(s, zone) ?: 0L) <= now && s.lastDoneSlot == 0L) out += ScheduleIssue.ONCE_IN_PAST
            ScheduleKind.DAILY -> Unit
        }
        if (s.maxItems !in 1..100_000 || s.minEntries !in 1..100_000) out += ScheduleIssue.LIMIT_INVALID
        return out
    }
}
