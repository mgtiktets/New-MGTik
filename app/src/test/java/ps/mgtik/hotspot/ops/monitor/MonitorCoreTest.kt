package ps.mgtik.hotspot.ops.monitor

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import ps.mgtik.hotspot.core.network.RouterApi
import ps.mgtik.hotspot.core.network.RouterCallInfo
import ps.mgtik.hotspot.core.network.RouterCallOutcome
import ps.mgtik.hotspot.core.network.RouterCallResult
import ps.mgtik.hotspot.core.network.RouterCommandRejected
import ps.mgtik.hotspot.core.network.RouterConfig
import ps.mgtik.hotspot.core.network.RouterConnectionManager
import ps.mgtik.hotspot.core.network.RouterConnectionType
import ps.mgtik.hotspot.core.network.RouterExecuteResult
import ps.mgtik.hotspot.core.network.RouterOpKind
import ps.mgtik.hotspot.core.network.RouterOsRestClient
import ps.mgtik.hotspot.core.result.ApiError
import ps.mgtik.hotspot.core.result.AppResult
import ps.mgtik.hotspot.ops.core.OpsCorrelation
import ps.mgtik.hotspot.ops.core.OpsEvent
import ps.mgtik.hotspot.ops.core.OpsEventSink
import ps.mgtik.hotspot.ops.core.OpsKind
import ps.mgtik.hotspot.ops.core.OpsRecorder
import ps.mgtik.hotspot.ops.core.OpsRetentionPolicy
import ps.mgtik.hotspot.ops.core.OpsSeverity
import ps.mgtik.hotspot.ops.core.OpsSource
import ps.mgtik.hotspot.ops.core.OpsStatus
import kotlin.coroutines.EmptyCoroutineContext

class MonitorCoreTest {

    // ───────── RequestSampler ─────────
    @Test fun successBudgetThenSummaryOnRollover() {
        val s = RequestSampler(successPerWindow = 3, windowMs = 1000)
        val d = (1..5).map { s.successDecision("k", false, 10L) }
        assertEquals(listOf(true, true, true, false, false), d.map { it.record })
        val next = s.successDecision("k", false, 2000L)
        assertTrue(next.record); assertEquals(2, next.suppressedSummary)
    }
    @Test fun quietSuccessOnlyRecordedAfterFailure() {
        val s = RequestSampler()
        assertFalse(s.successDecision("probe", true, 0).record)
        s.failureDecision("probe|ERR", true, 1)
        assertTrue(s.successDecision("probe", true, 2).record)   // تعافٍ
        assertFalse(s.successDecision("probe", true, 3).record)  // ثم صمت
    }
    @Test fun repeatedFailuresMergedWithCount() {
        val s = RequestSampler(repeatWindowMs = 1000)
        assertTrue(s.failureDecision("k", false, 0).record)
        assertFalse(s.failureDecision("k", false, 100).record)
        assertFalse(s.failureDecision("k", false, 200).record)
        val d = s.failureDecision("k", false, 1500)
        assertTrue(d.record); assertEquals(3, d.repeats)
        assertTrue(s.failureDecision("other", false, 1600).record) // مفتاح مختلف لا يتأثر
    }
    @Test fun quietFailuresUseLongWindow() {
        val s = RequestSampler(repeatWindowMs = 1000, quietRepeatWindowMs = 60_000)
        assertTrue(s.failureDecision("p|E", true, 0).record)
        assertFalse(s.failureDecision("p|E", true, 30_000).record)
        assertTrue(s.failureDecision("p|E", true, 61_000).record)
    }
    @Test fun samplerKeyMemoryBounded() {
        val s = RequestSampler()
        repeat(1000) { s.failureDecision("k$it", false, it.toLong()) }
        assertTrue(s.failureDecision("k0", false, 5000).record) // الأقدم أُخرج من الذاكرة ⇒ يُعامل جديداً
    }

