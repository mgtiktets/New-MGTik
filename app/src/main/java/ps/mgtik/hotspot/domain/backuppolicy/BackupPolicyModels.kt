package ps.mgtik.hotspot.domain.backuppolicy

import kotlinx.serialization.Serializable
import ps.mgtik.hotspot.domain.routerbackup.RouterBackupRules

/**
 * أنواع النسخ الثلاثة المنفصلة. UM_DATABASE = قاعدة User Manager (.umb، تُحفظ مشفّرة على الجهاز)،
 * ROUTER_BINARY = `/system backup save` (.backup)، ROUTER_SCRIPT = `/export` (.rsc). [tag] يدخل في أسماء الملفات.
 */
@Serializable
enum class BackupKind(val extension: String, val tag: String) {
    UM_DATABASE("umb", "um"),
    ROUTER_BINARY("backup", "cfg"),
    ROUTER_SCRIPT("rsc", "rsc");

    val domain: BackupDomain get() = if (this == UM_DATABASE) BackupDomain.USER_MANAGER else BackupDomain.ROUTER_CONFIG
    val isRouterFile: Boolean get() = this != UM_DATABASE
}

/** المجالان اللذان يُحمَيان: لكل مجال آلية إنشاء وتخزين واستعادة مختلفة. */
enum class BackupDomain { USER_MANAGER, ROUTER_CONFIG }

/** أين توجد نسخة: ذاكرة الراوتر، مجلد على الهاتف يختاره المستخدم، أو مخزن التطبيق المشفّر (نسخ UM فقط). */
@Serializable
enum class CopyLocation { ROUTER, LOCAL_FOLDER, DEVICE_VAULT }

@Serializable
enum class PolicyFrequency { MANUAL, DAILY, WEEKLY, MONTHLY, INTERVAL, ONCE }

/**
 * التوقيت بتوقيت الجهاز. [startDate] (yyyy-MM-dd): اختياري إلا في ONCE؛ فارغ = من لحظة التفعيل.
 * [weekdays] ISO 1=الاثنين … 7=الأحد. [dayOfMonth] في شهر أقصر يُنفَّذ آخر يوم منه.
 */
@Serializable
data class PolicySchedule(
    val frequency: PolicyFrequency = PolicyFrequency.DAILY,
    val startDate: String = "",
    val hour: Int = 3,
    val minute: Int = 0,
    val weekdays: Set<Int> = emptySet(),
    val dayOfMonth: Int = 1,
    val intervalMinutes: Long = 1440
)

/**
 * وجهة الراوتر (لنسخ .backup/.rsc فقط). [storage] = وحدة التخزين ("" = الجذر؛ flash/usb1…)، [subfolder] = مجلد اختياري داخلها (أجزاء بـ «/»).
 * نسخ User Manager لا تُحفظ على الراوتر: تُنزَّل فوراً إلى المخزن المشفّر على الجهاز، وملفها على الراوتر مؤقت يُحذف بعد التحقق.
 */
@Serializable
data class RouterDestination(val enabled: Boolean = true, val storage: String = "", val subfolder: String = "") {
    val directory: String get() = listOf(storage.trim('/'), subfolder.trim('/')).filter { it.isNotBlank() }.joinToString("/")
}

/** وجهة الهاتف: مجلد اختاره المستخدم (SAF). [treeUri] نص Uri الشجرة، [label] اسم للعرض. */
@Serializable
data class LocalDestination(val enabled: Boolean = false, val treeUri: String = "", val label: String = "")

@Serializable
data class BackupDestinations(val router: RouterDestination = RouterDestination(), val local: LocalDestination = LocalDestination())

/** الاحتفاظ لكل (نوع، وجهة) على حدة: أحدث [keepLast] نسخة، وما تجاوز [keepDays] يوماً (0 = بلا حدّ عمر). أحدث نسخة سليمة لا تُحذف أبداً. */
@Serializable
data class PolicyRetention(val keepLast: Int = 7, val keepDays: Int = 0)

@Serializable
data class PolicyOptions(
    /** .rsc: تضمين الأسرار (كلمات السر). افتراضياً لا. */
    val includeSensitive: Boolean = false
)

@Serializable
enum class PolicyRunStatus { SUCCESS, PARTIAL, FAILED, SKIPPED_OFFLINE, SKIPPED_BUSY, MISSED }

@Serializable
enum class PolicyTrigger { SCHEDULED, MANUAL }

/**
 * سياسة نسخ احتياطي كاملة: ماذا (kinds) + أين (destinations) + متى (schedule) + كم نحتفظ (retention).
 * الحقول بعد [enabled] حالة تشغيل يكتبها المنفّذ فقط.
 */
