package ps.mgtik.hotspot.domain.support

import org.junit.Assert.*
import org.junit.Test
import ps.mgtik.hotspot.domain.model.*

class BulkStatusPlannerTest {
    private fun tk(id: String, s: TicketStatus) =
        SupportTicket(id, TicketType.PROBLEM, "u$id", "", "", s, "", "", "", "", MessageSender.CUSTOMER, 0, 0, 1)

    private val mixed = listOf(tk("1", TicketStatus.NEW), tk("2", TicketStatus.RESOLVED), tk("3", TicketStatus.CLOSED), tk("4", TicketStatus.CLOSED), tk("1", TicketStatus.NEW))

    @Test fun `close applies only where lifecycle allows and explains every skip`() {
        val p = BulkStatusPlanner.plan(mixed, TicketStatus.CLOSED)
        assertEquals(listOf("1", "2"), p.apply.map { it.id })
        assertEquals(
            listOf(BulkStatusPlanner.Reason.SAME_STATUS, BulkStatusPlanner.Reason.SAME_STATUS, BulkStatusPlanner.Reason.DUPLICATE),
            p.skips.map { it.reason }
        )
    }

    @Test fun `reopen is allowed from resolved and closed`() {
        val p = BulkStatusPlanner.plan(mixed.take(3), TicketStatus.REVIEWING)
        assertEquals(listOf("1", "2", "3"), p.apply.map { it.id })
    }

    @Test fun `illegal transitions are never applied`() {
        val p = BulkStatusPlanner.plan(mixed.take(3), TicketStatus.WAITING_CUSTOMER)
        assertTrue(p.apply.isEmpty())
        assertTrue(p.skips.all { it.reason == BulkStatusPlanner.Reason.ILLEGAL_TRANSITION })
    }

    @Test fun `targets list only statuses reachable for at least one ticket`() {
        assertEquals(listOf(TicketStatus.REVIEWING), BulkStatusPlanner.targets(listOf(tk("a", TicketStatus.CLOSED))))
        assertFalse(TicketStatus.NEW in BulkStatusPlanner.targets(mixed))
    }

    @Test fun `close and reopen notify the customer`() {
        assertTrue(BulkStatusPlanner.notifiesCustomer(TicketStatus.NEW, TicketStatus.CLOSED))
        assertTrue(BulkStatusPlanner.notifiesCustomer(TicketStatus.CLOSED, TicketStatus.REVIEWING))
        assertFalse(BulkStatusPlanner.notifiesCustomer(TicketStatus.NEW, TicketStatus.REVIEWING))
    }
}