    // ───────── InFlightTracker ─────────
    @Test fun trackerStartFinishStalled() {
        val t = InFlightTracker()
        val a = t.start("api:print /x", "h:1", "c", 1_000); val b = t.start("api:add /y", null, null, 9_000)
        assertEquals(2, t.size())
        assertEquals(listOf(a.token), t.stalled(12_000, 10_000).map { it.token })
        assertNotNull(t.finish(a.token)); assertNull(t.finish(a.token))
        assertEquals(1, t.snapshot().size); assertEquals(b.token, t.snapshot().single().token)
    }
    @Test fun trackerBounded() {
        val t = InFlightTracker(max = 5)
        repeat(20) { t.start("op$it", null, null, 0) }
        assertEquals(5, t.size())
    }

    // ───────── BodyRenderer ─────────
    private fun row(i: Int) = JsonObject(mapOf("n" to JsonPrimitive("u$i"), ".id" to JsonPrimitive("*$i")))
    @Test fun rowsCappedWithRemainderCount() {
        val out = BodyRenderer.rows((1..120).map(::row))
        assertEquals(50, out.lines().count { it.startsWith("{") })
        assertTrue(out.contains("+70 rows not shown, total 120"))
        assertFalse(BodyRenderer.rows((1..3).map(::row)).contains("not shown"))
        assertEquals("", BodyRenderer.rows(emptyList()))
    }
    @Test fun argsQuotingAndRequest() {
        assertEquals("name=a comment=\"x y\" n=5", BodyRenderer.args(linkedMapOf("name" to "a", "comment" to "x y", "n" to 5)).replace("name=a", "name=a"))
        assertEquals("p=\"say \\\"hi\\\"\"", BodyRenderer.args(mapOf("p" to "say \"hi\"")))
        assertEquals("/ip/address ref=*1 ?disabled=no props=a,b x=1", BodyRenderer.request("/ip/address", "*1", mapOf("disabled" to "no"), listOf("a", "b"), mapOf("x" to 1)))
    }

    // ───────── RouterCallMapper ─────────
    private fun info(ctx: kotlin.coroutines.CoroutineContext = EmptyCoroutineContext, kind: RouterOpKind = RouterOpKind.STANDARD, method: String = "print") =
        RouterCallInfo(method, "/ip/address", null, emptyMap(), emptyList(), null, RouterConnectionType.REST, 443, "10.0.0.1", false, kind, ctx, 1_000L, "exec-1")
    private fun res(o: RouterCallOutcome, ms: Long = 50, err: ApiError? = null) = RouterCallResult(ms, o, err)

