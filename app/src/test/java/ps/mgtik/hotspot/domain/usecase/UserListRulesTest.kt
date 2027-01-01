package ps.mgtik.hotspot.domain.usecase

import org.junit.Assert.assertEquals
import org.junit.Test
import ps.mgtik.hotspot.domain.model.LocalUserRecord
import ps.mgtik.hotspot.domain.model.SystemClass
import ps.mgtik.hotspot.domain.model.UserUsageSnapshot
import ps.mgtik.hotspot.domain.model.UserUsageState

class UserListRulesTest {
    private fun u(id: String, name: String, owner: String = "o1", cls: SystemClass = SystemClass.NORMAL, created: String = "2026-01-01") =
        LocalUserRecord(recordUuid = id, routerUsername = name, ownerId = owner, createdAt = created, systemClass = cls)

    private val users = listOf(
        u("1", "Ali01", "o1", created = "2026-01-02"),
        u("2", "sara", "o2", SystemClass.SUBSCRIPTION, "2026-01-03"),
        u("3", "omar", "o1", created = "2026-01-01")
    )
    private val names = mapOf("o1" to "Mohammad", "o2" to "Layla")
    private fun filter(q: String = "", cls: Set<String> = emptySet(), st: Set<String> = emptySet(), owners: Set<String> = emptySet(),
                       label: (LocalUserRecord) -> String? = { null }) =
        UserListRules.filterManaged(users, q, cls, st, owners, label, names).map { it.recordUuid }

    @Test fun empty_query_and_filters_return_everyone() = assertEquals(listOf("1", "2", "3"), filter())
    @Test fun search_matches_username_ignoring_case() = assertEquals(listOf("1"), filter("ali"))
    @Test fun search_matches_owner_name_and_owner_id() {
        assertEquals(listOf("2"), filter("layla"))
        assertEquals(listOf("1", "3"), filter("O1"))
    }
    @Test fun query_is_trimmed() = assertEquals(listOf("3"), filter("  omar "))
    @Test fun class_and_owner_filters_combine_with_and() {
        assertEquals(listOf("2"), filter(cls = setOf("SUBSCRIPTION")))
        assertEquals(emptyList<String>(), filter(cls = setOf("SUBSCRIPTION"), owners = setOf("o1")))
    }
    @Test fun explicit_status_filter_excludes_unlabelled_users() {
        val label = { r: LocalUserRecord -> if (r.recordUuid == "1") "LIVE" else null }
        assertEquals(listOf("1"), filter(st = setOf("LIVE"), label = label))
    }
    @Test fun sort_by_name_or_newest_first() {
        assertEquals(listOf("1", "3", "2"), UserListRules.sort(users, byName = true).map { it.recordUuid })
        assertEquals(listOf("2", "1", "3"), UserListRules.sort(users, byName = false).map { it.recordUuid })
    }

    private val snap = UserUsageSnapshot(
        states = mapOf("ali01" to UserUsageState.EXPIRED, "sara" to UserUsageState.ACTIVE, "omar" to UserUsageState.UNUSED),
        activeToday = setOf("sara"), readAtMillis = 1L
    )

    @Test fun stat_filter_without_snapshot_hides_nobody() {
        assertEquals(true, UserListRules.matchesStat("EXPIRED", "Ali01", null))
        assertEquals(true, UserListRules.matchesStat(null, "Ali01", snap))
    }

    @Test fun stat_filter_with_snapshot_matches_by_trimmed_lowercase_name() {
        assertEquals(true, UserListRules.matchesStat("EXPIRED", " Ali01 ", snap))
        assertEquals(false, UserListRules.matchesStat("EXPIRED", "sara", snap))
        assertEquals(true, UserListRules.matchesStat("ACTIVE_TODAY", "sara", snap))
        assertEquals(false, UserListRules.matchesStat("ACTIVE_TODAY", "omar", snap))
        assertEquals(true, UserListRules.matchesStat("UNUSED", "omar", snap))
    }
}
