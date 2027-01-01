package ps.mgtik.hotspot.data.local.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import kotlinx.serialization.Serializable

/*
 * قوالب الردود وأحداث الدعم والإرسال الجماعي - محلية دائمة في MgtikCoreDatabase (بلا Firestore).
 * لا تُخزَّن هنا نصوص مُصيَّرة (rendered) ولا أي قيمة حساسة: القالب يحمل {{متغيرات}} فقط، والأحداث بيانات وصفية.
 */

/**
 * نوع مشكلة (موضوع) يحرره المستخدم: [code] ثابت بعد الإنشاء (تُربط به القوالب وفهرس التذاكر)، والاسم والكلمات المفتاحية قابلان للتعديل.
 * [keywords] كلمات مفصولة بسطر جديد تستعملها قواعد الاقتراح التلقائي لنوع المشكلة.
 */
@Serializable
@Entity(tableName = "support_topic")
data class SupportTopicEntity(
    @PrimaryKey @ColumnInfo(name = "topic_code") val code: String,
    val label: String,
    val keywords: String,
    @ColumnInfo(name = "sort_order") val sortOrder: Int,
    @ColumnInfo(name = "updated_at") val updatedAt: Long
)

@Serializable
@Entity(tableName = "reply_category")
data class ReplyCategoryEntity(
    @PrimaryKey @ColumnInfo(name = "category_id") val categoryId: String,
    val name: String,
    @ColumnInfo(name = "sort_order") val sortOrder: Int
)

/** [topics] رموز [SupportTopicEntity] مفصولة بفاصلة (ربط يحرره المستخدم لاقتراح القالب). */
@Serializable
@Entity(
    tableName = "reply_template",
    foreignKeys = [ForeignKey(entity = ReplyCategoryEntity::class, parentColumns = ["category_id"], childColumns = ["category_id"], onDelete = ForeignKey.RESTRICT)],
    indices = [Index("category_id")]
)
data class ReplyTemplateEntity(
    @PrimaryKey @ColumnInfo(name = "template_id") val templateId: String,
    @ColumnInfo(name = "category_id") val categoryId: String,
    val title: String,
    val topics: String,
    val favorite: Boolean,
    @ColumnInfo(name = "sort_order") val sortOrder: Int,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    @ColumnInfo(name = "updated_at") val updatedAt: Long
)

/** صيغة نص للقالب: STANDARD (الأساسية) / SHORT / DETAILED / FORMAL. */
@Serializable
@Entity(
    tableName = "reply_template_variant",
    primaryKeys = ["template_id", "kind"],
    foreignKeys = [ForeignKey(entity = ReplyTemplateEntity::class, parentColumns = ["template_id"], childColumns = ["template_id"], onDelete = ForeignKey.CASCADE)]
)
data class ReplyTemplateVariantEntity(
    @ColumnInfo(name = "template_id") val templateId: String,
    val kind: String,
    val body: String
)

/**
 * حدث تشغيلي مسجَّل (مصدر الإحصائيات الوحيد). [eventId] حتمي فلا يتكرر الحدث نفسه:
 * REPLY_SENT = "reply:<messageId>"، BULK_ITEM_* = "bulk:<batchId>:<ticketId>"، TOPIC_SET = "topic:<ticketId>" (الأحدث يحل محل السابق).
 * [responseMs] زمن الرد منذ آخر رسالة عميل (إن كان معروفاً).
 */
@Serializable
@Entity(tableName = "support_event", indices = [Index(value = ["type", "at"]), Index("template_id")])
data class SupportEventEntity(
    @PrimaryKey @ColumnInfo(name = "event_id") val eventId: String,
    val type: String,
    @ColumnInfo(name = "ticket_id") val ticketId: String?,
    @ColumnInfo(name = "customer_key") val customerKey: String?,
    @ColumnInfo(name = "template_id") val templateId: String?,
    @ColumnInfo(name = "batch_id") val batchId: String?,
    val topic: String?,
    @ColumnInfo(name = "response_ms") val responseMs: Long?,
    val at: Long
) {
    companion object {
        const val REPLY_SENT = "REPLY_SENT"
        const val BULK_ITEM_SENT = "BULK_ITEM_SENT"
        const val BULK_ITEM_FAILED = "BULK_ITEM_FAILED"
        const val TOPIC_SET = "TOPIC_SET"
    }
}

/** دفعة إرسال جماعي. [body] نص القالب بمتغيراته وقت الإنشاء (بلا أسرار: القوالب الحساسة ممنوعة جماعياً) لإعادة المحاولة. */
@Serializable
@Entity(tableName = "bulk_batch", indices = [Index("created_at")])
data class BulkBatchEntity(
    @PrimaryKey @ColumnInfo(name = "batch_id") val batchId: String,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    @ColumnInfo(name = "template_id") val templateId: String?,
    @ColumnInfo(name = "template_title") val templateTitle: String,
    val body: String,
    val total: Int
)

/** نتيجة تذكرة واحدة داخل دفعة. state: PENDING / SENT / FAILED / SKIPPED. */
@Serializable
@Entity(
    tableName = "bulk_item",
    primaryKeys = ["batch_id", "ticket_id"],
    foreignKeys = [ForeignKey(entity = BulkBatchEntity::class, parentColumns = ["batch_id"], childColumns = ["batch_id"], onDelete = ForeignKey.CASCADE)]
)
data class BulkItemEntity(
    @ColumnInfo(name = "batch_id") val batchId: String,
    @ColumnInfo(name = "ticket_id") val ticketId: String,
    val state: String,
    val reason: String?,
    val error: String?,
    @ColumnInfo(name = "updated_at") val updatedAt: Long
) {
    companion object {
        const val PENDING = "PENDING"
        const val SENT = "SENT"
        const val FAILED = "FAILED"
        const val SKIPPED = "SKIPPED"
    }
}
