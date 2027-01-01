package ps.mgtik.hotspot.ops.terminal

import kotlinx.coroutines.flow.Flow

/**
 * سجل تنفيذ في Terminal. [output] يُملأ فقط في [TerminalStore.historyItem]/[TerminalStore.historyByCorrelation]؛ القوائم تحمل [hasOutput] فقط.
 */
data class HistoryItem(
    val id: Long,
    val command: String,
    val startedAtMs: Long,
    val status: String,
    val durationMs: Long?,
    val correlationId: String? = null,
    val batchId: String? = null,
    val message: String? = null,
    val errorCode: String? = null,
    val transport: String? = null,
    val affected: Int? = null,
    val total: Int? = null,
    val failures: List<ItemFailure> = emptyList(),
    val hasOutput: Boolean = false,
    val outputTruncated: Boolean = false,
    val output: String? = null
)

/** ما يُحفظ لتنفيذ واحد. التخزين ينقّي الأمر والنتيجة من الأسرار ويقتطع النتيجة مهما كان ما يصله. */
data class HistoryRecord(
    val command: String,
    val startedAtMs: Long,
    val status: String,
    val durationMs: Long?,
    val correlationId: String? = null,
    val batchId: String? = null,
    val message: String? = null,
    val errorCode: String? = null,
    val transport: String? = null,
    val affected: Int? = null,
    val total: Int? = null,
    val failures: List<ItemFailure> = emptyList(),
    val output: String? = null
)

data class HistoryQuery(val text: String = "", val inOutput: Boolean = false, val onlyFailed: Boolean = false, val limit: Int = 50, val onlySuccess: Boolean = false, val sinceMs: Long = 0)

data class Snippet(val id: Long, val title: String, val body: String, val createdAtMs: Long)

/** تخزين سجل Terminal (الأوامر ونتائجها) والمفضلة. هو مالك بيانات التنفيذ؛ أحداث OPS تربط به ولا تنسخه. */
interface TerminalStore {
    suspend fun addHistory(record: HistoryRecord): Long
    suspend fun searchHistory(query: HistoryQuery = HistoryQuery()): List<HistoryItem>
    suspend fun historyItem(id: Long): HistoryItem?
    suspend fun historyByCorrelation(correlationId: String): HistoryItem?
    suspend fun deleteHistory(id: Long)
    suspend fun clearHistory()
    val snippets: Flow<List<Snippet>>
    suspend fun saveSnippet(title: String, body: String): Long
    suspend fun deleteSnippet(id: Long)
}

/** ترميز عناصر الفشل الجماعي نصاً (سطر لكل عنصر `ref TAB message`، والرسالة بلا أسطر جديدة). */
object FailuresCodec {
    fun encode(f: List<ItemFailure>): String? =
        f.takeIf { it.isNotEmpty() }?.joinToString("\n") { "${it.ref.replace('\t', ' ').replace('\n', ' ')}\t${it.message.replace('\t', ' ').replace('\n', ' ')}" }

    fun decode(s: String?): List<ItemFailure> =
        s.orEmpty().lineSequence().mapNotNull { line ->
            val i = line.indexOf('\t')
            if (i <= 0) null else ItemFailure(line.substring(0, i), line.substring(i + 1))
        }.toList()
}
