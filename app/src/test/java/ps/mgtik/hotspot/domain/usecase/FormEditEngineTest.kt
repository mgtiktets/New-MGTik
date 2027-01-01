package ps.mgtik.hotspot.domain.usecase

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import ps.mgtik.hotspot.domain.usecase.HotspotEditSpecs.P
import ps.mgtik.hotspot.domain.usecase.HotspotEditSpecs.U

class FormEditEngineTest {
    private val user = HotspotEditSpecs.USER
    private val profile = HotspotEditSpecs.PROFILE

    private val userOrig = mapOf(
        U.NAME to "u1", U.PASSWORD to "pw", U.PROFILE to "gold", U.COMMENT to "c", U.SERVER to "all",
        U.ADDRESS to "0.0.0.0", U.MAC to "00:00:00:00:00:00", U.LIMIT_TOTAL to "", U.LIMIT_UPTIME to "0s"
    )

    @Test fun no_edit_means_no_changes_and_empty_payload() {
        assertTrue(FormEditEngine.changedIds(user, userOrig, userOrig).isEmpty())
        assertTrue(FormEditEngine.payload(user, userOrig, userOrig).isEmpty())
        assertTrue(FormEditEngine.validate(user, userOrig, userOrig).isEmpty())
    }

    @Test fun whitespace_and_unset_aliases_are_not_changes() {
        val cur = userOrig + mapOf(U.COMMENT to " c ", U.ADDRESS to "", U.LIMIT_UPTIME to "0", U.MAC to "00-00-00-00-00-00")
        assertTrue(FormEditEngine.changedIds(user, userOrig, cur).isEmpty())
    }

    @Test fun only_changed_fields_are_sent_and_untouched_empty_ones_never_are() {
        val p = FormEditEngine.payload(user, userOrig, userOrig + (U.COMMENT to "new"))
        assertEquals(mapOf("comment" to "new"), p)
    }

    @Test fun cleared_fields_use_router_safe_values() {
        val orig = userOrig + mapOf(U.ADDRESS to "10.0.0.5", U.MAC to "AA:BB:CC:DD:EE:FF", U.LIMIT_TOTAL to "1000", U.COMMENT to "x", U.SERVER to "hs1", U.LIMIT_UPTIME to "1d")
        val cur = orig + mapOf(U.ADDRESS to "", U.MAC to "", U.LIMIT_TOTAL to "", U.COMMENT to "", U.SERVER to "", U.LIMIT_UPTIME to "")
        val p = FormEditEngine.payload(user, orig, cur)
        assertEquals("0.0.0.0", p["address"]); assertEquals("00:00:00:00:00:00", p["mac-address"])
        assertEquals("0", p["limit-bytes-total"]); assertEquals("", p["comment"]); assertEquals("all", p["server"]); assertEquals("0s", p["limit-uptime"])
    }

    @Test fun mac_is_normalised_before_comparison_and_sending() {
        val orig = userOrig + (U.MAC to "AA:BB:CC:DD:EE:FF")
        assertTrue(FormEditEngine.changedIds(user, orig, orig + (U.MAC to "aa-bb-cc-dd-ee-ff")).isEmpty())
        assertEquals("11:22:33:44:55:66", FormEditEngine.payload(user, orig, orig + (U.MAC to "11-22-33-44-55-66"))["mac-address"])
    }

    @Test fun validation_checks_changed_fields_only() {
        val orig = userOrig + (U.ADDRESS to "weird-router-value")
        assertTrue(FormEditEngine.validate(user, orig, orig + (U.COMMENT to "ok")).isEmpty())
        val bad = orig + mapOf(U.ADDRESS to "300.1.1.1", U.MAC to "zz", U.LIMIT_TOTAL to "12x", U.EMAIL to "nope", U.LIMIT_UPTIME to "abc")
        val v = FormEditEngine.validate(user, orig, bad)
        assertEquals(FieldProblem.IP_FORMAT, v[U.ADDRESS]); assertEquals(FieldProblem.MAC_FORMAT, v[U.MAC])
        assertEquals(FieldProblem.BYTES_FORMAT, v[U.LIMIT_TOTAL]); assertEquals(FieldProblem.EMAIL_FORMAT, v[U.EMAIL])
        assertEquals(FieldProblem.TIME_FORMAT, v[U.LIMIT_UPTIME])
    }

