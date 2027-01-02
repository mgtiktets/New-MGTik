package ps.mgtik.hotspot.data.cleanup

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import ps.mgtik.hotspot.core.network.RouterApi
import ps.mgtik.hotspot.core.network.RouterCommandRejected
import ps.mgtik.hotspot.core.network.RouterConnectionType
import ps.mgtik.hotspot.data.userman.CleanupDatasetBuilder
import ps.mgtik.hotspot.data.userman.UmPeriod
import ps.mgtik.hotspot.data.userman.UmPeriodInfo
import ps.mgtik.hotspot.data.userman.UmSession
import ps.mgtik.hotspot.data.userman.UmUnits
import ps.mgtik.hotspot.data.userman.UmUsageOverview
import ps.mgtik.hotspot.data.userman.UmUser
import ps.mgtik.hotspot.data.userman.UmSessionsRead
import ps.mgtik.hotspot.data.userman.UserManV6Dialect
import ps.mgtik.hotspot.data.userman.UmV6AssignmentSource
import ps.mgtik.hotspot.domain.cleanup.RouterLogRow
import ps.mgtik.hotspot.domain.cleanup.SubscriptionEvidence
import ps.mgtik.hotspot.domain.cleanup.UnattendedPolicy
import ps.mgtik.hotspot.domain.umengine.ProfileState
import ps.mgtik.hotspot.domain.cleanup.BatchResult
import ps.mgtik.hotspot.domain.cleanup.CleanupBackend
import ps.mgtik.hotspot.domain.cleanup.CleanupField
import ps.mgtik.hotspot.domain.cleanup.CleanupGuard
import ps.mgtik.hotspot.domain.cleanup.CleanupItem
import ps.mgtik.hotspot.domain.cleanup.CleanupPreview
import ps.mgtik.hotspot.domain.cleanup.CleanupProtection
import ps.mgtik.hotspot.domain.cleanup.CleanupRunner
import ps.mgtik.hotspot.domain.cleanup.CleanupTarget
import ps.mgtik.hotspot.domain.cleanup.CleanupValue
import ps.mgtik.hotspot.domain.cleanup.ItemOutcome
import ps.mgtik.hotspot.domain.cleanup.OutcomeKind
import ps.mgtik.hotspot.domain.cleanup.ProtectReason
import ps.mgtik.hotspot.domain.cleanup.StopReason

private const val USERS = "/tool/user-manager/user"
private const val SESSIONS = "/tool/user-manager/session"
private const val ASSIGNMENTS = "/tool/user-manager/user-profile"

/** راوتر v6 وهمي يحتفظ بحالة حقيقية: remove يحذف الصف فعلاً، ويمكن جعله يتجاهل/يرفض/ينقطع. */
private class FakeV6Api : RouterApi {
    enum class RemoveMode { NORMAL, IGNORE, REJECT }

    override val kind = RouterConnectionType.API
    override val port = 8728
    val tables = mutableMapOf<String, MutableList<MutableMap<String, String>>>()
    var removeMode = RemoveMode.NORMAL
    var dropAfterRemoves: Int? = null
    private var removes = 0

    fun table(path: String) = tables.getOrPut(path) { mutableListOf() }

    override suspend fun print(path: String, query: Map<String, String>, props: List<String>): List<JsonObject> =
        table(path).filter { row -> query.all { (k, v) -> row[k] == v } }
            .map { row -> JsonObject(row.mapValues { JsonPrimitive(it.value) }) }

    override suspend fun add(path: String, attrs: Map<String, Any?>) { table(path) += attrs.mapValues { it.value.toString() }.toMutableMap() }
    override suspend fun set(path: String, ref: String, attrs: Map<String, Any?>) = Unit
    override suspend fun remove(path: String, ref: String): Boolean {
        removes++
        dropAfterRemoves?.let { if (removes > it) throw java.io.IOException("link down") }
        when (removeMode) {
            RemoveMode.REJECT -> throw RouterCommandRejected("no such command")
            RemoveMode.IGNORE -> return true
            RemoveMode.NORMAL -> return table(path).removeAll { it[".id"] == ref }
        }
    }
    override suspend fun action(path: String, action: String, ref: String?) = Unit
    override suspend fun command(path: String, attrs: Map<String, Any?>) = Unit
    /**
     * RouterOS v6 على الراوتر الفعلي يرفض /console/inspect ولا يعلن قائمة user-profile.
     * لا نزوّر schema غير موجودة كي نسمح بالحذف؛ المصدر غير قابل للتحقق ويجب أن تبقى الحسابات محمية.
     */
    override suspend fun raw(path: String, attrs: Map<String, String>, query: Map<String, String>): List<JsonObject> {
        throw RouterCommandRejected("console/inspect is not supported by this RouterOS v6 router")
    }
    override fun close() = Unit
}

