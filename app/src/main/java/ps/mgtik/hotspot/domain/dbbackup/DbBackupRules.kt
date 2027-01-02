package ps.mgtik.hotspot.domain.dbbackup

import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime

/** حساب مواعيد النسخ المجدول. دوال نقية (بلا ساعة ولا IO) لتُختبر بدقة. */
object ScheduleMath {
    fun slotKey(slotMillis: Long): String = "s" + (slotMillis / 60_000L)

    private fun at(date: java.time.LocalDate, s: BackupSettings, zone: ZoneId): ZonedDateTime =
        date.atTime(s.hour, s.minute).atZone(zone)

    /** أحدث موعد ≤ [nowMillis] (أو null: الجدولة معطلة/لم يحن أول موعد). لا مواعيد قبل [BackupSettings.anchorMillis]. */
    fun latestSlotAtOrBefore(s: BackupSettings, nowMillis: Long, zone: ZoneId): Long? {
        if (!s.autoEnabled) return null
        val now = Instant.ofEpochMilli(nowMillis).atZone(zone)
        val slot: Long = when (s.frequency) {
            Frequency.DAILY -> {
                var c = at(now.toLocalDate(), s, zone)
                if (c.isAfter(now)) c = at(now.toLocalDate().minusDays(1), s, zone)
                c.toInstant().toEpochMilli()
            }
            Frequency.WEEKLY -> {
                var d = now.toLocalDate()
                while (d.dayOfWeek.value != s.weekday) d = d.minusDays(1)
                var c = at(d, s, zone)
                if (c.isAfter(now)) c = at(d.minusWeeks(1), s, zone)
                c.toInstant().toEpochMilli()
            }
            Frequency.CUSTOM -> {
                val step = s.customIntervalHours * 3_600_000L
                if (s.anchorMillis <= 0 || nowMillis < s.anchorMillis) return null
                s.anchorMillis + ((nowMillis - s.anchorMillis) / step) * step
            }
        }
        return slot.takeIf { it >= s.anchorMillis }
    }

    /** أول موعد بعد [afterMillis] تماماً (للجدولة التالية)؛ null إن كانت الجدولة معطلة. */
    fun nextSlotAfter(s: BackupSettings, afterMillis: Long, zone: ZoneId): Long? {
        if (!s.autoEnabled) return null
        val after = Instant.ofEpochMilli(afterMillis).atZone(zone)
        return when (s.frequency) {
            Frequency.DAILY -> {
                var c = at(after.toLocalDate(), s, zone)
                while (!c.isAfter(after)) c = at(c.toLocalDate().plusDays(1), s, zone)
                c.toInstant().toEpochMilli()
            }
            Frequency.WEEKLY -> {
                var d = after.toLocalDate()
                var c = at(d, s, zone)
                while (d.dayOfWeek.value != s.weekday || !c.isAfter(after)) { d = d.plusDays(1); c = at(d, s, zone) }
                c.toInstant().toEpochMilli()
            }
            Frequency.CUSTOM -> {
                val step = s.customIntervalHours * 3_600_000L
                val anchor = if (s.anchorMillis > 0) s.anchorMillis else afterMillis
                if (afterMillis < anchor) anchor else anchor + ((afterMillis - anchor) / step + 1) * step
            }
        }
    }

    /** الموعد المستحق الآن: أحدث موعد فائت لم يُنفَّذ بعد، أو null. [lastDoneSlot] = آخر موعد أُنجز أو تُجوِّز. */
    fun pendingSlot(s: BackupSettings, lastDoneSlot: Long?, nowMillis: Long, zone: ZoneId): Long? {
        val latest = latestSlotAtOrBefore(s, nowMillis, zone) ?: return null
        return if (lastDoneSlot != null && lastDoneSlot >= latest) null else latest
    }

    /** عدد المواعيد التي فاتت بين [fromExclusive] و[toInclusive] (للتسجيل)، بسقف 1000. */
    fun countSlots(s: BackupSettings, fromExclusive: Long, toInclusive: Long, zone: ZoneId): Int {
        var n = 0
        var cur = nextSlotAfter(s, fromExclusive, zone)
        while (cur != null && cur <= toInclusive && n < 1000) { n++; cur = nextSlotAfter(s, cur, zone) }
        return n
    }
}

object BackupNaming {
    const val MAX_LEN = 48
    private val bad = Regex("[^A-Za-z0-9._-]+")

    fun sanitize(raw: String): String = raw.replace(bad, "-").trim('-', '.', '_').take(MAX_LEN).trim('-', '.', '_').ifEmpty { "um-backup" }

