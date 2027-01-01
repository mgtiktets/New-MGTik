package ps.mgtik.hotspot.data.notification

import android.app.NotificationManager
import androidx.core.app.NotificationCompat
import ps.mgtik.hotspot.R
import ps.mgtik.hotspot.domain.model.NotificationLevel

/**
 * NotificationChannels - قنوات Android حسب مستوى الإشعار (§4.5). القناة القديمة mgtik_alerts تبقى للتوافق (إشعارات الدعم/بلا مستوى).
 * قناة الاتصال mgtik_connection مستقلة ولا تُنشأ هنا. [of] دالة نقية قابلة للاختبار.
 */
object NotificationChannels {
    const val ID_LEGACY = "mgtik_alerts"
    const val ID_CRITICAL = "mgtik_critical"
    const val ID_ERRORS = "mgtik_errors"
    const val ID_WARNINGS = "mgtik_warnings"
    const val ID_INFO = "mgtik_info"

    data class Spec(val id: String, val nameRes: Int, val importance: Int, val compatPriority: Int)

    private val legacy = Spec(ID_LEGACY, R.string.notif_channel_alerts, NotificationManager.IMPORTANCE_HIGH, NotificationCompat.PRIORITY_HIGH)
    private val critical = Spec(ID_CRITICAL, R.string.notif_channel_critical, NotificationManager.IMPORTANCE_HIGH, NotificationCompat.PRIORITY_HIGH)
    private val errors = Spec(ID_ERRORS, R.string.notif_channel_errors, NotificationManager.IMPORTANCE_DEFAULT, NotificationCompat.PRIORITY_DEFAULT)
    private val warnings = Spec(ID_WARNINGS, R.string.notif_channel_warnings, NotificationManager.IMPORTANCE_LOW, NotificationCompat.PRIORITY_LOW)
    private val info = Spec(ID_INFO, R.string.notif_channel_info, NotificationManager.IMPORTANCE_LOW, NotificationCompat.PRIORITY_LOW)

    fun of(level: NotificationLevel?): Spec = when (level) {
        null -> legacy
        NotificationLevel.CRITICAL -> critical
        NotificationLevel.ERROR -> errors
        NotificationLevel.WARNING -> warnings
        NotificationLevel.INFO, NotificationLevel.SUCCESS -> info
    }
}
