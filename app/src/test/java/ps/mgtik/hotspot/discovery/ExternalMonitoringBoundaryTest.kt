package ps.mgtik.hotspot.discovery

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import ps.mgtik.hotspot.discovery.integration.ExternalDeviceObservation
import ps.mgtik.hotspot.discovery.integration.ExternalMonitoringBoundary
import ps.mgtik.hotspot.discovery.integration.MonitoringProvider
import ps.mgtik.hotspot.discovery.integration.MonitoringTransport
import ps.mgtik.hotspot.discovery.integration.MonitoringTrust
import ps.mgtik.hotspot.discovery.integration.ObservationCorrelation
import ps.mgtik.hotspot.discovery.integration.ObservationRejection
import ps.mgtik.hotspot.discovery.integration.ObservationValidation
import ps.mgtik.hotspot.discovery.integration.MonitoredState
import ps.mgtik.hotspot.discovery.id.EvSource
import ps.mgtik.hotspot.discovery.id.FactStatus
import ps.mgtik.hotspot.discovery.id.Field

class ExternalMonitoringBoundaryTest {
    private val now = 1_800_000_000_000L

    private fun observation(
        mac: String? = "08:10:76:A1:44:9C",
        ip: String? = "192.168.88.20",
        observedAt: Long = now - 1_000L
    ) = ExternalDeviceObservation(
        provider = MonitoringProvider.THE_DUDE,
        externalDeviceId = "dude-device-42",
        eventId = "event-7",
        observedAtMillis = observedAt,
        receivedAtMillis = now,
        transport = MonitoringTransport.VERIFIED_WEBHOOK_RELAY,
        state = MonitoredState.UP,
        mac = mac,
        ip = ip,
        vendor = "MikroTik",
        model = "hAP"
    )

    @Test fun `valid external observation is normalized and deduplicated`() {
        val result = ExternalMonitoringBoundary.validate(observation(mac = "08-10-76-a1-44-9c"), MonitoringTrust.VERIFIED_RELAY, now)
        assertTrue(result is ObservationValidation.Accepted)
        val normalized = (result as ObservationValidation.Accepted).value
        assertEquals("08:10:76:A1:44:9C", normalized.normalizedMac)
        assertEquals(1, ExternalMonitoringBoundary.deduplicate(listOf(normalized, normalized)).size)
    }

    @Test fun `untrusted and expired observations are rejected`() {
        val untrusted = ExternalMonitoringBoundary.validate(observation(), MonitoringTrust.UNVERIFIED, now)
        assertEquals(ObservationRejection.UNTRUSTED, (untrusted as ObservationValidation.Rejected).reason)
        val expired = ExternalMonitoringBoundary.validate(observation(observedAt = now - 20 * 60_000L), MonitoringTrust.VERIFIED_RELAY, now)
        assertEquals(ObservationRejection.EXPIRED, (expired as ObservationValidation.Rejected).reason)
    }

    @Test fun `invalid mac is rejected rather than silently linked by ip`() {
        val result = ExternalMonitoringBoundary.validate(observation(mac = "not-a-mac"), MonitoringTrust.VERIFIED_RELAY, now)
        assertEquals(ObservationRejection.INVALID_MAC, (result as ObservationValidation.Rejected).reason)
    }

    @Test fun `exact mac correlates automatically but ip remains review candidate`() {
        val normalized = (ExternalMonitoringBoundary.validate(observation(), MonitoringTrust.VERIFIED_RELAY, now) as ObservationValidation.Accepted).value
        assertEquals(
            ObservationCorrelation.EXACT_MAC,
            ExternalMonitoringBoundary.correlate(normalized, setOf("08-10-76-A1-44-9C"), emptySet())
        )
        assertEquals(
            ObservationCorrelation.IP_REVIEW_CANDIDATE,
            ExternalMonitoringBoundary.correlate(normalized, emptySet(), setOf("192.168.88.20"))
        )
    }

    @Test fun `external identity labels remain inferred and cannot self confirm`() {
        val normalized = (ExternalMonitoringBoundary.validate(observation(), MonitoringTrust.VERIFIED_RELAY, now) as ObservationValidation.Accepted).value
        val facts = normalized.identityFacts()
        assertTrue(facts.isNotEmpty())
        assertTrue(facts.all { it.source == EvSource.EXTERNAL && it.status == FactStatus.INFERRED })
        assertTrue(facts.any { it.field == Field.MODEL && it.value == "hAP" })
        assertFalse(facts.any { it.status == FactStatus.DIRECT })
    }

    @Test fun `trust level must match the authenticated transport`() {
        val mismatched = observation().copy(transport = MonitoringTransport.OPERATOR_IMPORT)
        val result = ExternalMonitoringBoundary.validate(mismatched, MonitoringTrust.VERIFIED_RELAY, now)
        assertEquals(ObservationRejection.UNTRUSTED, (result as ObservationValidation.Rejected).reason)
    }

    @Test fun `future receive timestamp is rejected`() {
        val future = observation().copy(receivedAtMillis = now + 5 * 60_000L)
        val result = ExternalMonitoringBoundary.validate(future, MonitoringTrust.VERIFIED_RELAY, now)
        assertEquals(ObservationRejection.INVALID_TIME, (result as ObservationValidation.Rejected).reason)
    }

    @Test fun `oversized payload fields are rejected before normalization`() {
        val oversized = observation().copy(hostname = "x".repeat(254))
        val result = ExternalMonitoringBoundary.validate(oversized, MonitoringTrust.VERIFIED_RELAY, now)
        assertEquals(ObservationRejection.OVERSIZED_PAYLOAD, (result as ObservationValidation.Rejected).reason)
    }
}\n