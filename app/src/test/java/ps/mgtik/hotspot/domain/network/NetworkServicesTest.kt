package ps.mgtik.hotspot.domain.network

import org.junit.Assert.*
import org.junit.Test
import ps.mgtik.hotspot.domain.network.NetworkServices as N

class NetworkServicesTest {
    private fun row(vararg p: Pair<String, String>): Row = mapOf(*p)

    private val healthy = mapOf(
        N.ADDRESS to listOf(row("address" to "10.0.0.1/24", "interface" to "bridge1")),
        N.POOL to listOf(row("name" to "hs", "ranges" to "10.0.0.10-10.0.0.200")),
        N.DHCP to listOf(row("name" to "d1", "interface" to "bridge1", "address-pool" to "hs")),
        N.DHCP_NETWORK to listOf(row("address" to "10.0.0.0/24", "dns-server" to "10.0.0.1")),
        N.HOTSPOT to listOf(row("name" to "h1", "interface" to "bridge1", "address-pool" to "hs", "profile" to "p1")),
        N.HOTSPOT_PROFILE to listOf(row("name" to "p1", "use-radius" to "true")),
        N.RADIUS to listOf(row("service" to "hotspot", "address" to "127.0.0.1", N.HAS_SECRET to "true")),
        N.DNS to listOf(row("servers" to "1.1.1.1", "allow-remote-requests" to "true"))
    )

    private fun N.Report.state(s: N.Service) = statuses.getValue(s).state
    private fun N.Report.codes() = issues.map { it.code }.toSet()


    @Test fun notificationPolicySuppressesDuplicatesAndRealertsOnChange() {
        val active = listOf("RADIUS 10.0.0.2: طلبات بلا رد (2)")
        val signature = ServiceAlerts.notificationSignature(active)
        assertTrue(ServiceAlerts.shouldPublish(active, sameTarget = false, previousSignature = signature))
        assertFalse(ServiceAlerts.shouldPublish(active, sameTarget = true, previousSignature = signature))
        val changed = listOf("RADIUS 10.0.0.2: طلبات مرفوضة (1)")
        assertTrue(ServiceAlerts.shouldPublish(changed, sameTarget = true, previousSignature = signature))
        assertFalse(ServiceAlerts.shouldPublish(emptyList(), sameTarget = true, previousSignature = signature))
        assertEquals("", ServiceAlerts.notificationSignature(emptyList()))
    }
    @Test fun monitorTargetIdentitySeparatesPortsAndPhysicalRouters() {
        val first = ServiceAlerts.targetIdentity("router.example", 8728, "serial-A")
        assertEquals(first, ServiceAlerts.targetIdentity("router.example", 8728, "serial-A"))
        assertNotEquals(first, ServiceAlerts.targetIdentity("router.example", 8729, "serial-A"))
        assertNotEquals(first, ServiceAlerts.targetIdentity("router.example", 8728, "serial-B"))
    }

    @Test fun unavailableRadiusSamplePreservesLastTrustedBaseline() {
        val previous = HealthSample(radius = listOf(
            RadiusCounters("10.0.0.2", requests = 100, rejects = 3, timeouts = 2)
        ))
        val unavailable = HealthSample(radius = emptyList(), radiusAvailable = false)
        assertEquals(previous.radius, ServiceAlerts.radiusBaseline(previous, unavailable))

        val refreshed = HealthSample(radius = listOf(
            RadiusCounters("10.0.0.2", requests = 120, rejects = 4, timeouts = 3)
        ))
        assertEquals(refreshed.radius, ServiceAlerts.radiusBaseline(previous, refreshed))
    }

    @Test fun notificationSignatureIgnoresOnlyDynamicAlertMeasurements() {
        val first = ServiceAlerts.notificationSignature(listOf(
            "RADIUS 10.0.0.2: طلبات بلا رد (2)",
            "نطاق pool-1 قارب على النفاد (90/100)"
        ))
        val changedMeasurements = ServiceAlerts.notificationSignature(listOf(
            "RADIUS 10.0.0.2: طلبات بلا رد (7)",
            "نطاق pool-1 قارب على النفاد (95/100)"
        ))
        assertEquals(first, changedMeasurements)

        val differentServer = ServiceAlerts.notificationSignature(listOf(
            "RADIUS 10.0.0.3: طلبات بلا رد (7)",
            "نطاق pool-1 قارب على النفاد (95/100)"
        ))
        val differentPool = ServiceAlerts.notificationSignature(listOf(
            "RADIUS 10.0.0.2: طلبات بلا رد (7)",
            "نطاق pool-2 قارب على النفاد (95/100)"
        ))
        assertNotEquals(first, differentServer)
        assertNotEquals(first, differentPool)
    }

    @Test fun serviceStopAlertRequiresAnExistingEnabledBaseline() {
        val stopped = N.analyze(healthy + (N.DHCP to listOf(
            row("name" to "d1", "interface" to "bridge1", "address-pool" to "hs", "disabled" to "true")
        )))
        val withoutBaseline = ServiceAlerts.evaluate(stopped, emptyList(), HealthSample())
        assertFalse(withoutBaseline.any { it.contains("توقفت الخدمة") })

        val withBaseline = ServiceAlerts.evaluate(
            stopped, emptyList(), HealthSample(),
            previousStates = mapOf(N.Service.DHCP.name to N.State.ENABLED.name)
        )
        assertTrue(withBaseline.any { it.contains("توقفت الخدمة") })
    }

