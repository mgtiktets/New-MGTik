package ps.mgtik.hotspot.ops.terminal

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import ps.mgtik.hotspot.core.network.RouterApi
import ps.mgtik.hotspot.core.network.RouterCommandRejected
import ps.mgtik.hotspot.core.network.RouterConfig
import ps.mgtik.hotspot.core.network.RouterConnectionManager
import ps.mgtik.hotspot.core.network.RouterConnectionType
import ps.mgtik.hotspot.core.network.RouterOsRestClient
import ps.mgtik.hotspot.core.result.ApiError

private class FakeApi : RouterApi {
    override val kind = RouterConnectionType.API
    override val port = 8728
    val rows = mutableListOf(
        mutableMapOf(".id" to "*1", "name" to "a"),
        mutableMapOf(".id" to "*2", "name" to "b"),
        mutableMapOf(".id" to "*3", "name" to "c")
    )
    val calls = mutableListOf<String>()
    var rejectRef: String? = null
    val rejectRefs = mutableSetOf<String>()
    var failWith: Exception? = null
    var singleSupported = true

    override suspend fun print(path: String, query: Map<String, String>, props: List<String>): List<JsonObject> {
        calls += "print $path $query"
        failWith?.let { throw it }
        return rows.filter { r -> query.all { (k, v) -> r[k] == v } }.map { r -> JsonObject(r.mapValues { JsonPrimitive(it.value) }) }
    }
    override suspend fun add(path: String, attrs: Map<String, Any?>) { calls += "add $path $attrs"; if (attrs["name"] == "dup") throw RouterCommandRejected("already have such user") }
    override suspend fun set(path: String, ref: String, attrs: Map<String, Any?>) {
        calls += "set $path $ref $attrs"
        if (ref == rejectRef || ref in rejectRefs) throw RouterCommandRejected("invalid value")
    }
    override suspend fun setSingle(path: String, attrs: Map<String, Any?>) {
        if (!singleSupported) throw UnsupportedOperationException("nope")
        calls += "setSingle $path $attrs"
    }
    override suspend fun remove(path: String, ref: String): Boolean { calls += "remove $path $ref"; return rows.any { it["name"] == ref || it[".id"] == ref } }
    override suspend fun action(path: String, action: String, ref: String?) { calls += "action $path $action $ref" }
    override suspend fun command(path: String, attrs: Map<String, Any?>) { calls += "command $path $attrs" }
    override fun close() = Unit
}

class TerminalExecutorTest {
    private val cfg = RouterConfig(host = "10.0.0.1", username = "a", password = "b")

    private fun setup(api: FakeApi): TerminalExecutor {
        val manager = RouterConnectionManager(RouterOsRestClient()).also { it.apiOverride = api }
        return TerminalExecutor(manager)
    }
    private fun run(ex: TerminalExecutor, line: String) = runBlocking {
        ex.execute(cfg, (RouterOsCommandParser.parse(line) as ParseResult.Ok).command)
    }

    @Test fun printReturnsRealRowsAndTransport() {
        val api = FakeApi()
        val o = run(setup(api), "/ip hotspot user print where name=b")
        assertEquals(TerminalStatus.SUCCESS, o.status)
        assertEquals(listOf(mapOf(".id" to "*2", "name" to "b")), o.rows)
        assertEquals(RouterConnectionType.API, o.transport)
        assertTrue(formatRowsAsText(o.rows).contains("name=b"))
    }

    @Test fun routerRejectionIsCommandFailureNotConnectionFailure() {
        val api = FakeApi()
        val o = run(setup(api), "/ip hotspot user add name=dup")
        assertEquals(TerminalStatus.COMMAND_REJECTED, o.status)
        assertEquals(ApiError.CODE_ROUTER_REJECTED, o.errorCode)
        assertEquals("already have such user", o.message)
    }

    @Test fun socketFailureIsConnectionFailureNotRejection() {
        val api = FakeApi().apply { failWith = java.net.ConnectException("Connection refused") }
        val o = run(setup(api), "/ip hotspot user print")
        assertEquals(TerminalStatus.CONNECTION_FAILED, o.status)
        assertEquals(ApiError.CODE_ROUTER_PORT_CLOSED, o.errorCode)
    }

    @Test fun timeoutIsDistinctStatus() {
        val api = FakeApi().apply { failWith = java.net.SocketTimeoutException("t") }
        assertEquals(TerminalStatus.TIMEOUT, run(setup(api), "/ip hotspot user print").status)
    }

    @Test fun gateClosedMeansNotSentAndNothingReachesRouter() {
        val api = FakeApi()
        val manager = RouterConnectionManager(RouterOsRestClient()).also { it.apiOverride = api; it.setOperationGate(ApiError.routerOffline()) }
        val o = run(TerminalExecutor(manager), "/ip hotspot user print")
        assertEquals(TerminalStatus.NOT_SENT, o.status)
        assertTrue(api.calls.isEmpty())
    }

    @Test fun findTargetResolvesIdsThenAppliesToEach() {
        val api = FakeApi()
        val o = run(setup(api), "/ip hotspot user disable [find]")
        assertEquals(TerminalStatus.SUCCESS, o.status)
        assertEquals(3, o.affected)
        assertEquals(listOf("*1", "*2", "*3"), api.calls.filter { it.startsWith("set") }.map { it.split(' ')[2] })
    }

    @Test fun rejectedItemDoesNotStopTheRestAndIsReportedPerItem() {
        val api = FakeApi().apply { rejectRef = "*2" }
        val o = run(setup(api), "/ip hotspot user set [find] comment=x")
        assertEquals(TerminalStatus.PARTIAL, o.status)
        assertEquals(2, o.affected); assertEquals(3, o.total)
        assertEquals(listOf(ItemFailure("*2", "invalid value")), o.failures)
        assertEquals(3, api.calls.count { it.startsWith("set") })
    }

