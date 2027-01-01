package ps.mgtik.hotspot.data.support

import ps.mgtik.hotspot.data.local.dao.CustomerDao
import ps.mgtik.hotspot.data.local.dao.SupportEventDao
import ps.mgtik.hotspot.data.local.entity.SupportEventEntity
import ps.mgtik.hotspot.domain.model.MessageSender
import ps.mgtik.hotspot.domain.model.SupportTicket
import ps.mgtik.hotspot.domain.support.SupportTime
import javax.inject.Inject
import javax.inject.Singleton

/**
 * SupportEventLog - تسجيل أحداث الدعم محلياً (مصدر الإحصائيات). معرّفات الأحداث حتمية فلا يتضاعف العدّ عند إعادة المحاولة.
 * لا يُسجَّل نص رسالة ولا أي قيمة حساسة: بيانات وصفية فقط. الأحداث تغطي ما أُرسل من هذا التطبيق على هذا الجهاز.
 */
@Singleton
class SupportEventLog @Inject constructor(
    private val events: SupportEventDao,
    private val customers: CustomerDao
) {
    /** رد فردي أُرسل؛ [responseMs] = الزمن منذ آخر رسالة عميل إن كانت آخر رسالة في التذكرة من العميل. */
    suspend fun recordReply(ticket: SupportTicket, messageId: String, templateId: String?, now: Long = System.currentTimeMillis()) {
        events.insertOnce(
            SupportEventEntity(
                eventId = "reply:$messageId", type = SupportEventEntity.REPLY_SENT, ticketId = ticket.id,
                customerKey = customers.customerKeyOfTicket(ticket.id), templateId = templateId, batchId = null, topic = null,
                responseMs = responseMs(ticket, now), at = now
            )
        )
    }

    suspend fun recordBulkItem(batchId: String, ticket: SupportTicket, templateId: String?, sent: Boolean, now: Long = System.currentTimeMillis()) {
        events.upsert(
            SupportEventEntity(
                eventId = "bulk:$batchId:${ticket.id}",
                type = if (sent) SupportEventEntity.BULK_ITEM_SENT else SupportEventEntity.BULK_ITEM_FAILED,
                ticketId = ticket.id, customerKey = customers.customerKeyOfTicket(ticket.id), templateId = templateId,
                batchId = batchId, topic = null, responseMs = null, at = now
            )
        )
    }

    /** تصنيف مشكلة تذكرة (الأحدث يحل محل السابق: كل تذكرة تُحسب مرة واحدة). */
    suspend fun recordTopic(ticketId: String, topicCode: String, now: Long = System.currentTimeMillis()) {
        events.upsert(
            SupportEventEntity(
                eventId = "topic:$ticketId", type = SupportEventEntity.TOPIC_SET, ticketId = ticketId,
                customerKey = customers.customerKeyOfTicket(ticketId), templateId = null, batchId = null, topic = topicCode,
                responseMs = null, at = now
            )
        )
    }

    companion object {
        /** زمن الرد: فقط إن كانت آخر رسالة من العميل وبتوقيت صالح وغير سالب. */
        fun responseMs(ticket: SupportTicket, now: Long): Long? {
            if (ticket.lastMessageSender != MessageSender.CUSTOMER) return null
            val at = SupportTime.parseMillis(ticket.lastMessageAt) ?: return null
            return (now - at).takeIf { it >= 0 }
        }
    }
}
