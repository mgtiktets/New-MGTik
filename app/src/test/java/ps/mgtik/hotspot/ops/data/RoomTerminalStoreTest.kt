package ps.mgtik.hotspot.ops.data

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import ps.mgtik.hotspot.ops.core.OpsKind
import ps.mgtik.hotspot.ops.core.OpsSeverity
import ps.mgtik.hotspot.ops.core.OpsSource
import ps.mgtik.hotspot.ops.core.OpsStatus
import ps.mgtik.hotspot.ops.terminal.HistoryQuery
import ps.mgtik.hotspot.ops.terminal.HistoryRecord
import ps.mgtik.hotspot.ops.terminal.ItemFailure
import ps.mgtik.hotspot.ops.terminal.OutputText
import ps.mgtik.hotspot.ops.terminal.ParseError
import ps.mgtik.hotspot.ops.terminal.ParseResult
import ps.mgtik.hotspot.ops.terminal.RouterOsCommandParser
import ps.mgtik.hotspot.ops.terminal.TerminalCommand
import ps.mgtik.hotspot.ops.terminal.TerminalOpsMapper
import ps.mgtik.hotspot.ops.terminal.TerminalOutcome
import ps.mgtik.hotspot.ops.terminal.TerminalStatus

private class MemTerminalDao : TerminalDao {
    val history = mutableListOf<TerminalHistoryEntity>()
    val snippets = mutableListOf<TerminalSnippetEntity>()
    private var seq = 0L
    override suspend fun insertHistory(e: TerminalHistoryEntity): Long { history += e.copy(id = ++seq); return seq }
    override suspend fun searchHistory(q: String, inOutput: Int, onlyFailed: Int, limit: Int, onlySuccess: Int, since: Long): List<TerminalHistoryRow> {
        val needle = q.replace(Regex("""\\([\\%_])"""), "$1")
        return history.sortedByDescending { it.id }
            .filter { onlyFailed == 0 || it.status != "SUCCESS" }
            .filter { (onlySuccess == 0 || it.status == "SUCCESS") && it.startedAt >= since }
            .filter { needle.isEmpty() || it.command.contains(needle, true) || it.message.orEmpty().contains(needle, true) || (inOutput == 1 && it.output.orEmpty().contains(needle, true)) }
            .take(limit)
            .map { TerminalHistoryRow(it.id, it.command, it.startedAt, it.status, it.durationMs, it.correlationId, it.batchId, it.message, it.errorCode, it.transport, it.affected, it.total, it.failures, it.outputTruncated, !it.output.isNullOrEmpty()) }
    }
    override suspend fun historyById(id: Long) = history.firstOrNull { it.id == id }
    override suspend fun historyByCorrelation(correlationId: String) = history.filter { it.correlationId == correlationId }.sortedWith(compareBy<TerminalHistoryEntity> { if (it.status == "CHECK_FAILED") 1 else 0 }.thenByDescending { it.id }).firstOrNull()
    override suspend fun deleteHistory(id: Long) { history.removeAll { it.id == id } }
    override suspend fun totalOutputChars(): Long = history.sumOf { (it.output?.length ?: 0).toLong() }
    override suspend fun dropOldestOutputs(n: Int) {
        history.filter { it.output != null }.sortedBy { it.id }.take(n).forEach { o -> history[history.indexOf(o)] = o.copy(output = null, outputTruncated = true) }
    }
    override suspend fun trimHistory(keep: Int): Int { val keepIds = history.sortedByDescending { it.id }.take(keep).map { it.id }.toSet(); val b = history.size; history.removeAll { it.id !in keepIds }; return b - history.size }
    override suspend fun clearHistory() { history.clear() }
    override fun observeSnippets(): Flow<List<TerminalSnippetEntity>> = emptyFlow()
    override suspend fun insertSnippet(e: TerminalSnippetEntity): Long { snippets += e.copy(id = ++seq); return seq }
    override suspend fun deleteSnippet(id: Long) { snippets.removeAll { it.id == id } }
}

class RoomTerminalStoreTest {
    private fun rec(cmd: String, at: Long = 1, status: String = "SUCCESS", output: String? = null, corr: String? = null, failures: List<ItemFailure> = emptyList()) =
        HistoryRecord(command = cmd, startedAtMs = at, status = status, durationMs = 10, correlationId = corr, output = output, failures = failures)

    @Test fun historyStoresOnlyRedactedCommandAndOutput() = runBlocking {
        val dao = MemTerminalDao(); val store = RoomTerminalStore(dao)
        store.addHistory(rec("/ip hotspot user add name=a password=topsecret", output = "0 name=a password=topsecret profile=default"))
        val e = dao.history.single()
        assertFalse(e.command.contains("topsecret")); assertFalse(e.output!!.contains("topsecret"))
        assertTrue(e.output!!.contains("password=***")); assertTrue(e.output!!.contains("profile=default"))
    }

