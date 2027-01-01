package ps.mgtik.hotspot.ops.diagnostics

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import ps.mgtik.hotspot.ops.core.OpsBreadcrumbs
import ps.mgtik.hotspot.ops.core.OpsEvent
import ps.mgtik.hotspot.ops.core.OpsEventSink
import ps.mgtik.hotspot.ops.core.OpsKind
import ps.mgtik.hotspot.ops.core.OpsRecorder
import ps.mgtik.hotspot.ops.core.OpsRetentionPolicy
import ps.mgtik.hotspot.ops.core.OpsSeverity
import ps.mgtik.hotspot.ops.core.OpsSource
import ps.mgtik.hotspot.ops.core.OpsStatus

class DiagnosticsCoreTest {

    private fun ev(
        kind: OpsKind = OpsKind.ERROR, source: OpsSource = OpsSource.APP, status: OpsStatus = OpsStatus.FAILED, op: String = "op",
        code: String? = null, msg: String? = null, stack: String? = null, sev: OpsSeverity = OpsSeverity.ERROR, ts: Long = 1_000L, ver: String? = "1.0"
    ) = OpsEvent(timestampMs = ts, source = source, kind = kind, severity = sev, status = status, operation = op, errorCode = code, errorMessage = msg, stackTrace = stack, appVersion = ver)

    private fun stack(cls: String, line1: Int = 10, line2: Int = 20) =
        "$cls: boom\n\tat ps.mgtik.hotspot.ui.Foo.bar(Foo.kt:$line1)\n\tat ps.mgtik.hotspot.ui.Foo.baz(Foo.kt:$line2)\n\tat android.os.Handler.dispatch(Handler.java:1)\n"

    // ---------- fingerprint ----------
    @Test fun sameStackDifferentLinesAndMessagesGroupTogether() {
        val a = IssueFingerprint.of(ev(stack = stack("java.lang.IllegalStateException", 10, 20)))
        val b = IssueFingerprint.of(ev(stack = stack("java.lang.IllegalStateException", 99, 120), ts = 5))
        assertNotNull(a); assertEquals(a, b)
    }
    @Test fun differentExceptionClassDiffers() {
        assertNotEquals(IssueFingerprint.of(ev(stack = stack("java.lang.IllegalStateException"))), IssueFingerprint.of(ev(stack = stack("java.lang.NullPointerException"))))
    }
    @Test fun differentKindDiffers() {
        assertNotEquals(IssueFingerprint.of(ev(kind = OpsKind.ERROR, stack = stack("X"))), IssueFingerprint.of(ev(kind = OpsKind.CRASH, stack = stack("X"))))
    }
    @Test fun messageVariablesAreNormalized() {
        val a = IssueFingerprint.of(ev(source = OpsSource.ROUTEROS, op = "terminal:print /ip", code = "ERR_X", msg = "no such item (4) at 192.168.1.1:8728 id \"abc\""))
        val b = IssueFingerprint.of(ev(source = OpsSource.ROUTEROS, op = "terminal:print /ip", code = "ERR_X", msg = "no such item (17) at 10.0.0.2:8728 id \"zzz\""))
        assertEquals(a, b)
    }
    @Test fun differentOperationDiffers() {
        assertNotEquals(IssueFingerprint.of(ev(op = "a", code = "E")), IssueFingerprint.of(ev(op = "b", code = "E")))
    }
    @Test fun nonIssueEventsGetNoFingerprint() {
        assertNull(IssueFingerprint.of(ev(kind = OpsKind.EVENT, status = OpsStatus.NONE)))
        assertNull(IssueFingerprint.of(ev(kind = OpsKind.REQUEST, status = OpsStatus.SUCCESS)))
        assertNotNull(IssueFingerprint.of(ev(kind = OpsKind.REQUEST, status = OpsStatus.TIMEOUT)))
    }
    @Test fun appFramesPreferredOverFrameworkFrames() {
        val s = "java.lang.RuntimeException: x\n\tat android.a.B.c(B.java:1)\n\tat ps.mgtik.hotspot.X.y(X.kt:5)\n"
        assertEquals(listOf("ps.mgtik.hotspot.X.y(X.kt)"), IssueFingerprint.topFrames(s.lines().map { it.trim() }.filter { it.isNotEmpty() }))
    }
    @Test fun rootCauseParticipates() {
        val a = "java.lang.RuntimeException: w\n\tat ps.mgtik.A.a(A.kt:1)\nCaused by: java.io.IOException: i\n\tat ps.mgtik.A.a(A.kt:1)\n"
        val b = "java.lang.RuntimeException: w\n\tat ps.mgtik.A.a(A.kt:1)\nCaused by: java.lang.IllegalStateException: i\n\tat ps.mgtik.A.a(A.kt:1)\n"
        assertNotEquals(IssueFingerprint.of(ev(stack = a)), IssueFingerprint.of(ev(stack = b)))
    }

