package ps.mgtik.hotspot.discovery

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import ps.mgtik.hotspot.discovery.core.*
import ps.mgtik.hotspot.discovery.id.*
import ps.mgtik.hotspot.discovery.run.*
import ps.mgtik.hotspot.discovery.vendor.VendorLookup
import java.util.concurrent.atomic.AtomicInteger

class OrchestratorTest {
    private fun devices(n: Int): List<MergedDevice> = DeviceMerger.merge("r1", (1..n).map { RawRecord(SourceKind.ARP, "02:00:00:00:%02X:%02X".format(it shr 8, it and 255), "10.0.0.$it", "bridge", active = true) }).devices
    private fun report(d: MergedDevice, probes: List<ProbeResult> = emptyList(), facts: List<Fact> = emptyList()): IdentificationReport {
        val cls = Classifier().classify(facts); val a = ConfidenceEngine().assess(facts + cls.facts())
        return IdentificationReport(d.key, facts, probes, cls, a, Explainer.explain(a, probes, d.macClass, false))
    }

    @Test fun `parallelism never exceeds the limit and every device is reported`() = runBlocking {
        val inFlight = AtomicInteger(); val maxSeen = AtomicInteger()
        val o = DiscoveryOrchestrator(OrchestratorConfig(maxParallel = 3)) { d, _ -> val n = inFlight.incrementAndGet(); maxSeen.updateAndGet { m -> maxOf(m, n) }; delay(30); inFlight.decrementAndGet(); report(d) }
        val ev = o.run(devices(12)).toList()
        assertEquals(12, ev.count { it is RunEvent.DeviceDone }); assertTrue(maxSeen.get() <= 3); assertTrue(maxSeen.get() >= 2)
        assertEquals(12, (ev.last() as RunEvent.Finished).summary.total)
    }

    @Test fun `one failing and one hanging device do not stop the rest`() = runBlocking {
        val ds = devices(6)
        val o = DiscoveryOrchestrator(OrchestratorConfig(maxParallel = 2, perDeviceTimeoutMs = 150, retryOnceWhenAllSilent = false)) { d, _ ->
            when (d.key) { ds[1].key -> throw IllegalStateException("boom"); ds[2].key -> delay(5_000) }
            report(d)
        }
        val ev = o.run(ds).toList()
        assertEquals(4, ev.count { it is RunEvent.DeviceDone }); assertEquals(2, ev.count { it is RunEvent.DeviceFailed })
        assertTrue(ev.filterIsInstance<RunEvent.DeviceFailed>().any { it.reason.contains("IllegalStateException") })
        assertTrue(ev.filterIsInstance<RunEvent.DeviceFailed>().any { it.reason.contains("timeout") })
        assertEquals(2, (ev.last() as RunEvent.Finished).summary.failed)
    }

    @Test fun `recently identified devices are skipped unless forced`() = runBlocking {
        val ds = devices(4); val calls = AtomicInteger()
        val o = DiscoveryOrchestrator(OrchestratorConfig(cooldownMs = 10_000), clock = { 100_000L }) { d, _ -> calls.incrementAndGet(); report(d) }
        val last = mapOf(ds[0].key to 95_000L, ds[1].key to 50_000L)
        o.run(ds, last).toList(); assertEquals(3, calls.get())
        calls.set(0); o.run(ds, last, force = true).toList(); assertEquals(4, calls.get())
    }

    @Test fun `smart retry happens once and only when every probe was silent`() = runBlocking {
        val silent = { d: MergedDevice -> report(d, listOf(ProbeResult("SSDP", EvSource.SSDP, Outcome.TIMEOUT), ProbeResult("mDNS", EvSource.MDNS, Outcome.TIMEOUT))) }
        val attempts = ArrayList<Int>()
        val o = DiscoveryOrchestrator(OrchestratorConfig()) { d, n -> synchronized(attempts) { attempts += n }; if (n == 0) silent(d) else report(d, listOf(ProbeResult("SSDP", EvSource.SSDP, Outcome.SUCCESS))) }
        val ev = o.run(devices(1)).toList()
        assertEquals(listOf(0, 1), attempts.sorted()); assertTrue((ev.first { it is RunEvent.DeviceDone } as RunEvent.DeviceDone).retried)
        attempts.clear()
        val o2 = DiscoveryOrchestrator(OrchestratorConfig()) { d, n -> synchronized(attempts) { attempts += n }; report(d, listOf(ProbeResult("SSDP", EvSource.SSDP, Outcome.TIMEOUT), ProbeResult("HTTP", EvSource.HTTP, Outcome.NOT_SUPPORTED))) }
        o2.run(devices(1)).toList(); assertEquals(listOf(0), attempts)
    }

    @Test fun `second concurrent run is rejected`() = runBlocking {
        val o = DiscoveryOrchestrator(OrchestratorConfig(maxParallel = 1)) { d, _ -> delay(300); report(d) }
        val first = launch { o.run(devices(2)).toList() }
        delay(80)
        val second = o.run(devices(1)).toList()
        assertTrue(second.single() is RunEvent.Rejected); first.join()
        assertEquals(1, o.run(devices(1)).toList().count { it is RunEvent.DeviceDone }) // بعد الانتهاء يعمل من جديد
    }

    @Test fun `pause blocks new devices until resume`() = runBlocking {
        val started = AtomicInteger(); val ctl = RunControl()
        val o = DiscoveryOrchestrator(OrchestratorConfig(maxParallel = 1)) { d, _ -> started.incrementAndGet(); delay(60); report(d) }
        val job = launch { o.run(devices(5), control = ctl).toList() }
        delay(90); ctl.pause(); delay(250)
        val whilePaused = started.get(); delay(250)
        assertEquals(whilePaused, started.get()); assertTrue(whilePaused < 5)
        ctl.resume(); withTimeout(5_000) { job.join() }; assertEquals(5, started.get())
    }

    @Test fun `cancelling the collector stops launching new devices`() = runBlocking {
        val started = AtomicInteger()
        val o = DiscoveryOrchestrator(OrchestratorConfig(maxParallel = 1)) { d, _ -> started.incrementAndGet(); delay(100); report(d) }
        val job = launch { o.run(devices(30)).toList() }
        delay(250); job.cancel(); job.join(); val n = started.get(); delay(400)
        assertEquals(n, started.get()); assertTrue(n < 30)
        assertEquals(1, o.run(devices(1)).toList().count { it is RunEvent.DeviceDone }) // الحارس تحرّر بعد الإلغاء
    }
}
