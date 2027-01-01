package ps.mgtik.hotspot.domain.umengine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UmEngineTest {
    private fun row(state: String?, profile: String = "p", id: String? = null) = RawAssignmentRow(id, profile, state)
    private fun agg(vararg rows: RawAssignmentRow, complete: Boolean = true) =
        UserAggregateResolver.resolve(AssignmentFactory.build("u", rows.toList(), 0L), complete)

    // ── مفسّر الحالة
    @Test fun rawStatesMapAndRawIsPreserved() {
        val a = AssignmentFactory.build("u", listOf(row("Running-Active"), row("running"), row("waiting"), row("used"), row("weird")), 5L)
        assertEquals(listOf(ProfileState.ACTIVE, ProfileState.RUNNING, ProfileState.WAITING, ProfileState.USED, ProfileState.UNKNOWN), a.map { it.state })
        assertEquals("Running-Active", a[0].rawState)
        assertEquals(DataCompleteness.STATE_UNRECOGNIZED, a[4].dataCompleteness)
    }

    @Test fun sameNameAssignmentsStayIndependent_andIdUsesRouterIdWhenPresent() {
        val a = AssignmentFactory.build("u", listOf(row("used", "1GB"), row("used", "1GB"), row("waiting", "1GB", id = "*7")), 0L)
        assertEquals(3, a.size)
        assertEquals(listOf("u#1GB#1", "u#1GB#2", "*7"), a.map { it.assignmentId })
        assertEquals(3, a.map { it.assignmentId }.toSet().size)
    }

    @Test fun expiredAssignmentsAreKept() {
        assertEquals(2, AssignmentFactory.build("u", listOf(row("used"), row("ended")), 0L).size)
    }

    // ── Actual Profile
    @Test fun actual_singleActive_isActual_notFirst() {
        val a = AssignmentFactory.build("u", listOf(row("used", "old"), row("running-active", "cur"), row("waiting", "next")), 0L)
        val r = ActualProfileResolver.resolve(a, true)
        assertEquals("cur", (r as ActualProfile.Single).assignment.profileName)
    }

    @Test fun actual_noActive_isNotFirstProfile() {
        val a = AssignmentFactory.build("u", listOf(row("used", "x"), row("running", "y")), 0L)
        assertEquals(ActualProfile.None, ActualProfileResolver.resolve(a, true))
    }

    @Test fun actual_multipleActive_isConflict_keepingAll() {
        val a = AssignmentFactory.build("u", listOf(row("running-active", "a"), row("running-active", "b")), 0L)
        assertEquals(2, (ActualProfileResolver.resolve(a, true) as ActualProfile.Conflict).assignments.size)
    }

    @Test fun actual_undetermined_onIncompleteOrUnknown() {
        val a = AssignmentFactory.build("u", listOf(row("used")), 0L)
        assertEquals(ActualProfile.Undetermined(ActualProfile.Reason.READ_INCOMPLETE), ActualProfileResolver.resolve(a, false))
        val b = AssignmentFactory.build("u", listOf(row("mystery")), 0L)
        assertEquals(ActualProfile.Undetermined(ActualProfile.Reason.UNKNOWN_STATES), ActualProfileResolver.resolve(b, true))
    }

    // ── الحالة المجمّعة: الأمثلة الإلزامية
    @Test fun usedPlusActive_isActive() = assertEquals(AggregateState.ACTIVE, agg(row("used"), row("running-active")).state)
    @Test fun usedPlusRunning_isReady() = assertEquals(AggregateState.READY, agg(row("used"), row("running")).state)
    @Test fun usedOnly_isExpired() = assertEquals(AggregateState.EXPIRED, agg(row("used")).state)
    @Test fun waitingOnly_isWaiting() = assertEquals(AggregateState.WAITING, agg(row("waiting")).state)
    @Test fun usedPlusWaiting_isWaiting() = assertEquals(AggregateState.WAITING, agg(row("used"), row("waiting")).state)
    @Test fun noAssignmentsAfterCompleteRead_isNoProfile() = assertEquals(AggregateState.NO_PROFILE, agg().state)

    @Test fun incompleteRead_neverExpiredOrNoProfile() {
        assertEquals(AggregateState.NEEDS_REVIEW, agg(complete = false).state)
        assertEquals(AggregateState.NEEDS_REVIEW, agg(row("used"), complete = false).state)
        assertTrue(ReviewReason.READ_INCOMPLETE in agg(row("used"), complete = false).reasons)
    }

    @Test fun multipleActive_needsReview_withAllRecords() {
        val g = agg(row("running-active", "a"), row("running-active", "b"))
        assertEquals(AggregateState.NEEDS_REVIEW, g.state)
        assertTrue(ReviewReason.CONFLICTING_ACTIVE in g.reasons)
        assertEquals(2, g.counts.getValue(ProfileState.ACTIVE))
    }

    @Test fun unknownState_needsReview() = assertEquals(AggregateState.NEEDS_REVIEW, agg(row("used"), row("mystery")).state)

    @Test fun orderDoesNotMatter() {
        val x = agg(row("used"), row("running-active"), row("waiting"))
        val y = agg(row("waiting"), row("running-active"), row("used"))
        assertEquals(x.state, y.state)
        assertEquals(AggregateState.ACTIVE, x.state)
    }

    // ── الجلسات
    private val now = 1_000_000L
    private fun s(id: String?, from: Long?, till: Long? = null, status: String? = null, flag: Boolean? = null, upd: Long? = null) =
        RawSession(id, null, "u", status, flag, from, till, lastUpdateEpoch = upd)

    @Test fun sessions_activeVsHistorical_andOrdering() {
        val list = SessionClassifier.build(listOf(s("a", now - 5000, now - 4000, "stop"), s("b", now - 100, status = "start", upd = now - 30), s("c", now - 9000, now - 8000)), now)
        assertEquals(listOf("b", "a", "c"), list.map { it.key })
        assertEquals(SessionKind.ACTIVE, list[0].kind)
        assertEquals(SessionKind.HISTORICAL, list[1].kind)
    }

    @Test fun sessionWithoutStop_isUnconfirmed_notActiveNorEnded() {
        val x = SessionClassifier.build(listOf(s("old", now - 90_000, status = "start", upd = now - 80_000)), now).single()
        assertEquals(SessionKind.UNCONFIRMED_OPEN, x.kind)
        assertNull(x.durationSeconds)
    }

    @Test fun duplicatesMergeByIdentity_preferringTheOneWithStop() {
        val list = SessionClassifier.build(listOf(s("x", now - 500, status = "start"), s("x", now - 500, now - 100, "stop")), now)
        assertEquals(1, list.size)
        assertEquals(SessionKind.HISTORICAL, list[0].kind)
        assertEquals(400L, list[0].durationSeconds)
    }

    @Test fun explicitActiveFlagWins() {
        assertEquals(SessionKind.HISTORICAL, SessionClassifier.classify(s("a", now - 10, status = "start", flag = false), now))
        assertEquals(SessionKind.ACTIVE, SessionClassifier.classify(s("a", now - 90_000, flag = true), now))
    }

    // ── الخط الزمني
    @Test fun timeline_onlyLogsMentioningTheUser_andCountsTheRest() {
        val logs = listOf(RawLogEvent("1", 100, "hotspot", "user (u) logged in"), RawLogEvent("2", 110, "hotspot", "user (other) logged in"), RawLogEvent("3", 120, "system", "something"))
        val r = ActivityTimeline.build("u", logs, emptyList())
        assertEquals(1, r.events.size)
        assertEquals(Evidence.LOG_NATIVE, r.events[0].evidence)
        assertEquals(2, r.unattributedLogs)
    }

    @Test fun timeline_usernameBoundary_noSubstringMatch() {
        assertFalse(ActivityTimeline.mentions("user (user10) logged in", "user1"))
        assertTrue(ActivityTimeline.mentions("login failed for user1", "user1"))
    }

    @Test fun timeline_nativeLogWinsOverDerived_andLinksSession() {
        val sess = SessionClassifier.build(listOf(s("s1", 1000, 2000, "stop")), 5000)
        val logs = listOf(RawLogEvent("9", 1010, "hotspot", "u logged in"))
        val r = ActivityTimeline.build("u", logs, sess)
        val logins = r.events.filter { it.eventType == EventType.LOGIN }
        assertEquals(1, logins.size)
        assertEquals(Evidence.LOG_NATIVE, logins[0].evidence)
        assertEquals("s1", logins[0].relatedSessionId)
        assertEquals(1, r.events.count { it.eventType == EventType.LOGOUT && it.evidence == Evidence.SESSION_DERIVED })
    }

    @Test fun timeline_unconfirmedSessionStart_isMarkedUnconfirmed() {
        val sess = SessionClassifier.build(listOf(s("s2", 1000, status = "start", upd = 1000)), 900_000)
        assertEquals(Evidence.UNCONFIRMED, ActivityTimeline.build("u", emptyList(), sess).events.single().evidence)
    }

    // ── التشخيص
    @Test fun diagnostics_classification_andNoSecrets() {
        assertEquals(ReadStatus.EMPTY_RESULT, DataDiagnostics.ok("n", "/p", 0, emptyList(), 1L).status)
        assertEquals(ReadStatus.PARTIAL_RESULT, DataDiagnostics.ok("n", "/p", 3, listOf("a"), 1L, complete = false).status)
        assertEquals(ReadStatus.UNSUPPORTED_PROPERTY, DataDiagnostics.failed("n", "/p", "unknown parameter foo", 1L).status)
        assertEquals(ReadStatus.QUERY_FAILED, DataDiagnostics.failed("n", "/p", "timeout", 1L).status)
        assertEquals(listOf("user"), DataDiagnostics.ok("n", "/p", 1, listOf("user", "password", "shared-secret"), 1L).fields)
        assertEquals(ReadStatus.CONFLICTING_ASSIGNMENTS, DataDiagnostics.conflicts(agg(row("running-active"), row("running-active")), 1L)!!.status)
    }
}
