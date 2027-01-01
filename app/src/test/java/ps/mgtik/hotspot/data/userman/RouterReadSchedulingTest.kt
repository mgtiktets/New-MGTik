package ps.mgtik.hotspot.data.userman

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import ps.mgtik.hotspot.core.result.ApiError
import ps.mgtik.hotspot.core.result.AppResult
import java.util.Collections
import java.util.concurrent.atomic.AtomicInteger

/** جدولة الأولويات والطابور والإخلاء وإعادة المحاولة في [RouterReadCoordinator] (اختبارات على السلوك لا على التنفيذ). */
class RouterReadSchedulingTest {
    private var clock = 1_000L
    private fun coordinator(cfg: ReadSchedulerConfig) =
        RouterReadCoordinator(CoroutineScope(SupervisorJob() + Dispatchers.Default), cfg) { clock }

    private suspend fun until(timeoutMs: Long = 3_000, cond: () -> Boolean) {
        val end = System.currentTimeMillis() + timeoutMs
        while (!cond()) { check(System.currentTimeMillis() < end) { "condition not met in time" }; delay(5) }
    }

    /** يملأ ممراً بقراءة أمامية معلَّقة ويعيد بوابة تحريرها. */
    private fun CoroutineScope.occupy(c: RouterReadCoordinator, key: String, started: CompletableDeferred<Unit>, gate: CompletableDeferred<Unit>): Deferred<*> =
        async { c.read(key, 0) { started.complete(Unit); gate.await(); AppResult.Success(0) } }

    @Test fun foreground_runs_before_queued_background() = runBlocking {
        val c = coordinator(ReadSchedulerConfig(maxConcurrent = 1, maxBackgroundRunning = 1))
        val order = Collections.synchronizedList(mutableListOf<String>())
        val s0 = CompletableDeferred<Unit>(); val g0 = CompletableDeferred<Unit>()
        val first = occupy(c, "r|a", s0, g0); s0.await()
        val bg = async { c.read("r|bg", 0, priority = ReadPriority.BACKGROUND) { order += "bg"; AppResult.Success(1) } }
        until { c.diagnostics().queued == 1 }
        val ua = async { c.read("r|ua", 0, priority = ReadPriority.USER_ACTION) { order += "ua"; AppResult.Success(2) } }
        until { c.diagnostics().queued == 2 }
        g0.complete(Unit); first.await(); bg.await(); ua.await()
        assertEquals(listOf("ua", "bg"), order.toList())
    }

    @Test fun background_cannot_take_the_last_slot_from_foreground() = runBlocking {
        val c = coordinator(ReadSchedulerConfig(maxConcurrent = 2, maxBackgroundRunning = 1))
        val s1 = CompletableDeferred<Unit>(); val g1 = CompletableDeferred<Unit>()
        val bg1 = async { c.read("r|bg1", 0, priority = ReadPriority.BACKGROUND) { s1.complete(Unit); g1.await(); AppResult.Success(1) } }
        s1.await()
        val bg2Started = AtomicInteger()
        val bg2 = async { c.read("r|bg2", 0, priority = ReadPriority.BACKGROUND) { bg2Started.incrementAndGet(); AppResult.Success(2) } }
        until { c.diagnostics().queued == 1 }
        // الممر الثاني ما زال حراً لكنه محجوز للمقدّمة: الخلفية الثانية لا تبدأ
        delay(100); assertEquals(0, bg2Started.get())
        val fg = c.read("r|fg", 0, priority = ReadPriority.USER_ACTION) { AppResult.Success(3) }
        assertTrue(fg is AppResult.Success)
        assertEquals(0, bg2Started.get())
        g1.complete(Unit); bg1.await(); bg2.await()
        assertEquals(1, bg2Started.get())
    }

    @Test fun background_queue_is_capped_and_rejects_fast() = runBlocking {
        val c = coordinator(ReadSchedulerConfig(maxConcurrent = 1, backgroundQueueCap = 2))
        val s0 = CompletableDeferred<Unit>(); val g0 = CompletableDeferred<Unit>()
        val first = occupy(c, "r|a", s0, g0); s0.await()
        val queued = (1..2).map { i -> async { c.read("r|bg$i", 0, priority = ReadPriority.BACKGROUND) { AppResult.Success(i) } } }
        until { c.diagnostics().queued == 2 }
        val rejected = c.read("r|bg3", 0, priority = ReadPriority.BACKGROUND) { AppResult.Success(3) }
        assertEquals(ReadErrors.QUEUE_FULL, (rejected as AppResult.Error).error.code)
        assertEquals(1L, c.stats()["bg3"]?.rejected)
        assertEquals(2, c.diagnostics().queued)       // الرفض لم يزد الطابور
        g0.complete(Unit); first.await(); queued.forEach { it.await() }
        assertEquals(0, c.diagnostics().pending)
    }

