package ps.mgtik.hotspot.data.userman

import ps.mgtik.hotspot.domain.model.RouterUserSnapshot
import ps.mgtik.hotspot.domain.model.UserUsageState
import ps.mgtik.hotspot.domain.umengine.AggregateState
import ps.mgtik.hotspot.domain.umengine.ProfileState
import ps.mgtik.hotspot.domain.umengine.UserAggregateResolver
import ps.mgtik.hotspot.domain.umengine.UserProfileAssignment
import ps.mgtik.hotspot.domain.usecase.RouterTimeAxis
import ps.mgtik.hotspot.domain.usecase.UserAccessRules
import java.time.Instant
import java.time.ZoneId

/** الفترة الجارية للمستخدم في User Manager. NONE = لا باقة جارية الآن، WAITING = مجدولة لم تبدأ، ENDED = انتهت. */
enum class UmPeriod { NONE, WAITING, RUNNING, ENDED }

/** [endRaw] نص نهاية الفترة كما أعاده الراوتر (v7 فقط)؛ null = غير متوفر. */
/** نهاية الفترة الجارية على محور الراوتر مع ساعة الراوتر وقت القراءة (المحور نفسه: الفرق بينهما هو المتبقي). */
data class UmPeriodEnd(val endRouterSeconds: Long, val routerNowSeconds: Long)

data class UmPeriodInfo(val state: UmPeriod, val packageName: String? = null, val endRaw: String? = null)

/**
 * ما يُقرأ من User Manager دفعة واحدة لحساب حالات كل المستخدمين: المستخدمون، حدود الباقات، سجل الجلسات، الفترات الجارية،
 * وساعة الراوتر ([routerNowSeconds] على محور الراوتر؛ null = غير مقروءة). [periods] مفاتيحها أسماء بأحرف صغيرة.
 */
data class UmUsageOverview(
    val users: List<UmUser>,
    val packages: Map<String, UmPackage>,
    val sessions: List<UmSession>,
    val periods: Map<String, UmPeriodInfo>,
    val routerNowSeconds: Long?
)

/**
 * الجزء الخفيف من النظرة العامة: ما يُقرأ دون جدول الجلسات. قراءتان ثابتتان (user + user-profile أو ما يعادلهما) + الباقات + الساعة.
 */
data class UmUsersOverview(
    val users: List<UmUser>,
    val packages: Map<String, UmPackage>,
    val periods: Map<String, UmPeriodInfo>,
    val routerNowSeconds: Long?
) {
    fun withSessions(sessions: List<UmSession>) = UmUsageOverview(users, packages, sessions, periods, routerNowSeconds)
}

/** من أين يُحسب كل مؤشر إحصائي، وهل يمكن ضمان دقته دون جدول الجلسات. */
enum class UsageStat(val source: Source) {
    /** كل المستخدمين على الراوتر: من قائمة المستخدمين (دقيق). */
    TOTAL_USERS(Source.USERS),
    /** المعطَّلون: علم disabled في المستخدم (دقيق). */
    DISABLED(Source.USERS),
    /** باقة بفترة منتظِرة (لم تبدأ): حالة الفترة في المستخدم (دقيق؛ تُعدّ «لم يستخدم»). */
    WAITING(Source.USERS),
    /** نشطون الآن: جلسات بعلم active فقط، لا حاجة لسجل الجلسات الكامل (قراءة الجلسات الحية). */
    LIVE_NOW(Source.LIVE_SESSIONS),
    /** استخدموا الباقة / لم يستخدموها / منتهون باستنفاد الحدود / نشطون اليوم / إجمالي الاستهلاك:
     *  لا يُضمن أي منها دون سجل الجلسات (لا طريقة على الراوتر لسؤال «هل لهذا المستخدم جلسة في فترته» دفعة واحدة). */
    USED(Source.SESSION_HISTORY), UNUSED(Source.SESSION_HISTORY), EXHAUSTED(Source.SESSION_HISTORY),
    ACTIVE_TODAY(Source.SESSION_HISTORY), TOTAL_CONSUMPTION(Source.SESSION_HISTORY);