    // ---------- classifier ----------
    @Test fun classifierSeparatesCommandConnectionTimeout() {
        fun c(code: String?, st: OpsStatus = OpsStatus.FAILED) = IssueClassifier.categorize(ev(source = OpsSource.ROUTEROS, status = st, code = code))
        assertEquals(IssueCategory.ROUTER_COMMAND, c("ERR_ROUTER_REJECTED"))
        assertEquals(IssueCategory.ROUTER_CONNECTION, c("ERR_ROUTER_OFFLINE"))
        assertEquals(IssueCategory.ROUTER_TIMEOUT, c("ERR_OPERATION_TIMEOUT"))
        assertEquals(IssueCategory.ROUTER_TIMEOUT, c(null, OpsStatus.TIMEOUT))
        assertEquals(IssueDomain.NETWORK, IssueCategory.ROUTER_CONNECTION.domain)
        assertEquals(IssueDomain.APP, IssueCategory.ROUTER_COMMAND.domain)
    }
    @Test fun classifierSystemVsAppVsNetwork() {
        assertEquals(IssueCategory.APP_CRASH, IssueClassifier.categorize(ev(kind = OpsKind.CRASH, code = "UNCAUGHT_EXCEPTION")))
        assertEquals(IssueCategory.APP_CRASH, IssueClassifier.categorize(ev(kind = OpsKind.CRASH, code = "EXIT_CRASH_NATIVE")))
        assertEquals(IssueCategory.SYSTEM_KILL, IssueClassifier.categorize(ev(kind = OpsKind.CRASH, code = "EXIT_LOW_MEMORY")))
        assertEquals(IssueCategory.UNKNOWN_EXIT, IssueClassifier.categorize(ev(kind = OpsKind.CRASH, code = ExitInfoMapper.CODE_UNKNOWN_EXIT)))
        assertEquals(IssueCategory.APP_ANR, IssueClassifier.categorize(ev(kind = OpsKind.ANR)))
        assertEquals(IssueCategory.NETWORK_ERROR, IssueClassifier.categorize(ev(stack = "java.net.UnknownHostException: x\n\tat a.b(C.java:1)")))
        assertEquals(IssueCategory.CLOUD_ERROR, IssueClassifier.categorize(ev(source = OpsSource.CLOUD)))
        assertEquals(IssueCategory.APP_ERROR, IssueClassifier.categorize(ev(stack = stack("java.lang.IllegalStateException"))))
        assertEquals(OpsSeverity.CRITICAL, IssueClassifier.severityOf(IssueCategory.APP_CRASH, OpsSeverity.ERROR))
    }

    // ---------- lifecycle ----------
    @Test fun lifecycleNoAutoResolveAndRegression() {
        assertEquals(IssueStatus.NEW, IssueLifecycle.onOccurrence(IssueStatus.NEW))
        assertEquals(IssueStatus.INVESTIGATING, IssueLifecycle.onOccurrence(IssueStatus.INVESTIGATING))
        assertEquals(IssueStatus.RECURRING, IssueLifecycle.onOccurrence(IssueStatus.RESOLVED))
        assertEquals(IssueStatus.RECURRING, IssueLifecycle.onOccurrence(IssueStatus.RECURRING))
        assertFalse(IssueLifecycle.canTransition(IssueStatus.RESOLVED, IssueStatus.RECURRING)) // RECURRING آلي فقط
        assertFalse(IssueLifecycle.canTransition(IssueStatus.NEW, IssueStatus.RECURRING))
        assertTrue(IssueLifecycle.canTransition(IssueStatus.RECURRING, IssueStatus.RESOLVED))
        assertTrue(IssueLifecycle.canTransition(IssueStatus.RESOLVED, IssueStatus.INVESTIGATING))
    }
    @Test fun trendRules() {
        assertEquals(Trend.NEW, IssueTrend.of(3, 0))
        assertEquals(Trend.RISING, IssueTrend.of(6, 3))
        assertEquals(Trend.FALLING, IssueTrend.of(1, 4))
        assertEquals(Trend.STABLE, IssueTrend.of(4, 3))
        assertEquals(Trend.STABLE, IssueTrend.of(0, 0))
    }