class CleanupDataTest {
    private val d = UserManV6Dialect("admin")
    private val now = UmUnits.parseRouterDateTime("2026-11-26 12:00:00")!!

    private fun session(id: String, user: String, active: Boolean, from: String, till: String?, up: Long = 100, down: Long = 200, uptime: String = "1h") =
        d.parseSession(
            JsonObject(
                buildMap {
                    put(".id", JsonPrimitive(id)); put("user", JsonPrimitive(user))
                    put("active", JsonPrimitive(if (active) "true" else "false"))
                    put("status", JsonPrimitive(if (active) "start" else "stop"))
                    put("from-time", JsonPrimitive(from)); till?.let { put("till-time", JsonPrimitive(it)) }
                    put("upload", JsonPrimitive("$up")); put("download", JsonPrimitive("$down")); put("uptime", JsonPrimitive(uptime))
                }
            )
        )

    private fun overview(users: List<UmUser>, sessions: List<UmSession>) = UmUsageOverview(
        users, emptyMap(), sessions,
        users.associate { it.name.lowercase() to UmPeriodInfo(if (it.packageName != null) UmPeriod.RUNNING else UmPeriod.NONE, it.packageName) },
        now
    )

    // ───────────── بنّاء العناصر ─────────────

    @Test fun usersDataset_derivesOnlyWhatWasRead() {
        val users = listOf(
            UmUser("*1", "old", false, null, "c1", null),
            UmUser("*2", "fresh", false, null, null, null),
            UmUser("*3", "busy", false, "gold", null, null),
            UmUser("", "noid", false, null, null, null)
        )
        val sessions = listOf(
            session("*s1", "old", false, "2026-11-10 08:00:00", "2026-11-20 12:00:00", up = 1000, down = 2000),
            session("*s2", "busy", true, "2026-11-26 11:00:00", null)
        )
        val ds = CleanupDatasetBuilder.users(
            overview(users, sessions), CleanupProtection(), 5L,
            mapOf("old" to SubscriptionEvidence.ENDED, "fresh" to SubscriptionEvidence.NONE)
        )
        assertEquals(1, ds.skippedWithoutId)
        val old = ds.items.single { it.key == "old" }
        assertEquals(3000L, old.num(CleanupField.USER_TOTAL_BYTES))
        assertEquals(1L, old.num(CleanupField.USER_SESSION_COUNT))
        assertEquals(6 * 86_400L, old.num(CleanupField.USER_LAST_SEEN_AGE)) // 20 نوفمبر 12:00 → 26 نوفمبر 12:00
        assertEquals("EXPIRED", old.state(CleanupField.USER_STATE))
        assertNull(old.protectedReason)
        val fresh = ds.items.single { it.key == "fresh" }
        assertEquals("UNUSED", fresh.state(CleanupField.USER_STATE))
        assertNull(fresh.values[CleanupField.USER_LAST_SEEN]) // لا جلسات: غير معروف، لا صفر
        assertEquals(0L, fresh.num(CleanupField.USER_SESSION_COUNT))
        assertEquals(ProtectReason.LIVE_SESSION, ds.items.single { it.key == "busy" }.protectedReason)
    }

    @Test fun usersDataset_customProtection() {
        val users = listOf(UmUser("*1", "VIP1", false, "gold", null, null), UmUser("*2", "x", false, "staff", null, null))
        val ds = CleanupDatasetBuilder.users(overview(users, emptyList()), CleanupProtection.parse("vip1", "Staff"), 0L)
        assertEquals(ProtectReason.PROTECTED_USERNAME, ds.items[0].protectedReason)
        assertEquals(ProtectReason.PROTECTED_PROFILE, ds.items[1].protectedReason)
    }