    enum class Source { USERS, LIVE_SESSIONS, SESSION_HISTORY }
    val needsSessionHistory: Boolean get() = source == Source.SESSION_HISTORY
}

/** مؤشرات دقيقة من قراءة المستخدمين وحدها (بلا جلسات). */
data class UsersOnlyStats(val total: Int, val disabled: Int, val waiting: Int)

/**
 * UmUserStatus - تصنيف المستخدمين وتحديد نشاط اليوم. دوال نقية (بلا Android وبلا شبكة).
 *
 * الحالة لا تعتمد على الاتصال الحالي: «بدأ الاستخدام» = له جلسة محاسبة واحدة على الأقل في فترته الجارية في سجل User Manager
 * (يلزم تفعيل المحاسبة على NAS، وهو شرط عمل الحدود والجلسات الحية في التطبيق أصلاً).
 * الترتيب: معطَّل ← فترة منتظِرة أو بلا جلسات ← (منتهية أو بلا باقة جارية) ← انتهاء نهاية الفترة ← استنفاد الحدود (UserAccessRules).
 */
object UmUserStatus {

    /**
     * فترة المستخدم من **حالات تعييناته** لا من وجود الباقة الجارية وحدها: v6 تُسقط actual-profile عند الانتهاء (وقبل أول دخول لباقة
     * تبدأ عند أول دخول)، فغيابها ليس دليل انتهاء. ACTIVE/RUNNING ← جارية، WAITING ← منتظِرة، كلها USED ← منتهية، لا تعيين (قراءة كاملة) ← لا فترة.
     * null = الأدلة لا تكفي (قراءة ناقصة، حالة غير معروفة، تعارض): لا يُحكم، ويبقى المستدعي على الاستنتاج الاحتياطي.
     */
    internal fun periodOf(assignments: List<UserProfileAssignment>, readComplete: Boolean): UmPeriodInfo? {
        fun profile(s: ProfileState) = assignments.lastOrNull { it.state == s }?.profileName?.takeIf { it.isNotBlank() }
        return when (UserAggregateResolver.resolve(assignments, readComplete).state) {
            AggregateState.ACTIVE -> UmPeriodInfo(UmPeriod.RUNNING, profile(ProfileState.ACTIVE))
            AggregateState.READY -> UmPeriodInfo(UmPeriod.RUNNING, profile(ProfileState.RUNNING))
            AggregateState.WAITING -> UmPeriodInfo(UmPeriod.WAITING, profile(ProfileState.WAITING))
            AggregateState.EXPIRED -> UmPeriodInfo(UmPeriod.ENDED, profile(ProfileState.USED))
            AggregateState.NO_PROFILE -> UmPeriodInfo(UmPeriod.NONE)
            AggregateState.NEEDS_REVIEW -> null
        }
    }

    /** الإحصاءات التي تُحسب بدقة من [UmUsersOverview] دون أي جلسة: انظر [UsageStat.Source.USERS]. */
    fun usersOnly(o: UmUsersOverview): UsersOnlyStats {
        val named = o.users.filter { it.name.isNotBlank() }
        return UsersOnlyStats(
            total = named.size,
            disabled = named.count { it.disabled },
            waiting = named.count { o.periods[it.name.lowercase()]?.state == UmPeriod.WAITING && !it.disabled }
        )
    }

    fun classify(o: UmUsageOverview): Map<String, UserUsageState> {
        val byUser = o.sessions.groupBy { it.username.lowercase() }
        val result = HashMap<String, UserUsageState>(o.users.size * 2)
        for (u in o.users) {
            val key = u.name.lowercase()
            if (key.isEmpty()) continue
            result[key] = stateOf(u, o.periods[key], o.packages, byUser[key].orEmpty(), o.routerNowSeconds)
        }
        return result
    }

