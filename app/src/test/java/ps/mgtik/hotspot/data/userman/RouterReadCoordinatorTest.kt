package ps.mgtik.hotspot.data.userman

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import ps.mgtik.hotspot.core.result.ApiError
import ps.mgtik.hotspot.core.result.AppResult
import java.util.concurrent.atomic.AtomicInteger

class RouterReadCoordinatorTest {
    private var clock = 1_000L
    private fun coordinator() = RouterReadCoordinator(CoroutineScope(SupervisorJob() + Dispatchers.Default)) { clock }

    @Test fun concurrent_identical_reads_share_one_fetch() = runBlocking {
        val c = coordinator(); val calls = AtomicInteger(); val gate = CompletableDeferred<Unit>()
        val a = async { c.read("k", 0) { calls.incrementAndGet(); gate.await(); AppResult.Success("v") } }
        val b = async { c.read("k", 0) { calls.incrementAndGet(); gate.await(); AppResult.Success("v") } }
        kotlinx.coroutines.delay(100); gate.complete(Unit)
        assertEquals("v", (a.await() as AppResult.Success).data.data)
        assertEquals("v", (b.await() as AppResult.Success).data.data)
        assertEquals(1, calls.get())
    }

    @Test fun fresh_result_is_reused_until_ttl_and_force_bypasses() = runBlocking {
        val c = coordinator(); val calls = AtomicInteger()
        suspend fun get(force: Boolean = false) = c.read("k", 5_000, force) { AppResult.Success(calls.incrementAndGet()) }
        get(); clock += 1_000
        val second = (get() as AppResult.Success).data
        assertTrue(second.fromCache); assertEquals(1, calls.get())
        get(force = true); assertEquals(2, calls.get())
        clock += 6_000; get(); assertEquals(3, calls.get())
    }

    @Test fun invalidate_forces_refetch_and_failure_keeps_last_value() = runBlocking {
        val c = coordinator(); val calls = AtomicInteger()
        c.read("k", 5_000) { AppResult.Success(calls.incrementAndGet()) }
        c.invalidatePrefix("k")
        val r = c.read("k", 5_000) { AppResult.Error(ApiError.timeout()) }
        assertTrue(r is AppResult.Error)
        assertEquals(1, c.peek<Int>("k")?.data)
        // الفشل لا يُخزَّن كنجاح: القراءة التالية تذهب للراوتر
        c.read("k", 5_000) { AppResult.Success(calls.incrementAndGet()) }
        assertEquals(2, calls.get())
    }

    @Test fun read_started_before_invalidation_is_not_served_as_fresh() = runBlocking {
        val c = coordinator(); val calls = AtomicInteger(); val gate = CompletableDeferred<Unit>()
        val slow = async { c.read("k", 5_000) { gate.await(); AppResult.Success(calls.incrementAndGet()) } }
        kotlinx.coroutines.delay(100); c.invalidate("k"); gate.complete(Unit); slow.await()
        c.read("k", 5_000) { AppResult.Success(calls.incrementAndGet()) }
        assertEquals(2, calls.get())
    }

    @Test fun exception_is_mapped_and_flight_cleared() = runBlocking {
        val c = coordinator()
        val r = c.read<String>("k", 0) { throw IllegalStateException("boom") }
        assertTrue(r is AppResult.Error)
        val ok = c.read("k", 0) { AppResult.Success("ok") }
        assertEquals("ok", (ok as AppResult.Success).data.data)
    }

    @Test fun clear_drops_values_and_keys_do_not_mix() = runBlocking {
        val c = coordinator()
        c.read("a", 5_000) { AppResult.Success(1) }; c.read("b", 5_000) { AppResult.Success(2) }
        assertEquals(1, c.peek<Int>("a")?.data); assertEquals(2, c.peek<Int>("b")?.data)
        c.clear(); assertNull(c.peek<Int>("a")); assertFalse(c.peek<Int>("b") != null)
    }

