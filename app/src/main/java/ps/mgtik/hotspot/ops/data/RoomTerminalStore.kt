package ps.mgtik.hotspot.ops.data

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import ps.mgtik.hotspot.ops.core.OpsRedactor
import ps.mgtik.hotspot.ops.terminal.CommandRedactor
import ps.mgtik.hotspot.ops.terminal.FailuresCodec
import ps.mgtik.hotspot.ops.terminal.HistoryItem
import ps.mgtik.hotspot.ops.terminal.HistoryQuery
import ps.mgtik.hotspot.ops.terminal.HistoryRecord
import ps.mgtik.hotspot.ops.terminal.OutputText
import ps.mgtik.hotspot.ops.terminal.Snippet
import ps.mgtik.hotspot.ops.terminal.TerminalStore

class RoomTerminalStore(private val dao: TerminalDao, private val clock: () -> Long = System::currentTimeMillis) : TerminalStore {

    /**
     * يحفظ التنفيذ: الأمر والنتيجة والرسائل تُنقّى من الأسرار، والنتيجة تُقتطع عند حد أسطر كاملة.
     * الاحتفاظ: آخر [MAX_HISTORY] سجلاً، ومجموع النتائج تحت [MAX_TOTAL_OUTPUT_CHARS] (تُسقط نتائج الأقدم وتبقى أوامرها).
     */
    override suspend fun addHistory(record: HistoryRecord): Long {
        // اقتطاع أولي يحدّ كلفة التنقية على نتائج ضخمة، ثم تنقية، ثم الاقتطاع النهائي على حدود الأسطر
        val (output, cut) = record.output?.takeIf { it.isNotEmpty() }?.let { raw ->
            val pre = OutputText.clip(raw, OutputText.MAX_PERSISTED_CHARS * 2)
            val (clipped, again) = OutputText.clip(OpsRedactor.redact(pre.first))
            clipped to (pre.second || again)
        } ?: (null to false)
        val id = dao.insertHistory(
            TerminalHistoryEntity(
                command = CommandRedactor.redact(record.command).take(MAX_COMMAND), startedAt = record.startedAtMs, status = record.status, durationMs = record.durationMs,
                correlationId = record.correlationId, batchId = record.batchId,
                message = record.message?.let { OpsRedactor.redact(it) }?.take(MAX_MESSAGE), errorCode = record.errorCode, transport = record.transport,
                affected = record.affected, total = record.total,
                failures = FailuresCodec.encode(record.failures.map { it.copy(message = OpsRedactor.redact(it.message).take(MAX_MESSAGE)) }),
                output = output, outputTruncated = if (output == null) null else cut
            )
        )
        dao.trimHistory(MAX_HISTORY)
        var guard = 0
        while (guard++ < MAX_TRIM_ROUNDS && dao.totalOutputChars() > MAX_TOTAL_OUTPUT_CHARS) dao.dropOldestOutputs(TRIM_BATCH)
        return id
    }

    override suspend fun searchHistory(query: HistoryQuery): List<HistoryItem> =
        dao.searchHistory(likeEscape(query.text.trim()), if (query.inOutput) 1 else 0, if (query.onlyFailed) 1 else 0, query.limit.coerceIn(1, MAX_PAGE), if (query.onlySuccess) 1 else 0, query.sinceMs).map {
            HistoryItem(
                it.id, it.command, it.startedAt, it.status, it.durationMs, it.correlationId, it.batchId, it.message, it.errorCode, it.transport,
                it.affected, it.total, FailuresCodec.decode(it.failures), it.hasOutput, it.outputTruncated == true
            )
        }

    override suspend fun historyItem(id: Long): HistoryItem? = dao.historyById(id)?.toItem()
    override suspend fun historyByCorrelation(correlationId: String): HistoryItem? = dao.historyByCorrelation(correlationId)?.toItem()
    override suspend fun deleteHistory(id: Long) = dao.deleteHistory(id)
    override suspend fun clearHistory() = dao.clearHistory()

    private fun TerminalHistoryEntity.toItem() = HistoryItem(
        id, command, startedAt, status, durationMs, correlationId, batchId, message, errorCode, transport, affected, total,
        FailuresCodec.decode(failures), hasOutput = !output.isNullOrEmpty(), outputTruncated = outputTruncated == true, output = output
    )

    override val snippets: Flow<List<Snippet>> = dao.observeSnippets().map { l -> l.map { Snippet(it.id, it.title, it.body, it.createdAt) } }

    override suspend fun saveSnippet(title: String, body: String): Long =
        dao.insertSnippet(TerminalSnippetEntity(title = title.trim().take(MAX_TITLE), body = CommandRedactor.redact(body).take(MAX_COMMAND * 4), createdAt = clock()))

    override suspend fun deleteSnippet(id: Long) = dao.deleteSnippet(id)

    companion object {
        const val MAX_HISTORY = 500
        const val MAX_TOTAL_OUTPUT_CHARS = 8_000_000L
        private const val MAX_COMMAND = 4000
        private const val MAX_MESSAGE = 1000
        private const val MAX_TITLE = 80
        private const val MAX_PAGE = 500
        private const val MAX_TRIM_ROUNDS = 25
        private const val TRIM_BATCH = 20

        /** يحيّد محارف LIKE (`\` `%` `_`) كي يُبحث عن النص حرفياً مع ESCAPE '\'. */
        internal fun likeEscape(s: String): String = s.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_")
    }
}
