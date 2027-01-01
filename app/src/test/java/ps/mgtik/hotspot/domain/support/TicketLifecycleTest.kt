package ps.mgtik.hotspot.domain.support

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import ps.mgtik.hotspot.domain.model.*
import ps.mgtik.hotspot.domain.model.TicketStatus.*

class TicketLifecycleTest {

    @Test fun `no status can transition to itself`() {
        TicketStatus.entries.forEach { assertFalse(TicketLifecycle.canTransition(it, it)) }
    }

    @Test fun `new cannot go to waiting customer`() {
        assertFalse(TicketLifecycle.canTransition(NEW, WAITING_CUSTOMER))
        assertTrue(TicketLifecycle.canTransition(NEW, REVIEWING))
    }

    @Test fun `closed can only be reopened to reviewing`() {
        assertEquals(setOf(REVIEWING), TicketLifecycle.allowedTransitions(CLOSED))
        assertTrue(TicketLifecycle.isReopen(CLOSED, REVIEWING))
        assertTrue(TicketLifecycle.isReopen(RESOLVED, REVIEWING))
        assertFalse(TicketLifecycle.isReopen(REPLIED, REVIEWING))
    }

    @Test fun `nothing may jump back to new`() {
        TicketStatus.entries.forEach { assertFalse(TicketLifecycle.canTransition(it, NEW)) }
    }

    @Test fun `reply is blocked on resolved and closed only`() {
        assertFalse(TicketLifecycle.canReply(RESOLVED))
        assertFalse(TicketLifecycle.canReply(CLOSED))
        listOf(NEW, REVIEWING, REPLIED, WAITING_CUSTOMER).forEach { assertTrue(TicketLifecycle.canReply(it)) }
    }

    @Test fun `admin reply moves new and reviewing to replied`() {
        assertEquals(REPLIED, TicketLifecycle.statusAfterAdminReply(NEW))
        assertEquals(REPLIED, TicketLifecycle.statusAfterAdminReply(REVIEWING))
        assertEquals(WAITING_CUSTOMER, TicketLifecycle.statusAfterAdminReply(WAITING_CUSTOMER))
        assertEquals(REPLIED, TicketLifecycle.statusAfterAdminReply(REPLIED))
    }

    @Test fun `customer message reopens resolved and closed and wakes replied tickets`() {
        assertEquals(REVIEWING, TicketLifecycle.statusAfterCustomerMessage(RESOLVED))
        assertEquals(REVIEWING, TicketLifecycle.statusAfterCustomerMessage(CLOSED))
        assertEquals(REVIEWING, TicketLifecycle.statusAfterCustomerMessage(REPLIED))
        assertEquals(REVIEWING, TicketLifecycle.statusAfterCustomerMessage(WAITING_CUSTOMER))
        assertEquals(NEW, TicketLifecycle.statusAfterCustomerMessage(NEW))
        assertEquals(REVIEWING, TicketLifecycle.statusAfterCustomerMessage(REVIEWING))
    }
}
