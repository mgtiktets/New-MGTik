package ps.mgtik.hotspot.data.userman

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

/** راوتر وهمي يدعم (أو يتجاهل أو يرفض) المقارنة `?>key=value` على الجلسات، ويسجّل كل استعلام بمفاتيحه. */
internal class CmpFakeApi(private val mode: Mode, private val version: String = "6.49.10") : RouterApi {
    enum class Mode { WORKS, IGNORES_OPERATOR, REJECTS }
    override val kind = RouterConnectionType.API
    override val port = 8728
    val tables = mutableMapOf<String, MutableList<MutableMap<String, String>>>()
    val queries = mutableListOf<Pair<String, Map<String, String>>>()
    private var seq = 0

    fun row(path: String, vararg kv: Pair<String, String>) {
        tables.getOrPut(path) { mutableListOf() }.add(mutableMapOf(*kv).also { it[".id"] = "*${++seq}" })
    }

    override suspend fun print(path: String, query: Map<String, String>, props: List<String>): List<JsonObject> {
        queries += path to query
        if (path == "/system/resource") return listOf(JsonObject(mapOf("version" to JsonPrimitive(version))))
        return tables[path].orEmpty().filter { r ->
            query.all { (k, v) ->
                if (k.startsWith(">")) when (mode) {
                    Mode.REJECTS -> throw RouterCommandRejected("bad query")
                    Mode.IGNORES_OPERATOR -> true
                    Mode.WORKS -> {
                        val have = UmUnits.parseRouterDateTime(r[k.drop(1)]); val want = UmUnits.parseRouterDateTime(v)
                        have != null && want != null && have > want
                    }
                } else r[k] == v
            }
        }.map { r -> JsonObject(r.mapValues { JsonPrimitive(it.value) }) }
    }
    override suspend fun add(path: String, attrs: Map<String, Any?>) = Unit
    override suspend fun set(path: String, ref: String, attrs: Map<String, Any?>) = Unit
    override suspend fun remove(path: String, ref: String): Boolean = false
    override suspend fun action(path: String, action: String, ref: String?) = Unit
    override fun close() = Unit
}

/** فحوص القدرات وأحكامها، والجلسات ضمن نافذة زمنية مرشَّحة على الراوتر، وحفظ الحكم لكل راوتر. */
class UmProbeAndWindowTest {

    private val sessionPath = "/tool/user-manager/session"
    private val userPath = "/tool/user-manager/user"

    private fun api(mode: CmpFakeApi.Mode, ann: Int = 5, rowUptime: String? = null, rowDown: String? = null, rowUp: String? = null) =
        CmpFakeApi(mode).apply {
            // ann: جلسات منتهية في أيام 1..ann من نوفمبر، 1h و100 تنزيل و10 رفع لكل منها
            for (d in 1..ann) row(sessionPath, "user" to "ann", "active" to "false", "status" to "stop", "acct-session-id" to "S$d",
                "from-time" to "nov/0$d/2026 08:00:00", "till-time" to "nov/0$d/2026 09:00:00", "uptime" to "1h", "upload" to "10", "download" to "100")
            row(sessionPath, "user" to "bob", "active" to "false", "status" to "stop", "acct-session-id" to "B1", "from-time" to "nov/03/2026 08:00:00")
            val fields = buildList {
                add("username" to "ann")
                rowUptime?.let { add("uptime-used" to it) }; rowDown?.let { add("download-used" to it) }; rowUp?.let { add("upload-used" to it) }
            }
            row(userPath, *fields.toTypedArray())
            row("/system/clock", "date" to "2026-11-10", "time" to "10:30:00")
        }

    // ───── أحكام نقية ─────