    @Test fun successEventIsDebugRequest() {
        val e = RouterCallMapper.callEvent(info(), res(RouterCallOutcome.SUCCESS, 40))
        assertEquals(OpsKind.REQUEST, e.kind); assertEquals(OpsSeverity.DEBUG, e.severity); assertEquals(OpsStatus.SUCCESS, e.status)
        assertEquals("api:print /ip/address", e.operation); assertEquals("10.0.0.1:443", e.target); assertEquals("REST", e.transport); assertEquals("exec-1", e.correlationId)
    }
    @Test fun slowSuccessIsWarnWithReason() {
        val e = RouterCallMapper.callEvent(info(), res(RouterCallOutcome.SUCCESS, 3_500))
        assertEquals(OpsSeverity.WARN, e.severity); assertTrue(e.errorMessage!!.startsWith("slow: 3500ms"))
        assertEquals(OpsSeverity.DEBUG, RouterCallMapper.callEvent(info(kind = RouterOpKind.BULK), res(RouterCallOutcome.SUCCESS, 3_500)).severity)
    }
    @Test fun rejectedIsWarnAndConnectionFailureIsError() {
        val rej = RouterCallMapper.callEvent(info(), res(RouterCallOutcome.REJECTED, err = ApiError(ApiError.CODE_ROUTER_REJECTED, "no such item")))
        assertEquals(OpsSeverity.WARN, rej.severity); assertEquals(OpsStatus.FAILED, rej.status); assertEquals(ApiError.CODE_ROUTER_REJECTED, rej.errorCode)
        val off = RouterCallMapper.callEvent(info(), res(RouterCallOutcome.FAILED, err = ApiError.routerOffline()))
        assertEquals(OpsSeverity.ERROR, off.severity)
        val to = RouterCallMapper.callEvent(info(), res(RouterCallOutcome.FAILED, err = ApiError.timeout()))
        assertEquals(OpsStatus.TIMEOUT, to.status)
    }
    @Test fun correlationFromContextAndOwnFailuresAreNotCountedTwice() {
        val ctx = OpsCorrelation("corr-9", "terminal", reportsOwnFailures = true)
        val ok = RouterCallMapper.callEvent(info(ctx), res(RouterCallOutcome.SUCCESS))
        assertEquals("corr-9", ok.correlationId); assertEquals("terminal", ok.module); assertEquals(OpsKind.REQUEST, ok.kind)
        val failed = RouterCallMapper.callEvent(info(ctx), res(RouterCallOutcome.FAILED, err = ApiError.routerOffline()))
        assertEquals(OpsKind.EVENT, failed.kind); assertEquals(OpsSeverity.WARN, failed.severity); assertEquals("corr-9", failed.correlationId)
    }
    @Test fun cancelledIsInfo() {
        val e = RouterCallMapper.callEvent(info(), res(RouterCallOutcome.CANCELLED))
        assertEquals(OpsStatus.CANCELLED, e.status); assertEquals(OpsSeverity.INFO, e.severity)
    }
    private fun exec(err: ApiError?, calls: Int, cancelled: Boolean = false, ctx: kotlin.coroutines.CoroutineContext = EmptyCoroutineContext) =
        RouterExecuteResult(1_000, 20, false, RouterOpKind.STANDARD, "10.0.0.1", ctx, err, calls, cancelled, "exec-2")
    @Test fun executeEventOnlyWhenNotAlreadyRecordedPerCall() {
        assertNull(RouterCallMapper.executeEvent(exec(null, 1)))
        assertNull(RouterCallMapper.executeEvent(exec(ApiError(ApiError.CODE_ROUTER_REJECTED, "x"), 1))) // سُجّل على مستوى الطلب
        val gate = RouterCallMapper.executeEvent(exec(ApiError.routerOffline(), 0))!!
        assertEquals("api:execute", gate.operation); assertEquals(OpsSeverity.ERROR, gate.severity); assertEquals(ApiError.CODE_ROUTER_OFFLINE, gate.errorCode)
        val timeout = RouterCallMapper.executeEvent(exec(ApiError.operationTimeout(), 1))!!
        assertEquals(OpsStatus.TIMEOUT, timeout.status)
        val cancelled = RouterCallMapper.executeEvent(exec(null, 0, cancelled = true))!!
        assertEquals(OpsStatus.CANCELLED, cancelled.status); assertEquals(OpsKind.EVENT, cancelled.kind)
        assertNull(RouterCallMapper.executeEvent(exec(null, 2, cancelled = true)))
    }

