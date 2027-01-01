package ps.mgtik.hotspot.core.result

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

class RetryPolicyTest {
    @Test fun backoff_doubles_and_caps() {
        assertEquals(1000L, RetryPolicy.backoffMs(1, 1000, 8000))
        assertEquals(2000L, RetryPolicy.backoffMs(2, 1000, 8000))
        assertEquals(4000L, RetryPolicy.backoffMs(3, 1000, 8000))
        assertEquals(8000L, RetryPolicy.backoffMs(4, 1000, 8000))
        assertEquals(8000L, RetryPolicy.backoffMs(30, 1000, 8000))
    }

    @Test fun retries_retryable_errors_then_succeeds() {
        var calls = 0
        val r = runBlocking {
            RetryPolicy.reads(maxAttempts = 3, baseMs = 1, maxMs = 2) {
                calls++
                if (calls < 3) AppResult.Error(ApiError.timeout()) else AppResult.Success(7)
            }
        }
        assertEquals(3, calls)
        assertEquals(7, (r as AppResult.Success).data)
    }

    @Test fun does_not_retry_non_retryable_or_offline_gate() {
        var calls = 0
        runBlocking { RetryPolicy.reads(baseMs = 1, maxMs = 2) { calls++; AppResult.Error(ApiError.routerOffline()) } }
        assertEquals(1, calls)
        calls = 0
        runBlocking { RetryPolicy.reads(baseMs = 1, maxMs = 2) { calls++; AppResult.Error(ApiError.validationError("x")) } }
        assertEquals(1, calls)
    }

    @Test fun stops_at_max_attempts() {
        var calls = 0
        runBlocking { RetryPolicy.reads(maxAttempts = 2, baseMs = 1, maxMs = 2) { calls++; AppResult.Error(ApiError.timeout()) } }
        assertEquals(2, calls)
    }
}
