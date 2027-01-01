package ps.mgtik.hotspot.domain.cleanup

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CleanupFilterEngineTest {

    private fun user(name: String, profile: String? = null, state: String? = null, bytes: Long? = null, age: Long? = null, seen: Long? = null) =
        CleanupItem(
            CleanupTarget.USERS, name.lowercase(), "*$name", name,
            buildMap {
                put(CleanupField.USER_USERNAME, CleanupValue.Text(name))
                profile?.let { put(CleanupField.USER_PROFILE, CleanupValue.Text(it)) }
                state?.let { put(CleanupField.USER_STATE, CleanupValue.State(it)) }
                bytes?.let { put(CleanupField.USER_TOTAL_BYTES, CleanupValue.Num(it)) }
                age?.let { put(CleanupField.USER_LAST_SEEN_AGE, CleanupValue.Num(it)) }
                seen?.let { put(CleanupField.USER_LAST_SEEN, CleanupValue.Num(it)) }
            }
        )

    private fun c(f: CleanupField, op: CleanupOp, v: String) = FilterCondition(f, op, v)
    private fun and(vararg c: FilterCondition) = FilterGroup(FilterLogic.AND, c.toList())
    private fun or(vararg c: FilterCondition) = FilterGroup(FilterLogic.OR, c.toList())

    @Test fun emptyFilterMatchesNothing_andIsInvalid() {
        val u = user("a")
        assertFalse(CleanupFilterEngine.matches(u, FilterGroup()))
        assertEquals(FilterIssue.Code.EMPTY_FILTER, CleanupFilterEngine.validate(CleanupTarget.USERS, FilterGroup()).single().code)
    }

    @Test fun andRequiresAll_orRequiresAny() {
        val u = user("a", state = "EXPIRED", bytes = 10)
        val expired = c(CleanupField.USER_STATE, CleanupOp.EQ, "EXPIRED")
        val big = c(CleanupField.USER_TOTAL_BYTES, CleanupOp.GT, "100")
        assertFalse(CleanupFilterEngine.matches(u, and(expired, big)))
        assertTrue(CleanupFilterEngine.matches(u, or(expired, big)))
    }

    @Test fun nestedGroups() {
        val u = user("a", state = "EXPIRED", bytes = 10)
        val g = FilterGroup(
            FilterLogic.AND,
            listOf(c(CleanupField.USER_STATE, CleanupOp.EQ, "EXPIRED")),
            listOf(or(c(CleanupField.USER_TOTAL_BYTES, CleanupOp.GT, "100"), c(CleanupField.USER_USERNAME, CleanupOp.CONTAINS, "A")))
        )
        assertTrue(CleanupFilterEngine.matches(u, g))
        assertTrue(CleanupFilterEngine.validate(CleanupTarget.USERS, g).isEmpty())
    }

    @Test fun missingValueNeverMatches_evenForNegativeOps() {
        val u = user("a") // لا ملف ولا حالة
        assertFalse(CleanupFilterEngine.matches(u, and(c(CleanupField.USER_PROFILE, CleanupOp.NEQ, "gold"))))
        assertFalse(CleanupFilterEngine.matches(u, and(c(CleanupField.USER_PROFILE, CleanupOp.NOT_CONTAINS, "x"))))
        assertFalse(CleanupFilterEngine.matches(u, and(c(CleanupField.USER_STATE, CleanupOp.NEQ, "ACTIVE"))))
        assertFalse(CleanupFilterEngine.matches(u, and(c(CleanupField.USER_TOTAL_BYTES, CleanupOp.LT, "5"))))
    }

    @Test fun textIsCaseInsensitive() {
        val u = user("Ahmed", profile = "Gold-30")
        assertTrue(CleanupFilterEngine.matches(u, and(c(CleanupField.USER_USERNAME, CleanupOp.EQ, "ahmed"))))
        assertTrue(CleanupFilterEngine.matches(u, and(c(CleanupField.USER_PROFILE, CleanupOp.CONTAINS, "GOLD"))))
        assertFalse(CleanupFilterEngine.matches(u, and(c(CleanupField.USER_PROFILE, CleanupOp.NOT_CONTAINS, "gold"))))
    }

    @Test fun numericAndTimeOperators() {
        val u = user("a", bytes = 100, seen = 1_000, age = 500)
        assertTrue(CleanupFilterEngine.matches(u, and(c(CleanupField.USER_TOTAL_BYTES, CleanupOp.GTE, "100"))))
        assertFalse(CleanupFilterEngine.matches(u, and(c(CleanupField.USER_TOTAL_BYTES, CleanupOp.GT, "100"))))
        assertTrue(CleanupFilterEngine.matches(u, and(c(CleanupField.USER_LAST_SEEN, CleanupOp.BEFORE, "2000"))))
        assertFalse(CleanupFilterEngine.matches(u, and(c(CleanupField.USER_LAST_SEEN, CleanupOp.AFTER, "2000"))))
        assertTrue(CleanupFilterEngine.matches(u, and(c(CleanupField.USER_LAST_SEEN_AGE, CleanupOp.GT, "499"))))
    }

    @Test fun validationFlagsBadConditions() {
        val g = and(
            c(CleanupField.SESSION_BYTES, CleanupOp.GT, "1"),          // حقل نوع آخر
            c(CleanupField.USER_USERNAME, CleanupOp.GT, "x"),           // مقارنة غير مسموحة للنص
            c(CleanupField.USER_TOTAL_BYTES, CleanupOp.GT, "-5"),       // قيمة سالبة
            c(CleanupField.USER_STATE, CleanupOp.EQ, "BOGUS"),          // حالة غير معرّفة
            c(CleanupField.USER_USERNAME, CleanupOp.EQ, " ")            // نص فارغ
        )
        val codes = CleanupFilterEngine.validate(CleanupTarget.USERS, g).map { it.code }
        assertEquals(
            listOf(
                FilterIssue.Code.FIELD_NOT_FOR_TARGET, FilterIssue.Code.OP_NOT_ALLOWED,
                FilterIssue.Code.INVALID_VALUE, FilterIssue.Code.INVALID_VALUE, FilterIssue.Code.INVALID_VALUE
            ),
            codes
        )
    }

    @Test fun invalidConditionNeverMatches() {
        assertFalse(CleanupFilterEngine.matches(user("a", bytes = 10), and(c(CleanupField.USER_TOTAL_BYTES, CleanupOp.GT, "abc"))))
    }

    @Test fun emptySubGroupIsFlagged() {
        val g = FilterGroup(FilterLogic.OR, listOf(c(CleanupField.USER_USERNAME, CleanupOp.EQ, "a")), listOf(FilterGroup()))
        assertTrue(CleanupFilterEngine.validate(CleanupTarget.USERS, g).any { it.code == FilterIssue.Code.EMPTY_GROUP })
    }

    @Test fun previewKeepsProtectedVisibleButNotEligible() {
        val ok = user("a", state = "EXPIRED")
        val live = user("b", state = "EXPIRED").copy(protectedReason = ProtectReason.LIVE_SESSION)
        val other = user("c", state = "ACTIVE")
        val ds = CleanupDataset(CleanupTarget.USERS, listOf(ok, live, other), 0, null, 0L)
        val p = CleanupFilterEngine.preview(ds, and(c(CleanupField.USER_STATE, CleanupOp.EQ, "EXPIRED")))
        assertEquals(3, p.total)
        assertEquals(2, p.matched.size)
        assertEquals(listOf("a"), p.eligible.map { it.key })
        assertEquals(listOf("b"), p.protectedMatched.map { it.key })
    }

    @Test fun units() {
        assertEquals(1_073_741_824L, CleanupUnits.toBytes("1", DataUnit.GIB))
        assertEquals(1_610_612_736L, CleanupUnits.toBytes("1,5", DataUnit.GIB))
        assertNull(CleanupUnits.toBytes("-1", DataUnit.MIB))
        assertNull(CleanupUnits.toBytes("abc", DataUnit.MIB))
        assertEquals(30 * 86_400L, CleanupUnits.toSeconds("30", SpanUnit.DAY))
        assertEquals(CleanupUnits.parseRouterTime("2026-11-26 00:00")!! + 12 * 3_600L, CleanupUnits.parseRouterTime("2026-11-26 12:00"))
        assertEquals(CleanupUnits.parseRouterTime("2026-11-26 00:00"), CleanupUnits.parseRouterTime("2026-11-26"))
        assertNull(CleanupUnits.parseRouterTime("26/11/2026"))
    }

    @Test fun describeIsReadable() {
        val g = and(c(CleanupField.USER_STATE, CleanupOp.EQ, "EXPIRED"), c(CleanupField.USER_TOTAL_BYTES, CleanupOp.LT, "5"))
        assertEquals("USER_STATE EQ EXPIRED AND USER_TOTAL_BYTES LT 5", CleanupFilterEngine.describe(g))
    }

    @Test fun templatesRoundTrip_andCorruptInputIsEmpty() {
        val t = CleanupTemplate("expired", CleanupTarget.USERS, and(c(CleanupField.USER_STATE, CleanupOp.EQ, "EXPIRED")), "vip", "")
        val list = CleanupTemplateCodec.upsert(emptyList(), t)
        assertEquals(list, CleanupTemplateCodec.decode(CleanupTemplateCodec.encode(list)))
        assertEquals(1, CleanupTemplateCodec.upsert(list, t.copy(protectedUsernames = "x")).size)
        assertEquals(0, CleanupTemplateCodec.remove(list, CleanupTarget.USERS, "EXPIRED").size)
        assertTrue(CleanupTemplateCodec.decode("{not json").isEmpty())
        assertTrue(CleanupTemplateCodec.decode(null).isEmpty())
    }
}

