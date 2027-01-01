package ps.mgtik.hotspot.domain.generation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import ps.mgtik.hotspot.domain.generation.HotspotGenerationPlanner.Field
import ps.mgtik.hotspot.domain.generation.HotspotGenerationPlanner.Options
import ps.mgtik.hotspot.domain.generation.HotspotGenerationPlanner.PasswordMode

class HotspotGenerationPlannerTest {

    private fun base(o: Options = Options()) = o.copy(profile = "p1")

    @Test fun serial_pads_digits_and_reports_range() {
        val p = HotspotGenerationPlanner.plan(base(Options(count = 3, prefix = "u", startSerial = 7, digits = 4)), emptySet())
        assertTrue(p.valid)
        assertEquals(listOf("u0007", "u0008", "u0009"), p.credentials.map { it.username })
        assertEquals("u0007", p.firstUsername); assertEquals("u0009", p.lastUsername)
    }

    @Test fun existing_names_are_skipped_case_insensitively_and_counted() {
        val p = HotspotGenerationPlanner.plan(base(Options(count = 3, prefix = "u", startSerial = 1, digits = 3)), setOf("U002"))
        assertEquals(listOf("u001", "u003", "u004"), p.credentials.map { it.username })
        assertEquals(1, p.skippedExisting)
    }

    @Test fun random_password_respects_type_and_length_and_differs_from_username() {
        val p = HotspotGenerationPlanner.plan(base(Options(count = 20, passwordType = PasswordType.NUMERIC_ONLY, passwordLength = 8)), emptySet())
        assertTrue(p.credentials.all { it.password.length == 8 && it.password.all(Char::isDigit) && it.password != it.username })
    }

    @Test fun fixed_password_is_applied_to_everyone() {
        val p = HotspotGenerationPlanner.plan(base(Options(count = 5, passwordMode = PasswordMode.FIXED, fixedPassword = "Abc12345")), emptySet())
        assertTrue(p.credentials.all { it.password == "Abc12345" })
    }

    @Test fun same_as_username_mode() {
        val p = HotspotGenerationPlanner.plan(base(Options(count = 5, passwordMode = PasswordMode.SAME_AS_USERNAME)), emptySet())
        assertTrue(p.credentials.all { it.password == it.username })
    }

    @Test fun random_usernames_use_requested_length_and_are_unique() {
        val p = HotspotGenerationPlanner.plan(base(Options(count = 50, userType = HotspotGeneration.UserType.ALPHANUMERIC, prefix = "ab", randomLength = 8)), emptySet())
        assertEquals(50, p.credentials.map { it.username.lowercase() }.toSet().size)
        assertTrue(p.credentials.all { it.username.length == 10 && it.username.startsWith("ab") })
    }

    @Test fun invalid_inputs_are_reported_per_field_and_nothing_is_generated() {
        val p = HotspotGenerationPlanner.plan(Options(count = 0, prefix = "bad prefix", digits = 2, startSerial = 500, passwordLength = 2, limitUptime = "xx", limitBytesTotal = "10Q"), emptySet())
        assertFalse(p.valid)
        assertTrue(p.credentials.isEmpty())
        listOf(Field.COUNT, Field.PROFILE, Field.PREFIX, Field.START, Field.PASSWORD_LENGTH, Field.LIMIT_UPTIME, Field.LIMIT_BYTES).forEach { assertTrue(it.name, it in p.errors) }
    }

    @Test fun count_over_limit_and_small_keyspace_are_rejected() {
        assertTrue(Field.COUNT in HotspotGenerationPlanner.plan(base(Options(count = GenerationRules.MAX_COUNT + 1)), emptySet()).errors)
        val small = HotspotGenerationPlanner.plan(base(Options(count = 1000, userType = HotspotGeneration.UserType.LETTERS, randomLength = 4)), emptySet())
        assertTrue(small.valid) // 24^4 = 331776 مساحة كافية
        val tiny = HotspotGenerationPlanner.plan(base(Options(count = 500, digits = 2)), emptySet())
        assertTrue(Field.SPACE in tiny.errors)
    }

    @Test fun bytes_parse_units() {
        assertEquals(500L * 1024 * 1024, HotspotGenerationPlanner.parseBytes("500M"))
        assertEquals(1024L, HotspotGenerationPlanner.parseBytes("1k"))
        assertEquals(12345L, HotspotGenerationPlanner.parseBytes("12345"))
        assertNull(HotspotGenerationPlanner.parseBytes("0")); assertNull(HotspotGenerationPlanner.parseBytes("5x"))
    }

    @Test fun valid_uptime_formats() {
        listOf("1d", "2h30m", "01:00:00", "30m").forEach { assertTrue(it, HotspotGenerationPlanner.plan(base(Options(limitUptime = it)), emptySet()).valid) }
    }

    @Test fun randomNumbers_generatesUniqueDigitsOfRequestedLength_andSkipsTaken() {
        val taken = (0..50).map { "u" + it.toString().padStart(3, '0') }.toSet()
        val p = HotspotGenerationPlanner.plan(base(Options(count = 400, prefix = "u", digits = 3, randomNumbers = true)), taken)
        assertTrue(p.valid)
        val names = p.credentials.map { it.username.lowercase() }
        assertEquals(400, names.toSet().size)
        assertTrue(names.all { it.length == 4 && it.drop(1).all(Char::isDigit) && it !in taken })
    }

    @Test fun randomNumbers_ignoresStartSerial_andChecksKeyspace() {
        assertTrue(HotspotGenerationPlanner.plan(base(Options(count = 5, digits = 4, startSerial = 0, randomNumbers = true)), emptySet()).valid)
        val tooSmall = HotspotGenerationPlanner.plan(base(Options(count = 60, digits = 2, randomNumbers = true)), emptySet())
        assertFalse(tooSmall.valid)
        assertTrue(Field.SPACE in tooSmall.errors)
    }

    @Test fun sequential_stillDefault_whenRandomNumbersOff() {
        val p = HotspotGenerationPlanner.plan(base(Options(count = 2, prefix = "u", startSerial = 5, digits = 3)), emptySet())
        assertEquals(listOf("u005", "u006"), p.credentials.map { it.username })
    }
}