    @Test fun sessionsDataset_agesAndLiveProtection() {
        val read = UmSessionsRead(
            listOf(
                session("*a", "u1", false, "2026-08-01 10:00:00", "2026-08-01 11:00:00"),
                session("*b", "u1", true, "2026-11-26 10:00:00", null),
                session("", "u1", false, "2026-01-01 10:00:00", "2026-01-01 11:00:00")
            ),
            now
        )
        val ds = CleanupDatasetBuilder.sessions(read, CleanupProtection(), 0L)
        assertEquals(1, ds.skippedWithoutId)
        val a = ds.items.single { it.key == "*a" }
        assertEquals("ENDED", a.state(CleanupField.SESSION_STATE))
        assertEquals(now - UmUnits.parseRouterDateTime("2026-08-01 11:00:00")!!, a.num(CleanupField.SESSION_ENDED_AGE))
        assertEquals(300L, a.num(CleanupField.SESSION_BYTES))
        assertEquals(ProtectReason.LIVE_SESSION, ds.items.single { it.key == "*b" }.protectedReason)
    }

    // ───────────── حذف المستخدمين (v6) ─────────────

    @org.junit.Before fun resetAssignmentSource() = UmV6AssignmentSource.invalidate()

    private fun usersApi(): FakeV6Api = FakeV6Api().also { api ->
        listOf("old", "gone", "busy").forEach {
            api.table(ASSIGNMENTS) += mutableMapOf(".id" to "*u-$it", "user" to it, "profile" to "gold", "state" to "used")
        }
        api.table(USERS) += mutableMapOf(".id" to "*1", "username" to "old", "disabled" to "false")
        api.table(USERS) += mutableMapOf(".id" to "*2", "username" to "gone", "disabled" to "false")
        api.table(USERS) += mutableMapOf(".id" to "*3", "username" to "busy", "disabled" to "false")
        api.table(SESSIONS) += mutableMapOf(".id" to "*s1", "user" to "old", "active" to "false", "status" to "stop")
        api.table(SESSIONS) += mutableMapOf(".id" to "*s3", "user" to "busy", "active" to "true", "status" to "start")
    }

    private fun userItems(): List<CleanupItem> {
        val users = listOf(UmUser("*1", "old", false, null, null, null), UmUser("*2", "gone", false, null, null, null), UmUser("*3", "busy", false, null, null, null))
        return CleanupDatasetBuilder.users(overview(users, emptyList()), CleanupProtection(), 0L, users.associate { it.name to SubscriptionEvidence.ENDED }).items
    }

    @Test fun v6AssignmentSource_isUnavailableWhenRouterRejectsConsoleInspect() = runBlocking {
        val api = usersApi()
        val bulk = UmV6AssignmentSource.readAll(api, "/tool/user-manager", USERS, listOf("old", "gone", "busy"))
        assertNull(bulk) // لا user-profile موثّق على هذا الراوتر؛ لا نخمن المسار
    }

    @Test fun deleteUsers_v6WithoutAssignmentInventoryProtectsAccountsAndSkipsLive() = runBlocking {
        val api = usersApi()
        val out = LinkedHashMap<String, ItemOutcome>()
        val lost = UmCleanupOps.deleteUsers(api, d, userItems(), out)
        assertFalse(lost)
        assertEquals(OutcomeKind.SKIPPED_PROTECTED, out["old"]!!.kind)
        assertEquals(OutcomeKind.SKIPPED_PROTECTED, out["gone"]!!.kind)
        assertEquals(OutcomeKind.SKIPPED_LIVE, out["busy"]!!.kind)
        assertEquals(listOf("old", "gone", "busy"), api.table(USERS).map { it["username"] })
        assertEquals(2, api.table(SESSIONS).size) // حذف الحساب لا يلمس صفوف الجلسات من جهة التطبيق
    }

    @Test fun deleteUsers_rowChangedSincePreview_isSkipped() = runBlocking {
        val api = usersApi()
        api.table(USERS)[0]["actual-profile"] = "gold" // مُنح باقة بعد المعاينة
        val out = LinkedHashMap<String, ItemOutcome>()
        UmCleanupOps.deleteUsers(api, d, userItems().filter { it.key == "old" }, out)
        assertEquals(OutcomeKind.SKIPPED_CHANGED, out["old"]!!.kind)
        assertEquals(3, api.table(USERS).size)
    }

