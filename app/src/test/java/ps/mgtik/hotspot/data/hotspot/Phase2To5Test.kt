package ps.mgtik.hotspot.data.hotspot

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import ps.mgtik.hotspot.data.local.entity.HotspotArchiveEntity
import ps.mgtik.hotspot.domain.generation.HotspotGenerationPlanner
import ps.mgtik.hotspot.domain.generation.RunStatus
import ps.mgtik.hotspot.domain.generation.UserCreateRules
import ps.mgtik.hotspot.ui.viewmodel.ArchiveQuery

class Phase2To5Test {
    private val archived = HotspotArchiveEntity(
        "a", "r:1", "*1", "ali", "p", "gold", null, true, null, null, null, null, null, 0L,
        """{"disabled":"true","email":"a@b.c","bytes-in":"9"}""", null, "SINGLE", "DELETED", 1L
    )

    @Test fun restore_sends_config_fields_but_never_counters() {
        val attrs = RestoreDraft.from(archived).toAttrs()
        assertEquals("yes", attrs["disabled"])
        assertEquals("a@b.c", attrs["email"])
        assertTrue("bytes-in" !in attrs && "limit-bytes-total" !in attrs)
    }

    @Test fun batch_outcomes() {
        assertEquals(BatchOutcome.SUCCESS, BatchLogRecorder.outcome(2, 2, 0, RunStatus.COMPLETED.name))
        assertEquals(BatchOutcome.FAILED, BatchLogRecorder.outcome(2, 0, 0, RunStatus.COMPLETED.name))
        assertEquals(BatchOutcome.INCOMPLETE, BatchLogRecorder.outcome(2, 1, 1, RunStatus.COMPLETED.name))
        assertEquals(BatchOutcome.INCOMPLETE, BatchLogRecorder.outcome(2, 0, 2, RunStatus.RUNNING.name))
    }

    @Test fun create_form_rejects_duplicate_name_and_bad_values() {
        val errors = UserCreateRules.validate(
            "Ali", HotspotGenerationPlanner.Options(profile = "gone", limitUptime = "x"), "", "", "zz", "300.1.1.1",
            setOf("ali"), setOf("gold")
        )
        assertEquals(UserCreateRules.Problem.DUPLICATE, errors[UserCreateRules.Field.NAME])
        assertEquals(UserCreateRules.Problem.UNKNOWN_PROFILE, errors[UserCreateRules.Field.PROFILE])
        assertEquals(5, errors.size)
    }

    @Test fun search_terms_escape_wildcards() {
        assertEquals(listOf("%a\\_b%", "%%", "%%"), ArchiveQuery("a_b").terms())
    }
}
