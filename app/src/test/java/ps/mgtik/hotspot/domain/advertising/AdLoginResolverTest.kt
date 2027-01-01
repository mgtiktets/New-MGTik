package ps.mgtik.hotspot.domain.advertising

import org.junit.Assert.*
import org.junit.Test
import ps.mgtik.hotspot.domain.advertising.AdLoginResolver.Resolution

class AdLoginResolverTest {
    private fun server(name: String, profile: String, disabled: Boolean = false) = HotspotServerRow(name, profile, disabled)
    private fun profile(name: String, dir: String = "", ovr: String = "") = HotspotProfileRow(name, dir, ovr)

    @Test fun `default directory when the profile has none`() {
        val r = AdLoginResolver.resolve(listOf(server("hs1", "p1")), listOf(profile("p1")), setOf("hotspot/login.html"))
        assertEquals(Resolution.Resolved(LoginCandidate("hotspot/login.html", listOf("hs1"))), r)
    }

    @Test fun `html-directory and override precedence`() {
        val servers = listOf(server("hs1", "p1"))
        val flash = AdLoginResolver.resolve(servers, listOf(profile("p1", "flash/hotspot")), setOf("flash/hotspot/login.html"))
        assertEquals("flash/hotspot/login.html", (flash as Resolution.Resolved).candidate.path)
        val ov = AdLoginResolver.resolve(servers, listOf(profile("p1", "flash/hotspot", "custom/dir/")), setOf("flash/hotspot/login.html", "custom/dir/login.html"))
        assertEquals("custom/dir/login.html", (ov as Resolution.Resolved).candidate.path)
    }

    @Test fun `servers sharing a directory are one candidate`() {
        val r = AdLoginResolver.resolve(
            listOf(server("a", "p"), server("b", "p")), listOf(profile("p", "hotspot")), setOf("hotspot/login.html")
        ) as Resolution.Resolved
        assertEquals(listOf("a", "b"), r.candidate.servers)
    }

    @Test fun `different directories need a user choice`() {
        val r = AdLoginResolver.resolve(
            listOf(server("a", "p1"), server("b", "p2")),
            listOf(profile("p1", "hotspot"), profile("p2", "hotspot2")),
            setOf("hotspot/login.html", "hotspot2/login.html")
        )
        assertEquals(2, (r as Resolution.Ambiguous).candidates.size)
    }

    @Test fun `no server, disabled server and missing file`() {
        assertEquals(Resolution.NoServer, AdLoginResolver.resolve(emptyList(), emptyList(), emptySet()))
        assertEquals(Resolution.NoServer, AdLoginResolver.resolve(listOf(server("a", "p", disabled = true)), listOf(profile("p")), setOf("hotspot/login.html")))
        assertEquals(Resolution.NoFile(listOf("hotspot/login.html")), AdLoginResolver.resolve(listOf(server("a", "p")), listOf(profile("p")), emptySet()))
    }

    @Test fun `unsafe paths are never used`() {
        assertFalse(AdLoginResolver.isSafePath("../etc/login.html"))
        assertFalse(AdLoginResolver.isSafePath("hotspot/login.html\r\nDELE x"))
        assertFalse(AdLoginResolver.isSafePath("/hotspot/login.html"))
        assertFalse(AdLoginResolver.isSafePath("a//b.html"))
        assertTrue(AdLoginResolver.isSafePath("flash/hotspot/login.html"))
        val r = AdLoginResolver.resolve(listOf(server("a", "p")), listOf(profile("p", "../x")), setOf("../x/login.html"))
        assertEquals(Resolution.NoFile(emptyList()), r)
    }
}
