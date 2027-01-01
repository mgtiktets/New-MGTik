package ps.mgtik.hotspot.ui.viewmodel

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import ps.mgtik.hotspot.data.files.FileOpState
import ps.mgtik.hotspot.data.files.FileOpType
import ps.mgtik.hotspot.data.files.FileStorageMonitor
import ps.mgtik.hotspot.data.files.FileTask
import ps.mgtik.hotspot.data.files.RouterFiles
import ps.mgtik.hotspot.data.files.StorageSample
import ps.mgtik.hotspot.domain.files.FileKind
import ps.mgtik.hotspot.domain.files.FileRules
import ps.mgtik.hotspot.domain.files.RouterSchedule
import ps.mgtik.hotspot.domain.files.FileSort
import ps.mgtik.hotspot.domain.files.RouterFile
import ps.mgtik.hotspot.domain.model.RouterConnectionState
import ps.mgtik.hotspot.domain.repository.IRouterStateManager
import ps.mgtik.hotspot.domain.routerbackup.RouterBackupInfo
import ps.mgtik.hotspot.ui.util.ShareFiles
import java.io.File
import javax.inject.Inject

/** ملف مفتوح في العارض/المحرر. [rows] لـ CSV، [entries] لـ ZIP، [jsonOk] لـ JSON. */
data class OpenFile(
    val file: RouterFile, val text: String, val editable: Boolean, val rows: List<List<String>> = emptyList(),
    val entries: List<String> = emptyList(), val jsonOk: Boolean? = null
)

data class FilesUiState(
    val connection: RouterConnectionState = RouterConnectionState.DISCONNECTED,
    val loading: Boolean = false,
    val all: List<RouterFile> = emptyList(),
    val info: RouterBackupInfo? = null,
    val dir: String = "",
    val query: String = "",
    val kind: FileKind? = null,
    val sort: FileSort = FileSort.NAME,
    val selected: Set<String> = emptySet(),
    val hashes: Map<String, String> = emptyMap(),
    val history: List<StorageSample> = emptyList(),
    val tasks: Set<FileTask> = emptySet(),
    val saved: List<File> = emptyList(),
    val open: OpenFile? = null,
    val routerSchedules: Set<RouterSchedule> = emptySet(),
    val error: String? = null
) {
    val visible: List<RouterFile>
        get() {
            // البحث والتصفية يشملان كل المجلدات؛ بدونهما يُعرض المجلد الحالي
            val base = if (query.isBlank() && kind == null) FileRules.childrenOf(all, dir)
            else all.filter { (query.isBlank() || it.name.contains(query, ignoreCase = true)) && (kind == null || FileRules.kindOf(it) == kind) }
            return FileRules.sort(base, sort)
        }
    val selectedFiles get() = all.filter { it.name in selected }
}

