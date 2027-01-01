package ps.mgtik.hotspot.data.hotspot

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import ps.mgtik.hotspot.core.network.RouterApi
import ps.mgtik.hotspot.core.network.RouterCommandRejected
import ps.mgtik.hotspot.core.network.RouterConfig
import ps.mgtik.hotspot.core.network.RouterConnectionManager
import ps.mgtik.hotspot.core.network.RouterConnectionType
import ps.mgtik.hotspot.core.network.RouterOsRestClient
import ps.mgtik.hotspot.core.result.AppResult
import ps.mgtik.hotspot.ui.viewmodel.HotspotProfileForm
import ps.mgtik.hotspot.ui.viewmodel.HotspotUserForm

/** راوتر وهمي يسجّل كل كتابة؛ [rejectIds] = معرّفات يرفض الراوتر تعديلها. */
private class RecordingApi(val rejectIds: Set<String> = emptySet(), val rejectNames: Set<String> = emptySet()) : RouterApi {
    override val kind = RouterConnectionType.API
    override val port = 8728
    val users = mutableListOf<MutableMap<String, String>>()
    val sets = mutableListOf<Triple<String, String, Map<String, Any?>>>()
    val actions = mutableListOf<Triple<String, String, String?>>()
    val adds = mutableListOf<Pair<String, Map<String, Any?>>>()
    val removes = mutableListOf<Pair<String, String>>()

    fun user(id: String, name: String, profile: String, disabled: Boolean) {
        users += mutableMapOf(".id" to id, "name" to name, "profile" to profile, "disabled" to disabled.toString())
    }

    override suspend fun print(path: String, query: Map<String, String>, props: List<String>): List<JsonObject> =
        if (path == "/ip/hotspot/user") users.map { r -> JsonObject(r.mapValues { JsonPrimitive(it.value) }) } else emptyList()

    override suspend fun add(path: String, attrs: Map<String, Any?>) {
        if (attrs["name"] in rejectNames) throw RouterCommandRejected("failure: already have such user")
        adds += path to attrs
    }
    override suspend fun set(path: String, ref: String, attrs: Map<String, Any?>) {
        if (ref in rejectIds) throw RouterCommandRejected("rejected $ref")
        sets += Triple(path, ref, attrs)
    }
    override suspend fun remove(path: String, ref: String): Boolean { removes += path to ref; return true }
    override suspend fun action(path: String, action: String, ref: String?) { actions += Triple(path, action, ref) }
    override fun close() = Unit
}

class HotspotSourceTest {
    private val cfg = RouterConfig(host = "10.0.0.1", port = 8728, username = "a", password = "b")

    private fun source(api: RouterApi) =
        HotspotSource(RouterConnectionManager(RouterOsRestClient()).also { it.apiOverride = api }, HotspotArchiver(FakeArchiveDao()))

    @Test fun reset_counters_uses_the_reset_counters_command_on_the_user() {
        val api = RecordingApi()
        val r = runBlocking { source(api).resetUserCounters(cfg, "*7") }
        assertTrue(r is AppResult.Success)
        assertEquals(listOf(Triple("/ip/hotspot/user", "reset-counters", "*7" as String?)), api.actions)
    }

    @Test fun disabling_a_profile_disables_only_its_enabled_users() {
        val api = RecordingApi().apply {
            user("*1", "a", "gold", false); user("*2", "b", "gold", true)
            user("*3", "c", "silver", false); user("*4", "d", "gold", false)
        }
        val r = (runBlocking { source(api).setProfileUsersDisabled(cfg, "gold", true) } as AppResult.Success).data
        assertEquals(HotspotBulkResult(changed = 2, unchanged = 1, failed = 0, firstError = null), r)
        assertEquals(listOf("*1", "*4"), api.sets.map { it.second })
        assertTrue(api.sets.all { it.third == mapOf("disabled" to "yes") && it.first == "/ip/hotspot/user" })
        assertTrue("لا حذف ولا تعديل لـ Profile", api.removes.isEmpty() && api.adds.isEmpty())
    }

