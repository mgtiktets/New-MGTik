package ps.mgtik.hotspot.data.userman

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** عدّادات المستخدم من صفه (طلب مرشَّح واحد) واكتشاف حقل المستخدم في سجل UM دون قراءة كاملة متكررة. */
class UserRowStatsAndLogKeyTest {

    private val userPath = "/tool/user-manager/user"
    private val logPath = "/tool/user-manager/log"

    @Test fun row_stats_parse_user_row_counters() {
        val api = SessFakeApi("6.49.10").apply {
            row(userPath, "username" to "ann", "uptime-used" to "1d2h3m4s", "download-used" to "1500", "upload-used" to "20",
                "last-seen" to "nov/10/2026 10:00:00", "active-sessions" to "1")
            row(userPath, "username" to "bob", "download-used" to "9")
            row("/system/clock", "date" to "2026-11-10", "time" to "10:30:00")
        }
        val r = runBlocking { UserManV6Dialect().userRowStats(api, "ann") }!!
        assertEquals(93784L, r.uptimeSeconds)
        assertEquals(1500L, r.downloadBytes); assertEquals(20L, r.uploadBytes)
        assertEquals(1, r.activeSessions); assertTrue(r.hasUsage); assertNotNull(r.routerClockSeconds)
        // طلب واحد مرشَّح للمستخدم (+ ساعة الراوتر)، لا قراءة جدول الجلسات
        assertFalse(api.requests.any { it.contains("session") })
    }

    @Test fun row_without_counters_means_never_used_and_missing_user_is_null() {
        val api = SessFakeApi("6.49.10").apply { row(userPath, "username" to "new") }
        val r = runBlocking { UserManV6Dialect().userRowStats(api, "new") }!!
        assertFalse(r.hasUsage)
        assertNull(runBlocking { UserManV6Dialect().userRowStats(api, "ghost") })
    }

    @Test fun log_key_is_discovered_then_every_call_is_one_filtered_request() {
        val api = SessFakeApi("6.49.10").apply {
            row(logPath, "username" to "ann", "message" to "logged in", "time" to "x")
            row(logPath, "username" to "bob", "message" to "other", "time" to "x")
            row("/system/clock", "date" to "2026-11-10", "time" to "10:30:00")
        }
        val d = UserManV6Dialect()
        val first = runBlocking { d.readUserLog(api, "ann") }
        assertEquals(listOf("ann"), first.rows.map { it["username"] })
        api.requests.clear()
        val second = runBlocking { d.readUserLog(api, "bob") }
        assertEquals(listOf("bob"), second.rows.map { it["username"] })
        assertEquals(1, api.requests.count { it == "print $logPath" })
    }

    @Test fun user_without_logs_after_discovery_never_triggers_a_full_log_read() {
        val api = SessFakeApi("6.49.10").apply {
            row(logPath, "user" to "ann", "message" to "m", "time" to "x")
            row("/system/clock", "date" to "2026-11-10", "time" to "10:30:00")
        }
        val d = UserManV6Dialect()
        runBlocking { d.readUserLog(api, "ann") }
        api.requests.clear()
        val none = runBlocking { d.readUserLog(api, "nobody") }
        assertTrue(none.rows.isEmpty())
        assertEquals(1, api.requests.count { it == "print $logPath" }) // طلب مرشَّح واحد فقط، لا قراءة كاملة
    }
}
