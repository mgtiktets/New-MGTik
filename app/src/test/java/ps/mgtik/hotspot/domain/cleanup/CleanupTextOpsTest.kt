package ps.mgtik.hotspot.domain.cleanup

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CleanupTextOpsTest {
    private fun user(comment: String) = CleanupItem(
        CleanupTarget.HOTSPOT_USERS, "k", "*1", "k",
        mapOf(CleanupField.HS_USER_NAME to CleanupValue.Text("Vip-001"), CleanupField.HS_USER_COMMENT to CleanupValue.Text(comment))
    )
    private fun f(field: CleanupField, op: CleanupOp, v: String = "") = FilterGroup(FilterLogic.AND, listOf(FilterCondition(field, op, v)))
    private fun m(u: CleanupItem, g: FilterGroup) = CleanupFilterEngine.matches(u, g)

    @Test fun startsWithAndIn() {
        assertTrue(m(user(""), f(CleanupField.HS_USER_NAME, CleanupOp.STARTS_WITH, "vip-")))
        assertTrue(m(user(""), f(CleanupField.HS_USER_NAME, CleanupOp.IN, "x, vip-001")))
        assertFalse(m(user(""), f(CleanupField.HS_USER_NAME, CleanupOp.IN, "vip")))
    }

    @Test fun emptiness_andBlankStaysUnmatchedForOtherOps() {
        assertTrue(m(user(""), f(CleanupField.HS_USER_COMMENT, CleanupOp.IS_EMPTY)))
        assertFalse(m(user("x"), f(CleanupField.HS_USER_COMMENT, CleanupOp.IS_EMPTY)))
        assertFalse(m(user(""), f(CleanupField.HS_USER_COMMENT, CleanupOp.NOT_CONTAINS, "keep")))
        assertFalse(m(user(""), f(CleanupField.HS_USER_COMMENT, CleanupOp.NEQ, "keep")))
        assertEquals(emptyList<FilterIssue>(), CleanupFilterEngine.validate(CleanupTarget.HOTSPOT_USERS, f(CleanupField.HS_USER_COMMENT, CleanupOp.IS_EMPTY)))
    }

    @Test fun emptinessNotOfferedForNames() {
        assertFalse(CleanupOp.IS_EMPTY in CleanupOps.allowed(CleanupField.HS_USER_NAME))
    }
}
