package ps.mgtik.hotspot.domain.cleanup

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import ps.mgtik.hotspot.data.userman.CleanupDatasetBuilder
import ps.mgtik.hotspot.data.userman.UmSession

class CleanupPresetsTest {

    private val day = 86_400L

    private fun user(name: String, state: String?, ageDays: Long? = null, profile: String? = null, protectedReason: ProtectReason? = null) =
        CleanupItem(
            CleanupTarget.USERS, name.lowercase(), "*$name", name,
            buildMap {
                state?.let { put(CleanupField.USER_STATE, CleanupValue.State(it)) }
                ageDays?.let { put(CleanupField.USER_LAST_SEEN_AGE, CleanupValue.Num(it * day)) }
                profile?.let { put(CleanupField.USER_PROFILE, CleanupValue.Text(it)) }
            },
            protectedReason
        )

    private fun session(id: String, ended: Boolean = true, endedAgeDays: Long? = null, bytes: Long = 0, dup: Boolean = false) =
        CleanupItem(
            CleanupTarget.SESSIONS, id, id, "u",
            buildMap {
                put(CleanupField.SESSION_STATE, CleanupValue.State(if (ended) "ENDED" else "LIVE"))
                endedAgeDays?.let { put(CleanupField.SESSION_ENDED_AGE, CleanupValue.Num(it * day)) }
                put(CleanupField.SESSION_BYTES, CleanupValue.Num(bytes))
                put(CleanupField.SESSION_DUPLICATE, CleanupValue.State(if (dup) "YES" else "NO"))
            }
        )

    private fun ds(target: CleanupTarget, items: List<CleanupItem>) = CleanupDataset(target, items, 0, null, 0L)

    @Test fun everyPresetIsValidForItsTarget() {
        CleanupPresets.all.filterNot { it.wholeBuffer }.forEach { p ->
            assertTrue(p.id.name, CleanupFilterEngine.validate(p.target, p.filter).isEmpty())
            assertTrue(p.id.name, CleanupCompatibility.deleteSupport(p.target).enabled)
        }
    }

    @Test fun presetIdsAreUnique_andEveryIdHasAPreset() {
        assertEquals(PresetId.entries.size, CleanupPresets.all.map { it.id }.toSet().size)
        PresetId.entries.forEach { assertNotNull(CleanupPresets.byId(it)) }
    }

    @Test fun presetsSurviveTemplateRoundTripThroughDrafts() {
        CleanupPresets.all.filterNot { it.wholeBuffer }.forEach { p ->
            val drafts = p.conditions.mapIndexed { i, c -> ConditionDraft.fromCondition(i, c) }
            assertEquals(p.id.name, p.conditions, drafts.map { it.toCondition() })
        }
    }

    @Test fun expiredIdlePreset_requiresBothConditions() {
        val p = CleanupPresets.byId(PresetId.USERS_EXPIRED_30D)
        assertTrue(CleanupFilterEngine.matches(user("a", "EXPIRED", ageDays = 45), p.filter))
        assertFalse(CleanupFilterEngine.matches(user("b", "EXPIRED", ageDays = 10), p.filter))
        assertFalse(CleanupFilterEngine.matches(user("c", "ACTIVE", ageDays = 45), p.filter))
        assertFalse("غير المقروء لا يُحذف على افتراض", CleanupFilterEngine.matches(user("d", "EXPIRED"), p.filter))
    }

    @Test fun inactivePreset_neverMatchesActiveOrUnknownState() {
        val p = CleanupPresets.byId(PresetId.USERS_INACTIVE_90D)
        assertTrue(CleanupFilterEngine.matches(user("a", "UNUSED", ageDays = 120), p.filter))
        assertFalse(CleanupFilterEngine.matches(user("b", "ACTIVE", ageDays = 120), p.filter))
        assertFalse(CleanupFilterEngine.matches(user("c", null, ageDays = 120), p.filter))
    }

