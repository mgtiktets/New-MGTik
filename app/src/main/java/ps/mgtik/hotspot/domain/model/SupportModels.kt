package ps.mgtik.hotspot.domain.model

/** حالات التذكرة (دورة الحياة في [ps.mgtik.hotspot.domain.support.TicketLifecycle]). */
enum class TicketStatus { NEW, REVIEWING, REPLIED, WAITING_CUSTOMER, RESOLVED, CLOSED }

enum class TicketType { PROBLEM, INQUIRY }

enum class MessageSender { CUSTOMER, ADMIN }

/** TEXT رسالة عادية، SYSTEM رسالة نظام (إغلاق/إعادة فتح) تُعرض وسطاً وبلا هوية مرسل. */
enum class SupportMessageType { TEXT, SYSTEM }

/**
 * تذكرة دعم (مستند support_tickets/{id}). المعرّف العشوائي الطويل هو رمز متابعة العميل نفسه.
 * التواريخ نص ISO-8601 بتوقيت UTC بصيغة ثابتة (yyyy-MM-dd'T'HH:mm:ss.SSS'Z') فيصحّ ترتيبها نصياً.
 */
data class SupportTicket(
    val id: String,
    val type: TicketType,
    val username: String,
    val contact: String,
    val description: String,
    val status: TicketStatus,
    val createdAt: String,
    val updatedAt: String,
    val lastMessageAt: String,
    val lastMessagePreview: String,
    val lastMessageSender: MessageSender,
    val unreadByAdmin: Int,
    val unreadByCustomer: Int,
    val messageCount: Int
) {
    /** رقم مختصر للعرض: آخر 6 خانات من المعرّف بأحرف كبيرة. */
    val shortId: String get() = id.takeLast(6).uppercase()
}

data class SupportMessage(
    val id: String,
    val sender: MessageSender,
    val message: String,
    val createdAt: String,
    val type: SupportMessageType,
    /** وقت آخر تعديل من الإدارة؛ null = لم تُعدَّل. */
    val editedAt: String? = null
)

/** حدث في سجل التغييرات الإدارية (support_tickets/{id}/history). */
data class TicketHistoryEvent(
    val id: String,
    val action: String,       // REPLIED | STATUS_CHANGED | CLOSED | REOPENED
    val fromStatus: String?,
    val toStatus: String?,
    val adminUid: String,
    val createdAt: String
)

/** مؤشرات الشاشة الرئيسية (استعلامات count، لا مستند عدّادات). */
data class SupportCounts(
    val new: Int = 0,
    val reviewing: Int = 0,
    val waitingAdmin: Int = 0,      // تذاكر فيها رسائل عميل غير مقروءة للإدارة
    val waitingCustomer: Int = 0,
    val resolved: Int = 0,
    val replied: Int = 0,
    val closed: Int = 0
)