    @Test fun deleteUsers_missingOnRouter_isAlreadyGone_notSuccess() = runBlocking {
        val api = usersApi()
        api.table(USERS).removeAll { it["username"] == "old" }
        val out = LinkedHashMap<String, ItemOutcome>()
        UmCleanupOps.deleteUsers(api, d, userItems().filter { it.key == "old" }, out)
        assertEquals(OutcomeKind.ALREADY_GONE, out["old"]!!.kind)
    }

    @Test fun deleteUsers_v6WithoutAssignmentInventoryNeverSendsRemove() = runBlocking {
        val api = usersApi().also { it.removeMode = FakeV6Api.RemoveMode.IGNORE }
        val out = LinkedHashMap<String, ItemOutcome>()
        UmCleanupOps.deleteUsers(api, d, userItems().filter { it.key == "old" }, out)
        assertEquals(OutcomeKind.SKIPPED_PROTECTED, out["old"]!!.kind)
        assertEquals(3, api.table(USERS).size) // لا نرسل remove مع غياب دليل الاشتراك
    }

    @Test fun deleteUsers_v6WithoutAssignmentInventoryDoesNotReachRouterRejection() = runBlocking {
        val api = usersApi().also { it.removeMode = FakeV6Api.RemoveMode.REJECT }
        val out = LinkedHashMap<String, ItemOutcome>()
        val lost = UmCleanupOps.deleteUsers(api, d, userItems().filter { it.key != "busy" }, out)
        assertFalse(lost)
        assertEquals(setOf(OutcomeKind.SKIPPED_PROTECTED), out.values.map { it.kind }.toSet())
        assertEquals(2, out.size)
        assertEquals(3, api.table(USERS).size) // لم يصل التنفيذ إلى أمر remove
    }

    @Test fun deleteUsers_v6WithoutAssignmentInventoryDoesNotStartDeleteBatch() = runBlocking {
        val api = usersApi().also { it.dropAfterRemoves = 1 }
        val out = LinkedHashMap<String, ItemOutcome>()
        val lost = UmCleanupOps.deleteUsers(api, d, userItems().filter { it.key != "busy" }, out)
        assertFalse(lost) // لا يحدث انقطاع لأن غياب دليل الاشتراك يمنع إرسال أوامر الحذف
        assertEquals(OutcomeKind.SKIPPED_PROTECTED, out["old"]!!.kind)
        assertEquals(OutcomeKind.SKIPPED_PROTECTED, out["gone"]!!.kind)
        assertEquals(3, api.table(USERS).size)
    }

    @Test fun deleteUsers_waitingPackageAddedAfterPreview_isKept() = runBlocking {
        val api = usersApi()
        api.table(ASSIGNMENTS) += mutableMapOf(".id" to "*w", "user" to "old", "profile" to "gold", "state" to "waiting")
        val out = LinkedHashMap<String, ItemOutcome>()
        UmCleanupOps.deleteUsers(api, d, userItems().filter { it.key == "old" }, out)
        assertEquals(OutcomeKind.SKIPPED_PROTECTED, out["old"]!!.kind)
        assertEquals(3, api.table(USERS).size)
    }

    @Test fun deleteUsers_unreadableAssignments_isKept() = runBlocking {
        val api = usersApi().also { it.table(ASSIGNMENTS).clear() }
        val out = LinkedHashMap<String, ItemOutcome>()
        UmCleanupOps.deleteUsers(api, d, userItems().filter { it.key == "old" }, out)
        assertEquals(OutcomeKind.SKIPPED_PROTECTED, out["old"]!!.kind)
    }

    @Test fun deleteUsers_v6WithoutAssignmentInventoryDoesNotArchiveOrDelete() = runBlocking {
        val api = usersApi()
        val out = LinkedHashMap<String, ItemOutcome>()
        var archiveCalled = false
        UmCleanupOps.deleteUsers(api, d, userItems().filter { it.key == "old" }, out) {
            archiveCalled = true
            error("disk full")
        }
        assertEquals(OutcomeKind.SKIPPED_PROTECTED, out["old"]!!.kind)
        assertFalse(archiveCalled) // لا نؤرشف ولا نحذف حساباً بلا إثبات اكتمال الاشتراكات
        assertEquals(3, api.table(USERS).size)
    }