    internal fun stateOf(
        user: UmUser,
        period: UmPeriodInfo?,
        packages: Map<String, UmPackage>,
        sessions: List<UmSession>,
        routerNowSeconds: Long?
    ): UserUsageState {
        if (user.disabled) return UserUsageState.DISABLED
        val p = period ?: UmPeriodInfo(UmPeriod.NONE)
        // باقة مجدولة لم تبدأ: لم يبدأ استخدام باقته الجديدة حتى لو استخدم باقة سابقة
        if (p.state == UmPeriod.WAITING) return UserUsageState.UNUSED
        // فترة منتهية بدليل من حالات التعيينات (used/ended): لا تصير «منتهية» إلا بعد أن بدأت، فلا يلزم أثر جلسة بقي في السجل
        // (الجلسات قد تُنظَّف أو لا تُسجَّل). كان الغياب التام للجلسات يُظهر المنتهي «لم يُستخدم».
        if (p.state == UmPeriod.ENDED) return UserUsageState.EXPIRED

        val pkg = p.packageName?.let { packages[it] }
        // بداية الفترة = نهايتها − صلاحية الباقة (v7)؛ غير معروفة ⇒ كل الجلسات (تحفّظاً لا نُسقط استهلاكاً لا نؤرّخه)
        val periodStart = UmUnits.periodStartSeconds(p.endRaw, pkg?.validitySeconds)
        val inPeriod = UmSessionHistory.dedupe(sessions).filter { s ->
            periodStart == null || (UmUnits.parseRouterDateTime(s.startedRaw)?.let { it >= periodStart } ?: true)
        }
        if (inPeriod.isEmpty()) return UserUsageState.UNUSED

        // بدأ الاستخدام ولا باقة جارية الآن ⇒ منتهٍ
        if (p.state == UmPeriod.NONE) return UserUsageState.EXPIRED

        val end = UmUnits.parseRouterDateTime(p.endRaw)
        if (routerNowSeconds != null && end != null && end <= routerNowSeconds) return UserUsageState.EXPIRED

        val snapshot = RouterUserSnapshot(
            limitUptimeSeconds = pkg?.uptimeSeconds,
            limitTransferBytes = pkg?.transferBytes,
            limitDownloadBytes = pkg?.downloadBytes,
            limitUploadBytes = pkg?.uploadBytes,
            usedUptimeSeconds = inPeriod.sumOf { it.uptimeSeconds ?: 0L },
            usedBytes = inPeriod.sumOf { it.uploadBytes + it.downloadBytes },
            usedDownloadBytes = inPeriod.sumOf { it.downloadBytes },
            usedUploadBytes = inPeriod.sumOf { it.uploadBytes }
        )
        // الحساب غير معطَّل هنا، والزمن فُحص أعلاه: أي منع متبقٍّ = استنفاد وقت/حجم
        return if (UserAccessRules.blocks(snapshot, null, Instant.EPOCH).isEmpty()) UserUsageState.ACTIVE else UserUsageState.EXPIRED
    }

    /**
     * المستخدمون الفريدون (بأحرف صغيرة) ذوو النشاط اليوم بتوقيت التطبيق [zone]: جلسة تقاطع فترتها [بداية، نهاية] مع اليوم الحالي،
     * أو جلسة حيّة الآن. null = ساعة الراوتر غير مقروءة فلا يمكن تحويل أوقات الجلسات إلى يوم التطبيق.
     */
    fun activeTodayUsers(sessions: List<UmSession>, axis: RouterTimeAxis?, nowEpochSeconds: Long, zone: ZoneId): Set<String>? {
        if (axis == null) return null
        val today = Instant.ofEpochSecond(nowEpochSeconds).atZone(zone).toLocalDate()
        val dayStart = today.atStartOfDay(zone).toEpochSecond()
        val dayEnd = today.plusDays(1).atStartOfDay(zone).toEpochSecond()
        val users = HashSet<String>()
        for (s in sessions) {
            val name = s.username.lowercase().takeIf { it.isNotBlank() } ?: continue
            if (name in users) continue
            val start = UmUnits.parseRouterDateTime(s.startedRaw)?.let(axis::toEpoch)
            val end = when {
                s.isLive -> nowEpochSeconds
                else -> (UmUnits.parseRouterDateTime(s.endedRaw) ?: UmUnits.parseRouterDateTime(s.lastAccountingRaw))?.let(axis::toEpoch) ?: start
            }
            val lo = start ?: end ?: continue
            val hi = maxOf(end ?: lo, lo)
            if (lo < dayEnd && hi >= dayStart) users += name
        }
        return users
    }
}