    // ───────── CloudCallMapper ─────────
    @Test fun cloudEvents() {
        val ok = CloudCallMapper.event("prepare", 100, 40, null, null, null)
        assertEquals("cloud:prepare", ok.operation); assertEquals(OpsStatus.SUCCESS, ok.status); assertEquals(OpsSeverity.DEBUG, ok.severity); assertEquals(OpsSource.CLOUD, ok.source)
        assertEquals(OpsSeverity.WARN, CloudCallMapper.event("x", 0, 6_000, null, null, null).severity)
        val bad = CloudCallMapper.event("bill", 100, 40, ApiError.CODE_TIMEOUT, "t", OpsCorrelation("cc", "saga"))
        assertEquals(OpsStatus.TIMEOUT, bad.status); assertEquals("cc", bad.correlationId); assertEquals("saga", bad.module); assertEquals(OpsSeverity.ERROR, bad.severity)
    }
    @Test fun cloudFailureDetectionAndNaming() {
        assertFalse(CloudCallMapper.isCloudFailure(java.io.IOException("x")))
        assertFalse(CloudCallMapper.isCloudFailure(IllegalStateException("x", java.io.IOException())))
        val grpcLike = io.grpc.mgtiktest.FakeStatusException()
        assertTrue(CloudCallMapper.isCloudFailure(RuntimeException("wrap", grpcLike)))
        val e = RuntimeException("x").also { it.stackTrace = arrayOf(StackTraceElement("ps.mgtik.hotspot.core.result.SafeApiCallKt", "safeApiCall", "S.kt", 1), StackTraceElement("ps.mgtik.hotspot.data.cloud.source.CloudUserDataSource\$getUser\$2", "invokeSuspend", "C.kt", 9), StackTraceElement("ps.mgtik.hotspot.data.cloud.source.CloudUserDataSource", "getUser", "C.kt", 5)) }
        assertEquals("CloudUserDataSource", CloudCallMapper.operationName(e)) // أول إطار data هو الـ lambda: الصنف فقط
        assertEquals("unknown", CloudCallMapper.operationName(RuntimeException("x").also { it.stackTrace = emptyArray() }))
    }

    // ───────── التكامل: RouterConnectionManager + RouterOpsObserver ─────────
    private class MemSink : OpsEventSink {
        val rows = java.util.concurrent.CopyOnWriteArrayList<OpsEvent>()
        override suspend fun insert(events: List<OpsEvent>) { rows += events }
        override suspend fun prune(policy: OpsRetentionPolicy, nowMs: Long) = 0
    }
    private class Fake(val rejectAdd: Boolean = false, val rows: Int = 3) : RouterApi {
        override val kind = RouterConnectionType.REST
        override val port = 443
        override suspend fun print(path: String, query: Map<String, String>, props: List<String>) = (1..rows).map { JsonObject(mapOf("name" to JsonPrimitive("n$it"), "password" to JsonPrimitive("topsecret"))) }
        override suspend fun add(path: String, attrs: Map<String, Any?>) { if (rejectAdd) throw RouterCommandRejected("failure: already have such entry") }
        override suspend fun set(path: String, ref: String, attrs: Map<String, Any?>) {}
        override suspend fun remove(path: String, ref: String) = true
        override suspend fun action(path: String, action: String, ref: String?) {}
        override fun close() {}
    }
    private val cfg = RouterConfig(host = "10.0.0.1")
    private class Env(api: RouterApi) {
        val sink = MemSink()
        val recorder = OpsRecorder(sink, CoroutineScope(SupervisorJob() + Dispatchers.Default))
        val observer = RouterOpsObserver(recorder)
        val manager = RouterConnectionManager(RouterOsRestClient()).also { it.apiOverride = api; it.observer = observer }
        suspend fun events(): List<OpsEvent> { recorder.flush(); return sink.rows.toList() }
    }