    @Test fun suggestions_excludeProtected_sortByRiskThenCount_andSkipEmpty() {
        val users = ds(CleanupTarget.USERS, listOf(
            user("a", "EXPIRED", 40), user("b", "EXPIRED", 50, protectedReason = ProtectReason.PROTECTED_USERNAME),
            user("c", "UNUSED", 200), user("d", "UNUSED", 300), user("e", "ACTIVE", 1)
        ))
        val sessions = ds(CleanupTarget.SESSIONS, listOf(
            session("s1", endedAgeDays = 100), session("s2", endedAgeDays = 100), session("s3", endedAgeDays = 1, bytes = 5), session("s4", ended = false, endedAgeDays = 200)
        ))
        val r = CleanupSuggestions.scan(listOf(users, sessions))
        assertEquals(5, r.totals.getValue(CleanupTarget.USERS))
        assertEquals(1, r.presetCounts.getValue(PresetId.USERS_EXPIRED_30D))
        assertEquals(2, r.presetCounts.getValue(PresetId.USERS_INACTIVE_90D))
        assertEquals(2, r.presetCounts.getValue(PresetId.SESSIONS_OLD_90D))
        val ids = r.suggestions.map { it.preset.id }
        assertFalse(PresetId.SESSIONS_DUPLICATE in ids)
        assertFalse("القوالب غير المقترحة لا تظهر", PresetId.USERS_UNUSED in ids)
        assertTrue(r.suggestions.zipWithNext().all { (x, y) -> x.preset.risk.ordinal <= y.preset.risk.ordinal })
        assertEquals(20, r.suggestions.first { it.preset.id == PresetId.USERS_EXPIRED_30D }.percent)
    }

    @Test fun logsSuggestionOnlyWhenBufferIsLarge() {
        fun logs(n: Int) = ds(CleanupTarget.ROUTER_LOGS, (1..n).map { CleanupItem(CleanupTarget.ROUTER_LOGS, "$it", "$it", "m", emptyMap()) })
        assertTrue(CleanupSuggestions.scan(listOf(logs(CleanupPresets.LOG_SUGGEST_MIN - 1))).suggestions.isEmpty())
        val big = CleanupSuggestions.scan(listOf(logs(CleanupPresets.LOG_SUGGEST_MIN))).suggestions.single()
        assertEquals(PresetId.LOGS_FULL, big.preset.id)
        assertEquals(CleanupPresets.LOG_SUGGEST_MIN, big.count)
    }

    @Test fun matchedConditions_listsOnlyTrueOnes() {
        val u = user("a", "EXPIRED", 5)
        val orFilter = FilterGroup(FilterLogic.OR, listOf(
            FilterCondition(CleanupField.USER_STATE, CleanupOp.EQ, "EXPIRED"),
            FilterCondition(CleanupField.USER_LAST_SEEN_AGE, CleanupOp.GT, (30 * day).toString())
        ))
        assertEquals(listOf(CleanupField.USER_STATE), CleanupFilterEngine.matchedConditions(u, orFilter).map { it.field })
        assertTrue(CleanupFilterEngine.matchedConditions(user("b", "ACTIVE", 1), orFilter).isEmpty())
        assertTrue(CleanupFilterEngine.matchedConditions(u, FilterGroup()).isEmpty())
    }

    @Test fun analyzer_groupsEligibleOnly_andKeepsUnknownSeparate() {
        val items = listOf(
            user("a", "EXPIRED", 3, "gold"), user("b", "EXPIRED", 40, "gold"), user("c", "UNUSED", null, "silver"),
            user("d", "EXPIRED", 400, "gold", ProtectReason.PROTECTED_USERNAME)
        )
        val a = CleanupAnalyzer.analyze(CleanupPreview(CleanupTarget.USERS, 10, items, 0L))
        assertEquals(3, a.eligibleCount)
        val state = a.breakdowns.first { it.kind == BreakdownKind.STATE }.buckets.associate { it.key to it.count }
        assertEquals(mapOf("EXPIRED" to 2, "UNUSED" to 1), state)
        val age = a.breakdowns.first { it.kind == BreakdownKind.AGE }.buckets.associate { it.key to it.count }
        assertEquals(mapOf(AgeBucket.D7 to 1, AgeBucket.D90 to 1, AgeBucket.UNKNOWN to 1), age)
        assertEquals(0L, a.usageBytes)
    }

    @Test fun duplicateSessions_keepLiveOrLargestRow() {
        fun s(id: String, active: Boolean, up: Long, acct: String = "X1") = UmSession(
            id = id, username = "u1", active = active, status = if (active) "start" else "stop", address = "", macAddress = "",
            startedRaw = "2026-08-01 10:00:00", uptimeSeconds = 10, uploadBytes = up, downloadBytes = 0, acctSessionId = acct
        )
        val dup = CleanupDatasetBuilder.duplicateSessionIds(listOf(s("*1", false, 5), s("*2", false, 50), s("*3", false, 7, acct = "other")))
        assertEquals(setOf("*1"), dup)
        val withLive = CleanupDatasetBuilder.duplicateSessionIds(listOf(s("*1", false, 500), s("*2", true, 1)))
        assertEquals(setOf("*1"), withLive)
        assertTrue(CleanupDatasetBuilder.duplicateSessionIds(listOf(s("*1", false, 5))).isEmpty())
    }
}
