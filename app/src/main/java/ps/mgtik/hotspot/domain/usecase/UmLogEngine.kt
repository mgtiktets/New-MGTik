package ps.mgtik.hotspot.domain.usecase

import ps.mgtik.hotspot.domain.model.LogCategory
import ps.mgtik.hotspot.domain.model.LogEventKind
import ps.mgtik.hotspot.domain.model.UmLogBatch
import ps.mgtik.hotspot.domain.model.UmLogEntry
import ps.mgtik.hotspot.domain.model.UmLogRaw
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset

/**
 * محرك تصنيف سجلات User Manager. دوال نقية تُختبر مباشرة.
 * القواعد مبنية على صيغ User Manager الموثّقة (نوع السجل: auth ok / auth fail / acct ok / acct fail) وعلى كلمات الرسائل الشائعة؛
 * رسالة لا تطابق أي قاعدة تبقى UNCLASSIFIED. لم تُجرَّب نصوص رسائل v7 على راوتر حقيقي: القواعد في مكان واحد لتعديلها بسهولة.
 */
object UmLogClassifier {

    private val REJECT = Regex("reject")
    private val AUTH_FAIL = Regex(
        "(auth\\w*|login|log in|logon|sign.?in)\\W+(fail|denied|error|unsuccess)|auth.*fail|" +
            "invalid (user|password|credential)|wrong password|bad password|bad credential|unknown user|no such user|" +
            "user not found|not authorized|unauthorized|access denied"
    )
    private val AUTH_OK = Regex("access-accept|auth ok|authenticated|authorized|login (ok|success)|logged in|logon ok|successful(ly)? (login|auth)")
    private val TIME_EXH = Regex("(uptime|time|session)[ -]?limit|limit[ -]?uptime")
    private val DATA_EXH = Regex("(transfer|traffic|data|bytes|quota)[ -]?limit|limit[ -]?bytes|quota (exceed|exhaust|reach)|out of (data|quota)|(download|upload)[ -]?limit")
    private val PKG_EXPIRED = Regex("expire|validity (ended|over)|no (active )?profile|profile ended")
    private val PKG_STARTED = Regex("(profile|package|plan)[^\\n]*(start|activat|assign)|first (auth|login)|started using")
    private val SESSION_END = Regex("acc(t|ounting)[ -]?stop|session (stop|end|clos|terminat)|stopped|closed|terminated|logout|logged out|log out")
    private val SESSION_DROP = Regex("disconnect|lost carrier|connection lost|idle[ -]?timeout|dropped|kicked")
    private val SESSION_START = Regex("acc(t|ounting)[ -]?start|session (start|open|begin)|started|logged on|new session")
    private val ERROR = Regex("error|critical|fatal|exception|fail|cannot|can't|unable|timeout|timed out|refused")
    private val SESSION_INFO = Regex("interim|session|accounting|acct")
    private val ACCOUNT_STATUS = Regex("(user|account|customer)[^\\n]*(disabled|enabled|suspend|block|lock)|(disabled|enabled|suspended|blocked)[^\\n]*(user|account)")
    private val ACCOUNT_EVENT = Regex("account|(user|customer)\\S* (added|created|removed|deleted|changed|modified|updated)|(added|created|removed|deleted|changed|modified|updated) (user|account)")
    private val USER_EVENT = Regex("\\buser\\b|username")