    @Test fun counters_pass_when_row_matches_sum_within_tolerance_and_fail_when_reset() {
        val s = runBlocking { UserManV6Dialect().sessionHistory(api(CmpFakeApi.Mode.WORKS), "ann", Int.MAX_VALUE) }
        val match = UmUserRowStats(5 * 3600L, 500L, 50L, null, 0)
        assertEquals(ProbeVerdict.PASS, UmProbeJudge.counters(match, s).first)
        // reset-counters: الصف صُفِّر والجلسات باقية ⇒ لا تطابق (الاختصار ممنوع)
        val reset = UmUserRowStats(3600L, 100L, 10L, null, 0)
        assertEquals(ProbeVerdict.FAIL, UmProbeJudge.counters(reset, s).first)
    }

    @Test fun counters_are_inconclusive_without_row_fields_or_without_usage() {
        val s = runBlocking { UserManV6Dialect().sessionHistory(api(CmpFakeApi.Mode.WORKS), "ann", Int.MAX_VALUE) }
        assertEquals(ProbeVerdict.INCONCLUSIVE, UmProbeJudge.counters(null, s).first)
        assertEquals(ProbeVerdict.INCONCLUSIVE, UmProbeJudge.counters(UmUserRowStats(null, 1L, 1L, null, 0), s).first)
        assertEquals(ProbeVerdict.INCONCLUSIVE, UmProbeJudge.counters(UmUserRowStats(0L, 0L, 0L, null, 0), emptyList()).first)
    }

    @Test fun order_is_judged_from_router_order_without_sorting() {
        assertEquals(SessionOrder.ASCENDING, UmProbeJudge.order(listOf(1L, 2L, 3L)))
        assertEquals(SessionOrder.DESCENDING, UmProbeJudge.order(listOf(3L, 2L, 1L)))
        assertEquals(SessionOrder.UNORDERED, UmProbeJudge.order(listOf(2L, 3L, 1L)))
        assertEquals(SessionOrder.UNKNOWN, UmProbeJudge.order(listOf(1L, 2L)))
        assertEquals(SessionOrder.UNKNOWN, UmProbeJudge.order(listOf(5L, 5L, 5L)))
    }

    @Test fun time_filter_needs_a_discriminating_probe_and_matching_counts() {
        assertEquals(ProbeVerdict.PASS, UmProbeJudge.timeFilter(5, 2, 2, 2, "from-time").first)
        assertEquals(ProbeVerdict.FAIL, UmProbeJudge.timeFilter(5, 2, 5, 2, "from-time").first)      // الراوتر تجاهل العامل لنص الراوتر
        assertEquals(ProbeVerdict.FAIL, UmProbeJudge.timeFilter(5, 2, 2, 0, "from-time").first)      // صيغة التطبيق خاطئة
        assertEquals(ProbeVerdict.FAIL, UmProbeJudge.timeFilter(5, 2, null, null, "from-time").first) // رُفض
        // «الكل» أو «لا شيء» لا يميّز تصفية صحيحة عن خاطئة ⇒ غير قاطع لا نجاح
        assertEquals(ProbeVerdict.INCONCLUSIVE, UmProbeJudge.timeFilter(5, 0, 0, 0, "from-time").first)
        assertEquals(ProbeVerdict.INCONCLUSIVE, UmProbeJudge.timeFilter(2, 1, 1, 1, "from-time").first)
        assertEquals(ProbeVerdict.INCONCLUSIVE, UmProbeJudge.timeFilter(5, 2, 2, 2, null).first)
    }

    @Test fun router_date_format_round_trips_through_the_parser() {
        val e = UmUnits.parseRouterDateTime("nov/10/2026 10:30:05")!!
        assertEquals("nov/10/2026 10:30:05", UmUnits.formatRouterDateTime(e))
        assertEquals(e, UmUnits.parseRouterDateTime(UmUnits.formatRouterDateTime(e)))
        assertEquals("jan/02/2026 00:00:00", UmUnits.formatRouterDateTime(UmUnits.parseRouterDateTime("jan/02/2026 00:00:00")!!))
    }

    // ───── الفحص على الراوتر الوهمي ─────

