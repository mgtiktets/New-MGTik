package ps.mgtik.hotspot.domain.network

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import ps.mgtik.hotspot.domain.network.NetworkPlans as P
import ps.mgtik.hotspot.domain.network.NetworkPlans.Request
import ps.mgtik.hotspot.domain.network.NetworkPlans.Step
import ps.mgtik.hotspot.domain.network.NetworkServices as N

class NetworkNtpAndExtrasTest {
    private fun row(vararg p: Pair<String, String>) = mapOf(*p)
    private val dns = N.DNS to listOf(row("servers" to "8.8.8.8", "allow-remote-requests" to "true"))
    private val v6 = mapOf(
        N.NTP_CLIENT to listOf(row("enabled" to "false", "primary-ntp" to "0.0.0.0", "secondary-ntp" to "0.0.0.0")),
        N.CLOCK to listOf(row("date" to "jan/02/1970", "time" to "00:10:00", "time-zone-name" to "manual", "time-zone-autodetect" to "true")),
        dns
    )
    private val v7 = mapOf(N.NTP_CLIENT to listOf(row("enabled" to "false", "mode" to "unicast", "servers" to "")), dns)

    @Test fun ntpV6UsesPrimaryFieldsAndSetsZone() {
        val p = P.plan(Request.Ntp("216.239.35.0, 216.239.35.4", "Asia/Gaza"), v6)
        assertTrue(p.errors.toString(), p.executable)
        val s = p.steps.first() as Step.Set
        assertEquals(N.NTP_CLIENT, s.path)
        assertEquals("216.239.35.0", s.values["primary-ntp"])
        assertEquals("216.239.35.4", s.values["secondary-ntp"])
        assertFalse("servers" in s.values)
        val zone = p.steps[1] as Step.Set
        assertEquals(N.CLOCK, zone.path)
        assertEquals("Asia/Gaza", zone.values["time-zone-name"])
        assertEquals("no", zone.values["time-zone-autodetect"])
    }

    @Test fun ntpV6NamesGoToDnsNamesAndV7UsesServers() {
        val a = P.plan(Request.Ntp("0.pool.ntp.org,1.pool.ntp.org"), v6).steps.single() as Step.Set
        assertEquals("0.pool.ntp.org,1.pool.ntp.org", a.values["server-dns-names"])
        assertEquals("0.0.0.0", a.values["primary-ntp"])
        val b = P.plan(Request.Ntp("0.pool.ntp.org, 162.159.200.1"), v7).steps.single() as Step.Set
        assertEquals("0.pool.ntp.org,162.159.200.1", b.values["servers"])
        assertEquals("yes", b.values["enabled"])
    }

    @Test fun ntpRejectsBadInputAndNamesWithoutDns() {
        assertFalse(P.plan(Request.Ntp(""), v7).executable)
        assertFalse(P.plan(Request.Ntp("999.1.1.1"), v7).executable)
        assertFalse(P.plan(Request.Ntp("bad_host"), v7).executable)
        assertFalse(P.plan(Request.Ntp("pool.ntp.org"), v7 + (N.DNS to listOf(row("servers" to "")))).executable)
        assertTrue(P.plan(Request.Ntp("216.239.35.0"), v7 + (N.DNS to listOf(row("servers" to "")))).executable)
        assertFalse(P.plan(Request.Ntp("216.239.35.0", "not a zone"), v7).executable)
        assertFalse(P.plan(Request.Ntp("216.239.35.0"), emptyMap()).executable)
    }

    @Test fun ntpStates() {
        fun state(t: Map<String, List<Row>>) = N.analyze(t).statuses.getValue(N.Service.NTP).state
        assertEquals(N.State.NEEDS_SETUP, state(v6))
        assertEquals(N.State.STOPPED, state(mapOf(N.NTP_CLIENT to listOf(row("enabled" to "false", "servers" to "1.2.3.4")))))
        assertEquals(N.State.REVIEW, state(mapOf(N.NTP_CLIENT to listOf(row("enabled" to "true", "servers" to "1.2.3.4", "status" to "waiting")))))
        assertEquals(N.State.ENABLED, state(mapOf(N.NTP_CLIENT to listOf(row("enabled" to "true", "servers" to "1.2.3.4", "status" to "synchronized")))))
        assertEquals(N.State.ENABLED, state(mapOf(N.NTP_CLIENT to listOf(row("enabled" to "true", "primary-ntp" to "1.2.3.4", "last-update-from" to "1.2.3.4")))))
        assertEquals(N.State.PROBLEM, state(mapOf(N.NTP_CLIENT to listOf(row("enabled" to "true", "servers" to "")))))
        assertEquals(N.State.UNAVAILABLE, state(emptyMap()))
    }

