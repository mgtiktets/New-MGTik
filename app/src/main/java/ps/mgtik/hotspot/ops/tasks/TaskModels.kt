package ps.mgtik.hotspot.ops.tasks

import ps.mgtik.hotspot.ops.core.JobHealth

/**
 * نماذج مركز المهام: **عرض فقط**. لا جدول ولا إعداد ولا حالة تُحفظ هنا؛ كل [UnifiedTask] تُشتق عند الطلب من مصدرها الفعلي
 * (متجر الوحدة المالكة، أو `/system scheduler` على الراوتر). ما لا يقدّمه المصدر يبقى null/غير متاح ولا يُخمَّن.
 */
enum class TaskGroup { APP, MODULE, ROUTER }

enum class TaskOwner(val group: TaskGroup) {
    OFFLINE_SYNC(TaskGroup.APP),
    USAGE_COLLECT(TaskGroup.APP),
    BACKUP_POLICY(TaskGroup.MODULE),
    UM_AUTO_BACKUP(TaskGroup.MODULE),
    LOCAL_DB_BACKUP(TaskGroup.MODULE),
    CLEANUP_UM(TaskGroup.MODULE),
    CLEANUP_ROUTER(TaskGroup.MODULE),
    TERMINAL(TaskGroup.MODULE),
    /** مراقبة الشبكة في الخلفية (مركز الشبكة)، ضمن خدمة الإشعار الدائم. */
    NETWORK_MONITOR(TaskGroup.MODULE),
    /** جدولة على الراوتر أنشأها قسم «السكربتات» في التطبيق (`mgtik-run-*`): تظهر مرة واحدة هنا لا كمهمة خارجية. */
    ROUTER_SCRIPT(TaskGroup.MODULE),
    ROUTER_EXTERNAL(TaskGroup.ROUTER)
}

/** حالة التنفيذ الحالية. WAITING = حان موعدها ولم تُنفَّذ بعد. UNAVAILABLE = المصدر لا يقدّم حالة تنفيذ. */
enum class TaskState { RUNNING, WAITING, SUCCEEDED, PARTIAL, FAILED, SKIPPED, NEVER_RAN, UNAVAILABLE }

enum class TaskOutcome { SUCCESS, PARTIAL, FAILED, SKIPPED, MISSED, CANCELLED, RUNNING }

/** سطر من سجل التنفيذ الحقيقي للوحدة المالكة. */
data class TaskRun(val atMs: Long, val outcome: TaskOutcome, val message: String = "", val manual: Boolean = false)

sealed interface Cadence {
    data class Daily(val hour: Int, val minute: Int) : Cadence
    data class Weekly(val days: Set<Int>, val hour: Int, val minute: Int) : Cadence
    data class Monthly(val day: Int, val hour: Int, val minute: Int) : Cadence
    data class EveryMinutes(val minutes: Long) : Cadence
    data class Once(val date: String, val hour: Int, val minute: Int) : Cadence
    /** كما يعيدها الراوتر (`interval` و`start-time`). */
    data class Router(val interval: String, val startTime: String, val startDate: String) : Cadence
}

sealed interface NextRun {
    /** لحظة على ساعة الهاتف؛ التنفيذ الفعلي قد يتأخر (دورة WorkManager وDoze). */
    data class At(val ms: Long) : NextRun
    /** نص بتوقيت الراوتر كما هو، دون تحويل. */
    data class RouterClock(val text: String) : NextRun
    /** حان الموعد ولم يُنفَّذ. */
    data class Overdue(val sinceMs: Long?) : NextRun
    /** معطّلة أو منتهية. */
    data object None : NextRun
    data object Unavailable : NextRun
}

/** معلومات إضافية خاصة بمهام RouterOS. */
data class RouterTaskInfo(
    val runCount: Long?,
    val scriptName: String?,
    /** `last-started` للسكربت المرتبط: قد يكون تشغيلاً يدوياً لا من المجدول. */
    val scriptLastStarted: String?
)

/** وجهة إعدادات المهمة في وحدتها المالكة. */
sealed interface TaskLink {
    data object OfflineQueue : TaskLink
    data object UsageStats : TaskLink
    data object BackupPolicies : TaskLink
    data object UmBackupTool : TaskLink
    data object LocalDbBackup : TaskLink
    data class Cleanup(val router: Boolean) : TaskLink
    data object TerminalSchedules : TaskLink
    data object NetworkCenter : TaskLink
    data object Scripts : TaskLink
    /** مهمة خارجية: يُدرج أمر عرض في محرر الطرفية (لا يُنفَّذ تلقائياً). */
    data class RouterTerminal(val command: String) : TaskLink
}

data class UnifiedTask(
    val key: String,
    val owner: TaskOwner,
    /** null = العنوان الافتراضي للوحدة (تحدده الواجهة). */
    val title: String?,
    /** وصف قصير من بيانات المصدر نفسه (أنواع النسخ، هدف التنظيف، تعليق الراوتر…). */
    val detail: String? = null,
    val enabled: Boolean,
    val cadence: Cadence? = null,
    val nextRun: NextRun,
    /** آخر تنفيذ فعلي (لا يشمل التخطي لعدم الاتصال ولا المواعيد الفائتة). */
    val lastRun: TaskRun? = null,
    /** وقت آخر تنفيذ معروف دون نتيجة محفوظة. */
    val lastRunUnknownResultMs: Long? = null,
    val state: TaskState,
    /** الأحدث أولاً؛ فارغ = لا سجل متاح. */
    val history: List<TaskRun> = emptyList(),
    /** الأمر/الإجراء بعد تنقية الأسرار. */
    val action: String? = null,
    val disabledReason: String? = null,
    val router: RouterTaskInfo? = null,
    /** صحة العامل الخلفي الذي ينفّذ هذا النوع، إن كانت تستحق الانتباه. */
    val workerWarning: JobHealth? = null,
    val link: TaskLink
) {
    val needsAttention: Boolean
        get() = state == TaskState.FAILED || state == TaskState.PARTIAL || (enabled && state == TaskState.WAITING) ||
            (enabled && workerWarning != null) || disabledReason != null
}

object TaskOrdering {
    private fun rank(t: UnifiedTask): Int = when {
        t.state == TaskState.RUNNING -> 0
        t.needsAttention -> 1
        t.enabled -> 2
        else -> 3
    }

    fun sort(tasks: List<UnifiedTask>): List<UnifiedTask> = tasks.sortedWith(
        compareBy<UnifiedTask> { rank(it) }
            .thenBy { (it.nextRun as? NextRun.At)?.ms ?: Long.MAX_VALUE }
            .thenBy { it.owner.ordinal }
            .thenBy { it.title.orEmpty().lowercase() }
    )
}
