package ps.mgtik.hotspot.discovery

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import ps.mgtik.hotspot.discovery.access.*
import ps.mgtik.hotspot.discovery.core.MacClass
import ps.mgtik.hotspot.discovery.id.*
import java.net.ServerSocket

class AccessAdoptionTest {
    private fun open(vararg p: Int) = p.map { Fact(Field.SERVICES, "tcp-open=$it", FactStatus.DIRECT, EvSource.HTTP) }

    @Test fun `endpoints come only from ports seen open plus sanitized user url`() {
        val e = AccessOptions.from("10.0.0.5", open(80, 8291), "https://10.0.0.5:8443/admin")
        assertEquals(listOf(EndpointKind.HTTP_ADMIN, EndpointKind.WINBOX, EndpointKind.USER_URL), e.map { it.kind })
        assertTrue(e[0].verified && e[1].verified && !e[2].verified); assertEquals("http://10.0.0.5", e[0].url); assertNull(e[1].url)
        assertTrue(AccessOptions.from("10.0.0.5", emptyList()).isEmpty())
        assertTrue(AccessOptions.from(null, open(80)).isEmpty())
    }

    @Test fun `dangerous or malformed urls are rejected`() {
        for (u in listOf("javascript:alert(1)", "intent://x#Intent;end", "file:///sdcard/a", "http://", "ftp://x.com", "http://a b.com", "", "   ", "x".repeat(400))) assertNull(u, AccessOptions.sanitizeUrl(u))
        assertEquals("http://192.168.1.1/", AccessOptions.sanitizeUrl(" http://192.168.1.1/ "))
    }

    @Test fun `port probe reports open closed and filtered distinctly on real sockets`() {
        ServerSocket(0).use { srv ->
            val closed = ServerSocket(0).use { it.localPort }
            val r = PortProbe().probe(ProbeTarget("127.0.0.1", managementPorts = listOf(srv.localPort, closed), portTimeoutMs = 800))
            assertEquals(Outcome.SUCCESS, r.outcome); assertEquals(listOf("tcp-open=${srv.localPort}"), r.facts.mapNotNull { it.value })
            val none = PortProbe().probe(ProbeTarget("127.0.0.1", managementPorts = listOf(closed), portTimeoutMs = 800)); assertEquals(Outcome.NOT_SUPPORTED, none.outcome)
        }
    }

    @Test fun `reachable treats open or refused as alive and only silence as down`() {
        ServerSocket(0).use { srv -> assertTrue(PortProbe().reachable("127.0.0.1", listOf(srv.localPort), 500)) }
        val closed = ServerSocket(0).use { it.localPort }
        assertTrue(PortProbe().reachable("127.0.0.1", listOf(closed), 500)) // RST = المضيف حيّ
    }

    @Test fun `adoption auto only for stable infrastructure with solid kind`() {
        val auto = AdoptionSettings(autoRegister = true)
        fun d(reg: Boolean = false, kind: DeviceKind? = DeviceKind.ACCESS_POINT, lvl: Level = Level.MEDIUM, mac: MacClass = MacClass.UNICAST_GLOBAL, conflict: Boolean = false, stable: Long = 20 * 60_000L, s: AdoptionSettings = auto) = AdoptionPolicy.decide(reg, kind, lvl, mac, conflict, stable, s)
        assertEquals(AdoptionDecision.AUTO, d())
        assertEquals(AdoptionDecision.SUGGEST, d(stable = 60_000L)); assertEquals(AdoptionDecision.SUGGEST, d(s = AdoptionSettings(autoRegister = false)))
        assertEquals(AdoptionDecision.NOT_ELIGIBLE, d(reg = true)); assertEquals(AdoptionDecision.NOT_ELIGIBLE, d(kind = DeviceKind.SMARTPHONE))
        assertEquals(AdoptionDecision.NOT_ELIGIBLE, d(kind = null)); assertEquals(AdoptionDecision.NOT_ELIGIBLE, d(lvl = Level.LOW))
        assertEquals(AdoptionDecision.NOT_ELIGIBLE, d(mac = MacClass.UNICAST_LOCAL)); assertEquals(AdoptionDecision.NOT_ELIGIBLE, d(conflict = true))
    }
}
