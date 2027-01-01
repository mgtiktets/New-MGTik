package ps.mgtik.hotspot.domain.overview

import ps.mgtik.hotspot.domain.model.RouterClockHealth
import ps.mgtik.hotspot.domain.model.RouterLinkState

/**
 * مركز التشخيص (Overview): دوال نقية بلا Android، كلها قابلة للاختبار على JVM.
 * المبدأ: لا حكم بلا دليل. المؤكَّد = قراءة مباشرة تثبت الحالة؛ الاشتباه = نمط غير مباشر؛ المعلوماتي = ملاحظة لا تغيّر الحكم العام.
 */
enum class FindingSeverity { CONFIRMED, SUSPECTED, INFO }

/** ترتيب التعريف = ترتيب العرض داخل الخطورة الواحدة. */
enum class FindingKind {
    ROUTER_NOT_CONFIGURED, ROUTER_DISCONNECTED, ROUTER_UNSTABLE,
    GENERATION_FAILED, QUEUE_FAILED, CLOCK_NOT_SET, CLOCK_DRIFT, BACKUP_FAILED,
    CLOUD_FAILED, LIVE_READ_FAILED,
    HIGH_CPU, LOW_MEMORY, LIVE_DROP,
    HOTSPOT_PARTIAL, LOGS_READ_FAILED, BACKUP_STALE
}

enum class FindingAction {
    OPEN_DIAGNOSTICS, OPEN_ROUTER_SETUP, SYNC_CLOCK, OPEN_GENERATION_HISTORY, OPEN_QUEUE,
    OPEN_BACKUPS, RETRY_REFRESH, OPEN_ACTIVE_USERS, OPEN_LOGS
}

/** [count] = رقم الدليل إن وُجد (عدد الفاشل، نسبة، دقائق…)؛ يفسّره نص الواجهة لكل [kind]. */
data class Finding(
    val kind: FindingKind,
    val severity: FindingSeverity,
    val action: FindingAction,
    val count: Long? = null
)

enum class OverviewVerdict { CHECKING, HEALTHY, ATTENTION, PROBLEM, OFFLINE, NOT_CONFIGURED }

/** عتبات مبدئية بانتظار معايرتها على راوتر حقيقي؛ مجمّعة هنا لتُعدَّل في مكان واحد. */
object DiagnosticsThresholds {
    const val CPU_HIGH_PERCENT = 85
    /** عدد نبضات متتالية (نبضة/10ث) ≈ دقيقة. */
    const val CPU_HIGH_STREAK = 6
    const val FREE_MEM_LOW_PERCENT = 10
    const val MEM_LOW_STREAK = 6
    const val DRIFT_MIN_SECONDS = 60L
    const val BACKUP_STALE_DAYS = 7L
    const val RECONNECTS_FOR_UNSTABLE = 3
    /** هبوط المتصلين: قراءتان حيّتان متتاليتان ≤ نصف خط الأساس، وخط الأساس ≥ هذا العدد. */
    const val DROP_MIN_BASELINE = 10
    const val DROP_RATIO = 0.5
    const val DROP_CONFIRM_READS = 2
}

/**
 * مدخلات التقييم. null = «لم يُقرأ بعد/غير معروف»، ولا يُعامل أبداً كصفر أو سليم (يُتخطّى الحكم).
 */
data class DiagnosticsInput(
    val link: RouterLinkState,
    val unstable: Boolean = false,
    val reconnectCount: Int = 0,
    val cpuHighStreak: Int = 0,
    val memLowStreak: Int = 0,
    val freeMemPercent: Int? = null,
    val clockHealth: RouterClockHealth? = null,
    val driftSeconds: Long? = null,
    val failedGenerations: Int? = null,
    val exhaustedQueueCommands: Int? = null,
    val backupsLoaded: Boolean = false,
    val backupFailedAfterLastSuccess: Boolean = false,
    val lastBackupSuccessMillis: Long? = null,
    val nowMillis: Long = 0L,
    val failedCloudSections: Int = 0,
    val liveReadFailed: Boolean = false,
    val hotspotPartial: Boolean = false,
    val logsReadFailed: Boolean = false,
    val liveDropFromBaseline: Int? = null
)

object OverviewDiagnostics {