    @Test fun deleteUsers_archiveCancellation_propagatesAndNeverDeletes() = runBlocking {
        val api = usersApi()
        val out = LinkedHashMap<String, ItemOutcome>()
        val cancelled = runCatching {
            UmCleanupOps.deleteUsers(api, d, userItems().filter { it.key == "old" }, out) {
                throw kotlinx.coroutines.CancellationException("user cancelled")
            }
        }.exceptionOrNull()
        assertTrue(cancelled is kotlinx.coroutines.CancellationException)
        assertEquals(3, api.table(USERS).size)
        assertTrue(out.isEmpty())
    }

    @Test fun records_archiveOmitsPassword() {
        val files = CleanupRecordFiles(java.nio.file.Files.createTempDirectory("rec").toFile())
        files.archiveUmUser(UmUser("*1", "u", false, null, "c", "s3cret", mapOf("password" to "s3cret", "owner" to "admin")), "192.0.2.1", 1L)
        val text = files.read("um-users-archive.tsv")
        assertTrue(text.contains("owner=admin"))
        assertFalse(text.contains("s3cret"))
    }

    @Test fun records_appendEvent_isVisibleInRunHistory() {
        val files = CleanupRecordFiles(java.nio.file.Files.createTempDirectory("rec").toFile())
        val name = files.startRun("USERS", "selected=2", 1L)
        files.appendEvent(name, "UM_CLEANUP_BATCH", "audit unavailable", 2L)
        val text = files.read(name)
        assertTrue(text.contains("AUDIT_WARNING"))
        assertTrue(text.contains("UM_CLEANUP_BATCH"))
        assertTrue(text.contains("audit unavailable"))
    }

    // ───────────── قواعد السلامة ─────────────

    @Test fun users_renewedRunningSubscriber_isNeverExpired() {
        val users = listOf(UmUser("*1", "renewed", false, "gold", null, null))
        val history = listOf(session("*h", "renewed", false, "2026-01-01 10:00:00", "2026-01-01 11:00:00", down = 25_000_000_000))
        val item = CleanupDatasetBuilder.users(overview(users, history), CleanupProtection(), 0L).items.single()
        assertEquals("ACTIVE", item.state(CleanupField.USER_STATE))
        assertEquals(ProtectReason.VALID_SUBSCRIPTION, item.protectedReason)
    }

    @Test fun users_missingEvidence_needsReview_andHasNoState() {
        val users = listOf(UmUser("*1", "u", false, null, null, null))
        val item = CleanupDatasetBuilder.users(overview(users, emptyList()), CleanupProtection(), 0L).items.single()
        assertNull(item.state(CleanupField.USER_STATE))
        assertEquals(ProtectReason.NEEDS_REVIEW, item.protectedReason)
    }

    @Test fun evidence_isConservative() {
        assertEquals(SubscriptionEvidence.UNKNOWN, SubscriptionEvidence.of(null))
        assertEquals(SubscriptionEvidence.WAITING, SubscriptionEvidence.of(listOf(ProfileState.USED, ProfileState.WAITING)))
        assertEquals(SubscriptionEvidence.UNKNOWN, SubscriptionEvidence.of(listOf(ProfileState.USED), complete = false))
        assertEquals(SubscriptionEvidence.ENDED, SubscriptionEvidence.of(listOf(ProfileState.USED)))
    }

    @Test fun sessions_currentPeriodProtected_olderPeriodAllowed() {
        val read = UmSessionsRead(
            listOf(
                session("*old", "u1", false, "2026-08-01 10:00:00", "2026-08-01 11:00:00"),
                session("*cur", "u1", false, "2026-11-20 10:00:00", "2026-11-20 11:00:00")
            ),
            now
        )
        val ds = CleanupDatasetBuilder.sessions(read, CleanupProtection(), 0L, mapOf("u1" to 30 * 86_400L))
        assertNull(ds.items.single { it.key == "*old" }.protectedReason)
        assertEquals(ProtectReason.CURRENT_PERIOD, ds.items.single { it.key == "*cur" }.protectedReason)
    }

