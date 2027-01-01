package ps.mgtik.hotspot.data.support

import org.junit.Assert.*
import org.junit.Test
import ps.mgtik.hotspot.domain.model.*
import ps.mgtik.hotspot.domain.support.SupportTime

class SupportEventLogTest {
    private fun t(sender: MessageSender, at: String) = SupportTicket(
        id = "t", type = TicketType.PROBLEM, username = "u", contact = "", description = "", status = TicketStatus.NEW,
        createdAt = at, updatedAt = at, lastMessageAt = at, lastMessagePreview = "", lastMessageSender = sender,
        unreadByAdmin = 0, unreadByCustomer = 0, messageCount = 1
    )

    @Test fun `response time is measured from the last customer message`() {
        val at = "2026-12-01T10:00:00.000Z"; val base = SupportTime.parseMillis(at)!!
        assertEquals(90_000L, SupportEventLog.responseMs(t(MessageSender.CUSTOMER, at), base + 90_000))
    }

    @Test fun `no response time when last message was ours or timestamp is bad or in the future`() {
        val at = "2026-12-01T10:00:00.000Z"; val base = SupportTime.parseMillis(at)!!
        assertNull(SupportEventLog.responseMs(t(MessageSender.ADMIN, at), base + 1))
        assertNull(SupportEventLog.responseMs(t(MessageSender.CUSTOMER, "garbage"), base))
        assertNull(SupportEventLog.responseMs(t(MessageSender.CUSTOMER, at), base - 1))
    }

    @Test fun `parseMillis round trips with iso`() {
        val now = 1_765_000_000_000L
        assertEquals(now, SupportTime.parseMillis(SupportTime.iso(now)))
        assertNull(SupportTime.parseMillis("")); assertNull(SupportTime.parseMillis("2026-13-45"))
    }
}
