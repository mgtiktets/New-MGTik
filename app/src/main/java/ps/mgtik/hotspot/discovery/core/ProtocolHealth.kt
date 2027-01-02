package ps.mgtik.hotspot.discovery.core

import ps.mgtik.hotspot.discovery.id.Outcome
import ps.mgtik.hotspot.discovery.id.ProbeResult

enum class ProtocolHealthState { UNKNOWN, HEALTHY, DEGRADED, UNAVAILABLE, NOT_SUPPORTED }

data class ProtocolHealth(
    val protocol: String,
    val state: ProtocolHealthState = ProtocolHealthState.UNKNOWN,
    val consecutiveFailures: Int = 0,
    val attempts: Long = 0,
    val successes: Long = 0,
    val lastAttemptAtMillis: Long? = null,
    val lastSuccessAtMillis: Long? = null,
    val lastLatencyMillis: Long? = null,
    val lastOutcome: Outcome? = null,
    val lastDetail: String? = null
)

/** Per-protocol health. SKIPPED never damages health; one protocol cannot affect another. */
object ProtocolHealthTracker {
    fun record(previous: ProtocolHealth?, result: ProbeResult, nowMillis: Long): ProtocolHealth {
        val old = previous ?: ProtocolHealth(result.protocol)
        if (result.outcome == Outcome.SKIPPED) return old
        val successes = old.successes + if (result.outcome == Outcome.SUCCESS) 1 else 0
        val failures = if (result.outcome == Outcome.SUCCESS || result.outcome == Outcome.NOT_SUPPORTED) 0 else old.consecutiveFailures + 1
        val state = when (result.outcome) {
            Outcome.SUCCESS -> ProtocolHealthState.HEALTHY
            Outcome.NOT_SUPPORTED -> ProtocolHealthState.NOT_SUPPORTED
            Outcome.TIMEOUT, Outcome.BLOCKED, Outcome.AUTH_REJECTED, Outcome.ERROR ->
                if (old.lastSuccessAtMillis == null || failures >= 2) ProtocolHealthState.UNAVAILABLE else ProtocolHealthState.DEGRADED
            Outcome.SKIPPED -> old.state
        }
        return ProtocolHealth(
            result.protocol, state, failures, old.attempts + 1, successes,
            nowMillis, if (result.outcome == Outcome.SUCCESS) nowMillis else old.lastSuccessAtMillis,
            result.durationMs.coerceAtLeast(0), result.outcome, result.detail?.take(240)
        )
    }
}
