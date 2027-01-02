package ps.mgtik.hotspot.data.servicespackages

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import ps.mgtik.hotspot.core.network.RouterApi
import ps.mgtik.hotspot.core.network.RouterCommandRejected
import ps.mgtik.hotspot.core.network.RouterConnectionType
import ps.mgtik.hotspot.core.result.ApiError
import ps.mgtik.hotspot.core.result.AppResult
import ps.mgtik.hotspot.domain.servicespackages.ChangeWarning
import ps.mgtik.hotspot.domain.servicespackages.Section
import ps.mgtik.hotspot.domain.servicespackages.ServiceChange
import ps.mgtik.hotspot.ops.core.OpsEvent
import ps.mgtik.hotspot.ops.core.OpsStatus

/** راوتر وهمي للاختبار فقط: يحاكي الرفض والتجاهل والانقطاع. لا يثبت شيئاً عن سلوك RouterOS الفعلي. */
private class FakeRouter : RouterApi {
    override val kind = RouterConnectionType.API
    override val port = 8728
    val services = listOf("telnet" to "23", "ssh" to "22", "api" to "8728", "winbox" to "8291").map { (n, p) ->
        mutableMapOf(".id" to "*$n", "name" to n, "port" to p, "disabled" to "false")
    }
    val writes = mutableListOf<Map<String, Any?>>()
    var rejectWith: String? = null
    var ignoreWrites = false
    var dropAfterWrite = false
    var offline = false
    var addressKey = "address"
    var routerboardMissing = false
    val packages = mutableListOf(mutableMapOf(".id" to "*pkg1", "name" to "user-manager", "version" to "6.49.23", "disabled" to "false"))
    val packageActions = mutableListOf<Pair<String, String?>>()

    private fun json(m: Map<String, String>) = JsonObject(m.mapValues { JsonPrimitive(it.value) })

    override suspend fun print(path: String, query: Map<String, String>, props: List<String>): List<JsonObject> {
        if (offline) throw java.io.IOException("offline")
        return when (path) {
            "/ip/service" -> services.map(::json)
            "/system/resource" -> listOf(json(mapOf("version" to "6.49.23 (long-term)", "architecture-name" to "mmips")))
            "/system/routerboard" -> if (routerboardMissing) throw RouterCommandRejected("no such command") else listOf(json(mapOf("model" to "RB760iGS")))
            "/system/package" -> packages.map(::json)
            "/system/package/update" -> listOf(json(mapOf("installed-version" to "6.49.23", "latest-version" to "6.49.23", "status" to "System is already up to date")))
            else -> emptyList()
        }
    }

    override suspend fun set(path: String, ref: String, attrs: Map<String, Any?>) {
        rejectWith?.let { throw RouterCommandRejected(it) }
        val wrongKey = attrs.keys.firstOrNull { (it == "address" || it == "available-from") && it != addressKey }
        if (wrongKey != null) throw RouterCommandRejected("unknown parameter")
        writes += attrs
        if (!ignoreWrites) {
            val row = services.first { it[".id"] == ref }
            attrs.forEach { (k, v) -> row[k] = "$v" }
        }
        if (dropAfterWrite) throw java.io.IOException("connection reset")
    }

    override suspend fun action(path: String, action: String, ref: String?) {
        if (path == "/system/package") {
            packageActions += action to ref
            val row = packages.firstOrNull { it[".id"] == ref } ?: throw RouterCommandRejected("missing package id")
            when (action) {
                "enable", "disable", "uninstall" -> row["scheduled"] = "scheduled for $action"
                "unschedule" -> row.remove("scheduled")
            }
        }
    }
    override suspend fun add(path: String, attrs: Map<String, Any?>) = error("unused")
    override suspend fun remove(path: String, ref: String): Boolean = error("unused")
    override fun close() = Unit
}

private class FakeSession(val api: FakeRouter) : RouterSession {
    override val useSsl = false
    override suspend fun <T> run(longRunning: Boolean, block: suspend (RouterApi) -> T): AppResult<T> = try {
        AppResult.Success(block(api))
    } catch (e: RouterCommandRejected) {
        AppResult.Error(ApiError(ApiError.CODE_ROUTER_REJECTED, e.routerMessage))
    } catch (e: java.io.IOException) {
        AppResult.Error(ApiError("ERR_NETWORK_UNAVAILABLE", e.message.orEmpty()))
    }
}

class ServicesPackagesEngineTest {
    private val router = FakeRouter()
    private val events = mutableListOf<OpsEvent>()
    private val engine = ServicesPackagesEngine(record = { events += it }, verifyDelaysMs = listOf(0, 0))
    private val disableTelnet = ServiceChange("telnet", disabled = true)
    private val accepted = ChangeWarning.entries.toSet()