@HiltViewModel
class FileManagerViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val files: RouterFiles,
    private val monitor: FileStorageMonitor,
    private val routerState: IRouterStateManager
) : ViewModel() {
    private val state = MutableStateFlow(FilesUiState(history = monitor.history(), tasks = enabledTasks(), saved = monitor.savedCopies()))
    val ui = state.asStateFlow()
    val operations = files.operations

    init {
        viewModelScope.launch {
            routerState.status.map { it.state }.distinctUntilChanged().collect { c ->
                state.update { it.copy(connection = c) }
                if (c == RouterConnectionState.CONNECTED) refresh()
            }
        }
        // انتهاء أي عملية ← قراءة القائمة من جديد
        viewModelScope.launch {
            files.operations.map { ops -> ops.count { it.state == FileOpState.DONE || it.state == FileOpState.FAILED } }
                .distinctUntilChanged().collect { if (it > 0) refresh() }
        }
    }

    fun refresh() {
        viewModelScope.launch {
            state.update { it.copy(loading = true, error = null) }
            safely {
                val all = files.list()
                val info = files.storage()
                state.update { s -> s.copy(all = all, info = info, selected = s.selected.filterTo(HashSet()) { n -> all.any { it.name == n } }) }
                monitor.check()
                state.update { it.copy(history = monitor.history()) }
            }
            // قراءة المجدولات مستقلة: رفض صلاحيتها لا يعطل القائمة
            safely { val scheduled = files.routerSchedules(); state.update { it.copy(routerSchedules = scheduled) } }
            state.update { it.copy(loading = false) }
        }
    }

    fun retryConnection() = routerState.retry()
    fun openDir(dir: String) = state.update { it.copy(dir = dir, selected = emptySet()) }
    fun query(q: String) = state.update { it.copy(query = q) }
    fun filter(k: FileKind?) = state.update { it.copy(kind = k) }
    fun sort(s: FileSort) = state.update { it.copy(sort = s) }
    fun toggle(name: String) = state.update { it.copy(selected = if (name in it.selected) it.selected - name else it.selected + name) }
    fun selectAll() = state.update { s -> s.copy(selected = s.visible.map { it.name }.toSet()) }
    fun selectOnly(name: String) = state.update { it.copy(selected = setOf(name)) }
    fun clearSelection() = state.update { it.copy(selected = emptySet()) }
    fun closeFile() = state.update { it.copy(open = null) }
    fun clearError() = state.update { it.copy(error = null) }
    fun setTask(task: FileTask, on: Boolean) { monitor.setEnabled(task, on); state.update { it.copy(tasks = enabledTasks()) } }
    fun reloadSaved() = state.update { it.copy(saved = monitor.savedCopies()) }
    private fun enabledTasks() = FileTask.entries.filter { monitor.enabled(it) }.toSet()

    /** نسخة مؤقتة قابلة للمشاركة تحت cacheDir/exports. */
    fun share(file: File) = export(file.name.substringAfter('_')) { target ->
        // حزمة التشخيص أصلاً في مجلد المشاركة: نسخها فوق نفسها يحذفها
        if (target.canonicalPath != file.canonicalPath) file.copyTo(target, overwrite = true)
    }

    /** تقرير للدعم الفني: أسماء وأحجام ومساحة فقط، بلا محتوى أي ملف. */
    fun supportReport() = export("router-files-report.txt") { target ->
        val s = state.value
        target.writeText(buildString {
            appendLine("RouterOS ${s.info?.rosVersion.orEmpty()}")
            appendLine("free=${s.info?.freeBytes} total=${s.info?.totalBytes}")
            s.all.sortedBy { it.name }.forEach { appendLine("${it.name}\t${it.type}\t${it.size ?: ""}") }
            appendLine("--- operations")
            operations.value.forEach { appendLine("${it.type}\t${it.state}\t${it.path}\t${it.error.orEmpty()}") }
        })
    }

    private fun export(name: String, write: (File) -> Unit) {
        viewModelScope.launch {
            safely {
                val target = withContext(Dispatchers.IO) {
                    File(File(context.cacheDir, "exports").apply { mkdirs() }, name).also { write(it) }
                }
                ShareFiles.share(context, target, "application/octet-stream")
            }
        }
    }
    fun cancel(id: Long) = files.cancel(id)
    fun retry(id: Long) = files.retry(id)

    fun open(file: RouterFile) {
        viewModelScope.launch {
            safely {
                val kind = FileRules.kindOf(file)
                if (kind == FileKind.BACKUP || kind == FileKind.PACKAGE || kind == FileKind.DATABASE) return@safely
                val bytes = files.read(file, FileRules.MAX_VIEW_BYTES)
                val view = withContext(Dispatchers.Default) {
                    if (kind == FileKind.ZIP) OpenFile(file, "", false, entries = FileRules.zipEntries(bytes.inputStream()))
                    else if (FileRules.looksBinary(bytes)) OpenFile(file, "", false)
                    else {
                        val text = bytes.toString(Charsets.UTF_8)
                        // لا تحرير إن لم يكن الترميز UTF-8 سليماً: الحفظ سيتلف الملف
                        val lossless = text.toByteArray(Charsets.UTF_8).contentEquals(bytes)
                        OpenFile(
                            file, text, editable = lossless && bytes.size <= FileRules.MAX_EDIT_BYTES && !FileRules.isProtected(file),
                            rows = if (kind == FileKind.CSV) FileRules.parseCsv(text, if (file.extension == "tsv") '\t' else ',') else emptyList(),
                            jsonOk = if (kind == FileKind.JSON) runCatching { Json.decodeFromString(JsonElement.serializer(), text) }.isSuccess else null
                        )
                    }
                }
                state.update { it.copy(open = view) }
            }
        }
    }

    /** يحفظ ويُبقي المحرر مفتوحاً. يرفض الكتابة فوق تغيير حدث على الراوتر منذ فتح الملف. */
    fun save(open: OpenFile, text: String) {
        val path = open.file.name
        files.submit(FileOpType.UPLOAD, path) { p ->
            val current = files.list().firstOrNull { it.name == path } ?: error("$path is no longer on the router")
            if (files.read(current, FileRules.MAX_VIEW_BYTES).toString(Charsets.UTF_8) != open.text) {
                error("$path changed on the router since it was opened; copy your text and reopen it")
            }
            files.withTemp { temp -> temp.writeBytes(text.toByteArray(Charsets.UTF_8)); files.upload(path, temp, overwrite = true, p) }
            state.update { s -> if (s.open?.file?.name == path) s.copy(open = s.open.copy(text = text)) else s }
        }
    }

    fun createTextFile(name: String) = withName(name) { path ->
        files.submit(FileOpType.UPLOAD, path) { p -> files.withTemp { temp -> temp.writeText("\n"); files.upload(path, temp, overwrite = false, p) } }
    }

    fun createFolder(name: String) = withName(name) { path -> files.submit(FileOpType.MKDIR, path) { files.makeFolder(path) } }

    fun rename(file: RouterFile, newName: String) {
        val path = FileRules.join(file.parent, newName.trim())
        if (!FileRules.isSafeName(newName.trim())) return invalidName()
        files.submit(FileOpType.RENAME, file.name) { p -> files.rename(file, path, p) }
    }

    /** نقل أو نسخ الملفات المحددة إلى [targetDir] ("" = الجذر). */
    fun transferSelected(targetDir: String, move: Boolean) {
        val dir = targetDir.trim().trim('/')
        // النقل لا يلمس الملفات المحمية
        // المجلد يشمل محتواه؛ فحص حمايته داخل العملية نفسها كي يظهر سبب الرفض
        FileRules.topLevel(state.value.selectedFiles).filter { it.type != "disk" && !(move && !it.isDirectory && FileRules.isProtected(it)) }.forEach { f ->
            val path = FileRules.join(dir, f.baseName)
            if (move) files.submit(FileOpType.RENAME, f.name) { p -> files.rename(f, path, p) }
            else files.submit(FileOpType.COPY, f.name) { p -> files.copy(f, path, p) }
        }
        clearSelection()
    }

    fun cleanup(targets: List<RouterFile>) = files.cleanup(targets)

    fun setRouterSchedule(schedule: RouterSchedule, on: Boolean) {
        viewModelScope.launch {
            safely { files.setRouterSchedule(schedule, on, monitor.thresholdPercent) }
            safely { val now = files.routerSchedules(); state.update { it.copy(routerSchedules = now) } }
        }
    }

    fun delete(targets: List<RouterFile>) {
        FileRules.topLevel(targets).forEach { f -> files.submit(FileOpType.DELETE, f.name) { p -> files.delete(f, p) } }
        clearSelection()
    }

    fun downloadTo(file: RouterFile, uri: Uri) {
        files.submit(FileOpType.DOWNLOAD, file.name) { p ->
            files.downloadTo(file, { context.contentResolver.openOutputStream(uri, "wt") ?: error("cannot write to the chosen location") }, p)
        }
    }

    fun downloadToFolder(targets: List<RouterFile>, tree: Uri) {
        val parent = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
        targets.filter { !it.isDirectory }.forEach { f ->
            files.submit(FileOpType.DOWNLOAD, f.name) { p ->
                files.downloadTo(f, {
                    val doc = DocumentsContract.createDocument(context.contentResolver, parent, "application/octet-stream", f.baseName)
                        ?: error("cannot create ${f.baseName}")
                    context.contentResolver.openOutputStream(doc) ?: error("cannot write ${f.baseName}")
                }, p)
            }
        }
        clearSelection()
    }

    /** أسماء من الملفات المختارة الموجودة سلفاً في المجلد الحالي (للتأكيد قبل الاستبدال). */
    fun existingNames(uris: List<Uri>): List<String> =
        uris.map { FileRules.join(state.value.dir, displayName(it)) }.filter { p -> state.value.all.any { it.name == p } }

    fun upload(uris: List<Uri>, overwrite: Boolean) {
        val dir = state.value.dir
        uris.forEach { uri ->
            val path = FileRules.join(dir, displayName(uri))
            val replace = overwrite
            files.submit(FileOpType.UPLOAD, path) { p ->
                files.withTemp { temp ->
                    copyFromPhone(uri, temp)
                    files.upload(path, temp, replace, p)
                }
            }
        }
    }

    /** بصمة الملفات متساوية الحجم (حتى 5MB للملف) لتأكيد التكرار. */
    fun findDuplicates() {
        val groups = FileRules.sameSizeGroups(state.value.all).flatten().filter { (it.size ?: 0L) <= MAX_HASH_BYTES }
        files.submit(FileOpType.ANALYZE, "duplicates") { p ->
            groups.forEachIndexed { i, f ->
                p.report(i.toLong(), groups.size.toLong())
                files.withTemp { temp -> val hash = files.fetch(f, temp); state.update { it.copy(hashes = it.hashes + (f.name to hash)) } }
            }
        }
    }

    private fun copyFromPhone(uri: Uri, dest: File) {
        val input = context.contentResolver.openInputStream(uri) ?: error("cannot read the chosen file")
        input.use { source -> dest.outputStream().use { source.copyTo(it) } }
    }

    private fun displayName(uri: Uri): String =
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }?.substringAfterLast('/') ?: "upload.bin"

    private fun withName(name: String, block: (String) -> Unit) {
        if (!FileRules.isSafeName(name.trim())) invalidName() else block(FileRules.join(state.value.dir, name.trim()))
    }

    private fun invalidName() = state.update { it.copy(error = context.getString(ps.mgtik.hotspot.R.string.fm_bad_name)) }

    private suspend fun safely(block: suspend () -> Unit) {
        try { block() } catch (e: CancellationException) { throw e } catch (e: Exception) { state.update { it.copy(error = e.message ?: e.javaClass.simpleName) } }
    }

    private companion object { const val MAX_HASH_BYTES = 5L * 1024 * 1024 }
}