    fun classify(typeRaw: String?, message: String, topics: String? = null): LogEventKind {
        val type = typeRaw?.trim()?.lowercase().orEmpty()
        val msg = message.lowercase()
        val tp = topics?.lowercase().orEmpty()

        // نوع User Manager الصريح أولاً
        when (type) {
            "auth ok" -> return LogEventKind.AUTH_SUCCESS
            "auth fail" -> return if (REJECT.containsMatchIn(msg)) LogEventKind.AUTH_REJECTED else LogEventKind.AUTH_FAILURE
            "acct fail" -> return LogEventKind.UM_ERROR
            "acct ok" -> return when {
                SESSION_END.containsMatchIn(msg) -> LogEventKind.SESSION_END
                SESSION_START.containsMatchIn(msg) -> LogEventKind.SESSION_START
                else -> LogEventKind.SESSION_INFO
            }
        }

        val t = "$type $msg".trim()
        return when {
            REJECT.containsMatchIn(t) -> LogEventKind.AUTH_REJECTED
            AUTH_FAIL.containsMatchIn(t) -> LogEventKind.AUTH_FAILURE
            AUTH_OK.containsMatchIn(t) -> LogEventKind.AUTH_SUCCESS
            TIME_EXH.containsMatchIn(t) -> LogEventKind.TIME_EXHAUSTED
            DATA_EXH.containsMatchIn(t) -> LogEventKind.DATA_EXHAUSTED
            PKG_EXPIRED.containsMatchIn(t) -> LogEventKind.PACKAGE_EXPIRED
            PKG_STARTED.containsMatchIn(t) -> LogEventKind.PACKAGE_STARTED
            SESSION_END.containsMatchIn(t) -> LogEventKind.SESSION_END
            SESSION_DROP.containsMatchIn(t) -> LogEventKind.SESSION_DROPPED
            SESSION_START.containsMatchIn(t) -> LogEventKind.SESSION_START
            ERROR.containsMatchIn(t) || tp.contains("error") || tp.contains("critical") ->
                if (tp.contains("system") || tp.contains("critical")) LogEventKind.SYSTEM_ERROR else LogEventKind.UM_ERROR
            SESSION_INFO.containsMatchIn(t) -> LogEventKind.SESSION_INFO
            ACCOUNT_STATUS.containsMatchIn(t) -> LogEventKind.ACCOUNT_STATUS_CHANGE
            ACCOUNT_EVENT.containsMatchIn(t) -> LogEventKind.ACCOUNT_EVENT
            USER_EVENT.containsMatchIn(t) -> LogEventKind.USER_EVENT
            else -> LogEventKind.UNCLASSIFIED
        }
    }
}

/** تحويل الصفوف الخام إلى [UmLogEntry]: الحقول المتاحة فقط، وما لا يوفره المصدر يبقى null. */
object UmLogParser {
    const val MAX_ENTRIES = 2_000

    // أسماء الحقول المحتملة حسب الجيل (أول قيمة غير فارغة)
    private val USER_KEYS = listOf("user", "username", "user-name", "user-orig")
    private val TYPE_KEYS = listOf("type", "log-type", "status")
    private val MESSAGE_KEYS = listOf("message", "description", "text", "msg")
    private val ADDRESS_KEYS = listOf("user-ip", "user-address", "ip-address", "ip", "caller-ip")
    private val SESSION_KEYS = listOf("acct-session-id", "session-id")
    private val CALLING_KEYS = listOf("calling-station-id", "caller-id", "mac-address")
    private val NAS_KEYS = listOf("nas-ip-address", "nas-identifier", "nas-port-id", "nas-port-type", "nas-port", "host-ip", "nas-address")

    private val MESSAGE_USER = Regex("\\buser(?:name)?\\s*(?:[:=]\\s*|\\s+['\"])['\"]?([^\\s,'\";]+)", RegexOption.IGNORE_CASE)
    private val MESSAGE_MAC = Regex("\\b([0-9A-Fa-f]{2}(?:[:-][0-9A-Fa-f]{2}){5})\\b")

    fun parse(raw: UmLogRaw, nowEpochSeconds: Long, readAtMillis: Long, maxEntries: Int = MAX_ENTRIES): UmLogBatch {
        val axis = RouterTimeAxis.of(raw.routerNowSeconds, nowEpochSeconds)
        val parsed = raw.rows.mapIndexed { i, row -> entryOf(i, row, raw, axis) }
        // الأحدث أولاً: بالوقت الحقيقي إن عُرف، وإلا عكس ترتيب الراوتر (تسلسلي زمنياً)
        val ordered = if (axis != null && parsed.any { it.epochSeconds != null })
            parsed.sortedWith(compareByDescending<UmLogEntry> { it.epochSeconds ?: Long.MIN_VALUE })
        else parsed.asReversed()
        return UmLogBatch(
            entries = ordered.take(maxEntries),
            source = raw.source,
            totalRead = parsed.size,
            truncated = parsed.size > maxEntries,
            timesResolved = axis != null,
            readAtMillis = readAtMillis
        )
    }

