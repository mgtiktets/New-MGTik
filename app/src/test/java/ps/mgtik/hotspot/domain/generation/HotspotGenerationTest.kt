package ps.mgtik.hotspot.domain.generation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HotspotGenerationTest {

    private fun ok(r: HotspotGeneration.Result) = (r as HotspotGeneration.Result.Ok).credentials

    @Test
    fun numeric_sequence_continues_from_start_and_skips_taken() {
        val rows = ok(
            HotspotGeneration.generate("user1001", 3, HotspotGeneration.UserType.NUMERIC, PasswordType.NUMERIC_ONLY, 6, "", setOf("USER1002"))
        )
        assertEquals(listOf("user1001", "user1003", "user1004"), rows.map { it.username })
        assertTrue(rows.all { it.password.length == 6 && it.password.all(Char::isDigit) })
    }

    @Test
    fun letters_use_prefix_and_same_as_username_password() {
        val rows = ok(HotspotGeneration.generate("ab-", 20, HotspotGeneration.UserType.LETTERS, PasswordType.SAME_AS_USERNAME, 0, "", emptySet()))
        assertEquals(20, rows.map { it.username }.toSet().size)
        assertTrue(rows.all { it.username.startsWith("ab-") && it.password == it.username })
    }

    @Test
    fun invalid_input_returns_error_codes() {
        fun err(r: HotspotGeneration.Result) = (r as HotspotGeneration.Result.Error).code
        val t = HotspotGeneration.UserType.NUMERIC
        assertEquals(GenerationRules.ERR_COUNT_INVALID, err(HotspotGeneration.generate("u1", 0, t, PasswordType.NUMERIC_ONLY, 6, "", emptySet())))
        assertEquals(GenerationRules.ERR_COUNT_LIMIT_EXCEEDED, err(HotspotGeneration.generate("u1", 5001, t, PasswordType.NUMERIC_ONLY, 6, "", emptySet())))
        assertEquals(GenerationRules.ERR_PASSWORD_LENGTH_INVALID, err(HotspotGeneration.generate("u1", 1, t, PasswordType.NUMERIC_ONLY, 2, "", emptySet())))
        assertEquals(GenerationRules.ERR_PREFIX_INVALID, err(HotspotGeneration.generate("ب1", 1, t, PasswordType.NUMERIC_ONLY, 6, "", emptySet())))
        assertEquals(GenerationRules.ERR_KEYSPACE_TOO_SMALL, err(HotspotGeneration.generate("u98", 5, t, PasswordType.NUMERIC_ONLY, 6, "", emptySet())))
    }

    @Test
    fun txt_has_header_columns_and_one_row_per_user() {
        val txt = HotspotGeneration.toTxt("default", "batch1", listOf(GeneratedCredential("a1", "p1"), GeneratedCredential("a2", "p2")))
        val lines = txt.trimEnd().split("\n")
        assertEquals(4, lines.size)
        assertTrue(lines[0].contains("default") && lines[0].contains("batch1"))
        assertEquals("username\tpassword", lines[1])
        assertEquals("a1\tp1", lines[2])
    }
}
