package ps.mgtik.hotspot.data.customer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import ps.mgtik.hotspot.domain.model.*

class CustomerTicketIndexMapperTest {
    private fun ticket(contact: String, id: String = "t1") = SupportTicket(
        id = id, type = TicketType.PROBLEM, username = "ali", contact = contact, description = "كلمة السر 1234",
        status = TicketStatus.NEW, createdAt = "2026-12-01T00:00:00.000Z", updatedAt = "2026-12-02T00:00:00.000Z",
        lastMessageAt = "2026-12-02T00:00:00.000Z", lastMessagePreview = "password: x", lastMessageSender = MessageSender.CUSTOMER,
        unreadByAdmin = 1, unreadByCustomer = 0, messageCount = 3
    )

    @Test fun `maps metadata under the normalized phone key`() {
        val e = ticket("059-712-3456").toCustomerIndexEntity("970", now = 5L)!!
        assertEquals("+970597123456", e.customerKey)
        assertEquals("t1", e.ticketId); assertEquals("ali", e.username)
        assertEquals("PROBLEM", e.type); assertEquals("NEW", e.status)
        assertEquals(3, e.messageCount); assertEquals(5L, e.indexedAt); assertNull(e.topic)
    }

    @Test fun `same customer under different spellings gets the same key`() {
        val a = ticket("0597123456").toCustomerIndexEntity("970", 1)!!.customerKey
        val b = ticket("+970 59 712 3456", "t2").toCustomerIndexEntity("970", 1)!!.customerKey
        assertEquals(a, b)
    }

    @Test fun `ticket without a reliable phone is not indexed`() {
        assertNull(ticket("ali@mail.com").toCustomerIndexEntity("970", 1))
        assertNull(ticket("123").toCustomerIndexEntity("970", 1))
    }

    @Test fun `respects the configured default country code`() {
        assertEquals("+972597123456", ticket("0597123456").toCustomerIndexEntity("972", 1)!!.customerKey)
    }
}
