package ps.mgtik.hotspot.domain.model

/**
 * مجموعات أحداث المستخدم الست في شاشة تحليل النشاط. التصنيف مشتق من [LogEventKind] (استنتاج من نص السجل الخام).
 * أحداث لا تنتمي لأي منها (USER_EVENT وUNCLASSIFIED) تُعدّ في «أخرى» كي يتطابق المجموع مع إجمالي الأحداث، ولا تُنسب لمجموعة بالتخمين.
 */
enum class UserEventGroup {
    /** تسجيل الدخول والمصادقة */
    LOGIN_AUTH,
    /** الجلسات والاتصال */
    SESSIONS,
    /** استخدام الباقة (استنفاد وقت/حجم) */
    PACKAGE_USAGE,
    /** التفعيل والتجديد والانتهاء وتغيّر حالة الحساب */
    LIFECYCLE,
    /** الانقطاعات */
    DISCONNECTS,
    /** الأخطاء والأحداث غير الطبيعية */
    ERRORS;

    companion object {
        /** null = «أخرى». */
        fun of(kind: LogEventKind): UserEventGroup? = when (kind) {
            LogEventKind.AUTH_SUCCESS, LogEventKind.AUTH_FAILURE, LogEventKind.AUTH_REJECTED -> LOGIN_AUTH
            LogEventKind.SESSION_START, LogEventKind.SESSION_END, LogEventKind.SESSION_INFO -> SESSIONS
            LogEventKind.SESSION_DROPPED -> DISCONNECTS
            LogEventKind.TIME_EXHAUSTED, LogEventKind.DATA_EXHAUSTED -> PACKAGE_USAGE
            LogEventKind.PACKAGE_STARTED, LogEventKind.PACKAGE_EXPIRED,
            LogEventKind.ACCOUNT_EVENT, LogEventKind.ACCOUNT_STATUS_CHANGE -> LIFECYCLE
            LogEventKind.SYSTEM_ERROR, LogEventKind.UM_ERROR -> ERRORS
            LogEventKind.USER_EVENT, LogEventKind.UNCLASSIFIED -> null
        }
    }
}

/** جلسة مستخدم من سجل جلسات User Manager (حقول خام؛ الأوقات نصوص على محور الراوتر). */
data class UserSessionRaw(
    val acctSessionId: String,
    val startedRaw: String?,
    val endedRaw: String?,
    val lastAccountingRaw: String?,
    val uptimeSeconds: Long?,
    val uploadBytes: Long,
    val downloadBytes: Long,
    val live: Boolean
)

/**
 * نتيجة تحليل نشاط مستخدم واحد. القيم الاختيارية null = غير متاحة (لا أصفار مختلقة).
 * [events] سجلات UM المربوطة بالمستخدم بمطابقة صارمة فقط (الأحدث أولاً).
 */
data class UserActivityAnalysis(
    val username: String,
    val events: List<UmLogEntry>,
    val totalEvents: Int,
    val authSuccess: Int,
    val authFailure: Int,
    val disconnects: Int,
    val byGroup: Map<UserEventGroup, Int>,
    val otherEvents: Int,
    /** عدد جلسات User Manager (بلا تكرار)؛ null = تعذّرت قراءتها. */
    val sessionCount: Int?,
    val lastLoginEpoch: Long?,
    val firstUseEpoch: Long?,
    val activeDays: Int?,
    /** مجموع زمن الاتصال من الجلسات؛ null = لا جلسات بزمن معروف. */
    val totalConnectionSeconds: Long?,
    /** true = بعض الجلسات بلا زمن معروف فالمجموع قد يقل عن الحقيقي. */
    val connectionTimeIncomplete: Boolean,
    /** أحداث بلا وقت حقيقي (تدخل في الإجماليات). */
    val eventsWithoutTime: Int,
    val timesResolved: Boolean,
    val logTruncated: Boolean,
    val logTotalRead: Int,
    val readAtMillis: Long
)
