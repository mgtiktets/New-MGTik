package ps.mgtik.hotspot.domain.notification

import ps.mgtik.hotspot.domain.model.NotificationCategory
import ps.mgtik.hotspot.domain.model.NotificationLevel
import ps.mgtik.hotspot.domain.model.NotificationSource

/**
 * AppEvent - حدث تطبيق يُنشر عبر [ps.mgtik.hotspot.domain.repository.INotificationPublisher.publish].
 *
 * [title] و[message] نصان جاهزان للمستخدم بلغة الجهاز (يبنيهما المستدعي من الموارد)، ولا يجوز أن يحملا نصاً تقنياً خاماً.
 * [rawDetail] نص تشخيصي خام اختياري: يُنقّى ويُقصّ تلقائياً قبل التخزين ولا يُعرض في إشعار النظام.
 *
 * هوية الإشعار (بالترتيب): [eventId] الصريح ← مشتق من [dedupKey] ← معرّف عشوائي. انظر [NotificationIds].
 */
data class AppEvent(
    val title: String,
    val message: String,
    val level: NotificationLevel = NotificationLevel.INFO,
    val source: NotificationSource = NotificationSource.APP,
    val category: NotificationCategory = NotificationCategory.SYSTEM,
    val targetType: String? = null,
    val targetId: String? = null,
    val targetTab: String? = null,
    val refId: String? = null,
    val status: String? = null,
    val rawDetail: String? = null,
    val dedupKey: String? = null,
    val eventId: String? = null
)
