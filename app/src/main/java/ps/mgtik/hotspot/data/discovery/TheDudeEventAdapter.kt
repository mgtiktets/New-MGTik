package ps.mgtik.hotspot.data.discovery

import ps.mgtik.hotspot.discovery.integration.ExternalDeviceObservation
import ps.mgtik.hotspot.discovery.integration.MonitoringProvider
import ps.mgtik.hotspot.discovery.integration.MonitoringTransport
import ps.mgtik.hotspot.discovery.integration.MonitoringTrust
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Explicit The Dude adapter boundary. It does not speak to undocumented Dude APIs or databases.
 * A separately authenticated relay or operator import supplies a normalized observation here.
 */
@Singleton
class TheDudeEventAdapter @Inject constructor(
    private val ingress: ExternalMonitoringEventService
) {
    suspend fun acceptVerifiedRelay(routerId: String, event: ExternalDeviceObservation): ExternalIngestResult {
        if (event.provider != MonitoringProvider.THE_DUDE ||
            event.transport != MonitoringTransport.VERIFIED_WEBHOOK_RELAY
        ) return ExternalIngestResult.Rejected("NOT_A_VERIFIED_DUDE_RELAY_EVENT")
        return ingress.ingest(routerId, event, MonitoringTrust.VERIFIED_RELAY)
    }

    suspend fun acceptOperatorImport(routerId: String, event: ExternalDeviceObservation): ExternalIngestResult {
        if (event.provider != MonitoringProvider.THE_DUDE ||
            event.transport != MonitoringTransport.OPERATOR_IMPORT
        ) return ExternalIngestResult.Rejected("NOT_AN_OPERATOR_DUDE_IMPORT")
        return ingress.ingest(routerId, event, MonitoringTrust.OPERATOR_CONFIRMED)
    }
}