    private fun entryOf(index: Int, row: Map<String, String>, raw: UmLogRaw, axis: RouterTimeAxis?): UmLogEntry {
        fun first(keys: List<String>) = keys.firstNotNullOfOrNull { k -> row[k]?.trim()?.takeIf { it.isNotEmpty() } }
        val message = first(MESSAGE_KEYS).orEmpty()
        val typeRaw = first(TYPE_KEYS)
        val topics = row["topics"]?.trim()?.takeIf { it.isNotEmpty() }
        val timeRaw = row["time"]?.trim()?.takeIf { it.isNotEmpty() }
        val local = parseLogTime(timeRaw, raw.routerNowSeconds)
        return UmLogEntry(
            id = row[".id"]?.takeIf { it.isNotBlank() } ?: "row-$index",
            timeRaw = timeRaw,
            epochSeconds = if (local != null && axis != null) axis.toEpoch(local) else null,
            username = first(USER_KEYS) ?: MESSAGE_USER.find(message)?.groupValues?.get(1),
            kind = UmLogClassifier.classify(typeRaw, message, topics),
            message = message,
            typeRaw = typeRaw,
            topics = topics,
            userAddress = first(ADDRESS_KEYS),
            sessionId = first(SESSION_KEYS),
            callingStationId = first(CALLING_KEYS) ?: MESSAGE_MAC.find(message)?.groupValues?.get(1),
            nas = NAS_KEYS.mapNotNull { k -> row[k]?.trim()?.takeIf { it.isNotEmpty() }?.let { k to it } }.toMap()
        )
    }

    private val MONTHS = listOf("jan", "feb", "mar", "apr", "may", "jun", "jul", "aug", "sep", "oct", "nov", "dec")
    private val ISO = Regex("^(\\d{4})-(\\d{2})-(\\d{2})[ T](\\d{2}):(\\d{2}):(\\d{2})")
    private val ROS_FULL = Regex("^([A-Za-z]{3})/(\\d{1,2})/(\\d{4})[ T](\\d{2}):(\\d{2}):(\\d{2})")
    private val ROS_NO_YEAR = Regex("^([A-Za-z]{3})/(\\d{1,2})[ T](\\d{2}):(\\d{2}):(\\d{2})$")
    private val TIME_ONLY = Regex("^(\\d{2}):(\\d{2}):(\\d{2})$")

    /**
     * وقت سجل RouterOS على محور الراوتر. صيغ السجل: كاملة (nov/24/2026 12:00:00 أو ISO)، أو بلا سنة (nov/24 12:00:00) لسجلات السنة الجارية،
     * أو ساعة فقط (12:00:00) لسجلات اليوم؛ الأخيرتان تُكملان من ساعة الراوتر [routerNowSeconds] (null ⇒ غير قابلة للتحويل).
     */
    fun parseLogTime(raw: String?, routerNowSeconds: Long?): Long? {
        val s = raw?.trim().orEmpty()
        if (s.isEmpty()) return null
        return try {
            ISO.find(s)?.let { m -> m.groupValues.drop(1).map { it.toInt() }.let { p -> epoch(p[0], p[1], p[2], p[3], p[4], p[5]) } }
                ?: ROS_FULL.find(s)?.let { m ->
                    val mo = MONTHS.indexOf(m.groupValues[1].lowercase()).takeIf { it >= 0 }?.plus(1) ?: return null
                    epoch(m.groupValues[3].toInt(), mo, m.groupValues[2].toInt(), m.groupValues[4].toInt(), m.groupValues[5].toInt(), m.groupValues[6].toInt())
                }
                ?: ROS_NO_YEAR.find(s)?.let { m ->
                    val now = routerNowSeconds ?: return null
                    val mo = MONTHS.indexOf(m.groupValues[1].lowercase()).takeIf { it >= 0 }?.plus(1) ?: return null
                    val year = LocalDateTime.ofEpochSecond(now, 0, ZoneOffset.UTC).year
                    val candidate = epoch(year, mo, m.groupValues[2].toInt(), m.groupValues[3].toInt(), m.groupValues[4].toInt(), m.groupValues[5].toInt())
                    // سجل «السنة الجارية» لا يكون في المستقبل: تاريخ لاحق لساعة الراوتر ⇒ السنة السابقة
                    if (candidate > now + SECONDS_PER_DAY) epoch(year - 1, mo, m.groupValues[2].toInt(), m.groupValues[3].toInt(), m.groupValues[4].toInt(), m.groupValues[5].toInt()) else candidate
                }
                ?: TIME_ONLY.find(s)?.let { m ->
                    val now = routerNowSeconds ?: return null
                    val day = LocalDateTime.ofEpochSecond(now, 0, ZoneOffset.UTC).toLocalDate()
                    val candidate = day.atTime(m.groupValues[1].toInt(), m.groupValues[2].toInt(), m.groupValues[3].toInt()).toEpochSecond(ZoneOffset.UTC)
                    if (candidate > now + 60) candidate - SECONDS_PER_DAY else candidate
                }
        } catch (e: java.time.DateTimeException) {
            null
        }
    }

