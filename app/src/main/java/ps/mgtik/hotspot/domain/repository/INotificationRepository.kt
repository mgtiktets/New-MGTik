package ps.mgtik.hotspot.domain.repository

import kotlinx.coroutines.flow.Flow
import ps.mgtik.hotspot.core.result.AppResult
import ps.mgtik.hotspot.domain.model.MgtikNotification

/**
 * INotificationRepository - عقد مركز الإشعارات والتنبيهات الحية (S20)
 * تم توحيده لاستخدام MgtikNotification حسب DomainEntities.kt (§6)
 */
interface INotificationRepository {
    fun getNotifications(): Flow<List<MgtikNotification>>
    fun getUnreadCount(): Flow<Int>
    suspend fun markAsRead(notificationId: String): AppResult<Unit>
    suspend fun markAllAsRead(): AppResult<Unit>
    suspend fun deleteNotification(notificationId: String): AppResult<Unit>
    suspend fun clearAllNotifications(): AppResult<Unit>
    /** يحذف المقروء غير الحرج فقط (محلياً وسحابياً). */
    suspend fun clearReadNotifications(): AppResult<Unit>

    /** يكتب محلياً أولاً مع حالة تسليم الشريط الاختيارية، ثم يحاول الرفع؛ النجاح = حُفظ محلياً. */
    suspend fun addNotification(notification: MgtikNotification, trayPending: Boolean = false): AppResult<Unit>

    /** يرفع الأحداث المحلية غير المزامَنة إلى Firestore ويطبّق سياسة الاحتفاظ؛ آمن للاستدعاء المتكرر ولا يرمي. */
    suspend fun syncPending()

    /** عناصر شريط Android التي بقيت معلّقة بعد إغلاق/تعطل العملية. */
    suspend fun pendingTrayNotifications(): List<MgtikNotification>
    suspend fun markTrayDelivered(notificationId: String, timestamp: Long): Boolean
}
