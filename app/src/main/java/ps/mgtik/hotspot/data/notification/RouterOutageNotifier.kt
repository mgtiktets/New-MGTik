package ps.mgtik.hotspot.data.notification

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import ps.mgtik.hotspot.R
import ps.mgtik.hotspot.domain.model.NotificationLevel
import ps.mgtik.hotspot.domain.model.NotificationSource
import ps.mgtik.hotspot.domain.model.NotificationTarget
import ps.mgtik.hotspot.domain.notification.AppEvent
import ps.mgtik.hotspot.domain.notification.RouterOutagePolicy
import ps.mgtik.hotspot.domain.repository.INotificationPublisher
import ps.mgtik.hotspot.domain.repository.IRouterStateManager
import javax.inject.Inject
import javax.inject.Singleton

/** RouterOutageNotifier - يراقب الحالة المركزية للراوتر وينشر حدثاً حرجاً عند انقطاع متواصل ([RouterOutagePolicy]). يُشغَّل من Application. */
@Singleton
class RouterOutageNotifier @Inject constructor(
    @ApplicationContext private val context: Context,
    private val routerState: IRouterStateManager,
    private val publisher: INotificationPublisher
) {
    fun start(scope: CoroutineScope) {
        scope.launch {
            val policy = RouterOutagePolicy()
            // المؤقت ضروري: قد لا يصدر تغيّر حالة جديد أثناء الانقطاع فلا تتحقق المهلة بدونه
            val ticker = flow { while (true) { emit(Unit); delay(TICK_MS) } }
            combine(routerState.status, ticker) { status, _ -> status }.collect { status ->
                if (policy.evaluate(status, System.currentTimeMillis())) publishOutage()
            }
        }
    }

    private suspend fun publishOutage() {
        try {
            publisher.publish(
                AppEvent(
                    title = context.getString(R.string.notif_conn_lost_title),
                    message = context.getString(R.string.notif_conn_lost_message),
                    level = NotificationLevel.CRITICAL,
                    source = NotificationSource.ROUTEROS,
                    targetType = NotificationTarget.ROUTER_CONNECTION,
                    status = "DISCONNECTED",
                    // انقطاعات متكررة تحدّث إشعاراً واحداً (العدّاد + غير مقروء) بدل إغراق المركز
                    dedupKey = "CONN-LOST"
                )
            )
        } catch (e: CancellationException) { throw e } catch (e: Exception) { /* الإشعار ثانوي */ }
    }

    private companion object { const val TICK_MS = 15_000L }
}
