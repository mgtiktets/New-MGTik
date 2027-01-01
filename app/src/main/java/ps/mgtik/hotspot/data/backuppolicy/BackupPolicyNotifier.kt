package ps.mgtik.hotspot.data.backuppolicy

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import ps.mgtik.hotspot.R
import ps.mgtik.hotspot.domain.backuppolicy.*
import ps.mgtik.hotspot.domain.model.NotificationLevel
import ps.mgtik.hotspot.domain.model.NotificationSource
import ps.mgtik.hotspot.domain.model.NotificationTarget
import ps.mgtik.hotspot.domain.notification.AppEvent
import ps.mgtik.hotspot.domain.repository.INotificationPublisher
import ps.mgtik.hotspot.ui.navigation.NotificationTabs
import javax.inject.Inject
import javax.inject.Singleton

/** نتائج السياسات والتنبيهات الاستباقية إلى مركز الإشعارات؛ الوجهة الصفحة الرئيسية لمركز النسخ. إعادة المحاولة لنفس الموعد تحدّث إشعاراً واحداً. */
@Singleton
class BackupPolicyNotifier @Inject constructor(
    @ApplicationContext private val context: Context,
    private val publisher: INotificationPublisher
) : BackupPolicyEventSink {

    override suspend fun runFinished(run: PolicyRun) {
        if (!BackupPolicyEventPlan.shouldNotify(run)) return
        val (level, title, body) = when (run.status) {
            PolicyRunStatus.FAILED -> Triple(NotificationLevel.ERROR, R.string.notif_bkpol_failed_title, R.string.notif_bkpol_failed_message)
            PolicyRunStatus.PARTIAL -> Triple(NotificationLevel.WARNING, R.string.notif_bkpol_partial_title, R.string.notif_bkpol_partial_message)
            else -> Triple(NotificationLevel.WARNING, R.string.notif_bkpol_missed_title, R.string.notif_bkpol_missed_message)
        }
        publisher.publish(
            AppEvent(
                title = context.getString(title), message = context.getString(body, run.policyName), level = level, source = NotificationSource.BACKUP,
                targetType = NotificationTarget.BACKUP, targetTab = NotificationTabs.BACKUP_HOME, refId = run.policyId, status = run.status.name,
                rawDetail = run.message.ifBlank { null }, dedupKey = "BKPOL-${run.policyId}-${run.slot}-${run.status.name}"
            )
        )
    }

    override suspend fun alert(alert: BackupAlert, dayKey: String) {
        val level = if (alert.severity == AlertSeverity.ERROR) NotificationLevel.ERROR else NotificationLevel.WARNING
        publisher.publish(
            AppEvent(
                title = context.getString(AlertText.title(alert.code)), message = context.getString(AlertText.body(alert.code)), level = level, source = NotificationSource.BACKUP,
                targetType = NotificationTarget.BACKUP, targetTab = NotificationTabs.BACKUP_HOME, refId = alert.subject.ifBlank { alert.code.name }, status = alert.code.name,
                rawDetail = alert.detail.ifBlank { null }, dedupKey = "BKAL-${alert.code.name}-${alert.subject}-$dayKey"
            )
        )
    }
}
