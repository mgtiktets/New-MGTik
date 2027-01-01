package ps.mgtik.hotspot.data.notification

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.os.Build
import androidx.core.app.NotificationCompat
import ps.mgtik.hotspot.R
import ps.mgtik.hotspot.domain.model.NotificationLevel

/**
 * قنوات إشعارات التطبيق المركزية حسب المستوى.
 * تبقى المعرفات القديمة كما هي حتى لا نفقد إعدادات القنوات التي اختارها المستخدم في Android.
 * قناة خدمة الاتصال الدائمة مستقلة لأنها إشعار Foreground Service مستمر.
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

    /**
     * تهيئة جميع قنوات إشعارات التطبيق عند بدء العملية، لا عند وصول أول إشعار فقط.
     * لا نعيد إنشاء القناة الموجودة ولا نغيّر أهميتها؛ قرار المستخدم في إعدادات Android هو المرجع.
     */
    fun ensureAll(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        listOf(legacy, critical, errors, warnings, info).forEach { spec ->
            if (manager.getNotificationChannel(spec.id) == null) {
                manager.createNotificationChannel(
                    NotificationChannel(spec.id, context.getString(spec.nameRes), spec.importance)
                )
            }
        }
    }
}
