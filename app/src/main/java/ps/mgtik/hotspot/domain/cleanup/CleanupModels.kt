package ps.mgtik.hotspot.domain.cleanup

import kotlinx.serialization.Serializable

/** نوع البيانات المستهدفة بالتنظيف. كل نوع له عنصره وفلاتره وحذفه المنفصل؛ لا يُخلَط حذف حساب بحذف جلسة أو سجل. */
enum class CleanupTarget {
    /** User Manager: حسابات / جلسات / سجلات (السجلات غير مدعومة الحذف على v6). */
    USERS, SESSIONS, LOGS,

    /** الراوتر نفسه (RouterOS): مستخدمو Hotspot المحليون (`/ip/hotspot/user`) وسجل النظام (`/log`). منفصلان عن User Manager تماماً. */
    HOTSPOT_USERS, ROUTER_LOGS;

    val scope: CleanupScope get() = when (this) { USERS, SESSIONS, LOGS -> CleanupScope.UM; HOTSPOT_USERS, ROUTER_LOGS -> CleanupScope.ROUTER }
}

/** تبويب وحدة Cleanup: يفصل بيانات User Manager عن بيانات الراوتر. */
@kotlinx.serialization.Serializable
enum class CleanupScope {
    UM, ROUTER;

    /** الأهداف المعروضة في التبويب. */
    val targets: List<CleanupTarget> get() = CleanupTarget.entries.filter { it.scope == this }

    /** الأهداف التي يمكن جدولتها (الحذف المدعوم فعلاً): سجلات User Manager لا تُحذف على v6 فلا تُجدوَل. */
    val schedulableTargets: List<CleanupTarget> get() = targets.filter { CleanupCompatibility.deleteSupport(it).enabled }
}

/** نوع قيمة الحقل: يحدد المقارنات المسموحة وطريقة تفسير النص المدخل. */
enum class FieldType {
    TEXT,

    /** بايتات (قيمة الشرط عدد بايتات صحيح). */
    BYTES,

    /** ثوانٍ: مدة أو عمر (قيمة الشرط عدد ثوانٍ صحيح). */
    SECONDS,

    /** لحظة زمنية على محور ساعة الراوتر (ثوانٍ كما في UmUnits.parseRouterDateTime)؛ لا تحويل لمنطقة الجهاز. */
    TIME,

    /** عدد صحيح (عدّ). */
    COUNT,

    /** قيمة من مجموعة مغلقة ([CleanupField.stateValues]). */
    STATE
}

/**
 * الحقول القابلة للفلترة. لا يظهر هنا إلا ما يُقرأ فعلاً من User Manager v6 عبر الكود الحالي
 * (انظر [CleanupCompatibility] لما استُبعد ولماذا). القيمة الغائبة للعنصر تجعل أي شرط عليها غير متحقق (لا نحذف ما لا نملك دليلاً عليه).
 */
enum class CleanupField(val target: CleanupTarget, val type: FieldType, val stateValues: List<String> = emptyList()) {
    USER_USERNAME(CleanupTarget.USERS, FieldType.TEXT),
    USER_PROFILE(CleanupTarget.USERS, FieldType.TEXT),
    USER_COMMENT(CleanupTarget.USERS, FieldType.TEXT),
    USER_STATE(CleanupTarget.USERS, FieldType.STATE, listOf("UNUSED", "ACTIVE", "EXPIRED", "DISABLED")),
    USER_TOTAL_BYTES(CleanupTarget.USERS, FieldType.BYTES),
    USER_TOTAL_UPTIME(CleanupTarget.USERS, FieldType.SECONDS),
    USER_SESSION_COUNT(CleanupTarget.USERS, FieldType.COUNT),
    USER_LAST_SEEN(CleanupTarget.USERS, FieldType.TIME),
    USER_LAST_SEEN_AGE(CleanupTarget.USERS, FieldType.SECONDS),

    SESSION_USERNAME(CleanupTarget.SESSIONS, FieldType.TEXT),
    SESSION_STATE(CleanupTarget.SESSIONS, FieldType.STATE, listOf("LIVE", "ENDED")),
    SESSION_STARTED(CleanupTarget.SESSIONS, FieldType.TIME),
    SESSION_ENDED(CleanupTarget.SESSIONS, FieldType.TIME),
    SESSION_AGE(CleanupTarget.SESSIONS, FieldType.SECONDS),
    SESSION_ENDED_AGE(CleanupTarget.SESSIONS, FieldType.SECONDS),
    SESSION_UPTIME(CleanupTarget.SESSIONS, FieldType.SECONDS),
    SESSION_BYTES(CleanupTarget.SESSIONS, FieldType.BYTES),
    SESSION_TERMINATE_CAUSE(CleanupTarget.SESSIONS, FieldType.TEXT),