    // ---------- aggregator ----------
    @Test fun aggregatorCreatesThenCountsAndRegresses() {
        val e1 = ev(stack = stack("java.lang.IllegalStateException"), ts = 100)
        val fp = IssueFingerprint.of(e1)!!
        val r1 = IssueAggregator.apply(null, e1, fp)
        assertEquals(1, r1.issue.occurrences); assertEquals(IssueStatus.NEW, r1.issue.status); assertEquals(IssueStatus.NEW, r1.timeline!!.to)
        assertEquals("IllegalStateException @ Foo.bar", r1.issue.title)
        val r2 = IssueAggregator.apply(r1.issue, e1.copy(timestampMs = 200), fp)
        assertEquals(2, r2.issue.occurrences); assertNull(r2.timeline); assertEquals(200, r2.issue.lastSeenMs); assertEquals(100, r2.issue.firstSeenMs)
        val resolved = IssueAggregator.changeStatus(r2.issue, IssueStatus.RESOLVED, 300)!!.issue
        val r3 = IssueAggregator.apply(resolved, e1.copy(timestampMs = 400), fp)
        assertEquals(IssueStatus.RECURRING, r3.issue.status); assertEquals(IssueAggregator.REASON_REGRESSION, r3.timeline!!.reason)
        assertEquals(IssueStatus.RESOLVED, r3.timeline!!.from)
    }
    @Test fun aggregatorOldEventDoesNotMoveLastSeenBack() {
        val e = ev(code = "E", ts = 500); val fp = IssueFingerprint.of(e)!!
        val s = IssueAggregator.apply(null, e, fp).issue
        val r = IssueAggregator.apply(s, e.copy(timestampMs = 100), fp).issue
        assertEquals(500, r.lastSeenMs); assertEquals(100, r.firstSeenMs)
    }
    @Test fun invalidManualTransitionRejected() {
        val s = IssueAggregator.apply(null, ev(code = "E"), "f").issue
        assertNull(IssueAggregator.changeStatus(s, IssueStatus.RECURRING, 1))
    }
    @Test fun crashSeverityIsCriticalInIssue() {
        val e = ev(kind = OpsKind.CRASH, code = "UNCAUGHT_EXCEPTION", sev = OpsSeverity.ERROR, stack = stack("java.lang.RuntimeException"))
        assertEquals(OpsSeverity.CRITICAL, IssueAggregator.apply(null, e, "f").issue.severity)
    }

    // ---------- exit info ----------
    @Test fun exitInfoMapping() {
        fun m(reason: Int, imp: Int = 100) = ExitInfoMapper.toEvent(ExitRecord(reason, 0, imp, 5_000, "d"), "1.0")
        assertEquals(OpsKind.ANR, m(6).kind)
        assertEquals(OpsKind.CRASH, m(5).kind); assertEquals("EXIT_CRASH_NATIVE", m(5).errorCode)
        assertEquals(OpsKind.EVENT, m(10).kind) // طلب المستخدم
        assertEquals(OpsKind.EVENT, m(3, 400).kind) // LOW_MEMORY وهي مخبأة: عادي
        assertEquals(OpsKind.CRASH, m(3, 100).kind) // LOW_MEMORY والتطبيق ظاهر: خطأ
        assertEquals(OpsSeverity.ERROR, m(3, 100).severity)
        assertEquals("REASON_99", ExitInfoMapper.reasonName(99))
        assertEquals("EXIT_USER_STOPPED", m(11).errorCode)
    }
    @Test fun exitInfoDuplicateDetection() {
        assertTrue(ExitInfoMapper.isDuplicateOfCapturedCrash(10_000, 5_000))
        assertFalse(ExitInfoMapper.isDuplicateOfCapturedCrash(100_000, 5_000))
    }
    @Test fun unknownExitIsHonest() {
        val e = ExitInfoMapper.unknownUncleanExit(1, "1.0", 28)
        assertEquals(ExitInfoMapper.CODE_UNKNOWN_EXIT, e.errorCode)
        assertEquals(Confidence.POSSIBLE, Diagnoser.diagnose(e).confidence)
        assertEquals("unclean_exit_unknown", Diagnoser.diagnose(e).causeCode)
    }

