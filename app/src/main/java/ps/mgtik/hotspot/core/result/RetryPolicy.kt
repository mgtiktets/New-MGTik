package ps.mgtik.hotspot.core.result

import kotlinx.coroutines.delay
import kotlin.random.Random

/**
 * سياسة إعادة المحاولة الموحَّدة **للقراءات فقط** (تراجع أُسّي + jitter صغير).
 * الكتابات لا تمرّ من هنا: لها طابور الأوامر ومفاتيح idempotency و[ps.mgtik.hotspot.data.router.lifecycle.RouterOperationPolicy].
 */
object RetryPolicy {

    /** فاصل الانتظار قبل المحاولة رقم [attempt] (تبدأ من 1): base، 2·base، 4·base ... حتى [maxMs]. */
    fun backoffMs(attempt: Int, baseMs: Long, maxMs: Long): Long =
        minOf(baseMs shl (attempt - 1).coerceIn(0, 20), maxMs)

    suspend fun <T> reads(
        maxAttempts: Int = 3,
        baseMs: Long = 1_000L,
        maxMs: Long = 8_000L,
        shouldRetry: (ApiError) -> Boolean = { true },
        op: suspend () -> AppResult<T>
    ): AppResult<T> {
        var attempt = 0
        while (true) {
            val r = op()
            val err = (r as? AppResult.Error)?.error ?: return r
            // بوابة الانقطاع يعيد فتحها المراقب المركزي، فلا إعادة محاولة هنا
            if (!err.retryable || !shouldRetry(err) || err.code == ApiError.CODE_ROUTER_OFFLINE || ++attempt >= maxAttempts) return r
            val d = backoffMs(attempt, baseMs, maxMs)
            delay(d + Random.nextLong(d / 4 + 1))
        }
    }
}
