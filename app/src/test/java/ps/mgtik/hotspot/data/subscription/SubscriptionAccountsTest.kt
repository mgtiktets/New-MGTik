package ps.mgtik.hotspot.data.subscription

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import ps.mgtik.hotspot.core.network.RouterApi
import ps.mgtik.hotspot.core.network.RouterConfig
import ps.mgtik.hotspot.core.network.RouterConnectionManager
import ps.mgtik.hotspot.core.network.RouterConnectionType
import ps.mgtik.hotspot.core.network.RouterOsRestClient
import ps.mgtik.hotspot.core.result.AppResult
import ps.mgtik.hotspot.data.broadband.LinkedRoute
import ps.mgtik.hotspot.data.broadband.Op
import ps.mgtik.hotspot.data.broadband.linkedRoute
import ps.mgtik.hotspot.data.userman.UserManSource
import ps.mgtik.hotspot.domain.broadband.SubscriptionTag
import ps.mgtik.hotspot.domain.model.AccountSource
import ps.mgtik.hotspot.domain.model.Subscription
import ps.mgtik.hotspot.domain.model.SubscriptionOp
import ps.mgtik.hotspot.domain.model.SubscriptionStatus
import ps.mgtik.hotspot.domain.repository.ISettingsRepository
import ps.mgtik.hotspot.domain.subscription.AccountRules
import ps.mgtik.hotspot.domain.subscription.SubscriberDirectory
import java.lang.reflect.Proxy
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

private class FakeRouter : RouterApi {
    val tables = mutableMapOf<String, MutableList<MutableMap<String, String>>>()
    val actions = mutableListOf<String>()
    private var next = 0
    override val kind: RouterConnectionType get() = RouterConnectionType.values().first()
    override val port = 8728
    fun table(path: String) = tables.getOrPut(path) { mutableListOf() }
    fun put(path: String, vararg pairs: Pair<String, String>) = table(path).add(mutableMapOf(".id" to "*${++next}", *pairs))
    fun only(path: String) = table(path).single()
    override suspend fun print(path: String, query: Map<String, String>, props: List<String>): List<JsonObject> =
        table(path).filter { row -> query.all { row[it.key] == it.value } }.map { row -> JsonObject(row.mapValues { JsonPrimitive(it.value) }) }
    override suspend fun add(path: String, attrs: Map<String, Any?>) {
        put(path, *attrs.map { it.key to it.value.toString() }.toTypedArray())
    }
    override suspend fun set(path: String, ref: String, attrs: Map<String, Any?>) {
        table(path).first { it[".id"] == ref }.putAll(attrs.mapValues { it.value.toString() })
    }
    override suspend fun remove(path: String, ref: String): Boolean = table(path).removeAll { it[".id"] == ref }
    override suspend fun action(path: String, action: String, ref: String?) { actions += "$path $action $ref" }
    override fun close() = Unit
}

class SubscriptionAccountsTest {
    private val config = RouterConfig(host = "10.0.0.1", port = 8728, username = "a", password = "b")
    private val router = FakeRouter()
    private val manager = RouterConnectionManager(RouterOsRestClient()).also { it.apiOverride = router }
    private val settings = Proxy.newProxyInstance(ISettingsRepository::class.java.classLoader, arrayOf(ISettingsRepository::class.java)) { _, _, _ -> null }
        as ISettingsRepository
    private val executor = SubscriptionRouterExecutor(UserManSource(manager, settings), manager)

    private fun sub(source: AccountSource, routerUserId: String = "", linked: Boolean = false) = Subscription(
        id = "s1", customerUsername = "ali", routerPassword = "pass1", routerProfileName = "p10", source = source,
        status = SubscriptionStatus.ACTIVE, periodNumber = 1, expiresAt = "2027-01-31T10:00:00Z",
        routerUserId = routerUserId, linkedExisting = linked
    )

    private fun apply(s: Subscription, op: SubscriptionOp): ExecutionOutcome =
        (runBlocking { executor.apply(config, s, op) } as AppResult.Success).data

    private val secret = "/ppp/secret"
    private val hsUser = "/ip/hotspot/user"

    @Test fun ppp_activation_creates_a_tagged_pppoe_secret() {
        val out = apply(sub(AccountSource.PPP), SubscriptionOp.ACTIVATE)
        assertTrue(out is ExecutionOutcome.Applied)
        val row = router.only(secret)
        assertEquals("pppoe", row["service"]); assertEquals("p10", row["profile"]); assertEquals("pass1", row["password"])
        assertEquals(AccountRules.tagId("s1"), SubscriptionTag.parse(row.getValue("comment"))?.id)
    }

