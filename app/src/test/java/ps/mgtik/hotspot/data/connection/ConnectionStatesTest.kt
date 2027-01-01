package ps.mgtik.hotspot.data.connection

import org.junit.Assert.assertEquals
import org.junit.Test
import ps.mgtik.hotspot.domain.model.RouterConnectionState as R

class ConnectionStatesTest {
    private fun s(router: R = R.CONNECTED, cloud: CloudState = CloudState.CONNECTED) = ServiceStates(router = router, cloud = cloud)

    @Test fun oneEventPerOutage() {
        val r = ConnectionEventReducer()
        assertEquals(listOf(ConnectionEvent.ROUTER_LOST), r.reduce(s(R.DISCONNECTED)))
        assertEquals(emptyList<ConnectionEvent>(), r.reduce(s(R.RECONNECTING)))
        assertEquals(emptyList<ConnectionEvent>(), r.reduce(s(R.CONNECTION_FAILED)))
        assertEquals(listOf(ConnectionEvent.ROUTER_RESTORED), r.reduce(s()))
        assertEquals(listOf(ConnectionEvent.ROUTER_LOST), r.reduce(s(R.DISCONNECTED)))
    }

    @Test fun firstConnectionIsNotARestore() =
        assertEquals(emptyList<ConnectionEvent>(), ConnectionEventReducer().reduce(s()))

    @Test fun cloudIsIndependentFromRouter() {
        val r = ConnectionEventReducer()
        assertEquals(listOf(ConnectionEvent.CLOUD_LOST), r.reduce(s(cloud = CloudState.OFFLINE)))
        assertEquals(emptyList<ConnectionEvent>(), r.reduce(s(cloud = CloudState.UNKNOWN)))
        assertEquals(listOf(ConnectionEvent.CLOUD_RESTORED), r.reduce(s(cloud = CloudState.SYNC_PENDING)))
    }

    @Test fun cloudStatePriority() {
        assertEquals(CloudState.UNKNOWN, cloudStateOf(null, 3, 1))
        assertEquals(CloudState.OFFLINE, cloudStateOf(false, 3, 1))
        assertEquals(CloudState.SYNC_ERROR, cloudStateOf(true, 3, 1))
        assertEquals(CloudState.SYNC_PENDING, cloudStateOf(true, 3, 0))
        assertEquals(CloudState.CONNECTED, cloudStateOf(true, 0, 0))
    }
}
