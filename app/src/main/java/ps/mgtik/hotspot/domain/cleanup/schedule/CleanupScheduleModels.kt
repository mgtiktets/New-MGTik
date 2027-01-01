package ps.mgtik.hotspot.domain.cleanup.schedule

import kotlinx.serialization.Serializable
import ps.mgtik.hotspot.domain.cleanup.CleanupScope
import ps.mgtik.hotspot.domain.cleanup.CleanupTarget
import ps.mgtik.hotspot.domain.cleanup.FilterGroup

@Serializable
enum class ScheduleKind { DAILY, WEEKLY, MONTHLY, INTERVAL, ONCE }

@Serializable
enum class RunStatus { SUCCESS, PARTIAL, FAILED, NOTHING_TO_DO, SKIPPED_OFFLINE, SKIPPED_LIMIT, SKIPPED_BUSY, MISSED }

@Serializable
enum class RunTrigger { SCHEDULED, MANUAL }

/**
 * مهمة تنظيف مستقلة بكل ما تحتاجه (النوع، الفلتر، الحماية، التوقيت). لا تتشارك مجدولتان أي إعداد.
 * التوقيت بتوقيت الجهاز: [startDate] (yyyy-MM-dd) و[hour]:[minute]. الحقول بعد [enabled] حالة تشغيل يكتبها المنفّذ فقط.
 * ROUTER_LOGS: الفلتر غير مستعمل (المسح كامل)، و[minEntries] = أدنى عدد سطور ليُنفَّذ المسح.
 */
@Serializable
data class CleanupSchedule(
    val id: String,
    val scope: CleanupScope,
    val name: String,
    val target: CleanupTarget,
    val filter: FilterGroup = FilterGroup(),
    val protectedUsernames: String = "",
    val protectedProfiles: String = "",
    val kind: ScheduleKind = ScheduleKind.DAILY,
    val startDate: String = "",
    val hour: Int = 3,
    val minute: Int = 0,
    /** ISO 1=الاثنين … 7=الأحد (أسبوعي). */
    val weekdays: Set<Int> = emptySet(),
    /** 1..31 (شهري)؛ في شهر أقصر يُنفَّذ في آخر يوم منه. */
    val dayOfMonth: Int = 1,
    val intervalMinutes: Long = 1440,
    val enabled: Boolean = true,
    /** سقف أمان: مطابقة أكثر من هذا العدد لا تُحذف تلقائياً وتُسجَّل «تجاوز الحد». */
    val maxItems: Int = 200,
    val minEntries: Int = 1,
    /** لحظة التفعيل/آخر تعديل توقيت: لا تُعوَّض مواعيد قبلها. */
    val anchorMillis: Long = 0L,
    // ── حالة التشغيل ──
    val lastDoneSlot: Long = 0L,
    val attemptSlot: Long = 0L,
    val attempts: Int = 0,
    val noteLoggedSlot: Long = 0L,
    val lastRunMillis: Long = 0L,
    val lastStatus: RunStatus? = null,
    val lastMessage: String = ""
)

/** سجل تنفيذ واحد. [processed] = ما حُذف فعلاً (والمتحقق منه)، [matched] = المطابق للفلتر، [failed] = فشل/غير مؤكد. */
@Serializable
data class ScheduleRun(
    val scheduleId: String,
    val startedAtMillis: Long,
    val finishedAtMillis: Long,
    val slot: Long = 0L,
    val trigger: RunTrigger,
    val status: RunStatus,
    val matched: Int = 0,
    val processed: Int = 0,
    val failed: Int = 0,
    val message: String = ""
)

enum class ScheduleIssue { NAME_EMPTY, TARGET_NOT_FOR_SCOPE, FILTER_INVALID, START_DATE_INVALID, WEEKDAYS_EMPTY, DAY_OF_MONTH_INVALID, INTERVAL_INVALID, TIME_INVALID, ONCE_IN_PAST, LIMIT_INVALID, LOG_SCHEDULE_DISABLED }