    @Test fun stats_count_hits_fetches_and_joined_per_resource() = runBlocking {
        val c = coordinator(); val gate = CompletableDeferred<Unit>()
        val a = async { c.read("r|live", 5_000) { gate.await(); AppResult.Success(1) } }
        val b = async { c.read("r|live", 5_000) { AppResult.Success(2) } }
        kotlinx.coroutines.delay(100); gate.complete(Unit); a.await(); b.await()
        c.read("r|live", 5_000) { AppResult.Success(3) }
        c.read("r|user|ali", 5_000) { AppResult.Success(4) }
        val st = c.stats()
        assertEquals(ReadStats(hits = 1, fetches = 1, joined = 1), st["live"])
        assertEquals(ReadStats(fetches = 1), st["user"])
    }

    @Test fun version_changes_on_each_stored_read_and_info_reports_age() = runBlocking {
        val c = coordinator()
        val first = (c.read("k", 5_000) { AppResult.Success("a") } as AppResult.Success).data
        clock += 1_000
        val cached = (c.read("k", 5_000) { AppResult.Success("b") } as AppResult.Success).data
        assertEquals(first.version, cached.version)
        val second = (c.read("k", 5_000, force = true) { AppResult.Success("c") } as AppResult.Success).data
        assertTrue(second.version > first.version)
        clock += 500
        val info = c.info("k")!!
        assertEquals(500L, info.ageMillis); assertTrue(info.fresh); assertEquals(second.version, info.version)
        c.invalidatePrefix("k"); assertFalse(c.info("k")!!.fresh)
        assertNull(c.info("missing"))
    }

    @Test fun background_read_is_cancelled_when_last_waiter_leaves() = runBlocking {
        val c = coordinator(); val finished = AtomicInteger(); val started = CompletableDeferred<Unit>()
        val bg = async { c.read("k", 0, priority = ReadPriority.BACKGROUND) { started.complete(Unit); kotlinx.coroutines.delay(60_000); finished.incrementAndGet(); AppResult.Success(1) } }
        started.await(); bg.cancel(); kotlinx.coroutines.delay(100)
        assertEquals(0, finished.get()); assertEquals(1L, c.stats()["k"]?.cancelled)
        // المفتاح حرّ: قراءة جديدة تعمل ولا تنتظر القراءة الملغاة
        assertEquals(7, ((c.read("k", 0) { AppResult.Success(7) }) as AppResult.Success).data.data)
    }

    @Test fun visible_read_survives_its_waiter_leaving_and_serves_the_next_one() = runBlocking {
        val c = coordinator(); val calls = AtomicInteger(); val gate = CompletableDeferred<Unit>(); val started = CompletableDeferred<Unit>()
        val first = async { c.read("k", 5_000) { calls.incrementAndGet(); started.complete(Unit); gate.await(); AppResult.Success(1) } }
        started.await(); first.cancel(); gate.complete(Unit); kotlinx.coroutines.delay(100)
        val next = c.read("k", 5_000) { calls.incrementAndGet(); AppResult.Success(2) }
        assertEquals(1, calls.get()); assertEquals(1, (next as AppResult.Success).data.data)
    }

    @Test fun visible_reader_joining_a_background_read_keeps_it_alive() = runBlocking {
        val c = coordinator(); val calls = AtomicInteger(); val gate = CompletableDeferred<Unit>(); val started = CompletableDeferred<Unit>()
        val bg = async { c.read("k", 0, priority = ReadPriority.BACKGROUND) { calls.incrementAndGet(); started.complete(Unit); gate.await(); AppResult.Success(1) } }
        started.await()
        val vis = async { c.read("k", 0) { calls.incrementAndGet(); AppResult.Success(2) } }
        kotlinx.coroutines.delay(100); bg.cancel(); kotlinx.coroutines.delay(100); gate.complete(Unit)
        assertEquals(1, (vis.await() as AppResult.Success).data.data); assertEquals(1, calls.get())
    }
}
