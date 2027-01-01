package ps.mgtik.hotspot.domain.usecase

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import ps.mgtik.hotspot.domain.model.LocalUserRecord
import ps.mgtik.hotspot.domain.model.SystemClass
import ps.mgtik.hotspot.domain.model.UserRecordStatus
import ps.mgtik.hotspot.domain.model.UserSyncStatus
import ps.mgtik.hotspot.domain.model.UserUsageSnapshot
import ps.mgtik.hotspot.domain.model.UserUsageState
import java.time.Instant

class UserBulkRulesTest {
    private val t0 = Instant.parse("2026-11-01T00:00:00Z").toEpochMilli()
    private fun user(name: String, sync: UserSyncStatus = UserSyncStatus.SYNCED, status: UserRecordStatus = UserRecordStatus.ACTIVE,
                     cls: SystemClass = SystemClass.NORMAL, created: String = "2026-10-01T00:00:00Z") =
        LocalUserRecord(recordUuid = "id-$name", routerUsername = name, ownerId = "o", status = status, syncStatus = sync, createdAt = created, updatedAt = created, systemClass = cls)
    private fun snap(vararg names: String, at: Long = t0) =
        UserUsageSnapshot(states = names.associate { it.lowercase() to UserUsageState.ACTIVE }, activeToday = null, readAtMillis = at)

    @Test fun no_successful_read_means_nobody_is_missing_by_assumption() {
        assertTrue(MissingFromRouterRules.evaluate(listOf(user("a")), emptySet(), null).isEmpty())
    }

    @Test fun absent_from_fresh_read_is_missing_present_is_not() {
        val r = MissingFromRouterRules.evaluate(listOf(user("a"), user("b")), emptySet(), snap("B"))
        assertEquals(MissingReason.LAST_READ, r["id-a"])
        assertNull(r["id-b"]) // مطابقة الاسم غير حساسة لحالة الأحرف
    }

    @Test fun registry_and_read_agree_gives_strongest_reason_registry_alone_is_kept() {
        val both = MissingFromRouterRules.evaluate(listOf(user("a")), setOf("id-a"), snap("x"))
        assertEquals(MissingReason.REGISTRY_AND_READ, both["id-a"])
        val regOnly = MissingFromRouterRules.evaluate(listOf(user("a")), setOf("id-a"), null)
        assertEquals(MissingReason.REGISTRY, regOnly["id-a"])
    }

    @Test fun read_older_than_record_change_is_not_evidence() {
        val fresh = user("a", created = "2026-11-02T00:00:00Z") // أُنشئ بعد القراءة
        assertTrue(MissingFromRouterRules.evaluate(listOf(fresh), emptySet(), snap("x", at = t0)).isEmpty())
    }

    @Test fun unsynced_record_absent_from_router_is_not_created_not_deleted() {
        val r = MissingFromRouterRules.evaluate(listOf(user("a", sync = UserSyncStatus.PENDING)), emptySet(), snap("x"))
        assertEquals(MissingReason.NOT_CREATED, r["id-a"])
    }

    @Test fun bulk_actions_follow_single_card_rules() {
        val active = user("a"); val disabled = user("d", status = UserRecordStatus.DISABLED)
        val sub = user("s", cls = SystemClass.SUBSCRIPTION); val gone = user("g")
        assertTrue(BulkUserRules.applies(BulkUserAction.DISABLE, active, false, null))
        assertFalse(BulkUserRules.applies(BulkUserAction.ENABLE, active, false, null))
        assertTrue(BulkUserRules.applies(BulkUserAction.ENABLE, disabled, false, null))
        assertFalse(BulkUserRules.applies(BulkUserAction.DISABLE, sub, false, null)) // الاشتراك مستثنى
        assertFalse(BulkUserRules.applies(BulkUserAction.DISABLE, active, true, null)) // أمر معلّق
        assertFalse(BulkUserRules.applies(BulkUserAction.DISABLE, gone, false, MissingReason.LAST_READ))
        assertTrue(BulkUserRules.applies(BulkUserAction.REEXPORT, gone, false, MissingReason.REGISTRY))
        assertFalse(BulkUserRules.applies(BulkUserAction.REEXPORT, gone, false, MissingReason.NOT_CREATED))
        assertFalse(BulkUserRules.applies(BulkUserAction.DELETE_FROM_ROUTER, gone, false, MissingReason.REGISTRY))
        assertTrue(BulkUserRules.applies(BulkUserAction.ARCHIVE, gone, false, MissingReason.REGISTRY))
    }

    @Test fun absent_only_excludes_not_created_so_filter_count_matches_actions() {
        val pending = user("p", sync = UserSyncStatus.PENDING)
        val gone = user("g")
        val reasons = MissingFromRouterRules.evaluate(listOf(pending, gone), emptySet(), snap("x"))
        assertEquals(MissingReason.NOT_CREATED, reasons["id-p"])
        assertEquals(MissingReason.LAST_READ, reasons["id-g"])
        assertEquals(setOf("id-g"), MissingFromRouterRules.absentOnly(reasons).keys)
        assertFalse(MissingFromRouterRules.isAbsent(MissingReason.NOT_CREATED))
        assertFalse(MissingFromRouterRules.isAbsent(null))
        assertTrue(MissingFromRouterRules.isAbsent(MissingReason.REGISTRY))
    }
}
