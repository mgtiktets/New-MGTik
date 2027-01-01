package ps.mgtik.hotspot.domain.notification

import ps.mgtik.hotspot.domain.model.NotificationLevel
import ps.mgtik.hotspot.domain.model.NotificationSource

/**
 * NotificationPolicy - قرار إظهار إشعار النظام (الشريط) بحسب تفضيلات المستوى/المصدر (§4.7).
 * - الحرجة (CRITICAL) تُظهَر دائماً ولا يوقفها أي تفضيل.
 * - ما سوى الحرجة يُظهَر فقط إن فُعِّل مستواه ومصدره.
 * - التسجيل في مركز الإشعارات لا يتأثر بالتفضيلات (التعطيل يمنع الشريط فقط فلا يضيع التشخيص).
 */
object NotificationPolicy {
    data class Settings(
        val errors: Boolean = true,
        val warnings: Boolean = true,
        val successInfo: Boolean = true,
        val backup: Boolean = true,
        val cleanup: Boolean = true
    )

    fun showInTray(level: NotificationLevel, source: NotificationSource, s: Settings): Boolean {
        if (level.isCritical) return true
        val levelOn = when (level) {
            NotificationLevel.ERROR -> s.errors
            NotificationLevel.WARNING -> s.warnings
            NotificationLevel.INFO, NotificationLevel.SUCCESS -> s.successInfo
            NotificationLevel.CRITICAL -> true
        }
        val sourceOn = when (source) {
            NotificationSource.BACKUP -> s.backup
            NotificationSource.CLEANUP -> s.cleanup
            else -> true
        }
        return levelOn && sourceOn
    }
}