    @Test fun unattended_neverDeletesUnused() {
        val item = CleanupItem(CleanupTarget.HOTSPOT_USERS, "v", "*v", "v", mapOf(CleanupField.HS_USER_STATE to CleanupValue.State("UNUSED")))
        assertFalse(UnattendedPolicy.allows(item))
    }

    @Test fun logArchive_writesAndVerifies() {
        val dir = java.nio.file.Files.createTempDirectory("logs").toFile()
        val name = RouterLogArchiveFiles.save(dir, listOf(RouterLogRow("*1", "10:00:00", "system,error", "خطأ")), 1L)
        assertTrue(java.io.File(dir, name).readText().contains("خطأ"))
    }

    // ───────────── حذف الجلسات (v6) ─────────────

    private fun sessionsApi() = FakeV6Api().also { api ->
        api.table(USERS) += mutableMapOf(".id" to "*1", "username" to "u1", "disabled" to "false")
        listOf("*a", "*b", "*c").forEach { api.table(SESSIONS) += mutableMapOf(".id" to it, "user" to "u1", "active" to "false", "status" to "stop") }
        api.table(SESSIONS) += mutableMapOf(".id" to "*live", "user" to "u1", "active" to "true", "status" to "start")
    }

    private fun sessionItems(vararg ids: String): List<CleanupItem> =
        ids.map { CleanupItem(CleanupTarget.SESSIONS, it, it, "u1", mapOf(CleanupField.SESSION_USERNAME to CleanupValue.Text("u1"))) }

    @Test fun deleteSessions_removesOnlyTargets_verified_accountsUntouched() = runBlocking {
        val api = sessionsApi()
        val out = LinkedHashMap<String, ItemOutcome>()
        assertFalse(UmCleanupOps.deleteSessions(api, d, sessionItems("*a", "*b", "*live"), out))
        assertEquals(OutcomeKind.DELETED, out["*a"]!!.kind)
        assertEquals(OutcomeKind.DELETED, out["*b"]!!.kind)
        assertEquals(OutcomeKind.SKIPPED_LIVE, out["*live"]!!.kind)
        assertEquals(setOf("*c", "*live"), api.table(SESSIONS).map { it[".id"] }.toSet())
        assertEquals(1, api.table(USERS).size)
    }

    @Test fun deleteSessions_ignoredRemove_isFailedNotDeleted() = runBlocking {
        val api = sessionsApi().also { it.removeMode = FakeV6Api.RemoveMode.IGNORE }
        val out = LinkedHashMap<String, ItemOutcome>()
        UmCleanupOps.deleteSessions(api, d, sessionItems("*a"), out)
        assertEquals(OutcomeKind.FAILED, out["*a"]!!.kind)
    }

    @Test fun deleteSessions_usernameMismatch_isSkipped() = runBlocking {
        val api = sessionsApi()
        val out = LinkedHashMap<String, ItemOutcome>()
        val item = sessionItems("*a").single().copy(label = "someone-else")
        UmCleanupOps.deleteSessions(api, d, listOf(item), out)
        assertEquals(OutcomeKind.SKIPPED_CHANGED, out["*a"]!!.kind)
        assertEquals(4, api.table(SESSIONS).size)
    }

    @Test fun deleteSessions_connectionDrop_verifiesWhatWasRemoved() = runBlocking {
        val api = sessionsApi().also { it.dropAfterRemoves = 1 }
        val out = LinkedHashMap<String, ItemOutcome>()
        val lost = UmCleanupOps.deleteSessions(api, d, sessionItems("*a", "*b", "*c"), out)
        assertTrue(lost)
        assertEquals(OutcomeKind.DELETED, out["*a"]!!.kind)
        assertEquals(OutcomeKind.UNVERIFIED, out["*b"]!!.kind)
        assertEquals(OutcomeKind.NOT_ATTEMPTED, out["*c"]!!.kind)
    }

    // ───────────── المنفّذ والحارس ─────────────

    private class ScriptedBackend(val outcome: (CleanupItem) -> ItemOutcome, val lost: Boolean = false) : CleanupBackend {
        val sent = mutableListOf<List<String>>()
        override suspend fun deleteBatch(target: CleanupTarget, items: List<CleanupItem>): BatchResult {
            sent += items.map { it.key }
            return BatchResult(items.associate { it.key to outcome(it) }, lost)
        }
    }

