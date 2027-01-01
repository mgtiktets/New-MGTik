package ps.mgtik.hotspot.data.userman

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UmV6AssignmentSourceTest {
    private fun row(vararg kv: Pair<String, String>) = JsonObject(kv.associate { it.first to JsonPrimitive(it.second) })

    @Test fun attribution_keepsOnlyTheUsersRows_caseInsensitive_andKeepsDuplicates() {
        val rows = listOf(row("user" to "Ali", "profile" to "1GB", "state" to "used"), row("user" to "ali", "profile" to "1GB", "state" to "waiting"), row("user" to "sam", "profile" to "2GB"))
        val a = UmV6AssignmentSource.attribute(rows, "ALI")
        assertTrue(a.attributable)
        assertEquals(2, a.rows.size)                       // نفس اسم الباقة سجلان مستقلان
    }

    @Test fun rowsWithoutUserField_areNotAttributable_andNeverAssignedToAnyone() {
        val a = UmV6AssignmentSource.attribute(listOf(row("profile" to "1GB", "state" to "used")), "ali")
        assertFalse(a.attributable)
        assertTrue(a.rows.isEmpty())
    }

    @Test fun usernameKeyIsAccepted_asAlternative() {
        assertEquals(1, UmV6AssignmentSource.attribute(listOf(row("username" to "ali", "profile" to "p")), "ali").rows.size)
    }

    @Test fun profileFieldRequired() {
        assertTrue(UmV6AssignmentSource.hasProfileField(listOf(row("user" to "a", "profile" to "p"))))
        assertFalse(UmV6AssignmentSource.hasProfileField(listOf(row("user" to "a", "state" to "used"))))
    }

    @Test fun candidates_useOnlyDiscoveredPaths_andNeverGuessUserProfile() {
        val c = UmV6AssignmentSource.candidatePaths(
            "/tool/user-manager", "/tool/user-manager/user",
            baseChildren = listOf("customer", "profile", "profile-limitation", "limitation", "user-profile", "session", "x-profile"),
            userChildren = listOf("print", "profile-state")
        )
        assertEquals("/tool/user-manager/user-profile", c.first())
        assertFalse("/tool/user-manager/profile" in c)
        assertFalse("/tool/user-manager/profile-limitation" in c)
        assertTrue("/tool/user-manager/user/profile-state" in c)
        assertTrue(c.size <= 6 && c.distinct().size == c.size)
        assertTrue(UmV6AssignmentSource.candidatePaths(
            "/tool/user-manager", "/tool/user-manager/user", emptyList(), emptyList()
        ).isEmpty())
    }
}
