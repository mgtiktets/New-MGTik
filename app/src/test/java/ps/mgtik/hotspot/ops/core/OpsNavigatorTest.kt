package ps.mgtik.hotspot.ops.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OpsNavigatorTest {
    @Test fun feedAndRequestsTargetMonitorNotDiagnostics() {
        val feed = OpsLink.Feed(OpsSeverity.ERROR)
        val req = OpsLink.Requests(failuresOnly = true)
        assertTrue(feed.targetsMonitor()); assertTrue(req.targetsMonitor())
        assertFalse(feed.targetsDiagnostics()); assertFalse(req.targetsDiagnostics())
        assertTrue(OpsLink.Issue("fp").targetsDiagnostics())
        assertFalse(OpsLink.Issue("fp").targetsMonitor())
    }

    @Test fun consumeOnlyClearsTheMatchingLink() {
        val nav = OpsNavigator()
        val a = OpsLink.Feed(OpsSeverity.WARN)
        nav.open(a)
        nav.consume(OpsLink.Requests())
        assertEquals(a, nav.pending.value)
        nav.consume(a)
        assertNull(nav.pending.value)
    }

    @Test fun terminalEntryLinkTargetsOnlyTerminal() {
        val l = OpsLink.TerminalEntry("corr-1")
        assertTrue(l.targetsTerminal())
        assertFalse(l.targetsMonitor()); assertFalse(l.targetsDiagnostics())
        assertFalse(OpsLink.Chain("c").targetsTerminal())
    }
}
