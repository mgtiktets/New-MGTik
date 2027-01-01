package ps.mgtik.hotspot.domain.support

import org.junit.Assert.*
import org.junit.Test
import ps.mgtik.hotspot.domain.model.*

class BulkPlannerTest {
    private fun t(id: String, status: TicketStatus = TicketStatus.NEW, user: String = "u$id") = SupportTicket(
        id = id, type = TicketType.PROBLEM, username = user, contact = "0597123456", description = "", status = status,
        createdAt = "", updatedAt = "", lastMessageAt = "", lastMessagePreview = "", lastMessageSender = MessageSender.CUSTOMER,
        unreadByAdmin = 0, unreadByCustomer = 0, messageCount = 0
    )
    private val values = { x: SupportTicket -> mapOf("customer_name" to "عميل ${x.id}", "password" to "leak") }

    @Test fun `personalizes per ticket and skips closed with reason`() {
        val plan = BulkPlanner.plan("أهلاً {{customer_name}}", listOf(t("a"), t("b", TicketStatus.CLOSED), t("c", TicketStatus.RESOLVED)), values) as BulkPlanner.Plan.Ready
        assertEquals(listOf("أهلاً عميل a"), plan.sends.map { it.text })
        assertEquals(setOf(BulkPlanner.Reason.NOT_REPLIABLE), plan.skips.map { it.reason }.toSet())
        assertEquals(2, plan.skips.size)
    }

    @Test fun `template with password is blocked entirely`() {
        val plan = BulkPlanner.plan("{{username}} / {{password}}", listOf(t("a")), values)
        assertEquals(BulkPlanner.Plan.Blocked(listOf("password")), plan)
    }

    @Test fun `ticket missing a variable is skipped not sent with placeholder`() {
        val plan = BulkPlanner.plan("{{package_name}}", listOf(t("a")), values) as BulkPlanner.Plan.Ready
        assertTrue(plan.sends.isEmpty())
        assertEquals(BulkPlanner.Reason.MISSING_VARIABLES, plan.skips.single().reason)
        assertEquals("package_name", plan.skips.single().detail)
    }

    @Test fun `duplicate ticket ids are sent once`() {
        val plan = BulkPlanner.plan("x", listOf(t("a"), t("a")), values) as BulkPlanner.Plan.Ready
        assertEquals(1, plan.sends.size); assertEquals(BulkPlanner.Reason.DUPLICATE, plan.skips.single().reason)
    }

    @Test fun `message id is deterministic per batch and ticket`() {
        assertEquals(BulkPlanner.messageId("B1", "T1"), BulkPlanner.messageId("B1", "T1"))
        assertNotEquals(BulkPlanner.messageId("B1", "T1"), BulkPlanner.messageId("B2", "T1"))
        assertFalse(BulkPlanner.messageId("B1", "T1").contains("/"))
    }
}
