package ps.mgtik.hotspot.discovery.core

enum class SourceHealthState { UNKNOWN, HEALTHY, DEGRADED, UNAVAILABLE }

/** Source health is independent from device presence; cached data is not a live success. */
data class SourceHealth(
    val source: SourceKind,
    val state: SourceHealthState = SourceHealthState.UNKNOWN,
    val consecutiveFailures: Int = 0,
    val totalFailures: Long = 0,
    val lastAttemptAtMillis: Long? = null,
    val lastSuccessAtMillis: Long? = null,
    val lastLiveSuccessAtMillis: Long? = null,
    val lastFailureAtMillis: Long? = null,
    val lastLatencyMillis: Long? = null,
    val lastRows: Int? = null,
    val lastError: String? = null,
    val servedFromCache: Boolean = false
)

/** Deterministic state transition; caller owns synchronization and persistence. */
object SourceHealthTracker {
    fun record(previous: SourceHealth?, source: SourceKind, succeeded: Boolean, fromCache: Boolean,
        rows: Int?, latencyMillis: Long, error: String?, nowMillis: Long): SourceHealth {
        val old = previous ?: SourceHealth(source)
        return if (succeeded) SourceHealth(
            source, if (fromCache) SourceHealthState.DEGRADED else SourceHealthState.HEALTHY,
            0, old.totalFailures, nowMillis, nowMillis,
            if (fromCache) old.lastLiveSuccessAtMillis else nowMillis,
            old.lastFailureAtMillis, latencyMillis.coerceAtLeast(0), rows, null, fromCache
        ) else {
            val failures = old.consecutiveFailures + 1
            SourceHealth(source,
                if (old.lastLiveSuccessAtMillis == null || failures >= 2) SourceHealthState.UNAVAILABLE else SourceHealthState.DEGRADED,
                failures, old.totalFailures + 1, nowMillis, old.lastSuccessAtMillis,
                old.lastLiveSuccessAtMillis, nowMillis, latencyMillis.coerceAtLeast(0),
                old.lastRows, error?.take(240), false)
        }
    }
}