    /** YES = صف مكرر لجلسة موجودة في صف آخر (المحتفَظ به هو الصف الحيّ أو ذو العدّادات الأكبر)؛ يُحسب عند القراءة. */
    SESSION_DUPLICATE(CleanupTarget.SESSIONS, FieldType.STATE, listOf("YES", "NO")),

    // مستخدمو Hotspot المحليون على الراوتر (/ip/hotspot/user)
    HS_USER_NAME(CleanupTarget.HOTSPOT_USERS, FieldType.TEXT),
    HS_USER_PROFILE(CleanupTarget.HOTSPOT_USERS, FieldType.TEXT),
    HS_USER_COMMENT(CleanupTarget.HOTSPOT_USERS, FieldType.TEXT),
    HS_USER_STATE(CleanupTarget.HOTSPOT_USERS, FieldType.STATE, listOf("UNUSED", "USED", "EXPIRED", "DISABLED")),
    HS_USER_DISABLED(CleanupTarget.HOTSPOT_USERS, FieldType.STATE, listOf("YES", "NO")),
    HS_USER_TOTAL_BYTES(CleanupTarget.HOTSPOT_USERS, FieldType.BYTES),
    HS_USER_UPTIME(CleanupTarget.HOTSPOT_USERS, FieldType.SECONDS),

    // سجل النظام على الراوتر (/log)
    LOG_MESSAGE(CleanupTarget.ROUTER_LOGS, FieldType.TEXT),
    LOG_TOPICS(CleanupTarget.ROUTER_LOGS, FieldType.TEXT),
    LOG_LEVEL(CleanupTarget.ROUTER_LOGS, FieldType.STATE, listOf("CRITICAL", "ERROR", "WARNING", "INFO", "DEBUG")),
    LOG_TIME(CleanupTarget.ROUTER_LOGS, FieldType.TIME),
    LOG_AGE(CleanupTarget.ROUTER_LOGS, FieldType.SECONDS)
}

@Serializable
enum class CleanupOp { EQ, NEQ, GT, GTE, LT, LTE, CONTAINS, NOT_CONTAINS, BEFORE, AFTER, STARTS_WITH, IN, IS_EMPTY, NOT_EMPTY;

    /** معاملات لا تحتاج قيمة. */
    val needsValue: Boolean get() = this != IS_EMPTY && this != NOT_EMPTY
}

@Serializable
enum class FilterLogic { AND, OR }

/** المقارنات المسموحة لكل نوع حقل (مصدر واحد للواجهة والمحقق). */
object CleanupOps {
    /** المقارنات لحقل بعينه: «فارغ/غير فارغ» للتعليقات فقط (الحقل الوحيد الذي يُقرأ فراغه بيقين). */
    fun allowed(field: CleanupField): List<CleanupOp> =
        if (field == CleanupField.USER_COMMENT || field == CleanupField.HS_USER_COMMENT)
            allowed(field.type) + listOf(CleanupOp.IS_EMPTY, CleanupOp.NOT_EMPTY)
        else allowed(field.type)

    /** عناصر قيمة IN: مفصولة بفاصلة أو سطر. */
    fun listItems(value: String): List<String> = value.split(',', '،', '\n').map { it.trim().lowercase() }.filter { it.isNotEmpty() }

    fun allowed(type: FieldType): List<CleanupOp> = when (type) {
        FieldType.TEXT -> listOf(CleanupOp.EQ, CleanupOp.NEQ, CleanupOp.CONTAINS, CleanupOp.NOT_CONTAINS, CleanupOp.STARTS_WITH, CleanupOp.IN)
        FieldType.BYTES, FieldType.SECONDS, FieldType.COUNT ->
            listOf(CleanupOp.EQ, CleanupOp.NEQ, CleanupOp.GT, CleanupOp.GTE, CleanupOp.LT, CleanupOp.LTE)
        FieldType.TIME -> listOf(CleanupOp.BEFORE, CleanupOp.AFTER)
        FieldType.STATE -> listOf(CleanupOp.EQ, CleanupOp.NEQ)
    }
}

