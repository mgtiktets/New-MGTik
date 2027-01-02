package ps.mgtik.hotspot.discovery.integration

import ps.mgtik.hotspot.discovery.core.Mac
import ps.mgtik.hotspot.discovery.id.EvSource
import ps.mgtik.hotspot.discovery.id.Fact
import ps.mgtik.hotspot.discovery.id.FactStatus
import ps.mgtik.hotspot.discovery.id.Field

/**
 * Boundary for third-party monitoring systems (including MikroTik The Dude).
 *
 * This is deliberately NOT a Dude database/API client: MikroTik documents The Dude as legacy,
 * and does not publish a supported inventory API in its current manual. A future adapter may
 * feed this boundary from a verified notification relay or an operator-controlled export.
 * Raw third-party observations never become live RouterOS inventory by themselves.
 */
enum class MonitoringProvider { THE_DUDE, GENERIC_NMS }
enum class MonitoringTransport { VERIFIED_WEBHOOK_RELAY, OPERATOR_IMPORT, ROUTEROS_LOG }
enum class MonitoringTrust { VERIFIED_RELAY, OPERATOR_CONFIRMED, UNVERIFIED }
enum class MonitoredState { UP, DOWN, UNKNOWN }

data class ExternalDeviceObservation(
    val provider: MonitoringProvider,
    val externalDeviceId: String,
    val eventId: String?,
    val observedAtMillis: Long,
    val receivedAtMillis: Long,
    val transport: MonitoringTransport,
    val state: MonitoredState = MonitoredState.UNKNOWN,
    val mac: String? = null,
    val ip: String? = null,
    val hostname: String? = null,
    val vendor: String? = null,
    val model: String? = null,
    val deviceKind: String? = null
)

enum class ObservationRejection {
    EMPTY_EXTERNAL_ID, INVALID_TIME, FUTURE_OBSERVATION, EXPIRED, UNTRUSTED, INVALID_MAC, OVERSIZED_IDENTIFIER, OVERSIZED_PAYLOAD
}

data class NormalizedExternalObservation(
    val source: ExternalDeviceObservation,
    /** Established by the adapter after verifying the transport, never read from the remote payload. */
    val trust: MonitoringTrust,
    val normalizedMac: String?,
    val freshnessAgeMillis: Long,
    val deduplicationKey: String
) {
    /** Third-party labels are weak corroboration only; they never confirm identity or topology. */
    fun identityFacts(): List<Fact> {
        if (trust == MonitoringTrust.UNVERIFIED) return emptyList()
        val facts = ArrayList<Fact>(4)
        source.vendor?.trim()?.takeIf { it.isNotEmpty() }?.let {
            facts += Fact(Field.VENDOR, it, FactStatus.INFERRED, EvSource.EXTERNAL,
                strength = 0.75, observedAtMillis = source.observedAtMillis, raw = "external:${source.provider}")
        }
        source.model?.trim()?.takeIf { it.isNotEmpty() }?.let {
            facts += Fact(Field.MODEL, it, FactStatus.INFERRED, EvSource.EXTERNAL,
                strength = 0.75, observedAtMillis = source.observedAtMillis, raw = "external:${source.provider}")
        }
        source.deviceKind?.trim()?.takeIf { it.isNotEmpty() }?.let {
            facts += Fact(Field.KIND, it, FactStatus.INFERRED, EvSource.EXTERNAL,
                strength = 0.65, observedAtMillis = source.observedAtMillis, raw = "external:${source.provider}")
        }
        source.hostname?.trim()?.takeIf { it.isNotEmpty() }?.let {
            facts += Fact(Field.HOSTNAME, it, FactStatus.INFERRED, EvSource.EXTERNAL,
                strength = 0.55, observedAtMillis = source.observedAtMillis, raw = "external:${source.provider}")
        }
        return facts
    }
}

/** Explicit result so invalid external data cannot silently disappear into inventory. */
sealed interface ObservationValidation {
    data class Accepted(val value: NormalizedExternalObservation) : ObservationValidation
    data class Rejected(val reason: ObservationRejection) : ObservationValidation
}

/**
 * Conservative normalizer and correlator for external NMS observations.
 * Exact normalized MAC is the only automatic identity join; IP is review-only.
 * Stale, future-dated, untrusted and malformed observations are rejected.
 */
