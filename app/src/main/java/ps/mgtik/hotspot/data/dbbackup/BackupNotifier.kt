package ps.mgtik.hotspot.data.dbbackup

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import ps.mgtik.hotspot.R
import ps.mgtik.hotspot.domain.dbbackup.BackupEventSink
import ps.mgtik.hotspot.domain.model.NotificationLevel
import ps.mgtik.hotspot.domain.model.NotificationSource
import ps.mgtik.hotspot.domain.model.NotificationTarget
import ps.mgtik.hotspot.domain.notification.AppEvent
import ps.mgtik.hotspot.domain.repository.INotificationPublisher
import ps.mgtik.hotspot.ui.navigation.NotificationTabs
import javax.inject.Inject
import javax.inject.Singleton

/** BackupNotifier - يترجم أحداث النسخ الاحتياطي إلى [AppEvent] (خريطة المصادر §5). الوجهة: شاشة النسخ، تبويب User Manager. */
@Singleton
class BackupNotifier @Inject constructor(
    @ApplicationContext private val context: Context,
    private val publisher: INotificationPublisher
) : BackupEventSink {

    override suspend fun scheduledFailed(slotKey: String, attempts: Int, code: String) = safely {
        publisher.publish(
            event(
                level = NotificationLevel.ERROR,
                title = R.string.notif_bkp_failed_title,
                message = context.getString(R.string.notif_bkp_failed_message, attempts),
                dedupKey = "BKP-FAIL-$slotKey", ref = slotKey, status = "FAILED", detail = code
            )
        )
    }

    override suspend fun scheduledMissed(slotKey: String) = safely {
        publisher.publish(
            event(
                level = NotificationLevel.WARNING,
                title = R.string.notif_bkp_missed_title,
                message = context.getString(R.string.notif_bkp_missed_message),
                dedupKey = "BKP-MISS-$slotKey", ref = slotKey, status = "MISSED"
            )
        )
    }

    override suspend fun restoreSucceeded(backupName: String) = safely {
        publisher.publish(
            event(
                level = NotificationLevel.SUCCESS,
                title = R.string.notif_restore_ok_title,
                message = context.getString(R.string.notif_restore_ok_message, backupName),
                eventId = "RST-OK-${System.currentTimeMillis()}", ref = backupName, status = "COMPLETED"
            )
        )
    }

    override suspend fun restoreFailed(backupName: String, code: String, detail: String?, unverified: Boolean) = safely {
        publisher.publish(
            event(
                level = if (unverified) NotificationLevel.CRITICAL else NotificationLevel.ERROR,
                title = if (unverified) R.string.notif_restore_unverified_title else R.string.notif_restore_failed_title,
                message = context.getString(
                    if (unverified) R.string.notif_restore_unverified_message else R.string.notif_restore_failed_message,
                    backupName
                ),
                eventId = "RST-FAIL-${System.currentTimeMillis()}", ref = backupName, status = "FAILED",
                detail = if (detail.isNullOrBlank()) code else "$code: $detail"
            )
        )
    }

    private fun event(
        level: NotificationLevel, title: Int, message: String, ref: String, status: String,
        dedupKey: String? = null, eventId: String? = null, detail: String? = null
    ) = AppEvent(
        title = context.getString(title), message = message, level = level, source = NotificationSource.BACKUP,
        targetType = NotificationTarget.BACKUP, targetTab = NotificationTabs.BACKUP_UM, refId = ref, status = status,
        rawDetail = detail, dedupKey = dedupKey, eventId = eventId
    )

    private suspend fun safely(block: suspend () -> Unit) {
        try { block() } catch (e: CancellationException) { throw e } catch (e: Exception) { /* الإشعار ثانوي */ }
    }
}
