package ps.mgtik.hotspot.data.files

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import ps.mgtik.hotspot.R
import ps.mgtik.hotspot.core.network.RouterOpKind
import ps.mgtik.hotspot.core.network.long
import ps.mgtik.hotspot.core.network.string
import ps.mgtik.hotspot.data.cleanup.CleanupHistory
import ps.mgtik.hotspot.data.dbbackup.DbOperationGuard
import ps.mgtik.hotspot.data.dbbackup.FtpFileTransferPort
import ps.mgtik.hotspot.data.hotspot.archiveKey
import ps.mgtik.hotspot.domain.files.RouterSchedule
import ps.mgtik.hotspot.domain.repository.IRouterStateManager
import ps.mgtik.hotspot.data.routerbackup.RouterBackupGuard
import ps.mgtik.hotspot.data.routerbackup.RouterBackupService
import ps.mgtik.hotspot.data.userman.UmUnits
import ps.mgtik.hotspot.domain.dbbackup.DbBackupException
import ps.mgtik.hotspot.domain.dbbackup.DbErr
import ps.mgtik.hotspot.domain.files.FileRules
import ps.mgtik.hotspot.domain.files.FolderProblem
import ps.mgtik.hotspot.domain.files.RouterFile
import ps.mgtik.hotspot.domain.model.NotificationLevel
import ps.mgtik.hotspot.domain.model.NotificationSource
import ps.mgtik.hotspot.domain.model.NotificationTarget
import ps.mgtik.hotspot.domain.routerbackup.RbOp
import ps.mgtik.hotspot.domain.notification.AppEvent
import ps.mgtik.hotspot.domain.repository.INotificationPublisher
import ps.mgtik.hotspot.ops.core.OpsEvent
import ps.mgtik.hotspot.ops.core.OpsKind
import ps.mgtik.hotspot.ops.core.OpsSeverity
import ps.mgtik.hotspot.ops.core.OpsSource
import ps.mgtik.hotspot.ops.core.OpsStatus
import ps.mgtik.hotspot.ops.core.OpsTelemetry
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

enum class FileOpType { DOWNLOAD, UPLOAD, DELETE, RENAME, COPY, MKDIR, ANALYZE }
enum class FileOpState { PENDING, RUNNING, DONE, FAILED, CANCELLED }

data class FileOp(
    val id: Long, val type: FileOpType, val path: String, val state: FileOpState = FileOpState.PENDING,
    val done: Long = 0, val total: Long = 0, val error: String? = null, val retryable: Boolean = true,
    /** تديرها وحدة أخرى: لا إلغاء من مركز العمليات. */
    val external: Boolean = false
) {
    val active get() = state == FileOpState.PENDING || state == FileOpState.RUNNING
}

/** يُبلّغ التقدم؛ يرمي CancellationException إن أُلغيت العملية، فيُقطع النقل. */
fun interface FileProgress { fun report(done: Long, total: Long) }

/**
 * طبقة ملفات الراوتر المشتركة: القائمة عبر API، والمحتوى عبر FTP الموجود ([FileTransferPort]).
 * عملية واحدة في كل لحظة (الباقي ينتظر)، ولا تعمل أثناء نسخ/استعادة جارية. لا نجاح دون قراءة ثانية.
 * العمليات تعيش في نطاق الطبقة فلا تنقطع بمغادرة الشاشة.
 */
