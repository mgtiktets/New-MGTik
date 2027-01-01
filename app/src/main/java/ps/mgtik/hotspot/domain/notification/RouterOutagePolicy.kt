package ps.mgtik.hotspot.domain.notification

import ps.mgtik.hotspot.domain.model.RouterConnectionState
import ps.mgtik.hotspot.domain.model.RouterStatus

/**
 * RouterOutagePolicy - متى يُعدّ انقطاع الراوتر حدثاً حرجاً يستحق إشعاراً (§5: انقطاع الراوتر → CRITICAL).
 * يُنبَّه مرة واحدة لكل انقطاع بعد [graceMs] متواصلة من فقدان اتصال كان قائماً؛ الارتداد القصير (إعادة اتصال تلقائي) لا يُنبّه.
 * لا يُنبَّه إن لم يكن الراوتر متصلاً أصلاً منذ الإقلاع (عدم إعداد/وضع بلا اتصال/خروج صريح ليست «انقطاعاً»).
 * حالة داخلية بسيطة؛ يُستدعى [evaluate] من خيط واحد (مراقب الحالة).
 */
class RouterOutagePolicy(private val graceMs: Long = DEFAULT_GRACE_MS) {
    private var wasConnected = false
    private var downSince: Long? = null
    private var notified = false

    /** @return true مرة واحدة عند بلوغ الانقطاع المتواصل مهلة [graceMs]. */
    fun evaluate(status: RouterStatus, now: Long): Boolean {
        if (status.offlineMode || status.loggedOut || status.state == RouterConnectionState.NOT_CONFIGURED) {
            reset(); wasConnected = false
            return false
        }
        when (status.state) {
            RouterConnectionState.CONNECTED -> {
                wasConnected = true
                reset()
                return false
            }
            RouterConnectionState.DISCONNECTED, RouterConnectionState.CONNECTION_FAILED -> {
                if (!wasConnected) return false
                if (downSince == null) downSince = now
            }
            // محاولات إعادة الاتصال لا تنهي الانقطاع ولا تبدأ عدّاً جديداً
            RouterConnectionState.CONNECTING, RouterConnectionState.RECONNECTING, RouterConnectionState.CONFIGURING -> Unit
            RouterConnectionState.NOT_CONFIGURED -> Unit
        }
        val since = downSince ?: return false
        if (!notified && now - since >= graceMs) {
            notified = true
            return true
        }
        return false
    }

    private fun reset() { downSince = null; notified = false }

    companion object { const val DEFAULT_GRACE_MS = 60_000L }
}
