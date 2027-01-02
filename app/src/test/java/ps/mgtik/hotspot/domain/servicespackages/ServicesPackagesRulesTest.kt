package ps.mgtik.hotspot.domain.servicespackages

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ServicesPackagesRulesTest {

    private fun row(name: String, port: Int, disabled: Boolean = false, vararg extra: Pair<String, String>) =
        mapOf(".id" to "*$name", "name" to name, "port" to "$port", "disabled" to "$disabled") + extra

    private val services = InventoryParser.services(
        listOf(
            row("telnet", 23), row("ftp", 21, true), row("www", 80, true), row("ssh", 22, false, "address" to "192.168.88.0/24"),
            row("winbox", 8291), row("api", 8728), row("api-ssl", 8729, true, "certificate" to "none")
        )
    )
    private val link = ActiveLink("api", 8728)

    private fun plan(change: ServiceChange, list: List<RouterService> = services) = ServiceRules.plan(change, list, link)

    @Test
    fun dynamicAndConnectionRowsAreNotServices() {
        val parsed = InventoryParser.services(
            listOf(row("ssh", 22), row("resolver", 53, false, "dynamic" to "true"), row("api", 8728, false, "connection" to "true"))
        )
        assertEquals(listOf("ssh"), parsed.map { it.name })
    }

    @Test
    fun allowedListKeyFollowsWhatTheRouterReturned() {
        val s = InventoryParser.services(listOf(row("ssh", 22, false, "available-from" to "10.0.0.0/8,::/0"), row("www", 80)))
        assertEquals("available-from", s[0].allowedFromKey)
        assertEquals(listOf("10.0.0.0/8", "::/0"), s[0].allowedFrom)
        assertNull(s[1].allowedFromKey)
    }

    @Test
    fun appConnectionCannotBeCut() {
        listOf(
            ServiceChange("api", disabled = true),
            ServiceChange("api", port = 9000),
            ServiceChange("api", allowedFrom = listOf("10.0.0.0/8"))
        ).forEach { assertEquals(listOf(ChangeBlock.CUTS_APP_CONNECTION), plan(it).blocks) }
    }

    @Test
    fun invalidInputIsBlocked() {
        assertEquals(listOf(ChangeBlock.INVALID_PORT), plan(ServiceChange("ssh", port = 70000)).blocks)
        assertEquals(listOf(ChangeBlock.PORT_IN_USE), plan(ServiceChange("ssh", port = 8291)).blocks)
        assertEquals(listOf(ChangeBlock.SERVICE_NOT_FOUND), plan(ServiceChange("nope", disabled = true)).blocks)
        assertEquals(listOf(ChangeBlock.NOTHING_TO_CHANGE), plan(ServiceChange("ssh", port = 22, disabled = false)).blocks)
        listOf("abc", "300.1.1.1", "10.0.0.1/33", "example.com").forEach {
            assertEquals(it, listOf(ChangeBlock.INVALID_ADDRESS), plan(ServiceChange("ssh", allowedFrom = listOf(it))).blocks)
        }
    }

    @Test
    fun warningsDescribeTheImpact() {
        assertEquals(
            listOf(ChangeWarning.ENABLES_PLAINTEXT, ChangeWarning.OPEN_TO_ANY_ADDRESS),
            plan(ServiceChange("ftp", disabled = false)).warnings
        )
        assertTrue(ChangeWarning.NEEDS_CERTIFICATE in plan(ServiceChange("api-ssl", disabled = false)).warnings)
        val onlySsh = services.map { if (it.name == "ssh") it else it.copy(disabled = true) }
        assertTrue(ChangeWarning.LAST_REMOTE_MANAGEMENT in plan(ServiceChange("ssh", disabled = true), onlySsh).warnings)
    }

    @Test
    fun routerAddedPrefixStillMatches() {
        val ssh = services.first { it.name == "ssh" }
        assertTrue(ServiceRules.matches(ServiceChange("ssh", allowedFrom = listOf("10.0.0.5")), ssh.copy(allowedFrom = listOf("10.0.0.5/32"))))
        assertTrue(ServiceRules.matches(ServiceChange("ssh", allowedFrom = listOf("192.168.88.7/24")), ssh))
        assertTrue(ServiceRules.matches(ServiceChange("ssh", allowedFrom = listOf("FE80:0:0:0:0:0:0:1")), ssh.copy(allowedFrom = listOf("fe80::1/128"))))
        assertFalse(ServiceRules.matches(ServiceChange("ssh", allowedFrom = listOf("10.0.0.6")), ssh))
    }

    @Test
    fun versionsCompare() {
        fun v(s: String) = RosVersion.parse(s)!!
        assertEquals(v("6.49.23"), v("6.49.23 (long-term)"))
        assertTrue(v("7.15beta4") < v("7.15rc1"))
        assertTrue(v("7.15rc1") < v("7.15"))
        assertTrue(v("6.49.9") < v("6.49.23"))
        assertNull(RosVersion.parse(""))
        assertNull(UpdateInfo("stable", "6.49.23", null, "ERROR").updateAvailable)
        assertEquals(true, UpdateInfo("stable", "7.14", "7.15", null).updateAvailable)
    }

    private fun inventory(free: Long?, packages: List<RouterPackage>, version: String = "6.49.23 (long-term)") = Inventory(
        0, link,
        InventoryParser.system(
            buildMap { put("version", version); put("total-hdd-space", "16777216"); free?.let { put("free-hdd-space", "$it") } }, null
        ),
        services, packages
    )

    @Test
    fun advisorUsesReadingsOnly() {
        val packages = InventoryParser.packages(
            listOf(
                mapOf("name" to "system", "version" to "6.49.23"),
                mapOf("name" to "dude", "version" to "6.49.10"),
                mapOf("name" to "ipv6", "version" to "6.49.23", "disabled" to "true", "scheduled" to "scheduled for enable")
            )
        )
        val found = Advisor.analyze(inventory(500_000, packages))
        assertEquals(FindingLevel.CRITICAL, found.first { it.code == FindingCode.LOW_STORAGE }.level)
        assertEquals("dude", found.single { it.code == FindingCode.PACKAGE_VERSION_MISMATCH }.subject)
        assertEquals("ipv6", found.single { it.code == FindingCode.PACKAGE_CHANGE_PENDING }.subject)
        // لا يُقترح تعطيل خدمة التطبيق
        assertNull(found.single { it.code == FindingCode.PLAINTEXT_SERVICE && it.subject == "api" }.suggested)
        assertTrue(found.any { it.code == FindingCode.PLAINTEXT_SERVICE && it.subject == "telnet" && it.suggested != null })
        // قراءة غائبة = لا توصية
        assertFalse(Advisor.analyze(inventory(null, emptyList())).any { it.code == FindingCode.LOW_STORAGE })
    }

    @Test
    fun featureReadinessRejectsMismatchedOrUnverifiablePackageVersions() {
        val feature = RouterFeatureDependencies.Feature.USER_MANAGER
        val matching = listOf(RouterPackage("user-manager", "7.15.2", false, false, null, null))
        val mismatch = listOf(RouterPackage("user-manager", "7.14.3", false, false, null, null))
        val unknown = listOf(RouterPackage("user-manager", null, false, false, null, null))

        assertEquals(RouterFeatureDependencies.State.READY,
            RouterFeatureDependencies.evaluate(feature, matching, "7.15.2 (stable)").state)
        assertEquals(RouterFeatureDependencies.State.VERSION_MISMATCH,
            RouterFeatureDependencies.evaluate(feature, mismatch, "7.15.2").state)
        assertEquals(RouterFeatureDependencies.State.VERSION_UNKNOWN,
            RouterFeatureDependencies.evaluate(feature, unknown, "7.15.2").state)
        assertEquals(RouterFeatureDependencies.State.VERSION_UNKNOWN,
            RouterFeatureDependencies.evaluate(feature, matching, "unparseable").state)
        assertEquals(RouterFeatureDependencies.State.VERSION_UNKNOWN,
            RouterFeatureDependencies.evaluate(feature, matching, null).state)
    }

    @Test
    fun pendingPackageChangeTakesPrecedenceOverVersionReadiness() {
        val feature = RouterFeatureDependencies.Feature.USER_MANAGER
        val pending = listOf(RouterPackage("user-manager", "7.14.3", false, false, "scheduled for enable", null))
        assertEquals(RouterFeatureDependencies.State.PENDING_REBOOT,
            RouterFeatureDependencies.evaluate(feature, pending, "7.15.2").state)
    }

    @Test
    fun availablePackagesAreNotInstalledOnes() {
        val p = InventoryParser.packages(listOf(mapOf("name" to "container", "available" to "true", "version" to "")))
        assertTrue(p.single().availableOnly)
        assertNull(p.single().version)
    }
    @Test
    fun packageImpactProjectsEnableDisableUninstallAndUnschedule() {
        val disabled = listOf(RouterPackage("ppp", "6.49.23", true, false, null, null))
        val enable = RouterFeatureDependencies.assessChange(
            "ppp", RouterFeatureDependencies.ChangeAction.ENABLE, disabled, "6.49.23"
        )
        assertEquals(RouterFeatureDependencies.State.DISABLED, enable.impacts.single().readiness.state)
        assertEquals(RouterFeatureDependencies.State.PENDING_REBOOT, enable.impacts.single().projectedState)
        assertEquals(RouterFeatureDependencies.State.READY, enable.impacts.single().postRebootState)

        val enabled = listOf(RouterPackage("user-manager", "6.49.23", false, false, null, null))
        val disable = RouterFeatureDependencies.assessChange(
            "user-manager", RouterFeatureDependencies.ChangeAction.DISABLE, enabled, "6.49.23"
        )
        assertEquals(RouterFeatureDependencies.State.PENDING_REBOOT, disable.impacts.single().projectedState)
        assertEquals(RouterFeatureDependencies.State.DISABLED, disable.impacts.single().postRebootState)
        val uninstall = RouterFeatureDependencies.assessChange(
            "user-manager", RouterFeatureDependencies.ChangeAction.UNINSTALL, enabled, "6.49.23"
        )
        assertEquals(RouterFeatureDependencies.State.PENDING_REBOOT, uninstall.impacts.single().projectedState)
        assertEquals(RouterFeatureDependencies.State.MISSING, uninstall.impacts.single().postRebootState)

        val pending = listOf(RouterPackage("user-manager", "6.49.23", false, false, "scheduled for disable", null))
        val unschedule = RouterFeatureDependencies.assessChange(
            "user-manager", RouterFeatureDependencies.ChangeAction.UNSCHEDULE, pending, "6.49.23"
        )
        assertEquals(RouterFeatureDependencies.State.PENDING_REBOOT, unschedule.impacts.single().readiness.state)
        assertEquals(RouterFeatureDependencies.State.READY, unschedule.impacts.single().projectedState)
        assertEquals(RouterFeatureDependencies.State.READY, unschedule.impacts.single().postRebootState)
    }

    @Test
    fun missingInventoryRemainsUnknownForDependentFeature() {
        val assessment = RouterFeatureDependencies.assessChange(
            "user-manager", RouterFeatureDependencies.ChangeAction.DISABLE, null, null
        )
        assertEquals(RouterFeatureDependencies.State.UNKNOWN, assessment.impacts.single().readiness.state)
        assertEquals(1, assessment.uncertain.size)
    }

    @Test
    fun packageNamesAreMatchedCaseInsensitively() {
        val packages = listOf(RouterPackage("USER-MANAGER", "6.49.23", false, false, null, null))
        val assessment = RouterFeatureDependencies.assessChange(
            "user-manager", RouterFeatureDependencies.ChangeAction.UNINSTALL, packages, "6.49.23"
        )
        assertEquals(RouterFeatureDependencies.Feature.USER_MANAGER, assessment.impacts.single().feature)
        assertEquals(RouterFeatureDependencies.State.PENDING_REBOOT, assessment.impacts.single().projectedState)
        assertEquals(RouterFeatureDependencies.State.MISSING, assessment.impacts.single().postRebootState)
    }


}
