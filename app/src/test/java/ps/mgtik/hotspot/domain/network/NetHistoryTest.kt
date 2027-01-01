package ps.mgtik.hotspot.domain.network

import org.junit.Assert.assertEquals
import org.junit.Test

class NetHistoryTest {
    @Test fun everyMonitorKindHasACategory() {
        assertEquals(HistoryFilter.WAN, NetHistory.category(NetEventKind.WAN_STATE.name))
        assertEquals(HistoryFilter.INTERFACES, NetHistory.category(NetEventKind.LINK_DOWN.name))
        assertEquals(HistoryFilter.DEVICES, NetHistory.category("LAN_ACTION"))
        assertEquals(HistoryFilter.CHECKS, NetHistory.category("SPEED_TEST"))
    }
}
