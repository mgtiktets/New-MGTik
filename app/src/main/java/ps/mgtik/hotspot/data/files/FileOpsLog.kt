package ps.mgtik.hotspot.data.files

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import ps.mgtik.hotspot.data.dbbackup.FtpFileTransferPort
import ps.mgtik.hotspot.domain.dbbackup.FileTransferPort
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject
import javax.inject.Singleton

/**
 * سجل «مركز العمليات» المشترك: تكتب فيه طبقة الملفات وبقية الوحدات التي تلمس ملفات الراوتر.
 * آخر 50 عملية (الأحدث أولاً)، تبقى بعد إغلاق التطبيق. ما كان جارياً عند الإغلاق يظهر فاشلاً.
 */
@Singleton
class FileOpsLog @Inject constructor(@ApplicationContext context: Context) {
    private val prefs = context.getSharedPreferences("file_operations", Context.MODE_PRIVATE)
    private val ids = AtomicLong(System.currentTimeMillis())
    private val _ops = MutableStateFlow(restore())
    val operations: StateFlow<List<FileOp>> = _ops.asStateFlow()

    fun add(type: FileOpType, path: String, external: Boolean = false): Long {
        val id = ids.incrementAndGet()
        _ops.update { (listOf(FileOp(id, type, path, retryable = !external, external = external)) + it).take(50) }
        persist()
        return id
    }

    fun change(id: Long, f: (FileOp) -> FileOp) = _ops.update { list -> list.map { if (it.id == id) f(it) else it } }

    /** عملية تديرها وحدة أخرى (لا تُلغى ولا تُعاد من هنا): تُعرض حالتها ونتيجتها فقط. */
    suspend fun <T> track(type: FileOpType, path: String, block: suspend (FileProgress) -> T): T {
        val id = add(type, path, external = true)
        change(id) { it.copy(state = FileOpState.RUNNING) }
        try {
            val result = block { done, total -> change(id) { it.copy(done = done, total = total) } }
            change(id) { it.copy(state = FileOpState.DONE) }
            return result
        } catch (e: CancellationException) {
            change(id) { it.copy(state = FileOpState.CANCELLED) }
            throw e
        } catch (e: Exception) {
            change(id) { it.copy(state = FileOpState.FAILED, error = e.message ?: e.javaClass.simpleName) }
            throw e
        } finally { persist() }
    }

    /** يسجل نتيجة عملية انتهت. [error] = null يعني نجاحاً متحققاً منه. */
    fun note(type: FileOpType, path: String, error: String?) {
        val id = add(type, path, external = true)
        change(id) { it.copy(state = if (error == null) FileOpState.DONE else FileOpState.FAILED, error = error) }
        persist()
    }

    fun persist() {
        val rows = _ops.value.joinToString("\n") { o ->
            listOf(o.id, o.type.name, o.state.name, o.path, o.error.orEmpty().replace(Regex("[\t\n\r]"), " ")).joinToString("\t")
        }
        prefs.edit().putString("ops", rows).apply()
    }

    private fun restore(): List<FileOp> = prefs.getString("ops", "").orEmpty().lines().mapNotNull { row ->
        val p = row.split('\t')
        if (p.size != 5) return@mapNotNull null
        runCatching {
            val state = FileOpState.valueOf(p[2])
            val interrupted = state == FileOpState.PENDING || state == FileOpState.RUNNING
            FileOp(
                p[0].toLong(), FileOpType.valueOf(p[1]), p[3], if (interrupted) FileOpState.FAILED else state,
                error = if (interrupted) "interrupted: the app was closed" else p[4].ifEmpty { null }, retryable = false
            )
        }.getOrNull()
    }
}

/** منفذ النقل الذي تستعمله بقية الوحدات: النقل نفسه، مع ظهوره في مركز العمليات. */
@Singleton
class TrackedTransferPort @Inject constructor(
    private val raw: FtpFileTransferPort,
    private val log: FileOpsLog
) : FileTransferPort {
    override suspend fun download(fileName: String, sink: OutputStream, offset: Long, onProgress: (Long) -> Unit) =
        log.track(FileOpType.DOWNLOAD, fileName) { p -> raw.download(fileName, sink, offset) { p.report(it, 0); onProgress(it) } }

    override suspend fun upload(fileName: String, source: InputStream, onProgress: (Long) -> Unit) =
        log.track(FileOpType.UPLOAD, fileName) { p -> raw.upload(fileName, source) { p.report(it, 0); onProgress(it) } }

    override suspend fun makeDirectory(path: String) = raw.makeDirectory(path)
    override suspend fun rename(from: String, to: String) = raw.rename(from, to)
    override suspend fun append(fileName: String, source: InputStream, onProgress: (Long) -> Unit) = raw.append(fileName, source, onProgress)
}