    @Test fun enabling_a_profile_touches_only_disabled_users_of_that_profile() {
        val api = RecordingApi().apply { user("*1", "a", "gold", true); user("*2", "b", "silver", true); user("*3", "c", "gold", false) }
        val r = (runBlocking { source(api).setProfileUsersDisabled(cfg, "gold", false) } as AppResult.Success).data
        assertEquals(1, r.changed); assertEquals(1, r.unchanged)
        assertEquals(listOf("*1"), api.sets.map { it.second }); assertEquals(mapOf("disabled" to "no"), api.sets.single().third)
    }

    @Test fun one_rejected_user_does_not_stop_the_rest() {
        val api = RecordingApi(rejectIds = setOf("*1")).apply { user("*1", "a", "gold", false); user("*2", "b", "gold", false) }
        val r = (runBlocking { source(api).setProfileUsersDisabled(cfg, "gold", true) } as AppResult.Success).data
        assertEquals(1, r.changed); assertEquals(1, r.failed); assertEquals("rejected *1", r.firstError)
        assertEquals(listOf("*2"), api.sets.map { it.second })
    }

    @Test fun profile_with_no_users_changes_nothing() {
        val api = RecordingApi().apply { user("*1", "a", "silver", false) }
        val r = (runBlocking { source(api).setProfileUsersDisabled(cfg, "gold", true) } as AppResult.Success).data
        assertEquals(HotspotBulkResult(0, 0, 0, null), r)
        assertTrue(api.sets.isEmpty())
    }

    @Test fun add_user_drops_blank_values_but_update_keeps_them_to_clear_fields() {
        val api = RecordingApi()
        val form = HotspotUserForm(name = "u1", password = "p", profile = "gold", comment = "")
        runBlocking {
            source(api).addUser(cfg, form.toAttrs(includeName = true))
            source(api).updateUser(cfg, "*1", form.toAttrs(includeName = false))
        }
        assertEquals(mapOf("name" to "u1", "password" to "p", "profile" to "gold"), api.adds.single().second)
        val upd = api.sets.single().third
        assertEquals("", upd["comment"]); assertEquals("", upd["email"]); assertTrue("name" !in upd)
    }

    @Test fun user_form_sends_the_new_fields_and_never_clears_the_server() {
        val a = HotspotUserForm(
            name = "u", limitBytesIn = "100", limitBytesOut = "200", address = "10.0.0.5", server = "hs1"
        ).toAttrs(includeName = true)
        assertEquals("100", a["limit-bytes-in"]); assertEquals("200", a["limit-bytes-out"])
        assertEquals("10.0.0.5", a["address"]); assertEquals("hs1", a["server"])
        assertTrue("server" !in HotspotUserForm(name = "u").toAttrs(includeName = true))
    }

    @Test fun profile_form_trims_and_omits_name_on_edit() {
        val f = HotspotProfileForm(name = " p ", rateLimit = " 2M/5M ", onLogin = ":log info x")
        assertEquals("p", f.toAttrs(includeName = true)["name"])
        val e = f.toAttrs(includeName = false)
        assertTrue("name" !in e); assertEquals("2M/5M", e["rate-limit"]); assertEquals(":log info x", e["on-login"])
    }

    private val attrs = HotspotGenAttrs(profile = "gold", comment = "batch", server = "hs1", limitUptime = "1d", limitBytesTotal = 1024L)

    @Test fun generated_batch_skips_existing_names_without_replacing_and_reports_them() {
        val api = RecordingApi().apply { user("*1", "U002", "gold", false) }
        val progress = mutableListOf<Int>()
        val out = (runBlocking { source(api).addGenerated(cfg, listOf("u001" to "p1", "u002" to "p2", "u003" to "p3"), attrs) { d, _ -> progress += d } } as AppResult.Success).data
        assertEquals(listOf("u001", "u003"), out.added)
        assertEquals(listOf("u002"), out.failures.map { it.username })
        assertTrue(!out.complete)
        assertEquals(listOf(1, 2, 3), progress)
        assertTrue("لا استبدال ولا حذف", api.removes.isEmpty() && api.sets.isEmpty())
    }