    @Test fun observedSuccessRecordsRequestAndSanitizesBodies() = runBlocking {
        val env = Env(Fake())
        val r = env.manager.execute(cfg) { it.print("/user") }
        assertTrue(r is AppResult.Success && (r as AppResult.Success).data.size == 3)
        val e = env.events().single()
        assertEquals("api:print /user", e.operation); assertEquals(OpsStatus.SUCCESS, e.status)
        assertFalse(e.responseBody!!.contains("topsecret")); assertTrue(e.responseBody!!.contains("n1"))
        assertTrue(env.observer.pending.value.isEmpty())
    }
    @Test fun rejectedCommandRecordedAndResultUnchanged() = runBlocking {
        val env = Env(Fake(rejectAdd = true))
        val r = env.manager.execute(cfg) { it.add("/ip/address", mapOf("address" to "1.1.1.1/24", "password" to "hunter2")) }
        assertEquals(ApiError.CODE_ROUTER_REJECTED, ((r as AppResult.Error).error).code)
        val e = env.events().single()
        assertEquals(OpsSeverity.WARN, e.severity); assertEquals(ApiError.CODE_ROUTER_REJECTED, e.errorCode)
        assertFalse(e.requestBody!!.contains("hunter2")); assertTrue(e.requestBody!!.contains("address=1.1.1.1/24"))
    }
    @Test fun gateRejectionRecordedAsExecuteEvent() = runBlocking {
        val env = Env(Fake()); env.manager.setOperationGate(ApiError.routerOffline())
        val r = env.manager.execute(cfg) { it.print("/system/resource") }
        assertTrue(r is AppResult.Error)
        val e = env.events().single()
        assertEquals("api:execute", e.operation); assertEquals(ApiError.CODE_ROUTER_OFFLINE, e.errorCode)
    }
    @Test fun repeatedGateRejectionsMergedNotFlooding() = runBlocking {
        val env = Env(Fake()); env.manager.setOperationGate(ApiError.routerOffline())
        repeat(50) { env.manager.execute(cfg) { it.print("/system/resource") } }
        assertEquals(1, env.events().size)
    }
    @Test fun correlationFlowsFromCoroutineContextAcrossCalls() = runBlocking {
        val env = Env(Fake())
        withContext(OpsCorrelation("term-1", "terminal", true)) {
            env.manager.execute(cfg) { it.print("/ip/address"); it.set("/ip/address", "*1", mapOf("comment" to "x")) }
        }
        val ev = env.events()
        assertEquals(2, ev.size); assertTrue(ev.all { it.correlationId == "term-1" && it.module == "terminal" })
    }
    @Test fun autoCorrelationSharedWithinOneExecute() = runBlocking {
        val env = Env(Fake())
        env.manager.execute(cfg) { it.print("/a"); it.print("/b") }
        val ev = env.events()
        assertEquals(2, ev.size); assertEquals(1, ev.map { it.correlationId }.toSet().size); assertNotNull(ev[0].correlationId)
    }
    @Test fun observerFailureNeverAffectsTheRequest() = runBlocking {
        val boom = object : ps.mgtik.hotspot.core.network.RouterCallObserver {
            override fun callStarted(info: RouterCallInfo): Long = error("x")
            override fun callFinished(token: Long, info: RouterCallInfo, result: RouterCallResult) = error("y")
            override fun executeFinished(result: RouterExecuteResult) = error("z")
        }
        val m = RouterConnectionManager(RouterOsRestClient()).also { it.apiOverride = Fake(); it.observer = boom }
        val r = m.execute(cfg) { it.print("/user") }
        assertTrue(r is AppResult.Success)
        m.setOperationGate(ApiError.routerOffline())
        assertTrue(m.execute(cfg) { it.print("/user") } is AppResult.Error)
    }
    @Test fun noObserverMeansUnchangedBehavior() = runBlocking {
        val m = RouterConnectionManager(RouterOsRestClient()).also { it.apiOverride = Fake() }
        assertTrue(m.execute(cfg) { it.print("/user") } is AppResult.Success)
    }
    @Test fun cancellationRecordedAndRethrown() = runBlocking {
        val env = Env(object : RouterApi by Fake() {
            override val kind = RouterConnectionType.REST
            override val port = 443
            override suspend fun print(path: String, query: Map<String, String>, props: List<String>): List<JsonObject> { kotlinx.coroutines.delay(60_000); return emptyList() }
        })
        val job = CoroutineScope(Dispatchers.Default).launch { env.manager.execute(cfg) { it.print("/slow") } }
        kotlinx.coroutines.delay(300)
        assertEquals(1, env.observer.pending.value.size)
        job.cancel(); job.join()
        val ev = env.events()
        assertTrue(ev.any { it.status == OpsStatus.CANCELLED })
        assertTrue(env.observer.pending.value.isEmpty())
    }
}