    @Test fun dnsAndIcmpHealthAreIndependent() {
        val report = N.analyze(healthy)
        val noIcmp = ServiceAlerts.evaluate(report, emptyList(),
            HealthSample(dnsResolves = null, icmpReachable = false))
        assertTrue(noIcmp.any { it.contains("ICMP") })
        assertFalse(noIcmp.any { it.startsWith("DNS:") })

        val dnsFailure = ServiceAlerts.evaluate(report, emptyList(),
            HealthSample(dnsResolves = false, icmpReachable = true))
        assertTrue(dnsFailure.any { it == "DNS: فشل تحليل الاسم" })
        assertFalse(dnsFailure.any { it.contains("ICMP") })

        val unknown = ServiceAlerts.evaluate(report, emptyList(),
            HealthSample(dnsResolves = null, icmpReachable = null))
        assertFalse(unknown.any { it.startsWith("DNS:") || it.contains("ICMP") })
    }
    @Test fun healthySetupIsEnabledAndPppoeNeedsSetup() {
        val r = N.analyze(healthy)
        listOf(N.Service.DHCP, N.Service.HOTSPOT, N.Service.RADIUS, N.Service.DNS).forEach { assertEquals(N.State.ENABLED, r.state(it)) }
        assertEquals(N.State.NEEDS_SETUP, r.state(N.Service.PPPOE))
        assertNull(r.statuses.getValue(N.Service.HOTSPOT).activeSessions)
    }

    @Test fun runtimeActivityIsSeparateFromConfigurationHealth() {
        val idle = N.analyze(healthy + (N.HOTSPOT_ACTIVE to emptyList()))
        assertEquals(N.State.ENABLED, idle.statuses.getValue(N.Service.HOTSPOT).state)
        assertEquals(N.RuntimeState.CONFIGURED_IDLE, idle.statuses.getValue(N.Service.HOTSPOT).runtimeState)

        val active = N.analyze(healthy + (N.HOTSPOT_ACTIVE to listOf(row("user" to "client1"))))
        assertEquals(1, active.statuses.getValue(N.Service.HOTSPOT).activeSessions)
        assertEquals(N.RuntimeState.HAS_ACTIVE_SESSIONS, active.statuses.getValue(N.Service.HOTSPOT).runtimeState)

        val unreadable = N.analyze(healthy - N.HOTSPOT_ACTIVE, setOf(N.HOTSPOT_ACTIVE))
        assertNull(unreadable.statuses.getValue(N.Service.HOTSPOT).activeSessions)
        assertEquals(N.RuntimeState.UNKNOWN, unreadable.statuses.getValue(N.Service.HOTSPOT).runtimeState)
    }

    @Test fun dhcpBoundLeasesAreNotReportedAsActiveSessions() {
        val report = N.analyze(healthy + (N.DHCP_LEASE to listOf(
            row("status" to "bound", "address" to "10.0.0.10"),
            row("status" to "bound", "address" to "10.0.0.11"),
            row("status" to "offered", "address" to "10.0.0.12")
        )))
        val dhcp = report.statuses.getValue(N.Service.DHCP)
        assertNull("DHCP bound leases are not live sessions", dhcp.activeSessions)
        assertEquals(2, dhcp.boundLeases)
        assertEquals(N.RuntimeState.UNKNOWN, dhcp.runtimeState)
    }

    @Test fun disablingDnsReachesHotspotAndDhcp() {
        val affected = N.analyze(healthy).impactOfDisabling(N.Service.DNS).map { it.from }.toSet()
        assertEquals(setOf(N.Service.HOTSPOT, N.Service.DHCP), affected)
        assertEquals(listOf(N.Service.HOTSPOT), N.analyze(healthy).impactOfDisabling(N.Service.RADIUS).map { it.from })
    }

    @Test fun disabledRadiusBreaksHotspot() {
        val r = N.analyze(healthy + (N.RADIUS to listOf(row("service" to "hotspot", "disabled" to "true"))))
        assertEquals(N.State.PROBLEM, r.state(N.Service.HOTSPOT))
        assertEquals(N.State.STOPPED, r.state(N.Service.RADIUS))
    }

    @Test fun dnsRemoteOffBreaksDhcpClients() {
        val r = N.analyze(healthy + (N.DNS to listOf(row("servers" to "1.1.1.1", "allow-remote-requests" to "false"))))
        assertTrue("remote-off" in r.codes())
        assertEquals(N.State.PROBLEM, r.state(N.Service.DNS))
    }

    @Test fun overlapSlavePortAndMissingPool() {
        val r = N.analyze(healthy +
            (N.POOL to listOf(row("name" to "hs", "ranges" to "10.0.0.10-10.0.0.200"), row("name" to "x", "ranges" to "10.0.0.192/27"))) +
            (N.BRIDGE_PORT to listOf(row("interface" to "bridge1", "bridge" to "br0"))) +
            (N.HOTSPOT to listOf(row("name" to "h1", "interface" to "bridge1", "address-pool" to "gone", "profile" to "p1"))))
        assertTrue(r.codes().containsAll(setOf("pool-overlap", "slave-port", "pool-missing")))
    }

    @Test fun rejectedPathIsUnavailableNotEmpty() {
        val r = N.analyze(healthy - N.PPPOE, setOf(N.PPPOE))
        assertEquals(N.State.UNAVAILABLE, r.state(N.Service.PPPOE))
    }

    @Test fun pppoeWithRadiusButNoPppClient() {
        val r = N.analyze(healthy +
            (N.PPPOE to listOf(row("service-name" to "s", "interface" to "ether3", "default-profile" to "default"))) +
            (N.PPP_PROFILE to listOf(row("name" to "default"))) +
            (N.PPP_AAA to listOf(row("use-radius" to "true"))))
        assertEquals(N.State.PROBLEM, r.state(N.Service.PPPOE))
        assertTrue(r.codes().containsAll(setOf("radius-missing", "no-local-address", "no-remote-address")))
    }
}
