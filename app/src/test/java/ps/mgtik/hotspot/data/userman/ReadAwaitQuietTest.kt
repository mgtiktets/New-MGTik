package ps.mgtik.hotspot.data.userman

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import ps.mgtik.hotspot.core.result.AppResult

/** [RouterReadCoordinator.awaitQuiet]: تأجيل الأعمال الإحصائية حتى هدوء الجدولة، بسقف انتظار. */
class ReadAwaitQuietTest {
    @Volatile private var clock = 1_000L
    private fun coordinator() = RouterReadCoordinator(CoroutineScope(SupervisorJob() + Dispatchers.Default), ReadSchedulerConfig()) { clock }

    @Test fun idle_returnsImmediatelyQuiet() = runBlocking<Unit> {
        assertTrue(coordinator().awaitQuiet(maxWaitMs = 1_000, pollMs = 5, settleMs = 5))
    }

    @Test fun waitsForRunningRead_thenQuiet() = runBlocking<Unit> {
        val c = coordinator()
        val started = CompletableDeferred<Unit>(); val gate = CompletableDeferred<Unit>()
        val read = async { c.read("r|a", 0) { started.complete(Unit); gate.await(); AppResult.Success(1) } }
        started.await()
        val quiet = async { c.awaitQuiet(maxWaitMs = 10_000, pollMs = 5, settleMs = 5) }
        delay(60)
        assertFalse("must still wait while a read runs", quiet.isCompleted)
        gate.complete(Unit); read.await()
        assertTrue(quiet.await())
    }

    @Test fun capReached_returnsFalse_insteadOfStarving() = runBlocking<Unit> {
        val c = coordinator()
        val started = CompletableDeferred<Unit>(); val gate = CompletableDeferred<Unit>()
        val read = async { c.read("r|b", 0) { started.complete(Unit); gate.await(); AppResult.Success(1) } }
        started.await()
        val quiet = async { c.awaitQuiet(maxWaitMs = 300, pollMs = 5, settleMs = 5) }
        delay(30)
        clock += 1_000 // تجاوز السقف
        assertFalse(quiet.await())
        gate.complete(Unit); read.await()
    }
}
