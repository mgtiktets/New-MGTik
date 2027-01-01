package ps.mgtik.hotspot.data.cleanup.schedule

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import ps.mgtik.hotspot.R
import ps.mgtik.hotspot.domain.cleanup.schedule.CleanupEventPlan
import ps.mgtik.hotspot.domain.cleanup.schedule.CleanupEventSink
import ps.mgtik.hotspot.domain.cleanup.schedule.RunStatus
import ps.mgtik.hotspot.domain.cleanup.schedule.ScheduleRun
import ps.mgtik.hotspot.domain.model.NotificationSource
import ps.mgtik.hotspot.domain.model.NotificationTarget
import ps.mgtik.hotspot.domain.notification.AppEvent
import ps.mgtik.hotspot.domain.repository.INotificationPublisher
import javax.inject.Inject
import javax.inject.Singleton

/** CleanupNotifier - نتائج المجدولات (فشل/جزئي/فائت/تجاوز السقف/نجاح) إلى إشعارات؛ الوجهة شاشة Cleanup. */
@Singleton
class CleanupNotifier @Inject constructor(
    @ApplicationContext private val context: Context,
    private val publisher: INotificationPublisher
) : CleanupEventSink {

    override suspend fun scheduledRun(scheduleId: String, scheduleName: String, run: ScheduleRun) {
        val level = CleanupEventPlan.levelFor(run) ?: return
        val (title, message) = when (run.status) {
            RunStatus.SUCCESS -> R.string.notif_cln_ok_title to context.getString(R.string.notif_cln_ok_message, scheduleName, run.processed)
            RunStatus.PARTIAL -> R.string.notif_cln_partial_title to context.getString(R.string.notif_cln_partial_message, scheduleName, run.processed, run.failed)
            RunStatus.FAILED -> R.string.notif_cln_failed_title to context.getString(R.string.notif_cln_failed_message, scheduleName)
            RunStatus.MISSED -> R.string.notif_cln_missed_title to context.getString(R.string.notif_cln_missed_message, scheduleName)
            RunStatus.SKIPPED_LIMIT -> R.string.notif_cln_limit_title to context.getString(R.string.notif_cln_limit_message, scheduleName, run.matched)
            else -> return
        }
        try {
            publisher.publish(
                AppEvent(
                    title = context.getString(title), message = message, level = level, source = NotificationSource.CLEANUP,
                    targetType = NotificationTarget.CLEANUP, targetId = scheduleId, refId = scheduleId, status = run.status.name,
                    rawDetail = run.message.ifBlank { null },
                    // إعادة المحاولة لنفس الموعد والنتيجة تحدّث إشعاراً واحداً بدل إغراق المركز
                    dedupKey = "CLN-$scheduleId-${run.slot}-${run.status.name}"
                )
            )
        } catch (e: CancellationException) { throw e } catch (e: Exception) { /* الإشعار ثانوي */ }
    }
}