    @Test fun another_persons_account_is_never_taken_over_or_disabled() {
        router.put(secret, "name" to "ali", "password" to "other", "service" to "pppoe", "profile" to "old")
        assertTrue(apply(sub(AccountSource.PPP), SubscriptionOp.ACTIVATE) is ExecutionOutcome.Rejected)
        apply(sub(AccountSource.PPP), SubscriptionOp.CANCEL)
        val row = router.only(secret)
        assertEquals("old", row["profile"]); assertEquals(null, row["disabled"])
    }

    @Test fun linking_an_existing_secret_keeps_its_password_and_operator_comment() {
        router.put(secret, "name" to "ali", "password" to "keep", "service" to "pppoe", "comment" to "shop 3")
        assertTrue(apply(sub(AccountSource.PPP, linked = true), SubscriptionOp.ACTIVATE) is ExecutionOutcome.Applied)
        val row = router.only(secret)
        assertEquals("keep", row["password"]); assertTrue(row.getValue("comment").startsWith("shop 3 {mgtik "))
    }

    @Test fun suspending_disables_and_disconnects_only_this_account() {
        apply(sub(AccountSource.PPP), SubscriptionOp.ACTIVATE)
        router.put("/ppp/active", "name" to "ali"); router.put("/ppp/active", "name" to "sara")
        val out = apply(sub(AccountSource.PPP), SubscriptionOp.SUSPEND) as ExecutionOutcome.Applied
        assertEquals("yes", router.only(secret)["disabled"]); assertEquals(0, out.observed.activeSessions)
        assertEquals("sara", router.only("/ppp/active")["name"])
        assertEquals(true, SubscriptionTag.parse(router.only(secret).getValue("comment"))?.hold)
    }

    @Test fun hotspot_renewal_enables_and_resets_counters() {
        apply(sub(AccountSource.HOTSPOT), SubscriptionOp.ACTIVATE)
        val id = router.only(hsUser).getValue(".id")
        router.only(hsUser)["disabled"] = "true"
        apply(sub(AccountSource.HOTSPOT, routerUserId = id), SubscriptionOp.RENEW)
        assertEquals("no", router.only(hsUser)["disabled"])
        assertEquals(listOf("/ip/hotspot/user reset-counters $id"), router.actions)
    }

    @Test fun tag_end_day_never_cuts_before_the_expiry_time() {
        val zone = ZoneId.of("UTC")
        assertEquals(LocalDate.parse("2027-02-01").toEpochDay(), AccountRules.tagEndDay("2027-01-31T10:00:00Z", zone))
        assertEquals(LocalDate.parse("2027-01-31").toEpochDay(), AccountRules.tagEndDay("2027-01-31T00:00:00Z", zone))
    }

    @Test fun one_person_appears_once_and_unlinked_accounts_are_listed() {
        val a = sub(AccountSource.PPP).copy(customerPhone = "0599", totalInvoicedMinor = 100, createdAt = "1")
        val b = a.copy(id = "s2", source = AccountSource.HOTSPOT, totalInvoicedMinor = 50, createdAt = "2")
        val people = SubscriberDirectory.group(listOf(a, b), Instant.parse("2027-01-30T00:00:00Z")) { it }
        assertEquals(1, people.size); assertEquals(150L, people.single().debtMinor); assertTrue(people.single().endingSoon)
        val free = SubscriberDirectory.unlinked(listOf(ps.mgtik.hotspot.domain.subscription.PppAccount("ali", "", false),
            ps.mgtik.hotspot.domain.subscription.PppAccount("noor", "", false)), listOf(a))
        assertEquals(listOf("noor"), free.map { it.name })
    }

    @Test fun broadband_never_renews_a_linked_account_outside_the_engine() {
        val s = sub(AccountSource.PPP)
        assertEquals(LinkedRoute.Renew, linkedRoute(Op.Renew("ali", 30), s))
        assertTrue(linkedRoute(Op.Dates("ali", 1, 2), s) is LinkedRoute.Refused)
        assertTrue(linkedRoute(Op.Delete("ali"), s) is LinkedRoute.Refused)
        assertEquals(LinkedRoute.Router, linkedRoute(Op.Disconnect("ali"), s))
    }

    @Test fun observing_a_foreign_account_never_adopts_its_router_id() {
        router.put(secret, "name" to "ali", "service" to "pppoe")
        val seen = (runBlocking { executor.observeOnly(config, sub(AccountSource.PPP)) } as AppResult.Success).data
        assertEquals("", seen.routerUserId); assertEquals(false, seen.userExists)
    }

    @Test fun auto_renewing_ppp_has_no_router_cut_off_date() {
        apply(sub(AccountSource.PPP).copy(autoRenewal = true), SubscriptionOp.ACTIVATE)
        assertEquals(null, SubscriptionTag.parse(router.only(secret).getValue("comment"))?.end)
    }
}