    @Test fun ntpExecutesAndUndoes() = runBlocking {
        val db = mutableMapOf(N.NTP_CLIENT to mutableListOf(row("enabled" to "false", "servers" to "")))
        val io = object : P.Io {
            override suspend fun print(path: String): List<Row> = db[path].orEmpty()
            override suspend fun add(path: String, values: Map<String, String>) = error("no add")
            override suspend fun set(path: String, id: String?, values: Map<String, String>) {
                db.getValue(path)[0] = db.getValue(path)[0] + values
            }
            override suspend fun remove(path: String, id: String) = error("no remove")
        }
        val out = P.execute(P.plan(Request.Ntp("216.239.35.0"), v7), io)
        assertTrue(out.message, out.ok)
        assertEquals("yes", db.getValue(N.NTP_CLIENT)[0]["enabled"])
        val undo = P.plan(Request.Revert(out.undo), mapOf(N.NTP_CLIENT to db.getValue(N.NTP_CLIENT)))
        assertTrue(undo.errors.toString(), undo.executable)
        assertTrue(P.execute(undo, io).ok)
        assertEquals("", db.getValue(N.NTP_CLIENT)[0]["servers"])
    }

    @Test fun ntpDisableAndNoToggle() {
        val on = mapOf(N.NTP_CLIENT to listOf(row("enabled" to "true", "servers" to "1.2.3.4")))
        assertEquals("no", (P.plan(Request.NtpEnabled(false), on).steps.single() as Step.Set).values["enabled"])
        assertFalse(P.plan(Request.NtpEnabled(true), on).executable)
        assertFalse(P.plan(Request.Toggle(N.Service.NTP, "*1", true), on).executable)
    }

    private val net = mapOf(
        "/interface" to listOf(row("name" to "ether1"), row("name" to "ether2")),
        N.ADDRESS to emptyList<Row>(), N.POOL to emptyList(), N.DHCP to emptyList(), P.NAT to emptyList()
    )

    @Test fun wizardNatIsOptionalAndNotDuplicated() {
        fun plan(wan: String, t: Map<String, List<Row>> = net) =
            P.plan(Request.Dhcp("ether2", "192.168.60.1/24", "192.168.60.10-192.168.60.20", "192.168.60.1", wan = wan), t)
        assertTrue(plan("").steps.none { it.path == P.NAT })
        val nat = plan("ether1").steps.filterIsInstance<Step.Add>().single { it.path == P.NAT }
        assertEquals("192.168.60.0/24", nat.values["src-address"])
        assertFalse(plan("ether2").executable)
        val general = net + (P.NAT to listOf(row("chain" to "srcnat", "action" to "masquerade", "out-interface" to "ether1")))
        assertTrue(plan("ether1", general).steps.none { it.path == P.NAT })
    }

    @Test fun pppoeCanReuseBroadbandProfile() {
        val t = net + mapOf(
            N.PPP_PROFILE to listOf(row(".id" to "*1", "name" to "gold", "local-address" to "10.0.0.1", "remote-address" to "subs")),
            N.POOL to listOf(row(".id" to "*2", "name" to "subs", "ranges" to "10.0.0.10-10.0.0.200"))
        )
        val p = P.plan(Request.Pppoe("bb", "ether2", "", "", "", "", false, "ether1", "gold"), t)
        assertTrue(p.errors.toString(), p.executable)
        assertTrue(p.steps.none { it.path == N.PPP_PROFILE || it.path == N.POOL })
        assertEquals("10.0.0.0/24", p.steps.filterIsInstance<Step.Add>().single { it.path == P.NAT }.values["src-address"])
        assertFalse(P.plan(Request.Pppoe("bb", "ether2", "", "", "", "", false, "", "none"), t).executable)
    }

    @Test fun protectDnsAddsBothProtocolsBeforeFirstStaticRule() {
        val t = net + (P.FILTER to listOf(row(".id" to "*D", "chain" to "input", "dynamic" to "true"), row(".id" to "*5", "chain" to "input")))
        val steps = P.plan(Request.ProtectDns("ether1"), t).steps.filterIsInstance<Step.Add>()
        assertEquals(listOf("udp", "tcp"), steps.map { it.values["protocol"] })
        assertTrue(steps.all { it.values["place-before"] == "*5" && it.values["action"] == "drop" })
        assertFalse(P.plan(Request.ProtectDns(""), t).executable)
    }

    @Test fun localRadiusChangesAreCritical() {
        val t = mapOf(
            N.ADDRESS to listOf(row("address" to "10.5.0.1/24", "interface" to "ether2")),
            N.RADIUS to listOf(row(".id" to "*1", "address" to "127.0.0.1", "service" to "hotspot"),
                row(".id" to "*2", "address" to "203.0.113.5", "service" to "hotspot"))
        )
        assertTrue(P.plan(Request.Delete(N.RADIUS, "*1"), t).critical != null)
        assertTrue(P.plan(Request.Toggle(N.Service.RADIUS, "*1", true), t).critical != null)
        assertTrue(P.plan(Request.Delete(N.RADIUS, "*2"), t).critical == null)
    }
}
