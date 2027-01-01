package ps.mgtik.hotspot.data.userman

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import ps.mgtik.hotspot.domain.model.LogServerFilter

/** بحث سجل UM على v6: دفع مرشحات المساواة للراوتر عند ثبوت الحقل، والتراجع الآمن للتصفية المحلية. */
class UmLogSearchDialectTest {
    private val log = "/tool/user-manager/log"

    private fun api() = SessFakeApi("6.49.23").apply {
        row(log, "user" to "ann", "type" to "auth ok", "message" to "a1", "time" to "nov/10/2026 10:00:00")
        row(log, "user" to "ann", "type" to "auth fail", "message" to "a2", "time" to "nov/10/2026 10:01:00")
        row(log, "user" to "bob", "type" to "auth ok", "message" to "b1", "time" to "nov/10/2026 10:02:00")
        row("/system/clock", "date" to "2026-11-10", "time" to "10:30:00")
    }

    private fun logPrints(a: SessFakeApi) = a.requests.count { it == "print $log" }

    @Test fun no_server_filter_reads_full_log_once() {
        val a = api()
        val r = runBlocking { UserManV6Dialect().searchLog(a, null, null) }
        assertEquals(3, r.rows.size); assertTrue(r.appliedOnRouter.isEmpty()); assertEquals(1, logPrints(a))
    }

    @Test fun user_filter_is_pushed_to_router_and_returns_only_that_user() {
        val a = api()
        val r = runBlocking { UserManV6Dialect().searchLog(a, "ann", null) }
        assertEquals(listOf("a1", "a2"), r.rows.map { it["message"] })
        assertEquals(setOf(LogServerFilter.USER), r.appliedOnRouter)
    }

    @Test fun both_filters_are_pushed_and_second_search_is_one_request() {
        val a = api(); val d = UserManV6Dialect()
        val first = runBlocking { d.searchLog(a, "ann", "auth fail") }
        assertEquals(listOf("a2"), first.rows.map { it["message"] })
        assertEquals(setOf(LogServerFilter.USER, LogServerFilter.TYPE), first.appliedOnRouter)
        a.requests.clear()
        val second = runBlocking { d.searchLog(a, "bob", "auth ok") }
        assertEquals(listOf("b1"), second.rows.map { it["message"] })
        assertEquals(1, logPrints(a)) // مفاتيح مثبتة: طلب مرشَّح واحد بلا تجارب ولا قراءة كاملة
    }

    @Test fun unknown_user_after_key_is_known_never_triggers_full_read() {
        val a = api(); val d = UserManV6Dialect()
        runBlocking { d.searchLog(a, "ann", null) }
        a.requests.clear()
        val r = runBlocking { d.searchLog(a, "nobody", null) }
        assertTrue(r.rows.isEmpty()); assertEquals(1, logPrints(a))
    }

    @Test fun key_is_learned_from_rows_then_pushed_to_router_next_time() {
        // الحقل «username» والمستخدم المطلوب غير موجود: تفشل التجارب فتُقرأ الصفوف مرة واحدة ويُستنتج الحقل منها
        val a = SessFakeApi("6.49.23").apply {
            row(log, "username" to "ann", "message" to "x", "time" to "nov/10/2026 10:00:00")
            row("/system/clock", "date" to "2026-11-10", "time" to "10:30:00")
        }
        val d = UserManV6Dialect()
        val none = runBlocking { d.searchLog(a, "ghost", null) }
        assertTrue(none.rows.size == 1 && none.appliedOnRouter.isEmpty()) // قراءة التعلّم: التصفية المحلية تنقّيها
        a.requests.clear()
        val ann = runBlocking { d.searchLog(a, "ann", null) }
        assertEquals(setOf(LogServerFilter.USER), ann.appliedOnRouter)
        assertEquals(1, logPrints(a))
    }

    @Test fun router_that_ignores_unknown_filter_keys_is_not_trusted() {
        // راوتر يتجاهل المفتاح المجهول ويعيد كل الصفوف: لا يُعتمد المفتاح الخاطئ ولا يُعدّ المرشح مطبَّقاً على الراوتر
        val a = object : RouterApiDelegate(api()) {
            override fun accepts(key: String) = key == "type" // user غير موجود كحقل ⇒ يُتجاهل
        }
        val r = runBlocking { UserManV6Dialect().searchLog(a, "ann", null) }
        assertFalse(LogServerFilter.USER in r.appliedOnRouter)
        assertEquals(3, r.rows.size) // التصفية المحلية في المستودع هي التي تُنقّي
    }
}

/** راوتر وهمي يتجاهل مفاتيح الاستعلام التي لا يقبلها [accepts] بدل أن يرفضها أو يُرجع فراغاً. */
private abstract class RouterApiDelegate(private val inner: SessFakeApi) : ps.mgtik.hotspot.core.network.RouterApi by inner {
    abstract fun accepts(key: String): Boolean
    override suspend fun print(path: String, query: Map<String, String>, props: List<String>) =
        inner.print(path, query.filterKeys(::accepts), props)
}
