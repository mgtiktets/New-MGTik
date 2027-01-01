package ps.mgtik.hotspot.data.repository

import kotlinx.coroutines.flow.Flow
import ps.mgtik.hotspot.core.result.AppResult
import ps.mgtik.hotspot.data.cloud.source.CloudSupportDataSource
import ps.mgtik.hotspot.domain.model.*
import ps.mgtik.hotspot.domain.repository.ISupportRepository
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class SupportRepositoryImpl @Inject constructor(
    private val source: CloudSupportDataSource
) : ISupportRepository {
    override fun observeTickets(status: TicketStatus?, type: TicketType?, limit: Int): Flow<List<SupportTicket>> =
        source.observeTickets(status, type, limit)

    override fun observeUnreadTickets(): Flow<List<SupportTicket>> = source.observeUnreadTickets()
    override fun observeTicket(ticketId: String): Flow<SupportTicket?> = source.observeTicket(ticketId)
    override fun observeMessages(ticketId: String, limit: Int): Flow<List<SupportMessage>> = source.observeMessages(ticketId, limit)
    override suspend fun counts(): AppResult<SupportCounts> = source.loadCounts()
    override suspend fun history(ticketId: String): AppResult<List<TicketHistoryEvent>> = source.loadHistory(ticketId)
    override suspend fun reply(ticket: SupportTicket, messageId: String, text: String, previewOverride: String?): AppResult<Unit> =
        source.sendReply(ticket, messageId, text, previewOverride)
    override suspend fun ticketsPage(cursor: String?, pageSize: Int): AppResult<List<SupportTicket>> = source.loadTicketsPage(cursor, pageSize)
    override suspend fun changeStatus(ticket: SupportTicket, to: TicketStatus): AppResult<Unit> = source.changeStatus(ticket, to)
    override suspend fun markRead(ticketId: String): AppResult<Unit> = source.markRead(ticketId)
    override suspend fun editMessage(ticket: SupportTicket, message: SupportMessage, newText: String): AppResult<Unit> = source.editMessage(ticket, message, newText)
    override suspend fun deleteMessage(ticket: SupportTicket, message: SupportMessage): AppResult<Unit> = source.deleteMessage(ticket, message)
    override suspend fun deleteTicket(ticketId: String): AppResult<Unit> = source.deleteTicket(ticketId)
}
