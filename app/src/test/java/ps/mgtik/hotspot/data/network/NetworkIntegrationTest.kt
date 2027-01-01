package ps.mgtik.hotspot.data.network

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import ps.mgtik.hotspot.ops.core.OpsSeverity
import ps.mgtik.hotspot.ops.tasks.TaskMappers
import ps.mgtik.hotspot.ops.tasks.TaskState

class NetworkIntegrationTest {
    private fun event(kind: String, state: String?) =
        NetEventEntity(host = "r", atMs = 1, kind = kind, subject = "ether1", state = state, value = 0)

    @Test fun onlyMeaningfulEventsReachOps() {
        assertEquals(OpsSeverity.ERROR, NetworkOpsMapper.toOps(event("WAN_STATE", "NO_INTERNET"))?.severity)
        assertEquals(OpsSeverity.INFO, NetworkOpsMapper.toOps(event("WAN_STATE", "ONLINE"))?.severity)
        assertNull(NetworkOpsMapper.toOps(event("LINK_DOWN", null)))
    }

    @Test fun monitorTaskAppearsOnlyWhenEnabled() {
        assertNull(TaskMappers.networkMonitor(false, 5, false))
        assertEquals(TaskState.NEVER_RAN, TaskMappers.networkMonitor(true, 0, false)?.state)
        assertEquals(TaskState.FAILED, TaskMappers.networkMonitor(true, 5, true)?.state)
    }
}
