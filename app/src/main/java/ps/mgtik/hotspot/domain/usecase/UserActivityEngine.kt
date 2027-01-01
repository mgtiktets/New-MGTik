package ps.mgtik.hotspot.domain.usecase

import ps.mgtik.hotspot.domain.model.LogEventKind
import ps.mgtik.hotspot.domain.model.UmLogBatch
import ps.mgtik.hotspot.domain.model.UmLogEntry
import ps.mgtik.hotspot.domain.model.UserActivityAnalysis
import ps.mgtik.hotspot.domain.model.UserEventGroup
import ps.mgtik.hotspot.domain.model.UserSessionRaw
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * ربط سجل User Manager بمستخدم واحد. مطابقة **صارمة**: اسم المستخدم المنسوب للسجل يساوي اسم المستخدم المطلوب
 * بعد التطبيع فقط (إزالة الفراغات وعلامات الاقتباس المحيطة وتوحيد حالة الأحرف). لا مطابقة جزئية ولا «يحتوي»:
 * «ali» لا يطابق «ali2» ولا «khalid.ali» ولا «ali@x». سجل بلا اسم لا يُربط إلا إذا طابق معرّف جلسته
 * (acct-session-id) إحدى جلسات هذا المستخدم نفسها في User Manager.
 */
object UserLogMatcher {

    fun normalize(name: String?): String =
        name.orEmpty().trim().trim('"', '\'', '`').trim().lowercase()

    fun matches(entry: UmLogEntry, normalizedUser: String, sessionIds: Set<String>): Boolean {
        if (normalizedUser.isEmpty()) return false
        val entryUser = normalize(entry.username)
        if (entryUser.isNotEmpty()) return entryUser == normalizedUser
        val sid = entry.sessionId?.trim().orEmpty()
        return sid.isNotEmpty() && sid in sessionIds
    }

    fun filter(entries: List<UmLogEntry>, username: String, sessionIds: Set<String>): List<UmLogEntry> {
        val u = normalize(username)
        return entries.filter { matches(it, u, sessionIds) }
    }
}

/** تحليل نشاط مستخدم من سجل UM وجلساته. دوال نقية (بلا Android وبلا شبكة). */
object UserActivityAnalyzer {

    private data class Sess(val startEpoch: Long?, val endEpoch: Long?, val uptime: Long?, val live: Boolean, val id: String)

    fun analyze(
        username: String,
        batch: UmLogBatch,
        sessions: List<UserSessionRaw>,
        routerNowSeconds: Long?,
        nowEpochSeconds: Long,
        zone: ZoneId
    ): UserActivityAnalysis {
        val axis = RouterTimeAxis.of(routerNowSeconds, nowEpochSeconds)
        val uniqueSessions = dedupe(sessions)
        val sess = uniqueSessions.map { s ->
            val start = UmUnitsTime.parse(s.startedRaw)?.let { axis?.toEpoch(it) }
            val end = (UmUnitsTime.parse(s.endedRaw) ?: UmUnitsTime.parse(s.lastAccountingRaw))?.let { axis?.toEpoch(it) }
            Sess(start, end, s.uptimeSeconds, s.live, s.acctSessionId.trim())
        }
        val sessionIds = sess.map { it.id }.filter { it.isNotEmpty() }.toSet()
        val events = UserLogMatcher.filter(batch.entries, username, sessionIds)

        val byGroup = UserEventGroup.entries.associateWith { g -> events.count { UserEventGroup.of(it.kind) == g } }
        val other = events.count { UserEventGroup.of(it.kind) == null }

        // ───── مقاييس الجلسات ─────
        val withUptime = sess.filter { it.uptime != null }
        val totalConn = if (withUptime.isEmpty()) null else withUptime.sumOf { it.uptime ?: 0L }
        val incomplete = sess.isNotEmpty() && withUptime.size < sess.size

        val authOk = events.filter { it.kind == LogEventKind.AUTH_SUCCESS }
        val lastLogin = (authOk.mapNotNull { it.epochSeconds } + sess.mapNotNull { it.startEpoch }).maxOrNull()
        val firstUse = (sess.mapNotNull { it.startEpoch } + events.filter {
            it.kind == LogEventKind.AUTH_SUCCESS || it.kind == LogEventKind.SESSION_START
        }.mapNotNull { it.epochSeconds }).minOrNull()

        // أيام النشاط: كل يوم (بتوقيت التطبيق) لمسته جلسة أو دخول ناجح أو بدء جلسة في السجل
        val activeDaySet = HashSet<LocalDate>()
        for (s in sess) {
            val lo = s.startEpoch ?: s.endEpoch ?: continue
            val hi = maxOf(s.endEpoch ?: lo, lo)
            var d = day(lo, zone)
            val last = day(hi, zone)
            var guard = 0
            while (!d.isAfter(last) && guard++ < 400) { activeDaySet += d; d = d.plusDays(1) }
        }
        for (e in events) {
            if (e.kind == LogEventKind.AUTH_SUCCESS || e.kind == LogEventKind.SESSION_START) e.epochSeconds?.let { activeDaySet += day(it, zone) }
        }
        val activeDays = if (axis == null) null else activeDaySet.size

        return UserActivityAnalysis(
            username = username,
            events = events,
            totalEvents = events.size,
            authSuccess = authOk.size,
            authFailure = events.count { it.kind == LogEventKind.AUTH_FAILURE },
            disconnects = byGroup[UserEventGroup.DISCONNECTS] ?: 0,
            byGroup = byGroup,
            otherEvents = other,
            sessionCount = uniqueSessions.size,
            lastLoginEpoch = lastLogin,
            firstUseEpoch = firstUse,
            activeDays = activeDays,
            totalConnectionSeconds = totalConn,
            connectionTimeIncomplete = incomplete,
            eventsWithoutTime = events.count { it.epochSeconds == null },
            timesResolved = batch.timesResolved,
            logTruncated = batch.truncated,
            logTotalRead = batch.totalRead,
            readAtMillis = batch.readAtMillis
        )
    }

    private fun day(epoch: Long, zone: ZoneId): LocalDate = Instant.ofEpochSecond(epoch).atZone(zone).toLocalDate()

    /** يزيل تكرار الجلسة نفسها (acct-session-id، وإلا بداية+نهاية) ويُبقي الأكبر زمناً. */
    private fun dedupe(rows: List<UserSessionRaw>): List<UserSessionRaw> =
        rows.groupBy { s ->
            if (s.acctSessionId.isNotBlank()) "a:${s.acctSessionId.trim()}" else "k:${s.startedRaw}|${s.endedRaw}|${s.uploadBytes}|${s.downloadBytes}"
        }.values.map { g -> g.maxBy { it.uptimeSeconds ?: 0L } }
}

/** تحويل نص وقت الراوتر إلى ثوانٍ على محور الراوتر (نفس محلّل User Manager)، مفصول هنا كي يبقى المحرك في طبقة domain. */
internal object UmUnitsTime {
    fun parse(raw: String?): Long? {
        val s = raw?.trim().orEmpty()
        if (s.isEmpty()) return null
        // نفس الصيغ التي يفهمها محلّل السجل (ISO، mon/dd/yyyy hh:mm:ss) على محور الراوتر
        return UmLogParser.parseLogTime(s, null)
    }
}