    @Test fun background_wait_is_bounded_and_leaves_no_residue() = runBlocking {
        val c = coordinator(ReadSchedulerConfig(maxConcurrent = 1, backgroundMaxWaitMs = 80))
        val s0 = CompletableDeferred<Unit>(); val g0 = CompletableDeferred<Unit>()
        val first = occupy(c, "r|a", s0, g0); s0.await()
        val ran = AtomicInteger()
        val r = c.read("r|bg", 0, priority = ReadPriority.BACKGROUND) { ran.incrementAndGet(); AppResult.Success(1) }
        assertEquals(ReadErrors.SCHEDULE_TIMEOUT, (r as AppResult.Error).error.code)
        assertEquals(0, ran.get()); assertEquals(0, c.diagnostics().queued)
        g0.complete(Unit); first.await()
        // المفتاح حرّ بعد انتهاء الانتظار
        assertTrue(c.read("r|bg", 0) { AppResult.Success(2) } is AppResult.Success)
        assertEquals(0, c.diagnostics().pending)
    }

    @Test fun aged_background_is_promoted_and_not_starved() = runBlocking {
        val c = coordinator(ReadSchedulerConfig(maxConcurrent = 1, agingMs = 1_000))
        val order = Collections.synchronizedList(mutableListOf<String>())
        val s0 = CompletableDeferred<Unit>(); val g0 = CompletableDeferred<Unit>()
        val first = occupy(c, "r|a", s0, g0); s0.await()
        val bg = async { c.read("r|bg", 0, priority = ReadPriority.BACKGROUND) { order += "bg"; AppResult.Success(1) } }
        until { c.diagnostics().queued == 1 }
        clock += 5_000
        val vis = async { c.read("r|vis", 0, priority = ReadPriority.VISIBLE) { order += "vis"; AppResult.Success(2) } }
        until { c.diagnostics().queued == 2 }
        g0.complete(Unit); first.await(); bg.await(); vis.await()
        assertEquals(listOf("bg", "vis"), order.toList())   // الخلفية الأقدم رُقّيت فسبقت الأحدث
    }

    @Test fun reader_joining_a_queued_background_read_upgrades_it() = runBlocking {
        val c = coordinator(ReadSchedulerConfig(maxConcurrent = 1))
        val order = Collections.synchronizedList(mutableListOf<String>())
        val s0 = CompletableDeferred<Unit>(); val g0 = CompletableDeferred<Unit>()
        val first = occupy(c, "r|a", s0, g0); s0.await()
        val x = async { c.read("r|x", 0, priority = ReadPriority.VISIBLE) { order += "x"; AppResult.Success(1) } }
        until { c.diagnostics().queued == 1 }
        val b1 = async { c.read("r|b", 0, priority = ReadPriority.BACKGROUND) { order += "b"; AppResult.Success(2) } }
        until { c.diagnostics().queued == 2 }
        val b2 = async { c.read("r|b", 0, priority = ReadPriority.USER_ACTION) { AppResult.Success(9) } }
        until { c.stats()["b"]?.joined == 1L }
        g0.complete(Unit); first.await(); x.await(); b1.await(); b2.await()
        assertEquals(listOf("b", "x"), order.toList())      // صارت بأولوية المستخدم فسبقت VISIBLE
        assertEquals(1L, c.stats()["b"]?.fetches)
    }

    @Test fun queued_read_is_cancelled_when_its_last_waiter_leaves_even_if_visible() = runBlocking {
        val c = coordinator(ReadSchedulerConfig(maxConcurrent = 1))
        val s0 = CompletableDeferred<Unit>(); val g0 = CompletableDeferred<Unit>()
        val first = occupy(c, "r|a", s0, g0); s0.await()
        val ran = AtomicInteger()
        val v = async { c.read("r|v", 0) { ran.incrementAndGet(); AppResult.Success(1) } }
        until { c.diagnostics().queued == 1 }
        v.cancel(); until { c.diagnostics().queued == 0 }
        assertEquals(1L, c.stats()["v"]?.cancelled)
        g0.complete(Unit); first.await(); delay(50)
        assertEquals(0, ran.get())                           // لم تُرسَل للراوتر قراءة بلا مستفيد
        assertEquals(0, c.diagnostics().pending)
        assertEquals(5, (c.read("r|v", 0) { AppResult.Success(5) } as AppResult.Success).data.data)
    }

