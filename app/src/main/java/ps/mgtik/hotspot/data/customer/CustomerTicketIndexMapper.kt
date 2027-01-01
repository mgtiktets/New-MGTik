package ps.mgtik.hotspot.data.customer

import ps.mgtik.hotspot.data.local.entity.CustomerTicketIndexEntity
import ps.mgtik.hotspot.domain.model.SupportTicket
import ps.mgtik.hotspot.domain.support.PhoneNormalizer

/**
 * يحوّل تذكرة إلى سطر فهرس عميل (بيانات وصفية فقط، لا نص رسائل ولا وصف مشكلة).
 * يعيد null إن لم يحمل contact رقماً موثوقاً: لا يُربط عميل بتخمين.
 */
fun SupportTicket.toCustomerIndexEntity(defaultCountryCode: String, now: Long): CustomerTicketIndexEntity? {
    val key = PhoneNormalizer.normalize(contact, defaultCountryCode) ?: return null
    return CustomerTicketIndexEntity(
        ticketId = id, customerKey = key, username = username, type = type.name, status = status.name,
        createdAt = createdAt, lastMessageAt = lastMessageAt, messageCount = messageCount, topic = null, indexedAt = now
    )
}