    private fun apply(change: ServiceChange = disableTelnet, confirmed: Set<ChangeWarning> = accepted) =
        runBlocking { engine.applyServiceChange(FakeSession(router), change, confirmed) }

    @Test
    fun successOnlyAfterReadBack() {
        assertTrue(apply() is ChangeResult.Verified)
        assertEquals(OpsStatus.SUCCESS, events.single().status)
    }

    @Test
    fun silentlyIgnoredWriteIsNotSuccess() {
        router.ignoreWrites = true
        assertTrue(apply() is ChangeResult.NotApplied)
        assertEquals(OpsStatus.FAILED, events.single().status)
    }

    @Test
    fun rejectionIsReportedWithRouterText() {
        router.rejectWith = "failure: not allowed"
        assertEquals(ChangeResult.Rejected("failure: not allowed"), apply())
    }

    @Test
    fun dropAfterWriteIsResolvedByReadingBack() {
        router.dropAfterWrite = true
        assertTrue(apply() is ChangeResult.Verified)
    }

    @Test
    fun unreachableAfterWriteIsUnknown() {
        val session = object : RouterSession {
            override val useSsl = false
            var calls = 0
            override suspend fun <T> run(longRunning: Boolean, block: suspend (RouterApi) -> T): AppResult<T> {
                if (++calls > 1) return AppResult.Error(ApiError("ERR_TIMEOUT", "timeout"))
                return FakeSession(router).run(longRunning, block)
            }
        }
        val result = runBlocking { engine.applyServiceChange(session, disableTelnet, accepted) }
        assertTrue(result is ChangeResult.Unknown)
    }

    @Test
    fun nothingIsSentWhenOfflineBlockedOrUnconfirmed() {
        assertTrue(apply(confirmed = emptySet()) is ChangeResult.NeedsReconfirm)
        assertTrue(apply(ServiceChange("api", disabled = true)) is ChangeResult.Blocked)
        router.offline = true
        assertTrue(apply() is ChangeResult.Failed)
        assertTrue(router.writes.isEmpty())
    }

    @Test
    fun fallsBackToTheOtherAllowedListName() {
        router.addressKey = "available-from"
        val result = apply(ServiceChange("ssh", allowedFrom = listOf("192.168.88.0/24")))
        assertTrue(result.toString(), result is ChangeResult.Verified)
    }

    @Test
    fun inventoryKeepsOtherSectionsWhenOneIsRejected() {
        router.routerboardMissing = true
        val inv = (runBlocking { engine.readInventory(FakeSession(router)) } as AppResult.Success).data
        assertEquals(setOf(Section.ROUTERBOARD), inv.errors.keys)
        assertEquals("mmips", inv.system?.architecture)
        assertEquals("api", inv.link.serviceName)
        assertEquals(4, inv.services?.size)
    }

    @Test
    fun packageDisableUsesRouterIdAndConfirmsScheduledState() {
        val result = runBlocking { engine.managePackage(FakeSession(router), "user-manager", PackageAction.DISABLE) }
        assertTrue(result is AppResult.Success)
        assertEquals(listOf("disable" to "*pkg1"), router.packageActions)
        assertEquals("scheduled for disable", (result as AppResult.Success).data.single().scheduled)
    }

    @Test
    fun availablePackageCannotBeEnabledAsIfAlreadyInstalled() {
        router.packages.clear()
        router.packages += mutableMapOf(".id" to "*pkg2", "name" to "wifi-qcom", "version" to "", "available" to "true")
        val result = runBlocking { engine.managePackage(FakeSession(router), "wifi-qcom", PackageAction.ENABLE) }
        assertTrue(result is AppResult.Error)
        assertTrue(router.packageActions.isEmpty())
    }

    @Test
    fun pendingPackageCannotReceiveASecondLifecycleAction() {
        router.packages.single()["scheduled"] = "scheduled for disable"
        val result = runBlocking { engine.managePackage(FakeSession(router), "user-manager", PackageAction.ENABLE) }
        assertTrue(result is AppResult.Error)
        assertTrue(router.packageActions.isEmpty())
    }
    @Test
    fun updateCheckReadsRouterAnswer() {
        val info = (runBlocking { engine.checkUpdates(FakeSession(router)) } as AppResult.Success).data
        assertEquals(false, info.updateAvailable)
        assertEquals(OpsStatus.SUCCESS, events.single().status)
    }
}