    @Test fun concurrency_never_exceeds_the_configured_limit() = runBlocking {
        val c = coordinator(ReadSchedulerConfig(maxConcurrent = 2))
        val cur = AtomicInteger(); val peak = AtomicInteger()
        val jobs = (1..12).map { i ->
            async { c.read("r|k$i", 0) { val n = cur.incrementAndGet(); peak.accumulateAndGet(n) { a, b -> maxOf(a, b) }; delay(20); cur.decrementAndGet(); AppResult.Success(i) } }
        }
        jobs.forEach { assertTrue(it.await() is AppResult.Success) }
        assertTrue("peak=${peak.get()}", peak.get() in 1..2)
        assertEquals(0, c.diagnostics().pending)
    }

    @Test fun retryable_failure_is_retried_a_bounded_number_of_times() = runBlocking {
        val c = coordinator(ReadSchedulerConfig(retryBaseMs = 1, foregroundAttempts = 3))
        val calls = AtomicInteger()
        val r = c.read("r|k", 0) { if (calls.incrementAndGet() < 3) AppResult.Error(ApiError.networkUnavailable()) else AppResult.Success("ok") }
        assertEquals("ok", (r as AppResult.Success).data.data)
        assertEquals(3, calls.get()); assertEquals(2L, c.stats()["k"]?.retries)
    }

    @Test fun permanent_failure_stops_at_the_attempt_limit_with_no_loop() = runBlocking {
        val c = coordinator(ReadSchedulerConfig(retryBaseMs = 1, foregroundAttempts = 3))
        val calls = AtomicInteger()
        val r = c.read<String>("r|k", 0) { calls.incrementAndGet(); AppResult.Error(ApiError.networkUnavailable()) }
        assertTrue(r is AppResult.Error); assertEquals(3, calls.get())
        // قراءة لاحقة فاشلة تبدأ دورتها من جديد ولا تتراكم محاولات قديمة
        c.read<String>("r|k", 0) { calls.incrementAndGet(); AppResult.Error(ApiError.networkUnavailable()) }
        assertEquals(6, calls.get()); assertEquals(2L, c.stats()["k"]?.errors)
    }

    @Test fun rejected_command_and_background_reads_are_not_retried() = runBlocking {
        val c = coordinator(ReadSchedulerConfig(retryBaseMs = 1, foregroundAttempts = 3))
        val calls = AtomicInteger()
        c.read<String>("r|a", 0) { calls.incrementAndGet(); AppResult.Error(ApiError(ApiError.CODE_ROUTER_REJECTED, "no such item", retryable = false)) }
        assertEquals(1, calls.get())
        c.read<String>("r|b", 0, priority = ReadPriority.BACKGROUND) { calls.incrementAndGet(); AppResult.Error(ApiError.networkUnavailable()) }
        assertEquals(2, calls.get())
        c.read<String>("r|c", 0) { calls.incrementAndGet(); AppResult.Error(ApiError.routerOffline()) }
        assertEquals(3, calls.get())                         // انقطاع مؤكَّد: لا إعادة محاولة
    }

    @Test fun timeouts_are_never_retried_because_a_slow_router_would_be_loaded_twice() = runBlocking {
        val c = coordinator(ReadSchedulerConfig(retryBaseMs = 1, foregroundAttempts = 3))
        val calls = AtomicInteger()
        c.read<String>("r|t1", 0) { calls.incrementAndGet(); AppResult.Error(ApiError.timeout()) }
        assertEquals(1, calls.get())
        c.read<String>("r|t2", 0) { calls.incrementAndGet(); AppResult.Error(ApiError.operationTimeout()) }
        assertEquals(2, calls.get())
    }

    @Test fun latency_and_batch_size_are_recorded() = runBlocking {
        val c = coordinator(ReadSchedulerConfig())
        c.read<List<Int>>("r|list", 0, sizeOf = { it.size }) { clock += 40; AppResult.Success(listOf(1, 2, 3)) }
        val st = c.stats()["list"]!!
        assertEquals(3, st.lastRows); assertEquals(40L, st.fetchMsMax); assertEquals(40L, st.avgFetchMs)
    }