@Singleton
class RouterFiles @Inject constructor(
    @ApplicationContext private val context: Context,
    private val router: RouterBackupService,
    // المنفذ الخام: هذه الطبقة تسجل عملياتها بنفسها
    private val transfer: FtpFileTransferPort,
    private val opsLog: FileOpsLog,
    private val routerState: IRouterStateManager,
    private val history: CleanupHistory,
    private val backupGuard: RouterBackupGuard,
    private val dbGuard: DbOperationGuard,
    private val notifications: INotificationPublisher
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mutex = Mutex()
    private val jobs = ConcurrentHashMap<Long, Job>()
    private val retries = ConcurrentHashMap<Long, () -> Unit>()
    val operations: StateFlow<List<FileOp>> = opsLog.operations

    suspend fun list(): List<RouterFile> = router.op(RouterOpKind.STANDARD) { api ->
        // proplist صريحة: لا نجلب contents
        api.print("/file", props = listOf(".id", "name", "type", "size", "creation-time", "last-modified")).mapNotNull { r ->
            val name = r.string("name")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            RouterFile(
                r.string(".id").orEmpty(), name, r.string("type").orEmpty(), r.long("size"),
                UmUnits.parseRouterDateTime(r.string("creation-time") ?: r.string("last-modified"))
            )
        }
    }

    suspend fun storage() = router.info()

    /** يضيف عملية للطابور. [block] يعمل وحده. */
    fun submit(type: FileOpType, path: String, block: suspend (FileProgress) -> Unit): Long {
        val id = opsLog.add(type, path)
        retries[id] = { submit(type, path, block) }
        jobs[id] = scope.launch {
            var started = 0L
            try {
                mutex.withLock {
                    if (dbGuard.active.value != null) throw DbBackupException(DbErr.BUSY, "a User Manager database operation is running", retryable = true)
                    val job = coroutineContext
                    // قفل نسخ الراوتر نفسه: لا ملفات أثناء نسخ/استعادة، ولا نسخ أثناء عملية ملف
                    backupGuard.exclusive(guardOp(type)) { _ ->
                        started = System.currentTimeMillis()
                        change(id) { it.copy(state = FileOpState.RUNNING) }
                        block { done, total -> job.ensureActive(); change(id) { it.copy(done = done, total = total) } }
                    }
                }
                change(id) { it.copy(state = FileOpState.DONE) }
                record(type, path, started, null)
            } catch (e: CancellationException) {
                change(id) { it.copy(state = FileOpState.CANCELLED) }
                throw e
            } catch (e: Exception) {
                val message = e.message ?: e.javaClass.simpleName
                change(id) { it.copy(state = FileOpState.FAILED, error = message) }
                record(type, path, started, message)
                notifyFailure(id, path, message)
            } finally { jobs.remove(id); opsLog.persist() }
        }
        return id
    }

    fun cancel(id: Long) { jobs[id]?.cancel() }
    fun retry(id: Long) { retries[id]?.invoke() }

    private fun guardOp(type: FileOpType) = when (type) {
        FileOpType.DOWNLOAD -> RbOp.DOWNLOAD
        FileOpType.UPLOAD, FileOpType.COPY -> RbOp.UPLOAD
        FileOpType.DELETE -> RbOp.DELETE
        else -> RbOp.LIST
    }

    // ───────────── العمليات (تُستدعى من داخل submit) ─────────────

    /** ينزّل [file] إلى [dest] ويتحقق من الحجم. يعيد SHA-256. */
    suspend fun fetch(file: RouterFile, dest: File, progress: FileProgress? = null): String {
        val size = file.size ?: throw DbBackupException(DbErr.VERIFY, "router reports no size for ${file.name}")
        requireSafe(file.name)
        // انقطاع الاتصال: يُستأنف التنزيل من حيث توقف (حتى 3 محاولات)
        var attempt = 0
        dest.delete()
        while (true) {
            attempt++
            try {
                FileOutputStream(dest, true).use { out -> transfer.download(file.name, out, dest.length()) { progress?.report(it, size) } }
                break
            } catch (e: DbBackupException) {
                if (!e.retryable || attempt >= 3) throw e
                delay(1_500L * attempt)
            }
        }
        if (dest.length() != size) throw DbBackupException(DbErr.VERIFY, "downloaded ${dest.length()} bytes, router has $size", retryable = true)
        return sha256(dest)
    }

    suspend fun downloadTo(file: RouterFile, sink: () -> OutputStream, progress: FileProgress) = withTemp { temp ->
        fetch(file, temp, progress)
        sink().use { out -> temp.inputStream().use { it.copyTo(out) } }
    }

    /**
     * يرفع [source] إلى [path]. عند الاستبدال تُحفظ نسخة من الأصل على الهاتف أولاً وتُعاد إن فشل الرفع؛
     * ملف جديد فشل رفعه يُحذف الناقص منه.
     */
    suspend fun upload(path: String, source: File, overwrite: Boolean, progress: FileProgress) {
        requireSafe(path)
        val existing = list().firstOrNull { it.name == path }
        if (existing != null && (!overwrite || existing.isDirectory)) throw DbBackupException(DbErr.NAME_EXISTS, "$path already exists")
        val size = source.length()
        val free = storage().let { info ->
            info.storage.firstOrNull { it.path.isNotEmpty() && path.startsWith(it.path + "/") }?.freeBytes ?: info.freeBytes
        }
        if (free != null && free < size + SPACE_MARGIN) throw DbBackupException(DbErr.NO_SPACE_ROUTER, "router free space $free < $size")
        val original = existing?.let { keepLocalCopy(it) }
        try {
            send(path, source, size, progress)
        } catch (e: Exception) {
            withContext(kotlinx.coroutines.NonCancellable) {
                if (original != null) runCatching { original.inputStream().use { input -> transfer.upload(path, input) { } } }
                    .onFailure { throw DbBackupException(DbErr.TRANSFER, "upload failed and the original was not restored; copy kept at ${original.path}", cause = e) }
                else if (existing == null) runCatching { router.op(RouterOpKind.STANDARD) { api -> api.remove("/file", path) } }
            }
            throw e
        }
    }

    /**
     * يرسل الملف حتى 3 محاولات. بعد انقطاع يحاول الإلحاق (APPE) بما وصل فعلاً ثم يطابق البصمة؛
     * إن رفض الراوتر الإلحاق أو اختلفت البصمة يعيد الرفع كاملاً.
     */
    private suspend fun send(path: String, source: File, size: Long, progress: FileProgress) {
        var offset = 0L
        var canResume = true
        var attempt = 0
        while (true) {
            attempt++
            try {
                source.inputStream().use { input ->
                    if (offset == 0L) transfer.upload(path, input) { progress.report(it, size) }
                    else {
                        skipFully(input, offset)
                        transfer.append(path, input) { progress.report(offset + it, size) }
                    }
                }
                val uploaded = list().firstOrNull { it.name == path }
                if (uploaded?.size != size) throw DbBackupException(DbErr.VERIFY, "router file size ${uploaded?.size} != $size", retryable = true)
                if (offset > 0 && withTemp { temp -> fetch(uploaded, temp) } != sha256(source)) {
                    canResume = false
                    throw DbBackupException(DbErr.VERIFY, "resumed upload does not match the source", retryable = true)
                }
                return
            } catch (e: DbBackupException) {
                val appendRejected = offset > 0 && !e.retryable
                if (appendRejected) canResume = false
                if (attempt >= 3 || (!e.retryable && !appendRejected)) throw e
                delay(1_500L * attempt)
                val partial = if (canResume) runCatching { list().firstOrNull { it.name == path }?.size }.getOrNull() else null
                offset = if (partial != null && partial > 0 && partial < size) partial else 0L
            }
        }
    }

    private fun skipFully(input: InputStream, count: Long) {
        var left = count
        while (left > 0) {
            val n = input.skip(left)
            if (n <= 0) throw DbBackupException(DbErr.TRANSFER, "cannot resume: the local file changed")
            left -= n
        }
    }

    // ───────────── التنظيف ─────────────

    /** حذف مرشحي التنظيف: كل ملف عملية مستقلة، والحصيلة تُسجل في سجل وحدة Cleanup. */
    fun cleanup(targets: List<RouterFile>) {
        if (targets.isEmpty()) return
        val started = System.currentTimeMillis()
        val routerKey = routerState.status.value.config.archiveKey()
        val deleted = ConcurrentHashMap.newKeySet<String>()
        val ids = targets.map { f -> submit(FileOpType.DELETE, f.name) { p -> delete(f, p); deleted.add(f.name) } }
        scope.launch {
            ids.forEach { jobs[it]?.join() }
            history.recordFiles(routerKey, started, targets.map { it.name to (it.name in deleted) })
        }
    }

    // ───────────── جدولة على الراوتر نفسه ─────────────

    suspend fun routerSchedules(): Set<RouterSchedule> = router.op(RouterOpKind.STANDARD) { api ->
        val names = api.print(SCHEDULER, props = listOf("name")).mapNotNull { it.string("name") }.toSet()
        RouterSchedule.entries.filter { it.schedulerName in names }.toSet()
    }

    /** يضيف أو يزيل مجدول `/system scheduler` باسمه الخاص فقط، ويتحقق بقراءة ثانية. */
    suspend fun setRouterSchedule(schedule: RouterSchedule, on: Boolean, thresholdPercent: Int) {
        router.op(RouterOpKind.STANDARD) { api ->
            val existing = api.print(SCHEDULER, props = listOf(".id", "name")).firstOrNull { it.string("name") == schedule.schedulerName }?.string(".id")
            if (on && existing == null) api.add(
                SCHEDULER,
                mapOf(
                    "name" to schedule.schedulerName, "on-event" to schedule.script(thresholdPercent),
                    "start-time" to schedule.startTime, "interval" to schedule.interval
                )
            )
            if (!on && existing != null) api.remove(SCHEDULER, existing)
        }
        if ((schedule in routerSchedules()) != on) throw DbBackupException(DbErr.VERIFY, "the router did not ${if (on) "add" else "remove"} ${schedule.schedulerName}")
    }

    /** نسخة دائمة على الهاتف قبل تعديل أو استبدال (آخر [KEEP_COPIES]). */
    private suspend fun keepLocalCopy(file: RouterFile): File {
        val dir = File(context.filesDir, "router_file_history").apply { mkdirs() }
        val dest = File(dir, "${System.currentTimeMillis()}_${file.baseName}")
        try { fetch(file, dest) } catch (e: Exception) { dest.delete(); throw e }
        dir.listFiles()?.sortedByDescending { it.name }?.drop(KEEP_COPIES)?.forEach { it.delete() }
        return dest
    }

    suspend fun delete(file: RouterFile, progress: FileProgress? = null) {
        requireSafe(file.name)
        val all = list()
        val current = all.firstOrNull { it.name == file.name } ?: return
        if (current.type == "disk") throw DbBackupException(DbErr.UNSUPPORTED, "a storage unit cannot be deleted")
        if (current.isDirectory) {
            refuse(FileRules.deleteProblem(current, all), current.name)
            removeEntries(FileRules.treeOf(all, current.name) + current, progress)
        } else removeEntries(listOf(current), progress)
    }

    /** الملفات أولاً ثم المجلدات من الأعمق، ثم تحقق بقراءة ثانية أن لا شيء بقي. */
    private suspend fun removeEntries(entries: List<RouterFile>, progress: FileProgress? = null) {
        val ordered = entries.sortedWith(compareBy<RouterFile> { it.isDirectory }.thenByDescending { it.name.count { c -> c == '/' } })
        var failure: Exception? = null
        router.op(RouterOpKind.STANDARD) { api ->
            ordered.forEachIndexed { i, f ->
                progress?.report(i.toLong(), ordered.size.toLong())
                try { api.remove("/file", f.id.ifEmpty { f.name }) } catch (e: CancellationException) { throw e } catch (e: Exception) { failure = e }
            }
        }
        val names = entries.map { it.name }.toSet()
        val left = list().filter { it.name in names }
        if (left.isNotEmpty()) throw DbBackupException(DbErr.VERIFY, "${left.size} item(s) still on the router, first: ${left.first().name}", cause = failure)
    }

    /** إعادة تسمية أو نقل عبر FTP. لا يكتب فوق موجود. */
    suspend fun rename(file: RouterFile, newPath: String, progress: FileProgress? = null) {
        requireSafe(file.name); requireSafe(newPath)
        if (file.isDirectory) return moveFolder(file, newPath, progress)
        if (list().any { it.name == newPath }) throw DbBackupException(DbErr.NAME_EXISTS, "$newPath already exists")
        transfer.rename(file.name, newPath)
        val after = list()
        if (after.none { it.name == newPath } || after.any { it.name == file.name }) throw DbBackupException(DbErr.VERIFY, "the router did not rename ${file.name}")
    }

    /** نسخ = تنزيل ثم رفع (لا يعتمد على أمر نسخ غير متوفر على v6). */
    suspend fun copy(file: RouterFile, newPath: String, progress: FileProgress) {
        if (file.isDirectory) return copyFolder(file, newPath, progress)
        withTemp { temp ->
            fetch(file, temp, progress)
            upload(newPath, temp, overwrite = false, progress)
        }
    }

    /**
     * ينشئ المجلدات ثم ينسخ الملفات واحداً واحداً ويتحقق من الشجرة كلها. عند الفشل أو الإلغاء يُحذف ما أُنشئ
     * (الوجهة لم تكن موجودة قبل العملية).
     */
    private suspend fun copyFolder(folder: RouterFile, target: String, progress: FileProgress) {
        val all = list()
        if (all.none { it.name == folder.name && it.isDirectory }) throw DbBackupException(DbErr.NOT_FOUND, "${folder.name} is not on the router")
        refuse(FileRules.transferProblem(folder, target, all, move = false), target)
        val tree = FileRules.treeOf(all, folder.name)
        val total = tree.filter { !it.isDirectory }.sumOf { it.size ?: 0L }
        val free = storage().let { info ->
            info.storage.firstOrNull { it.path.isNotEmpty() && target.startsWith(it.path + "/") }?.freeBytes ?: info.freeBytes
        }
        if (free != null && free < total + SPACE_MARGIN) throw DbBackupException(DbErr.NO_SPACE_ROUTER, "router free space $free < $total")
        try {
            makeFolder(target)
            tree.filter { it.isDirectory }.sortedBy { it.name.length }.forEach { makeFolder(FileRules.retarget(it.name, folder.name, target)) }
            var done = 0L
            tree.filter { !it.isDirectory }.forEach { f ->
                progress.report(done, total)
                withTemp { temp ->
                    fetch(f, temp) { _, _ -> progress.report(done, total) }
                    upload(FileRules.retarget(f.name, folder.name, target), temp, overwrite = false) { sent, _ -> progress.report(done + sent, total) }
                }
                done += f.size ?: 0L
            }
            if (!matches(tree, folder.name, target, list())) throw DbBackupException(DbErr.VERIFY, "the copy of ${folder.name} is incomplete")
        } catch (e: Exception) {
            withContext(kotlinx.coroutines.NonCancellable) {
                runCatching {
                    val now = list()
                    removeEntries(now.filter { it.name == target } + FileRules.treeOf(now, target))
                }
            }
            throw e
        }
    }

    /**
     * يجرب النقل المباشر (RNFR/RNTO). إن لم يقع على الراوتر أي تغيير: نسخ متحقق منه ثم حذف المصدر.
     * لا يُحذف المصدر قبل اكتمال النسخة.
     */
    private suspend fun moveFolder(folder: RouterFile, target: String, progress: FileProgress?) {
        val all = list()
        if (all.none { it.name == folder.name && it.isDirectory }) throw DbBackupException(DbErr.NOT_FOUND, "${folder.name} is not on the router")
        refuse(FileRules.transferProblem(folder, target, all, move = true), target)
        val tree = FileRules.treeOf(all, folder.name)
        try { transfer.rename(folder.name, target) } catch (e: DbBackupException) { /* الحكم للقراءة التالية */ }
        val after = list()
        val sourceLeft = after.filter { it.name == folder.name } + FileRules.treeOf(after, folder.name)
        val arrived = after.any { it.name == target }
        if (arrived && sourceLeft.isEmpty() && matches(tree, folder.name, target, after)) return
        if (arrived || sourceLeft.size != tree.size + 1) {
            throw DbBackupException(DbErr.VERIFY, "${folder.name} was only partly moved; check it and $target on the router")
        }
        copyFolder(folder, target, progress ?: FileProgress { _, _ -> })
        removeEntries(sourceLeft)
    }

    private fun matches(tree: List<RouterFile>, from: String, to: String, now: List<RouterFile>): Boolean {
        val byName = now.associateBy { it.name }
        return byName[to]?.isDirectory == true && tree.all { f ->
            val got = byName[FileRules.retarget(f.name, from, to)]
            got != null && (f.isDirectory || got.size == f.size)
        }
    }

    private fun refuse(problem: FolderProblem?, path: String) {
        if (problem == null) return
        val (code, text) = when (problem) {
            FolderProblem.DISK -> DbErr.UNSUPPORTED to "a storage unit cannot be copied, moved or deleted"
            FolderProblem.PROTECTED -> DbErr.UNSUPPORTED to "the folder holds protected system files"
            FolderProblem.INTO_ITSELF -> DbErr.UNSUPPORTED to "a folder cannot be copied or moved into itself"
            FolderProblem.TARGET_EXISTS -> DbErr.NAME_EXISTS to "already exists"
            FolderProblem.NO_PARENT -> DbErr.NOT_FOUND to "the destination folder does not exist"
            FolderProblem.BAD_PATH -> DbErr.UNSUPPORTED to "a path inside is unsafe or longer than 200 characters"
            FolderProblem.TOO_MANY -> DbErr.UNSUPPORTED to "more than ${FileRules.MAX_FOLDER_ENTRIES} items in the folder"
        }
        throw DbBackupException(code, "$path: $text")
    }

    suspend fun makeFolder(path: String) {
        requireSafe(path)
        transfer.makeDirectory(path)
        if (list().none { it.name == path && it.isDirectory }) throw DbBackupException(DbErr.VERIFY, "folder $path was not created")
    }

    /** يقرأ ملفاً صغيراً للعرض أو التحرير. */
    suspend fun read(file: RouterFile, maxBytes: Long): ByteArray {
        if ((file.size ?: Long.MAX_VALUE) > maxBytes) throw DbBackupException(DbErr.UNSUPPORTED, "file is larger than ${maxBytes / 1024} KB; download it instead")
        var bytes = ByteArray(0)
        withTemp { temp -> fetch(file, temp); bytes = temp.readBytes() }
        return bytes
    }

    suspend fun <T> withTemp(block: suspend (File) -> T): T = withContext(Dispatchers.IO) {
        val temp = File.createTempFile("fm_", ".tmp", context.cacheDir)
        try { block(temp) } finally { temp.delete() }
    }

    private fun requireSafe(path: String) {
        if (!FileRules.isSafePath(path)) throw DbBackupException(DbErr.UNSUPPORTED, "unsafe path: $path")
    }

    private fun sha256(f: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        FileInputStream(f).use { input ->
            val buf = ByteArray(32 * 1024)
            while (true) { val n = input.read(buf); if (n < 0) break; md.update(buf, 0, n) }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    private fun change(id: Long, f: (FileOp) -> FileOp) = opsLog.change(id, f)

    private fun record(type: FileOpType, path: String, started: Long, error: String?) {
        val now = System.currentTimeMillis()
        OpsTelemetry.record(
            OpsEvent(
                timestampMs = now, source = OpsSource.ROUTEROS, kind = if (error == null) OpsKind.EVENT else OpsKind.ERROR,
                severity = if (error == null) OpsSeverity.INFO else OpsSeverity.ERROR,
                status = if (error == null) OpsStatus.SUCCESS else OpsStatus.FAILED,
                operation = "file:${type.name.lowercase()}", module = "files", target = path,
                durationMs = if (started > 0) now - started else null, errorMessage = error
            )
        )
    }

    private suspend fun notifyFailure(id: Long, path: String, detail: String) {
        notifications.publish(
            AppEvent(
                title = context.getString(R.string.fm_notify_failed), message = path, level = NotificationLevel.ERROR,
                source = NotificationSource.ROUTEROS, targetType = NotificationTarget.FILES, rawDetail = detail, dedupKey = "file_op_$id"
            )
        )
    }

    private companion object {
        const val SPACE_MARGIN = 512L * 1024
        const val KEEP_COPIES = 20
        const val SCHEDULER = "/system/scheduler"
    }
}
