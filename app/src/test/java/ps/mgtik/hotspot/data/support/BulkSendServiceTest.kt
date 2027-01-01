package ps.mgtik.hotspot.data.support

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import ps.mgtik.hotspot.core.result.ApiError
import ps.mgtik.hotspot.core.result.AppResult
import ps.mgtik.hotspot.data.local.dao.BulkDao
import ps.mgtik.hotspot.data.local.entity.BulkBatchEntity
import ps.mgtik.hotspot.data.local.entity.BulkItemEntity
import ps.mgtik.hotspot.domain.model.*
import ps.mgtik.hotspot.domain.repository.ISupportRepository
import ps.mgtik.hotspot.domain.support.BulkPlanner

class BulkSendServiceTest {
    private class FakeBulkDao : BulkDao {
        val batches = mutableMapOf<String, BulkBatchEntity>()
        val items = mutableMapOf<Pair<String, String>, BulkItemEntity>()
        override suspend fun putBatch(item: BulkBatchEntity) { batches[item.batchId] = item }
        override suspend fun putItems(items: List<BulkItemEntity>) { items.forEach { this.items[it.batchId to it.ticketId] = it } }
        override suspend fun setItem(batchId: String, ticketId: String, state: String, reason: String?, error: String?, at: Long) {
            items[batchId to ticketId] = items.getValue(batchId to ticketId).copy(state = state, reason = reason, error = error, updatedAt = at)
        }
        override suspend fun batch(id: String) = batches[id]
        override suspend fun items(id: String) = items.values.filter { it.batchId == id }.sortedBy { it.ticketId }
        override fun observeItems(id: String): Flow<List<BulkItemEntity>> = flowOf(emptyList())
        override fun observeRecent(limit: Int): Flow<List<BulkBatchEntity>> = flowOf(emptyList())
        override suspend fun allBatches() = batches.values.toList()
        override suspend fun allItems() = items.values.toList()
    }

    private class FakeSupport : ISupportRepository {
        val written = mutableListOf<Triple<String, String, String?>>() // ticketId, messageId, preview
        var failFor = emptySet<String>()
        override suspend fun reply(ticket: SupportTicket, messageId: String, text: String, previewOverride: String?): AppResult<Unit> {
            if (ticket.id in failFor) return AppResult.Error(ApiError(ApiError.CODE_NETWORK_UNAVAILABLE, "offline"))
            written += Triple(ticket.id, messageId, previewOverride); return AppResult.Success(Unit)
        }
        override fun observeTickets(status: TicketStatus?, type: TicketType?, limit: Int): Flow<List<SupportTicket>> = TODO()
        override fun observeUnreadTickets(): Flow<List<SupportTicket>> = TODO()
        override fun observeTicket(ticketId: String): Flow<SupportTicket?> = TODO()
        override fun observeMessages(ticketId: String, limit: Int): Flow<List<SupportMessage>> = TODO()
        override suspend fun counts(): AppResult<SupportCounts> = TODO()
        override suspend fun history(ticketId: String): AppResult<List<TicketHistoryEvent>> = TODO()
        override suspend fun changeStatus(ticket: SupportTicket, to: TicketStatus): AppResult<Unit> = TODO()
        override suspend fun markRead(ticketId: String): AppResult<Unit> = TODO()
        override suspend fun editMessage(ticket: SupportTicket, message: SupportMessage, newText: String): AppResult<Unit> = TODO()
        override suspend fun deleteMessage(ticket: SupportTicket, message: SupportMessage): AppResult<Unit> = TODO()
        override suspend fun deleteTicket(ticketId: String): AppResult<Unit> = TODO()
        override suspend fun ticketsPage(cursor: String?, pageSize: Int): AppResult<List<SupportTicket>> = TODO()
    }

    private fun t(id: String, status: TicketStatus = TicketStatus.NEW) = SupportTicket(
        id = id, type = TicketType.PROBLEM, username = "u$id", contact = "0597123456", description = "", status = status,
        createdAt = "", updatedAt = "", lastMessageAt = "", lastMessagePreview = "", lastMessageSender = MessageSender.CUSTOMER,
        unreadByAdmin = 0, unreadByCustomer = 0, messageCount = 0
    )

    private val tickets = mapOf("a" to t("a"), "b" to t("b"), "c" to t("c"))
    private val values = { x: SupportTicket -> mapOf("customer_name" to "عميل ${x.id}") }
    private val recorded = mutableListOf<Pair<String, Boolean>>()
    private val support = FakeSupport()
    private val dao = FakeBulkDao()
    private val service = BulkSendService(dao, support) { _, ticket, _, sent, _ -> recorded += ticket.id to sent }

    private suspend fun committed(): String {
        val plan = service.plan("مرحباً {{customer_name}}", tickets.values.toList(), values) as BulkPlanner.Plan.Ready
        return service.commit(plan, "tpl", "ترحيب", "مرحباً {{customer_name}}")
    }

    @Test fun `commit stores pending items and rejects sensitive templates`() = runBlocking {
        val id = committed()
        assertEquals(3, dao.items(id).count { it.state == BulkItemEntity.PENDING })
        val ready = BulkPlanner.Plan.Ready(emptyList())
        try { service.commit(ready, null, "x", "{{password}}"); fail() } catch (_: IllegalArgumentException) { }
    }

    @Test fun `sends once with deterministic ids and a second run sends nothing`() = runBlocking {
        val id = committed()
        val s1 = service.execute(id, false, { tickets[it] }, values)
        assertEquals(3, s1.sent)
        val s2 = service.execute(id, false, { tickets[it] }, values)
        assertEquals(0, s2.sent + s2.failed)
        assertEquals(3, support.written.size)
        assertEquals(support.written.map { it.second }.toSet(), tickets.keys.map { BulkPlanner.messageId(id, it) }.toSet())
    }

    @Test fun `failed tickets are retried alone with the same message id`() = runBlocking {
        val id = committed()
        support.failFor = setOf("b")
        val s1 = service.execute(id, false, { tickets[it] }, values)
        assertEquals(2, s1.sent); assertEquals(1, s1.failed)
        support.failFor = emptySet()
        val s2 = service.retryFailed(id, { tickets[it] }, values)
        assertEquals(1, s2.sent); assertEquals(0, s2.failed)
        assertEquals(3, support.written.size)
        assertEquals(BulkPlanner.messageId(id, "b"), support.written.last().second)
    }

    @Test fun `ticket closed after planning is not sent and is reported failed`() = runBlocking {
        val id = committed()
        val closed = tickets + ("c" to t("c", TicketStatus.CLOSED))
        val s = service.execute(id, false, { closed[it] }, values)
        assertEquals(2, s.sent); assertEquals(1, s.failed)
        assertEquals(BulkItemEntity.FAILED, dao.items(id).first { it.ticketId == "c" }.state)
        assertTrue(support.written.none { it.first == "c" })
    }

    @Test fun `every send carries a safe preview override`() = runBlocking {
        val id = committed(); service.execute(id, false, { tickets[it] }, values)
        assertTrue(support.written.all { !it.third.isNullOrBlank() })
    }
}