    @Test fun everyRunIsKeptEvenWhenTheCommandRepeats() = runBlocking {
        // السجل يحفظ نتائج كل تنفيذ، فلا يُدمج التكرار المتتالي كما كان حين كان يحفظ نص الأمر وحده
        val dao = MemTerminalDao(); val store = RoomTerminalStore(dao)
        store.addHistory(rec("/ip hotspot user print", 1, output = "0 name=a"))
        store.addHistory(rec("/ip hotspot user print", 2, output = "0 name=a\n1 name=b"))
        assertEquals(2, dao.history.size)
    }

    @Test fun historyIsCappedAt500() = runBlocking {
        val dao = MemTerminalDao(); val store = RoomTerminalStore(dao)
        repeat(520) { store.addHistory(rec("/system identity print $it", it.toLong())) }
        assertEquals(500, dao.history.size)
        assertTrue(dao.history.none { it.command.endsWith(" 0") })
    }

    @Test fun longOutputIsClippedAtLineBoundaryAndFlagged() = runBlocking {
        val dao = MemTerminalDao(); val store = RoomTerminalStore(dao)
        store.addHistory(rec("/log print", output = "0123456789\n".repeat(20_000)))
        val e = dao.history.single()
        assertTrue(e.output!!.length <= OutputText.MAX_PERSISTED_CHARS)
        assertTrue(e.output!!.endsWith("0123456789")); assertEquals(true, e.outputTruncated)
    }

    @Test fun totalOutputBudgetDropsOldestOutputsButKeepsTheirCommands() = runBlocking {
        val dao = MemTerminalDao(); val store = RoomTerminalStore(dao)
        val big = "abcdefghi\n".repeat(10_000)   // 100k حرف
        repeat(100) { store.addHistory(rec("/cmd $it", it.toLong(), output = big)) }
        assertEquals(100, dao.history.size)
        assertTrue(dao.totalOutputChars() <= RoomTerminalStore.MAX_TOTAL_OUTPUT_CHARS)
        val oldest = dao.history.minByOrNull { it.id }!!
        assertEquals(null, oldest.output); assertEquals(true, oldest.outputTruncated)
        assertTrue(dao.history.maxByOrNull { it.id }!!.output != null)
    }

    @Test fun listsCarryNoOutputButSingleLookupsDo() = runBlocking {
        val dao = MemTerminalDao(); val store = RoomTerminalStore(dao)
        val id = store.addHistory(rec("/ip address print", corr = "corr-1", output = "0 address=1.1.1.1/24", failures = listOf(ItemFailure("*2", "bad"))))
        val listed = store.searchHistory().single()
        assertEquals(null, listed.output); assertTrue(listed.hasOutput); assertEquals(listOf(ItemFailure("*2", "bad")), listed.failures)
        assertEquals("0 address=1.1.1.1/24", store.historyItem(id)!!.output)
        assertEquals(id, store.historyByCorrelation("corr-1")!!.id)
        assertEquals(null, store.historyByCorrelation("nope"))
    }

    @Test fun correlationLookupPrefersTheCommandOverItsFailedCheck() = runBlocking {
        val dao = MemTerminalDao(); val store = RoomTerminalStore(dao)
        val cmd = store.addHistory(rec("/system resource print", corr = "c9", output = "uptime=1d"))
        store.addHistory(rec("@expect api", status = "CHECK_FAILED", corr = "c9"))
        assertEquals(cmd, store.historyByCorrelation("c9")!!.id)
    }

    @Test fun searchFiltersByCommandOutputAndFailure() = runBlocking {
        val dao = MemTerminalDao(); val store = RoomTerminalStore(dao)
        store.addHistory(rec("/ip hotspot user print", 1, output = "0 name=alice"))
        store.addHistory(rec("/ip firewall filter print", 2, status = "COMMAND_REJECTED"))
        store.addHistory(rec("/system identity print", 3))
        assertEquals(listOf("/ip firewall filter print"), store.searchHistory(HistoryQuery(text = "firewall")).map { it.command })
        assertTrue(store.searchHistory(HistoryQuery(text = "alice")).isEmpty())
        assertEquals(listOf("/ip hotspot user print"), store.searchHistory(HistoryQuery(text = "alice", inOutput = true)).map { it.command })
        assertEquals(listOf("/ip firewall filter print"), store.searchHistory(HistoryQuery(onlyFailed = true)).map { it.command })
        assertEquals(listOf("/system identity print", "/ip firewall filter print", "/ip hotspot user print"), store.searchHistory().map { it.command })
    }

