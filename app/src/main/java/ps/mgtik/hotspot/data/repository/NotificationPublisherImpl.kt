package ps.mgtik.hotspot.data.repository

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import ps.mgtik.hotspot.R
import ps.mgtik.hotspot.domain.model.MgtikNotification
import ps.mgtik.hotspot.domain.model.NotificationCategory
import ps.mgtik.hotspot.domain.model.NotificationLevel
import ps.mgtik.hotspot.domain.model.NotificationSource
import ps.mgtik.hotspot.domain.model.NotificationTarget
import ps.mgtik.hotspot.domain.notification.AppEvent
import ps.mgtik.hotspot.domain.notification.NotificationIds
import ps.mgtik.hotspot.domain.notification.NotificationPolicy
import ps.mgtik.hotspot.domain.notification.NotificationSanitizer
import ps.mgtik.hotspot.domain.repository.INotificationPublisher
import ps.mgtik.hotspot.domain.repository.INotificationRepository
import ps.mgtik.hotspot.data.notification.SystemNotifier
import ps.mgtik.hotspot.ui.util.ErrorTranslator
import javax.inject.Inject
import javax.inject.Singleton

/**
 * NotificationPublisherImpl - نقطة النشر الوحيدة للإشعارات. [publish] تنقّي النصوص وتحسب المعرّف وتكتب عبر [INotificationRepository]
 * (محلياً أولاً) وتُظهر إشعار النظام؛ والدوال الأربع القديمة أغلفة فوقها بسلوكها السابق (معرّفات PAY-/GEN-/QCF- ومفاتيح التفضيلات).
 * أي فشل في الكتابة (شبكة/جلسة/قاعدة بيانات) يُتجاهل عمداً: الإشعار ثانوي ولا يُفشل الدفع أو التوليد.
 */
@Singleton
class NotificationPublisherImpl @Inject constructor(
    @ApplicationContext private val context: Context,
    private val repository: INotificationRepository,
    private val systemNotifier: SystemNotifier,
    private val prefs: ps.mgtik.hotspot.data.local.prefs.AppPreferences
) : INotificationPublisher {

    override suspend fun publish(event: AppEvent) {
        val id = NotificationIds.resolve(event)
        // العنوان والرسالة نصان للمستخدم من المستدعي، ويُمرَّان على التنقية أيضاً كخط دفاع أخير ضد تسرّب سرّ في رسالة مبنية
        val title = NotificationSanitizer.sanitize(event.title) ?: event.title
        val message = NotificationSanitizer.sanitize(event.message)?.let {
            // التنقية لا تُقصّ رسالة المستخدم الاعتيادية؛ نحتفظ بالأصل إن لم يتغيّر سوى المسافات
            if (it == event.message.trim()) event.message else it
        } ?: event.message
        val trayPending = NotificationPolicy.showInTray(event.level, event.source, prefs.notificationPolicy.value)
        val occurredAt = System.currentTimeMillis()
        val result = repository.addNotification(
            MgtikNotification(
                id = id,
                title = title,
                message = message,
                category = event.category,
                isRead = false,
                timestamp = occurredAt,
                targetType = event.targetType,
                targetId = event.targetId,
                level = event.level,
                source = event.source,
                status = event.status,
                targetTab = event.targetTab,
                refId = event.refId,
                detail = NotificationSanitizer.sanitize(event.rawDetail),
                dedupKey = event.dedupKey?.takeIf { it.isNotBlank() }
            ),
            trayPending = trayPending
        )
        if (result !is ps.mgtik.hotspot.core.result.AppResult.Success) {
            throw IllegalStateException("Notification could not be persisted locally")
        }
        if (trayPending) deliverPendingTray()
    }

    override suspend fun recoverPendingTray() {
        deliverPendingTray()
    }

    private suspend fun deliverPendingTray() {
        repository.pendingTrayNotifications().forEach { notification ->
            val delivered = systemNotifier.show(
                notification.id,
                notification.title,
                notification.message,
                notification.targetType,
                notification.targetId,
                notification.level,
                notification.targetTab,
                notification.refId
            )
            if (delivered) repository.markTrayDelivered(notification.id, notification.timestamp)
        }
    }

    override suspend fun paymentRecorded(paymentId: String, invoiceId: String, amountMinor: Long) {
        if (!prefs.notifyBilling.value) return // إعداد المستخدم: إشعارات الفواتير والمدفوعات
        val amount = ps.mgtik.hotspot.core.util.formatMinor(amountMinor)
        publish(
            AppEvent(
                eventId = "PAY-$paymentId",
                level = NotificationLevel.SUCCESS,
                source = NotificationSource.APP,
                category = NotificationCategory.BILLING,
                title = context.getString(R.string.notif_payment_title),
                message = context.getString(R.string.notif_payment_message, amount, invoiceId),
                targetType = NotificationTarget.INVOICE,
                targetId = invoiceId
            )
        )
    }

    override suspend fun generationCompleted(executionId: String, partial: Boolean, orderId: String?) {
        if (!prefs.notifyGeneration.value) return
        publish(
            AppEvent(
                eventId = "GEN-$executionId",
                level = if (partial) NotificationLevel.WARNING else NotificationLevel.SUCCESS,
                source = NotificationSource.APP,
                status = if (partial) STATUS_PARTIAL else STATUS_COMPLETED,
                title = context.getString(
                    if (partial) R.string.notif_gen_partial_title else R.string.notif_gen_done_title
                ),
                message = context.getString(
                    if (partial) R.string.notif_gen_partial_message else R.string.notif_gen_done_message
                ),
                targetType = orderId?.let { NotificationTarget.ORDER },
                targetId = orderId,
                refId = executionId
            )
        )
    }

    override suspend fun generationFailed(executionId: String, errorCode: String, orderId: String?, rawDetail: String?) {
        if (!prefs.notifyGeneration.value) return
        publish(
            AppEvent(
                eventId = "GEN-$executionId",
                level = NotificationLevel.ERROR,
                source = NotificationSource.APP,
                status = STATUS_FAILED,
                title = context.getString(R.string.notif_gen_failed_title),
                message = context.getString(R.string.notif_gen_failed_message, readable(errorCode)),
                targetType = orderId?.let { NotificationTarget.ORDER },
                targetId = orderId,
                refId = executionId,
                rawDetail = detailOf(errorCode, rawDetail)
            )
        )
    }

    override suspend fun queueCommandFailed(commandId: String, errorCode: String) {
        publish(
            AppEvent(
                eventId = "QCF-$commandId",
                level = NotificationLevel.ERROR,
                source = NotificationSource.BACKGROUND,
                status = STATUS_FAILED,
                title = context.getString(R.string.notif_queue_failed_title),
                message = context.getString(R.string.notif_queue_failed_message, readable(errorCode)),
                targetType = NotificationTarget.OFFLINE_QUEUE,
                targetId = "queue",
                refId = commandId,
                rawDetail = errorCode
            )
        )
    }

    /** نص مفهوم للمستخدم لرمز الخطأ (الرمز التقني الخام لا يُعرض أبداً؛ المجهول = «خطأ غير معروف»). */
    private fun readable(errorCode: String): String = context.getString(ErrorTranslator.resIdOf(errorCode))

    private fun detailOf(errorCode: String, rawDetail: String?): String =
        if (rawDetail.isNullOrBlank()) errorCode else "$errorCode: $rawDetail"

    private companion object {
        const val STATUS_COMPLETED = "COMPLETED"
        const val STATUS_PARTIAL = "PARTIAL"
        const val STATUS_FAILED = "FAILED"
    }
}
