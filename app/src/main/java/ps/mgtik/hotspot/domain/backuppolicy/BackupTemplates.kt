package ps.mgtik.hotspot.domain.backuppolicy

import kotlinx.serialization.Serializable

/**
 * قالب نسخ: يحدد ماذا ومتى وكم نحتفظ (والخيارات) دون وجهة؛ الوجهة تُختار عند الإنشاء. القوالب الجاهزة ([builtIn]=true) أسماؤها
 * وأوصافها من الموارد حسب [id]، وقوالب المستخدم لها [name] صريح. القالب لا يحمل حالة تشغيل ولا مواعيد منجزة.
 */
@Serializable
data class BackupTemplate(
    val id: String,
    val name: String = "",
    val builtIn: Boolean = false,
    val kinds: Set<BackupKind>,
    val schedule: PolicySchedule,
    val retention: PolicyRetention,
    val options: PolicyOptions = PolicyOptions(),
    /** قالب المستخدم يحفظ أيضاً اختيار الوجهة. القوالب الجاهزة تترك الوجهة للافتراض. */
    val destinations: BackupDestinations? = null
)

object BackupTemplates {
    const val DAILY = "daily"
    const val WEEKLY = "weekly"
    const val MONTHLY = "monthly"
    const val PRE_CHANGE = "pre-change"
    const val UM_FREQUENT = "um-frequent"

    /** كل القوالب الجاهزة تُنشأ بلا ضبط يدوي: اختيار قالب + وجهة يكفي. */
    val builtIn: List<BackupTemplate> = listOf(
        BackupTemplate(
            DAILY, builtIn = true,
            kinds = setOf(BackupKind.UM_DATABASE, BackupKind.ROUTER_BINARY),
            schedule = PolicySchedule(PolicyFrequency.DAILY, hour = 3, minute = 0),
            retention = PolicyRetention(keepLast = 7)
        ),
        BackupTemplate(
            WEEKLY, builtIn = true,
            kinds = setOf(BackupKind.UM_DATABASE, BackupKind.ROUTER_BINARY, BackupKind.ROUTER_SCRIPT),
            schedule = PolicySchedule(PolicyFrequency.WEEKLY, hour = 3, minute = 30, weekdays = setOf(5)),
            retention = PolicyRetention(keepLast = 5)
        ),
        BackupTemplate(
            MONTHLY, builtIn = true,
            kinds = setOf(BackupKind.UM_DATABASE, BackupKind.ROUTER_BINARY, BackupKind.ROUTER_SCRIPT),
            schedule = PolicySchedule(PolicyFrequency.MONTHLY, hour = 4, minute = 0, dayOfMonth = 1),
            retention = PolicyRetention(keepLast = 12)
        ),
        BackupTemplate(
            PRE_CHANGE, builtIn = true,
            kinds = setOf(BackupKind.UM_DATABASE, BackupKind.ROUTER_BINARY, BackupKind.ROUTER_SCRIPT),
            schedule = PolicySchedule(PolicyFrequency.MANUAL),
            retention = PolicyRetention(keepLast = 5)
        ),
        BackupTemplate(
            UM_FREQUENT, builtIn = true,
            kinds = setOf(BackupKind.UM_DATABASE),
            schedule = PolicySchedule(PolicyFrequency.INTERVAL, intervalMinutes = 6 * 60),
            retention = PolicyRetention(keepLast = 12)
        )
    )

    fun find(id: String, user: List<BackupTemplate>): BackupTemplate? = builtIn.firstOrNull { it.id == id } ?: user.firstOrNull { it.id == id }

    /** يبني سياسة جديدة من قالب. [defaults] = الوجهة المفضّلة (قالب المستخدم يحمل وجهته الخاصة). المرجع الزمني يبدأ عند [now]. */
    fun toPolicy(t: BackupTemplate, policyId: String, name: String, now: Long, defaults: BackupDestinations): BackupPolicy = BackupPolicy(
        id = policyId, name = name, templateId = t.id, kinds = t.kinds, destinations = t.destinations ?: defaults,
        schedule = t.schedule, retention = t.retention, options = t.options, enabled = true, anchorMillis = now, createdAtMillis = now
    )

    /** يحفظ سياسة كقالب مستخدم (بلا أي حالة تشغيل). الاسم نفسه يستبدل القالب القديم عبر [upsert]. */
    fun fromPolicy(p: BackupPolicy, templateId: String, name: String): BackupTemplate = BackupTemplate(
        id = templateId, name = name.trim(), builtIn = false, kinds = p.kinds, schedule = p.schedule, retention = p.retention, options = p.options, destinations = p.destinations
    )

    fun upsert(list: List<BackupTemplate>, t: BackupTemplate): List<BackupTemplate> =
        list.filterNot { it.id == t.id || it.name.equals(t.name, ignoreCase = true) } + t

    fun remove(list: List<BackupTemplate>, id: String): List<BackupTemplate> = list.filterNot { it.id == id }
}
