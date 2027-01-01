package ps.mgtik.hotspot.domain.cleanup.schedule

import ps.mgtik.hotspot.domain.model.NotificationLevel

/** منفذ إبلاغ نتائج تنفيذ مجدولات Cleanup لمركز الإشعارات (قابل للاختبار بلا Android). التطبيق لا يرمي. */
interface CleanupEventSink {
    suspend fun scheduledRun(scheduleId: String, scheduleName: String, run: ScheduleRun)
}

object NoopCleanupEventSink : CleanupEventSink {
    override suspend fun scheduledRun(scheduleId: String, scheduleName: String, run: ScheduleRun) = Unit
}

/** أي نتائج التنفيذ المجدول تستحق إشعاراً وبأي مستوى؛ null = لا إشعار (روتيني/مؤقت). التنفيذ اليدوي لا يُبلَّغ عنه. */
object CleanupEventPlan {
    fun levelFor(run: ScheduleRun): NotificationLevel? {
        if (run.trigger != RunTrigger.SCHEDULED) return null
        return when (run.status) {
            RunStatus.SUCCESS -> NotificationLevel.SUCCESS
            RunStatus.PARTIAL, RunStatus.MISSED, RunStatus.SKIPPED_LIMIT -> NotificationLevel.WARNING
            RunStatus.FAILED -> NotificationLevel.ERROR
            RunStatus.NOTHING_TO_DO, RunStatus.SKIPPED_OFFLINE, RunStatus.SKIPPED_BUSY -> null
        }
    }
}
