package ps.mgtik.hotspot.data.userman

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import ps.mgtik.hotspot.domain.model.UserUsageState
import ps.mgtik.hotspot.domain.umengine.AssignmentFactory
import ps.mgtik.hotspot.domain.umengine.RawAssignmentRow

/** تصنيف المنتهين من حالات التعيينات لا من غياب actual-profile. */
class UmPeriodFromAssignmentsTest {
    private fun period(complete: Boolean = true, vararg states: String) =
        UmUserStatus.periodOf(AssignmentFactory.build("u", states.mapIndexed { i, s -> RawAssignmentRow("*$i", "p$i", s) }, 0L), complete)

    private val user = UmUser("*1", "u", false, null, null, null)

    @Test
    fun `all used assignments are an ended period`() = assertEquals(UmPeriod.ENDED, period(true, "used", "used")!!.state)

    @Test
    fun `running or active is a running period`() {
        assertEquals(UmPeriod.RUNNING, period(true, "used", "running")!!.state)
        assertEquals(UmPeriod.RUNNING, period(true, "running-active")!!.state)
    }

    @Test
    fun `a waiting profile after a used one is waiting not expired`() = assertEquals(UmPeriod.WAITING, period(true, "used", "waiting")!!.state)

    @Test
    fun `no assignments on a complete read is no period`() = assertEquals(UmPeriod.NONE, period(true)!!.state)

    @Test
    fun `unknown state or incomplete read gives no verdict`() {
        assertNull(period(true, "used", "weird"))
        assertNull(period(false, "used"))
    }

    @Test
    fun `an ended period is expired even when no session survives in the log`() {
        val s = UmUserStatus.stateOf(user, UmPeriodInfo(UmPeriod.ENDED, "p"), emptyMap(), emptyList(), null)
        assertEquals(UserUsageState.EXPIRED, s)
    }

    @Test
    fun `no period and no sessions stays unused`() {
        assertEquals(UserUsageState.UNUSED, UmUserStatus.stateOf(user, UmPeriodInfo(UmPeriod.NONE), emptyMap(), emptyList(), null))
    }
}
