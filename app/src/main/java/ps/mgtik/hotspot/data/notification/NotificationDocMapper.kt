package ps.mgtik.hotspot.data.notification

import ps.mgtik.hotspot.data.mapping.toEnumOrNull
import ps.mgtik.hotspot.domain.model.MgtikNotification
import ps.mgtik.hotspot.domain.model.NotificationCategory
import ps.mgtik.hotspot.domain.model.NotificationLevel
import ps.mgtik.hotspot.domain.model.NotificationSource

/**
 * NotificationDocMapper - تحويل مستند Firestore (مجموعة notifications) ⇄ [MgtikNotification]، دون اعتماد على Firebase
 * (يعمل على Map عادية فيُختبر على JVM).
 *
 * التوافق للخلف: المستندات القديمة (بلا level/source/...) تُقرأ بقيم افتراضية (INFO/APP)؛ القيم المجهولة (نسخة أحدث)
 * لا تُسقط المستند. الحقول الجديدة الاختيارية لا تُكتب إلا إن كانت غير فارغة، فلا يتغيّر شكل المستندات القديمة.
 */
object NotificationDocMapper {
    const val FIELD_ADMIN_UID = "adminUid"

    fun fromMap(id: String, data: Map<String, Any?>, nowFallback: Long = System.currentTimeMillis()): MgtikNotification =
        MgtikNotification(
            id = id,
            title = data["title"] as? String ?: "",
            message = data["message"] as? String ?: "",
            category = (data["category"] as? String).toEnumOrNull<NotificationCategory>() ?: NotificationCategory.SYSTEM,
            isRead = data["isRead"] as? Boolean ?: false,
            timestamp = (data["timestamp"] as? Number)?.toLong() ?: nowFallback,
            adminUid = data[FIELD_ADMIN_UID] as? String ?: "",
            targetType = data["targetType"] as? String,
            targetId = data["targetId"] as? String,
            level = (data["level"] as? String).toEnumOrNull<NotificationLevel>() ?: NotificationLevel.INFO,
            source = (data["source"] as? String).toEnumOrNull<NotificationSource>() ?: NotificationSource.APP,
            status = data["status"] as? String,
            targetTab = data["targetTab"] as? String,
            refId = data["refId"] as? String,
            detail = data["detail"] as? String,
            dedupKey = data["dedupKey"] as? String,
            repeatCount = ((data["repeatCount"] as? Number)?.toInt() ?: 1).coerceAtLeast(1)
        )

    fun toMap(item: MgtikNotification, uid: String): Map<String, Any> {
        val data = hashMapOf<String, Any>(
            FIELD_ADMIN_UID to uid,
            "title" to item.title,
            "message" to item.message,
            "category" to item.category.name,
            "isRead" to item.isRead,
            "timestamp" to item.timestamp,
            "level" to item.level.name,
            "source" to item.source.name,
            "repeatCount" to item.repeatCount
        )
        item.targetType.nonBlank()?.let { data["targetType"] = it }
        item.targetId.nonBlank()?.let { data["targetId"] = it }
        item.status.nonBlank()?.let { data["status"] = it }
        item.targetTab.nonBlank()?.let { data["targetTab"] = it }
        item.refId.nonBlank()?.let { data["refId"] = it }
        item.detail.nonBlank()?.let { data["detail"] = it }
        item.dedupKey.nonBlank()?.let { data["dedupKey"] = it }
        return data
    }

    private fun String?.nonBlank(): String? = this?.takeIf { it.isNotBlank() }
}