    fun evaluate(i: DiagnosticsInput): List<Finding> {
        val out = ArrayList<Finding>()
        val connected = i.link == RouterLinkState.CONNECTED

        when (i.link) {
            RouterLinkState.NOT_CONFIGURED ->
                out += Finding(FindingKind.ROUTER_NOT_CONFIGURED, FindingSeverity.CONFIRMED, FindingAction.OPEN_ROUTER_SETUP)
            RouterLinkState.DISCONNECTED ->
                out += Finding(FindingKind.ROUTER_DISCONNECTED, FindingSeverity.CONFIRMED, FindingAction.OPEN_DIAGNOSTICS)
            else -> Unit
        }
        if (i.unstable || i.reconnectCount >= DiagnosticsThresholds.RECONNECTS_FOR_UNSTABLE)
            if (i.link != RouterLinkState.NOT_CONFIGURED)
                out += Finding(FindingKind.ROUTER_UNSTABLE, FindingSeverity.CONFIRMED, FindingAction.OPEN_DIAGNOSTICS, i.reconnectCount.toLong())

        // قراءات محلية (Room) تصحّ حتى والراوتر منقطع
        if ((i.failedGenerations ?: 0) > 0)
            out += Finding(FindingKind.GENERATION_FAILED, FindingSeverity.CONFIRMED, FindingAction.OPEN_GENERATION_HISTORY, i.failedGenerations!!.toLong())
        if ((i.exhaustedQueueCommands ?: 0) > 0)
            out += Finding(FindingKind.QUEUE_FAILED, FindingSeverity.CONFIRMED, FindingAction.OPEN_QUEUE, i.exhaustedQueueCommands!!.toLong())
        if (i.backupsLoaded) {
            if (i.backupFailedAfterLastSuccess)
                out += Finding(FindingKind.BACKUP_FAILED, FindingSeverity.CONFIRMED, FindingAction.OPEN_BACKUPS)
            else if (i.lastBackupSuccessMillis != null && i.nowMillis > 0) {
                val days = (i.nowMillis - i.lastBackupSuccessMillis) / 86_400_000L
                if (days >= DiagnosticsThresholds.BACKUP_STALE_DAYS)
                    out += Finding(FindingKind.BACKUP_STALE, FindingSeverity.INFO, FindingAction.OPEN_BACKUPS, days)
            }
        }
        if (i.failedCloudSections > 0)
            out += Finding(FindingKind.CLOUD_FAILED, FindingSeverity.CONFIRMED, FindingAction.RETRY_REFRESH, i.failedCloudSections.toLong())

        // ما يخص الراوتر نفسه: لا يُحكم به إلا مع اتصال حيّ (وإلا فبياناته قديمة)
        if (connected) {
            when (i.clockHealth) {
                RouterClockHealth.NOT_SET -> out += Finding(FindingKind.CLOCK_NOT_SET, FindingSeverity.CONFIRMED, FindingAction.SYNC_CLOCK)
                RouterClockHealth.DRIFT ->
                    if (i.driftSeconds != null && kotlin.math.abs(i.driftSeconds) >= DiagnosticsThresholds.DRIFT_MIN_SECONDS)
                        out += Finding(FindingKind.CLOCK_DRIFT, FindingSeverity.CONFIRMED, FindingAction.SYNC_CLOCK, kotlin.math.abs(i.driftSeconds))
                else -> Unit
            }
            if (i.liveReadFailed)
                out += Finding(FindingKind.LIVE_READ_FAILED, FindingSeverity.SUSPECTED, FindingAction.RETRY_REFRESH)
            if (i.cpuHighStreak >= DiagnosticsThresholds.CPU_HIGH_STREAK)
                out += Finding(FindingKind.HIGH_CPU, FindingSeverity.SUSPECTED, FindingAction.OPEN_ACTIVE_USERS, i.cpuHighStreak.toLong())
            if (i.memLowStreak >= DiagnosticsThresholds.MEM_LOW_STREAK && i.freeMemPercent != null)
                out += Finding(FindingKind.LOW_MEMORY, FindingSeverity.SUSPECTED, FindingAction.OPEN_DIAGNOSTICS, i.freeMemPercent.toLong())
            if (i.liveDropFromBaseline != null)
                out += Finding(FindingKind.LIVE_DROP, FindingSeverity.SUSPECTED, FindingAction.OPEN_ACTIVE_USERS, i.liveDropFromBaseline.toLong())
            if (i.hotspotPartial)
                out += Finding(FindingKind.HOTSPOT_PARTIAL, FindingSeverity.INFO, FindingAction.RETRY_REFRESH)
            if (i.logsReadFailed)
                out += Finding(FindingKind.LOGS_READ_FAILED, FindingSeverity.INFO, FindingAction.OPEN_LOGS)
        }
        return out.sortedWith(compareBy({ it.severity.ordinal }, { it.kind.ordinal }))
    }

