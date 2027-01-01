package ps.mgtik.hotspot.ui.navigation

import android.net.Uri
import androidx.navigation.NavController
import ps.mgtik.hotspot.domain.model.NotificationTarget

/** تبويبات الوجهات (قيم [ps.mgtik.hotspot.domain.model.MgtikNotification.targetTab]). */
object NotificationTabs {
    const val BACKUP_UM = "UM"
    const val BACKUP_ROUTER = "ROUTER"
    /** الصفحة الرئيسية لمركز النسخ (تنبيهات السياسات والصحة). */
    const val BACKUP_HOME = "HOME"
    const val BACKUP_POLICIES = "POLICIES"
}

/**
 * تلميح تبويب لمرة واحدة تقرؤه شاشة الوجهة عند فتحها من إشعار ([consumeBackupTab]) ثم يُمسح؛
 * الشاشات تحتفظ بتبويبها محلياً فلا تقبل وسيطاً في المسار.
 */
object NotificationTabHint {
    @Volatile private var backupTab: String? = null
    fun setBackupTab(tab: String?) { backupTab = tab }
    /** 0 = أدوات User Manager، 1 = أدوات Router، 2 = الرئيسية، 3 = السياسات، null = لا تلميح (الرئيسية). */
    fun consumeBackupTab(): Int? {
        val t = backupTab
        backupTab = null
        return when (t) {
            NotificationTabs.BACKUP_UM -> 0
            NotificationTabs.BACKUP_ROUTER -> 1
            NotificationTabs.BACKUP_HOME -> 2
            NotificationTabs.BACKUP_POLICIES -> 3
            else -> null
        }
    }
}

/** هل تكفي هذه الوجهة للفتح؟ بعض الوجهات لا تحتاج معرّفاً (شاشة واحدة). نقية للاختبار. */
fun isNotificationTargetOpenable(type: String?, id: String?): Boolean {
    if (type.isNullOrBlank()) return false
    return when (type) {
        NotificationTarget.SUPPORT, NotificationTarget.OFFLINE_QUEUE, NotificationTarget.ROUTER_CONNECTION,
        NotificationTarget.BACKUP, NotificationTarget.CLEANUP, NotificationTarget.OPS,
        NotificationTarget.FILES, NotificationTarget.NETWORK_SERVICES -> true
        NotificationTarget.INVOICE, NotificationTarget.ORDER, NotificationTarget.USER_DETAIL,
        NotificationTarget.GENERATION, NotificationTarget.NETWORK_DEVICE -> !id.isNullOrBlank()
        else -> false // UM_SYNC وغيره: لا شاشة مخصصة بعد؛ يبقى المستخدم في مركز الإشعارات
    }
}

/** فتح وجهة إشعار؛ مشتركة بين مركز الإشعارات وفتح التطبيق من إشعار النظام. وجهة مجهولة تُتجاهل بأمان. */
fun NavController.navigateToNotificationTarget(type: String, id: String, tab: String? = null, refId: String? = null) {
    if (!isNotificationTargetOpenable(type, id)) return
    when (type) {
        NotificationTarget.INVOICE -> navigate("${Screen.InvoiceDetail.route}/$id")
        NotificationTarget.ORDER -> navigate("${Screen.OrderDetail.route}/$id")
        NotificationTarget.OFFLINE_QUEUE -> navigate(Screen.OfflineQueue.route) { launchSingleTop = true }
        NotificationTarget.SUPPORT ->
            if (id.isBlank()) navigate(Screen.SupportTickets.route) { launchSingleTop = true }
            else navigate("${Screen.SupportTicketDetail.route}/${Uri.encode(id)}") { launchSingleTop = true }
        NotificationTarget.USER_DETAIL -> navigate("${Screen.UserDetail.route}/$id")
        NotificationTarget.GENERATION -> navigate("${Screen.ExecutionProgress.route}/$id")
        NotificationTarget.ROUTER_CONNECTION -> navigate(Screen.ConnectionDiagnostics.route) { launchSingleTop = true }
        NotificationTarget.NETWORK_DEVICE -> navigate("${Screen.NetworkDiscovery.route}?device=${Uri.encode(id)}") { launchSingleTop = true }
        NotificationTarget.BACKUP -> {
            NotificationTabHint.setBackupTab(tab)
            navigate(Screen.BackupCenter.route) { launchSingleTop = true }
        }
        NotificationTarget.CLEANUP -> navigate(Screen.UmCleanup.route) { launchSingleTop = true }
        NotificationTarget.OPS -> navigate(Screen.OperationsCenter.route) { launchSingleTop = true }
        NotificationTarget.FILES -> navigate(Screen.FileManager.route) { launchSingleTop = true }
        NotificationTarget.NETWORK_SERVICES -> navigate(Screen.NetworkServicesCenter.route) { launchSingleTop = true }
    }
}
