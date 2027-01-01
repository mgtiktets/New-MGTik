package ps.mgtik.hotspot.data.connection

import ps.mgtik.hotspot.data.userman.UmAvailability
import ps.mgtik.hotspot.domain.model.RouterConnectionState

enum class CloudState { UNKNOWN, CONNECTED, OFFLINE, SYNC_PENDING, SYNC_ERROR }

/** لقطة موحّدة لحالة الخدمات الثلاث. */
data class ServiceStates(
    val router: RouterConnectionState = RouterConnectionState.DISCONNECTED,
    val userMan: UmAvailability = UmAvailability.UNKNOWN,
    val cloud: CloudState = CloudState.UNKNOWN,
    val pending: Int = 0,
    val failed: Int = 0
)

/**
 * [serverReachable]: null = لم يُعرف بعد. [pending] أوامر طابور قابلة للتنفيذ أو كتابات لم يؤكدها الخادم،
 * و[failed] أوامر استنفدت محاولاتها.
 */
fun cloudStateOf(serverReachable: Boolean?, pending: Int, failed: Int): CloudState = when {
    serverReachable == null -> CloudState.UNKNOWN
    !serverReachable -> CloudState.OFFLINE
    failed > 0 -> CloudState.SYNC_ERROR
    pending > 0 -> CloudState.SYNC_PENDING
    else -> CloudState.CONNECTED
}

enum class ConnectionEvent { ROUTER_LOST, ROUTER_RESTORED, CLOUD_LOST, CLOUD_RESTORED }

/**
 * يحوّل تغيّر الحالات إلى أحداث دون تكرار: "فقد" مرة واحدة حتى الاستعادة، و"استعادة" فقط بعد فقد.
 * الحالات الوسيطة (اتصال/إعادة اتصال/غير معروف) لا تغيّر شيئاً.
 */
class ConnectionEventReducer {
    private var routerDown = false
    private var cloudDown = false

    fun reduce(s: ServiceStates): List<ConnectionEvent> = buildList {
        when (s.router) {
            RouterConnectionState.DISCONNECTED, RouterConnectionState.CONNECTION_FAILED ->
                if (!routerDown) { routerDown = true; add(ConnectionEvent.ROUTER_LOST) }
            RouterConnectionState.CONNECTED ->
                if (routerDown) { routerDown = false; add(ConnectionEvent.ROUTER_RESTORED) }
            else -> Unit
        }
        when (s.cloud) {
            CloudState.OFFLINE -> if (!cloudDown) { cloudDown = true; add(ConnectionEvent.CLOUD_LOST) }
            CloudState.UNKNOWN -> Unit
            else -> if (cloudDown) { cloudDown = false; add(ConnectionEvent.CLOUD_RESTORED) }
        }
    }
}
