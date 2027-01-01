package ps.mgtik.hotspot.ui.navigation

import androidx.navigation.NavController
import ps.mgtik.hotspot.ops.tasks.TaskLink

/** تلميح لمرة واحدة: يفتح شاشة الوحدة على قسم الجدولة لا على صفحتها الأولى. */
object TaskTabHint {
    @Volatile private var cleanupRouter: Boolean? = null
    @Volatile private var localDbBackup = false

    fun setCleanup(router: Boolean) { cleanupRouter = router }
    /** null = فُتحت الشاشة من غير مركز المهام. */
    fun consumeCleanup(): Boolean? = cleanupRouter.also { cleanupRouter = null }

    fun setLocalDbBackup() { localDbBackup = true }
    fun consumeLocalDbBackup(): Boolean = localDbBackup.also { localDbBackup = false }
}

/** فتح الوحدة المالكة لمهمة. الروابط الداخلية لمركز العمليات (الطرفية، السكربتات) تُعالج داخله. */
fun NavController.navigateToTaskOwner(link: TaskLink) {
    val screen = when (link) {
        TaskLink.OfflineQueue -> Screen.OfflineQueue
        TaskLink.NetworkCenter -> Screen.NetworkCenter
        TaskLink.UsageStats -> Screen.UsageStats
        TaskLink.BackupPolicies -> {
            NotificationTabHint.setBackupTab(NotificationTabs.BACKUP_POLICIES)
            Screen.BackupCenter
        }
        TaskLink.UmBackupTool -> {
            NotificationTabHint.setBackupTab(NotificationTabs.BACKUP_UM)
            Screen.BackupCenter
        }
        TaskLink.LocalDbBackup -> {
            TaskTabHint.setLocalDbBackup()
            Screen.LocalDatabaseCenter
        }
        is TaskLink.Cleanup -> {
            TaskTabHint.setCleanup(link.router)
            Screen.UmCleanup
        }
        TaskLink.TerminalSchedules, TaskLink.Scripts, is TaskLink.RouterTerminal -> return
    }
    navigate(screen.route) { launchSingleTop = true }
}