    @Test fun diagnostics_expose_resource_types_only_never_router_identity() = runBlocking {
        val c = coordinator(ReadSchedulerConfig())
        c.read("10.0.0.1:8728:admin|live", 0) { AppResult.Success(1) }
        c.read("10.0.0.1:8728:admin|user|ali", 0) { AppResult.Success(2) }
        val keys = c.diagnostics().perResource.keys
        assertEquals(setOf("live", "user"), keys)
        val text = c.diagnostics().toString()
        assertFalse(text.contains("admin")); assertFalse(text.contains("10.0.0.1")); assertFalse(text.contains("8728"))
    }

    // ───── الكاش: الإخلاء والفصل بين الراوترات ─────

    @Test fun idle_entries_are_evicted_after_their_retention_but_busy_ones_are_not() = runBlocking {
        val c = coordinator(ReadSchedulerConfig(sweepIntervalMs = Long.MAX_VALUE))
        c.read("r1|user|ali", 5_000) { AppResult.Success(1) }
        c.read("r1|packages", 5_000) { AppResult.Success(2) }
        val s = CompletableDeferred<Unit>(); val g = CompletableDeferred<Unit>()
        val busy = async { c.read("r1|user|omar", 0) { s.complete(Unit); g.await(); AppResult.Success(3) } }
        s.await()
        clock += ReadPolicy.retainMs("user") + 1
        // user: 2 دقيقة فأُخلي؛ packages: 5 دقائق فبقي؛ الجارية لا تُمسّ
        assertEquals(1, c.sweep())
        assertNull(c.peek<Int>("r1|user|ali")); assertEquals(2, c.peek<Int>("r1|packages")?.data)
        g.complete(Unit); assertEquals(3, (busy.await() as AppResult.Success).data.data)
        assertEquals(3, c.peek<Int>("r1|user|omar")?.data)
        clock += ReadPolicy.retainMs("packages") + 1
        assertEquals(2, c.sweep()); assertEquals(0, c.diagnostics().cacheEntries)
    }

    @Test fun cache_size_is_capped_dropping_the_least_recently_used() = runBlocking {
        val c = coordinator(ReadSchedulerConfig(maxEntries = 3, sweepIntervalMs = Long.MAX_VALUE))
        for (i in 1..5) { c.read("r|usessions|u$i", 60_000) { AppResult.Success(i) }; clock += 10 }
        c.read("r|usessions|u1", 60_000) { AppResult.Success(100) }   // u1 استُعمل مؤخراً
        c.sweep()
        assertEquals(3, c.diagnostics().cacheEntries)
        assertTrue(c.peek<Int>("r|usessions|u1") != null)
        assertNull(c.peek<Int>("r|usessions|u2")); assertNull(c.peek<Int>("r|usessions|u3"))
        assertEquals(2L, c.diagnostics().evicted)
    }

    @Test fun sweeping_while_a_read_is_in_flight_does_not_lose_its_result() = runBlocking {
        val c = coordinator(ReadSchedulerConfig(maxEntries = 1))
        val s = CompletableDeferred<Unit>(); val g = CompletableDeferred<Unit>()
        val r = async { c.read("r|a", 0) { s.complete(Unit); g.await(); AppResult.Success(7) } }
        s.await(); clock += 10 * 60_000; c.sweep(); c.clear()
        g.complete(Unit)
        assertEquals(7, (r.await() as AppResult.Success).data.data)
        // clear() رفعت الجيل: القراءة التي كانت جارية تُحفظ لكنها لا تُقدَّم حديثة
        assertFalse(c.info("r|a")!!.fresh)
    }

    @Test fun invalidating_one_router_never_touches_another() = runBlocking {
        val c = coordinator(ReadSchedulerConfig())
        c.read("A:80:admin|live", 60_000) { AppResult.Success(1) }
        c.read("B:80:admin|live", 60_000) { AppResult.Success(2) }
        c.invalidatePrefix("A:80:admin|")
        assertFalse(c.info("A:80:admin|live")!!.fresh); assertTrue(c.info("B:80:admin|live")!!.fresh)
        val calls = AtomicInteger()
        c.read("B:80:admin|live", 60_000) { calls.incrementAndGet(); AppResult.Success(3) }
        assertEquals(0, calls.get())
    }

    @Test fun every_registered_policy_is_sane() {
        ReadPolicy.registered().forEach { (name, e) ->
            assertTrue("$name ttl", e.ttlMs > 0); assertTrue("$name retain", e.retainMs >= e.ttlMs)
        }
        assertEquals(ReadPolicy.DEFAULT, ReadPolicy.entry("unknown-resource"))
    }
}
