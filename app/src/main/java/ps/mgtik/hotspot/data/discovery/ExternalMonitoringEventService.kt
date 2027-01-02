package ps.mgtik.hotspot.data.discovery

import ps.mgtik.hotspot.data.local.dao.NetDeviceDao
import ps.mgtik.hotspot.data.local.entity.NetEventEntity
import ps.mgtik.hotspot.discovery.integration.ExternalDeviceObservation
import ps.mgtik.hotspot.discovery.integration.ExternalMonitoringBoundary
import ps.mgtik.hotspot.discovery.integration.MonitoringTrust
import ps.mgtik.hotspot.discovery.integration.MonitoredState
import ps.mgtik.hotspot.discovery.integration.ObservationCorrelation
import ps.mgtik.hotspot.discovery.integration.ObservationValidation
import javax.inject.Inject
import javax.inject.Singleton

sealed interface ExternalIngestResult {
    data class Stored(val deviceKey: String, val eventType: String) : ExternalIngestResult
    data class Rejected(val reason: String) : ExternalIngestResult
    data class ReviewRequired(val reason: String) : ExternalIngestResult
    data object Unmatched : ExternalIngestResult
    data object Duplicate : ExternalIngestResult
    data object NoStateChange : ExternalIngestResult
}

/**
 * Transport-neutral ingress for a verified The Dude notification relay or operator import.
 * The caller must establish trust from the actual transport; trust is never read from payload.
 * Only exact MAC matches are attached to device history. IP-only matches require operator review.
 * External UP/DOWN events never alter RouterOS presence or create topology edges.
 */
@Singleton
class ExternalMonitoringEventService @Inject constructor(
    private val dao: NetDeviceDao,
    private val reporter: DiscoveryReporter
) {
    suspend fun ingest(
        routerId: String,
        observation: ExternalDeviceObservation,
        verifiedTrust: MonitoringTrust,
        nowMillis: Long = System.currentTimeMillis()
    ): ExternalIngestResult {
        val normalized = when (val checked = ExternalMonitoringBoundary.validate(observation, verifiedTrust, nowMillis)) {
            is ObservationValidation.Accepted -> checked.value
            is ObservationValidation.Rejected -> return ExternalIngestResult.Rejected(checked.reason.name)
        }
        if (normalized.source.state == MonitoredState.UNKNOWN) return ExternalIngestResult.NoStateChange

        val devices = dao.devicesOf(routerId)
        val knownMacs = devices.mapNotNull { it.mac }.toSet()
        val knownIps = devices.flatMap { d -> listOfNotNull(d.primaryIp) + d.ips.split(",").filter { it.isNotBlank() } }.toSet()
        when (ExternalMonitoringBoundary.correlate(normalized, knownMacs, knownIps)) {
            ObservationCorrelation.UNMATCHED -> return ExternalIngestResult.Unmatched
            ObservationCorrelation.IP_REVIEW_CANDIDATE -> return ExternalIngestResult.ReviewRequired("IP match only; address reuse is possible")
            ObservationCorrelation.EXACT_MAC -> Unit
        }
        val key = devices.firstOrNull { it.mac.equals(normalized.normalizedMac, ignoreCase = true) }?.deviceKey
            ?: return ExternalIngestResult.Unmatched
        val type = if (normalized.source.state == MonitoredState.UP) "EXTERNAL_MONITOR_UP" else "EXTERNAL_MONITOR_DOWN"
        val eventField = "${normalized.source.provider}:${normalized.source.externalDeviceId}:${normalized.source.eventId ?: normalized.source.observedAtMillis}"
        if (dao.hasEvent(key, type, eventField)) return ExternalIngestResult.Duplicate
        val providerPrefix = "${normalized.source.provider}:${normalized.source.externalDeviceId}:"
        val previousStateEvent = dao.eventsOf(key, 100).firstOrNull {
            it.field?.startsWith(providerPrefix) == true &&
                (it.type == "EXTERNAL_MONITOR_UP" || it.type == "EXTERNAL_MONITOR_DOWN")
        }
        if (previousStateEvent?.type == type) return ExternalIngestResult.NoStateChange

        dao.insertEvents(listOf(NetEventEntity(
            routerId = routerId,
            deviceKey = key,
            type = type,
            field = eventField,
            fromValue = null,
            toValue = normalized.source.state.name,
            at = normalized.source.observedAtMillis
        )))
        reporter.externalMonitoringEvent(
            deviceKey = key, provider = normalized.source.provider.name,
            state = normalized.source.state.name, eventKey = eventField,
            at = normalized.source.observedAtMillis
        )
        return ExternalIngestResult.Stored(key, type)
    }
}
