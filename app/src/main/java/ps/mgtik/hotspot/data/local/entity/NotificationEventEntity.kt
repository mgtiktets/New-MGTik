package ps.mgtik.hotspot.data.local.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import ps.mgtik.hotspot.data.mapping.toEnumOrNull
import ps.mgtik.hotspot.domain.model.MgtikNotification
import ps.mgtik.hotspot.domain.model.NotificationCategory
import ps.mgtik.hotspot.domain.model.NotificationLevel
import ps.mgtik.hotspot.domain.model.NotificationSource

/**
 * NotificationEventEntity - سجل الإشعارات المحلي (الكتابة المحلية أولاً، المرحلة 1 من خطة الإشعارات).
 * المصدر الوحيد للعرض في S20 (يُدمج معه ما في Firestore بالمعرّف). [synced] = رُفع إلى Firestore (أو سُلّم لطابور كتابته).
 * [adminUid] فارغ = حدث نُشر بلا جلسة؛ يُتبنّى لأول أدمن يسجّل الدخول (مشروع بأدمن وحيد).
 * عمود القيم النصية (level/source/category) تُخزَّن بالاسم؛ مجهول (نسخة أحدث) يُقرأ بقيمة آمنة ولا يُسقط الصف.
 */
@Entity(
    tableName = "notification_event",
    indices = [Index(value = ["admin_uid", "occurred_at"])]
)
data class NotificationEventEntity(
    @PrimaryKey val id: String,
    @ColumnInfo(name = "admin_uid") val adminUid: String,
    val title: String,
    val message: String,
    val category: String,
    val level: String,
    val source: String,
    val status: String?,
    @ColumnInfo(name = "target_type") val targetType: String?,
    @ColumnInfo(name = "target_id") val targetId: String?,
    @ColumnInfo(name = "target_tab") val targetTab: String?,
    @ColumnInfo(name = "ref_id") val refId: String?,
    val detail: String?,
    @ColumnInfo(name = "dedup_key") val dedupKey: String?,
    @ColumnInfo(name = "repeat_count") val repeatCount: Int,
    @ColumnInfo(name = "is_read") val isRead: Boolean,
    @ColumnInfo(name = "occurred_at") val timestamp: Long,
    val synced: Boolean,
    @ColumnInfo(name = "tray_pending") val trayPending: Boolean = false
) {
    fun toDomain(): MgtikNotification = MgtikNotification(
        id = id,
        title = title,
        message = message,
        category = category.toEnumOrNull<NotificationCategory>() ?: NotificationCategory.SYSTEM,
        isRead = isRead,
        timestamp = timestamp,
        adminUid = adminUid,
        targetType = targetType,
        targetId = targetId,
        level = level.toEnumOrNull<NotificationLevel>() ?: NotificationLevel.INFO,
        source = source.toEnumOrNull<NotificationSource>() ?: NotificationSource.APP,
        status = status,
        targetTab = targetTab,
        refId = refId,
        detail = detail,
        dedupKey = dedupKey,
        repeatCount = repeatCount
    )

    companion object {
        fun fromDomain(n: MgtikNotification, adminUid: String, synced: Boolean, trayPending: Boolean = false) = NotificationEventEntity(
            id = n.id,
            adminUid = adminUid,
            title = n.title,
            message = n.message,
            category = n.category.name,
            level = n.level.name,
            source = n.source.name,
            status = n.status,
            targetType = n.targetType,
            targetId = n.targetId,
            targetTab = n.targetTab,
            refId = n.refId,
            detail = n.detail,
            dedupKey = n.dedupKey,
            repeatCount = n.repeatCount,
            isRead = n.isRead,
            timestamp = n.timestamp,
            synced = synced,
            trayPending = trayPending
        )
    }
}
