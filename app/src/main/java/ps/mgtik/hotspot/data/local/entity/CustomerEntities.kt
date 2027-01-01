package ps.mgtik.hotspot.data.local.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import kotlinx.serialization.Serializable

/*
 * ملف العميل (CRM مصغّر) - محلي دائم في MgtikCoreDatabase، بلا أي حقل جديد في Firestore.
 * مفتاح العميل = رقم الهاتف الموحَّد من PhoneNormalizer («+970…»)؛ لا دمج تلقائي لأرقام مختلفة.
 * قيد خصوصية: لا يُخزَّن هنا نص أي رسالة ولا كلمة مرور؛ الفهرس بيانات وصفية فقط وقراءة المحادثة تتم من السحابة بمعرّف التذكرة.
 */

@Serializable
@Entity(tableName = "customer")
data class CustomerProfileEntity(
    @PrimaryKey @ColumnInfo(name = "customer_key") val customerKey: String,
    @ColumnInfo(name = "display_name") val displayName: String?,
    /** تقييم العميل نفسه (1..5) يدوياً؛ null = غير مقيَّم. منفصل تماماً عن جودة الخدمة. */
    val rating: Int?,
    /** مستخدم هوتسبوت/UM مرتبط؛ لا يُربط إلا بتطابق تام لاسم المستخدم. */
    @ColumnInfo(name = "linked_username") val linkedUsername: String?,
    /** true = أكّده الموظف، false = مقترح (محتمل) من تطابق تلقائي. */
    @ColumnInfo(name = "linked_confirmed") val linkedConfirmed: Boolean,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    @ColumnInfo(name = "updated_at") val updatedAt: Long
)

/** ملاحظة داخلية لفريق الدعم (لا تصل للعميل). */
@Serializable
@Entity(
    tableName = "customer_note",
    foreignKeys = [ForeignKey(entity = CustomerProfileEntity::class, parentColumns = ["customer_key"], childColumns = ["customer_key"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("customer_key")]
)
data class CustomerNoteEntity(
    @PrimaryKey @ColumnInfo(name = "note_id") val noteId: String,
    @ColumnInfo(name = "customer_key") val customerKey: String,
    val text: String,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    @ColumnInfo(name = "updated_at") val updatedAt: Long
)

/** وسم على العميل (عميل متكرر، يحتاج متابعة…). */
@Serializable
@Entity(
    tableName = "customer_tag",
    primaryKeys = ["customer_key", "tag"],
    foreignKeys = [ForeignKey(entity = CustomerProfileEntity::class, parentColumns = ["customer_key"], childColumns = ["customer_key"], onDelete = ForeignKey.CASCADE)]
)
data class CustomerTagEntity(
    @ColumnInfo(name = "customer_key") val customerKey: String,
    val tag: String
)

/**
 * فهرس محلي لتذاكر العميل (بيانات وصفية فقط) يُبنى مما حُمّل من Firestore أو بالمسح الخلفي.
 * [createdAt]/[lastMessageAt] نصوص ISO UTC كما في السحابة. [topic] تصنيف المشكلة (يضعه الموظف أو المقترِح).
 */
@Serializable
@Entity(tableName = "customer_ticket", indices = [Index(value = ["customer_key", "last_message_at"])])
data class CustomerTicketIndexEntity(
    @PrimaryKey @ColumnInfo(name = "ticket_id") val ticketId: String,
    @ColumnInfo(name = "customer_key") val customerKey: String,
    val username: String,
    val type: String,
    val status: String,
    @ColumnInfo(name = "created_at") val createdAt: String,
    @ColumnInfo(name = "last_message_at") val lastMessageAt: String,
    @ColumnInfo(name = "message_count") val messageCount: Int,
    val topic: String?,
    @ColumnInfo(name = "indexed_at") val indexedAt: Long
)
