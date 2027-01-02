package ps.mgtik.hotspot.data.notification

import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import dagger.hilt.android.qualifiers.ApplicationContext
import ps.mgtik.hotspot.domain.model.NotificationLevel
import javax.inject.Inject
import javax.inject.Singleton

/**
 * SystemNotifier - إشعار نظام محلي (شريط الإشعارات) لأحداث التطبيق، يُرسَل من داخل التطبيق/Workers مباشرة
 * (لا FCM ولا خادم). يعمل والتطبيق مغلق أو في الخلفية ما دامت العملية/العامل يعمل، وبنقرة يفتح الوجهة.
 * المعرّف حتمي (من معرّف الحدث) فإعادة محاولة العامل تحدّث الإشعار نفسه ولا تكرّره.
 * لا يرمي أبداً: الإشعار ثانوي ولا يُفشل العملية الأصلية.
 */
@Singleton
class SystemNotifier @Inject constructor(
    @ApplicationContext private val context: Context
) {
    /** توافق: بلا مستوى = قناة التنبيهات القديمة (HIGH) كما كانت (إشعارات الدعم). */
    fun show(eventId: String, title: String, message: String, targetType: String?, targetId: String?) =
        show(eventId, title, message, targetType, targetId, level = null)

    /**
     * [level] يحدّد القناة والأولوية؛ null = القناة القديمة mgtik_alerts. [targetTab]/[refId] يُحملان للفتح السياقي.
     * setOnlyAlertOnce: تحديث الإشعار نفسه (إعادة محاولة/تكرار dedupKey) لا يعيد الصوت والاهتزاز.
     */
    @SuppressLint("MissingPermission") // areNotificationsEnabled() يغطي إذن POST_NOTIFICATIONS (Android 13+)
    fun show(
        eventId: String, title: String, message: String, targetType: String?, targetId: String?,
        level: NotificationLevel?, targetTab: String? = null, refId: String? = null
    ): Boolean {
        try {
            val manager = NotificationManagerCompat.from(context)
            if (!manager.areNotificationsEnabled()) return false
            val spec = NotificationChannels.of(level)
            ensureChannel(spec)
            val launch = NotificationIntents.openNotification(context, targetType, targetId, targetTab, refId) ?: return false
            val notifyId = eventId.hashCode()
            val pending = PendingIntent.getActivity(
                context, notifyId, launch,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val notification = NotificationCompat.Builder(context, spec.id)
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle(title)
                .setContentText(message)
                .setStyle(NotificationCompat.BigTextStyle().bigText(message))
                .setPriority(spec.compatPriority)
                .setOnlyAlertOnce(true)
                .setAutoCancel(true)
                .setContentIntent(pending)
                .build()
            manager.notify(notifyId, notification)
            return true
        } catch (e: SecurityException) {
            // الإذن سُحب أثناء العمل: يبقى الحدث في الطابور لإعادة المحاولة
            return false
        } catch (e: RuntimeException) {
            // أي عطل في النظام لا يجوز أن يفشّل العملية الأصلية
            return false
        }
    }

    private fun ensureChannel(spec: NotificationChannels.Spec) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (nm.getNotificationChannel(spec.id) == null) {
            nm.createNotificationChannel(
                NotificationChannel(spec.id, context.getString(spec.nameRes), spec.importance)
            )
        }
    }

}