object ExternalMonitoringBoundary {
    const val DEFAULT_MAX_AGE_MS = 15 * 60_000L
    private const val MAX_FUTURE_SKEW_MS = 60_000L

    fun validate(
        observation: ExternalDeviceObservation,
        trust: MonitoringTrust,
        nowMillis: Long,
        maxAgeMillis: Long = DEFAULT_MAX_AGE_MS
    ): ObservationValidation {
        if (observation.externalDeviceId.isBlank()) {
            return ObservationValidation.Rejected(ObservationRejection.EMPTY_EXTERNAL_ID)
        }
        if (observation.externalDeviceId.length > 256 || (observation.eventId?.length ?: 0) > 256) {
            return ObservationValidation.Rejected(ObservationRejection.OVERSIZED_IDENTIFIER)
        }
        if ((observation.ip?.length ?: 0) > 64 || (observation.hostname?.length ?: 0) > 253 ||
            (observation.vendor?.length ?: 0) > 128 || (observation.model?.length ?: 0) > 128 ||
            (observation.deviceKind?.length ?: 0) > 64
        ) return ObservationValidation.Rejected(ObservationRejection.OVERSIZED_PAYLOAD)
        if (observation.observedAtMillis <= 0L || observation.receivedAtMillis <= 0L ||
            maxAgeMillis <= 0L || observation.receivedAtMillis < observation.observedAtMillis - MAX_FUTURE_SKEW_MS
        ) return ObservationValidation.Rejected(ObservationRejection.INVALID_TIME)
        if (observation.receivedAtMillis > nowMillis + MAX_FUTURE_SKEW_MS) {
            return ObservationValidation.Rejected(ObservationRejection.INVALID_TIME)
        }
        if (observation.observedAtMillis > nowMillis + MAX_FUTURE_SKEW_MS) {
            return ObservationValidation.Rejected(ObservationRejection.FUTURE_OBSERVATION)
        }
        if (nowMillis - observation.observedAtMillis > maxAgeMillis) {
            return ObservationValidation.Rejected(ObservationRejection.EXPIRED)
        }
        val trustMatchesTransport = when (trust) {
            MonitoringTrust.VERIFIED_RELAY -> observation.transport == MonitoringTransport.VERIFIED_WEBHOOK_RELAY
            MonitoringTrust.OPERATOR_CONFIRMED -> observation.transport == MonitoringTransport.OPERATOR_IMPORT ||
                observation.transport == MonitoringTransport.ROUTEROS_LOG
            MonitoringTrust.UNVERIFIED -> false
        }
        if (!trustMatchesTransport) return ObservationValidation.Rejected(ObservationRejection.UNTRUSTED)
        val mac = observation.mac?.let { Mac.normalize(it) }
        if (observation.mac != null && mac == null) {
            return ObservationValidation.Rejected(ObservationRejection.INVALID_MAC)
        }
        val eventPart = observation.eventId?.takeIf { it.isNotBlank() }
            ?: observation.observedAtMillis.toString()
        val key = "${observation.provider}:${observation.externalDeviceId.trim()}:$eventPart"
        return ObservationValidation.Accepted(
            NormalizedExternalObservation(observation, trust, mac, (nowMillis - observation.observedAtMillis).coerceAtLeast(0L), key)
        )
    }

    fun deduplicate(values: Iterable<NormalizedExternalObservation>): List<NormalizedExternalObservation> =
        values.distinctBy { it.deduplicationKey }

    fun correlate(
        observation: NormalizedExternalObservation,
        knownMacs: Set<String>,
        knownIps: Set<String>
    ): ObservationCorrelation {
        val mac = observation.normalizedMac
        if (mac != null && mac in knownMacs.mapNotNull { Mac.normalize(it) }.toSet()) {
            return ObservationCorrelation.EXACT_MAC
        }
        val ip = observation.source.ip?.trim()?.takeIf { it.isNotEmpty() }
        if (ip != null && ip in knownIps) return ObservationCorrelation.IP_REVIEW_CANDIDATE
        return ObservationCorrelation.UNMATCHED
    }
}

enum class ObservationCorrelation { EXACT_MAC, IP_REVIEW_CANDIDATE, UNMATCHED }
