package ps.mgtik.hotspot.data.notification

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.retryWhen
import kotlinx.coroutines.launch
import ps.mgtik.hotspot.R
import ps.mgtik.hotspot.data.cloud.source.CloudAuthDataSource
import ps.mgtik.hotspot.domain.model.NotificationTarget
import ps.mgtik.hotspot.domain.model.NotificationLevel
import ps.mgtik.hotspot.domain.model.NotificationSource
import ps.mgtik.hotspot.domain.notification.AppEvent
import ps.mgtik.hotspot.domain.repository.INotificationPublisher
import ps.mgtik.hotspot.domain.model.SupportTicket
import ps.mgtik.hotspot.domain.repository.ISupportRepository
import javax.inject.Inject
import javax.inject.Singleton

/**
 * SupportNotifier - يحوّل رسائل الدعم الجديدة إلى AppEvent عبر ناشر الإشعارات الموحد لتظهر في المركز والشريط.
 * مستمع واحد على التذاكر ذات unreadByAdmin > 0 مع إعادة محاولة تلقائية بعد أخطاء التدفق.
 * لا FCM: عند إغلاق التطبيق كلياً لا يصل إشعار جديد؛ عند التشغيل يُنشر ملخص للتذاكر غير المقروءة.
 */
@Singleton
class SupportNotifier @Inject constructor(
    @ApplicationContext private val context: Context,
    private val repository: ISupportRepository,
    private val authDataSource: CloudAuthDataSource,
    private val publisher: INotificationPublisher
) {
    private var job: Job? = null

    /** التذكرة المفتوحة الآن في الشاشة: لا إشعار لها (المدير يقرؤها). */
    @Volatile var activeTicketId: String? = null

    @OptIn(ExperimentalCoroutinesApi::class)
    fun start(scope: CoroutineScope) {
        if (job != null) return
        job = scope.launch {
            authDataSource.sessionFlow.map { it.isAuthenticated }.distinctUntilChanged().collectLatest { signedIn ->
                if (!signedIn) return@collectLatest
                try { listen() } catch (e: CancellationException) { throw e } catch (e: Exception) { /* الإشعار ثانوي */ }
            }
        }
    }

    fun stop() {
        job?.cancel()
        job = null
    }

    private suspend fun listen() {
        val seen = HashMap<String, Int>()
        var first = true
        repository.observeUnreadTickets()
            .retryWhen { cause, attempt ->
                if (cause is CancellationException) throw cause
                delay((1_000L * (1L shl attempt.coerceAtMost(5).toInt())).coerceAtMost(MAX_RETRY_DELAY_MS))
                true
            }
            .collect { list ->
            if (first) {
                first = false
                list.forEach { seen[it.id] = it.unreadByAdmin }
                if (list.isNotEmpty()) {
                    publisher.publish(
                        AppEvent(
                            eventId = "SUP-SUMMARY",
                            title = context.getString(R.string.support_notif_title),
                            message = context.getString(R.string.support_notif_summary_fmt, list.size),
                            level = NotificationLevel.INFO,
                            source = NotificationSource.FIRESTORE,
                            targetType = NotificationTarget.SUPPORT,
                            dedupKey = "SUP-SUMMARY"
                        )
                    )
                }
                return@collect
            }
            list.forEach { t ->
                if (t.unreadByAdmin > (seen[t.id] ?: 0) && t.id != activeTicketId) notifyTicket(t)
            }
            seen.clear()
            list.forEach { seen[it.id] = it.unreadByAdmin }
        }
    }

    private suspend fun notifyTicket(t: SupportTicket) {
        // لا نعرض اسم المستخدم أو نص الرسالة على شاشة القفل؛ قد يحتوي النص بيانات دخول أو معلومات شخصية.
        publisher.publish(
            AppEvent(
                title = context.getString(R.string.support_notif_title),
                message = context.getString(R.string.support_notif_message_fmt, t.shortId),
                level = NotificationLevel.INFO,
                source = NotificationSource.FIRESTORE,
                targetType = NotificationTarget.SUPPORT,
                targetId = t.id,
                dedupKey = "SUP-${t.id}"
            )
        )
    }

    private companion object { const val MAX_RETRY_DELAY_MS = 30_000L }
}
