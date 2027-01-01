package ps.mgtik.hotspot.discovery

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import ps.mgtik.hotspot.discovery.monitor.*

class PresenceTrackerTest {
    private val K = "r1|08:10:76:A1:44:9C"
    private val min = 60_000L
    private val pol = MonitorPolicy()
    private fun obs(present: Boolean, ip: String? = "10.0.0.5", active: Boolean = true) = Observation(K, present, ip, active)

    /** كل tick = دقيقة واحدة. */
    private class Sim(val policy: MonitorPolicy) {
        var rec: PresenceRecord? = null; var t = 0L
        val events = ArrayList<PresenceEvent>(); val alerts = ArrayList<Alert>()
        fun tick(o: Observation, valid: Boolean = true, gap: Boolean = false) { t += 60_000; val r = PresenceTracker.step(rec, o, valid, gap, t, policy); rec = r.record; events += r.events; alerts += r.alerts }
    }

    @Test fun `first sightings never alert and device becomes online`() {
        val s = Sim(pol); s.tick(obs(true)); assertEquals(PresenceState.ONLINE, s.rec!!.state); assertTrue(s.alerts.isEmpty() && s.events.isEmpty())
    }

    @Test fun `never seen device that is absent is not an outage`() {
        val s = Sim(pol); repeat(10) { s.tick(obs(false)) }; assertEquals(PresenceState.UNKNOWN, s.rec!!.state); assertTrue(s.alerts.isEmpty())
    }

    @Test fun `short blip does not alert and returns to online`() {
        val s = Sim(pol); repeat(3) { s.tick(obs(true)) }
        s.tick(obs(false)); s.tick(obs(false)); assertEquals(PresenceState.SUSPECT, s.rec!!.state)
        s.tick(obs(true)); assertEquals(PresenceState.ONLINE, s.rec!!.state); assertEquals(0, s.rec!!.consecutiveMisses)
        assertTrue(s.alerts.isEmpty() && s.events.isEmpty())
    }

    @Test fun `real outage alerts exactly once with last seen and ip and back alert follows`() {
        val s = Sim(pol); repeat(3) { s.tick(obs(true, "10.0.0.5")) }
        val lastSeen = s.t
        repeat(10) { s.tick(obs(false)) }
        val off = s.alerts.filterIsInstance<Alert.DeviceOffline>(); assertEquals(1, off.size)
        assertEquals(lastSeen, off[0].lastSeenAt); assertEquals("10.0.0.5", off[0].lastIp)
        assertEquals(PresenceState.OFFLINE, s.rec!!.state); assertEquals(lastSeen, s.rec!!.offlineSince)
        s.tick(obs(true, "10.0.0.9"))
        val back = s.alerts.filterIsInstance<Alert.DeviceBack>(); assertEquals(1, back.size); assertEquals("10.0.0.9", back[0].ip); assertTrue(back[0].outageMs >= 3 * min)
        assertEquals(PresenceState.ONLINE, s.rec!!.state)
        assertEquals(1, s.events.filterIsInstance<PresenceEvent.WentOffline>().size); assertEquals(1, s.events.filterIsInstance<PresenceEvent.CameBack>().size)
    }

    @Test fun `offline needs both miss count and grace time and passive only waits longer`() {
        val fast = Sim(pol.copy(missesToOffline = 3, graceMs = 10 * min)); repeat(2) { fast.tick(obs(true)) }
        repeat(5) { fast.tick(obs(false)) }; assertTrue("grace not elapsed", fast.alerts.isEmpty()); assertEquals(PresenceState.SUSPECT, fast.rec!!.state)
        val active = Sim(pol); repeat(2) { active.tick(obs(true, active = true)) }; repeat(4) { active.tick(obs(false, active = true)) }
        val passive = Sim(pol); repeat(2) { passive.tick(obs(true, active = false)) }; repeat(4) { passive.tick(obs(false, active = false)) }
        assertEquals(PresenceState.OFFLINE, active.rec!!.state); assertEquals(PresenceState.SUSPECT, passive.rec!!.state)
        repeat(3) { passive.tick(obs(false, active = false)) }; assertEquals(PresenceState.OFFLINE, passive.rec!!.state)
    }

    @Test fun `invalid snapshots like router disconnect never create misses or outages`() {
        val s = Sim(pol); repeat(3) { s.tick(obs(true)) }
        repeat(60) { s.tick(obs(false), valid = false) }
        assertEquals(PresenceState.ONLINE, s.rec!!.state); assertEquals(0, s.rec!!.consecutiveMisses); assertTrue(s.alerts.isEmpty())
    }

    @Test fun `after a router gap the first absent samples are ignored while tables refill`() {
        val s = Sim(pol); repeat(3) { s.tick(obs(true)) }
        s.tick(obs(false), gap = true); s.tick(obs(false)); assertEquals(0, s.rec!!.consecutiveMisses)
        s.tick(obs(false)); assertEquals(1, s.rec!!.consecutiveMisses)
        s.tick(obs(true)); assertTrue(s.alerts.isEmpty())
    }

    @Test fun `flapping device gets one unstable alert and no offline back storm`() {
        val s = Sim(pol.copy(alertCooldownMs = 0, graceMs = 2 * min, flapMaxTransitions = 4))
        s.tick(obs(true))
        repeat(4) { repeat(6) { s.tick(obs(false)) }; s.tick(obs(true)) }
        assertEquals(1, s.alerts.count { it is Alert.DeviceUnstable })
        assertTrue("offline alerts bounded", s.alerts.count { it is Alert.DeviceOffline } <= 2)
        assertTrue("back alerts bounded", s.alerts.count { it is Alert.DeviceBack } <= 2)
    }

    @Test fun `cooldown prevents a second offline alert shortly after the first`() {
        val s = Sim(pol.copy(alertCooldownMs = 60 * min, flapMaxTransitions = 99, graceMs = 2 * min))
        s.tick(obs(true)); repeat(6) { s.tick(obs(false)) }; s.tick(obs(true)); repeat(6) { s.tick(obs(false)) }
        assertEquals(1, s.alerts.count { it is Alert.DeviceOffline }); assertEquals(2, s.events.count { it is PresenceEvent.WentOffline })
    }

    @Test fun `back alert is not sent when the offline alert was suppressed`() {
        val s = Sim(pol.copy(alertCooldownMs = 60 * min, flapMaxTransitions = 99, graceMs = 2 * min))
        s.tick(obs(true)); repeat(6) { s.tick(obs(false)) }; s.tick(obs(true)); repeat(6) { s.tick(obs(false)) }
        val before = s.alerts.size
        s.tick(obs(true)); assertEquals(before, s.alerts.size)
    }

    @Test fun `active probe only for suspects with a channel and never for offline`() {
        assertFalse(PresenceTracker.needsActiveProbe(null, true))
        assertTrue(PresenceTracker.needsActiveProbe(PresenceRecord(K, PresenceState.SUSPECT, consecutiveMisses = 2), true))
        assertFalse(PresenceTracker.needsActiveProbe(PresenceRecord(K, PresenceState.SUSPECT, consecutiveMisses = 2), false))
        assertFalse(PresenceTracker.needsActiveProbe(PresenceRecord(K, PresenceState.OFFLINE, consecutiveMisses = 9), true))
        assertFalse(PresenceTracker.needsActiveProbe(PresenceRecord(K, PresenceState.ONLINE), true))
    }
}
