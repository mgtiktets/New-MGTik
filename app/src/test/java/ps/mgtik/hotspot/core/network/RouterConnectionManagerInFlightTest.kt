package ps.mgtik.hotspot.core.network

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

class RouterConnectionManagerInFlightTest {
    private class Api : RouterApi {
        override val kind = RouterConnectionType.REST
        override val port = 80
        override suspend fun print(path: String, query: Map<String, String>, props: List<String>) = emptyList<JsonObject>()
        override suspend fun add(path: String, attrs: Map<String, Any?>) {}
        override suspend fun set(path: String, ref: String, attrs: Map<String, Any?>) {}
        override suspend fun remove(path: String, ref: String) = true
        override suspend fun action(path: String, action: String, ref: String?) {}
        override fun close() {}
    }
    private val cfg = RouterConfig(host = "10.0.0.1", port = 80, username = "u", password = "p")
    private fun manager() = RouterConnectionManager(RouterOsRestClient()).also { it.apiOverride = Api() }

    @Test fun in_flight_flag_tracks_running_operation() = runBlocking {
        val m = manager(); val gate = CompletableDeferred<Unit>()
        assertFalse(m.hasOperationInFlight())
        val op = async { m.execute(cfg) { gate.await() } }
        delay(200); assertTrue(m.hasOperationInFlight())
        gate.complete(Unit); op.await()
        assertFalse(m.hasOperationInFlight())
    }

    @Test fun bulk_operations_never_overlap() = runBlocking {
        val m = manager(); val running = AtomicInteger(); var maxSeen = 0
        val jobs = List(3) { async { m.execute(cfg, kind = RouterOpKind.BULK) { running.incrementAndGet().also { maxSeen = maxOf(maxSeen, it) }; delay(50); running.decrementAndGet() } } }
        jobs.forEach { it.await() }
        assertEquals(1, maxSeen)
    }
}