    /** نقاط عنوان الراوتر تُستبدل بشرطة: لا نترك نقاطاً في اسم ملف يُلحق به الراوتر امتداد .umb بنفسه. */
    fun build(pattern: String, host: String, type: BackupType, at: ZonedDateTime): String {
        val d = "%04d%02d%02d".format(java.util.Locale.US, at.year, at.monthValue, at.dayOfMonth)
        val t = "%02d%02d%02d".format(java.util.Locale.US, at.hour, at.minute, at.second)
        val raw = pattern.replace("{host}", host.replace('.', '-')).replace("{date}", d).replace("{time}", t).replace("{type}", type.name.lowercase())
        return sanitize(raw)
    }

    /** اسم لا يطابق (بلا حساسية أحرف) أي اسم في [taken]؛ لا كتابة فوق نسخة قائمة أبداً. */
    fun unique(base: String, taken: Collection<String>): String {
        val lower = taken.mapTo(HashSet()) { it.lowercase() }
        var n = base
        var i = 2
        while (n.lowercase() in lower) { n = base.take(MAX_LEN - 5).trimEnd('-') + "-" + i; i++ }
        return n
    }
}

object RetentionRules {
    data class Victim(val id: String, val reason: String)

    private const val FAILED_TTL_MS = 7L * 24 * 3_600_000

    /**
     * يختار ما يُحذف تلقائياً. ضمانات: (1) أحدث نسخة READY لا تُحذف أبداً حتى لو تجاوزت السياسة، (2) نسخ UPLOADED لا تُحذف
     * تلقائياً (رفعها المستخدم يدوياً)، (3) RUNNING لا تُمسّ، (4) الأقدم يُحذف أولاً.
     */
    fun select(records: List<BackupRecord>, s: BackupSettings, nowMillis: Long): List<Victim> {
        if (!s.autoCleanup) return emptyList()
        val ready = records.filter { it.status == BackupStatus.READY }.sortedByDescending { it.createdAtMillis }
        val protectedId = ready.firstOrNull()?.id
        val out = LinkedHashMap<String, Victim>()
        records.filter { it.status == BackupStatus.FAILED && nowMillis - it.createdAtMillis > FAILED_TTL_MS }
            .forEach { out[it.id] = Victim(it.id, "failed-expired") }
        val eligible = ready.filter { it.type != BackupType.UPLOADED }
        eligible.drop(s.retentionCount).filter { it.id != protectedId }.forEach { out[it.id] = Victim(it.id, "retention-count") }
        val cap = s.maxStorageMb * 1024L * 1024L
        var used = ready.filter { it.id !in out }.sumOf { it.sizeBytes }
        for (r in eligible.reversed()) {                       // الأقدم أولاً
            if (used <= cap) break
            if (r.id == protectedId || r.id in out) continue
            out[r.id] = Victim(r.id, "max-storage"); used -= r.sizeBytes
        }
        return out.values.toList()
    }
}

sealed interface RestoreCheck {
    data class Ok(val warnings: List<String> = emptyList()) : RestoreCheck
    data class Blocked(val code: String, val reason: String) : RestoreCheck
}

object CompatRules {
    /** فحص قبل أي كتابة على الراوتر: نسخة تالفة/غير جاهزة/من جيل مختلف/بلا قدرة تحميل لا تُنفَّذ. */
    fun checkRestore(r: BackupRecord, probe: RouterProbe): RestoreCheck {
        if (r.status != BackupStatus.READY) return RestoreCheck.Blocked(DbErr.NOT_FOUND, "backup not ready")
        if (r.integrity == IntegrityState.CORRUPT) return RestoreCheck.Blocked(DbErr.CORRUPT, "backup is corrupt")
        if (!probe.caps.canLoad) return RestoreCheck.Blocked(DbErr.UNSUPPORTED, "router does not support database load")
        val g = r.generation
        if (g != null && g != probe.generation)
            return RestoreCheck.Blocked(DbErr.INCOMPATIBLE, "backup is ${g.name} but router runs ${probe.generation.name}; formats are not interchangeable")
        val warn = ArrayList<String>()
        if (g == null) warn += "generation-unknown"
        if (r.routerOsVersion.isNotBlank() && probe.routerOsVersion.isNotBlank() && r.routerOsVersion != probe.routerOsVersion) warn += "routeros-version-differs"
        val free = probe.info.freeDiskBytes
        if (free != null && free < r.sizeBytes * 2) return RestoreCheck.Blocked(DbErr.NO_SPACE_ROUTER, "router free space ($free) < 2x backup size")
        return RestoreCheck.Ok(warn)
    }
}