    @Test fun firstItemRejectedButOthersSucceedIsPartialNotRejection() {
        val api = FakeApi().apply { rejectRef = "*1" }
        val o = run(setup(api), "/ip hotspot user set [find] comment=x")
        assertEquals(TerminalStatus.PARTIAL, o.status); assertEquals(2, o.affected); assertEquals("*1", o.failures.single().ref)
    }

    @Test fun allItemsRejectedIsACommandRejectionThatKeepsTheItemList() {
        val api = FakeApi().apply { rejectRefs += listOf("*1", "*2", "*3") }
        val o = run(setup(api), "/ip hotspot user set [find] comment=x")
        assertEquals(TerminalStatus.COMMAND_REJECTED, o.status); assertEquals(0, o.affected)
        assertEquals(listOf("*1", "*2", "*3"), o.failures.map { it.ref })
    }

    @Test fun singleItemRejectionIsPlainRejectionWithoutItemList() {
        val api = FakeApi().apply { rejectRef = "*1" }
        val o = run(setup(api), "/ip hotspot user set *1 comment=x")
        assertEquals(TerminalStatus.COMMAND_REJECTED, o.status); assertTrue(o.failures.isEmpty())
    }

    @Test fun successfulBulkReportsTotalAndNoFailures() {
        val o = run(setup(FakeApi()), "/ip hotspot user disable [find]")
        assertEquals(TerminalStatus.SUCCESS, o.status); assertEquals(3, o.total); assertTrue(o.failures.isEmpty())
    }

    @Test fun retryingFailedRefsTouchesOnlyThoseItems() {
        val api = FakeApi().apply { rejectRef = "*2" }
        val first = run(setup(api), "/ip hotspot user set [find] comment=x")
        val cmd = (RouterOsCommandParser.parse("/ip hotspot user set [find] comment=x") as ParseResult.Ok).command
            .withTarget(Target.Refs(first.failures.map { it.ref }))!!
        api.calls.clear(); api.rejectRef = null
        val o = runBlocking { setup(api).execute(cfg, cmd) }
        assertEquals(TerminalStatus.SUCCESS, o.status)
        assertEquals(listOf("set /ip/hotspot/user *2 {comment=x}"), api.calls.filter { it.startsWith("set") })
    }

    @Test fun withTargetOnlyAppliesToTargetedCommands() {
        val refs = Target.Refs(listOf("*9"))
        assertEquals(null, (RouterOsCommandParser.parse("/ip hotspot user print") as ParseResult.Ok).command.withTarget(refs))
        assertEquals(null, (RouterOsCommandParser.parse("/system reboot") as ParseResult.Ok).command.withTarget(refs))
        val rm = (RouterOsCommandParser.parse("/ip hotspot user remove [find]") as ParseResult.Ok).command.withTarget(refs) as TerminalCommand.Remove
        assertEquals(refs, rm.target)
    }

    @Test fun transcriptListsFailedItems() {
        val e = TerminalEntry(1, "x", "x", 0, outcome = TerminalOutcome(TerminalStatus.PARTIAL, message = "1/2: bad", affected = 1, failures = listOf(ItemFailure("*7", "bad")), total = 2), phase = EntryPhase.DONE)
        assertTrue(entryTranscript(e).contains("# failed *7: bad"))
    }

    @Test fun removeMissingItemIsRejected() {
        val api = FakeApi()
        assertEquals(TerminalStatus.COMMAND_REJECTED, run(setup(api), "/ip hotspot user remove nobody").status)
    }

    @Test fun singletonSetUnsupportedTransportIsReportedNotFaked() {
        val api = FakeApi().apply { singleSupported = false }
        assertEquals(TerminalStatus.UNSUPPORTED, run(setup(api), "/system identity set name=R1").status)
    }

    @Test fun genericAndActionTranslate() {
        val api = FakeApi()
        val ex = setup(api)
        run(ex, "/system reboot")
        run(ex, "/ip hotspot user reset-counters a")
        assertEquals(listOf("command /system/reboot {}", "action /ip/hotspot/user reset-counters a"), api.calls)
    }

    private fun count(ex: TerminalExecutor, line: String) = runBlocking {
        ex.countTargets(cfg, (RouterOsCommandParser.parse(line) as ParseResult.Ok).command)
    }

    @Test fun countTargetsCountsFindSelectionWithoutModifyingAnything() {
        val api = FakeApi()
        val ex = setup(api)
        assertEquals(1, count(ex, "/ip hotspot user disable [find name=b]"))
        assertEquals(3, count(ex, "/ip hotspot user disable [find]"))
        assertTrue(api.calls.all { it.startsWith("print") })
    }

    @Test fun countTargetsForExplicitRefsNeedsNoRouterCall() {
        val api = FakeApi()
        assertEquals(2, count(setup(api), "/ip hotspot user disable a,b"))
        assertTrue(api.calls.isEmpty())
    }

    @Test fun countTargetsIsNullWhenNoMultiTargetOrWhenRouterFails() {
        val api = FakeApi()
        val ex = setup(api)
        assertEquals(null, count(ex, "/ip hotspot user print"))
        assertEquals(null, count(ex, "/system reboot"))
        api.failWith = java.net.ConnectException("Connection refused")
        assertEquals(null, count(ex, "/ip hotspot user disable [find]"))
    }

    @Test fun cancellationPropagatesAndIsNotSwallowed() {
        val api = FakeApi().apply { failWith = CancellationException("cancelled") }
        var cancelled = false
        try { run(setup(api), "/ip hotspot user print") } catch (e: CancellationException) { cancelled = true }
        assertTrue(cancelled)
    }
}
