package ps.mgtik.hotspot.data.userman

import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import ps.mgtik.hotspot.core.network.RouterConfig
import ps.mgtik.hotspot.core.network.RouterConnectionManager
import ps.mgtik.hotspot.core.network.RouterOsRestClient
import ps.mgtik.hotspot.core.result.AppResult
import ps.mgtik.hotspot.domain.model.UserManConfig
import java.lang.reflect.Proxy

/**
 * مسار الجلب نفسه عبر [UserManSource] (التحقق العملي لشروط القبول): ما الذي يغادر الراوتر وكم مرة،
 * بحسب ما أثبتته الفحوص لهذا الراوتر، مع بقاء السلوك الآمن حين لا إثبات.
 */
class UserManSourceFetchTest {

    private val cfg = RouterConfig(host = "10.0.0.1", port = 8728, username = "a", password = "b")
    private val sessionPath = "/tool/user-manager/session"
    private val userPath = "/tool/user-manager/user"
    private val logPath = "/tool/user-manager/log"

    private fun source(api: CmpFakeApi, store: UmCapabilityStore = UmCapabilityStore()): UserManSource {
        val settings = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(ps.mgtik.hotspot.domain.repository.ISettingsRepository::class.java)) { _, m, _ ->
            if (m.name == "getUserManConfig") flowOf(UserManConfig()) else null
        } as ps.mgtik.hotspot.domain.repository.ISettingsRepository
        val manager = RouterConnectionManager(RouterOsRestClient()).also { it.apiOverride = api }
        return UserManSource(manager, settings, capabilities = store)
    }

    private fun router(): CmpFakeApi = CmpFakeApi(CmpFakeApi.Mode.WORKS).apply {
        for (d in 1..5) row(sessionPath, "user" to "ann", "active" to "false", "status" to "stop", "acct-session-id" to "S$d",
            "from-time" to "nov/0$d/2026 08:00:00", "till-time" to "nov/0$d/2026 09:00:00", "uptime" to "1h", "upload" to "10", "download" to "100")
        row(sessionPath, "user" to "bob", "active" to "false", "status" to "stop", "acct-session-id" to "B1", "from-time" to "nov/03/2026 08:00:00")
        row(userPath, "username" to "ann", "uptime-used" to "5h", "download-used" to "500", "upload-used" to "50")
        row(userPath, "username" to "bob", "uptime-used" to "1h", "download-used" to "9", "upload-used" to "9")
        row(logPath, "user" to "ann", "message" to "m1", "time" to "nov/04/2026 08:00:00")
        row(logPath, "user" to "ann", "message" to "m2", "time" to "nov/05/2026 08:00:00")
        row(logPath, "user" to "bob", "message" to "other", "time" to "nov/05/2026 09:00:00")
        row("/system/clock", "date" to "2026-11-10", "time" to "10:30:00")
    }

    private fun sessionReads(api: CmpFakeApi) = api.queries.count { it.first == sessionPath }

    private fun trusted(counters: Boolean = false, time: Boolean = false): UmCapabilityStore = UmCapabilityStore().also {
        // المفتاح كما يبنيه المصدر لهذا الإعداد (مضيف:منفذ:مستخدم)
        it.put("${cfg.host}:${cfg.port}:${cfg.username}", UmCapabilities(
            counters = if (counters) ProbeVerdict.PASS else ProbeVerdict.INCONCLUSIVE,
            timeFilter = if (time) ProbeVerdict.PASS else ProbeVerdict.INCONCLUSIVE,
            timeFilterKey = if (time) "from-time" else null,
            probedAtMs = System.currentTimeMillis()
        ))
    }

    // ───── لقطة الحساب ─────

    @Test fun snapshot_without_proof_still_sums_the_users_sessions_like_before() {
        val api = router()
        val snap = (runBlocking { source(api).getUserSnapshotShared(cfg, "ann") } as AppResult.Success).data!!
        assertTrue("الجلسات تُقرأ حين لا إثبات", sessionReads(api) >= 1)
        assertEquals(500L, snap.usedDownloadBytes); assertEquals(50L, snap.usedUploadBytes); assertEquals(5 * 3600L, snap.usedUptimeSeconds)
    }

    @Test fun snapshot_with_proven_counters_reads_no_sessions_and_gives_the_same_numbers() {
        val api = router()
        val snap = (runBlocking { source(api, trusted(counters = true)).getUserSnapshotShared(cfg, "ann") } as AppResult.Success).data!!
        assertEquals("فتح التفاصيل لا ينقل جلسات المستخدم", 0, sessionReads(api))
        assertEquals(500L, snap.usedDownloadBytes); assertEquals(50L, snap.usedUploadBytes); assertEquals(5 * 3600L, snap.usedUptimeSeconds)
        assertEquals(550L, snap.usedBytes); assertEquals(550L, snap.totalBytes); assertTrue(snap.usageIsAllTime)
    }

    @Test fun proven_counters_but_row_without_counters_falls_back_to_sessions() {
        val api = CmpFakeApi(CmpFakeApi.Mode.WORKS).apply {
            row(userPath, "username" to "new")
            row("/system/clock", "date" to "2026-11-10", "time" to "10:30:00")
        }
        val snap = (runBlocking { source(api, trusted(counters = true)).getUserSnapshotShared(cfg, "new") } as AppResult.Success).data!!
        assertTrue(sessionReads(api) >= 1)                       // لا أصفار مخمَّنة من صف ناقص
        assertEquals(0L, snap.usedBytes)
    }

    @Test fun counters_proof_from_another_router_does_not_apply() {
        val store = UmCapabilityStore().also { it.put("other-router", UmCapabilities(counters = ProbeVerdict.PASS, probedAtMs = System.currentTimeMillis())) }
        val api = router()
        runBlocking { source(api, store).getUserSnapshotShared(cfg, "ann") }
        assertTrue(sessionReads(api) >= 1)
    }

    // ───── الجلسات ضمن نافذة مرشَّحة على الراوتر ─────

    @Test fun window_read_filters_on_the_router_and_never_touches_other_users() {
        val api = router()
        val src = source(api, trusted(time = true))
        val r = (runBlocking { src.userSessionsWindowShared(cfg, "ann", "from-time", windowDays = 30) } as AppResult.Success).data
        // الساعة 2026-11-10 ⇒ النافذة 30 يوماً تضم كل جلسات نوفمبر
        assertEquals(5, r.sessions.size)
        val q = api.queries.last { it.first == sessionPath }.second
        assertEquals("ann", q["user"]); assertNotNull(q[">from-time"])
        assertFalse(api.queries.filter { it.first == sessionPath }.any { it.second["user"] != "ann" })
    }

    @Test fun narrow_window_returns_only_recent_sessions_and_each_window_is_its_own_cache_key() {
        val api = router()
        val src = source(api, trusted(time = true))
        val narrow = (runBlocking { src.userSessionsWindowShared(cfg, "ann", "from-time", windowDays = 7) } as AppResult.Success).data
        assertEquals(listOf("S5", "S4"), narrow.sessions.map { it.acctSessionId })   // بعد 3 نوفمبر 10:30
        val wide = (runBlocking { src.userSessionsWindowShared(cfg, "ann", "from-time", windowDays = 30) } as AppResult.Success).data
        assertEquals(5, wide.sessions.size)                                           // نافذتان لا تتشاركان النتيجة
        assertEquals(2, sessionReads(api))
        runBlocking { src.userSessionsWindowShared(cfg, "ann", "from-time", windowDays = 7) }
        assertEquals("نفس النافذة داخل TTL من الكاش", 2, sessionReads(api))
    }

    // ───── السجل عبر المنسّق ─────

    @Test fun user_log_is_shared_filtered_by_user_and_force_bypasses_the_cache() {
        val api = router()
        val src = source(api)
        val first = (runBlocking { src.readUserLogShared(cfg, "ann") } as AppResult.Success).data
        assertEquals(listOf("m1", "m2"), first.data.rows.map { it["message"] })      // سجل ann وحده
        fun logReads() = api.queries.count { it.first == logPath }
        val after1 = logReads()
        runBlocking { src.readUserLogShared(cfg, "ANN") }                             // اسم بحالة أحرف مختلفة = المفتاح نفسه
        assertEquals("لا قراءة مكررة داخل TTL", after1, logReads())
        runBlocking { src.readUserLogShared(cfg, "ann", force = true) }
        assertTrue("التحديث اليدوي يقرأ من المصدر", logReads() > after1)
    }

    // ───── كلمة المرور من الصف وحده ─────

    @Test fun password_comes_from_the_user_row_without_sessions_or_usage() {
        val api = CmpFakeApi(CmpFakeApi.Mode.WORKS).apply { row(userPath, "username" to "ann", "password" to "p@ss") }
        val r = runBlocking { source(api).getUserPassword(cfg, "ann") } as AppResult.Success
        assertEquals("p@ss", r.data)
        assertEquals(0, api.queries.count { it.first == sessionPath })
    }

    // ───── الفحص يحفظ حكمه لهذا الراوتر فقط ─────

    @Test fun probe_persists_the_verdict_for_this_router_and_enables_the_shortcuts() {
        val api = router()
        val store = UmCapabilityStore()
        val src = source(api, store)
        assertFalse(src.capabilitiesOf(cfg).countersTrusted)
        val rep = (runBlocking { src.probeCapabilities(cfg, "ann") } as AppResult.Success).data
        assertEquals(ProbeVerdict.PASS, rep.counters); assertEquals(ProbeVerdict.PASS, rep.timeFilter)
        assertTrue(src.capabilitiesOf(cfg).countersTrusted); assertTrue(src.capabilitiesOf(cfg).timeFilterTrusted)
        assertFalse(store.get("other-router").countersTrusted)
    }
}