class CleanupDraftsTest {
    @Test fun draftsConvertToCanonicalValues() {
        val gb = ConditionDraft(1, CleanupField.USER_TOTAL_BYTES, CleanupOp.LT, "2", DataUnit.GIB)
        assertEquals("2147483648", gb.toCondition()!!.value)
        val age = ConditionDraft(2, CleanupField.USER_LAST_SEEN_AGE, CleanupOp.GT, "90", spanUnit = SpanUnit.DAY)
        assertEquals((90 * 86_400L).toString(), age.toCondition()!!.value)
        assertNull(ConditionDraft(3, CleanupField.USER_TOTAL_BYTES, CleanupOp.LT, "abc").toCondition())
        assertNull(ConditionDraft(4, CleanupField.USER_STATE, CleanupOp.EQ, "BOGUS").toCondition())
        assertNull(ConditionDraft(5, CleanupField.USER_LAST_SEEN, CleanupOp.BEFORE, "yesterday").toCondition())
    }

    @Test fun buildReportsInvalidIndexes_andKeepsValidOnes() {
        val b = CleanupDrafts.build(
            FilterLogic.OR,
            listOf(
                ConditionDraft.defaultFor(1, CleanupField.USER_STATE),
                ConditionDraft(2, CleanupField.USER_TOTAL_BYTES, CleanupOp.GT, "")
            )
        )
        assertEquals(listOf(1), b.invalid)
        assertEquals(1, b.filter.conditions.size)
    }

    @Test fun fromConditionRoundTripsWithBestUnit() {
        val c = FilterCondition(CleanupField.USER_TOTAL_BYTES, CleanupOp.GTE, (3L * 1_073_741_824L).toString())
        val d = ConditionDraft.fromCondition(7, c)
        assertEquals(DataUnit.GIB, d.dataUnit); assertEquals("3", d.text)
        assertEquals(c, d.toCondition())
        val s = FilterCondition(CleanupField.SESSION_ENDED_AGE, CleanupOp.GT, (14 * 86_400L).toString())
        val ds = ConditionDraft.fromCondition(8, s)
        assertEquals(SpanUnit.WEEK, ds.spanUnit); assertEquals("2", ds.text)
        assertEquals(s, ds.toCondition())
        val t = FilterCondition(CleanupField.SESSION_STARTED, CleanupOp.BEFORE, CleanupUnits.parseRouterTime("2026-01-05 08:30")!!.toString())
        assertEquals(t, ConditionDraft.fromCondition(9, t).toCondition())
    }
}
