package ps.mgtik.hotspot.data.userman

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import ps.mgtik.hotspot.core.result.AppResult

class ReadTagInvalidationTest {
    private var clock = 1_000L
    private fun coordinator() = RouterReadCoordinator(CoroutineScope(SupervisorJob() + Dispatchers.Default)) { clock }

    private suspend fun RouterReadCoordinator.load(key: String, tags: Set<ReadTag>) = read(key, 60_000, tags = tags) { AppResult.Success(1) }
    private fun RouterReadCoordinator.fresh(key: String) = info(key)!!.fresh

    // ---- تعيين المسارات → وسوم (اللهجتان) ----
    private val v6 = UserManV6Dialect()
    private val v7 = UserManV7Dialect()

    @Test fun user_and_session_paths_map_to_users_and_sessions() {
        val expected = setOf(ReadTag.USERS, ReadTag.SESSIONS)
        assertEquals(expected, v6.writeTags("/tool/user-manager/user")); assertEquals(expected, v7.writeTags("/user-manager/user"))
        assertEquals(expected, v6.writeTags("/tool/user-manager/session")); assertEquals(expected, v7.writeTags("/user-manager/session"))
    }

    @Test fun profile_limitation_and_link_paths_map_to_profiles_only() {
        val expected = setOf(ReadTag.PROFILES)
        for (p in listOf("/tool/user-manager/profile", "/tool/user-manager/profile/limitation", "/tool/user-manager/profile/profile-limitation"))
            assertEquals(p, expected, v6.writeTags(p))
        for (p in listOf("/user-manager/profile", "/user-manager/limitation", "/user-manager/profile-limitation"))
            assertEquals(p, expected, v7.writeTags(p))
    }

    @Test fun nas_router_path_invalidates_nothing() {
        assertEquals(emptySet<ReadTag>(), v6.writeTags("/tool/user-manager/router"))
        assertEquals(emptySet<ReadTag>(), v7.writeTags("/user-manager/router"))
    }

    @Test fun unknown_paths_are_null_so_everything_is_invalidated() {
        // database/load يستبدل كل شيء، وhotspot/radius خارج UM: لا يُعلَن لها أثر محدد
        for (p in listOf("/user-manager/database/load", "/tool/user-manager/database/save", "/system", "/ip/hotspot/active", "", "/user-manager/unknown"))
            assertNull(p, v7.writeTags(p))
        assertNull(v6.writeTags("/tool/user-manager/database/load"))
    }

    @Test fun v6_path_is_not_recognised_by_v7_and_vice_versa() {
        assertNull(v7.writeTags("/tool/user-manager/user")); assertNull(v6.writeTags("/user-manager/user"))
    }

    // ---- سلوك المنسّق ----
    @Test fun profile_write_spares_live_but_invalidates_overview_and_user() = runBlocking {
        val c = coordinator()
        c.load("r|overview", ReadTags.OVERVIEW); c.load("r|live", ReadTags.LIVE); c.load("r|user|a", ReadTags.USER)
        c.invalidateTags("r|", setOf(ReadTag.PROFILES))
        assertFalse(c.fresh("r|overview")); assertFalse(c.fresh("r|user|a")); assertTrue(c.fresh("r|live"))
    }

    @Test fun user_write_invalidates_all_three() = runBlocking {
        val c = coordinator()
        c.load("r|overview", ReadTags.OVERVIEW); c.load("r|live", ReadTags.LIVE); c.load("r|user|a", ReadTags.USER)
        c.invalidateTags("r|", setOf(ReadTag.USERS, ReadTag.SESSIONS))
        assertFalse(c.fresh("r|overview")); assertFalse(c.fresh("r|live")); assertFalse(c.fresh("r|user|a"))
    }

    @Test fun empty_tags_invalidate_nothing_and_undeclared_reads_are_always_invalidated() = runBlocking {
        val c = coordinator()
        c.load("r|declared", setOf(ReadTag.SESSIONS)); c.load("r|undeclared", emptySet())
        c.invalidateTags("r|", emptySet())
        assertTrue(c.fresh("r|declared")); assertTrue(c.fresh("r|undeclared"))
        c.invalidateTags("r|", setOf(ReadTag.PROFILES))
        assertTrue(c.fresh("r|declared")); assertFalse(c.fresh("r|undeclared"))
    }

    @Test fun invalidation_is_scoped_to_one_router_prefix() = runBlocking {
        val c = coordinator()
        c.load("r1|live", ReadTags.LIVE); c.load("r2|live", ReadTags.LIVE)
        c.invalidateTags("r1|", setOf(ReadTag.SESSIONS))
        assertFalse(c.fresh("r1|live")); assertTrue(c.fresh("r2|live"))
    }

    @Test fun read_started_before_a_tag_invalidation_is_not_served_as_fresh() = runBlocking {
        val c = coordinator(); val gate = kotlinx.coroutines.CompletableDeferred<Unit>()
        val d = async { c.read("r|live", 60_000, tags = ReadTags.LIVE) { gate.await(); AppResult.Success(1) } }
        kotlinx.coroutines.delay(100)
        c.invalidateTags("r|", setOf(ReadTag.USERS))
        gate.complete(Unit); d.await()
        assertFalse(c.fresh("r|live"))
    }
}