    // ---------- crash file ----------
    private fun record() = CrashRecord(
        10_000, "main", stack("java.lang.IllegalStateException"), "1.0", "OPS", 120, 256, 34, "Pixel",
        listOf(ps.mgtik.hotspot.ops.core.Breadcrumb(9_000, OpsSource.ROUTEROS, OpsKind.REQUEST, OpsSeverity.INFO, OpsStatus.SUCCESS, "terminal:print /ip", null, "c1", 12))
    )
    @Test fun crashFileRoundTrip() {
        val r = record()
        assertEquals(r, CrashFile.decode(CrashFile.encode(r)))
    }
    @Test fun corruptCrashFileDecodesToNull() {
        assertNull(CrashFile.decode("{\"v\":1,\"ts\":5,\"stack\":\"abc"))
        assertNull(CrashFile.decode(""))
        assertNull(CrashFile.decode("[]"))
        assertNull(CrashFile.decode("{\"v\":1}"))
    }
    @Test fun crashFileToEvent() {
        val e = CrashFile.toEvent(record())
        assertEquals(OpsKind.CRASH, e.kind); assertEquals(OpsSeverity.CRITICAL, e.severity); assertEquals("OPS", e.module)
        assertEquals("boom", e.errorMessage)
        assertTrue(e.responseBody!!.contains("-1000ms ROUTEROS REQUEST INFO SUCCESS terminal:print /ip corr=c1"))
    }
    @Test fun crashBreadcrumbsHaveNoBodiesOrMessages() {
        val line = CrashFile.encode(record())
        assertFalse(line.contains("requestBody")); assertFalse(line.contains("password"))
    }

    // ---------- diagnoser ----------
    @Test fun diagnoserEvidenceBasedRules() {
        fun d(e: OpsEvent) = Diagnoser.diagnose(e)
        assertEquals("router_rejected_command", d(ev(source = OpsSource.ROUTEROS, code = "ERR_ROUTER_REJECTED")).causeCode)
        assertEquals(Confidence.CONFIRMED, d(ev(source = OpsSource.ROUTEROS, code = "ERR_ROUTER_REJECTED")).confidence)
        assertEquals(Confidence.PROBABLE, d(ev(source = OpsSource.ROUTEROS, code = "ERR_ROUTER_OFFLINE")).confidence)
        assertEquals("router_operation_timeout", d(ev(source = OpsSource.ROUTEROS, code = "ERR_OPERATION_TIMEOUT")).causeCode)
        assertEquals("dns_resolution_failed", d(ev(stack = "java.net.UnknownHostException: Unable to resolve host\n\tat a.B.c(B.java:1)")).causeCode)
        assertEquals("connection_refused", d(ev(stack = "java.net.ConnectException: Failed to connect: Connection refused\n\tat a.B.c(B.java:1)")).causeCode)
        assertEquals("network_timeout", d(ev(stack = "java.net.SocketTimeoutException: timeout\n\tat a.B.c(B.java:1)")).causeCode)
        assertEquals("out_of_memory", d(ev(kind = OpsKind.CRASH, stack = "java.lang.OutOfMemoryError: x\n\tat a.B.c(B.java:1)")).causeCode)
        assertEquals("out_of_memory", d(ev(kind = OpsKind.CRASH, stack = "java.lang.RuntimeException: w\n\tat a.B.c(B.java:1)\nCaused by: java.lang.OutOfMemoryError: x\n\tat a.B.c(B.java:1)")).causeCode)
        assertEquals("cloud_permission_denied", d(ev(source = OpsSource.CLOUD, msg = "PERMISSION_DENIED: Missing or insufficient permissions")).causeCode)
        assertEquals("system_low_memory", d(ev(kind = OpsKind.CRASH, code = "EXIT_LOW_MEMORY")).causeCode)
    }
    @Test fun genericExceptionIsNotGivenInventedCause() {
        val d = Diagnoser.diagnose(ev(kind = OpsKind.CRASH, code = "UNCAUGHT_EXCEPTION", stack = stack("java.lang.IllegalStateException")))
        assertEquals("unhandled_exception", d.causeCode); assertEquals(Confidence.POSSIBLE, d.confidence)
        assertTrue(d.evidence.any { it.kind == "top_frame" && it.value.startsWith("ps.mgtik.hotspot.ui.Foo.bar") })
    }
    @Test fun anrDiagnosis() {
        val withBlock = Diagnoser.diagnose(ev(kind = OpsKind.ANR, stack = "\"main\" prio=5\n\tat java.lang.Object.wait(Native Method)\n\tat ps.mgtik.A.b(A.kt:1)"))
        assertEquals("anr_blocked_main_thread", withBlock.causeCode); assertEquals(Confidence.PROBABLE, withBlock.confidence)
        assertEquals("anr_no_trace", Diagnoser.diagnose(ev(kind = OpsKind.ANR)).causeCode)
    }
    @Test fun unclassifiedFallbackKeepsEvidence() {
        val d = Diagnoser.diagnose(ev(kind = OpsKind.REQUEST, op = "weird", code = "ERR_WEIRD"))
        assertEquals("unclassified", d.causeCode); assertTrue(d.evidence.any { it.kind == "error_code" && it.value == "ERR_WEIRD" })
    }
    @Test fun allProducedCodesAreDeclared() {
        val samples = listOf(
            ev(kind = OpsKind.ANR), ev(kind = OpsKind.CRASH, code = "EXIT_LOW_MEMORY"), ev(kind = OpsKind.CRASH, code = "EXIT_SIGNALED"),
            ev(stack = "java.lang.IllegalStateException: x"), ev(source = OpsSource.ROUTEROS, code = "ERR_ROUTER_PORT_CLOSED"), ev(code = "ERR_ZZZ")
        )
        samples.forEach { d ->
            val dg = Diagnoser.diagnose(d)
            assertTrue(dg.causeCode, dg.causeCode in Diagnoser.ALL_CAUSES); dg.stepCodes.forEach { assertTrue(it, it in Diagnoser.ALL_STEPS) }
        }
    }

