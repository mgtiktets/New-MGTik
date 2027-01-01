package ps.mgtik.hotspot.ops.core

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

private class FakeSink : OpsEventSink {
    val stored = CopyOnWriteArrayList<OpsEvent>()
    val batches = CopyOnWriteArrayList<Int>()
    @Volatile var failNext = 0
    val prunes = AtomicInteger()
    @Volatile var gate: CompletableDeferred<Unit>? = null
    @Volatile var entered: CompletableDeferred<Unit>? = null
    override suspend fun insert(events: List<OpsEvent>) {
        entered?.complete(Unit)
        gate?.await()
        if (failNext > 0) { failNext--; throw IllegalStateException("disk full") }
        batches += events.size; stored += events
    }
    override suspend fun prune(policy: OpsRetentionPolicy, nowMs: Long): Int { prunes.incrementAndGet(); return 0 }
}

class OpsRecorderTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    @After fun tearDown() { scope.cancel() }

    private fun ev(n: Int, body: String? = null) = OpsEvent(
        timestampMs = n.toLong(), source = OpsSource.APP, kind = OpsKind.EVENT, severity = OpsSeverity.INFO, operation = "op$n", requestBody = body
    )

    @Test fun eventsAreWrittenInOrderAndSanitizedBeforeStorage() = runBlocking {
        val sink = FakeSink()
        val rec = OpsRecorder(sink, scope)
        rec.record(ev(1, "password=hunter2")); rec.record(ev(2)); rec.record(ev(3))
        withTimeout(5000) { rec.flush() }
        assertEquals(listOf("op1", "op2", "op3"), sink.stored.map { it.operation })
        assertEquals("password=***", sink.stored[0].requestBody)
        assertEquals(3L, rec.stats.value.written)
    }

    @Test fun recordNeverBlocksEvenWhenWriterIsStalled() = runBlocking {
        val sink = FakeSink().apply { gate = CompletableDeferred() }
        val rec = OpsRecorder(sink, scope, capacity = 8, batchMax = 4)
        val t0 = System.nanoTime()
        repeat(10_000) { rec.record(ev(it)) }
        val ms = (System.nanoTime() - t0) / 1_000_000
        assertTrue("record took ${ms}ms", ms < 2000)
        sink.gate!!.complete(Unit)
        withTimeout(5000) { rec.flush() }
        // ما بقي محدود بالسعة، والباقي أُسقط وعُدّ
        assertTrue("stored=${sink.stored.size}", sink.stored.size <= 8 + 4)
        assertTrue("stats=${rec.stats.value}", rec.stats.value.dropped >= 10_000 - 12)
    }

    @Test fun flushWaitsWhenTheBoundedQueueIsFull() = runBlocking {
        val sink = FakeSink().apply {
            gate = CompletableDeferred()
            entered = CompletableDeferred()
        }
        val rec = OpsRecorder(sink, scope, capacity = 1, batchMax = 1)
        rec.record(ev(1))
        withTimeout(5000) { sink.entered!!.await() } // الكاتب داخل insert الأول
        rec.record(ev(2)) // يملأ القناة أثناء توقف الكاتب
        val barrier = async { rec.flush() }
        kotlinx.coroutines.delay(50)
        assertFalse("flush returned before queued event was written", barrier.isCompleted)
        sink.gate!!.complete(Unit)
        withTimeout(5000) { barrier.await() }
        assertEquals(listOf("op1", "op2"), sink.stored.map { it.operation })
    }

    @Test fun sinkFailureIsCountedNotThrownAndRecordingContinues() = runBlocking {
        val sink = FakeSink().apply { failNext = 1 }
        val rec = OpsRecorder(sink, scope)
        rec.record(ev(1)); withTimeout(5000) { rec.flush() }
        assertEquals(1L, rec.stats.value.failures)
        assertTrue(rec.stats.value.lastError!!.contains("disk full"))
        rec.record(ev(2)); withTimeout(5000) { rec.flush() }
        assertEquals(listOf("op2"), sink.stored.map { it.operation })
    }

    @Test fun batchesAreBoundedByBatchMax() = runBlocking {
        val sink = FakeSink().apply { gate = CompletableDeferred() }
        val rec = OpsRecorder(sink, scope, batchMax = 5)
        repeat(23) { rec.record(ev(it)) }
        sink.gate!!.complete(Unit)
        withTimeout(5000) { rec.flush() }
        assertEquals(23, sink.stored.size)
        assertTrue(sink.batches.all { it <= 5 })
    }

    @Test fun pruneRunsAtMostOncePerInterval() = runBlocking {
        val sink = FakeSink()
        var now = 1_000_000L
        val rec = OpsRecorder(sink, scope, clock = { now }, pruneIntervalMs = 60_000)
        rec.record(ev(1)); withTimeout(5000) { rec.flush() }
        assertEquals(1, sink.prunes.get())
        rec.record(ev(2)); withTimeout(5000) { rec.flush() }
        assertEquals(1, sink.prunes.get())
        now += 61_000
        rec.record(ev(3)); withTimeout(5000) { rec.flush() }
        assertEquals(2, sink.prunes.get())
    }

    @Test fun concurrentProducersLoseNothingUnderCapacity() = runBlocking {
        val sink = FakeSink()
        val rec = OpsRecorder(sink, scope, capacity = 100_000)
        val threads = (1..8).map { t -> Thread { repeat(500) { rec.record(ev(t * 1000 + it)) } } }
        threads.forEach { it.start() }; threads.forEach { it.join() }
        withTimeout(10_000) { rec.flush() }
        assertEquals(4000, sink.stored.size)
        assertFalse(rec.stats.value.dropped > 0)
    }
}
