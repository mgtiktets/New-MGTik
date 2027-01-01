package ps.mgtik.hotspot.domain.repository

import kotlinx.coroutines.flow.Flow
import ps.mgtik.hotspot.core.result.AppResult
import ps.mgtik.hotspot.domain.model.*

/** ISupportRepository - تذاكر الدعم الفني (Firestore). كل المستمعات باردة وتلغى بإلغاء التجميع. */
interface ISupportRepository {
    fun observeTickets(status: TicketStatus?, type: TicketType?, limit: Int): Flow<List<SupportTicket>>
    fun observeUnreadTickets(): Flow<List<SupportTicket>>
    fun observeTicket(ticketId: String): Flow<SupportTicket?>
    fun observeMessages(ticketId: String, limit: Int): Flow<List<SupportMessage>>
    suspend fun counts(): AppResult<SupportCounts>
    suspend fun history(ticketId: String): AppResult<List<TicketHistoryEvent>>
    /** [previewOverride] بديل لمعاينة آخر رسالة (للرسائل الحساسة)؛ null = أول 80 حرفاً من النص. */
    suspend fun reply(ticket: SupportTicket, messageId: String, text: String, previewOverride: String? = null): AppResult<Unit>
    /** قراءة صفحة واحدة بترتيب آخر نشاط (للمسح الخلفي لفهرس العملاء). [cursor] شامل. */
    suspend fun ticketsPage(cursor: String?, pageSize: Int): AppResult<List<SupportTicket>>
    suspend fun changeStatus(ticket: SupportTicket, to: TicketStatus): AppResult<Unit>
    suspend fun markRead(ticketId: String): AppResult<Unit>
    /** تعديل نص رسالة إدارة (لا رسائل العميل ولا النظام). */
    suspend fun editMessage(ticket: SupportTicket, message: SupportMessage, newText: String): AppResult<Unit>
    suspend fun deleteMessage(ticket: SupportTicket, message: SupportMessage): AppResult<Unit>
    /** حذف التذكرة ورسائلها كلياً من السحابة (لا تراجع). */
    suspend fun deleteTicket(ticketId: String): AppResult<Unit>
}