    // ---------- recorder integration ----------
    private class MemSink : OpsEventSink {
        val rows = java.util.concurrent.CopyOnWriteArrayList<OpsEvent>()
        override suspend fun insert(events: List<OpsEvent>) { rows += events }
        override suspend fun prune(policy: OpsRetentionPolicy, nowMs: Long) = 0
    }
    @Test fun recorderAssignsFingerprintAndBreadcrumbs() = runBlocking {
        OpsBreadcrumbs.clear()
        val sink = MemSink()
        val rec = OpsRecorder(sink, CoroutineScope(SupervisorJob() + Dispatchers.Default))
        rec.record(ev(stack = stack("java.lang.IllegalStateException")))
        rec.record(ev(kind = OpsKind.EVENT, status = OpsStatus.NONE, sev = OpsSeverity.INFO))
        rec.flush()
        assertEquals(2, sink.rows.size)
        assertNotNull(sink.rows[0].fingerprint); assertNull(sink.rows[1].fingerprint)
        assertEquals(2, OpsBreadcrumbs.snapshot().size)
    }
    @Test fun fingerprintIsComputedAfterSanitizing() = runBlocking {
        val sink = MemSink()
        val rec = OpsRecorder(sink, CoroutineScope(SupervisorJob() + Dispatchers.Default))
        rec.record(ev(source = OpsSource.ROUTEROS, op = "o", code = "E", msg = "failed password=hunter2 for user"))
        rec.record(ev(source = OpsSource.ROUTEROS, op = "o", code = "E", msg = "failed password=another99 for user"))
        rec.flush()
        assertEquals(sink.rows[0].fingerprint, sink.rows[1].fingerprint)
        assertFalse(sink.rows[0].errorMessage!!.contains("hunter2"))
    }
    @Test fun breadcrumbRingIsBounded() {
        OpsBreadcrumbs.clear()
        repeat(120) { OpsBreadcrumbs.add(ev(ts = it.toLong())) }
        val s = OpsBreadcrumbs.snapshot()
        assertEquals(50, s.size); assertEquals(119L, s.last().timestampMs)
    }
    @Test fun reportContainsSectionsAndNoCrashOnMinimalInput() {
        val e = ev(kind = OpsKind.CRASH, code = "UNCAUGHT_EXCEPTION", stack = stack("java.lang.IllegalStateException"))
        val s = IssueAggregator.apply(null, e, "fp").issue
        val d = Diagnoser.diagnose(e)
        val r = IssueReportFormatter.format(s, e, d, "cause", listOf("s1"), "PROBABLE", mapOf("1.0" to 1), Trend.NEW, emptyList())
        assertTrue(r.contains("fingerprint: fp")); assertTrue(r.contains("-- Diagnosis --")); assertTrue(r.contains("step 1: s1")); assertTrue(r.contains("stack:"))
        assertTrue(IssueReportFormatter.format(s, null, null, null, emptyList(), null, emptyMap(), null, emptyList()).contains("MGTik Issue Report"))
    }
}
