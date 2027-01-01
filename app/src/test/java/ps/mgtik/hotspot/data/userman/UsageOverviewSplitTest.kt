package ps.mgtik.hotspot.data.userman

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import ps.mgtik.hotspot.domain.model.UserUsageState

/** فصل النظرة العامة إلى جزء خفيف (مستخدمون) وجزء ثقيل (جلسات) دون تغيير نتيجة التصنيف. */
class UsageOverviewSplitTest {
    private fun user(n: String, disabled: Boolean = false, pkg: String? = "p") = UmUser(n, n, disabled, pkg, null, null)
    private val pkgDef = UmPackage("p", 0, 0, 1, 3600L, null, null)
    private val now = 1_800_000_000L

    private fun full(u: String, i: Int) = UmSession(
        "$u-$i", u, false, "stop", "10.0.0.$i", "AA:BB:CC:00:00:$i", "nov/20/2026 10:0$i:00", 60, 10, 20,
        acctSessionId = "acct-$u-$i", nasAddress = "192.168.88.1", terminateCause = "User-Request", endedRaw = "nov/20/2026 10:0$i:59"
    )
    /** ما يعيده الإسقاط الجديد: بلا عنوان ولا NAS ولا سبب إنهاء. */
    private fun lite(s: UmSession) = s.copy(address = "", nasAddress = "", terminateCause = "")

    private fun users(n: Int) = (1..n).map { user("u$it", disabled = it % 10 == 0) }
    private fun periods(us: List<UmUser>, waitingEvery: Int = 7) = us.withIndex().associate { (i, u) ->
        u.name.lowercase() to UmPeriodInfo(if (i % waitingEvery == 0) UmPeriod.WAITING else UmPeriod.RUNNING, "p")
    }

    @Test fun usersOnly_counts_are_exact_without_any_session() {
        val us = listOf(user("a"), user("b", disabled = true), user("c"), user("", pkg = null))
        val per = mapOf("a" to UmPeriodInfo(UmPeriod.WAITING, "p"), "b" to UmPeriodInfo(UmPeriod.WAITING, "p"), "c" to UmPeriodInfo(UmPeriod.RUNNING, "p"))
        val st = UmUserStatus.usersOnly(UmUsersOverview(us, mapOf("p" to pkgDef), per, now))
        assertEquals(UsersOnlyStats(total = 3, disabled = 1, waiting = 1), st)   // المعطَّل لا يُعدّ منتظراً، والاسم الفارغ لا يُعدّ
    }

    @Test fun composed_overview_equals_the_single_shot_overview() {
        val us = users(50); val per = periods(us)
        val sessions = us.take(30).flatMapIndexed { i, u -> listOf(full(u.name, 1), full(u.name, 2)) }
        val parts = UmUsersOverview(us, mapOf("p" to pkgDef), per, now)
        val old = UmUsageOverview(us, mapOf("p" to pkgDef), sessions, per, now)
        assertEquals(old, parts.withSessions(sessions))
        assertEquals(UmUserStatus.classify(old), UmUserStatus.classify(parts.withSessions(sessions)))
    }

    @Test fun dropping_unused_session_fields_never_changes_classification_or_consumption() {
        val us = users(80); val per = periods(us)
        val sessions = us.take(60).flatMap { u -> (1..3).map { full(u.name, it) } }
        val a = UmUsageOverview(us, mapOf("p" to pkgDef), sessions, per, now)
        val b = UmUsageOverview(us, mapOf("p" to pkgDef), sessions.map(::lite), per, now)
        assertEquals(UmUserStatus.classify(a), UmUserStatus.classify(b))
        assertEquals(UmSessionHistory.dedupe(sessions).sumOf { it.uploadBytes + it.downloadBytes }, UmSessionHistory.dedupe(sessions.map(::lite)).sumOf { it.uploadBytes + it.downloadBytes })
    }

    @Test fun thousands_of_users_and_sessions_classify_consistently() {
        val us = users(3_000); val per = periods(us)
        val sessions = us.filterIndexed { i, _ -> i % 2 == 0 }.flatMap { u -> (1..3).map { lite(full(u.name, it)) } }   // 4500 جلسة
        val states = UmUserStatus.classify(UmUsageOverview(us, mapOf("p" to pkgDef), sessions, per, now))
        assertEquals(3_000, states.size)
        // المعطَّلون كلهم DISABLED (كل عاشر)؛ ولا مستخدم بلا حالة
        assertEquals(300, states.values.count { it == UserUsageState.DISABLED })
        // الجلسات للفهارس الزوجية (u1,u3,...): u3 (فهرس 2) له جلسات ولا فترة منتظرة ولا تعطيل → ليس UNUSED؛ u2 (فهرس 1) بلا جلسات → UNUSED
        assertTrue(states.getValue("u3") != UserUsageState.UNUSED)
        assertEquals(UserUsageState.UNUSED, states.getValue("u2"))
    }

    @Test fun stat_sources_state_which_numbers_need_the_session_history() {
        assertFalse(UsageStat.TOTAL_USERS.needsSessionHistory); assertFalse(UsageStat.DISABLED.needsSessionHistory)
        assertFalse(UsageStat.WAITING.needsSessionHistory); assertFalse(UsageStat.LIVE_NOW.needsSessionHistory)
        listOf(UsageStat.USED, UsageStat.UNUSED, UsageStat.EXHAUSTED, UsageStat.ACTIVE_TODAY, UsageStat.TOTAL_CONSUMPTION)
            .forEach { assertTrue(it.name, it.needsSessionHistory) }
    }
}
