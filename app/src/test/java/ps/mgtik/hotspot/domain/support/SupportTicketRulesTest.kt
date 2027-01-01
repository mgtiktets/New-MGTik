package ps.mgtik.hotspot.domain.support

import org.junit.Assert.assertEquals
import org.junit.Test
import ps.mgtik.hotspot.domain.model.*

class SupportTicketRulesTest {

    private fun t(id: String, user: String, unread: Int, last: String, created: String = "2026-11-01T00:00:00.000Z") = SupportTicket(
        id = id, type = TicketType.PROBLEM, username = user, contact = "059$id", description = "d",
        status = TicketStatus.NEW, createdAt = created, updatedAt = last, lastMessageAt = last,
        lastMessagePreview = "p", lastMessageSender = MessageSender.CUSTOMER,
        unreadByAdmin = unread, unreadByCustomer = 0, messageCount = 1
    )

    private val list = listOf(
        t("a1", "ali", 0, "2026-11-03T00:00:00.000Z"),
        t("b2", "sara", 2, "2026-11-02T00:00:00.000Z"),
        t("c3", "ali2", 1, "2026-11-04T00:00:00.000Z", created = "2026-10-01T00:00:00.000Z")
    )

    @Test fun `default sort is latest activity`() {
        assertEquals(listOf("c3", "a1", "b2"), SupportTicketRules.apply(list, "", false, null, SupportSort.LATEST_ACTIVITY).map { it.id })
    }

    @Test fun `unread only keeps tickets with unread messages`() {
        assertEquals(setOf("b2", "c3"), SupportTicketRules.apply(list, "", true, null, SupportSort.LATEST_ACTIVITY).map { it.id }.toSet())
    }

    @Test fun `search by username is case-insensitive`() {
        assertEquals(setOf("a1", "c3"), SupportTicketRules.apply(list, "ALI", false, null, SupportSort.LATEST_ACTIVITY).map { it.id }.toSet())
    }

    @Test fun `search matches original ticket description`() {
        val described = list.first().copy(description = "Router authentication keeps failing")
        assertEquals(listOf("a1"), SupportTicketRules.apply(listOf(described), "authentication", false, null, SupportSort.LATEST_ACTIVITY).map { it.id })
    }

    @Test fun `date window filters by created at`() {
        val out = SupportTicketRules.apply(list, "", false, "2026-10-15T00:00:00.000Z", SupportSort.OLDEST)
        assertEquals(listOf("a1", "b2"), out.map { it.id })
    }

    @Test fun `unread first puts unread tickets on top`() {
        val out = SupportTicketRules.apply(list, "", false, null, SupportSort.UNREAD_FIRST).map { it.id }
        assertEquals(listOf("c3", "b2", "a1"), out)
    }

    @Test fun `iso timestamps have a fixed length so string order equals time order`() {
        assertEquals(24, SupportTime.iso(0L).length)
        assertEquals("1970-01-01T00:00:00.000Z", SupportTime.iso(0L))
        assertEquals(true, SupportTime.iso(1000L) < SupportTime.iso(2000L))
    }
}