    /**
     * الحكم العام. [hasLiveReading] = وصلت قراءة ناجحة واحدة على الأقل من الراوتر؛ قبلها لا يُقال «سليمة».
     * المعلوماتي لا يغيّر الحكم.
     */
    fun verdict(link: RouterLinkState, findings: List<Finding>, hasLiveReading: Boolean): OverviewVerdict = when {
        link == RouterLinkState.NOT_CONFIGURED -> OverviewVerdict.NOT_CONFIGURED
        link == RouterLinkState.DISCONNECTED -> OverviewVerdict.OFFLINE
        findings.any { it.severity == FindingSeverity.CONFIRMED } -> OverviewVerdict.PROBLEM
        link == RouterLinkState.CONNECTING || !hasLiveReading -> OverviewVerdict.CHECKING
        findings.any { it.severity == FindingSeverity.SUSPECTED } -> OverviewVerdict.ATTENTION
        else -> OverviewVerdict.HEALTHY
    }
}

/** عدّاد تتابع: يزيد مع كل عينة تحقق الشرط ويصفَّر بأول عينة لا تحققه. */
class StreakCounter(private val predicate: (Int) -> Boolean) {
    var streak: Int = 0
        private set
    fun feed(sample: Int): Int { streak = if (predicate(sample)) streak + 1 else 0; return streak }
    fun reset() { streak = 0 }
}

/**
 * كاشف هبوط المتصلين. يحتفظ بخط أساس = أعلى عدد حيّ حديث؛ يُعلن الهبوط فقط بعد [DiagnosticsThresholds.DROP_CONFIRM_READS]
 * قراءات حيّة متتالية دون النصف، وينتهي بعودة العدد فوقه. لا يعمل على بيانات مخزَّنة (المستدعي يمرّر الحيّة فقط).
 */
class LiveDropTracker {
    private var baseline = 0
    private var lowReads = 0
    /** العدد الأساس الذي حصل الهبوط عنه، أو null. */
    var dropFrom: Int? = null
        private set

    fun onLiveCount(count: Int) {
        val low = baseline >= DiagnosticsThresholds.DROP_MIN_BASELINE && count <= baseline * DiagnosticsThresholds.DROP_RATIO
        if (low) {
            lowReads++
            if (lowReads >= DiagnosticsThresholds.DROP_CONFIRM_READS) dropFrom = baseline
        } else {
            lowReads = 0
            dropFrom = null
            baseline = if (count >= baseline) count else (baseline * 0.9 + count * 0.1).toInt().coerceAtLeast(count)
        }
    }

    fun reset() { baseline = 0; lowReads = 0; dropFrom = null }
}

/** إجراءات سريعة سياقية: أقصى [MAX] تتبدل بحسب النتائج، ثم تُكمَّل بالمعتاد. */
enum class QuickAction {
    DIAGNOSE_CONNECTION, SETUP_ROUTER, SYNC_CLOCK, RESUME_GENERATION, OPEN_QUEUE, BACKUP_NOW, REFRESH,
    ACTIVE_SESSIONS, CREATE_USER, GENERATE_CARDS, SYNC_USERS, OPEN_LOGS
}

object ContextualActions {
    const val MAX = 4
    private val routine = listOf(QuickAction.CREATE_USER, QuickAction.GENERATE_CARDS, QuickAction.ACTIVE_SESSIONS, QuickAction.SYNC_USERS)

    fun pick(findings: List<Finding>): List<QuickAction> {
        val fromFindings = findings.mapNotNull {
            when (it.action) {
                FindingAction.OPEN_DIAGNOSTICS -> QuickAction.DIAGNOSE_CONNECTION
                FindingAction.OPEN_ROUTER_SETUP -> QuickAction.SETUP_ROUTER
                FindingAction.SYNC_CLOCK -> QuickAction.SYNC_CLOCK
                FindingAction.OPEN_GENERATION_HISTORY -> QuickAction.RESUME_GENERATION
                FindingAction.OPEN_QUEUE -> QuickAction.OPEN_QUEUE
                FindingAction.OPEN_BACKUPS -> QuickAction.BACKUP_NOW
                FindingAction.RETRY_REFRESH -> QuickAction.REFRESH
                FindingAction.OPEN_ACTIVE_USERS -> QuickAction.ACTIVE_SESSIONS
                FindingAction.OPEN_LOGS -> QuickAction.OPEN_LOGS
            }
        }
        return (fromFindings + routine).distinct().take(MAX)
    }
}
