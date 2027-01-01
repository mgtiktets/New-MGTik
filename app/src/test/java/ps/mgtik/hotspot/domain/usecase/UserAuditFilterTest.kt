package ps.mgtik.hotspot.domain.usecase

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import ps.mgtik.hotspot.domain.model.AuditLog

class UserAuditFilterTest {

    @Test fun `exact username matches`() {
        assertTrue(UserAuditFilter.matches("Sessions of ali disconnected: 1", "ali", null))
    }

    @Test fun `case insensitive`() {
        assertTrue(UserAuditFilter.matches("Disabling user ALI now", "ali", null))
    }

    @Test fun `prefix and suffix of another username do not match`() {
        assertFalse(UserAuditFilter.matches("Sessions of ali2 disconnected", "ali", null))
        assertFalse(UserAuditFilter.matches("user khalid enabled", "ali", null))
        assertFalse(UserAuditFilter.matches("user x.ali enabled", "ali", null))
        assertFalse(UserAuditFilter.matches("user ali_2 enabled", "ali", null))
    }

    @Test fun `sentence ending punctuation still matches`() {
        assertTrue(UserAuditFilter.matches("Account disabled for ali.", "ali", null))
        assertTrue(UserAuditFilter.matches("user ali, disabled", "ali", null))
    }

    @Test fun `later occurrence is found after a rejected one`() {
        assertTrue(UserAuditFilter.matches("ali2 and ali", "ali", null))
    }

    @Test fun `record uuid matches literally`() {
        assertTrue(UserAuditFilter.matches("Disabling user record: 7f3a-uuid", "someone", "7f3a-uuid"))
        assertFalse(UserAuditFilter.matches("Disabling user record: 7f3a-uuid", "someone", null))
    }

    @Test fun `blank username never matches`() {
        assertFalse(UserAuditFilter.matches("anything", " ", null))
    }

    @Test fun `filter keeps order and applies limit`() {
        val logs = (1..5).map { AuditLog(action = "A$it", detail = "user ali op $it", userId = "u") } +
            AuditLog(action = "X", detail = "user ali2", userId = "u")
        val out = UserAuditFilter.filter(logs, "ali", null, 3)
        assertEquals(listOf("A1", "A2", "A3"), out.map { it.action })
    }
}
