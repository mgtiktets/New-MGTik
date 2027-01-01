package ps.mgtik.hotspot.data.notification

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import ps.mgtik.hotspot.R
import ps.mgtik.hotspot.ui.util.RouterErrorTexts
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** عدد المتصلين الآن كما يعرضه الإشعار: معروف (مع وقت قراءته) أو غير معروف. */
sealed interface LiveUsers {
    data object Unknown : LiveUsers
    data class Known(val count: Int, val atMillis: Long) : LiveUsers
}

/** يبني إشعار الاتصال الدائم (قناة mgtik_connection) من خطة المخطط وعدد المتصلين؛ تستعمله خدمة [ConnectionMonitorService]. */
object ConnectionNotificationFactory {
    const val CHANNEL_ID = "mgtik_connection"
    const val NOTIFICATION_ID = 7101

    fun ensureChannel(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (nm.getNotificationChannel(CHANNEL_ID) == null) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, context.getString(R.string.conn_notif_channel), NotificationManager.IMPORTANCE_LOW).apply {
                    setSound(null, null)
                    enableVibration(false)
                    setShowBadge(false)
                }
            )
        }
    }

    fun build(context: Context, plan: ConnectionNotificationPlan, users: LiveUsers): Notification {
        val open = PendingIntent.getActivity(
            context, 0,
            context.packageManager.getLaunchIntentForPackage(context.packageName)
                ?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val b = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_connected)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setOngoing(true) // إشعار خدمة الواجهة الأمامية: لا يُسحب ما دامت الخدمة قائمة
            .setContentIntent(open)
            .addAction(0, context.getString(R.string.conn_notif_action_open), open)
        val exit = PendingIntent.getService(
            context, 2,
            Intent(context, ConnectionMonitorService::class.java).setAction(ConnectionMonitorService.ACTION_EXIT),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val usersLine = usersLine(context, users)
        when (plan) {
            is ConnectionNotificationPlan.Connected -> {
                val wallSince = System.currentTimeMillis() - (SystemClock.elapsedRealtime() - plan.connectedSinceElapsed)
                val info = context.getString(R.string.conn_notif_connected_text_fmt, plan.routerOs, plan.host)
                val cpuRam = context.getString(R.string.conn_notif_cpu_ram_fmt, plan.cpuPercent, plan.freeRamMb)
                b.setContentTitle(context.getString(R.string.conn_notif_connected_title))
                    .setSubText(plan.host)
                    // السطر المطوي: المتصلون ثم المعالج/الذاكرة؛ الموسّع: سطر لكل مؤشر
                    .setContentText("$usersLine · $cpuRam")
                    .setStyle(NotificationCompat.InboxStyle().addLine(usersLine + updatedSuffix(context, users)).addLine(cpuRam).addLine(info))
                    .setUsesChronometer(true)
                    .setWhen(wallSince)
                    .setShowWhen(true)
            }
            is ConnectionNotificationPlan.Reconnecting -> {
                b.setContentTitle(context.getString(R.string.conn_notif_reconnecting_title))
                    .setContentText(context.getString(R.string.conn_notif_reconnecting_text))
                    .setProgress(0, 0, true)
            }
            is ConnectionNotificationPlan.Disconnected -> {
                val reason = plan.errorCode?.let { context.getString(RouterErrorTexts.reasonRes(it)) }
                val retry = PendingIntent.getBroadcast(
                    context, 1,
                    Intent(context, ConnectionActionReceiver::class.java).setAction(ConnectionActionReceiver.ACTION_RETRY),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                b.setContentTitle(context.getString(R.string.conn_notif_disconnected_title))
                    .setContentText(reason ?: context.getString(R.string.conn_notif_disconnected_text))
                    .addAction(0, context.getString(R.string.router_action_retry), retry)
            }
            // None/Keep: إشعار انتقالي لحظة بدء الخدمة (startForeground إلزامي خلال ثوانٍ) قبل أول خطة فعلية
            else -> b.setContentTitle(context.getString(R.string.conn_notif_channel))
                .setContentText(context.getString(R.string.conn_notif_reconnecting_text))
        }
        // آخر إجراء دائماً: إنهاء التشغيل (لا تسجيل خروج ولا حذف إعدادات)
        b.addAction(0, context.getString(R.string.conn_notif_action_exit), exit)
        return b.build()
    }

    private fun usersLine(context: Context, users: LiveUsers): String = when (users) {
        is LiveUsers.Known -> context.getString(R.string.conn_notif_users_fmt, users.count)
        LiveUsers.Unknown -> context.getString(R.string.conn_notif_users_unknown)
    }

    private fun updatedSuffix(context: Context, users: LiveUsers): String = when (users) {
        is LiveUsers.Known ->
            " (" + context.getString(R.string.conn_notif_updated_fmt, SimpleDateFormat("HH:mm:ss", Locale.ENGLISH).format(Date(users.atMillis))) + ")"
        LiveUsers.Unknown -> ""
    }
}