@Serializable
data class BackupPolicy(
    val id: String,
    val name: String,
    val templateId: String = "",
    val kinds: Set<BackupKind> = setOf(BackupKind.UM_DATABASE, BackupKind.ROUTER_BINARY),
    val destinations: BackupDestinations = BackupDestinations(),
    val schedule: PolicySchedule = PolicySchedule(),
    val retention: PolicyRetention = PolicyRetention(),
    val options: PolicyOptions = PolicyOptions(),
    val enabled: Boolean = true,
    /** لحظة التفعيل/آخر تعديل توقيت: لا تُعوَّض مواعيد قبلها. */
    val anchorMillis: Long = 0L,
    val createdAtMillis: Long = 0L,
    val lastDoneSlot: Long = 0L,
    val attemptSlot: Long = 0L,
    val attempts: Int = 0,
    val noteLoggedSlot: Long = 0L,
    val lastRunMillis: Long = 0L,
    val lastStatus: PolicyRunStatus? = null,
    val lastMessage: String = ""
) {
    val isScheduled: Boolean get() = schedule.frequency != PolicyFrequency.MANUAL
}

/** نتيجة نسخة واحدة في وجهة واحدة. الاسم والحجم للنسخة الناجحة، [error] للفاشلة. */
@Serializable
data class CopyOutcome(
    val kind: BackupKind,
    val location: CopyLocation,
    val ok: Boolean,
    val name: String = "",
    val sizeBytes: Long = 0L,
    val error: String = "",
    val rosVersion: String = ""
)

@Serializable
data class PolicyRun(
    val policyId: String,
    val policyName: String,
    val startedAtMillis: Long,
    val finishedAtMillis: Long,
    val slot: Long = 0L,
    val trigger: PolicyTrigger,
    val status: PolicyRunStatus,
    val outcomes: List<CopyOutcome> = emptyList(),
    val message: String = ""
)

enum class PolicyIssue {
    NAME_EMPTY, NO_KIND, NO_DESTINATION, LOCAL_FOLDER_MISSING, SUBFOLDER_INVALID, TIME_INVALID, START_DATE_INVALID,
    WEEKDAYS_EMPTY, DAY_OF_MONTH_INVALID, INTERVAL_INVALID, ONCE_IN_PAST, RETENTION_INVALID
}

object PolicyValidation {
    /** مجلد فرعي مقبول: أجزاء بسيطة بلا «..» ولا رموز تحكم؛ فارغ مقبول. */
    fun isValidSubfolder(sub: String): Boolean {
        val s = sub.trim('/')
        if (s.isEmpty()) return true
        return s.split('/').all { seg -> seg.isNotBlank() && seg != "." && seg != ".." && seg.length <= 40 && RouterBackupRules.isSafeRouterPath(seg) } && s.length <= 100
    }

    fun validate(p: BackupPolicy, nowMillis: Long, zone: java.time.ZoneId): List<PolicyIssue> {
        val out = mutableListOf<PolicyIssue>()
        if (p.name.isBlank()) out += PolicyIssue.NAME_EMPTY
        if (p.kinds.isEmpty()) out += PolicyIssue.NO_KIND
        val needsRouterOrLocal = p.kinds.any { it.isRouterFile }
        if (needsRouterOrLocal && !p.destinations.router.enabled && !p.destinations.local.enabled) out += PolicyIssue.NO_DESTINATION
        if (p.destinations.local.enabled && p.destinations.local.treeUri.isBlank()) out += PolicyIssue.LOCAL_FOLDER_MISSING
        if (!isValidSubfolder(p.destinations.router.subfolder)) out += PolicyIssue.SUBFOLDER_INVALID
        val s = p.schedule
        if (s.frequency != PolicyFrequency.MANUAL) {
            if (s.hour !in 0..23 || s.minute !in 0..59) out += PolicyIssue.TIME_INVALID
            val start = PolicyMath.startDate(p)
            if (s.startDate.isNotBlank() && start == null) out += PolicyIssue.START_DATE_INVALID
            when (s.frequency) {
                PolicyFrequency.WEEKLY -> if (s.weekdays.isEmpty() || s.weekdays.any { it !in 1..7 }) out += PolicyIssue.WEEKDAYS_EMPTY
                PolicyFrequency.MONTHLY -> if (s.dayOfMonth !in 1..31) out += PolicyIssue.DAY_OF_MONTH_INVALID
                PolicyFrequency.INTERVAL -> if (s.intervalMinutes !in 15..(60L * 24 * 90)) out += PolicyIssue.INTERVAL_INVALID
                PolicyFrequency.ONCE -> {
                    if (start == null) { if (PolicyIssue.START_DATE_INVALID !in out) out += PolicyIssue.START_DATE_INVALID }
                    else if (PolicyIssue.TIME_INVALID !in out && PolicyMath.onceMillis(p, zone).let { it != null && it <= nowMillis } && p.lastDoneSlot == 0L) out += PolicyIssue.ONCE_IN_PAST
                }
                else -> Unit
            }
        }
        if (p.retention.keepLast !in 1..500 || p.retention.keepDays !in 0..3650) out += PolicyIssue.RETENTION_INVALID
        return out
    }
}