    @Test fun probe_passes_on_a_router_that_filters_by_time_and_keeps_counters() {
        val a = api(CmpFakeApi.Mode.WORKS, rowUptime = "5h", rowDown = "500", rowUp = "50")
        val raw = runBlocking { UserManV6Dialect().probeSessions(a, "ann") }
        val rep = UmProbeJudge.report("ann", raw)
        assertEquals(5, rep.sessionCount)
        assertEquals(ProbeVerdict.PASS, rep.counters)
        assertEquals(ProbeVerdict.PASS, rep.timeFilter)
        assertEquals("from-time", rep.startKey)
        assertEquals(SessionOrder.ASCENDING, rep.order)
        // الفحص مقيَّد بالمستخدم: لا جلسات غيره
        assertTrue(a.queries.filter { it.first == sessionPath }.all { it.second["user"] == "ann" })
        assertTrue(rep.toCapabilities(1L).timeFilterTrusted)
    }

    @Test fun probe_fails_time_filter_when_router_ignores_or_rejects_the_operator() {
        for (m in listOf(CmpFakeApi.Mode.IGNORES_OPERATOR, CmpFakeApi.Mode.REJECTS)) {
            val rep = UmProbeJudge.report("ann", runBlocking { UserManV6Dialect().probeSessions(api(m), "ann") })
            assertEquals(m.name, ProbeVerdict.FAIL, rep.timeFilter)
            assertFalse(rep.toCapabilities(1L).timeFilterTrusted)
            assertNull(rep.toCapabilities(1L).timeFilterKey)
        }
    }

    @Test fun sessions_since_returns_only_later_sessions_of_that_user() {
        val a = api(CmpFakeApi.Mode.WORKS)
        val cutoff = UmUnits.parseRouterDateTime("nov/03/2026 12:00:00")!!
        val rows = runBlocking { UserManV6Dialect().sessionsSince(a, "ann", "from-time", cutoff) }
        assertEquals(listOf("S5", "S4"), rows.map { it.acctSessionId })              // الأحدث أولاً
        val q = a.queries.single { it.first == sessionPath }.second
        assertEquals("ann", q["user"]); assertEquals("nov/03/2026 12:00:00", q[">from-time"])
    }

    // ───── حفظ الحكم لكل راوتر ─────

    @Test fun capabilities_round_trip_expire_and_ignore_garbage() {
        val c = UmCapabilities(ProbeVerdict.PASS, ProbeVerdict.PASS, "from-time", SessionOrder.DESCENDING, 1_000L)
        assertEquals(c, UmCapabilities.decode(c.encode()))
        assertEquals(UmCapabilities(), UmCapabilities.decode("garbage;;=x;counters=NOPE"))
        assertEquals(UmCapabilities(), UmCapabilities.decode(null))
        val store = UmCapabilityStore()
        store.put("r1", c)
        assertTrue(store.get("r1", nowMs = 2_000L).countersTrusted)
        assertFalse(store.get("r2", nowMs = 2_000L).countersTrusted)                 // راوتر آخر لا يرث الحكم
        assertFalse(store.get("r1", nowMs = 2_000L + UmCapabilityStore.MAX_AGE_MS).countersTrusted) // منتهٍ ⇒ سلوك آمن
        store.clear("r1"); assertFalse(store.get("r1", nowMs = 2_000L).countersTrusted)
    }

    @Test fun time_filter_is_trusted_only_with_a_key() {
        assertFalse(UmCapabilities(timeFilter = ProbeVerdict.PASS, timeFilterKey = null).timeFilterTrusted)
        assertTrue(UmCapabilities(timeFilter = ProbeVerdict.PASS, timeFilterKey = "from-time").timeFilterTrusted)
        assertFalse(UmCapabilities(timeFilter = ProbeVerdict.INCONCLUSIVE, timeFilterKey = "from-time").timeFilterTrusted)
    }
}