    private const val SECONDS_PER_DAY = 86_400L

    private fun epoch(y: Int, mo: Int, d: Int, h: Int, mi: Int, s: Int): Long =
        LocalDateTime.of(y, mo, d, h, mi, s).toEpochSecond(ZoneOffset.UTC)
}

/** الفترات الزمنية لتصفية السجلات. */
enum class LogPeriod { TODAY, LAST_24H, LAST_7D, LAST_30D, ALL;

    /** [من، إلى) بالثواني الحقيقية، أو null لـ ALL. TODAY بتوقيت التطبيق [zone]. */
    fun range(nowEpochSeconds: Long, zone: ZoneId): LongRange? = when (this) {
        TODAY -> {
            val day: LocalDate = Instant.ofEpochSecond(nowEpochSeconds).atZone(zone).toLocalDate()
            day.atStartOfDay(zone).toEpochSecond() until day.plusDays(1).atStartOfDay(zone).toEpochSecond()
        }
        LAST_24H -> (nowEpochSeconds - 86_400L) until nowEpochSeconds + 1
        LAST_7D -> (nowEpochSeconds - 7 * 86_400L) until nowEpochSeconds + 1
        LAST_30D -> (nowEpochSeconds - 30 * 86_400L) until nowEpochSeconds + 1
        ALL -> null
    }
}

data class UmLogStats(
    val total: Int,
    val authSuccess: Int,
    val authFailure: Int,
    /** كل أحداث مجموعة الجلسات. */
    val sessionEvents: Int,
    /** أخطاء النظام وأخطاء User Manager. */
    val errors: Int,
    val byCategory: Map<LogCategory, Int>
)

data class TimelineBucket(val startEpochSeconds: Long, val count: Int)

object UmLogStatsCalculator {

    fun compute(entries: List<UmLogEntry>): UmLogStats {
        val byCat = entries.groupingBy { it.category }.eachCount()
        return UmLogStats(
            total = entries.size,
            authSuccess = entries.count { it.kind == LogEventKind.AUTH_SUCCESS },
            authFailure = entries.count { it.kind == LogEventKind.AUTH_FAILURE },
            sessionEvents = byCat[LogCategory.SESSIONS] ?: 0,
            errors = entries.count { it.kind.isError },
            byCategory = LogCategory.entries.associateWith { byCat[it] ?: 0 }
        )
    }

    /** يُبقي السجلات داخل [range] (ALL = null ⇒ الكل). سجل بلا وقت حقيقي لا يدخل فترة محددة (لا نفترض وقته). */
    fun inRange(entries: List<UmLogEntry>, range: LongRange?): List<UmLogEntry> =
        if (range == null) entries else entries.filter { e -> e.epochSeconds?.let { it in range } == true }

    private val BUCKET_CANDIDATES = longArrayOf(3_600L, 21_600L, 86_400L, 604_800L)
    private const val MAX_BUCKETS = 48

    /** مخطط زمني: عدد السجلات لكل دلو (ساعة/6 ساعات/يوم/أسبوع حسب المدى بحيث لا تتجاوز الدلاء 48). السجلات بلا وقت تُهمل. */
    fun timeline(entries: List<UmLogEntry>, fromEpoch: Long, toEpoch: Long): List<TimelineBucket> {
        val span = toEpoch - fromEpoch
        if (span <= 0) return emptyList()
        val bucket = BUCKET_CANDIDATES.firstOrNull { (span + it - 1) / it <= MAX_BUCKETS } ?: BUCKET_CANDIDATES.last()
        val n = ((span + bucket - 1) / bucket).toInt()
        val counts = IntArray(n)
        for (e in entries) {
            val t = e.epochSeconds ?: continue
            if (t < fromEpoch || t >= toEpoch) continue
            counts[((t - fromEpoch) / bucket).toInt().coerceIn(0, n - 1)]++
        }
        return counts.mapIndexed { i, c -> TimelineBucket(fromEpoch + i * bucket, c) }
    }

    /** مدى المخطط: الفترة نفسها، أو (أقدم سجل ← أحدث سجل) لـ ALL؛ null إن لم تتوفر أوقات. */
    fun timelineRange(period: LogPeriod, entries: List<UmLogEntry>, nowEpochSeconds: Long, zone: ZoneId): LongRange? =
        period.range(nowEpochSeconds, zone) ?: entries.mapNotNull { it.epochSeconds }.let { ts ->
            if (ts.isEmpty()) null else ts.min() until ts.max() + 1
        }
}