    @Test fun profile_reference_is_required_and_must_exist_when_known() {
        val ctx = FormEditEngine.Context(knownProfiles = setOf("gold", "silver"))
        assertEquals(FieldProblem.REQUIRED, FormEditEngine.validate(user, userOrig, userOrig + (U.PROFILE to ""), ctx)[U.PROFILE])
        assertEquals(FieldProblem.UNKNOWN_PROFILE, FormEditEngine.validate(user, userOrig, userOrig + (U.PROFILE to "x"), ctx)[U.PROFILE])
        assertNull(FormEditEngine.validate(user, userOrig, userOrig + (U.PROFILE to "silver"), ctx)[U.PROFILE])
        // قائمة غير مقروءة بعد: لا تحقق من المرجع
        assertNull(FormEditEngine.validate(user, userOrig, userOrig + (U.PROFILE to "x"))[U.PROFILE])
    }

    @Test fun password_may_be_emptied_and_is_not_trimmed() {
        assertEquals(mapOf("password" to ""), FormEditEngine.payload(user, userOrig, userOrig + (U.PASSWORD to "")))
        assertEquals(" a b ", FormEditEngine.payload(user, userOrig, userOrig + (U.PASSWORD to " a b "))["password"])
    }

    @Test fun fields_without_a_valid_empty_value_cannot_be_cleared() {
        val orig = mapOf(P.SHARED to "1", P.AUTOREFRESH to "1m", P.ADD_MAC_COOKIE to "yes", P.IDLE to "5m", P.POOL to "pool1", P.RATE to "1M/1M")
        val cur = orig + mapOf(P.SHARED to "", P.AUTOREFRESH to "", P.ADD_MAC_COOKIE to "", P.IDLE to "", P.POOL to "", P.RATE to "")
        val v = FormEditEngine.validate(profile, orig, cur)
        assertEquals(FieldProblem.CANNOT_BE_EMPTY, v[P.SHARED]); assertEquals(FieldProblem.CANNOT_BE_EMPTY, v[P.AUTOREFRESH])
        assertEquals(FieldProblem.CANNOT_BE_EMPTY, v[P.ADD_MAC_COOKIE])
        assertTrue(P.IDLE !in v && P.POOL !in v && P.RATE !in v)
        val p = FormEditEngine.payload(profile, orig, cur)
        assertEquals("none", p["idle-timeout"]); assertEquals("none", p["address-pool"]); assertEquals("", p["rate-limit"])
        assertTrue("shared-users" !in p && "status-autorefresh" !in p && "add-mac-cookie" !in p)
    }

    @Test fun new_item_validates_name_and_everything() {
        val ctx = FormEditEngine.Context(isNew = true, existingNames = setOf("Gold"))
        val empty = FormEditEngine.validate(profile, emptyMap(), mapOf(P.NAME to ""), ctx)
        assertEquals(FieldProblem.REQUIRED, empty[P.NAME])
        assertEquals(FieldProblem.DUPLICATE, FormEditEngine.validate(profile, emptyMap(), mapOf(P.NAME to "gold"), ctx)[P.NAME])
        assertEquals(FieldProblem.RATE_FORMAT, FormEditEngine.validate(profile, emptyMap(), mapOf(P.NAME to "n", P.RATE to "abc"), ctx)[P.RATE])
    }

    @Test fun name_is_never_edited_on_existing_items() {
        val orig = mapOf(P.NAME to "a")
        assertTrue(FormEditEngine.changedIds(profile, orig, mapOf(P.NAME to "b")).isEmpty())
        assertTrue(FormEditEngine.payload(profile, orig, mapOf(P.NAME to "b")).isEmpty())
    }

    @Test fun rejection_is_mapped_to_the_right_field() {
        fun f(msg: String) = RouterRejectionParser.parse(msg, user).fieldId
        assertEquals(U.ADDRESS, f("invalid value for argument address"))
        assertEquals(U.MAC, f("invalid value for argument mac-address"))
        assertEquals(U.LIMIT_TOTAL, f("invalid value of limit-bytes-total, integer required"))
        assertEquals(U.PROFILE, f("input does not match any value of profile"))
        assertEquals(U.NAME, f("failure: already have such user"))
        assertNull(f("some unrelated failure"))
        assertEquals("address-pool", "address-pool") // sanity
        assertEquals(P.POOL, RouterRejectionParser.parse("input does not match any value of address-pool", profile).fieldId)
        assertTrue(RouterRejectionParser.parse("no such item", user).itemMissing)
    }
}