    @Test fun likeMetaCharactersAreEscapedForTheDatabase() {
        assertEquals("100\\%", RoomTerminalStore.likeEscape("100%"))
        assertEquals("a\\_b", RoomTerminalStore.likeEscape("a_b"))
        assertEquals("a\\\\b", RoomTerminalStore.likeEscape("a\\b"))
    }

    @Test fun deleteAndClear() = runBlocking {
        val dao = MemTerminalDao(); val store = RoomTerminalStore(dao)
        val a = store.addHistory(rec("/a")); store.addHistory(rec("/b"))
        store.deleteHistory(a); assertEquals(listOf("/b"), store.searchHistory().map { it.command })
        store.clearHistory(); assertTrue(store.searchHistory().isEmpty())
    }

    @Test fun savedFavoriteNeverContainsSecrets() = runBlocking {
        val dao = MemTerminalDao(); val store = RoomTerminalStore(dao) { 42 }
        store.saveSnippet("  add user  ", "/ip hotspot user add name=a password=p1")
        val s = dao.snippets.single()
        assertEquals("add user", s.title); assertEquals(42, s.createdAt)
        assertFalse(s.body.contains("p1")); assertTrue(s.body.contains("password=***"))
    }

    private fun cmd(line: String) = (RouterOsCommandParser.parse(line) as ParseResult.Ok).command

    @Test fun failedCheckEventIsDescriptiveWarnNotAnIssueAndSharesTheCommandCorrelation() {
        val e = TerminalOpsMapper.checkFailedEvent("expected output to contain \"api\"", 5, "corr-1", "10.0.0.1:8728")
        assertEquals(OpsKind.EVENT, e.kind); assertEquals(OpsSeverity.WARN, e.severity); assertEquals(OpsStatus.FAILED, e.status)
        assertEquals("corr-1", e.correlationId); assertEquals("terminal", e.module); assertEquals("CHECK_FAILED", e.errorCode)
        assertEquals(null, e.requestBody); assertEquals(null, e.responseBody)
    }

    @Test fun successfulCommandBecomesInfoRequestEventWithMetadataOnly() {
        val c = cmd("/ip hotspot user print")
        val out = TerminalOutcome(TerminalStatus.SUCCESS, rows = listOf(mapOf("name" to "a", "password" to "x")), durationMs = 30)
        val e = TerminalOpsMapper.toEvent("/ip hotspot user print", c, out, 1000, "corr", "10.0.0.1:8728", null)
        assertEquals(OpsKind.REQUEST, e.kind); assertEquals(OpsSeverity.INFO, e.severity); assertEquals(OpsStatus.SUCCESS, e.status)
        assertEquals("terminal:print /ip/hotspot/user", e.operation)
        assertEquals("corr", e.correlationId); assertEquals(30L, e.durationMs)
        // لا نص أمر ولا نتيجة هنا: يبقيان في سجل Terminal ويُربطان بمعرّف الارتباط
        assertEquals(null, e.requestBody); assertEquals(null, e.responseBody)
    }

    @Test fun failuresMapToDistinctSeveritiesAndKeepOriginalMessage() {
        val c = cmd("/ip hotspot user add name=dup")
        fun ev(s: TerminalStatus, code: String? = null) = TerminalOpsMapper.toEvent("x", c, TerminalOutcome(s, message = "msg", errorCode = code, durationMs = 1), 1, "c", null, null)
        assertEquals(OpsSeverity.WARN, ev(TerminalStatus.COMMAND_REJECTED, "ROUTER_REJECTED").severity)
        assertEquals(OpsSeverity.ERROR, ev(TerminalStatus.CONNECTION_FAILED, "PORT_CLOSED").severity)
        assertEquals(OpsStatus.TIMEOUT, ev(TerminalStatus.TIMEOUT).status)
        assertEquals("msg", ev(TerminalStatus.ERROR).errorMessage)
        assertEquals(OpsKind.ERROR, ev(TerminalStatus.COMMAND_REJECTED).kind)
        assertEquals("COMMAND_REJECTED", ev(TerminalStatus.COMMAND_REJECTED).errorCode)
    }

    @Test fun parseErrorAndCancellationEvents() {
        val p = TerminalOpsMapper.parseErrorEvent("remove 3", ParseError.NUMBERS_NOT_SUPPORTED, "3", 5, "c", null)
        assertEquals(OpsSource.APP, p.source); assertEquals("NUMBERS_NOT_SUPPORTED", p.errorCode); assertEquals("terminal:parse", p.operation)
        val c = TerminalOpsMapper.cancelledEvent("/system reboot", cmd("/system reboot"), 100, 250, "c", null)
        assertEquals(OpsStatus.CANCELLED, c.status); assertEquals(150L, c.durationMs); assertEquals(null, c.requestBody)
        assertEquals("remove 3", p.requestBody)   // خطأ الكتابة لم يُنفَّذ ولا يدخل سجل Terminal، فنصه الوحيد هنا
    }
}
