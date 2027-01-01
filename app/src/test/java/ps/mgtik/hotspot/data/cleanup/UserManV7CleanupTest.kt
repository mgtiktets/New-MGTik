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
import ps.mgtik.hotspot.core.network.RouterConnectionType
import ps.mgtik.hotspot.data.userman.UmUsageOverview
import ps.mgtik.hotspot.data.userman.UmUser
import ps.mgtik.hotspot.data.userman.UserManV7Dialect
import ps.mgtik.hotspot.domain.cleanup.CleanupProtection
import ps.mgtik.hotspot.domain.cleanup.CleanupTarget
import ps.mgtik.hotspot.domain.cleanup.CleanupField
import ps.mgtik.hotspot.domain.cleanup.CleanupDataset
import ps.mgtik.hotspot.domain.cleanup.CleanupItem
import ps.mgtik.hotspot.domain.cleanup.ItemOutcome
import ps.mgtik.hotspot.domain.cleanup.OutcomeKind
import ps.mgtik.hotspot.domain.cleanup.SubscriptionEvidence
import ps.mgtik.hotspot.data.userman.CleanupDatasetBuilder
import ps.mgtik.hotspot.domain.umengine.ProfileState

private class FakeUmV7CleanupApi : RouterApi {
    override val kind = RouterConnectionType.API
    override val port = 8728
    val tables = mutableMapOf<String, MutableList<MutableMap<String, String>>>()

    fun table(path: String) = tables.getOrPut(path) { mutableListOf() }

    override suspend fun print(path: String, query: Map<String, String>, props: List<String>): List<JsonObject> =
        table(path).filter { row -> query.all { (key, value) -> row[key] == value } }
            .map { row -> JsonObject(row.mapValues { JsonPrimitive(it.value) }) }

    override suspend fun add(path: String, attrs: Map<String, Any?>) {
        table(path) += attrs.mapValues { it.value.toString() }.toMutableMap()
    }

    override suspend fun set(path: String, ref: String, attrs: Map<String, Any?>) = Unit

    override suspend fun remove(path: String, ref: String): Boolean =
        table(path).removeAll { it[".id"] == ref }

    override suspend fun action(path: String, action: String, ref: String?) = Unit
    override suspend fun command(path: String, attrs: Map<String, Any?>) = Unit
    override fun close() = Unit
}

class UserManV7CleanupTest {
    @Test fun deleteUsers_removesV7AssignmentsAndUserOnlyAfterArchive() = runBlocking {
        val api = FakeUmV7CleanupApi()
        api.table("/user-manager/user") += mutableMapOf(
            ".id" to "*user1", "name" to "alice", "disabled" to "false", "comment" to "old"
        )
        api.table("/user-manager/user-profile") += mutableMapOf(
            ".id" to "*assignment1", "user" to "alice", "profile" to "gold", "state" to "used"
        )
        val dialect = UserManV7Dialect()
        val user = UmUser("*user1", "alice", false, "gold", "old", null)
        val preview = CleanupDatasetBuilder.users(
            UmUsageOverview(listOf(user), emptyMap(), emptyList(), emptyMap(), null),
            CleanupProtection(),
            System.currentTimeMillis(),
            mapOf("alice" to SubscriptionEvidence.ENDED),
            preferAssignmentEvidence = true
        )
        val outcomes = linkedMapOf<String, ItemOutcome>()
        var archived = false

        val lost = UmCleanupOps.deleteUsers(api, dialect, preview.items, outcomes) {
            archived = true
        }

        assertFalse(lost)
        assertTrue(archived)
        assertEquals(OutcomeKind.DELETED, outcomes["alice"]?.kind)
        assertTrue(api.table("/user-manager/user").isEmpty())
        assertTrue(api.table("/user-manager/user-profile").isEmpty())
    }

    @Test fun v7PreviewUsesAssignmentStateInsteadOfLastProfileAsCurrent() {
        val user = UmUser("*user1", "alice", false, "gold", "old", null)
        val dataset = CleanupDatasetBuilder.users(
            UmUsageOverview(listOf(user), emptyMap(), emptyList(), emptyMap(), null),
            CleanupProtection(),
            System.currentTimeMillis(),
            mapOf("alice" to SubscriptionEvidence.ENDED),
            preferAssignmentEvidence = true
        )
        val item = dataset.items.single()
        assertEquals("EXPIRED", item.state(CleanupField.USER_STATE))
        assertNull(item.protectedReason)
    }

    @Test fun deleteUsers_v7UnknownSubscriptionStateIsProtected() = runBlocking {
        val api = FakeUmV7CleanupApi()
        api.table("/user-manager/user") += mutableMapOf(
            ".id" to "*user1", "name" to "alice", "disabled" to "false", "comment" to "old"
        )
        api.table("/user-manager/user-profile") += mutableMapOf(
            ".id" to "*assignment1", "user" to "alice", "profile" to "gold", "state" to "future-state"
        )
        val dialect = UserManV7Dialect()
        val user = UmUser("*user1", "alice", false, "gold", "old", null)
        val preview = CleanupDatasetBuilder.users(
            UmUsageOverview(listOf(user), emptyMap(), emptyList(), emptyMap(), null),
            CleanupProtection(),
            System.currentTimeMillis(),
            mapOf("alice" to SubscriptionEvidence.UNKNOWN),
            preferAssignmentEvidence = true
        )
        val outcomes = linkedMapOf<String, ItemOutcome>()
        var archived = false

        UmCleanupOps.deleteUsers(api, dialect, preview.items, outcomes) { archived = true }

        assertEquals(OutcomeKind.SKIPPED_PROTECTED, outcomes["alice"]?.kind)
        assertFalse(archived)
        assertEquals(1, api.table("/user-manager/user").size)
        assertEquals(1, api.table("/user-manager/user-profile").size)
    }
}