/**
 * شرط واحد. [value] نص قانوني: TEXT = النص نفسه؛ BYTES/SECONDS/COUNT = عدد صحيح غير سالب بالوحدة الأساسية (بايت/ثانية)؛
 * TIME = ثوانٍ على محور الراوتر؛ STATE = أحد [CleanupField.stateValues]. تحويل وحدات الإدخال يتم في [CleanupUnits] قبل بناء الشرط.
 */
@Serializable
data class FilterCondition(val field: CleanupField, val op: CleanupOp, val value: String)

/** مجموعة شروط بمنطق واحد، وقد تحتوي مجموعات فرعية (AND/OR متداخل). المجموعة الفارغة لا تطابق شيئاً. */
@Serializable
data class FilterGroup(
    val logic: FilterLogic = FilterLogic.AND,
    val conditions: List<FilterCondition> = emptyList(),
    val groups: List<FilterGroup> = emptyList(),
    /** استثناءات (في الجذر فقط): أي تحقق أو قيمة غير معروفة يستثني العنصر من الحذف. */
    val exclude: List<FilterCondition> = emptyList()
) {
    val isEmpty: Boolean get() = conditions.isEmpty() && groups.isEmpty()
}

/** قيمة حقل لعنصر. الغياب = غير مقروء من الراوتر (لا يُحوَّل إلى 0). */
sealed class CleanupValue {
    data class Text(val v: String) : CleanupValue()
    data class Num(val v: Long) : CleanupValue()
    data class State(val v: String) : CleanupValue()
}

/** أسباب الحماية من الحذف؛ العنصر المحمي يطابق في المعاينة لكنه لا يدخل التنفيذ أبداً. */
enum class ProtectReason {
    LIVE_SESSION, PROTECTED_USERNAME, PROTECTED_PROFILE,
    /** باقة جارية أو منتظِرة. */
    VALID_SUBSCRIPTION,
    /** أدلة الاشتراك ناقصة: لا حذف على افتراض. */
    NEEDS_REVIEW,
    /** جلسة قد تنتمي للفترة الجارية. */
    CURRENT_PERIOD,
    /** طابق شرط استثناء (أو قيمته غير معروفة). */
    EXCLUDED
}

/**
 * عنصر قابل للتنظيف. [key] فريد داخل النوع (المستخدم: اسمه بأحرف صغيرة، الجلسة: معرّف الراوتر)،
 * [rowId] معرّف الصف على الراوتر (.id)، [label] ما يُعرض ويُسجَّل (اسم المستخدم)، [values] قيم الحقول المقروءة فقط.
 */
data class CleanupItem(
    val target: CleanupTarget,
    val key: String,
    val rowId: String,
    val label: String,
    val values: Map<CleanupField, CleanupValue>,
    val protectedReason: ProtectReason? = null
) {
    val isProtected: Boolean get() = protectedReason != null
    fun text(f: CleanupField): String? = (values[f] as? CleanupValue.Text)?.v
    fun num(f: CleanupField): Long? = (values[f] as? CleanupValue.Num)?.v
    fun state(f: CleanupField): String? = (values[f] as? CleanupValue.State)?.v
}

/** قراءة كاملة لنوع واحد: [items] كل العناصر المعنونة، [skippedWithoutId] صفوف بلا .id لا يمكن حذفها فاستُبعدت، [routerNowSeconds] ساعة الراوتر وقت القراءة. */
data class CleanupDataset(
    val target: CleanupTarget,
    val items: List<CleanupItem>,
    val skippedWithoutId: Int,
    val routerNowSeconds: Long?,
    val readAtMillis: Long
)

/** قواعد الحماية المحددة من المستخدم (إضافة إلى الحماية التلقائية للجلسات الحية). مطابقة حرفية غير حساسة لحالة الأحرف. */
data class CleanupProtection(
    val usernames: Set<String> = emptySet(),
    val profiles: Set<String> = emptySet()
) {
    companion object {
        fun parse(usernamesCsv: String, profilesCsv: String) = CleanupProtection(
            usernames = split(usernamesCsv), profiles = split(profilesCsv)
        )

        private fun split(s: String): Set<String> = s.split(',', '\n', ';').map { it.trim().lowercase() }.filter { it.isNotEmpty() }.toSet()
    }
}

/** نتيجة المعاينة (Dry Run): لا تمسّ الراوتر. [eligible] = المطابق وغير المحمي. */
data class CleanupPreview(
    val target: CleanupTarget,
    val total: Int,
    val matched: List<CleanupItem>,
    val readAtMillis: Long
) {
    val eligible: List<CleanupItem> get() = matched.filter { !it.isProtected }
    val protectedMatched: List<CleanupItem> get() = matched.filter { it.isProtected }
}
