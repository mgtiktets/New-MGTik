package ps.mgtik.hotspot.data.notification

import android.Manifest
import android.app.NotificationManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat

/**
 * حالة أذونات الإشعار الدائم وفتح إعدادات النظام المناسبة. الخدمة الأمامية تعمل حتى مع حجب الإشعارات، لكن الإشعار نفسه
 * لا يظهر إن حُجب الإذن أو الإشعارات كلها أو قناة «إشعار حالة الاتصال» وحدها؛ لذلك تُفحص الثلاثة معاً قبل التفعيل وعند العودة للإعدادات.
 */
object NotificationAccess {

    /** إذن POST_NOTIFICATIONS (Android 13+)؛ قبلها لا إذن وقت التشغيل. */
    fun permissionGranted(context: Context): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    /** المستخدم حجب قناة الاتصال وحدها من إعدادات النظام (الأهمية «بلا»). */
    fun channelBlocked(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return false
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        return nm.getNotificationChannel(ConnectionNotificationFactory.CHANNEL_ID)?.importance == NotificationManager.IMPORTANCE_NONE
    }

    /** يستطيع الإشعار الدائم الظهور فعلاً: إشعارات التطبيق مفعّلة (تشمل الإذن) والقناة غير محجوبة. */
    fun canShow(context: Context): Boolean =
        NotificationManagerCompat.from(context).areNotificationsEnabled() && !channelBlocked(context)

    /** الحجب على مستوى القناة وحدها (الإشعارات عموماً مفعّلة): تُفتح إعدادات القناة بدل إعدادات التطبيق. */
    fun onlyChannelBlocked(context: Context): Boolean =
        NotificationManagerCompat.from(context).areNotificationsEnabled() && channelBlocked(context)

    fun openNotificationSettings(context: Context) {
        val intent = if (onlyChannelBlocked(context) && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            ConnectionNotificationFactory.ensureChannel(context)
            Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
                .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                .putExtra(Settings.EXTRA_CHANNEL_ID, ConnectionNotificationFactory.CHANNEL_ID)
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
        } else {
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).setData(Uri.parse("package:" + context.packageName))
        }
        startSafely(context, intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    /** Doze/توفير البطارية يقطعان الشبكة عن الخدمة أو يوقفانها، فيختفي الإشعار بعد فترة. */
    fun batteryExempt(context: Context): Boolean =
        (context.getSystemService(Context.POWER_SERVICE) as PowerManager).isIgnoringBatteryOptimizations(context.packageName)

    fun openBatteryExemption(context: Context) {
        try {
            context.startActivity(
                Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS)
                    .setData(Uri.parse("package:" + context.packageName)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        } catch (e: ActivityNotFoundException) {
            startSafely(context, Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }

    private fun startSafely(context: Context, intent: Intent) {
        try { context.startActivity(intent) } catch (e: ActivityNotFoundException) { /* جهاز بلا هذه الشاشة: لا شيء نفتحه */ }
    }
}