    @Test fun generated_batch_stops_safely_when_cancelled_and_keeps_the_rest_resumable() {
        val api = RecordingApi()
        var seen = 0
        val out = (runBlocking {
            source(api).addGenerated(cfg, listOf("u001" to "a", "u002" to "b", "u003" to "c"), attrs, shouldStop = { seen >= 1 }) { d, _ -> seen = d }
        } as AppResult.Success).data
        assertEquals(listOf("u001"), out.added)
        assertEquals(listOf("u002", "u003"), out.notAttempted)
        assertEquals(ADD_CANCELLED, out.abortReason)
        assertTrue("لا إضافة بعد الإيقاف", api.adds.size == 1)
    }

    @Test fun generated_batch_sends_only_hotspot_user_attributes() {
        val api = RecordingApi()
        runBlocking { source(api).addGenerated(cfg, listOf("u001" to "p1"), attrs) { _, _ -> } }
        val (path, sent) = api.adds.single()
        assertEquals("/ip/hotspot/user", path)
        assertEquals(mapOf("name" to "u001", "password" to "p1", "profile" to "gold", "comment" to "batch", "server" to "hs1", "limit-uptime" to "1d", "limit-bytes-total" to "1024"), sent)
    }

    @Test fun generated_batch_omits_blank_optional_attributes() {
        val api = RecordingApi()
        runBlocking { source(api).addGenerated(cfg, listOf("u001" to "p1"), HotspotGenAttrs("gold", "", "", "", null)) { _, _ -> } }
        assertEquals(setOf("name", "password", "profile"), api.adds.single().second.keys)
    }

    @Test fun generated_batch_with_router_rejection_is_partial_with_reason() {
        val api = RecordingApi(rejectNames = setOf("u002"))
        val out = (runBlocking { source(api).addGenerated(cfg, listOf("u001" to "a", "u002" to "b", "u003" to "c"), attrs) { _, _ -> } } as AppResult.Success).data
        assertEquals(listOf("u001", "u003"), out.added)
        assertEquals("u002", out.failures.single().username)
        assertTrue(out.failures.single().reason.contains("already have such user"))
        assertTrue(!out.complete)
    }

    @Test fun bulk_disable_reports_rejected_items_by_name_and_continues() {
        val api = RecordingApi(rejectIds = setOf("*2"))
        val targets = listOf(HotspotBulkTarget("*1", "a"), HotspotBulkTarget("*2", "b"), HotspotBulkTarget("*3", "c"))
        val r = (runBlocking { source(api).bulkSetDisabled(cfg, targets, true) { _, _ -> } } as AppResult.Success).data
        assertEquals(2, r.done); assertEquals(listOf("b"), r.failures.map { it.username }); assertTrue(!r.complete)
        assertEquals(listOf("*1", "*3"), api.sets.map { it.second })
    }

    @Test fun bulk_profile_change_sets_only_the_profile_property() {
        val api = RecordingApi()
        runBlocking { source(api).bulkSetProfile(cfg, listOf(HotspotBulkTarget("*1", "a")), "silver") { _, _ -> } }
        assertEquals(Triple("/ip/hotspot/user", "*1", mapOf<String, Any?>("profile" to "silver")), api.sets.single())
    }

    @Test fun bulk_disconnect_touches_only_hotspot_active_sessions() {
        val api = RecordingApi()
        val r = (runBlocking { source(api).bulkDisconnect(cfg, listOf(HotspotBulkTarget("*A", "a"), HotspotBulkTarget("*B", "b"))) { _, _ -> } } as AppResult.Success).data
        assertTrue(r.complete); assertEquals(2, r.done)
        assertEquals(listOf("/ip/hotspot/active" to "*A", "/ip/hotspot/active" to "*B"), api.removes)
    }
}
