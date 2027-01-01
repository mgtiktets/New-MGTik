package ps.mgtik.hotspot.domain.cleanup

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CleanupSectionsTest {
    private fun item(name: String, profile: String?) = CleanupItem(
        CleanupTarget.HOTSPOT_USERS, name, name, name,
        buildMap {
            put(CleanupField.HS_USER_NAME, CleanupValue.Text(name))
            profile?.let { put(CleanupField.HS_USER_PROFILE, CleanupValue.Text(it)) }
        }
    )

    private fun draft(id: Int, field: CleanupField, op: CleanupOp, text: String, group: DraftGroup) =
        ConditionDraft(id, field, op, text, group = group)

    private val drafts = listOf(
        draft(1, CleanupField.HS_USER_NAME, CleanupOp.CONTAINS, "u", DraftGroup.ALL),
        draft(2, CleanupField.HS_USER_NAME, CleanupOp.CONTAINS, "1", DraftGroup.ANY),
        draft(3, CleanupField.HS_USER_NAME, CleanupOp.CONTAINS, "2", DraftGroup.ANY),
        draft(4, CleanupField.HS_USER_PROFILE, CleanupOp.EQ, "vip", DraftGroup.EXCLUDE)
    )

    @Test fun allAnyExclude_andUnknownIsExcluded() {
        val filter = CleanupDrafts.build(FilterLogic.AND, drafts).filter
        val data = CleanupDataset(
            CleanupTarget.HOTSPOT_USERS,
            listOf(item("u1", "std"), item("u2", "vip"), item("u12", null), item("u3", "std")),
            0, null, 0L
        )
        val p = CleanupFilterEngine.preview(data, filter)
        assertEquals(listOf("u1", "u2", "u12"), p.matched.map { it.key })
        assertEquals(listOf("u1"), p.eligible.map { it.key })
    }

    @Test fun sectionsRoundTrip_andDeeperNestingIsRefused() {
        val filter = CleanupDrafts.build(FilterLogic.AND, drafts).filter
        assertEquals(drafts.map { it.group }, CleanupDrafts.sectionsOf(filter)!!.map { it.first })
        assertNull(CleanupDrafts.sectionsOf(FilterGroup(FilterLogic.OR, groups = listOf(filter))))
    }
}
