package ps.mgtik.hotspot.data.connection

import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.launch
import ps.mgtik.hotspot.data.userman.UserManAvailabilityMonitor
import ps.mgtik.hotspot.domain.model.MAX_COMMAND_ATTEMPTS
import ps.mgtik.hotspot.domain.model.RouterConnectionState
import ps.mgtik.hotspot.domain.repository.INotificationRepository
import ps.mgtik.hotspot.domain.repository.IOfflineCommandRepository
import ps.mgtik.hotspot.domain.repository.IOfflineScheduler
import ps.mgtik.hotspot.domain.repository.IRouterStateManager

/**
 * المصدر الموحّد لحالة الخدمات وموزّع أحداث الاتصال. لا يختبر أي اتصال بنفسه:
 * يجمع ما تنشره إدارة الراوتر ومراقب UM ومراقب السحابة.
 */
@Singleton
class ConnectionStateManager @Inject constructor(
    private val routerState: IRouterStateManager,
    private val userMan: UserManAvailabilityMonitor,
    private val cloud: CloudStateMonitor,
    private val commands: IOfflineCommandRepository,
    private val scheduler: IOfflineScheduler,
    private val notifications: INotificationRepository
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _states = MutableStateFlow(ServiceStates())
    val states: StateFlow<ServiceStates> = _states.asStateFlow()
    private val _events = MutableSharedFlow<ConnectionEvent>(extraBufferCapacity = 16)
    val events: SharedFlow<ConnectionEvent> = _events.asSharedFlow()
    private var started = false

    @Synchronized
    fun start() {
        if (started) return
        started = true
        userMan.start()
        scope.launch {
            val queue = commands.getPendingCommands()
                .map { list -> list.partition { it.attemptCount < MAX_COMMAND_ATTEMPTS }.let { it.first.size to it.second.size } }
                .catch { emit(0 to 0) }
            val link = cloud.link().onStart { emit(CloudLink(null, false)) }
            val reducer = ConnectionEventReducer()
            combine(routerState.status, userMan.state, link, queue) { router, um, l, q ->
                val pending = q.first + if (l.pendingWrites) 1 else 0
                ServiceStates(
                    // قبل أول انقطاع فعلي لا تُعدّ DISCONNECTED فقداً (لم تبدأ المحاولة بعد)
                    router = if (router.state == RouterConnectionState.DISCONNECTED && router.lastDisconnectAt == null) RouterConnectionState.CONNECTING else router.state,
                    userMan = um,
                    cloud = cloudStateOf(l.serverReachable, pending = pending, failed = q.second),
                    pending = pending,
                    failed = q.second
                )
            }.collect { next ->
                _states.value = next
                reducer.reduce(next).forEach { event ->
                    _events.emit(event)
                    onRestored(event)
                }
            }
        }
    }

    /** عند الاستعادة: الطابور أولاً، ثم سجل الإشعارات بعد مهلة، لا دفعة واحدة. */
    private fun onRestored(event: ConnectionEvent) {
        if (event != ConnectionEvent.ROUTER_RESTORED && event != ConnectionEvent.CLOUD_RESTORED) return
        scope.launch {
            try {
                scheduler.scheduleSync()
                if (event == ConnectionEvent.CLOUD_RESTORED) {
                    delay(NOTIFICATION_SYNC_DELAY_MS)
                    notifications.syncPending()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // المحاولة الدورية لاحقاً تغطي الفشل
            }
        }
    }

    private companion object { const val NOTIFICATION_SYNC_DELAY_MS = 5_000L }
}
