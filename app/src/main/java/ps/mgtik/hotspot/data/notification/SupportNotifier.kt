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
import ps.mgtik.hotspot.domain.model.SupportTicket
import ps.mgtik.hotspot.domain.repository.ISupportRepository
import javax.inject.Inject
import javax.inject.Singleton

/**
 * SupportNotifier - إشعار محلي عند وصول رسائل دعم جديدة، ما دامت عملية التطبيق حيّة وجلسة المدير قائمة.
 * مستمع واحد على التذاكر ذات unreadByAdmin > 0 (يبدأ مرة واحدة ويُعاد فقط عند تغيّر حالة الدخول).
 * لا FCM: عند إغلاق التطبيق كلياً لا يصل شيء، وتُزامَن التذاكر عند التشغيل بإشعار ملخّص واحد.
 */
@Singleton
class SupportNotifier @Inject constructor(
    @ApplicationContext private val context: Context,
    private val repository: ISupportRepository,
    private val authDataSource: CloudAuthDataSource,
    private val systemNotifier: SystemNotifier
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
                    systemNotifier.show(
                        "SUP-SUMMARY",
                        context.getString(R.string.support_notif_title),
                        context.getString(R.string.support_notif_summary_fmt, list.size),
                        NotificationTarget.SUPPORT, null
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

    private fun notifyTicket(t: SupportTicket) {
        val who = t.username.ifBlank { "#${t.shortId}" }
        systemNotifier.show(
            "SUP-${t.id}",
            context.getString(R.string.support_notif_title),
            "$who: ${t.lastMessagePreview}",
            NotificationTarget.SUPPORT, t.id
        )
    }

    private companion object { const val MAX_RETRY_DELAY_MS = 30_000L }
}
