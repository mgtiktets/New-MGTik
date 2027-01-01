package ps.mgtik.hotspot.domain.model

/** المجموعات الوظيفية لسجلات User Manager. */
enum class LogCategory { AUTHENTICATION, SESSIONS, PACKAGE_USAGE, ACCOUNT_EVENTS, SYSTEM_EVENTS }

/**
 * نوع الحدث بعد التصنيف. كل نوع ينتمي لمجموعة واحدة. التصنيف استنتاج من النص الخام للسجل (النوع والرسالة والموضوع)،
 * وما لا يطابق قاعدة معروفة يبقى [UNCLASSIFIED] ولا يُخترع له نوع.
 */
enum class LogEventKind(val category: LogCategory) {
    AUTH_SUCCESS(LogCategory.AUTHENTICATION),
    AUTH_FAILURE(LogCategory.AUTHENTICATION),
    AUTH_REJECTED(LogCategory.AUTHENTICATION),

    SESSION_START(LogCategory.SESSIONS),
    SESSION_END(LogCategory.SESSIONS),
    SESSION_DROPPED(LogCategory.SESSIONS),
    SESSION_INFO(LogCategory.SESSIONS),

    PACKAGE_STARTED(LogCategory.PACKAGE_USAGE),
    PACKAGE_EXPIRED(LogCategory.PACKAGE_USAGE),
    TIME_EXHAUSTED(LogCategory.PACKAGE_USAGE),
    DATA_EXHAUSTED(LogCategory.PACKAGE_USAGE),

    ACCOUNT_EVENT(LogCategory.ACCOUNT_EVENTS),
    ACCOUNT_STATUS_CHANGE(LogCategory.ACCOUNT_EVENTS),
    USER_EVENT(LogCategory.ACCOUNT_EVENTS),

    SYSTEM_ERROR(LogCategory.SYSTEM_EVENTS),
    UM_ERROR(LogCategory.SYSTEM_EVENTS),
    UNCLASSIFIED(LogCategory.SYSTEM_EVENTS);

    val isError: Boolean get() = this == SYSTEM_ERROR || this == UM_ERROR
}

/**
 * سجل واحد من UM Log. الحقول الاختيارية null حين لا يوفرها المصدر الفعلي (لا قيم مختلقة).
 * [epochSeconds] = اللحظة الحقيقية (epoch UTC) إن أمكن تحويل وقت الراوتر؛ null = يُعرض [timeRaw] كما هو.
 */
data class UmLogEntry(
    val id: String,
    val timeRaw: String?,
    val epochSeconds: Long?,
    val username: String?,
    val kind: LogEventKind,
    val message: String,
    /** نوع السجل الخام كما أعاده User Manager (مثل auth ok)، إن وُجد. */
    val typeRaw: String? = null,
    /** مواضيع سجل النظام (v7)، إن وُجدت. */
    val topics: String? = null,
    val userAddress: String? = null,
    val sessionId: String? = null,
    val callingStationId: String? = null,
    /** معلومات NAS المتاحة (اسم الحقل كما أعاده الراوتر ← قيمته). */
    val nas: Map<String, String> = emptyMap()
) {
    val category: LogCategory get() = kind.category
}

/** مرشحات المساواة التي قد تُدفع إلى الراوتر نفسه (ما عداها يُطبَّق محلياً بعد القراءة). */
enum class LogServerFilter { USER, TYPE }

/**
 * صفوف خام من الراوتر قبل التحليل. [systemLog] = true حين المصدر سجل النظام (v7) المصفّى بموضوع user-manager.
 * [appliedOnRouter] = المرشحات التي طُبّقت فعلاً على الراوتر وتحقّق التطبيق من نتيجتها (ما عداها يُطبَّق محلياً).
 */
data class UmLogRaw(
    val rows: List<Map<String, String>>,
    /** ساعة الراوتر على محور الراوتر؛ null = غير مقروءة. */
    val routerNowSeconds: Long?,
    val source: String,
    val systemLog: Boolean,
    val appliedOnRouter: Set<LogServerFilter> = emptySet()
)

/** نتيجة قراءة السجل. [truncated] = قُرئ أكثر مما يُعرض فاقتُصر على الأحدث. */
data class UmLogBatch(
    val entries: List<UmLogEntry>,
    val source: String,
    val totalRead: Int,
    val truncated: Boolean,
    /** هل حُوّلت أوقات السجلات إلى لحظات حقيقية (يلزم ساعة راوتر مقروءة). false = لا تصفية زمنية ولا مخطط. */
    val timesResolved: Boolean,
    val readAtMillis: Long
)
