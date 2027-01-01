package ps.mgtik.hotspot.data.userman

/**
 * ReadPolicy - المكان الوحيد الذي تُعرَّف فيه صلاحية القراءات المشتركة حسب نوع المورد.
 *
 * - [ttlMs]: عمر النتيجة الذي يُعاد خلاله استعمالها بلا طلب جديد للراوتر.
 * - [retainMs]: أقصى مدة يُحتفظ فيها بمدخل الكاش بعد آخر استعمال له (للعرض القديم Stale عند فشل القراءة)؛
 *   بعدها يُخلى المدخل ([RouterReadCoordinator.sweep]) فلا تتراكم مفاتيح لكل مستخدم فُتح.
 *
 * نوع المورد = الجزء بعد هوية الراوتر في مفتاح الكاش ([UserManSource.readKey]). مورد غير مسجَّل يأخذ [DEFAULT].
 * الكاش للذاكرة فقط ولا يُكتب في Room ولا Firestore (بيانات تشغيلية متغيرة).
 */
object ReadPolicy {
    data class Entry(val ttlMs: Long, val retainMs: Long)

    // أسماء الموارد
    const val OVERVIEW_USERS = "ovusers"
    const val OVERVIEW_SESSIONS = "ovsessions"
    const val LIVE = "live"
    const val USER = "user"
    const val USER_SESSIONS = "usessions"
    /** جلسة مستخدم واحد الحيّة (شاشة مساحة المستخدم): قراءة مرشَّحة على الراوتر لا تمسّ جلسات الآخرين. */
    const val USER_LIVE = "ulive"
    /** عدّادات استهلاك مستخدم واحد من صفه (طلب مرشَّح واحد). */
    const val USER_STATS = "ustats"
    const val PACKAGES = "packages"
    const val LIMITATIONS = "limitations"
    const val USERS_LIST = "userslist"
    /** جلسات مستخدم واحد ضمن نافذة زمنية مرشَّحة على الراوتر (المفتاح يحمل المستخدم والنافذة فلا تختلط نتائج نافذتين). */
    const val USER_SESSIONS_WINDOW = "usessionsw"
    /** سجل UM لمستخدم واحد (كان كاشاً خاصاً خارج المنسّق). */
    const val USER_LOG = "ulog"
    /** نتيجة بحث في سجل UM (مفتاحها يحمل مرشحات المساواة المدفوعة للراوتر): تُقرأ بضغط «بحث» فقط. */
    const val LOG_SEARCH = "logsearch"
    /** إجمالي صفوف UM Log لمؤشر Overview (عدد فقط، لا صفوف محفوظة): قراءة خلفية بنافذة طويلة لأن قراءة السجل كاملاً ثقيلة. */
    const val LOG_COUNT = "logcount"
    /** حالة كل مستخدم العامة من كل إسنادات الباقات (قراءة واحدة بلا تصفية) لفلاتر القائمة. */
    const val ASSIGNMENTS = "assignments"

    // Smart Network Discovery: أربعة جداول شبكة للقراءة فقط. نوافذ أطول من الجلسات الحية لأن الهدف لقطة أجهزة لا مراقبة لحظية
    const val ND_ARP = "nd_arp"
    const val ND_LEASE = "nd_lease"
    const val ND_BRIDGE = "nd_bridge"
    const val ND_NEIGHBOR = "nd_neighbor"

    private const val MINUTE = 60_000L

    val DEFAULT = Entry(ttlMs = 5_000L, retainMs = 2 * MINUTE)

    private val table: Map<String, Entry> = mapOf(
        // مستخدمون + باقات + فترات + ساعة الراوتر: يتغير بالكتابة (تُبطله الوسوم) وبتغيّر الحالة، فنافذة قصيرة
        OVERVIEW_USERS to Entry(ttlMs = 10_000L, retainMs = 5 * MINUTE),
        // سجل الجلسات: الأثقل؛ حياة الجلسة تتغير باستمرار لكن إعادة قراءته أغلى، فنافذة أطول قليلاً
        OVERVIEW_SESSIONS to Entry(ttlMs = 15_000L, retainMs = 5 * MINUTE),
        // الجلسات الحية: أسرع تغيراً؛ الاستطلاع الدوري يمرّر cacheMs بنفسه، وهذه نافذة الدمج الافتراضية
        LIVE to Entry(ttlMs = 4_000L, retainMs = 2 * MINUTE),
        // لقطة مستخدم واحد وجلساته: مفتاح لكل مستخدم فيُخلى بعد دقيقتين من آخر استعمال
        USER to Entry(ttlMs = 10_000L, retainMs = 2 * MINUTE),
        USER_SESSIONS to Entry(ttlMs = 10_000L, retainMs = 2 * MINUTE),
        USER_LIVE to Entry(ttlMs = 4_000L, retainMs = 2 * MINUTE),
        USER_STATS to Entry(ttlMs = 10_000L, retainMs = 2 * MINUTE),
        USER_SESSIONS_WINDOW to Entry(ttlMs = 10_000L, retainMs = 2 * MINUTE),
        // نافذة السجل كما كانت في المستودع (30 ثانية): أغلى قراءة فردية وأبطأ تغيّراً
        USER_LOG to Entry(ttlMs = 30_000L, retainMs = 2 * MINUTE),
        LOG_SEARCH to Entry(ttlMs = 30_000L, retainMs = 2 * MINUTE),
        LOG_COUNT to Entry(ttlMs = 90_000L, retainMs = 10 * MINUTE),
        // تعريفات الباقات والحدود: تتغير بالكتابة فقط (وسم PROFILES) أو من خارج التطبيق، فنافذة معتدلة
        PACKAGES to Entry(ttlMs = 10_000L, retainMs = 5 * MINUTE),
        LIMITATIONS to Entry(ttlMs = 10_000L, retainMs = 5 * MINUTE),
        USERS_LIST to Entry(ttlMs = 10_000L, retainMs = 5 * MINUTE),
        ASSIGNMENTS to Entry(ttlMs = 15_000L, retainMs = 5 * MINUTE),
        ND_ARP to Entry(ttlMs = 15_000L, retainMs = 3 * MINUTE),
        ND_LEASE to Entry(ttlMs = 20_000L, retainMs = 3 * MINUTE),
        ND_BRIDGE to Entry(ttlMs = 20_000L, retainMs = 3 * MINUTE),
        // الجيران يتغيّرون ببطء (إعلانات دورية)
        ND_NEIGHBOR to Entry(ttlMs = 60_000L, retainMs = 5 * MINUTE)
    )

    fun entry(resource: String): Entry = table[resource] ?: DEFAULT
    fun ttlMs(resource: String): Long = entry(resource).ttlMs
    fun retainMs(resource: String): Long = entry(resource).retainMs

    /** كل الموارد المسجَّلة (للتوثيق والاختبار). */
    fun registered(): Map<String, Entry> = table
}
