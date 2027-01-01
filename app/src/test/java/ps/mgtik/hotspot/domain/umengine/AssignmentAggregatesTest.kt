package ps.mgtik.hotspot.domain.umengine

import org.junit.Assert.assertEquals
import org.junit.Test

class AssignmentAggregatesTest {
    private fun r(state: String, p: String = "p") = RawAssignmentRow(null, p, state)

    @Test fun listAndDetailsShareOneResolver_andMissingUserDependsOnCompleteness() {
        val bulk = UmAssignmentBulk(
            mapOf("a" to listOf(r("used"), r("running-active")), "b" to listOf(r("used")), "c" to listOf(r("used"), r("running")), "d" to listOf(r("running-active", "x"), r("running-active", "y"))),
            complete = true
        )
        val agg = AssignmentAggregates.from(bulk, 0L)
        assertEquals(AggregateState.ACTIVE, agg.stateOf("A"))
        assertEquals(AggregateState.EXPIRED, agg.stateOf("b"))
        assertEquals(AggregateState.READY, agg.stateOf("c"))
        assertEquals(AggregateState.NEEDS_REVIEW, agg.stateOf("d"))
        assertEquals(AggregateState.NO_PROFILE, agg.stateOf("nobody"))
        // نفس المحرك للمستخدم المنفرد ⇒ نفس النتيجة (تطابق التفاصيل والفلاتر)
        assertEquals(agg.stateOf("c"), UserAggregateResolver.resolve(AssignmentFactory.build("c", bulk.byUser.getValue("c"), 0L), true).state)
    }

    @Test fun truncatedRead_neverClaimsNoProfileOrExpired() {
        val agg = AssignmentAggregates.from(UmAssignmentBulk(mapOf("b" to listOf(r("used"))), complete = false), 0L)
        assertEquals(AggregateState.NEEDS_REVIEW, agg.stateOf("b"))
        assertEquals(AggregateState.NEEDS_REVIEW, agg.stateOf("nobody"))
    }
}