    private fun items(n: Int) = (1..n).map { CleanupItem(CleanupTarget.SESSIONS, "*$it", "*$it", "u", emptyMap()) }

    @Test fun runner_batches_neverSendsProtected_andCountsAccurately() = runBlocking {
        val be = ScriptedBackend({ if (it.key == "*3") ItemOutcome(OutcomeKind.FAILED, "x") else ItemOutcome(OutcomeKind.DELETED) })
        val sel = items(5).map { if (it.key == "*5") it.copy(protectedReason = ProtectReason.LIVE_SESSION) else it }
        val progress = mutableListOf<Int>()
        val r = CleanupRunner(be, batchSize = 2).run(CleanupTarget.SESSIONS, sel) { _, _, done, _ -> progress += done }
        assertEquals(listOf(listOf("*1", "*2"), listOf("*3", "*4")), be.sent)
        assertEquals(5, r.selected)
        assertEquals(3, r.deleted); assertEquals(1, r.failed); assertEquals(1, r.skipped); assertEquals(0, r.notAttempted)
        assertEquals(0.6f, r.successRate!!, 0.0001f)
        assertEquals(listOf(3, 5), progress) // المحمي المُستبعَد يُحتسب منجزاً (تجاوُزاً) ولا يُرسل للباكند
        assertNull(r.stopReason)
    }

    @Test fun runner_stopsAfterTwoAllFailedBatches_andMarksRestNotAttempted() = runBlocking {
        val be = ScriptedBackend({ ItemOutcome(OutcomeKind.FAILED, "no such command") })
        val r = CleanupRunner(be, batchSize = 2).run(CleanupTarget.SESSIONS, items(10))
        assertEquals(2, be.sent.size)
        assertEquals(StopReason.REPEATED_FAILURES, r.stopReason)
        assertEquals(4, r.failed); assertEquals(6, r.notAttempted); assertEquals(0, r.deleted)
        assertEquals(0f, r.successRate!!, 0f)
    }

    @Test fun runner_stopsOnRepeatedConnectionLoss() = runBlocking {
        val be = ScriptedBackend({ ItemOutcome(OutcomeKind.NOT_ATTEMPTED, "down") }, lost = true)
        val r = CleanupRunner(be, batchSize = 3).run(CleanupTarget.SESSIONS, items(9))
        assertEquals(StopReason.CONNECTION_LOST, r.stopReason)
        assertEquals(9, r.notAttempted)
    }

    @Test fun runner_userStop_leavesRemainingNotAttempted() = runBlocking {
        val be = ScriptedBackend({ ItemOutcome(OutcomeKind.DELETED) })
        var calls = 0
        val r = CleanupRunner(be, batchSize = 2).run(CleanupTarget.SESSIONS, items(6), shouldStop = { calls++ >= 1 })
        assertEquals(StopReason.USER_REQUESTED, r.stopReason)
        assertEquals(2, r.deleted); assertEquals(4, r.notAttempted)
    }

    @Test fun runner_missingOutcome_isUnverified_notSuccess() = runBlocking {
        val be = object : CleanupBackend {
            override suspend fun deleteBatch(target: CleanupTarget, items: List<CleanupItem>) = BatchResult(emptyMap())
        }
        val r = CleanupRunner(be).run(CleanupTarget.SESSIONS, items(2))
        assertEquals(2, r.failed); assertEquals(0, r.deleted)
    }

    @Test fun guard_requiresPreview_matchingCount_noProtected_sameTarget() {
        val sel = items(3)
        val prev = CleanupPreview(CleanupTarget.SESSIONS, 10, sel, 0L)
        assertTrue(CleanupGuard.canExecute(prev, sel, 3))
        assertFalse(CleanupGuard.canExecute(null, sel, 3))
        assertFalse(CleanupGuard.canExecute(prev, sel, 2))
        assertFalse(CleanupGuard.canExecute(prev, sel, null))
        assertFalse(CleanupGuard.canExecute(prev, emptyList(), 0))
        assertFalse(CleanupGuard.canExecute(prev, sel + sel[0].copy(key = "p", protectedReason = ProtectReason.LIVE_SESSION), 4))
        assertFalse(CleanupGuard.canExecute(prev.copy(target = CleanupTarget.USERS), sel, 3))
    }
}
